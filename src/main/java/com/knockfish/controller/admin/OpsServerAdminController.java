package com.knockfish.controller.admin;

import com.knockfish.common.Result;
import com.knockfish.security.CustomUserDetails;
import com.knockfish.service.OpsServerService;
import com.knockfish.vo.ops.OpsServerVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 运维管理 - 服务器监控
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/ops/servers")
@Tag(name = "运维服务器", description = "服务器指标采集与电源操作")
public class OpsServerAdminController {

    private final OpsServerService opsServerService;

    @GetMapping
    @Operation(summary = "服务器指标", description = "采集 CPU/内存/SWAP/磁盘，带 20 秒缓存")
    @PreAuthorize("hasAuthority('PERMISSION_ops:server:manage')")
    public Result<List<OpsServerVO>> list() {
        return Result.success(opsServerService.listServers());
    }

    @PostMapping("/{id}/power")
    @Operation(summary = "电源操作", description = "当前仅对 SSH 目标开放重启，开关机需接 IPMI 或云 API")
    @PreAuthorize("hasAuthority('PERMISSION_ops:server:reboot')")
    public Result<String> power(
            @Parameter(description = "服务器标识") @PathVariable String id,
            @Parameter(description = "on / off / reboot") @RequestParam String action) {
        return Result.success(opsServerService.power(id, action, currentUsername()));
    }

    private String currentUsername() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof CustomUserDetails userDetails) {
            return userDetails.getUsername();
        }
        return "unknown";
    }
}
