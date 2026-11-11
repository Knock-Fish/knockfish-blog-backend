package com.knockfish.controller.admin;

import com.knockfish.common.Result;
import com.knockfish.service.OpsLogService;
import com.knockfish.vo.ops.OpsLogFileVO;
import com.knockfish.vo.ops.OpsLogPageVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.File;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 运维管理 - 日志中心
 */
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/admin/ops/log")
@Tag(name = "运维日志", description = "只读查看 logback 落盘日志")
public class OpsLogAdminController {

    private final OpsLogService opsLogService;

    @GetMapping("/files")
    @Operation(summary = "日志文件列表", description = "列出 logs 目录下的 .log 文件，按修改时间倒序")
    @PreAuthorize("hasAuthority('PERMISSION_ops:log:view')")
    public Result<List<OpsLogFileVO>> files() {
        return Result.success(opsLogService.listFiles());
    }

    @GetMapping("/lines")
    @Operation(summary = "读取日志行", description = "从文件尾部倒序读取最近的匹配行，单次最多 scan 2MB")
    @PreAuthorize("hasAuthority('PERMISSION_ops:log:view')")
    public Result<OpsLogPageVO> lines(
            @Parameter(description = "文件名") @RequestParam String file,
            @Parameter(description = "级别过滤") @RequestParam(required = false) String level,
            @Parameter(description = "关键字") @RequestParam(required = false) String keyword,
            @Parameter(description = "最多返回行数") @RequestParam(required = false) Integer limit) {
        return Result.success(opsLogService.tail(file, level, keyword, limit));
    }

    @GetMapping("/download")
    @Operation(summary = "下载日志文件", description = "以附件形式下载指定日志文件")
    @PreAuthorize("hasAuthority('PERMISSION_ops:log:view')")
    public ResponseEntity<Resource> download(@Parameter(description = "文件名") @RequestParam String file) {
        File target = opsLogService.loadFile(file);
        String encoded = URLEncoder.encode(target.getName(), StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + encoded + "\"; filename*=UTF-8''" + encoded)
                .body(new FileSystemResource(target));
    }
}
