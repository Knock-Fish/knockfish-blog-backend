package com.knockfish.service;

import com.knockfish.config.OpsProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 告警通知：目前接企业微信群机器人（一个 POST 就够）。
 *
 * <p>没配 webhook 时只记日志不报错——本地开发没有机器人，不该因此让评估任务失败。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class OpsNotifyService {

    private final OpsProperties props;

    public boolean enabled() {
        return StringUtils.hasText(props.getAlert().getWebhookUrl());
    }

    public boolean send(String content) {
        if (!enabled()) {
            log.info("[OpsAlert] 未配置 webhook，告警内容：{}", content);
            return false;
        }
        try {
            String payload = "{\"msgtype\":\"text\",\"text\":{\"content\":"
                    + quote(content) + "}}";
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(3))
                    .build();
            HttpRequest request = HttpRequest.newBuilder(URI.create(props.getAlert().getWebhookUrl()))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                log.warn("[OpsAlert] 通知发送失败 status={} body={}", response.statusCode(), response.body());
                return false;
            }
            return true;
        } catch (Exception e) {
            log.warn("[OpsAlert] 通知发送异常: {}", e.getMessage());
            return false;
        }
    }

    private String quote(String text) {
        String escaped = text.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "");
        return "\"" + escaped + "\"";
    }
}
