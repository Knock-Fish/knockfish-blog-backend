package com.knockfish.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 运维模块配置。
 *
 * <p>探活目标默认只包含本进程依赖的 MySQL / Redis 与自身，其他目标（Nginx、前端静态站、
 * 对象存储、证书）通过 application.yml 的 {@code ops.*} 追加，不配就不展示，避免页面上出现
 * 一堆"红点"却和实际环境无关。
 *
 * <pre>
 * ops:
 *   version: 0.0.1-SNAPSHOT
 *   timeout-millis: 500
 *   tcp-targets:
 *     - name: Nginx
 *       kind: 网关
 *       host: 127.0.0.1
 *       port: 80
 *   http-targets:
 *     - name: 前端静态站
 *       kind: 静态资源
 *       url: https://fishbarn.cn
 *   certificates:
 *     - domain: fishbarn.cn
 *       port: 443
 * </pre>
 */
@Data
@Component
@ConfigurationProperties(prefix = "ops")
public class OpsProperties {
    /** 展示用的服务版本号 */
    private String version = "0.0.1-SNAPSHOT";

    /** 探活超时（毫秒），任何一个目标卡住都不能拖垮接口 */
    private long timeoutMillis = 500;

    /** 延迟超过该值判定为降级 */
    private long degradedMillis = 200;

    /** 日志目录，相对启动工作目录，与 logback 的 LOG_PATH 保持一致 */
    private String logDir = "logs";

    /** 单次最多返回的日志行数 */
    private int logMaxLines = 500;

    /** 证书检查结果缓存秒数，避免每次打开页面都去握手 */
    private long certCacheSeconds = 600;

    private List<TcpTarget> tcpTargets = new ArrayList<>();

    private List<HttpTarget> httpTargets = new ArrayList<>();

    private List<CertTarget> certificates = new ArrayList<>();

    /** 指标缓存秒数，避免每次打开页面都去连一遍机器 */
    private long metricCacheSeconds = 20;

    /** SSH 连接与命令超时（毫秒） */
    private int sshTimeoutMillis = 3000;

    /**
     * 服务器监控目标；不配置时只采集本机（见 OpsServerServiceImpl）。
     * <pre>
     * ops:
     *   servers:
     *     - { id: dev, name: 开发服务器, env: develop, mode: ssh, host: 192.168.1.100,
     *         username: root, password: ${OPS_SSH_PASSWORD:}, power-actions: [reboot] }
     * </pre>
     */
    private List<ServerTarget> servers = new ArrayList<>();

    /** 告警 */
    private Alert alert = new Alert();

    /** 备份 */
    private Backup backup = new Backup();

    /** 容器 */
    private Docker docker = new Docker();

    /** 发布 */
    private Deploy deploy = new Deploy();

    @Data
    public static class Alert {
        /** 企业微信机器人 webhook，留空则只落库不推送 */
        private String webhookUrl = "";
        /** 评估间隔（毫秒），默认 60 秒 */
        private long evaluateInterval = 60_000;
    }

    @Data
    public static class Backup {
        /** mysqldump 可执行文件路径 */
        private String mysqldumpPath = "mysqldump";
        /** 备份文件落地目录（上传 R2 后本地是否保留由 keepLocal 决定） */
        private String dir = "backup";
        /** R2 对象前缀 */
        private String storagePrefix = "backup/db";
        /** 本地是否保留副本 */
        private boolean keepLocal = false;
        /** 超时（毫秒） */
        private long timeoutMillis = 300_000;
        /** 是否允许手动触发备份 */
        private boolean manualEnabled = true;
    }

    @Data
    public static class Docker {
        /** docker 可执行文件 */
        private String cli = "docker";
        /** 只展示带该 label 的容器，留空表示全部 */
        private String labelFilter = "";
        /** 是否允许启停容器 */
        private boolean allowActions = true;
    }

    @Data
    public static class Deploy {
        /** 发布脚本绝对路径，留空表示未启用发布 */
        private String scriptPath = "";
        /** 脚本工作目录 */
        private String workDir = "";
        /** 超时（毫秒） */
        private long timeoutMillis = 600_000;
        /** 是否允许通过面板触发 */
        private boolean enabled = false;
        /**
         * 发布结果目录：脚本把 &lt;releaseId&gt;.json 写到这里，后端轮询回填状态。
         * 之所以不靠退出码：发布脚本通常要重启后端自己，父进程一死就没人收结果了。
         * 留空则退回"按脚本退出码判定"的简单模式。
         */
        private String resultDir = "";
        /** 超过多少分钟还没结果文件就判失败 */
        private int stateTimeoutMinutes = 30;
    }

    @Data
    public static class ServerTarget {
        private String id;
        private String name;
        /** develop / test / preview / online / local */
        private String env = "local";
        /** local（采集本机） / ssh（远程采集） */
        private String mode = "local";
        private String host;
        private int port = 22;
        private String username;
        private String password;
        /** 私钥路径（可选，优先于密码） */
        private String privateKeyPath;
        /** 允许的电源操作：on / off / reboot；默认仅重启 */
        private List<String> powerActions = new ArrayList<>(List.of("reboot"));
        private boolean enabled = true;
    }

    @Data
    public static class TcpTarget {
        private String name;
        private String kind = "服务";
        private String host = "127.0.0.1";
        private int port;
    }

    @Data
    public static class HttpTarget {
        private String name;
        private String kind = "服务";
        private String url;
    }

    @Data
    public static class CertTarget {
        private String domain;
        private int port = 443;
    }
}
