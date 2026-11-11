package com.knockfish.service;

import com.knockfish.config.OpsProperties;
import com.knockfish.entity.ops.OpsAlertEvent;
import com.knockfish.entity.ops.OpsAlertRule;
import com.knockfish.exception.CustomException;
import com.knockfish.repository.OpsStoreRepository;
import com.knockfish.vo.ops.OpsCertVO;
import com.knockfish.vo.ops.OpsHealthVO;
import com.knockfish.vo.ops.OpsServerVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 告警评估与通知。
 *
 * <p>核心是"状态机 + 连续命中计数"：
 * <ul>
 *   <li>连续命中达到规则要求的分钟数才触发，避免单点抖动就报警</li>
 *   <li>只在状态翻转（正常→告警、告警→恢复）时发通知，否则每分钟一条没人受得了</li>
 * </ul>
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class OpsAlertService {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    private final OpsStoreRepository store;
    private final OpsServerService serverService;
    private final OpsMonitorService monitorService;
    private final OpsNotifyService notifyService;
    private final OpsAuditService auditService;

    /** ruleId -> 连续命中次数 */
    private final Map<Long, Integer> hitCounts = new ConcurrentHashMap<>();

    public List<OpsAlertRule> listRules() {
        return store.selectAlertRules();
    }

    public List<OpsAlertEvent> listEvents(int limit) {
        return store.selectRecentEvents(Math.min(Math.max(limit, 1), 200));
    }

    public boolean notifyEnabled() {
        return notifyService.enabled();
    }

    public void toggleRule(Long ruleId, boolean enabled, String operator) {
        int updated = store.updateRuleEnabled(ruleId, enabled ? 1 : 0);
        if (updated == 0) {
            throw new CustomException(404, "规则不存在：" + ruleId);
        }
        hitCounts.remove(ruleId);
        auditService.record(operator, "alert", "rule:" + ruleId,
                "success", enabled ? "启用规则" : "停用规则");
    }

    public void ack(Long eventId, String operator) {
        OpsAlertEvent event = store.selectRecentEvents(200).stream()
                .filter(item -> item.getEventId().equals(eventId))
                .findFirst()
                .orElseThrow(() -> new CustomException(404, "告警事件不存在：" + eventId));
        store.updateEventState(eventId, "acked", LocalDateTime.now());
        auditService.record(operator, "alert", "event:" + eventId, "success", "确认告警：" + event.getRuleName());
    }

    /** 发送一条测试消息，用于验证 webhook 是否通 */
    public String test() {
        boolean sent = notifyService.send("【运维告警测试】如果你看到这条消息，说明通知通道已打通。");
        if (sent) {
            return "测试消息已发送";
        }
        return notifyService.enabled() ? "发送失败，请检查 webhook 配置" : "未配置 webhook，消息只写入了日志";
    }

    /**
     * 每分钟评估一次（间隔可通过 ops.alert.evaluate-interval 调整）
     */
    @Scheduled(fixedDelayString = "${ops.alert.evaluate-interval:60000}", initialDelay = 30_000)
    public void evaluate() {
        List<OpsAlertRule> rules = store.selectEnabledAlertRules();
        if (rules.isEmpty()) {
            return;
        }
        List<OpsServerVO> servers = safeServers();
        List<OpsHealthVO> services = safeHealth();
        List<OpsCertVO> certs = safeCerts();
        int failedBackups = store.countFailedBackupsSince(LocalDateTime.now().minusDays(1));

        for (OpsAlertRule rule : rules) {
            try {
                Double value = currentValue(rule, servers, services, certs, failedBackups);
                if (value == null) {
                    continue;
                }
                boolean hit = hit(rule, value);
                int required = rule.getDurationMinutes() == null || rule.getDurationMinutes() <= 0
                        ? 1 : rule.getDurationMinutes();
                int count = hit ? hitCounts.merge(rule.getRuleId(), 1, Integer::sum) : 0;
                if (!hit) {
                    hitCounts.put(rule.getRuleId(), 0);
                }

                OpsAlertEvent active = store.selectActiveEvent(rule.getRuleId());
                if (hit && count >= required && active == null) {
                    fire(rule, value, required);
                } else if (!hit && active != null) {
                    recover(rule, active, value);
                }
            } catch (Exception e) {
                log.warn("[OpsAlert] 规则评估失败 rule={} error={}", rule.getRuleName(), e.getMessage());
            }
        }
    }

    /* ---------------- 内部方法 ---------------- */

    private void fire(OpsAlertRule rule, double value, int required) {
        String message = String.format("%s 当前值 %s，阈值 %s %s（连续 %d 分钟）",
                rule.getRuleName(), format(value), operatorText(rule.getOperator()), format(rule.getThreshold()), required);
        OpsAlertEvent event = new OpsAlertEvent();
        event.setRuleId(rule.getRuleId());
        event.setRuleName(rule.getRuleName());
        event.setLevel(rule.getLevel());
        event.setMetricValue(format(value));
        event.setState("firing");
        event.setMessage(message);
        event.setFiredAt(LocalDateTime.now());
        event.setUpdatedAt(LocalDateTime.now());
        store.insertAlertEvent(event);

        String content = String.format("【%s】%s\n规则：%s\n时间：%s",
                rule.getLevel(), message, rule.getMetric(), LocalDateTime.now().format(TIME_FORMAT));
        notifyService.send(content);
        log.warn("[OpsAlert] 触发告警 {}", message);
    }

    private void recover(OpsAlertRule rule, OpsAlertEvent event, double value) {
        store.updateEventState(event.getEventId(), "recovered", LocalDateTime.now());
        String content = String.format("【恢复】%s 已恢复正常，当前值 %s", rule.getRuleName(), format(value));
        notifyService.send(content);
        log.info("[OpsAlert] 告警恢复 {}", rule.getRuleName());
    }

    private Double currentValue(OpsAlertRule rule, List<OpsServerVO> servers, List<OpsHealthVO> services,
                                List<OpsCertVO> certs, int failedBackups) {
        String metric = rule.getMetric() == null ? "" : rule.getMetric();
        return switch (metric) {
            case "server.cpu" -> maxServer(servers, "cpu");
            case "server.ram" -> maxServer(servers, "ram");
            case "server.disk" -> maxServer(servers, "disk");
            case "service.down" -> Double.valueOf(services.stream()
                    .filter(item -> "down".equals(item.getStatus())).count());
            case "backup.failed" -> Double.valueOf(failedBackups);
            case "cert.daysLeft" -> certs.stream()
                    .filter(item -> item.getNotAfter() != null)
                    .mapToLong(OpsCertVO::getDaysLeft)
                    .min()
                    .stream()
                    .mapToObj(Double::valueOf)
                    .findFirst()
                    .orElse(null);
            default -> null;
        };
    }

    private Double maxServer(List<OpsServerVO> servers, String field) {
        List<OpsServerVO> online = servers.stream().filter(OpsServerVO::isRunning).toList();
        if (online.isEmpty()) {
            return null;
        }
        return online.stream().mapToDouble(item -> switch (field) {
            case "cpu" -> item.getCpu();
            case "ram" -> item.getRam();
            default -> item.getDisk();
        }).max().orElse(0);
    }

    private boolean hit(OpsAlertRule rule, double value) {
        double threshold = rule.getThreshold() == null ? 0 : rule.getThreshold();
        return switch (rule.getOperator() == null ? "gt" : rule.getOperator()) {
            case "lt" -> value < threshold;
            case "eq" -> Math.abs(value - threshold) < 0.0001;
            default -> value > threshold;
        };
    }

    private String operatorText(String operator) {
        return switch (operator == null ? "gt" : operator) {
            case "lt" -> "<";
            case "eq" -> "=";
            default -> ">";
        };
    }

    private String format(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.format("%.1f", value);
    }

    /* 采集失败不应该让整个评估挂掉 */

    private List<OpsServerVO> safeServers() {
        try {
            return serverService.listServers();
        } catch (Exception e) {
            log.warn("[OpsAlert] 服务器指标不可用: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private List<OpsHealthVO> safeHealth() {
        try {
            return monitorService.checkHealth();
        } catch (Exception e) {
            log.warn("[OpsAlert] 服务探活不可用: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    private List<OpsCertVO> safeCerts() {
        try {
            return monitorService.getCertificates();
        } catch (Exception e) {
            log.warn("[OpsAlert] 证书检查不可用: {}", e.getMessage());
            return new ArrayList<>();
        }
    }
}
