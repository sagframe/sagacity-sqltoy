package org.sagacity.sqltoy.quarkus;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * SqlToyResourceRegistry 原子 drain + 单项兜底回归。
 */
public class SqlToyResourceRegistryTest {

	@BeforeEach
	public void clearRegistryBefore() {
		clearRegistry();
	}

	@AfterEach
	public void clearRegistryAfter() {
		clearRegistry();
	}

	private static void clearRegistry() {
		// open 会关闭上一轮残留并重置 closed,保证本类用例自身可重复执行
		SqlToyResourceRegistry.open();
	}

	@Test
	public void registerThenCloseAllClosesResource() {
		AtomicBoolean closed = new AtomicBoolean(false);
		SqlToyResourceRegistry.register(() -> closed.set(true));
		SqlToyResourceRegistry.closeAll();
		assertTrue(closed.get());
	}

	@Test
	public void closeAllTwiceClosesOnlyOnce() {
		AtomicInteger count = new AtomicInteger();
		SqlToyResourceRegistry.register(count::incrementAndGet);
		SqlToyResourceRegistry.closeAll();
		SqlToyResourceRegistry.closeAll();
		assertEquals(1, count.get(), "原子 drain 后重复 closeAll 不应重复 close");
	}

	@Test
	public void oneFailureDoesNotStopRemainingResources() {
		AtomicBoolean laterClosed = new AtomicBoolean(false);
		SqlToyResourceRegistry.register(() -> {
			throw new IllegalStateException("first close failed");
		});
		SqlToyResourceRegistry.register(() -> laterClosed.set(true));
		assertDoesNotThrow(SqlToyResourceRegistry::closeAll);
		assertTrue(laterClosed.get(), "第一项 close 失败后仍应关闭后续资源");
	}

	@Test
	public void linkageErrorDoesNotStopRemainingResources() {
		AtomicBoolean laterClosed = new AtomicBoolean(false);
		SqlToyResourceRegistry.register(() -> {
			throw new LinkageError("first close linkage error");
		});
		SqlToyResourceRegistry.register(() -> laterClosed.set(true));
		assertDoesNotThrow(SqlToyResourceRegistry::closeAll);
		assertTrue(laterClosed.get(), "LinkageError 也不应中断后续资源关闭");
	}

