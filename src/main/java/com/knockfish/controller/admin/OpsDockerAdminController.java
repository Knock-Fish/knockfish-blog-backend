package com.knockfish.controller.admin;

import com.knockfish.common.Result;
import com.knockfish.service.OpsDockerService;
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

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/ops/docker")
@Tag(name = "运维容器", description = "容器列表、日志与启停")
public class OpsDockerAdminController {

    private final OpsDockerService dockerService;

    @GetMapping("/containers")
    @Operation(summary = "容器列表", description = "未安装 Docker 时 available=false 并给出原因")
    @PreAuthorize("hasAuthority('PERMISSION_ops:docker:manage')")
    public Result<OpsDockerService.Snapshot> containers() {
        return Result.success(dockerService.list());
    }

    @GetMapping("/containers/{name}/logs")
    @Operation(summary = "容器日志")
    @PreAuthorize("hasAuthority('PERMISSION_ops:docker:manage')")
    public Result<String> logs(@PathVariable String name,
                              @RequestParam(defaultValue = "200") int tail) {
        return Result.success(dockerService.logs(name, tail));
    }

    @PostMapping("/containers/{name}/{action}")
    @Operation(summary = "容器操作", description = "action: start / stop / restart")
    @PreAuthorize("hasAuthority('PERMISSION_ops:docker:manage')")
    public Result<String> action(@PathVariable String name, @PathVariable String action) {
        dockerService.action(name, action, OpsUserUtils.currentUsername());
        return Result.success("已执行 " + action);
    }
}
