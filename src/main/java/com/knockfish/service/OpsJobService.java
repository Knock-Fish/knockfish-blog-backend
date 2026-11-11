package com.knockfish.service;

import com.knockfish.exception.CustomException;
import com.knockfish.vo.ops.OpsJobVO;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.FixedRateTask;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.support.CronTrigger;
import org.springframework.scheduling.support.ScheduledMethodRunnable;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 定时任务管理：直接读 Spring 的 {@link ScheduledTaskHolder}，不依赖数据库。
 *
 * <p>能力边界（真实实现，不是假的）：
 * <ul>
 *   <li>列表/下次执行时间：来自 SchedulingTask 本身</li>
 *   <li>手动触发：在线程池里跑该任务的 Runnable</li>
 *   <li>启停：停用调用 {@code ScheduledTask#cancel()}；启用用原表达式重新注册</li>
 * </ul>
 * 只记录"手动触发"的执行结果——定时触发的结果 Spring 不暴露，硬造一个会骗人。
 */
@Service
@Slf4j
public class OpsJobService {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss");

    private final ScheduledTaskHolder taskHolder;
    private final ObjectProvider<TaskScheduler> taskSchedulerProvider;

    private final Map<String, TaskDescriptor> descriptors = new ConcurrentHashMap<>();
    private final Map<String, ScheduledTask> runningTasks = new ConcurrentHashMap<>();
    private final Set<String> cancelled = ConcurrentHashMap.newKeySet();
    private final Map<String, RunStat> runStats = new ConcurrentHashMap<>();
    private final ExecutorService executor;

    public OpsJobService(ScheduledTaskHolder taskHolder, ObjectProvider<TaskScheduler> taskSchedulerProvider) {
        this.taskHolder = taskHolder;
        this.taskSchedulerProvider = taskSchedulerProvider;
        ThreadFactory factory = new ThreadFactory() {
            private final AtomicInteger index = new AtomicInteger();

            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "ops-job-" + index.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            }
        };
        this.executor = Executors.newFixedThreadPool(2, factory);
        refreshRegistry();
    }

    /** 收集当前所有 @Scheduled 任务 */
    public List<OpsJobVO> listJobs() {
        refreshRegistry();
        List<OpsJobVO> list = new ArrayList<>();
        descriptors.forEach((name, descriptor) -> {
            OpsJobVO vo = new OpsJobVO();
            vo.setName(name);
            vo.setLabel(descriptor.label);
            vo.setType(descriptor.type);
            vo.setExpression(descriptor.expression);
            vo.setEnabled(!cancelled.contains(name));
            ScheduledTask task = runningTasks.get(name);
            vo.setNextRun(vo.isEnabled() ? formatInstant(task == null ? null : task.nextExecution()) : "已停用");
            RunStat stat = runStats.get(name);
            if (stat != null) {
                vo.setLastRun(stat.lastRun);
                vo.setLastDurationMs(stat.durationMs);
                vo.setLastResult(stat.result);
                vo.setLastMessage(stat.message);
            }
            list.add(vo);
        });
        list.sort(Comparator.comparing(OpsJobVO::getName));
        return list;
    }

    /** 立即执行一次（不等待，结果写入统计） */
    public void trigger(String name) {
        TaskDescriptor descriptor = descriptors.get(name);
        if (descriptor == null) {
            throw new CustomException(404, "任务不存在：" + name);
        }
        if (runStats.containsKey(name) && "running".equals(runStats.get(name).result)) {
            throw new CustomException(409, "任务正在执行中，请稍后再试");
        }
        RunStat stat = new RunStat();
        stat.result = "running";
        stat.lastRun = LocalDateTime.now().format(TIME_FORMAT);
        runStats.put(name, stat);

        executor.submit(() -> {
            long start = System.currentTimeMillis();
            try {
                descriptor.runnable.run();
                stat.result = "success";
            } catch (Throwable e) {
                stat.result = "failed";
                stat.message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                log.warn("[OpsJob] 手动执行失败 task={} error={}", name, e.getMessage());
            } finally {
                stat.durationMs = System.currentTimeMillis() - start;
                stat.lastRun = LocalDateTime.now().format(TIME_FORMAT);
            }
        });
    }

    /** 启停任务 */
    public void toggle(String name, boolean enabled) {
        TaskDescriptor descriptor = descriptors.get(name);
        if (descriptor == null) {
            throw new CustomException(404, "任务不存在：" + name);
        }
        if (!enabled) {
            ScheduledTask task = runningTasks.remove(name);
            if (task != null) {
                task.cancel();
            }
            cancelled.add(name);
            return;
        }
        if (!cancelled.contains(name)) {
            return;
        }
        TaskScheduler scheduler = taskSchedulerProvider.getIfAvailable();
        if (scheduler == null) {
            throw new CustomException(400, "当前环境没有 TaskScheduler，无法在线启用任务");
        }
        schedule(scheduler, descriptor);
        cancelled.remove(name);
        // 重新注册后 Spring 会生成新的 ScheduledTask，刷新一遍才能拿到下次执行时间
        refreshRegistry();
    }

    private void schedule(TaskScheduler scheduler, TaskDescriptor descriptor) {
        if ("cron".equals(descriptor.type)) {
            scheduler.schedule(descriptor.runnable, new CronTrigger(descriptor.cron));
            return;
        }
        if ("fixedDelay".equals(descriptor.type) && descriptor.interval != null) {
            scheduler.scheduleWithFixedDelay(descriptor.runnable, descriptor.interval);
            return;
        }
        if ("fixedRate".equals(descriptor.type) && descriptor.interval != null) {
            scheduler.scheduleAtFixedRate(descriptor.runnable, Instant.now(), descriptor.interval);
            return;
        }
        throw new CustomException(400, "该任务类型不支持在线重新注册");
    }

    /** 把 Spring 内部的任务对象映射成可展示、可操作的数据 */
    private void refreshRegistry() {
        for (ScheduledTask task : taskHolder.getScheduledTasks()) {
            org.springframework.scheduling.config.Task config = task.getTask();
            // Spring 6.2 会用 Task$OutcomeTrackingRunnable 包一层，不拆开就拿不到真实方法名
            Runnable runnable = unwrap(config.getRunnable());
            String name = nameOf(runnable);
            TaskDescriptor descriptor = new TaskDescriptor();
            descriptor.runnable = runnable;
            descriptor.label = labelOf(runnable);
            if (config instanceof CronTask cronTask) {
                descriptor.type = "cron";
                descriptor.cron = cronTask.getExpression();
                descriptor.expression = cronTask.getExpression();
            } else if (config instanceof FixedDelayTask delayTask) {
                descriptor.type = "fixedDelay";
                descriptor.interval = delayTask.getIntervalDuration();
                descriptor.expression = "延迟 " + human(descriptor.interval);
            } else if (config instanceof FixedRateTask rateTask) {
                descriptor.type = "fixedRate";
                descriptor.interval = rateTask.getIntervalDuration();
                descriptor.expression = "间隔 " + human(descriptor.interval);
            } else if (config instanceof IntervalTask intervalTask) {
                descriptor.type = "interval";
                descriptor.interval = intervalTask.getIntervalDuration();
                descriptor.expression = human(descriptor.interval);
            } else {
                descriptor.type = "other";
                descriptor.expression = config.toString();
            }
            descriptors.putIfAbsent(name, descriptor);
            runningTasks.putIfAbsent(name, task);
        }
    }

    private String nameOf(Runnable runnable) {
        if (runnable instanceof ScheduledMethodRunnable methodRunnable) {
            return methodRunnable.getTarget().getClass().getName() + "#" + methodRunnable.getMethod().getName();
        }
        // 兜底：用身份哈希保证不同任务不会撞名
        return runnable.getClass().getName() + "#" + System.identityHashCode(runnable);
    }

    /**
     * Spring 会给任务套一层包装（如 Task$OutcomeTrackingRunnable），
     * 这里按"字段类型是 Runnable"逐层剥开，拿到底层的 ScheduledMethodRunnable。
     */
    private Runnable unwrap(Runnable runnable) {
        Runnable current = runnable;
        for (int depth = 0; depth < 3; depth++) {
            if (current instanceof ScheduledMethodRunnable) {
                return current;
            }
            Runnable delegate = delegateOf(current);
            if (delegate == null || delegate == current) {
                return current;
            }
            current = delegate;
        }
        return current;
    }

    private Runnable delegateOf(Runnable wrapper) {
        for (java.lang.reflect.Field field : wrapper.getClass().getDeclaredFields()) {
            if (!Runnable.class.isAssignableFrom(field.getType())) {
                continue;
            }
            try {
                field.setAccessible(true);
                return (Runnable) field.get(wrapper);
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    private String labelOf(Runnable runnable) {
        if (runnable instanceof ScheduledMethodRunnable methodRunnable) {
            String clazz = methodRunnable.getTarget().getClass().getSimpleName();
            return clazz + "." + methodRunnable.getMethod().getName();
        }
        String full = runnable.getClass().getName();
        return full.substring(full.lastIndexOf('.') + 1);
    }

    private String human(Duration duration) {
        if (duration == null) return "—";
        long seconds = duration.getSeconds();
        if (seconds % 3600 == 0) return (seconds / 3600) + " 小时";
        if (seconds % 60 == 0) return (seconds / 60) + " 分钟";
        return seconds + " 秒";
    }

    private String formatInstant(Instant instant) {
        if (instant == null) return "—";
        return LocalDateTime.ofInstant(instant, ZoneId.systemDefault()).format(TIME_FORMAT);
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    private static class TaskDescriptor {
        private Runnable runnable;
        private String label;
        private String type;
        private String expression;
        private String cron;
        private Duration interval;
    }

    private static class RunStat {
        private String lastRun;
        private Long durationMs;
        private String result;
        private String message;
    }
}
