package com.knockfish.controller.admin;

import com.knockfish.common.Result;
import com.knockfish.entity.ops.OpsBackupRecord;
import com.knockfish.service.OpsBackupService;
import com.knockfish.utils.OpsUserUtils;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/ops/backups")
@Tag(name = "运维备份", description = "mysqldump + R2 归档")
public class OpsBackupAdminController {

    private final OpsBackupService backupService;

    @GetMapping
    @Operation(summary = "备份记录")
    @PreAuthorize("hasAuthority('PERMISSION_ops:backup:manage')")
    public Result<List<OpsBackupRecord>> list() {
        return Result.success(backupService.list());
    }

    @PostMapping
    @Operation(summary = "立即备份", description = "异步执行，返回进行中的记录")
    @PreAuthorize("hasAuthority('PERMISSION_ops:backup:manage')")
    public Result<OpsBackupRecord> create() {
        return Result.success(backupService.create(OpsUserUtils.currentUsername()));
    }

    @DeleteMapping("/{backupId}")
    @Operation(summary = "删除备份")
    @PreAuthorize("hasAuthority('PERMISSION_ops:backup:manage')")
    public Result<String> delete(@PathVariable Long backupId) {
        backupService.delete(backupId, OpsUserUtils.currentUsername());
        return Result.success("已删除");
    }

    @GetMapping("/{backupId}/download")
    @Operation(summary = "下载备份")
    @PreAuthorize("hasAuthority('PERMISSION_ops:backup:manage')")
    public ResponseEntity<InputStreamResource> download(@Parameter(description = "备份id") @PathVariable Long backupId) {
        var target = backupService.download(backupId);
        String encoded = URLEncoder.encode(target.fileName(), StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + encoded + "\"; filename*=UTF-8''" + encoded)
                .body(new InputStreamResource(target.stream()));
    }

    @GetMapping("/restore-hint")
    @Operation(summary = "恢复说明", description = "恢复必须人工执行，接口只返回操作指引")
    @PreAuthorize("hasAuthority('PERMISSION_ops:backup:manage')")
    public Result<String> restoreHint() {
        return Result.success(backupService.restoreHint());
    }
}
