package org.sagacity.sqltoy.translate;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.model.FIFOMap;
import org.sagacity.sqltoy.model.inner.TranslateExtend;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.translate.cache.TranslateCacheManager;
import org.sagacity.sqltoy.translate.cache.impl.FIFODynamicFetchCacheManager;
import org.sagacity.sqltoy.translate.model.CheckerConfigModel;
import org.sagacity.sqltoy.translate.model.DynamicCacheHolder;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;

/**
 * cache-arg 倒排生命周期失效回归:FIFO 容量淘汰 / clear / keepAlive、动态单条 put、TM 未注入退化。
 */
public class CacheMatchIndexLifecycleTest {

	private FIFODynamicFetchCacheManager manager;

	@AfterEach
	public void tearDown() {
		if (manager != null) {
			try {
				manager.destroy();
			} catch (Exception ignore) {
			}
			manager = null;
		}
	}

	@Test
	public void fifoCapacityEvictInvalidatesMatchIndex() {
		TranslateManager tm = new TranslateManager();
		manager = new FIFODynamicFetchCacheManager();
		manager.setTranslateManager(tm);
		TranslateConfigModel model = fifoModel("life_evict", 3);
		@SuppressWarnings("unchecked")
		HashMap<String, Object[]> cache = (HashMap<String, Object[]>) manager.getDynamicCache(model, null);
		cache.put("k1", new Object[] { "k1", "A" });
		cache.put("k2", new Object[] { "k2", "B" });
		cache.put("k3", new Object[] { "k3", "C" });
		CacheMatchIndex before = tm.getOrCreateMatchIndex("life_evict", null, cache);
		before.ensureColumns(0, 1);
		assertSame(before, tm.getOrCreateMatchIndex("life_evict", null, cache));
		cache.put("k4", new Object[] { "k4", "D" }); // 触发容量淘汰 → afterEvictListener
		CacheMatchIndex after = tm.getOrCreateMatchIndex("life_evict", null, cache);
		assertNotSame(before, after, "FIFO 容量淘汰后倒排须失效重建");
	}

	@Test
	public void fifoClearInvalidatesMatchIndex() {
		TranslateManager tm = new TranslateManager();
		manager = new FIFODynamicFetchCacheManager();
		manager.setTranslateManager(tm);
		TranslateConfigModel model = fifoModel("life_clear", 10);
		@SuppressWarnings("unchecked")
		HashMap<String, Object[]> cache = (HashMap<String, Object[]>) manager.getDynamicCache(model, "t1");
		cache.put("k1", new Object[] { "k1", "A" });
		CacheMatchIndex before = tm.getOrCreateMatchIndex("life_clear", "t1", cache);
		before.ensureColumns(1);
		manager.clear("life_clear", "t1");
		@SuppressWarnings("unchecked")
		HashMap<String, Object[]> reopened = (HashMap<String, Object[]>) manager.getDynamicCache(model, "t1");
		CacheMatchIndex after = tm.getOrCreateMatchIndex("life_clear", "t1", reopened);
		assertNotSame(before, after, "FIFO clear 后倒排须失效");
	}

	@Test
	public void keepAliveExpiryInvalidatesMatchIndex() throws Exception {
		TranslateManager tm = new TranslateManager();
		manager = new FIFODynamicFetchCacheManager();
		manager.setTranslateManager(tm);
		TranslateConfigModel model = cacheModel("life_keepalive", 1);
		@SuppressWarnings("unchecked")
		HashMap<String, Object[]> cache = (HashMap<String, Object[]>) manager.getDynamicCache(model, null);
		cache.put("k1", new Object[] { "k1", "A" });
		CacheMatchIndex before = tm.getOrCreateMatchIndex("life_keepalive", null, cache);
		before.ensureColumns(1);
		// 拨到 keepAlive 之前,触发过期清理
		cacheInitTime(manager).put("life_keepalive",
				new Long[] { System.currentTimeMillis() - 10_000L, 1L });
		invokeTimeoutCheck(manager);
		@SuppressWarnings("unchecked")
		HashMap<String, Object[]> reopened = (HashMap<String, Object[]>) manager.getDynamicCache(model, null);
		CacheMatchIndex after = tm.getOrCreateMatchIndex("life_keepalive", null, reopened);
		assertNotSame(before, after, "keepAlive 过期清理后倒排须失效");
	}

