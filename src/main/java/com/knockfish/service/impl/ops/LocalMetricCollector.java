package com.knockfish.service.impl.ops;

import lombok.extern.slf4j.Slf4j;

import java.io.File;
import java.lang.management.ManagementFactory;
import java.time.Duration;

/**
 * 本机指标采集：只用 JDK 自带能力，不依赖 SSH，也不需要额外进程。
 *
 * <p>用于"应用就在这台机器上"的场景——后台能看到自己所在主机的真实 CPU/内存/磁盘，
 * 而不是一堆连不上的假目标。
 */
@Slf4j
public class LocalMetricCollector {

    public MetricSnapshot collect() {
        MetricSnapshot snapshot = new MetricSnapshot();
        snapshot.setMode("local");
        try {
            var osBean = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();

            // getCpuLoad 是"距上次调用"的区间占用率，首次调用恒为 0，必须隔一段时间采两次
            osBean.getCpuLoad();
            try {
                Thread.sleep(500);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            double cpuLoad = osBean.getCpuLoad();
            if (cpuLoad < 0) {
                // 部分平台不支持，退化成 1 分钟系统负载
                double load = ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();
                cpuLoad = load < 0 ? 0 : Math.min(1, load / Math.max(1, osBean.getAvailableProcessors()));
            }
            snapshot.setCpu(toPercent(cpuLoad));

            long totalMem = osBean.getTotalMemorySize();
            long freeMem = osBean.getFreeMemorySize();
            snapshot.setMemTotalMb(totalMem / 1024 / 1024);
            snapshot.setMemUsedMb(Math.max(0, (totalMem - freeMem)) / 1024 / 1024);
            snapshot.setRam(rate(totalMem - freeMem, totalMem));

            long totalSwap = safe(() -> osBean.getTotalSwapSpaceSize());
            long freeSwap = safe(() -> osBean.getFreeSwapSpaceSize());
            snapshot.setSwap(totalSwap > 0 ? rate(totalSwap - freeSwap, totalSwap) : 0);
        } catch (Exception e) {
            // 只给前端可读文案，原始异常（含平台相关细节）留在日志里
            log.error("[OpsServer] 本机 CPU/内存指标采集失败", e);
            return MetricSnapshot.failed("local", "本机指标采集失败");
        }

        // 磁盘与运行时长单独采集：磁盘探测失败不该把已经采到的 CPU/内存一起丢掉
        fillDisk(snapshot);
        snapshot.setUptime(formatSeconds(
                Duration.ofMillis(ManagementFactory.getRuntimeMXBean().getUptime()).getSeconds()) + "（进程）");
        return snapshot;
    }

    private void fillDisk(MetricSnapshot snapshot) {
        try {
            File root = resolveDiskRoot();
            long total = root.getTotalSpace();
            if (total <= 0) {
                log.warn("[OpsServer] 磁盘容量读取为 0，跳过磁盘指标：{}", root);
                return;
            }
            // usableSpace 是当前用户实际可写空间，比 freeSpace 更贴近"快满了"的判断
            long usable = root.getUsableSpace();
            snapshot.setDiskTotalGb(round(total / 1024d / 1024 / 1024, 1));
            snapshot.setDiskUsedGb(round((total - usable) / 1024d / 1024 / 1024, 1));
            snapshot.setDisk(rate(total - usable, total));
        } catch (Exception e) {
            // 磁盘属可选指标，失败只记日志，不影响卡片上已有的 CPU / 内存
            log.warn("[OpsServer] 磁盘指标采集失败: {}", e.toString());
        }
    }

    /**
     * 取应用所在目录作为磁盘统计对象：{@link File} 的容量 API 对任意路径都返回其所在文件系统的数据。
     *
     * <p>不能用 {@code File.listRoots()} 再按前两个字符匹配盘符——Linux 上唯一的根是 {@code "/"}，
     * {@code substring(0, 2)} 会抛 {@code StringIndexOutOfBoundsException: begin 0, end 2, length 1}，
     * 而且 listRoots 在 Linux 下只有 {@code "/"}，应用装在独立分区时报的也是错盘。
     */
    private File resolveDiskRoot() {
        String userDir = System.getProperty("user.dir", "");
        if (!userDir.isBlank()) {
            File dir = new File(userDir);
            if (dir.exists()) {
                return dir;
            }
        }
        return new File(".");
    }

    private long safe(java.util.function.LongSupplier supplier) {
        try {
            return Math.max(0, supplier.getAsLong());
        } catch (Exception e) {
            return 0;
        }
    }

    private int toPercent(double value) {
        return (int) Math.round(Math.max(0, Math.min(1, value)) * 100);
    }

    private int rate(long used, long total) {
        if (total <= 0) return 0;
        return (int) Math.round(used * 100d / total);
    }

    private double round(double value, int scale) {
        double factor = Math.pow(10, scale);
        return Math.round(value * factor) / factor;
    }

    private String formatSeconds(long seconds) {
        if (seconds <= 0) return "—";
        long days = seconds / 86400;
        long hours = (seconds % 86400) / 3600;
        if (days > 0) return days + " 天 " + String.format("%02d", hours) + " 小时";
        long minutes = (seconds % 3600) / 60;
        return hours + " 小时 " + minutes + " 分";
    }
}
