package com.knockfish.service;

import com.knockfish.vo.ops.OpsServerVO;

import java.util.List;

/**
 * 服务器监控：采集 CPU / 内存 / SWAP / 磁盘，并提供受控的电源操作
 */
public interface OpsServerService {

    /** 采集所有已配置服务器的当前指标（带短时缓存） */
    List<OpsServerVO> listServers();

    /**
     * 电源操作
     *
     * @param id     服务器标识
     * @param action on / off / reboot
     * @param operator 操作人（用于审计日志）
     * @return 结果描述
     */
    String power(String id, String action, String operator);
}
