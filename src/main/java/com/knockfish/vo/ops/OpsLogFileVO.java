package com.knockfish.vo.ops;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 日志文件条目
 */
@Data
@Schema(description = "日志文件条目")
public class OpsLogFileVO {
    /** 文件名，同时作为后续读取/下载的标识（后端会做白名单校验） */
    @Schema(description = "文件名", example = "all.log")
    private String key;

    @Schema(description = "展示名", example = "all.log")
    private String name;

    @Schema(description = "文件大小（可读）", example = "18.4 MB")
    private String size;

    @Schema(description = "最后修改时间", example = "15:30")
    private String updatedAt;
}
