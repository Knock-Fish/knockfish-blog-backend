package com.knockfish.vo.ops;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 服务器实时指标
 */
@Data
@Schema(description = "服务器实时指标")
public class OpsServerVO {
    @Schema(description = "服务器标识", example = "local")
    private String id;

    @Schema(description = "名称", example = "本机（应用服务器）")
    private String name;

    /** develop / test / preview / online / local */
    @Schema(description = "环境标识", example = "local")
    private String env;

    /** local / ssh */
    @Schema(description = "采集方式", example = "local")
    private String mode;

    @Schema(description = "地址", example = "127.0.0.1")
    private String ip;

    @Schema(description = "是否在线", example = "true")
    private boolean running;

    @Schema(description = "CPU 使用率", example = "37")
    private int cpu;

    @Schema(description = "内存使用率", example = "62")
    private int ram;

    @Schema(description = "SWAP 使用率", example = "0")
    private int swap;

    @Schema(description = "磁盘使用率", example = "78")
    private int disk;

    @Schema(description = "已用内存 MB", example = "9820")
    private long memUsedMb;

    @Schema(description = "总内存 MB", example = "16384")
    private long memTotalMb;

    @Schema(description = "已用磁盘 GB", example = "312.4")
    private double diskUsedGb;

    @Schema(description = "总磁盘 GB", example = "476.9")
    private double diskTotalGb;

    @Schema(description = "运行时长", example = "3 天 04 小时")
    private String uptime;

    @Schema(description = "采集时间", example = "22:10:31")
    private String collectedAt;

    @Schema(description = "采集失败原因")
    private String error;

    @Schema(description = "允许的电源操作", example = "[\"reboot\"]")
    private List<String> powerActions;
}
