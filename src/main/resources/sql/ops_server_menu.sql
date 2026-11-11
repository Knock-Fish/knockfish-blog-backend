-- =============================================================
-- 运维管理 > 服务器管理 菜单（演示用）
-- 说明：菜单由后端权限数据驱动渲染，这里直接补一条 directory + menu + 三个按钮权限，
--      并授权给超级管理员（role_id = 1）。重复执行安全（先删后插）。
-- 回滚：执行文件末尾的注释语句即可移除。
-- =============================================================

SET NAMES utf8mb4;

DELETE FROM `role_permission` WHERE `permission_id` IN (81, 82, 83, 84, 85);
DELETE FROM `permission` WHERE `permission_id` IN (81, 82, 83, 84, 85);

INSERT INTO `permission` (`permission_id`, `permission_name`, `permission_code`, `type`, `parent_id`, `route_name`, `path`, `icon`, `hidden`, `keep_alive`, `component`, `sort_order`, `create_time`, `status`) VALUES
(81, '运维管理', 'ops:manage', 'directory', 0, 'Ops', '/ops', 'mdi:server', 0, NULL, '/index', 12, NOW(), 'enable'),
(82, '服务器管理', 'ops:server:manage', 'menu', 81, 'OpsServer', '/ops/server', '', 0, 1, '/ops/server', 1, NOW(), 'enable'),
(83, '服务器开机', 'ops:server:on', 'button', 82, NULL, NULL, NULL, NULL, NULL, NULL, 1, NOW(), 'enable'),
(84, '服务器关机', 'ops:server:off', 'button', 82, NULL, NULL, NULL, NULL, NULL, NULL, 2, NOW(), 'enable'),
(85, '服务器重启', 'ops:server:reboot', 'button', 82, NULL, NULL, NULL, NULL, NULL, NULL, 3, NOW(), 'enable');

-- 授权给超级管理员；如需给其他角色，追加对应 role_id 的记录即可
INSERT INTO `role_permission` (`role_id`, `permission_id`) VALUES
(1, 81), (1, 82), (1, 83), (1, 84), (1, 85);

-- 回滚语句：
-- DELETE FROM `role_permission` WHERE `permission_id` IN (81, 82, 83, 84, 85);
-- DELETE FROM `permission` WHERE `permission_id` IN (81, 82, 83, 84, 85);
