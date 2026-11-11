package com.knockfish.entity.ops;

import lombok.Data;

import java.time.LocalDateTime;

/** 运维操作审计 */
@Data
public class OpsAuditLog {
    private Long auditId;
    private String operator;
    /** power / deploy / rollback / backup / restore / docker / alert */
    private String action;
    private String target;
    /** success / failed */
    private String result;
    private String detail;
    private String ip;
    private LocalDateTime createdAt;
}
