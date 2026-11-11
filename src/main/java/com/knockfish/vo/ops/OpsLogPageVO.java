package com.knockfish.vo.ops;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 日志读取结果
 */
@Data
@Schema(description = "日志读取结果")
public class OpsLogPageVO {
    @Schema(description = "文件名", example = "all.log")
    private String file;

    @Schema(description = "匹配到的行")
    private List<OpsLogLineVO> lines;

    @Schema(description = "本次实际返回行数", example = "200")
    private int size;

    @Schema(description = "是否因为达到上限而截断（更早的行未读取）", example = "true")
    private boolean truncated;

    @Schema(description = "扫描耗时（毫秒）", example = "12")
    private long cost;
}
