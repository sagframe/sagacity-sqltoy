package org.sagacity.sqltoy.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/**
 * P2-m1 回归：FIFOMap putAll/containsKey 同步缺口。HashMap.putAll 走 putMapEntries→putVal 绕过覆写的
 * synchronized put,并发 putAll/put 可致 LinkedHashMap 丢条目/链表损坏(accessOrder=true get 移尾尤甚)。
 * 多线程并发 putAll/put/containsKey/get 压测,断言无异常、size 与遍历一致、容量上限守住、淘汰回调并发不打断。
 */
public class FIFOMapConcurrencyTest {

	@Test
	public void concurrentPutAllAndPutNoCorruption() throws Exception {
		int threads = 8, rounds = 300;
		// accessOrder=true:get 也结构性修改(移尾),并发最危险;大容量避免淘汰干扰完整性断言
		FIFOMap<Integer, Integer> map = new FIFOMap<>(100000, true);
		AtomicInteger errors = runConcurrent(map, threads, rounds, 5000);
		assertEquals(0, errors.get(), "并发 putAll/put/containsKey/get 不得抛异常(链表损坏/CME)");
		int counted = 0;
		for (Map.Entry<Integer, Integer> e : map.entrySet()) {
			counted++;
		}
		assertEquals(map.size(), counted, "size 与实际条目数须一致(无丢条目/链表损坏)");
	}

	@Test
	public void concurrentPutAllWithEvictionCallbackIntact() throws Exception {
		int threads = 8, rounds = 300;
		FIFOMap<Integer, Integer> map = new FIFOMap<>(50, true);
		AtomicInteger evicts = new AtomicInteger();
		map.setAfterEvictListener(evicts::incrementAndGet);
		AtomicInteger errors = runConcurrent(map, threads, rounds, 5000);
		assertEquals(0, errors.get(), "并发 putAll 触发淘汰回调不得抛异常/死锁");
		assertTrue(map.size() <= 50, "容量上限须守住,实际=" + map.size());
		assertTrue(evicts.get() > 0, "小容量并发写入应触发淘汰回调");
		int counted = 0;
		for (Map.Entry<Integer, Integer> e : map.entrySet()) {
			counted++;
		}
		assertEquals(map.size(), counted, "淘汰后 size 与遍历须一致");
	}

	private static AtomicInteger runConcurrent(FIFOMap<Integer, Integer> map, int threads, int rounds, int keySpace)
			throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		AtomicInteger errors = new AtomicInteger();
		List<Future<?>> futures = new ArrayList<>();
		for (int t = 0; t < threads; t++) {
			final int tid = t;
			futures.add(pool.submit(() -> {
				try {
					start.await();
					Random r = new Random(tid * 31L + 7);
					for (int i = 0; i < rounds; i++) {
						Map<Integer, Integer> batch = new HashMap<>();
						for (int k = 0; k < 20; k++) {
							int key = r.nextInt(keySpace);
							batch.put(key, key);
						}
						map.putAll(batch);
						int key = r.nextInt(keySpace);
						map.put(key, key);
						map.containsKey(key);
						map.get(key);
					}
				} catch (Throwable e) {
					errors.incrementAndGet();
				}
			}));
		}
		start.countDown();
		for (Future<?> f : futures) {
			f.get(60, TimeUnit.SECONDS);
		}
		pool.shutdownNow();
		return errors;
	}
}