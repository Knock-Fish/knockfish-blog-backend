package com.knockfish.controller.admin;

import com.knockfish.common.Result;
import com.knockfish.service.OpsJobService;
import com.knockfish.vo.ops.OpsJobVO;
import com.knockfish.utils.OpsUserUtils;
import com.knockfish.service.OpsAuditService;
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

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/ops/jobs")
@Tag(name = "运维定时任务", description = "读取 @Scheduled 任务并支持手动触发/启停")
public class OpsJobAdminController {

    private final OpsJobService jobService;
    private final OpsAuditService auditService;

    @GetMapping
    @Operation(summary = "任务列表")
    @PreAuthorize("hasAuthority('PERMISSION_ops:job:manage')")
    public Result<List<OpsJobVO>> list() {
        return Result.success(jobService.listJobs());
    }

    @PostMapping("/{name}/trigger")
    @Operation(summary = "立即执行一次")
    @PreAuthorize("hasAuthority('PERMISSION_ops:job:manage')")
    public Result<String> trigger(@Parameter(description = "任务标识") @PathVariable String name) {
        jobService.trigger(name);
        auditService.record(OpsUserUtils.currentUsername(), "job", name, "success", "手动触发任务");
        return Result.success("已提交执行");
    }

    @PostMapping("/{name}/toggle")
    @Operation(summary = "启用/停用")
    @PreAuthorize("hasAuthority('PERMISSION_ops:job:manage')")
    public Result<String> toggle(@PathVariable String name, @RequestParam boolean enabled) {
        jobService.toggle(name, enabled);
        auditService.record(OpsUserUtils.currentUsername(), "job", name, "success",
                enabled ? "启用任务" : "停用任务");
        return Result.success(enabled ? "已启用" : "已停用");
    }
}
