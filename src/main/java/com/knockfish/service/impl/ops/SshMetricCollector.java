package com.knockfish.service.impl.ops;

import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.JSch;
import com.jcraft.jsch.Session;
import com.knockfish.config.OpsProperties;
import lombok.extern.slf4j.Slf4j;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * 远程 Linux 指标采集（一次 SSH 会话跑一条组合命令，避免连四次）。
 *
 * <p>用 /proc 而不是 top/htop：输出稳定、无需安装、解析简单。
 * CPU 需要两次采样求差值，所以命令里自带 {@code sleep 0.3}。
 */
@Slf4j
public class SshMetricCollector {

    private static final String SEPARATOR = "###";

    private static final String METRIC_COMMAND = String.join("; ",
            "cat /proc/stat",
            "echo '" + SEPARATOR + "'",
            "sleep 0.3",
            "cat /proc/stat",
            "echo '" + SEPARATOR + "'",
            "grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree)' /proc/meminfo",
            "echo '" + SEPARATOR + "'",
            "df -P / | tail -1",
            "echo '" + SEPARATOR + "'",
            "cat /proc/uptime"
    );

    public MetricSnapshot collect(OpsProperties.ServerTarget target, int timeoutMillis) {
        Session session = null;
        try {
            session = open(target, timeoutMillis);
            String output = exec(session, METRIC_COMMAND, timeoutMillis * 2L);
            String[] parts = output.split(SEPARATOR);
            if (parts.length < 5) {
                return MetricSnapshot.failed("ssh", "采集命令输出不完整");
            }

            MetricSnapshot snapshot = new MetricSnapshot();
            snapshot.setMode("ssh");
            snapshot.setCpu(cpuRate(parts[0], parts[1]));
            parseMemory(parts[2], snapshot);
            parseDisk(parts[3], snapshot);
            snapshot.setUptime(formatSeconds(parseUptime(parts[4])));
            return snapshot;
        } catch (Exception e) {
            log.warn("[OpsServer] SSH 采集失败 host={} error={}", target.getHost(), e.getMessage());
            return MetricSnapshot.failed("ssh", friendly(e.getMessage()));
        } finally {
            if (session != null) {
                session.disconnect();
            }
        }
    }

    /** 远程重启：脱离当前会话执行，否则 SSH 一断命令就没了 */
    public String reboot(OpsProperties.ServerTarget target, int timeoutMillis) {
        Session session = null;
        try {
            session = open(target, timeoutMillis);
            exec(session, "nohup sh -c 'sleep 1; shutdown -r now' >/dev/null 2>&1 &", timeoutMillis);
            return "已下发重启指令";
        } catch (Exception e) {
            log.warn("[OpsServer] 远程重启失败 host={} error={}", target.getHost(), e.getMessage());
            return "重启失败：" + friendly(e.getMessage());
        } finally {
            if (session != null) {
                session.disconnect();
            }
        }
    }

    /* ---------------- 内部方法 ---------------- */

    private Session open(OpsProperties.ServerTarget target, int timeoutMillis) throws Exception {
        JSch jsch = new JSch();
        if (target.getPrivateKeyPath() != null && !target.getPrivateKeyPath().isBlank()) {
            jsch.addIdentity(target.getPrivateKeyPath());
        }
        Session session = jsch.getSession(target.getUsername(), target.getHost(), target.getPort());
        if (target.getPassword() != null && !target.getPassword().isBlank()) {
            session.setPassword(target.getPassword());
        }
        Properties config = new Properties();
        // 运维面板连的是内网机器，首次连接没有 known_hosts，只能跳过校验
        config.put("StrictHostKeyChecking", "no");
        session.setConfig(config);
        session.setTimeout(timeoutMillis);
        session.connect(timeoutMillis);
        return session;
    }

