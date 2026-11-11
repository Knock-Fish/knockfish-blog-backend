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

            fillDisk(snapshot);
            snapshot.setUptime(formatSeconds(
                    Duration.ofMillis(ManagementFactory.getRuntimeMXBean().getUptime()).getSeconds()) + "（进程）");
        } catch (Exception e) {
            log.warn("[OpsServer] 本机指标采集失败: {}", e.getMessage());
            return MetricSnapshot.failed("local", e.getMessage());
        }
        return snapshot;
    }

    private void fillDisk(MetricSnapshot snapshot) {
        File root = pickRoot();
        long total = root.getTotalSpace();
        long free = root.getFreeSpace();
        snapshot.setDiskTotalGb(round(total / 1024d / 1024 / 1024, 1));
        snapshot.setDiskUsedGb(round((total - free) / 1024d / 1024 / 1024, 1));
        snapshot.setDisk(rate(total - free, total));
    }

    /** 取应用所在磁盘的根（Windows 下 C:\ / E:\ 是多块盘，不能混着算） */
    private File pickRoot() {
        String userDir = System.getProperty("user.dir", "");
        File[] roots = File.listRoots();
        if (roots != null) {
            for (File root : roots) {
                String path = root.getAbsolutePath();
                if (!userDir.isEmpty() && userDir.toLowerCase().startsWith(path.substring(0, 2).toLowerCase())) {
                    return root;
                }
            }
        }
        File fallback = new File(".");
        return fallback;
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
