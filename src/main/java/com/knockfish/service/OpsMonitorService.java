package com.knockfish.service;

import com.knockfish.vo.ops.OpsCertVO;
import com.knockfish.vo.ops.OpsHealthVO;

import java.util.List;

/**
 * 运维监控：依赖探活与证书到期检查
 */
public interface OpsMonitorService {
    /**
     * 探活所有依赖（自身 + MySQL + Redis + 配置中的 TCP/HTTP 目标）
     */
    List<OpsHealthVO> checkHealth();

    /**
     * 检查配置中的所有域名证书剩余有效期（带缓存）
     */
    List<OpsCertVO> getCertificates();
}
