package com.knockfish.entity.ops;

import lombok.Data;

import java.time.LocalDateTime;

/** 运维告警规则 */
@Data
public class OpsAlertRule {
    private Long ruleId;
    private String ruleName;
    /** server.cpu / server.ram / server.disk / service.down / backup.failed / cert.daysLeft */
    private String metric;
    /** 目标服务器 id，空或 * 表示全部 */
    private String target;
    /** gt / lt / eq */
    private String operator;
    private Double threshold;
    /** 连续满足多少分钟才告警，0 表示立即 */
    private Integer durationMinutes;
    private String channels;
    private String level;
    private Integer enabled;
    private LocalDateTime createTime;
}
