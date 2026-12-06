package org.sagacity.sqltoy.quarkus.deployment.support;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Named;

/**
 * @project sagacity-sqltoy
 * @description 测试用应用内线程池 bean:验证 quarkus.sqltoy.task-executor.target-pool-name 指向应用已有 Executor 时,
 *              sqltoy 复用该容器实例(而非扩展自建池),任务确实跑在应用池的线程上
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Named("appQueryExecutor")
@ApplicationScoped
public class AppQueryExecutor implements Executor {

	public static final String THREAD_NAME = "app-query-executor";

	private final ExecutorService delegate = Executors.newSingleThreadExecutor(runnable -> {
		Thread thread = new Thread(runnable, THREAD_NAME);
		thread.setDaemon(true);
		return thread;
	});

	@Override
	public void execute(Runnable command) {
		delegate.execute(command);
	}

	@PreDestroy
	void shutdown() {
		delegate.shutdownNow();
	}
}