    private String exec(Session session, String command, long timeoutMillis) throws Exception {
        ChannelExec channel = (ChannelExec) session.openChannel("exec");
        channel.setCommand(command);
        channel.setErrStream(null, true);
        InputStream in = channel.getInputStream();
        channel.connect((int) Math.min(timeoutMillis, Integer.MAX_VALUE));

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] tmp = new byte[4096];
        long deadline = System.currentTimeMillis() + timeoutMillis;
        try {
            while (true) {
                while (in.available() > 0) {
                    int read = in.read(tmp);
                    if (read < 0) break;
                    buffer.write(tmp, 0, read);
                }
                if (channel.isClosed()) {
                    if (in.available() > 0) continue;
                    break;
                }
                if (System.currentTimeMillis() > deadline) {
                    throw new IllegalStateException("命令执行超时");
                }
                Thread.sleep(50);
            }
        } finally {
            channel.disconnect();
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    /** cpu 行：user nice system idle iowait irq softirq steal ... */
    private int cpuRate(String first, String second) {
        long[] a = parseCpuLine(first);
        long[] b = parseCpuLine(second);
        if (a == null || b == null) return 0;
        long totalDelta = b[0] - a[0];
        long idleDelta = b[1] - a[1];
        if (totalDelta <= 0) return 0;
        return (int) Math.round((1 - (double) idleDelta / totalDelta) * 100);
    }

    /** 返回 [总时间, 空闲时间] */
    private long[] parseCpuLine(String block) {
        for (String line : block.split("\n")) {
            if (line.startsWith("cpu ")) {
                String[] fields = line.trim().split("\\s+");
                long total = 0;
                for (int i = 1; i < fields.length && i <= 8; i++) {
                    total += parseLong(fields[i]);
                }
                long idle = parseLong(fields[4]) + (fields.length > 5 ? parseLong(fields[5]) : 0);
                return new long[]{total, idle};
            }
        }
        return null;
    }

    private void parseMemory(String block, MetricSnapshot snapshot) {
        long totalKb = 0;
        long availableKb = 0;
        long swapTotalKb = 0;
        long swapFreeKb = 0;
        for (String line : block.split("\n")) {
            String[] fields = line.trim().split("\\s+");
            if (fields.length < 2) continue;
            long value = parseLong(fields[1]);
            switch (fields[0]) {
                case "MemTotal:" -> totalKb = value;
                case "MemAvailable:" -> availableKb = value;
                case "SwapTotal:" -> swapTotalKb = value;
                case "SwapFree:" -> swapFreeKb = value;
                default -> { }
            }
        }
        if (totalKb > 0) {
            snapshot.setMemTotalMb(totalKb / 1024);
            snapshot.setMemUsedMb(Math.max(0, totalKb - availableKb) / 1024);
            snapshot.setRam((int) Math.round((totalKb - availableKb) * 100d / totalKb));
        }
        snapshot.setSwap(swapTotalKb > 0
                ? (int) Math.round((swapTotalKb - swapFreeKb) * 100d / swapTotalKb)
                : 0);
    }

    /** df -P / 输出：Filesystem 1024-blocks Used Available Capacity Mounted */
    private void parseDisk(String block, MetricSnapshot snapshot) {
        for (String line : block.split("\n")) {
            String[] fields = line.trim().split("\\s+");
            if (fields.length < 5 || !fields[4].endsWith("%")) continue;
            long total = parseLong(fields[1]) * 1024L;
            long used = parseLong(fields[2]) * 1024L;
            snapshot.setDiskTotalGb(round(total / 1024d / 1024 / 1024, 1));
            snapshot.setDiskUsedGb(round(used / 1024d / 1024 / 1024, 1));
            snapshot.setDisk((int) parseLong(fields[4].replace("%", "")));
            return;
        }
    }

    private long parseUptime(String block) {
        String first = block.trim().split("\\s+")[0];
        try {
            return (long) Double.parseDouble(first);
        } catch (Exception e) {
            return 0;
        }
    }

    private long parseLong(String value) {
        try {
            return Long.parseLong(value.replace("%", "").trim());
        } catch (Exception e) {
            return 0;
        }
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

    private String friendly(String message) {
        if (message == null) return "未知错误";
        if (message.contains("Auth fail")) return "SSH 认证失败，请检查用户名/密码或密钥";
        if (message.contains("Connection refused")) return "SSH 端口拒绝连接";
        if (message.contains("timeout") || message.contains("timed out")) return "SSH 连接超时，检查网络或防火墙";
        return message;
    }
}
