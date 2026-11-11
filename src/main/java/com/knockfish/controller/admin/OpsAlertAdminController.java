package com.knockfish.controller.admin;

import com.knockfish.common.Result;
import com.knockfish.entity.ops.OpsAlertEvent;
import com.knockfish.entity.ops.OpsAlertRule;
import com.knockfish.service.OpsAlertService;
import com.knockfish.utils.OpsUserUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/ops/alerts")
@Tag(name = "运维告警", description = "告警规则、事件与通知通道")
public class OpsAlertAdminController {

    private final OpsAlertService alertService;

    @GetMapping("/rules")
    @Operation(summary = "规则列表")
    @PreAuthorize("hasAuthority('PERMISSION_ops:alert:manage')")
    public Result<List<OpsAlertRule>> rules() {
        return Result.success(alertService.listRules());
    }

    @GetMapping("/events")
    @Operation(summary = "告警事件")
    @PreAuthorize("hasAuthority('PERMISSION_ops:alert:manage')")
    public Result<List<OpsAlertEvent>> events(
            @Parameter(description = "返回条数") @RequestParam(defaultValue = "50") int limit) {
        return Result.success(alertService.listEvents(limit));
    }

    @GetMapping("/channel")
    @Operation(summary = "通知通道状态")
    @PreAuthorize("hasAuthority('PERMISSION_ops:alert:manage')")
    public Result<Map<String, Object>> channel() {
        return Result.success(Map.of("webhookEnabled", alertService.notifyEnabled()));
    }

    @PostMapping("/rules/{ruleId}/toggle")
    @Operation(summary = "启用/停用规则")
    @PreAuthorize("hasAuthority('PERMISSION_ops:alert:manage')")
    public Result<String> toggleRule(@PathVariable Long ruleId, @RequestParam boolean enabled) {
        alertService.toggleRule(ruleId, enabled, OpsUserUtils.currentUsername());
        return Result.success(enabled ? "已启用" : "已停用");
    }

    @PostMapping("/events/{eventId}/ack")
    @Operation(summary = "确认告警")
    @PreAuthorize("hasAuthority('PERMISSION_ops:alert:manage')")
    public Result<String> ack(@PathVariable Long eventId) {
        alertService.ack(eventId, OpsUserUtils.currentUsername());
        return Result.success("已确认");
    }

    @PostMapping("/test")
    @Operation(summary = "发送测试告警")
    @PreAuthorize("hasAuthority('PERMISSION_ops:alert:manage')")
    public Result<String> test() {
        return Result.success(alertService.test());
    }
}
