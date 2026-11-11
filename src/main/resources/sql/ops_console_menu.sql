-- =============================================================
-- 运维管理：P0 / P1 演示页面菜单
-- 依赖：ops_server_menu.sql 已执行（父级目录 permission_id = 81「运维管理」）
-- 说明：菜单由后端权限数据驱动，component 值会映射到 views/<component>/index.vue
-- 重复执行安全（先删后插）
-- 回滚：执行文件末尾的注释语句
-- =============================================================

SET NAMES utf8mb4;

DELETE FROM `role_permission` WHERE `permission_id` BETWEEN 86 AND 92;
DELETE FROM `permission` WHERE `permission_id` BETWEEN 86 AND 92;

INSERT INTO `permission` (`permission_id`, `permission_name`, `permission_code`, `type`, `parent_id`, `route_name`, `path`, `icon`, `hidden`, `keep_alive`, `component`, `sort_order`, `create_time`, `status`) VALUES
(86, '服务状态', 'ops:service:manage', 'menu', 81, 'OpsService', '/ops/service', '', 0, 1, '/ops/service', 2, NOW(), 'enable'),
(87, '日志中心', 'ops:log:view', 'menu', 81, 'OpsLog', '/ops/log', '', 0, 1, '/ops/log', 3, NOW(), 'enable'),
(88, '定时任务', 'ops:job:manage', 'menu', 81, 'OpsJob', '/ops/job', '', 0, 1, '/ops/job', 4, NOW(), 'enable'),
(89, '发布部署', 'ops:deploy:manage', 'menu', 81, 'OpsDeploy', '/ops/deploy', '', 0, 1, '/ops/deploy', 5, NOW(), 'enable'),
(90, '容器管理', 'ops:docker:manage', 'menu', 81, 'OpsDocker', '/ops/docker', '', 0, 1, '/ops/docker', 6, NOW(), 'enable'),
(91, '数据备份', 'ops:backup:manage', 'menu', 81, 'OpsBackup', '/ops/backup', '', 0, 1, '/ops/backup', 7, NOW(), 'enable'),
(92, '告警配置', 'ops:alert:manage', 'menu', 81, 'OpsAlert', '/ops/alert', '', 0, 1, '/ops/alert', 8, NOW(), 'enable');

-- 授权给超级管理员
INSERT INTO `role_permission` (`role_id`, `permission_id`)
SELECT 1, permission_id FROM `permission` WHERE permission_id BETWEEN 86 AND 92;

-- 回滚语句：
-- DELETE FROM `role_permission` WHERE `permission_id` BETWEEN 86 AND 92;
-- DELETE FROM `permission` WHERE `permission_id` BETWEEN 86 AND 92;
