package com.knockfish.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.knockfish.config.OpsProperties;
import com.knockfish.entity.ops.OpsReleaseRecord;
import com.knockfish.exception.CustomException;
import com.knockfish.repository.OpsStoreRepository;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * 发布部署：只调用**固定的白名单脚本**，不接收任何命令片段。
 *
 * <p>脚本约定：{@code deploy.sh <action> <version>}，action 为 deploy 或 rollback。
 * 之所以不让后端直接拼 git/mvn 命令：
 * <ul>
 *   <li>发布要重启后端自己，Spring 进程死掉会带走整个执行上下文</li>
 *   <li>脚本可以脱离当前进程用 nohup 继续跑，后端重启后仍能从记录里看结果</li>
 * </ul>
 * 未配置脚本时接口直接拒绝，不做"假发布"。
 */
@Service
@Slf4j
public class OpsReleaseService {

    private static final int MAX_LOG_CHARS = 20_000;

    private final OpsStoreRepository store;
    private final OpsProperties props;
    private final OpsAuditService auditService;
    private final ObjectMapper objectMapper;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "ops-deploy");
        thread.setDaemon(true);
        return thread;
    });

    public OpsReleaseService(OpsStoreRepository store, OpsProperties props, OpsAuditService auditService,
                             ObjectMapper objectMapper) {
        this.store = store;
        this.props = props;
        this.auditService = auditService;
        this.objectMapper = objectMapper;
    }

    public List<OpsReleaseRecord> list() {
        return store.selectReleases(30);
    }

    public OpsReleaseRecord detail(Long releaseId) {
        OpsReleaseRecord record = store.selectRelease(releaseId);
        if (record == null) {
            throw new CustomException(404, "发布记录不存在");
        }
        return record;
    }

    public boolean enabled() {
        return props.getDeploy().isEnabled() && StringUtils.hasText(props.getDeploy().getScriptPath());
    }

    /**
     * 触发发布/回滚
     *
     * @param action  deploy / rollback
     * @param version 目标版本号（回滚时必填）
     */
    public OpsReleaseRecord trigger(String action, String version, String operator) {
        if (!enabled()) {
            throw new CustomException(400,
                    "未启用发布：请在配置中设置 ops.deploy.enabled=true 并指定 ops.deploy.script-path");
        }
        if (!List.of("deploy", "rollback").contains(action)) {
            throw new CustomException(400, "不支持的操作：" + action);
        }
        if ("rollback".equals(action) && !StringUtils.hasText(version)) {
            throw new CustomException(400, "回滚需要指定目标版本");
        }
        Path script = Paths.get(props.getDeploy().getScriptPath()).toAbsolutePath();
        if (!Files.isExecutable(script) && !Files.isRegularFile(script)) {
            throw new CustomException(500, "发布脚本不存在或不可执行：" + script);
        }

        OpsReleaseRecord record = new OpsReleaseRecord();
        record.setVersion(StringUtils.hasText(version) ? version : "latest");
        record.setEnv("prod");
        record.setAction(action);
        record.setStatus("running");
        record.setOperator(operator);
        record.setStartedAt(LocalDateTime.now());
        store.insertRelease(record);

        Long releaseId = record.getReleaseId();
        executor.submit(() -> run(script, action, record, operator));
        auditService.record(operator, action, record.getVersion(), "success", "已提交发布任务 #" + releaseId);
        return record;
    }

    private void run(Path script, String action, OpsReleaseRecord record, String operator) {
        long start = System.currentTimeMillis();
        Long releaseId = record.getReleaseId();
        boolean resultMode = StringUtils.hasText(props.getDeploy().getResultDir());
        StringBuilder logBuffer = new StringBuilder();
        Integer exitCode = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(buildCommand(script, action, record.getVersion()));
            if (StringUtils.hasText(props.getDeploy().getWorkDir())) {
                builder.directory(Paths.get(props.getDeploy().getWorkDir()).toFile());
            }
            // 脚本靠它把结果写到 <resultDir>/<releaseId>.json
            builder.environment().put("OPS_RELEASE_ID", String.valueOf(releaseId));
            builder.environment().put("OPS_RELEASE_ACTION", action);
            builder.environment().put("OPS_RELEASE_VERSION", record.getVersion());
            builder.redirectErrorStream(true);
            Process process = builder.start();

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (logBuffer.length() < MAX_LOG_CHARS) {
                        logBuffer.append(line).append('\n');
                    }
                }
            }

            boolean finished = process.waitFor(props.getDeploy().getTimeoutMillis(), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                logBuffer.append("\n[脚本执行超时，已强制终止]");
                exitCode = -1;
            } else {
                exitCode = process.exitValue();
            }
        } catch (Exception e) {
            logBuffer.append("\n[执行异常] ").append(e.getMessage());
            log.warn("[OpsRelease] 发布执行失败 error={}", e.getMessage());
            exitCode = -1;
        }

        // 结果模式：脚本只是"提交"，真正的状态等结果文件（可能在后端重启之后才写出来）
        if (resultMode) {
            if (exitCode != null && exitCode != 0) {
                finish(releaseId, "failed", logBuffer.toString(), start, operator);
            } else {
                // 只在没有结果文件时写一份"已提交"的日志，状态继续保持 running 交给轮询
                OpsReleaseRecord current = store.selectRelease(releaseId);
                if (current != null && "running".equals(current.getStatus())) {
                    current.setLog(logBuffer.toString());
                    store.updateRelease(current);
                }
            }
            return;
        }

        finish(releaseId, exitCode != null && exitCode == 0 ? "success" : "failed",
                logBuffer.toString(), start, operator);
    }

    /** 收尾统一走这里，保证状态、耗时、审计一致 */
    void finish(Long releaseId, String status, String logText, long startMillis, String operator) {
        OpsReleaseRecord record = store.selectRelease(releaseId);
        if (record == null) {
            return;
        }
        record.setStatus(status);
        record.setLog(logText != null && logText.length() > MAX_LOG_CHARS
                ? logText.substring(0, MAX_LOG_CHARS) : logText);
        record.setDurationMs(System.currentTimeMillis() - startMillis);
        record.setFinishedAt(LocalDateTime.now());
        store.updateRelease(record);
        auditService.record(operator == null ? "system" : operator, record.getAction(), record.getVersion(),
                "success".equals(status) ? "success" : "failed",
                "发布结束，耗时 " + record.getDurationMs() + "ms");
    }

    /**
     * 轮询结果文件：脚本（尤其是重启了后端的那些）把 &lt;releaseId&gt;.json 写进 resultDir，
     * 这里读到就回填真实状态。没配 resultDir 或超时则按规则判失败。
     */
    @Scheduled(fixedDelay = 15_000, initialDelay = 20_000)
    public void pollResults() {
        String resultDir = props.getDeploy().getResultDir();
        boolean resultMode = StringUtils.hasText(resultDir);
        LocalDateTime now = LocalDateTime.now();
        // 查询条件放宽到 10 秒前（刚触发的任务让脚本先跑起来），超时判定单独用 stateTimeoutMinutes
        List<OpsReleaseRecord> running = store.selectRunningReleases(now.minusSeconds(10));
        if (running.isEmpty()) {
            return;
        }
        LocalDateTime expireBefore = now.minusMinutes(props.getDeploy().getStateTimeoutMinutes());
        for (OpsReleaseRecord record : running) {
            boolean applied = resultMode && applyResultFile(record, Paths.get(resultDir));
            if (!applied) {
                boolean expired = record.getStartedAt() != null && record.getStartedAt().isBefore(expireBefore);
                if (expired) {
                    finish(record.getReleaseId(), "failed",
                            (record.getLog() == null ? "" : record.getLog())
                                    + "\n[" + props.getDeploy().getStateTimeoutMinutes() + " 分钟内未收到结果，判定失败]",
                            record.getStartedAt() == null ? System.currentTimeMillis()
                                    : record.getStartedAt().atZone(java.time.ZoneId.systemDefault())
                                    .toInstant().toEpochMilli(),
                            "system");
                }
            }
        }
    }

    /** 读 <releaseId>.json：{"status":"success","log":"...","durationMs":123} */
    private boolean applyResultFile(OpsReleaseRecord record, Path dir) {
        Path file = dir.resolve(record.getReleaseId() + ".json");
        if (!Files.isRegularFile(file)) {
            return false;
        }
        try {
            JsonNode node = objectMapper.readTree(Files.readString(file, StandardCharsets.UTF_8));
            String status = node.path("status").asText("failed");
            String logText = node.path("log").asText("");
            long duration = node.path("durationMs").asLong(0);
            long start = record.getStartedAt() == null ? System.currentTimeMillis() - duration
                    : record.getStartedAt().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
            finish(record.getReleaseId(), "success".equals(status) ? "success" : "failed", logText, start, "system");
            Files.deleteIfExists(file);
            return true;
        } catch (Exception e) {
            log.warn("[OpsRelease] 读取发布结果失败 file={} error={}", file, e.getMessage());
            return false;
        }
    }

    /**
     * 组装命令：Windows 下 .sh/.cmd/.bat 都不能直接 exec，需要套一层解释器；
     * Linux/macOS 直接执行（脚本需有可执行权限）。
     */
    private List<String> buildCommand(Path script, String action, String version) {
        String name = script.getFileName().toString().toLowerCase();
        List<String> command = new ArrayList<>();
        if (System.getProperty("os.name", "").toLowerCase().contains("win")) {
            if (name.endsWith(".cmd") || name.endsWith(".bat")) {
                command.add("cmd");
                command.add("/c");
            } else {
                command.add("bash");
            }
        }
        command.add(script.toString());
        command.add(action);
        command.add(version);
        return command;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
