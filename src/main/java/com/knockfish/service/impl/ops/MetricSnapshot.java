package com.knockfish.service.impl.ops;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 一次指标采集的快照。所有采集器（本机 / SSH）都产出这个结构，上层不关心来源差异。
 */
@Data
public class MetricSnapshot {
    /** 采集来源：local / ssh */
    private String mode;
    /** CPU 使用率 0-100 */
    private int cpu;
    /** 内存使用率 0-100 */
    private int ram;
    /** SWAP 使用率 0-100 */
    private int swap;
    /** 磁盘使用率 0-100 */
    private int disk;

    private long memUsedMb;
    private long memTotalMb;
    private double diskUsedGb;
    private double diskTotalGb;

    /** 运行时长描述，例如 "3 天 04 小时" */
    private String uptime;
    /** 采集时间 */
    private LocalDateTime collectedAt = LocalDateTime.now();
    /** 采集失败原因，成功为 null */
    private String error;

    public boolean isFailed() {
        return error != null;
    }

    public static MetricSnapshot failed(String mode, String error) {
        MetricSnapshot snapshot = new MetricSnapshot();
        snapshot.setMode(mode);
        snapshot.setError(error);
        return snapshot;
    }
}