	@Test
	public void registerDuringCloseIsDeferredToNextCloseAll() throws Exception {
		AtomicInteger firstClosed = new AtomicInteger();
		CountDownLatch firstEntered = new CountDownLatch(1);
		CountDownLatch releaseFirst = new CountDownLatch(1);
		SqlToyResourceRegistry.register(() -> {
			firstEntered.countDown();
			releaseFirst.await(5, TimeUnit.SECONDS);
			firstClosed.incrementAndGet();
		});

		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			Future<?> closeFuture = pool.submit(SqlToyResourceRegistry::closeAll);
			assertTrue(firstEntered.await(5, TimeUnit.SECONDS));

			// 首批 close 尚未结束,登记项进入下一批,不能被本次快照误包含
			AtomicBoolean lateClosed = new AtomicBoolean(false);
			SqlToyResourceRegistry.register(() -> lateClosed.set(true));
			assertFalse(lateClosed.get());

			releaseFirst.countDown();
			closeFuture.get(5, TimeUnit.SECONDS);
			assertEquals(1, firstClosed.get());
			assertFalse(lateClosed.get(), "晚登记资源不应被本次 closeAll 关闭");

			// 下一次 closeAll 必须收口晚登记项
			SqlToyResourceRegistry.closeAll();
			assertTrue(lateClosed.get());
		} finally {
			releaseFirst.countDown();
			pool.shutdownNow();
		}
	}

	@Test
	public void registerIsNotBlockedBySlowClose() throws Exception {
		AtomicInteger slowClosed = new AtomicInteger();
		CountDownLatch slowEntered = new CountDownLatch(1);
		CountDownLatch releaseSlow = new CountDownLatch(1);
		SqlToyResourceRegistry.register(() -> {
			slowEntered.countDown();
			releaseSlow.await(5, TimeUnit.SECONDS);
			slowClosed.incrementAndGet();
		});

		ExecutorService closePool = Executors.newSingleThreadExecutor();
		ExecutorService registerPool = Executors.newSingleThreadExecutor();
		try {
			Future<?> closeFuture = closePool.submit(SqlToyResourceRegistry::closeAll);
			assertTrue(slowEntered.await(5, TimeUnit.SECONDS));

			// close 在锁外执行,登记不应被慢 close 卡住
			Future<?> registerFuture = registerPool.submit(() -> SqlToyResourceRegistry.register(() -> {
			}));
			registerFuture.get(1, TimeUnit.SECONDS);

			releaseSlow.countDown();
			closeFuture.get(5, TimeUnit.SECONDS);
			assertEquals(1, slowClosed.get());
			// 清掉上面登记的空资源
			SqlToyResourceRegistry.closeAll();
		} finally {
			releaseSlow.countDown();
			closePool.shutdownNow();
			registerPool.shutdownNow();
		}
	}

	@Test
	public void concurrentRegisterAndCloseAllStress() throws Exception {
		int resourceCount = 2000;
		List<AtomicInteger> closeCounts = new ArrayList<>();
		List<AutoCloseable> resources = new ArrayList<>();
		for (int i = 0; i < resourceCount; i++) {
			AtomicInteger count = new AtomicInteger();
			closeCounts.add(count);
			resources.add(count::incrementAndGet);
		}

		ExecutorService pool = Executors.newFixedThreadPool(8);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<?>> futures = new ArrayList<>();
		try {
			for (int worker = 0; worker < 4; worker++) {
				int from = worker * (resourceCount / 4);
				int to = from + (resourceCount / 4);
				futures.add(pool.submit(() -> {
					start.await();
					for (int i = from; i < to; i++) {
						SqlToyResourceRegistry.register(resources.get(i));
					}
					return null;
				}));
			}
			for (int worker = 0; worker < 4; worker++) {
				futures.add(pool.submit(() -> {
					start.await();
					for (int i = 0; i < 50; i++) {
						SqlToyResourceRegistry.closeAll();
					}
					return null;
				}));
			}
			start.countDown();
			for (Future<?> future : futures) {
				future.get(10, TimeUnit.SECONDS);
			}
			// 注册线程已结束,最终 drain 必须把所有剩余项收口
			SqlToyResourceRegistry.closeAll();
			for (AtomicInteger closeCount : closeCounts) {
				assertEquals(1, closeCount.get(), "并发 register/closeAll 下每个资源必须且只能关闭一次");
			}
		} finally {
			pool.shutdownNow();
			SqlToyResourceRegistry.closeAll();
		}
	}

	@Test
	public void sealedRegistryClosesLateRegistrationImmediately() {
		AtomicBoolean firstClosed = new AtomicBoolean(false);
		SqlToyResourceRegistry.register(() -> firstClosed.set(true));
		SqlToyResourceRegistry.closeAllAndSeal();
		assertTrue(firstClosed.get());

		AtomicBoolean lateClosed = new AtomicBoolean(false);
		SqlToyResourceRegistry.register(() -> lateClosed.set(true));
		assertTrue(lateClosed.get(), "seal 后晚登记资源必须立即关闭,不能留在表中泄漏");
	}

	@Test
	public void openAllowsNewLifecycleAfterSeal() {
		SqlToyResourceRegistry.closeAllAndSeal();
		SqlToyResourceRegistry.open();

		AtomicBoolean newLifecycleClosed = new AtomicBoolean(false);
		SqlToyResourceRegistry.register(() -> newLifecycleClosed.set(true));
		assertFalse(newLifecycleClosed.get(), "open 后新生命周期登记不应被立即关闭");
		SqlToyResourceRegistry.closeAll();
		assertTrue(newLifecycleClosed.get());
	}

	@Test
	public void openClosesLeftoversFromPreviousLifecycle() {
		AtomicBoolean oldClosed = new AtomicBoolean(false);
		SqlToyResourceRegistry.register(() -> oldClosed.set(true));
		SqlToyResourceRegistry.open();
		assertTrue(oldClosed.get(), "open 应清理上一轮未关闭的残留资源");
	}

	@Test
	public void startupObserverPreservesResourcesRegisteredAfterProducerInitialization() {
		SqlToyContextProducer producer = new SqlToyContextProducer();
		producer.openResources();
		AtomicInteger closes = new AtomicInteger();
		SqlToyResourceRegistry.register(closes::incrementAndGet);
		SqlToyLifecycleObserver observer = new SqlToyLifecycleObserver();
		observer.contextProducer = producer;
		observer.onStartup(null);
		producer.openResources();
		assertEquals(0, closes.get());
		observer.onShutdown(null);
		assertEquals(1, closes.get());
	}

	@Test
	public void observerOpensRegistryWhenDefaultContextProducerIsOverridden() {
		SqlToyResourceRegistry.closeAllAndSeal();
		SqlToyLifecycleObserver observer = new SqlToyLifecycleObserver();
		observer.contextProducer = new SqlToyContextProducer();
		observer.onStartup(null);
		AtomicBoolean closed = new AtomicBoolean();
		SqlToyResourceRegistry.register(() -> closed.set(true));
		assertFalse(closed.get());
		observer.onShutdown(null);
		assertTrue(closed.get());
	}

	@Test
	public void newProducerInitializesTheNextApplicationLifecycle() {
		SqlToyContextProducer first = new SqlToyContextProducer();
		first.openResources();
		AtomicInteger firstCloses = new AtomicInteger();
		SqlToyResourceRegistry.register(firstCloses::incrementAndGet);
		SqlToyResourceRegistry.closeAllAndSeal();
		SqlToyContextProducer second = new SqlToyContextProducer();
		second.openResources();
		AtomicInteger secondCloses = new AtomicInteger();
		SqlToyResourceRegistry.register(secondCloses::incrementAndGet);
		second.openResources();
		assertEquals(1, firstCloses.get());
		assertEquals(0, secondCloses.get());
		SqlToyResourceRegistry.closeAllAndSeal();
		assertEquals(1, secondCloses.get());
	}

	@Test
	public void nullRegistrationIsIgnored() {
		assertDoesNotThrow(() -> SqlToyResourceRegistry.register(null));
		assertDoesNotThrow(SqlToyResourceRegistry::closeAll);
	}

	@Test
	public void concurrentCloseAllDrainsOnlyOnce() throws Exception {
		AtomicInteger closedCount = new AtomicInteger();
		CountDownLatch enteredClose = new CountDownLatch(1);
		CountDownLatch releaseClose = new CountDownLatch(1);
		SqlToyResourceRegistry.register(() -> {
			enteredClose.countDown();
			releaseClose.await(5, TimeUnit.SECONDS);
			closedCount.incrementAndGet();
		});

		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<?> first = pool.submit(SqlToyResourceRegistry::closeAll);
			assertTrue(enteredClose.await(5, TimeUnit.SECONDS), "首个 closeAll 应进入资源 close");
			Future<?> second = pool.submit(SqlToyResourceRegistry::closeAll);
			// 第二个 closeAll 应看到空登记表立即返回,不能等待首个慢 close
			second.get(5, TimeUnit.SECONDS);
			releaseClose.countDown();
			first.get(5, TimeUnit.SECONDS);
			assertEquals(1, closedCount.get(), "同一资源只能被 close 一次");
		} finally {
			releaseClose.countDown();
			pool.shutdownNow();
		}
	}
}
