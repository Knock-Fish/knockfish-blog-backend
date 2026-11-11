package com.knockfish.service;

import com.knockfish.vo.ops.OpsLogFileVO;
import com.knockfish.vo.ops.OpsLogPageVO;

import java.io.File;
import java.util.List;

/**
 * 运维日志中心：只读访问 logback 落盘的日志文件
 */
public interface OpsLogService {

    /** 日志目录下的文件列表（按修改时间倒序） */
    List<OpsLogFileVO> listFiles();

    /**
     * 从文件尾部倒序读取，返回最近的匹配行
     *
     * @param file    文件名（仅文件名，不接受路径）
     * @param level   级别过滤，可为空
     * @param keyword 关键字过滤（内容或类名），可为空
     * @param limit   最多返回行数
     */
    OpsLogPageVO tail(String file, String level, String keyword, Integer limit);

    /** 获取用于下载的文件句柄（已做白名单校验） */
    File loadFile(String file);
}
