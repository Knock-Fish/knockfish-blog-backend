package com.knockfish.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.knockfish.config.OpsProperties;
import com.knockfish.exception.CustomException;
import com.knockfish.vo.ops.OpsContainerVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 容器管理：直接调 docker CLI，不引入 docker-java（少一个依赖，行为与命令行一致）。
 *
 * <p>安全约束：
 * <ul>
 *   <li>只接受已存在的容器名，且名字必须匹配 {@code ^[a-zA-Z0-9][a-zA-Z0-9_.-]*$}</li>
 *   <li>只暴露 start / stop / restart / logs 四个动作，不做 run / rm / exec</li>
 * </ul>
 * 本机没装 Docker 时返回明确的"不可用"，而不是假装成功。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class OpsDockerService {

    private static final Pattern CONTAINER_NAME = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9_.-]*$");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OpsProperties props;
    private final OpsAuditService auditService;

    /** 环境探测：docker CLI 是否存在 */
    public boolean available() {
        try {
            CommandResult result = exec(List.of(props.getDocker().getCli(), "version", "--format", "{{.Server.Version}}"), 3000);
            return result.exitCode == 0 && StringUtils.hasText(result.output);
        } catch (Exception e) {
            return false;
        }
    }

    public Snapshot list() {
        if (!available()) {
            return new Snapshot(false, "未检测到可用的 Docker（命令行不可用或 Docker 未启动）", List.of());
        }
        try {
            Map<String, double[]> stats = collectStats();
            CommandResult ps = exec(List.of(props.getDocker().getCli(), "ps", "-a", "--format", "{{json .}}"), 5000);
            List<OpsContainerVO> list = new ArrayList<>();
            for (String line : ps.output.split("\n")) {
                if (!StringUtils.hasText(line)) continue;
                JsonNode node = MAPPER.readTree(line);
                String name = node.path("Names").asText();
                if (StringUtils.hasText(props.getDocker().getLabelFilter())
                        && !node.path("Labels").asText().contains(props.getDocker().getLabelFilter())) {
                    continue;
                }
                OpsContainerVO vo = new OpsContainerVO();
                vo.setId(shortId(node.path("ID").asText()));
                vo.setName(name);
                vo.setImage(node.path("Image").asText());
                vo.setState(node.path("State").asText());
                vo.setStatus(node.path("Status").asText());
                vo.setPorts(node.path("Ports").asText("—"));
                vo.setUptime(node.path("RunningFor").asText("—"));
                double[] usage = stats.get(name);
                vo.setCpu(usage == null ? -1 : usage[0]);
                vo.setMemoryMb(usage == null ? -1 : usage[1]);
                vo.setMemoryLimit(usage == null ? "—" : formatMb(usage[2]));
                list.add(vo);
            }
            return new Snapshot(true, "", list);
        } catch (Exception e) {
            log.warn("[OpsDocker] 读取容器列表失败: {}", e.getMessage());
            return new Snapshot(false, "读取容器列表失败：" + e.getMessage(), List.of());
        }
    }

    public String logs(String name, int tail) {
        String safeName = validate(name);
        int lines = Math.min(Math.max(tail, 10), 500);
        CommandResult result = exec(List.of(props.getDocker().getCli(), "logs", "--tail", String.valueOf(lines), safeName), 5000);
        return result.output + (StringUtils.hasText(result.error) ? "\n" + result.error : "");
    }

    public void action(String name, String action, String operator) {
        String safeName = validate(name);
        if (!props.getDocker().isAllowActions()) {
            throw new CustomException(400, "容器操作已被禁用（ops.docker.allow-actions=false）");
        }
        List<String> allowed = List.of("start", "stop", "restart");
        if (!allowed.contains(action)) {
            throw new CustomException(400, "不支持的操作：" + action);
        }
        CommandResult result = exec(List.of(props.getDocker().getCli(), action, safeName), 15000);
        boolean ok = result.exitCode == 0;
        auditService.record(operator, "docker", safeName, ok ? "success" : "failed",
                action + (ok ? " 成功" : " 失败：" + result.error));
        if (!ok) {
            throw new CustomException(500, "执行失败：" + trim(result.error));
        }
    }

    private String validate(String name) {
        if (!StringUtils.hasText(name) || !CONTAINER_NAME.matcher(name).matches()) {
            throw new CustomException(400, "非法的容器名");
        }
        return name;
    }

    /** docker stats 一次性采样，解析成 name -> [cpu%, memMb, limitMb] */
    private Map<String, double[]> collectStats() {
        Map<String, double[]> stats = new java.util.HashMap<>();
        try {
            CommandResult result = exec(List.of(props.getDocker().getCli(), "stats", "--no-stream",
                    "--format", "{{json .}}"), 8000);
            for (String line : result.output.split("\n")) {
                if (!StringUtils.hasText(line)) continue;
                JsonNode node = MAPPER.readTree(line);
                stats.put(node.path("Name").asText(), new double[]{
                        parsePercent(node.path("CPUPerc").asText("0%")),
                        parseMemoryMb(node.path("MemUsage").asText("0MiB / 0MiB")),
                        parseLimitMb(node.path("MemUsage").asText("0MiB / 0MiB"))
                });
            }
        } catch (Exception e) {
            log.debug("[OpsDocker] stats 采集失败: {}", e.getMessage());
        }
        return stats;
    }

    private CommandResult exec(List<String> command, long timeoutMillis) {
        try {
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.redirectErrorStream(false);
            Process process = builder.start();
            String output = read(process.getInputStream());
            String error = read(process.getErrorStream());
            if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                return new CommandResult(-1, output, "执行超时");
            }
            return new CommandResult(process.exitValue(), output, error);
        } catch (Exception e) {
            return new CommandResult(-1, "", e.getMessage());
        }
    }

    private String read(InputStream stream) throws java.io.IOException {
        StringBuilder builder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line).append('\n');
            }
        }
        return builder.toString();
    }

    private double parsePercent(String text) {
        try {
            return Double.parseDouble(text.replace("%", "").trim());
        } catch (Exception e) {
            return -1;
        }
    }

    private double parseMemoryMb(String text) {
        String used = text.split("/")[0].trim();
        return convertToMb(used);
    }

    private double parseLimitMb(String text) {
        String[] parts = text.split("/");
        return parts.length > 1 ? convertToMb(parts[1].trim()) : -1;
    }

    private double convertToMb(String value) {
        try {
            String number = value.replaceAll("[^0-9.]", "");
            double amount = Double.parseDouble(number);
            if (value.contains("GiB")) return amount * 1024;
            if (value.contains("KiB")) return amount / 1024;
            if (value.contains("B") && !value.contains("MiB")) return amount / 1024 / 1024;
            return amount;
        } catch (Exception e) {
            return -1;
        }
    }

    private String formatMb(double mb) {
        if (mb <= 0) return "—";
        return mb >= 1024 ? String.format("%.1f GB", mb / 1024) : Math.round(mb) + " MB";
    }

    private String shortId(String id) {
        return id.length() > 12 ? id.substring(0, 12) : id;
    }

    private String trim(String text) {
        if (text == null) return "";
        String one = text.replaceAll("\\s+", " ").trim();
        return one.length() > 200 ? one.substring(0, 200) : one;
    }

    private record CommandResult(int exitCode, String output, String error) {
    }

    /** 列表快照：可用性与容器列表一起返回，前端能在不可用时给明确提示 */
    public record Snapshot(boolean available, String message, List<OpsContainerVO> containers) {
    }
}
