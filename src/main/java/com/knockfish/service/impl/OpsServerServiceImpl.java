package com.knockfish.service.impl;

import com.knockfish.config.OpsProperties;
import com.knockfish.exception.CustomException;
import com.knockfish.service.OpsServerService;
import com.knockfish.service.impl.ops.LocalMetricCollector;
import com.knockfish.service.impl.ops.MetricSnapshot;
import com.knockfish.service.impl.ops.SshMetricCollector;
import com.knockfish.vo.ops.OpsServerVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 服务器监控实现。
 *
 * <p>采集策略是"读时采集 + 短时缓存"：不跑常驻采集线程，避免在几台连不上的机器上
 * 每 30 秒白发一堆超时；页面轮询时命中缓存就直接返回。
 *
 * <p>电源操作默认只允许"重启"，且只对 SSH 目标开放——本机重启等于把面板自己弄死，
 * 开关机则需要 IPMI 或云厂商 API，这里显式拒绝而不是给个假的成功。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class OpsServerServiceImpl implements OpsServerService {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final OpsProperties props;

    private final LocalMetricCollector localCollector = new LocalMetricCollector();
    private final SshMetricCollector sshCollector = new SshMetricCollector();
    private final Map<String, CachedSnapshot> cache = new ConcurrentHashMap<>();

    @Override
    public List<OpsServerVO> listServers() {
        return targets().stream().map(this::toVO).toList();
    }

    @Override
    public String power(String id, String action, String operator) {
        OpsProperties.ServerTarget target = targets().stream()
                .filter(item -> item.getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new CustomException(404, "服务器不存在：" + id));

        List<String> allowed = target.getPowerActions() == null ? List.of() : target.getPowerActions();
        if (!allowed.contains(action)) {
            throw new CustomException(400, "该服务器未开放「" + action + "」操作");
        }
        if ("local".equalsIgnoreCase(target.getMode())) {
            throw new CustomException(400, "本机不允许通过面板执行电源操作（会连带本服务一起下线）");
        }
        if (!"reboot".equals(action)) {
            throw new CustomException(400, "开机/关机需要 IPMI 或云厂商 API，当前仅支持重启");
        }

        String result = sshCollector.reboot(target, props.getSshTimeoutMillis());
        log.info("[OpsAudit] operator={} action={} server={} host={} result={}",
                operator, action, target.getId(), target.getHost(), result);
        return result;
    }

    /* ---------------- 内部方法 ---------------- */

    private List<OpsProperties.ServerTarget> targets() {
        List<OpsProperties.ServerTarget> configured = props.getServers().stream()
                .filter(OpsProperties.ServerTarget::isEnabled)
                .toList();
        if (!configured.isEmpty()) {
            return configured;
        }
        // 没配置远程机器时，至少把"应用所在主机"作为真实目标展示出来
        OpsProperties.ServerTarget local = new OpsProperties.ServerTarget();
        local.setId("local");
        local.setName("本机（应用服务器）");
        local.setEnv("local");
        local.setMode("local");
        local.setHost("127.0.0.1");
        local.setPowerActions(List.of());
        return List.of(local);
    }

    private OpsServerVO toVO(OpsProperties.ServerTarget target) {
        MetricSnapshot snapshot = snapshotOf(target);
        OpsServerVO vo = new OpsServerVO();
        vo.setId(target.getId());
        vo.setName(target.getName());
        vo.setEnv(target.getEnv());
        vo.setMode(target.getMode());
        vo.setIp("ssh".equalsIgnoreCase(target.getMode())
                ? target.getHost() + ":" + target.getPort()
                : target.getHost());
        vo.setPowerActions(target.getPowerActions() == null ? List.of() : target.getPowerActions());
        vo.setCollectedAt(snapshot.getCollectedAt().format(TIME_FORMAT));
        if (snapshot.isFailed()) {
            vo.setRunning(false);
            vo.setError(snapshot.getError());
            return vo;
        }
        vo.setRunning(true);
        vo.setCpu(snapshot.getCpu());
        vo.setRam(snapshot.getRam());
        vo.setSwap(snapshot.getSwap());
        vo.setDisk(snapshot.getDisk());
        vo.setMemUsedMb(snapshot.getMemUsedMb());
        vo.setMemTotalMb(snapshot.getMemTotalMb());
        vo.setDiskUsedGb(snapshot.getDiskUsedGb());
        vo.setDiskTotalGb(snapshot.getDiskTotalGb());
        vo.setUptime(snapshot.getUptime());
        return vo;
    }

    private MetricSnapshot snapshotOf(OpsProperties.ServerTarget target) {
        long now = System.currentTimeMillis();
        long ttl = Math.max(1, props.getMetricCacheSeconds()) * 1000L;
        CachedSnapshot cached = cache.get(target.getId());
        if (cached != null && now - cached.at < ttl) {
            return cached.snapshot;
        }
        MetricSnapshot snapshot = "ssh".equalsIgnoreCase(target.getMode())
                ? sshCollector.collect(target, props.getSshTimeoutMillis())
                : localCollector.collect();
        if (snapshot.isFailed()) {
            // 失败不缓存，下一次请求立刻重试，避免把故障状态固化 20 秒
            cache.remove(target.getId());
        } else {
            cache.put(target.getId(), new CachedSnapshot(snapshot, now));
        }
        return snapshot;
    }

    private record CachedSnapshot(MetricSnapshot snapshot, long at) {
    }
}