	@Test
	public void translateKeySinglePutInvalidatesMatchIndex() {
		TranslateManager tm = new TranslateManager();
		HashMap<String, Object[]> cacheData = new HashMap<String, Object[]>();
		CacheMatchIndex before = tm.getOrCreateMatchIndex("life_put", null, cacheData);
		before.ensureColumns(1);
		TranslateExtend extend = new TranslateExtend();
		extend.cache = "life_put";
		extend.dynamicCache = true;
		extend.index = 1;
		extend.cacheNameAndType = "life_put";
		DynamicCacheFetch fetch = new DynamicCacheFetch() {
			@Override
			public void initialize(AppContext appContext) {
			}

			@Override
			public Object[] getCache(String cacheName, String cacheType, String sid, String[] properties, String key) {
				return new Object[] { key, "Name-" + key };
			}

			@Override
			public Map<String, Object[]> getCache(String cacheName, String cacheType, String sid, String[] properties,
					String[] keys) {
				return Collections.emptyMap();
			}
		};
		Object translated = TranslateUtils.translateKey(extend, fetch, new DynamicCacheHolder(), cacheData, "k9", tm);
		assertTrue(cacheData.containsKey("k9"));
		assertTrue(translated.toString().contains("Name"));
		CacheMatchIndex after = tm.getOrCreateMatchIndex("life_put", null, cacheData);
		assertNotSame(before, after, "动态单条 put 后倒排须失效");
	}

	@Test
	public void translateKeyWithoutTranslateManagerDoesNotThrow() {
		HashMap<String, Object[]> cacheData = new HashMap<String, Object[]>();
		TranslateExtend extend = new TranslateExtend();
		extend.cache = "life_null_tm";
		extend.dynamicCache = true;
		extend.index = 1;
		extend.cacheNameAndType = "life_null_tm";
		DynamicCacheFetch fetch = new DynamicCacheFetch() {
			@Override
			public void initialize(AppContext appContext) {
			}

			@Override
			public Object[] getCache(String cacheName, String cacheType, String sid, String[] properties, String key) {
				return new Object[] { key, "X" };
			}

			@Override
			public Map<String, Object[]> getCache(String cacheName, String cacheType, String sid, String[] properties,
					String[] keys) {
				return Collections.emptyMap();
			}
		};
		assertDoesNotThrow(
				() -> TranslateUtils.translateKey(extend, fetch, new DynamicCacheHolder(), cacheData, "k1", null));
		assertTrue(cacheData.containsKey("k1"));
	}

	@Test
	public void fifoWithoutTranslateManagerEvictDoesNotThrow() {
		manager = new FIFODynamicFetchCacheManager();
		// 故意不 setTranslateManager
		TranslateConfigModel model = fifoModel("life_no_tm", 2);
		Map<String, Object[]> cache = manager.getDynamicCache(model, null);
		assertDoesNotThrow(() -> {
			cache.put("a", new Object[] { "a" });
			cache.put("b", new Object[] { "b" });
			cache.put("c", new Object[] { "c" }); // 淘汰回调 tm==null
		});
	}

	@Test
	public void dynamicGroupedClearWithNullTypeClearsAllGroups() throws Exception {
		TranslateManager tm = new TranslateManager();
		manager = new FIFODynamicFetchCacheManager();
		manager.setTranslateManager(tm);
		SqlToyContext context = new SqlToyContext();
		context.setDynamicFecthCacheManager(manager);
		TranslateConfigModel model = fifoModel("life_group_clear", 10);
		model.setDynamicCache(true);
		IgnoreKeyCaseMap<String, TranslateConfigModel> models = new IgnoreKeyCaseMap<>();
		models.put("life_group_clear", model);
		setManagerField(tm, "translateMap", models);
		setManagerField(tm, "sqlToyContext", context);
		setManagerField(tm, "translateCacheManager", new NoopCacheManager());
		@SuppressWarnings("unchecked")
		HashMap<String, Object[]> groupA = (HashMap<String, Object[]>) manager.getDynamicCache(model, "A");
		@SuppressWarnings("unchecked")
		HashMap<String, Object[]> groupB = (HashMap<String, Object[]>) manager.getDynamicCache(model, "B");
		groupA.put("k1", new Object[] { "k1", "A" });
		groupB.put("k2", new Object[] { "k2", "B" });
		tm.clear("life_group_clear", null);
		@SuppressWarnings("unchecked")
		HashMap<String, Object[]> reopenedA = (HashMap<String, Object[]>) manager.getDynamicCache(model, "A");
		@SuppressWarnings("unchecked")
		HashMap<String, Object[]> reopenedB = (HashMap<String, Object[]>) manager.getDynamicCache(model, "B");
		assertTrue(reopenedA.isEmpty(), "cacheType=null 清理动态缓存时应清掉所有分组");
		assertTrue(reopenedB.isEmpty(), "cacheType=null 清理动态缓存时应清掉所有分组");
	}

