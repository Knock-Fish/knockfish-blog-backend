package com.knockfish.service.impl;

import com.knockfish.config.OpsProperties;
import com.knockfish.exception.CustomException;
import com.knockfish.service.OpsLogService;
import com.knockfish.vo.ops.OpsLogFileVO;
import com.knockfish.vo.ops.OpsLogLineVO;
import com.knockfish.vo.ops.OpsLogPageVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 日志读取实现。
 *
 * <p>只做两件安全相关的事，其余都是 IO：
 * <ol>
 *   <li>文件名白名单：只接受 {@code xxx.log} 形式的纯文件名，并且解析后必须仍位于日志目录内，
 *       挡住 {@code ../../private_key.pem} 这类目录穿越</li>
 *   <li>从尾部倒读并限制最大扫描字节数，避免 200MB 日志一次读进内存</li>
 * </ol>
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class OpsLogServiceImpl implements OpsLogService {

    /** 单次最多往回扫描 2MB，够看几千行，且不会把内存打满 */
    private static final long MAX_SCAN_BYTES = 2L * 1024 * 1024;
    private static final int MAX_FILES = 30;

    /** 与 logback 的 LOG_PATTERN 对应：时间 [线程] 级别 logger - 消息 */
    private static final Pattern LINE_PATTERN = Pattern.compile(
            "^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}\\.\\d{3}) \\[[^]]*] (TRACE|DEBUG|INFO|WARN|ERROR)\\s+([^\\s]+) - (.*)$"
    );
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DATE_TIME_FORMAT = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    private final OpsProperties props;

    @Override
    public List<OpsLogFileVO> listFiles() {
        Path dir = logDir();
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(dir)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".log"))
                    .sorted(Comparator.comparingLong(OpsLogServiceImpl::lastModified).reversed())
                    .limit(MAX_FILES)
                    .map(this::toFileVO)
                    .toList();
        } catch (Exception e) {
            log.warn("[OpsLog] 读取日志目录失败: {}", e.getMessage());
            return List.of();
        }
    }

    @Override
    public OpsLogPageVO tail(String file, String level, String keyword, Integer limit) {
        long start = System.nanoTime();
        Path path = resolve(file);
        int maxLines = Math.min(
                limit == null || limit <= 0 ? 200 : limit,
                Math.max(1, props.getLogMaxLines())
        );

        OpsLogPageVO result = new OpsLogPageVO();
        result.setFile(path.getFileName().toString());

        String levelFilter = StringUtils.hasText(level) ? level.trim().toUpperCase() : null;
        String keywordFilter = StringUtils.hasText(keyword) ? keyword.trim().toLowerCase() : null;

        boolean truncated = false;
        String text;
        try (RandomAccessFile raf = new RandomAccessFile(path.toFile(), "r")) {
            long size = raf.length();
            long from = Math.max(0, size - MAX_SCAN_BYTES);
            truncated = from > 0;
            byte[] buffer = new byte[(int) (size - from)];
            raf.seek(from);
            raf.readFully(buffer);
            text = new String(buffer, StandardCharsets.UTF_8);
            if (from > 0) {
                // 首行大概率被截断，丢掉
                int firstBreak = text.indexOf('\n');
                text = firstBreak >= 0 ? text.substring(firstBreak + 1) : "";
            }
        } catch (Exception e) {
            throw new CustomException(400, "读取日志失败：" + e.getMessage());
        }

        String[] rawLines = text.split("\n");
        List<OpsLogLineVO> collected = new ArrayList<>(maxLines);
        int id = 0;
        // 从尾部往前找，最新的日志排在最前
        for (int i = rawLines.length - 1; i >= 0 && collected.size() < maxLines; i--) {
            String raw = rawLines[i].stripTrailing();
            if (raw.isEmpty()) continue;
            OpsLogLineVO line = parse(raw);
            if (levelFilter != null && !levelFilter.equals(line.getLevel())) continue;
            if (keywordFilter != null) {
                String haystack = ((line.getSource() == null ? "" : line.getSource()) + " "
                        + (line.getMessage() == null ? "" : line.getMessage())).toLowerCase();
                if (!haystack.contains(keywordFilter)) continue;
            }
            line.setId(++id);
            collected.add(line);
        }

        result.setLines(collected);
        result.setSize(collected.size());
        result.setTruncated(truncated);
        result.setCost((System.nanoTime() - start) / 1_000_000);
        return result;
    }

    @Override
    public File loadFile(String file) {
        return resolve(file).toFile();
    }

    /* ---------------- 内部方法 ---------------- */

    private OpsLogLineVO parse(String raw) {
        OpsLogLineVO line = new OpsLogLineVO();
        Matcher matcher = LINE_PATTERN.matcher(raw);
        if (matcher.matches()) {
            line.setTime(matcher.group(1).substring(11));
            line.setLevel(matcher.group(2));
            line.setSource(shortName(matcher.group(3)));
            line.setMessage(matcher.group(4));
        } else {
            // 堆栈等续行：没有时间戳和级别，原样返回
            line.setTime("");
            line.setLevel("");
            line.setSource("");
            line.setMessage(raw);
        }
        return line;
    }

    /** com.knockfish.service.impl.Foo -> Foo，省得前端列太宽 */
    private String shortName(String logger) {
        int index = logger.lastIndexOf('.');
        return index >= 0 ? logger.substring(index + 1) : logger;
    }

    private OpsLogFileVO toFileVO(Path path) {
        OpsLogFileVO vo = new OpsLogFileVO();
        String name = path.getFileName().toString();
        vo.setKey(name);
        vo.setName(name);
        vo.setSize(formatSize(path));
        LocalDateTime modified = LocalDateTime.ofInstant(
                Instant.ofEpochMilli(lastModified(path)), ZoneId.systemDefault());
        vo.setUpdatedAt(modified.toLocalDate().equals(LocalDateTime.now().toLocalDate())
                ? modified.format(TIME_FORMAT)
                : modified.format(DATE_TIME_FORMAT));
        return vo;
    }

    private Path logDir() {
        return Paths.get(props.getLogDir()).toAbsolutePath().normalize();
    }

    /** 白名单校验：纯文件名 + 解析后仍在日志目录内 + 必须是 .log */
    private Path resolve(String file) {
        if (!StringUtils.hasText(file)) {
            throw new CustomException(400, "文件名不能为空");
        }
        String name = file.trim();
        if (name.contains("/") || name.contains("\\") || name.contains("..") || !name.endsWith(".log")) {
            throw new CustomException(400, "非法的日志文件名");
        }
        Path dir = logDir();
        Path path = dir.resolve(name).normalize();
        if (!path.startsWith(dir) || !Files.isRegularFile(path)) {
            throw new CustomException(400, "日志文件不存在：" + name);
        }
        return path;
    }

    private String formatSize(Path path) {
        try {
            double bytes = Files.size(path);
            if (bytes < 1024) return (long) bytes + " B";
            if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024);
            if (bytes < 1024L * 1024 * 1024) return String.format("%.1f MB", bytes / 1024 / 1024);
            return String.format("%.2f GB", bytes / 1024 / 1024 / 1024);
        } catch (Exception e) {
            return "—";
        }
    }

    private static long lastModified(Path path) {
        try {
            return Files.getLastModifiedTime(path).toMillis();
        } catch (Exception e) {
            return 0L;
        }
    }
}
