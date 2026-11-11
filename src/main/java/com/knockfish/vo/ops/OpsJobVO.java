package com.knockfish.vo.ops;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 定时任务（来自 ScheduledTaskHolder，非数据库）
 */
@Data
@Schema(description = "定时任务")
public class OpsJobVO {
    @Schema(description = "任务标识（runnable 的类.方法）")
    private String name;

    @Schema(description = "展示名")
    private String label;

    /** cron / fixedDelay / fixedRate */
    @Schema(description = "调度类型")
    private String type;

    @Schema(description = "cron 表达式或间隔描述")
    private String expression;

    @Schema(description = "下次执行时间")
    private String nextRun;

    @Schema(description = "是否启用（未取消）")
    private boolean enabled;

    @Schema(description = "上次执行时间（仅记录手动触发）")
    private String lastRun;

    @Schema(description = "上次耗时毫秒")
    private Long lastDurationMs;

    /** success / failed / running */
    @Schema(description = "上次结果")
    private String lastResult;

    @Schema(description = "上次异常信息")
    private String lastMessage;
}
