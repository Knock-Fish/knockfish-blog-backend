package com.knockfish.repository;

import com.knockfish.entity.ops.OpsAlertEvent;
import com.knockfish.entity.ops.OpsAlertRule;
import com.knockfish.entity.ops.OpsAuditLog;
import com.knockfish.entity.ops.OpsBackupRecord;
import com.knockfish.entity.ops.OpsReleaseRecord;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 运维控制台的持久层。
 *
 * <p>这 5 张表都是运维模块自用的窄表、SQL 很短，所以集中在一个注解式 Mapper 里，
 * 不再拆 5 个 XML——找一条 SQL 不用在 XML 和接口之间来回跳。业务表仍按原有 XML 风格。
 */
@Mapper
public interface OpsStoreRepository {

    /* ---------------- 告警规则 ---------------- */

    @Select("SELECT * FROM ops_alert_rule ORDER BY rule_id")
    List<OpsAlertRule> selectAlertRules();

    @Select("SELECT * FROM ops_alert_rule WHERE enabled = 1 ORDER BY rule_id")
    List<OpsAlertRule> selectEnabledAlertRules();

    @Update("UPDATE ops_alert_rule SET enabled = #{enabled} WHERE rule_id = #{ruleId}")
    int updateRuleEnabled(@Param("ruleId") Long ruleId, @Param("enabled") int enabled);

    /* ---------------- 告警事件 ---------------- */

    @Insert("""
            INSERT INTO ops_alert_event (rule_id, rule_name, level, metric_value, state, message, fired_at, updated_at)
            VALUES (#{ruleId}, #{ruleName}, #{level}, #{metricValue}, #{state}, #{message}, #{firedAt}, #{updatedAt})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "eventId")
    int insertAlertEvent(OpsAlertEvent event);

    @Select("""
            SELECT * FROM ops_alert_event
            WHERE rule_id = #{ruleId} AND state IN ('firing', 'acked')
            ORDER BY event_id DESC LIMIT 1
            """)
    OpsAlertEvent selectActiveEvent(@Param("ruleId") Long ruleId);

    @Update("UPDATE ops_alert_event SET state = #{state}, updated_at = #{updatedAt} WHERE event_id = #{eventId}")
    int updateEventState(@Param("eventId") Long eventId, @Param("state") String state,
                         @Param("updatedAt") LocalDateTime updatedAt);

    @Select("SELECT * FROM ops_alert_event ORDER BY event_id DESC LIMIT #{limit}")
    List<OpsAlertEvent> selectRecentEvents(@Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM ops_alert_event WHERE state = 'firing'")
    int countFiringEvents();

    /* ---------------- 备份记录 ---------------- */

    @Insert("""
            INSERT INTO ops_backup (file_name, type, size_bytes, storage_key, status, duration_ms,
                                    started_at, finished_at, operator, message)
            VALUES (#{fileName}, #{type}, #{sizeBytes}, #{storageKey}, #{status}, #{durationMs},
                    #{startedAt}, #{finishedAt}, #{operator}, #{message})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "backupId")
    int insertBackup(OpsBackupRecord record);

    @Update("""
            UPDATE ops_backup SET status = #{status}, size_bytes = #{sizeBytes}, storage_key = #{storageKey},
                   duration_ms = #{durationMs}, finished_at = #{finishedAt}, message = #{message}
            WHERE backup_id = #{backupId}
            """)
    int updateBackup(OpsBackupRecord record);

    @Select("SELECT * FROM ops_backup ORDER BY backup_id DESC LIMIT #{limit}")
    List<OpsBackupRecord> selectBackups(@Param("limit") int limit);

    @Select("SELECT * FROM ops_backup WHERE backup_id = #{backupId}")
    OpsBackupRecord selectBackup(@Param("backupId") Long backupId);

    @Delete("DELETE FROM ops_backup WHERE backup_id = #{backupId}")
    int deleteBackup(@Param("backupId") Long backupId);

    @Select("SELECT COUNT(*) FROM ops_backup WHERE status = 'failed' AND started_at >= #{since}")
    int countFailedBackupsSince(@Param("since") LocalDateTime since);

    /* ---------------- 发布记录 ---------------- */

    @Insert("""
            INSERT INTO ops_release (version, env, branch, commit_hash, commit_message, action, status,
                                     operator, started_at, finished_at, duration_ms, log)
            VALUES (#{version}, #{env}, #{branch}, #{commitHash}, #{commitMessage}, #{action}, #{status},
                    #{operator}, #{startedAt}, #{finishedAt}, #{durationMs}, #{log})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "releaseId")
    int insertRelease(OpsReleaseRecord record);

    @Update("""
            UPDATE ops_release SET status = #{status}, finished_at = #{finishedAt},
                   duration_ms = #{durationMs}, log = #{log}
            WHERE release_id = #{releaseId}
            """)
    int updateRelease(OpsReleaseRecord record);

    @Select("SELECT release_id, version, env, branch, commit_hash, commit_message, action, status, operator, started_at, finished_at, duration_ms FROM ops_release ORDER BY release_id DESC LIMIT #{limit}")
    List<OpsReleaseRecord> selectReleases(@Param("limit") int limit);

    /** 轮询结果文件用：取所有早于 before 还在 running 的记录 */
    @Select("SELECT * FROM ops_release WHERE status = 'running' AND started_at < #{before} ORDER BY release_id")
    List<OpsReleaseRecord> selectRunningReleases(@Param("before") LocalDateTime before);

    @Select("SELECT * FROM ops_release WHERE release_id = #{releaseId}")
    OpsReleaseRecord selectRelease(@Param("releaseId") Long releaseId);

    /**
     * 后端重启会带走发布线程：执行中的记录再没机会被更新。
     * 发布的收尾由 OpsReleaseService#pollResults 处理（能回读脚本写出的结果文件），
     * 这里只保留备份的兜底清理。
     */
    @Update("""
            UPDATE ops_backup
               SET status = 'failed', finished_at = #{now},
                   message = CONCAT(IFNULL(message, ''), '（后端重启，执行结果未知）')
             WHERE status = 'running' AND started_at < #{before}
            """)
    int failStaleBackups(@Param("before") LocalDateTime before, @Param("now") LocalDateTime now);

    /* ---------------- 审计 ---------------- */

    @Insert("""
            INSERT INTO ops_audit_log (operator, action, target, result, detail, ip, created_at)
            VALUES (#{operator}, #{action}, #{target}, #{result}, #{detail}, #{ip}, #{createdAt})
            """)
    int insertAudit(OpsAuditLog log);

    @Select("SELECT * FROM ops_audit_log ORDER BY audit_id DESC LIMIT #{limit}")
    List<OpsAuditLog> selectAudits(@Param("limit") int limit);
}