	@Test
	public void removeCacheClearsDynamicDataAndSkipsGlobalChecker() throws Exception {
		TranslateManager tm = new TranslateManager();
		manager = new FIFODynamicFetchCacheManager();
		manager.setTranslateManager(tm);
		SqlToyContext context = new SqlToyContext();
		context.setDynamicFecthCacheManager(manager);
		TranslateConfigModel model = fifoModel("life_remove", 10);
		model.setDynamicCache(true);
		IgnoreKeyCaseMap<String, TranslateConfigModel> models = new IgnoreKeyCaseMap<>();
		models.put("life_remove", model);
		setManagerField(tm, "translateMap", models);
		setManagerField(tm, "sqlToyContext", context);
		setManagerField(tm, "translateCacheManager", new NoopCacheManager());
		CheckerConfigModel globalChecker = new CheckerConfigModel();
		globalChecker.setId("global-checker");
		globalChecker.setType("service");
		globalChecker.setService("svc");
		globalChecker.setMethod("check");
		globalChecker.setIncrement(false);
		setManagerField(tm, "updateCheckers", new CopyOnWriteArrayList<>(Arrays.asList(globalChecker)));
		@SuppressWarnings("unchecked")
		HashMap<String, Object[]> cache = (HashMap<String, Object[]>) manager.getDynamicCache(model, "A");
		cache.put("k1", new Object[] { "k1", "A" });
		java.util.concurrent.atomic.AtomicBoolean failed = new java.util.concurrent.atomic.AtomicBoolean(false);
		try {
			tm.removeCache("life_remove");
		} catch (Exception e) {
			failed.set(true);
		}
		assertTrue(!failed.get(), "removeCache 不应因全局 checker cache 为 null 抛 NPE");
		@SuppressWarnings("unchecked")
		HashMap<String, Object[]> reopened = (HashMap<String, Object[]>) manager.getDynamicCache(model, "A");
		assertTrue(reopened.isEmpty(), "removeCache 应清理动态缓存数据");
	}

	/** 淘汰回调抛异常不得打断 put:回调内会执行失效动作(可能触发用户租户解析) */
	@Test
	public void fifoEvictListenerFailureDoesNotBreakPut() {
		FIFOMap<String, Object[]> map = new FIFOMap<String, Object[]>(2, 2, 0.75F, true);
		map.setAfterEvictListener(() -> {
			throw new IllegalStateException("simulated evict listener failure");
		});
		assertDoesNotThrow(() -> {
			map.put("a", new Object[] { "a" });
			map.put("b", new Object[] { "b" });
			map.put("c", new Object[] { "c" }); // 触发容量淘汰 + 回调异常
		});
		assertEquals(2, map.size(), "淘汰应继续执行,容量回到上限");
		assertTrue(map.containsKey("c"), "新写入不受回调异常影响");
	}

	private static TranslateConfigModel fifoModel(String name, int maxSize) {
		TranslateConfigModel model = new TranslateConfigModel();
		model.setCache(name);
		model.setDynamicCacheInitSize(maxSize);
		model.setDynamicCacheMaxSize(maxSize);
		model.setDynamicCacheLoadFactor(0.75F);
		model.setKeepAlive(0);
		return model;
	}

	private static TranslateConfigModel cacheModel(String cacheName, int keepAlive) {
		TranslateConfigModel model = new TranslateConfigModel();
		model.setCache(cacheName);
		model.setKeepAlive(keepAlive);
		return model;
	}

	@SuppressWarnings("unchecked")
	private static ConcurrentHashMap<String, Long[]> cacheInitTime(FIFODynamicFetchCacheManager mgr) throws Exception {
		Field field = FIFODynamicFetchCacheManager.class.getDeclaredField("cacheInitTime");
		field.setAccessible(true);
		return (ConcurrentHashMap<String, Long[]>) field.get(mgr);
	}

	private static void invokeTimeoutCheck(FIFODynamicFetchCacheManager mgr) throws Exception {
		Method method = FIFODynamicFetchCacheManager.class.getDeclaredMethod("checkAndRemoveTimeoutData");
		method.setAccessible(true);
		method.invoke(mgr);
	}

	private static void setManagerField(TranslateManager tm, String name, Object value) throws Exception {
		Field field = TranslateManager.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(tm, value);
	}

	private static class NoopCacheManager extends TranslateCacheManager {
		@Override
		public boolean hasCache(String cacheName) {
			return false;
		}

		@Override
		public HashMap<String, Object[]> getCache(String cacheName, String cacheType) {
			return null;
		}

		@Override
		public void put(TranslateConfigModel cacheConfig, String cacheName, String cacheKey,
				HashMap<String, Object[]> cacheValue) {
		}

		@Override
		public void clear(String cacheName, String cacheType) {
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
