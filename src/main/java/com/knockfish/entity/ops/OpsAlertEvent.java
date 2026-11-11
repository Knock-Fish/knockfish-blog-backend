package com.knockfish.entity.ops;

import lombok.Data;

import java.time.LocalDateTime;

/** 运维告警事件 */
@Data
public class OpsAlertEvent {
    private Long eventId;
    private Long ruleId;
    private String ruleName;
    private String level;
    private String metricValue;
    /** firing / acked / recovered */
    private String state;
    private String message;
    private LocalDateTime firedAt;
    private LocalDateTime updatedAt;
}
