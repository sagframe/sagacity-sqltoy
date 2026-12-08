package org.sagacity.sqltoy.quarkus;

import io.quarkus.runtime.ShutdownEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

/**
 * @project sagacity-sqltoy
 * @description 应用关闭时释放登记在 {@link SqlToyResourceRegistry} 的资源(如 Redis 分布式 ID 生成器的连接)。
 *              SqlToyContext 自身的销毁由其 producer 的 @Disposes 方法完成,此处只负责非容器管理的资源。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@ApplicationScoped
public class SqlToyShutdownObserver {

	void onShutdown(@Observes ShutdownEvent event) {
		// seal:关闭开始后新登记的资源立即关闭,避免应用关闭窗口内的晚登记泄漏
		SqlToyResourceRegistry.closeAllAndSeal();
	}
}
