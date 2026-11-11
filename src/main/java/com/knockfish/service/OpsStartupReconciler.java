package com.knockfish.service;

import com.knockfish.repository.OpsStoreRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 启动收尾：处理上次进程死亡时遗留的"进行中"记录。
 *
 * <p>发布和备份都在进程内的线程里跑，后端一重启（尤其是发布脚本自己重启后端）线程就没了，
 * 数据库里的状态会永远停在 running。这里开机做两件事：
 * <ol>
 *   <li>先让发布服务回读结果文件（脚本可能在后端重启期间才写完结果）</li>
 *   <li>备份记录没有结果文件机制，超过宽限期直接判失败</li>
 * </ol>
 * 宽限期 10 分钟：多实例滚动部署时，另一个实例可能还有正常任务在跑。
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class OpsStartupReconciler {

    private static final int GRACE_MINUTES = 10;

    private final OpsStoreRepository store;
    private final OpsReleaseService releaseService;

    @EventListener(ApplicationReadyEvent.class)
    public void reconcile() {
        try {
            // 发布：优先回填脚本写出的结果文件，剩下超时的由 pollResults 自己判失败
            releaseService.pollResults();
        } catch (Exception e) {
            log.warn("[OpsReconcile] 回读发布结果失败：{}", e.getMessage());
        }
        try {
            LocalDateTime now = LocalDateTime.now();
            int backups = store.failStaleBackups(now.minusMinutes(GRACE_MINUTES), now);
            if (backups > 0) {
                log.warn("[OpsReconcile] 清理上次遗留的备份任务 {} 条", backups);
            }
        } catch (Exception e) {
            log.warn("[OpsReconcile] 清理备份任务失败：{}", e.getMessage());
        }
    }
}
