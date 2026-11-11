package com.knockfish.entity.ops;

import lombok.Data;

import java.time.LocalDateTime;

/** 运维备份记录 */
@Data
public class OpsBackupRecord {
    private Long backupId;
    private String fileName;
    /** mysql / redis / files */
    private String type;
    private Long sizeBytes;
    private String storageKey;
    /** running / success / failed */
    private String status;
    private Long durationMs;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private String operator;
    private String message;
}
