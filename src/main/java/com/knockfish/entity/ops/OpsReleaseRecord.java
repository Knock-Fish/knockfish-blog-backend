package com.knockfish.entity.ops;

import lombok.Data;

import java.time.LocalDateTime;

/** 运维发布记录 */
@Data
public class OpsReleaseRecord {
    private Long releaseId;
    private String version;
    private String env;
    private String branch;
    private String commitHash;
    private String commitMessage;
    /** deploy / rollback */
    private String action;
    /** running / success / failed */
    private String status;
    private String operator;
    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;
    private Long durationMs;
    private String log;
}
