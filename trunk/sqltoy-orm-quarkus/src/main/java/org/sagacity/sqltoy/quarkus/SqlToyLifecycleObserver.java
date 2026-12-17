package org.sagacity.sqltoy.quarkus;

import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description sqltoy 扩展资源登记表的生命周期观察者(与容器启动/关闭对称)。
 *              <p>
 *              启动:重新开放登记并清理上一轮残留。不依赖默认 SqlToyContext producer 是否退让——
 *              应用自定义 SqlToyContext bean 时默认 producer 不执行,若仅靠 producer 调 open(),
 *              dev-mode 重启/连续测试(扩展 runtime 类在基类加载器、静态 closed 跨重启存活)后登记表会保持
 *              sealed,致后续懒登记的资源(分布式 ID 生成器/Mongo 客户端)被立即关闭。挂 StartupEvent 兜底此场景。
 *              与 producer 共用应用级的初始化状态，启动预热已登记的资源保留至本轮关闭。
 *              关闭:seal 登记表,统一释放非容器管理资源(如 Redis 分布式 ID 生成器连接)。
 *              SqlToyContext 自身销毁由其 producer 的 @Disposes 完成,此处只负责非容器管理资源。
 *              </p>
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@ApplicationScoped
public class SqlToyLifecycleObserver {

	@Inject
	SqlToyContextProducer contextProducer;

	void onStartup(@Observes StartupEvent event) {
		// 新应用生命周期开始:重新开放登记(兜底自定义 SqlToyContext bean 致默认 producer 退让的场景)
		contextProducer.openResources();
	}

	void onShutdown(@Observes ShutdownEvent event) {
		// seal:关闭开始后新登记的资源立即关闭,避免应用关闭窗口内的晚登记泄漏
		SqlToyResourceRegistry.closeAllAndSeal();
	}
}
