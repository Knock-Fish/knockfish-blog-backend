package com.knockfish.controller.admin;

import com.knockfish.common.Result;
import com.knockfish.service.OpsMonitorService;
import com.knockfish.vo.ops.OpsCertVO;
import com.knockfish.vo.ops.OpsHealthVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 运维管理 - 服务状态
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/ops")
@Tag(name = "运维监控", description = "依赖探活与证书到期")
public class OpsMonitorAdminController {

    private final OpsMonitorService opsMonitorService;

    @GetMapping("/health")
    @Operation(summary = "依赖探活", description = "探测 MySQL / Redis 及配置中的 TCP、HTTP 目标")
    @PreAuthorize("hasAuthority('PERMISSION_ops:service:manage')")
    public Result<List<OpsHealthVO>> health() {
        return Result.success(opsMonitorService.checkHealth());
    }

    @GetMapping("/certificates")
    @Operation(summary = "证书到期检查", description = "检查配置中域名的 HTTPS 证书剩余天数，结果缓存 10 分钟")
    @PreAuthorize("hasAuthority('PERMISSION_ops:service:manage')")
    public Result<List<OpsCertVO>> certificates() {
        return Result.success(opsMonitorService.getCertificates());
    }
}
