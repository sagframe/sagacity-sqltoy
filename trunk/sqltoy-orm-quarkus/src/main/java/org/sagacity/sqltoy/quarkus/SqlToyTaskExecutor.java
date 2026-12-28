package org.sagacity.sqltoy.quarkus;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.alibaba.ttl.TtlRunnable;

/**
 * @project sagacity-sqltoy
 * @description 扩展自建的并行查询线程池(对齐 spring starter 在 targetPoolName 为空时的构建行为):
 *              <li>execute 经 TtlRunnable 包装提交,与 spring starter 的 TtlExecutors
 *              包装等价, 保障并行查询的 TransmittableThreadLocal 上下文传播</li>
 *              <li>shutdown 的分支选择对齐 spring 的
 *              ThreadPoolTaskExecutor:waitForTasksToCompleteOnShutdown=true 走
 *              shutdown()(不中断执行中任务),false 走
 *              shutdownNow();awaitTerminationSeconds&gt;0 时等待指定秒数。
 *              有意差异:等待超时或被中断后强制 shutdownNow(),而 Spring 的
 *              ExecutorConfigurationSupport.awaitTerminationIfNecessary
 *              超时仅告警、不中断任务—— 本池线程为非守护线程,不强制中断会让 JVM 退出无界等待</li>
 *              <li>线程为非守护线程,关闭由 SqlToyContextProducer 在容器销毁阶段统一处理</li>
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class SqlToyTaskExecutor implements Executor {

	private final ThreadPoolExecutor delegate;

	private final boolean waitForTasksToCompleteOnShutdown;

	private final int awaitTerminationSeconds;

	SqlToyTaskExecutor(ThreadPoolExecutor delegate, boolean waitForTasksToCompleteOnShutdown,
			int awaitTerminationSeconds) {
		this.delegate = delegate;
		this.waitForTasksToCompleteOnShutdown = waitForTasksToCompleteOnShutdown;
		this.awaitTerminationSeconds = awaitTerminationSeconds;
	}

	/**
	 * 按配置构建线程池:core/max 未配置时取 CPU 核数/2+1 与 CPU 核数*3(与 Spring 版默认一致);
	 * queueCapacity>0 时用有界队列,队列满后由提交线程自行执行(CallerRunsPolicy); queueCapacity<=0 时与
	 * Spring 的 ThreadPoolTaskExecutor 一致,用 SynchronousQueue 直接移交、不缓冲任务
	 */
	static SqlToyTaskExecutor create(SqlToyRuntimeConfig.TaskExecutorConfig config) {
		int processors = Runtime.getRuntime().availableProcessors();
		int corePoolSize = config.corePoolSize().orElse(processors / 2 + 1);
		int maxPoolSize = config.maxPoolSize().orElse(processors * 3);
		if (corePoolSize < 1) {
			corePoolSize = 1;
		}
		if (maxPoolSize < corePoolSize) {
			maxPoolSize = corePoolSize;
		}
		int queueCapacity = config.queueCapacity();
		// queueCapacity<=0 与 Spring 的 ThreadPoolTaskExecutor 一致:使用 SynchronousQueue
		// 直接移交,
		// 不缓冲任务;线程数超过 core 后立即扩容,达到 maxPoolSize 后由 CallerRunsPolicy 在提交线程执行
		java.util.concurrent.BlockingQueue<Runnable> workQueue = queueCapacity > 0
				? new java.util.concurrent.LinkedBlockingQueue<>(queueCapacity)
				: new java.util.concurrent.SynchronousQueue<>();
		ThreadPoolExecutor delegate = new ThreadPoolExecutor(corePoolSize, maxPoolSize,
				Math.max(0, config.keepAliveSeconds()), TimeUnit.SECONDS, workQueue,
				new NamedThreadFactory(config.threadNamePrefix()), new ThreadPoolExecutor.CallerRunsPolicy());
		return new SqlToyTaskExecutor(delegate, config.waitForTasksToCompleteOnShutdown(),
				config.awaitTerminationSeconds());
	}

	/**
	 * 委托执行,任务经 TtlRunnable 包装(TransmittableThreadLocal 上下文跨线程传播)
	 */
	@Override
	public void execute(Runnable command) {
		delegate.execute(TtlRunnable.get(command));
	}

	/**
	 * 容器销毁时统一调用:关闭底层线程池,语义对齐 spring 的 ThreadPoolTaskExecutor 销毁行为(幂等)
	 */
	public void shutdown() {
		if (delegate.isShutdown()) {
			return;
		}
		if (waitForTasksToCompleteOnShutdown) {
			delegate.shutdown();
		} else {
			delegate.shutdownNow();
		}
		if (awaitTerminationSeconds > 0) {
			try {
				if (!delegate.awaitTermination(awaitTerminationSeconds, TimeUnit.SECONDS)) {
					// 有界等待超时:强制中断剩余任务,避免非守护线程拖住 JVM 退出
					delegate.shutdownNow();
				}
			} catch (InterruptedException e) {
				// 等待被中断:立即强制中断剩余任务并恢复中断标记
				delegate.shutdownNow();
				Thread.currentThread().interrupt();
			}
		}
	}

	/**
	 * 线程命名工厂:线程名带序号便于排查(等价 spring 的 CustomizableThreadFactory)
	 */
	static class NamedThreadFactory implements ThreadFactory {
		private final String prefix;

		private final AtomicInteger seq = new AtomicInteger(1);

		NamedThreadFactory(String prefix) {
			this.prefix = prefix;
		}

		@Override
		public Thread newThread(Runnable r) {
			return new Thread(r, prefix + "-" + seq.getAndIncrement());
		}
	}
}
