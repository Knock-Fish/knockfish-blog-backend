package com.knockfish.vo.ops;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 服务探活结果
 */
@Data
@Schema(description = "服务探活结果")
public class OpsHealthVO {
    @Schema(description = "服务名称", example = "MySQL")
    private String name;

    @Schema(description = "依赖类型", example = "数据库")
    private String kind;

    @Schema(description = "探活地址", example = "127.0.0.1:3306")
    private String address;

    /** up / degraded / down */
    @Schema(description = "状态", example = "up")
    private String status;

    @Schema(description = "探活耗时（毫秒）", example = "3")
    private long latency;

    @Schema(description = "版本号", example = "8.0.35")
    private String version;

    @Schema(description = "运行时长", example = "21 天 06 小时")
    private String uptime;

    @Schema(description = "检查时间", example = "15:30:12")
    private String checkedAt;

    @Schema(description = "异常信息")
    private String detail;
}
