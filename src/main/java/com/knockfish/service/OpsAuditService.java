package com.knockfish.service;

import com.knockfish.entity.ops.OpsAuditLog;
import com.knockfish.repository.OpsStoreRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDateTime;

/**
 * 运维操作审计：所有高危动作都落一条，失败不影响主流程。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class OpsAuditService {

    private final OpsStoreRepository store;

    public void record(String operator, String action, String target, String result, String detail) {
        OpsAuditLog log = new OpsAuditLog();
        log.setOperator(operator);
        log.setAction(action);
        log.setTarget(target);
        log.setResult(result);
        log.setDetail(detail != null && detail.length() > 480 ? detail.substring(0, 480) : detail);
        log.setIp(currentIp());
        log.setCreatedAt(LocalDateTime.now());
        try {
            store.insertAudit(log);
        } catch (Exception e) {
            this.log.warn("[OpsAudit] 写审计失败 action={} target={} error={}", action, target, e.getMessage());
        }
    }

    private String currentIp() {
        try {
            var attributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attributes == null) return "async";
            HttpServletRequest request = attributes.getRequest();
            String forwarded = request.getHeader("X-Forwarded-For");
            return forwarded != null ? forwarded.split(",")[0].trim() : request.getRemoteAddr();
        } catch (Exception e) {
            return "unknown";
        }
    }
}
