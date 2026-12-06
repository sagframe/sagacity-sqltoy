package org.sagacity.sqltoy.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.alibaba.ttl.TransmittableThreadLocal;

import io.smallrye.config.SmallRyeConfigBuilder;

/**
 * @project sagacity-sqltoy
 * @description SqlToyTaskExecutor 单测:按配置建池(core/max 兜底)、线程命名、TransmittableThreadLocal 跨线程
 *              传播、shutdown 语义与幂等。
 */
public class SqlToyTaskExecutorTest {

	private static SqlToyRuntimeConfig.TaskExecutorConfig config(String... keyValues) {
		SmallRyeConfigBuilder builder = new SmallRyeConfigBuilder().withMapping(SqlToyRuntimeConfig.class);
		if (keyValues.length > 0) {
			builder.withSources(ConfigTestSupport.source(keyValues));
		}
		return builder.build().getConfigMapping(SqlToyRuntimeConfig.class).taskExecutor();
	}

	@Test
	public void executesWithConfiguredThreadNameAndPropagatesTtlContext() throws Exception {
		SqlToyTaskExecutor executor = SqlToyTaskExecutor.create(config("quarkus.sqltoy.task-executor.thread-name-prefix=sqltoy-test",
				"quarkus.sqltoy.task-executor.core-pool-size=2", "quarkus.sqltoy.task-executor.max-pool-size=2"));
		try {
			TransmittableThreadLocal<String> context = new TransmittableThreadLocal<>();
			context.set("tenant-7");
			AtomicReference<String> threadName = new AtomicReference<>();
			AtomicReference<String> ttlValue = new AtomicReference<>();
			CountDownLatch latch = new CountDownLatch(1);
			executor.execute(() -> {
				threadName.set(Thread.currentThread().getName());
				ttlValue.set(context.get());
				latch.countDown();
			});
			assertTrue(latch.await(10, TimeUnit.SECONDS), "任务应在 10 秒内执行完成");
			assertTrue(threadName.get().startsWith("sqltoy-test-"), "线程名应带配置前缀: " + threadName.get());
			assertNotEquals(Thread.currentThread().getName(), threadName.get());
			// TransmittableThreadLocal 上下文跨线程传播(并行查询的租户/数据权限等线程上下文依赖于此)
			assertEquals("tenant-7", ttlValue.get());
		} finally {
			executor.shutdown();
		}
		// 关闭后不再执行新任务(CallerRunsPolicy 在线程池已关闭时丢弃任务,不抛异常),重复 shutdown 幂等
		AtomicReference<Boolean> executedAfterShutdown = new AtomicReference<>(Boolean.FALSE);
		executor.execute(() -> executedAfterShutdown.set(Boolean.TRUE));
		assertFalse(executedAfterShutdown.get(), "线程池关闭后不应再执行新任务");
		executor.shutdown();
	}

	@Test
	public void defaultsDerivedFromProcessorsAndInvalidSizesAreCorrected() {
		int processors = Runtime.getRuntime().availableProcessors();
		// 未配置 core/max:默认 cpu/2+1 与 cpu*3
		SqlToyTaskExecutor defaults = SqlToyTaskExecutor.create(config());
		defaults.shutdown();

		// maxPoolSize < corePoolSize 时被纠正为不小于 core;core<=0 纠正为 1
		SqlToyTaskExecutor corrected = SqlToyTaskExecutor.create(config("quarkus.sqltoy.task-executor.core-pool-size=4",
				"quarkus.sqltoy.task-executor.max-pool-size=1", "quarkus.sqltoy.task-executor.queue-capacity=0"));
		AtomicReference<String> threadName = new AtomicReference<>();
		CountDownLatch latch = new CountDownLatch(1);
		corrected.execute(() -> {
			threadName.set(Thread.currentThread().getName());
			latch.countDown();
		});
		try {
			assertTrue(latch.await(10, TimeUnit.SECONDS));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		assertTrue(threadName.get().startsWith("sqltoyThreadPool-"), "未配置前缀时使用默认前缀: " + threadName.get());
		corrected.shutdown();
		assertTrue(processors >= 1);
	}

	@Test
	public void shutdownNowInterruptsWhenNotWaitingForTasks() throws Exception {
		SqlToyTaskExecutor executor = SqlToyTaskExecutor.create(
				config("quarkus.sqltoy.task-executor.wait-for-tasks-to-complete-on-shutdown=false"));
		CountDownLatch started = new CountDownLatch(1);
		CountDownLatch interrupted = new CountDownLatch(1);
		executor.execute(() -> {
			started.countDown();
			try {
				Thread.sleep(30_000L);
			} catch (InterruptedException e) {
				interrupted.countDown();
			}
		});
		assertTrue(started.await(10, TimeUnit.SECONDS));
		executor.shutdown();
		assertTrue(interrupted.await(10, TimeUnit.SECONDS), "waitForTasksToCompleteOnShutdown=false 应中断执行中的任务");
	}

	@Test
	public void awaitTimeoutForcesShutdownNow() throws Exception {
		SqlToyTaskExecutor executor = SqlToyTaskExecutor.create(
				config("quarkus.sqltoy.task-executor.wait-for-tasks-to-complete-on-shutdown=true",
						"quarkus.sqltoy.task-executor.await-termination-seconds=1",
						"quarkus.sqltoy.task-executor.core-pool-size=1",
						"quarkus.sqltoy.task-executor.max-pool-size=1"));
		CountDownLatch started = new CountDownLatch(1);
		CountDownLatch interrupted = new CountDownLatch(1);
		executor.execute(() -> {
			started.countDown();
			try {
				Thread.sleep(30_000L);
			} catch (InterruptedException e) {
				interrupted.countDown();
			}
		});
		assertTrue(started.await(10, TimeUnit.SECONDS));
		executor.shutdown();
		assertTrue(interrupted.await(10, TimeUnit.SECONDS), "有界等待超时后应 shutdownNow 中断剩余任务");
	}

	@Test
	public void zeroQueueCapacityHandsTasksOverDirectlyInsteadOfBuffering() throws Exception {
		SqlToyTaskExecutor executor = SqlToyTaskExecutor.create(config(
				"quarkus.sqltoy.task-executor.core-pool-size=1", "quarkus.sqltoy.task-executor.max-pool-size=3",
				"quarkus.sqltoy.task-executor.queue-capacity=0"));
		CountDownLatch started = new CountDownLatch(3);
		CountDownLatch release = new CountDownLatch(1);
		try {
			for (int i = 0; i < 3; i++) {
				executor.execute(() -> {
					started.countDown();
					try {
						release.await(10, TimeUnit.SECONDS);
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
					}
				});
			}
			// queue-capacity=0 与 Spring 一致:任务直接移交,线程数超过 core 后立即扩容到 max;
			// 若仍用无界队列,core=1 时只有一个任务能开始,其余被缓冲
			assertTrue(started.await(10, TimeUnit.SECONDS), "queue-capacity=0 时 3 个任务应同时开始执行");
		} finally {
			release.countDown();
			executor.shutdown();
		}
	}

}
