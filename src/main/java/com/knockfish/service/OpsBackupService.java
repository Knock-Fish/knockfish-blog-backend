package com.knockfish.service;

import com.knockfish.config.OpsProperties;
import com.knockfish.config.R2FileConfig;
import com.knockfish.entity.ops.OpsBackupRecord;
import com.knockfish.exception.CustomException;
import com.knockfish.repository.OpsStoreRepository;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPOutputStream;

/**
 * 数据备份：mysqldump → gzip → R2，全过程异步执行并落库。
 *
 * <p>刻意不做"一键恢复"：恢复会覆盖生产库，误点一次就是事故。
 * 这里只提供下载，恢复必须人工在服务器上执行。
 */
@Service
@Slf4j
public class OpsBackupService {

    private static final DateTimeFormatter FILE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    private final OpsStoreRepository store;
    private final OpsProperties props;
    private final R2FileConfig r2Config;
    private final OpsAuditService auditService;
    private final S3Client s3Client;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "ops-backup");
        thread.setDaemon(true);
        return thread;
    });

    private final String jdbcUrl;
    private final String dbUsername;
    private final String dbPassword;

    public OpsBackupService(OpsStoreRepository store,
                            OpsProperties props,
                            R2FileConfig r2Config,
                            OpsAuditService auditService,
                            S3Client s3Client,
                            @Value("${spring.datasource.url}") String jdbcUrl,
                            @Value("${spring.datasource.username}") String dbUsername,
                            @Value("${spring.datasource.password:}") String dbPassword) {
        this.store = store;
        this.props = props;
        this.r2Config = r2Config;
        this.auditService = auditService;
        this.s3Client = s3Client;
        this.jdbcUrl = jdbcUrl;
        this.dbUsername = dbUsername;
        this.dbPassword = dbPassword;
    }

    public List<OpsBackupRecord> list() {
        return store.selectBackups(50);
    }

    /** 触发一次备份：立即返回"进行中"记录，实际执行在后台线程 */
    public OpsBackupRecord create(String operator) {
        if (!props.getBackup().isManualEnabled()) {
            throw new CustomException(400, "手动备份已被禁用（ops.backup.manual-enabled=false）");
        }
        OpsBackupRecord record = new OpsBackupRecord();
        record.setFileName("knockfish_blog_" + LocalDateTime.now().format(FILE_FORMAT) + ".sql.gz");
        record.setType("mysql");
        record.setStatus("running");
        record.setStartedAt(LocalDateTime.now());
        record.setOperator(operator);
        store.insertBackup(record);

        Long backupId = record.getBackupId();
        executor.submit(() -> runBackup(backupId, operator));
        return record;
    }

    public void delete(Long backupId, String operator) {
        OpsBackupRecord record = store.selectBackup(backupId);
        if (record == null) {
            throw new CustomException(404, "备份记录不存在");
        }
        if (record.getStorageKey() != null && StringUtils.hasText(r2Config.getBucketName())) {
            try {
                s3Client.deleteObject(builder -> builder.bucket(r2Config.getBucketName()).key(record.getStorageKey()));
            } catch (Exception e) {
                log.warn("[OpsBackup] 删除 R2 对象失败 key={} error={}", record.getStorageKey(), e.getMessage());
            }
        }
        store.deleteBackup(backupId);
        auditService.record(operator, "backup", record.getFileName(), "success", "删除备份记录");
    }

    /** 下载：优先内存/本地文件，否则从 R2 取流 */
    public DownloadTarget download(Long backupId) {
        OpsBackupRecord record = store.selectBackup(backupId);
        if (record == null) {
            throw new CustomException(404, "备份记录不存在");
        }
        if (!"success".equals(record.getStatus())) {
            throw new CustomException(400, "备份未成功，无法下载");
        }
        if (StringUtils.hasText(r2Config.getBucketName()) && record.getStorageKey() != null) {
            try {
                ResponseInputStream<GetObjectResponse> stream = s3Client.getObject(
                        GetObjectRequest.builder()
                                .bucket(r2Config.getBucketName())
                                .key(record.getStorageKey())
                                .build());
                return new DownloadTarget(record.getFileName(), stream);
            } catch (NoSuchKeyException e) {
                throw new CustomException(404, "R2 中找不到该备份文件");
            } catch (Exception e) {
                throw new CustomException(500, "下载失败：" + e.getMessage());
            }
        }
        throw new CustomException(400, "未配置 R2，无法下载");
    }

    public String restoreHint() {
        return "出于安全考虑，恢复必须人工执行：下载备份后使用 "
                + "gunzip -c <file>.sql.gz | mysql -u<user> -p <database> 恢复，恢复前请先做一次当前库的备份。";
    }

    /* ---------------- 执行体 ---------------- */

    private void runBackup(Long backupId, String operator) {
        long start = System.currentTimeMillis();
        OpsBackupRecord record = store.selectBackup(backupId);
        Path localFile = null;
        try {
            localFile = dumpToGzip(record.getFileName());
            long size = Files.size(localFile);
            String key = props.getBackup().getStoragePrefix() + "/" + record.getFileName();
            String storageKey = null;

            if (StringUtils.hasText(r2Config.getBucketName())) {
                s3Client.putObject(
                        PutObjectRequest.builder()
                                .bucket(r2Config.getBucketName())
                                .key(key)
                                .contentType("application/gzip")
                                .build(),
                        RequestBody.fromFile(localFile));
                storageKey = key;
            }

            record.setStatus("success");
            record.setSizeBytes(size);
            record.setStorageKey(storageKey);
            record.setMessage(storageKey == null ? "已生成本地备份（未配置 R2）" : "已上传 R2: " + key);
            auditService.record(operator, "backup", record.getFileName(), "success", record.getMessage());
        } catch (Exception e) {
            record.setStatus("failed");
            record.setMessage(trim(e.getMessage()));
            log.warn("[OpsBackup] 备份失败 file={} error={}", record.getFileName(), e.getMessage());
            auditService.record(operator, "backup", record.getFileName(), "failed", record.getMessage());
        } finally {
            record.setDurationMs(System.currentTimeMillis() - start);
            record.setFinishedAt(LocalDateTime.now());
            if (localFile != null && !props.getBackup().isKeepLocal()) {
                // 只有"成功且不要求保留本地"才删；失败时留着文件，否则这次备份等于白做
                if ("success".equals(record.getStatus())) {
                    try {
                        Files.deleteIfExists(localFile);
                    } catch (IOException ignored) {
                        // 删不掉就留着，不影响结果
                    }
                } else {
                    record.setMessage(trim(record.getMessage()) + "（本地副本已保留：" + localFile + "）");
                }
            }
            store.updateBackup(record);
        }
    }

    private Path dumpToGzip(String fileName) throws IOException, InterruptedException {
        Path dir = Paths.get(props.getBackup().getDir()).toAbsolutePath();
        Files.createDirectories(dir);
        Path gz = dir.resolve(fileName);
        Path raw = dir.resolve(fileName.replace(".gz", ""));

        List<String> command = List.of(
                props.getBackup().getMysqldumpPath(),
                "-h", host(),
                "-P", port(),
                "-u", dbUsername,
                dbPassword == null || dbPassword.isEmpty() ? "--skip-password" : "-p" + dbPassword,
                "--single-transaction",
                "--quick",
                "--no-tablespaces",
                "--default-character-set=utf8mb4",
                database()
        );
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.redirectOutput(raw.toFile());
        builder.redirectErrorStream(false);
        Process process = builder.start();

        StringBuilder errors = new StringBuilder();
        Thread errorReader = new Thread(() -> {
            try (InputStream err = process.getErrorStream()) {
                errors.append(new String(err.readAllBytes()));
            } catch (IOException ignored) {
                // 忽略
            }
        });
        errorReader.start();

        boolean finished = process.waitFor(props.getBackup().getTimeoutMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
        if (!finished) {
            process.destroyForcibly();
            throw new IOException("mysqldump 执行超时");
        }
        errorReader.join(2000);
        if (process.exitValue() != 0) {
            throw new IOException("mysqldump 失败：" + trim(errors.toString()));
        }

        try (OutputStream out = new GZIPOutputStream(new BufferedOutputStream(Files.newOutputStream(gz)));
             InputStream in = Files.newInputStream(raw)) {
            in.transferTo(out);
        } finally {
            Files.deleteIfExists(raw);
        }
        return gz;
    }

    private String host() {
        String url = jdbcUrl.replaceFirst("^jdbc:", "");
        String hostPart = url.substring(url.indexOf("//") + 2);
        String hostAndPort = hostPart.substring(0, hostPart.indexOf('/'));
        int colon = hostAndPort.indexOf(':');
        return colon > 0 ? hostAndPort.substring(0, colon) : hostAndPort;
    }

    private String port() {
        String url = jdbcUrl.replaceFirst("^jdbc:", "");
        String hostPart = url.substring(url.indexOf("//") + 2);
        String hostAndPort = hostPart.substring(0, hostPart.indexOf('/'));
        int colon = hostAndPort.indexOf(':');
        return colon > 0 ? hostAndPort.substring(colon + 1) : "3306";
    }

    private String database() {
        String url = jdbcUrl.replaceFirst("^jdbc:", "");
        String hostPart = url.substring(url.indexOf("//") + 2);
        String dbAndParams = hostPart.substring(hostPart.indexOf('/') + 1);
        int question = dbAndParams.indexOf('?');
        return question > 0 ? dbAndParams.substring(0, question) : dbAndParams;
    }

    private String trim(String message) {
        if (message == null) return "未知错误";
        String one = message.replaceAll("\\s+", " ").trim();
        return one.length() > 460 ? one.substring(0, 460) : one;
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }

    /** 下载目标：文件名 + 数据流 */
    public record DownloadTarget(String fileName, InputStream stream) {
    }
}
