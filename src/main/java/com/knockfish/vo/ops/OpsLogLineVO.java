package com.knockfish.vo.ops;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 单行日志（已按 logback pattern 拆分）
 */
@Data
@Schema(description = "日志行")
public class OpsLogLineVO {
    @Schema(description = "序号（按返回顺序自增）", example = "1")
    private int id;

    @Schema(description = "时间", example = "15:30:12.884")
    private String time;

    /** ERROR / WARN / INFO / DEBUG / TRACE */
    @Schema(description = "级别", example = "INFO")
    private String level;

    @Schema(description = "来源类名", example = "ServerMonitorService")
    private String source;

    @Schema(description = "日志内容")
    private String message;
}
