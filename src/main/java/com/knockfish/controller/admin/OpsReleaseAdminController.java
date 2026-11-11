package com.knockfish.controller.admin;

import com.knockfish.common.Result;
import com.knockfish.entity.ops.OpsReleaseRecord;
import com.knockfish.service.OpsReleaseService;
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
@RequestMapping("/api/admin/ops/releases")
@Tag(name = "运维发布", description = "白名单脚本驱动的发布与回滚")
public class OpsReleaseAdminController {

    private final OpsReleaseService releaseService;

    @GetMapping
    @Operation(summary = "发布记录")
    @PreAuthorize("hasAuthority('PERMISSION_ops:deploy:manage')")
    public Result<List<OpsReleaseRecord>> list() {
        return Result.success(releaseService.list());
    }

    @GetMapping("/state")
    @Operation(summary = "发布能力状态", description = "未配置脚本时 enabled=false，前端据此禁用按钮")
    @PreAuthorize("hasAuthority('PERMISSION_ops:deploy:manage')")
    public Result<Map<String, Object>> state() {
        return Result.success(Map.of("enabled", releaseService.enabled()));
    }

    @GetMapping("/{releaseId}")
    @Operation(summary = "发布详情（含日志）")
    @PreAuthorize("hasAuthority('PERMISSION_ops:deploy:manage')")
    public Result<OpsReleaseRecord> detail(@Parameter(description = "发布id") @PathVariable Long releaseId) {
        return Result.success(releaseService.detail(releaseId));
    }

    @PostMapping
    @Operation(summary = "触发发布/回滚", description = "action: deploy / rollback；回滚需指定 version")
    @PreAuthorize("hasAuthority('PERMISSION_ops:deploy:manage')")
    public Result<OpsReleaseRecord> trigger(@RequestParam(defaultValue = "deploy") String action,
                                           @RequestParam(required = false) String version) {
        return Result.success(releaseService.trigger(action, version, OpsUserUtils.currentUsername()));
    }
}
