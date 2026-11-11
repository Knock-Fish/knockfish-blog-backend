package com.knockfish.service.impl;

import com.knockfish.config.OpsProperties;
import com.knockfish.service.OpsMonitorService;
import com.knockfish.vo.ops.OpsCertVO;
import com.knockfish.vo.ops.OpsHealthVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.sql.DataSource;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

/**
 * 探活实现。
 *
 * <p>几条约定：
 * <ul>
 *   <li>所有探活都有硬超时，任何一个目标卡住都不能拖垮接口（R2/Nginx 抖动是常态）</li>
 *   <li>延迟超过 {@code ops.degraded-millis} 标为 degraded，但仍然是"活着"</li>
 *   <li>证书检查结果带缓存，避免每次打开页面都去握手</li>
 * </ul>
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class OpsMonitorServiceImpl implements OpsMonitorService {

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    private final DataSource dataSource;
    private final RedisConnectionFactory redisConnectionFactory;
    private final OpsProperties props;

    /** 进程启动时间，用于计算自身运行时长 */
    private final LocalDateTime startedAt = LocalDateTime.now();

    private volatile List<OpsCertVO> certCache = Collections.emptyList();
    private volatile long certCachedAt = 0L;

    @Override
    public List<OpsHealthVO> checkHealth() {
        List<OpsHealthVO> list = new ArrayList<>();
        list.add(probeSelf());
        list.add(probeMysql());
        list.add(probeRedis());

        for (OpsProperties.TcpTarget target : props.getTcpTargets()) {
            list.add(probeTcp(target));
        }
        for (OpsProperties.HttpTarget target : props.getHttpTargets()) {
            list.add(probeHttp(target));
        }
        return list;
    }

    /* ---------------- 自身 ---------------- */

    private OpsHealthVO probeSelf() {
        long start = System.nanoTime();
        OpsHealthVO vo = base("文章服务", "应用", "127.0.0.1:8081");
        vo.setVersion(props.getVersion());
        vo.setUptime(formatSeconds(Duration.between(startedAt, LocalDateTime.now()).getSeconds()));
        complete(vo, start);
        return vo;
    }

    /* ---------------- MySQL ---------------- */

    private OpsHealthVO probeMysql() {
        long start = System.nanoTime();
        OpsHealthVO vo = base("MySQL", "数据库", "");
        try (Connection conn = dataSource.getConnection()) {
            vo.setAddress(shortJdbcUrl(conn.getMetaData().getURL()));
            if (!conn.isValid(2)) {
                vo.setStatus("down");
                vo.setDetail("连接不可用");
                return vo;
            }
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT VERSION()")) {
                if (rs.next()) {
                    vo.setVersion(rs.getString(1));
                }
            }
            vo.setUptime("连接正常");
            complete(vo, start);
        } catch (Exception e) {
            fail(vo, e, start);
        }
        return vo;
    }

    /* ---------------- Redis ---------------- */

    private OpsHealthVO probeRedis() {
        long start = System.nanoTime();
        OpsHealthVO vo = base("Redis", "缓存", "127.0.0.1:6379");
        try (RedisConnection conn = redisConnectionFactory.getConnection()) {
            String pong = conn.ping();
            if (!"PONG".equalsIgnoreCase(pong)) {
                vo.setStatus("down");
                vo.setDetail("PING 返回 " + pong);
                return vo;
            }
            Properties info = conn.info("server");
            if (info != null) {
                vo.setVersion(info.getProperty("redis_version"));
                vo.setUptime(formatSeconds(parseLong(info.getProperty("uptime_in_seconds"))));
            }
            complete(vo, start);
        } catch (Exception e) {
            // RedisTemplate 抛的是 "Unable to connect to Redis"，对使用者没有信息量
            if (e.getMessage() != null && e.getMessage().contains("Unable to connect")) {
                vo.setStatus("down");
                vo.setLatency(elapsedMs(start));
                vo.setDetail("无法连接 Redis，请确认服务已启动且 6379 端口可用");
                log.warn("[OpsMonitor] Redis 连接失败: {}", e.getMessage());
                return vo;
            }
            fail(vo, e, start);
        }
        return vo;
    }

    /* ---------------- TCP / HTTP ---------------- */

    private OpsHealthVO probeTcp(OpsProperties.TcpTarget target) {
        long start = System.nanoTime();
        OpsHealthVO vo = base(target.getName(), target.getKind(),
                target.getHost() + ":" + target.getPort());
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(target.getHost(), target.getPort()),
                    (int) props.getTimeoutMillis());
            complete(vo, start);
        } catch (Exception e) {
            fail(vo, e, start);
        }
        return vo;
    }

    private OpsHealthVO probeHttp(OpsProperties.HttpTarget target) {
        long start = System.nanoTime();
        OpsHealthVO vo = base(target.getName(), target.getKind(), target.getUrl());
        try {
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(props.getTimeoutMillis()))
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(target.getUrl()))
                    .timeout(Duration.ofMillis(props.getTimeoutMillis()))
                    .GET()
                    .build();
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() >= 400) {
                vo.setStatus("down");
                vo.setDetail("HTTP " + response.statusCode());
                vo.setLatency(elapsedMs(start));
                return vo;
            }
            complete(vo, start);
        } catch (Exception e) {
            fail(vo, e, start);
        }
        return vo;
    }

    /* ---------------- 证书 ---------------- */

    @Override
    public List<OpsCertVO> getCertificates() {
        long now = System.currentTimeMillis();
        if (now - certCachedAt < props.getCertCacheSeconds() * 1000L && !certCache.isEmpty()) {
            return certCache;
        }
        List<OpsCertVO> list = new ArrayList<>();
        for (OpsProperties.CertTarget target : props.getCertificates()) {
            list.add(checkCertificate(target));
        }
        certCache = list;
        certCachedAt = now;
        return list;
    }

    private OpsCertVO checkCertificate(OpsProperties.CertTarget target) {
        OpsCertVO vo = new OpsCertVO();
        vo.setDomain(target.getDomain());
        try (SSLSocket socket = (SSLSocket) SSLSocketFactory.getDefault().createSocket()) {
            socket.connect(new InetSocketAddress(target.getDomain(), target.getPort()),
                    (int) props.getTimeoutMillis());
            socket.startHandshake();
            Certificate[] chain = socket.getSession().getPeerCertificates();
            if (chain.length == 0 || !(chain[0] instanceof X509Certificate cert)) {
                vo.setDetail("未取到证书链");
                return vo;
            }
            vo.setIssuer(cert.getIssuerX500Principal().getName());
            LocalDateTime expireAt = LocalDateTime.ofInstant(
                    cert.getNotAfter().toInstant(), ZoneId.systemDefault());
            vo.setNotAfter(expireAt.format(DATE_FORMAT));
            vo.setDaysLeft(Duration.between(LocalDateTime.now(), expireAt).toDays());
        } catch (Exception e) {
            log.warn("[OpsMonitor] 证书检查失败 domain={} error={}", target.getDomain(), e.getMessage());
            vo.setDetail(e.getMessage());
        }
        return vo;
    }

    /* ---------------- 工具 ---------------- */

    private OpsHealthVO base(String name, String kind, String address) {
        OpsHealthVO vo = new OpsHealthVO();
        vo.setName(name);
        vo.setKind(kind);
        vo.setAddress(address);
        vo.setStatus("up");
        vo.setCheckedAt(LocalDateTime.now().format(TIME_FORMAT));
        return vo;
    }

    /** 探活成功：按时延判定 up / degraded */
    private void complete(OpsHealthVO vo, long startNano) {
        long cost = elapsedMs(startNano);
        vo.setLatency(cost);
        vo.setStatus(cost > props.getDegradedMillis() ? "degraded" : "up");
    }

    private void fail(OpsHealthVO vo, Exception e, long startNano) {
        vo.setStatus("down");
        vo.setLatency(elapsedMs(startNano));
        vo.setDetail(StringUtils.hasText(e.getMessage()) ? e.getMessage() : e.getClass().getSimpleName());
        log.warn("[OpsMonitor] 探活失败 {} : {}", vo.getName(), e.getMessage());
    }

    private String shortJdbcUrl(String url) {
        if (!StringUtils.hasText(url)) return "unknown";
        // jdbc:mysql://localhost:3306/knockfish_blog?xxx -> localhost:3306/knockfish_blog
        return url.replaceFirst("^jdbc:", "")
                .replaceFirst("^[a-zA-Z0-9]+://", "")
                .split("\\?")[0];
    }

    private long elapsedMs(long startNano) {
        return Math.max(0, (System.nanoTime() - startNano) / 1_000_000);
    }

    private long parseLong(String value) {
        try {
            return Long.parseLong(value);
        } catch (Exception e) {
            return 0;
        }
    }

    private String formatSeconds(long seconds) {
        if (seconds <= 0) return "—";
        long days = seconds / 86400;
        long hours = (seconds % 86400) / 3600;
        if (days > 0) return days + " 天 " + String.format("%02d", hours) + " 小时";
        long minutes = (seconds % 3600) / 60;
        return hours + " 小时 " + minutes + " 分";
    }
}
