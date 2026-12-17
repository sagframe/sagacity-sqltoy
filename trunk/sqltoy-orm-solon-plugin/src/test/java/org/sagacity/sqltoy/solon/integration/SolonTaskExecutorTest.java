package org.sagacity.sqltoy.solon.integration;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

/**
 * Solon 自建线程池的关闭语义:有界等待超时后必须强制 shutdownNow,避免非守护线程拖住 JVM 退出。
 */
public class SolonTaskExecutorTest {

	@Test
	public void awaitTimeoutForcesShutdownNow() throws Exception {
		ThreadPoolExecutor delegate = new ThreadPoolExecutor(1, 1, 60L, TimeUnit.SECONDS,
				new LinkedBlockingQueue<>());
		SolonTaskExecutor executor = new SolonTaskExecutor(delegate, true, 1);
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
}
