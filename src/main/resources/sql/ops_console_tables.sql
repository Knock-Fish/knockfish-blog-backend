-- =============================================================
-- 运维管理：告警 / 备份 / 发布 / 审计 相关表
-- 可重复执行（IF NOT EXISTS）
-- =============================================================

SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS `ops_alert_rule` (
  `rule_id` bigint UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '规则id',
  `rule_name` varchar(100) NOT NULL COMMENT '规则名称',
  `metric` varchar(64) NOT NULL COMMENT '指标：server.cpu / server.ram / server.disk / service.down / backup.failed / cert.daysLeft',
  `target` varchar(64) DEFAULT NULL COMMENT '目标服务器id，空或*表示全部',
  `operator` varchar(8) NOT NULL DEFAULT 'gt' COMMENT 'gt / lt / eq',
  `threshold` double NOT NULL COMMENT '阈值',
  `duration_minutes` int NOT NULL DEFAULT 0 COMMENT '连续满足多少分钟才告警',
  `channels` varchar(100) NOT NULL DEFAULT 'wechat' COMMENT '通知通道，逗号分隔',
  `level` varchar(8) NOT NULL DEFAULT 'P1' COMMENT 'P0/P1/P2',
  `enabled` tinyint NOT NULL DEFAULT 1,
  `create_time` datetime NOT NULL COMMENT '创建时间',
  PRIMARY KEY (`rule_id`)
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '运维告警规则';

CREATE TABLE IF NOT EXISTS `ops_alert_event` (
  `event_id` bigint UNSIGNED NOT NULL AUTO_INCREMENT,
  `rule_id` bigint UNSIGNED NOT NULL,
  `rule_name` varchar(100) NOT NULL,
  `level` varchar(8) NOT NULL,
  `metric_value` varchar(64) DEFAULT NULL COMMENT '触发时的指标值',
  `state` varchar(16) NOT NULL DEFAULT 'firing' COMMENT 'firing / acked / recovered',
  `message` varchar(500) DEFAULT NULL,
  `fired_at` datetime NOT NULL,
  `updated_at` datetime NOT NULL,
  PRIMARY KEY (`event_id`),
  KEY `idx_rule_state` (`rule_id`, `state`)
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '运维告警事件';

CREATE TABLE IF NOT EXISTS `ops_backup` (
  `backup_id` bigint UNSIGNED NOT NULL AUTO_INCREMENT,
  `file_name` varchar(200) NOT NULL,
  `type` varchar(32) NOT NULL COMMENT 'mysql / redis / files',
  `size_bytes` bigint DEFAULT 0,
  `storage_key` varchar(300) DEFAULT NULL COMMENT 'R2 对象键',
  `status` varchar(16) NOT NULL COMMENT 'running / success / failed',
  `duration_ms` bigint DEFAULT 0,
  `started_at` datetime NOT NULL,
  `finished_at` datetime DEFAULT NULL,
  `operator` varchar(64) DEFAULT NULL,
  `message` varchar(500) DEFAULT NULL,
  PRIMARY KEY (`backup_id`),
  KEY `idx_started` (`started_at`)
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '运维备份记录';

CREATE TABLE IF NOT EXISTS `ops_release` (
  `release_id` bigint UNSIGNED NOT NULL AUTO_INCREMENT,
  `version` varchar(64) NOT NULL,
  `env` varchar(16) NOT NULL DEFAULT 'prod' COMMENT 'prod / preview / test',
  `branch` varchar(64) DEFAULT NULL,
  `commit_hash` varchar(64) DEFAULT NULL,
  `commit_message` varchar(300) DEFAULT NULL,
  `action` varchar(16) NOT NULL DEFAULT 'deploy' COMMENT 'deploy / rollback',
  `status` varchar(16) NOT NULL COMMENT 'running / success / failed',
  `operator` varchar(64) DEFAULT NULL,
  `started_at` datetime NOT NULL,
  `finished_at` datetime DEFAULT NULL,
  `duration_ms` bigint DEFAULT 0,
  `log` text,
  PRIMARY KEY (`release_id`),
  KEY `idx_started` (`started_at`)
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '运维发布记录';

CREATE TABLE IF NOT EXISTS `ops_audit_log` (
  `audit_id` bigint UNSIGNED NOT NULL AUTO_INCREMENT,
  `operator` varchar(64) DEFAULT NULL,
  `action` varchar(64) NOT NULL COMMENT 'power / deploy / rollback / backup / restore / docker / alert',
  `target` varchar(128) DEFAULT NULL,
  `result` varchar(16) NOT NULL DEFAULT 'success' COMMENT 'success / failed',
  `detail` varchar(500) DEFAULT NULL,
  `ip` varchar(64) DEFAULT NULL,
  `created_at` datetime NOT NULL,
  PRIMARY KEY (`audit_id`),
  KEY `idx_created` (`created_at`)
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci COMMENT = '运维操作审计';

-- 初始告警规则（已存在则跳过，用 rule_name 去重）
INSERT INTO `ops_alert_rule` (`rule_name`, `metric`, `target`, `operator`, `threshold`, `duration_minutes`, `channels`, `level`, `enabled`, `create_time`)
SELECT * FROM (SELECT
  'CPU 持续过高' AS a, 'server.cpu' AS b, '*' AS c, 'gt' AS d, 85 AS e, 5 AS f, 'wechat' AS g, 'P1' AS h, 1 AS i, NOW() AS j
) t WHERE NOT EXISTS (SELECT 1 FROM `ops_alert_rule` WHERE `rule_name` = 'CPU 持续过高');

INSERT INTO `ops_alert_rule` (`rule_name`, `metric`, `target`, `operator`, `threshold`, `duration_minutes`, `channels`, `level`, `enabled`, `create_time`)
SELECT * FROM (SELECT
  '内存接近上限' AS a, 'server.ram' AS b, '*' AS c, 'gt' AS d, 90 AS e, 3 AS f, 'wechat' AS g, 'P1' AS h, 1 AS i, NOW() AS j
) t WHERE NOT EXISTS (SELECT 1 FROM `ops_alert_rule` WHERE `rule_name` = '内存接近上限');

INSERT INTO `ops_alert_rule` (`rule_name`, `metric`, `target`, `operator`, `threshold`, `duration_minutes`, `channels`, `level`, `enabled`, `create_time`)
SELECT * FROM (SELECT
  '磁盘空间不足' AS a, 'server.disk' AS b, '*' AS c, 'gt' AS d, 90 AS e, 0 AS f, 'wechat' AS g, 'P0' AS h, 1 AS i, NOW() AS j
) t WHERE NOT EXISTS (SELECT 1 FROM `ops_alert_rule` WHERE `rule_name` = '磁盘空间不足');

INSERT INTO `ops_alert_rule` (`rule_name`, `metric`, `target`, `operator`, `threshold`, `duration_minutes`, `channels`, `level`, `enabled`, `create_time`)
SELECT * FROM (SELECT
  '依赖服务不可用' AS a, 'service.down' AS b, '*' AS c, 'gt' AS d, 0 AS e, 1 AS f, 'wechat' AS g, 'P0' AS h, 1 AS i, NOW() AS j
) t WHERE NOT EXISTS (SELECT 1 FROM `ops_alert_rule` WHERE `rule_name` = '依赖服务不可用');

INSERT INTO `ops_alert_rule` (`rule_name`, `metric`, `target`, `operator`, `threshold`, `duration_minutes`, `channels`, `level`, `enabled`, `create_time`)
SELECT * FROM (SELECT
  '二十四小时内存在备份失败' AS a, 'backup.failed' AS b, '*' AS c, 'gt' AS d, 0 AS e, 0 AS f, 'wechat' AS g, 'P1' AS h, 1 AS i, NOW() AS j
) t WHERE NOT EXISTS (SELECT 1 FROM `ops_alert_rule` WHERE `rule_name` = '二十四小时内存在备份失败');

INSERT INTO `ops_alert_rule` (`rule_name`, `metric`, `target`, `operator`, `threshold`, `duration_minutes`, `channels`, `level`, `enabled`, `create_time`)
SELECT * FROM (SELECT
  '证书剩余不足 15 天' AS a, 'cert.daysLeft' AS b, '*' AS c, 'lt' AS d, 15 AS e, 0 AS f, 'wechat' AS g, 'P1' AS h, 1 AS i, NOW() AS j
) t WHERE NOT EXISTS (SELECT 1 FROM `ops_alert_rule` WHERE `rule_name` = '证书剩余不足 15 天');
