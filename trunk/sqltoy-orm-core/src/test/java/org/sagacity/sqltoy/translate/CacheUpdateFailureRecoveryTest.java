package org.sagacity.sqltoy.translate;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.sql.Timestamp;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.translate.cache.TranslateCacheManager;
import org.sagacity.sqltoy.translate.model.CheckerConfigModel;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;

class CacheUpdateFailureRecoveryTest {

	@Test
	void fetchFailureRetainsCursorAndConfiguredRetryInterval() throws Exception {
		ServiceContext context = new ServiceContext();
		context.failFetch = true;
		MemoryManager manager = new MemoryManager();
		runUntilCacheUpdated(context, manager, true, 2);
		assertEquals(context.cursors.get(0), context.cursors.get(1));
		assertTrue(context.attemptTimes.get(1) - context.attemptTimes.get(0) >= 1900,
				"failed checks should retain the configured two-second interval");
		assertEquals("new", manager.data.get("k")[1]);
	}

	@Test
	void cacheWriteFailureRetainsCursorUntilReplacementSucceeds() throws Exception {
		ServiceContext context = new ServiceContext();
		MemoryManager manager = new MemoryManager();
		manager.failWrite = true;
		runUntilCacheUpdated(context, manager, true, 1);
		assertEquals(context.cursors.get(0), context.cursors.get(1));
		assertEquals("new", manager.data.get("k")[1]);
		assertEquals(2, manager.writes.get());
	}

	@Test
	void fullCacheClearFailureAlsoRetriesTheSameWindow() throws Exception {
		ServiceContext context = new ServiceContext();
		context.increment = false;
		MemoryManager manager = new MemoryManager();
		manager.failClear = true;
		runUntilCacheUpdated(context, manager, false, 1);
		assertEquals(context.cursors.get(0), context.cursors.get(1));
		assertTrue(manager.data.isEmpty());
		assertEquals(2, manager.clears.get());
	}

	@Test
	void successfulEmptyFetchAdvancesCursor() throws Exception {
		ServiceContext context = new ServiceContext();
		context.emptyFetch = true;
		MemoryManager manager = new MemoryManager();
		CheckerConfigModel checker = checker(true, 1);
		CacheUpdateWatcher watcher = watcher(context, manager, checker);
		try {
			watcher.start();
			assertTrue(context.twoCalls.await(6, TimeUnit.SECONDS));
		} finally {
			watcher.interrupt();
			watcher.join(2000);
		}
		assertFalse(watcher.isAlive());
		assertTrue(context.cursors.get(1) > context.cursors.get(0));
		assertEquals("old", manager.data.get("k")[1]);
	}

	@Test
	void publicFactoryPreservesFailureReturnContract() {
		SqlToyContext context = new SqlToyContext() {
			@Override
			public Object getServiceData(String service, String method, Object[] parameters) {
				throw new IllegalStateException("temporary service failure");
			}
		};
		CheckerConfigModel checker = checker(true, 1);
		assertNull(TranslateFactory.doCheck(context, checker, new Timestamp(0)));
		assertThrows(IllegalStateException.class,
				() -> TranslateFactory.doCheckWithFailure(context, checker, new Timestamp(0)));
	}

	private void runUntilCacheUpdated(ServiceContext context, MemoryManager manager, boolean increment, int interval)
			throws Exception {
		CheckerConfigModel checker = checker(increment, interval);
		CacheUpdateWatcher watcher = watcher(context, manager, checker);
		try {
			watcher.start();
			assertTrue(manager.updated.await(8, TimeUnit.SECONDS), "cache should recover after a transient failure");
		} finally {
			watcher.interrupt();
			watcher.join(2000);
		}
		assertFalse(watcher.isAlive());
		assertTrue(cursorMap(watcher).get(checker.getId()) > context.cursors.get(0));
	}

	private CacheUpdateWatcher watcher(ServiceContext context, MemoryManager manager, CheckerConfigModel checker)
			throws Exception {
		TranslateConfigModel model = new TranslateConfigModel();
		model.setCache("dict");
		IgnoreKeyCaseMap<String, TranslateConfigModel> models = new IgnoreKeyCaseMap<>();
		models.put("dict", model);
		CacheUpdateWatcher watcher = new CacheUpdateWatcher(context, manager, models,
				new CopyOnWriteArrayList<>(Arrays.asList(checker)), 0, -1);
		cursorMap(watcher).put(checker.getId(), (System.currentTimeMillis() / 1000 - 10) * 1000);
		return watcher;
	}

	@SuppressWarnings("unchecked")
	private Map<String, Long> cursorMap(CacheUpdateWatcher watcher) throws Exception {
		Field field = CacheUpdateWatcher.class.getDeclaredField("lastCheckTime");
		field.setAccessible(true);
		return (ConcurrentHashMap<String, Long>) field.get(watcher);
	}

	private CheckerConfigModel checker(boolean increment, int interval) {
		CheckerConfigModel checker = new CheckerConfigModel();
		checker.setCache("dict");
		checker.setType("service");
		checker.setService("dictionaryService");
		checker.setMethod("changes");
		checker.setIncrement(increment);
		checker.setCheckFrequency(Integer.toString(interval));
		return checker;
	}

	static class ServiceContext extends SqlToyContext {
		final List<Long> cursors = new CopyOnWriteArrayList<>();
		final List<Long> attemptTimes = new CopyOnWriteArrayList<>();
		final CountDownLatch twoCalls = new CountDownLatch(2);
		boolean failFetch;
		boolean emptyFetch;
		boolean increment = true;

		@Override
		public Object getServiceData(String service, String method, Object[] parameters) {
			cursors.add(((Timestamp) parameters[0]).getTime());
			attemptTimes.add(System.currentTimeMillis());
			twoCalls.countDown();
			if (failFetch && cursors.size() == 1) {
				throw new IllegalStateException("temporary service failure");
			}
			if (emptyFetch) {
				return Arrays.asList();
			}
			return increment ? Collections.singletonList(new Object[] { "k", "new" })
					: Collections.singletonList(new Object[] { "dict" });
		}
	}

	static class MemoryManager extends TranslateCacheManager {
		volatile HashMap<String, Object[]> data = new HashMap<>();
		final AtomicInteger writes = new AtomicInteger();
		final AtomicInteger clears = new AtomicInteger();
		final CountDownLatch updated = new CountDownLatch(1);
		boolean failWrite;
		boolean failClear;

		MemoryManager() {
			data.put("k", new Object[] { "k", "old" });
		}

		@Override
		public boolean hasCache(String name) {
			return true;
		}

		@Override
		public boolean isStoreByValue(TranslateConfigModel config) {
			return true;
		}

		@Override
		public HashMap<String, Object[]> getCache(String name, String type) {
			return new HashMap<>(data);
		}

		@Override
		public void put(TranslateConfigModel model, String name, String type, HashMap<String, Object[]> value) {
			if (writes.incrementAndGet() == 1 && failWrite) {
				throw new IllegalStateException("temporary cache write failure");
			}
			data = value;
			updated.countDown();
		}

		@Override
		public void clear(String name, String type) {
			if (clears.incrementAndGet() == 1 && failClear) {
				throw new IllegalStateException("temporary cache clear failure");
			}
			data = new HashMap<>();
			updated.countDown();
		}

		@Override
		public boolean init() {
			return true;
		}

		@Override
		public void destroy() {
		}
	}
}
