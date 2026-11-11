package com.knockfish.vo.ops;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * Docker 容器概览
 */
@Data
@Schema(description = "容器概览")
public class OpsContainerVO {
    @Schema(description = "容器 ID（短）")
    private String id;

    @Schema(description = "容器名")
    private String name;

    @Schema(description = "镜像")
    private String image;

    /** running / exited / paused */
    @Schema(description = "状态")
    private String state;

    @Schema(description = "状态描述")
    private String status;

    @Schema(description = "CPU 占用百分比，未知为 -1")
    private double cpu;

    @Schema(description = "内存占用（MB），未知为 -1")
    private double memoryMb;

    @Schema(description = "内存上限描述")
    private String memoryLimit;

    @Schema(description = "端口映射")
    private String ports;

    @Schema(description = "运行时长/退出时间")
    private String uptime;
}
