package org.sagacity.sqltoy.translate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.ParamFilterProcessor;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.ParamFilterModel;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.translate.cache.impl.TranslateEhcacheManager;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;

/**
 * cache-arg 倒排索引与真实 Ehcache 缓存链路的集成回归。
 * <p>
 * 守护整个索引设计赖以成立的核心假设:<b>TranslateManager.getCacheData 连续返回同一 map 实例,
 * 索引按身份({@link CacheMatchIndex#isFor})复用</b>。该假设此前无任何测试覆盖——性能测试用 fake
 * TranslateManager 返回静态 map、生命周期测试用 FIFO、索引单测用裸 HashMap,均未走真实 Ehcache。
 * </p>
 * <p>
 * 覆盖堆内与 offheap 两种存储:堆内 getCache 直接返回存储实例;offheap 首次 get 反序列化副本后
 * Ehcache 将其缓存进堆内层,后续 get 返回同一实例(身份仍稳定)。并验证 putCacheData/clear 经
 * invalidateMatchIndex 失效后索引重建,以及 filterValue 端到端命中正确。
 * </p>
 */
public class CacheMatchIndexEhcacheIntegrationTest {

	private TranslateEhcacheManager ehcache;

	@AfterEach
	public void tearDown() {
		if (ehcache != null) {
			ehcache.destroy();
			ehcache = null;
		}
	}

	/** 堆内模式:连续取数 map 身份稳定 → 索引复用;put/clear 失效后重建。 */
	@Test
	public void heapCacheReusesIndexUntilInvalidated() throws Exception {
		runIdentityAndInvalidation(0);
	}

	/** offheap 模式:首次 get 反序列化副本经堆内层缓存后身份稳定 → 索引仍复用。 */
	@Test
	public void offheapCacheReusesIndexUntilInvalidated() throws Exception {
		runIdentityAndInvalidation(8);
	}

	private void runIdentityAndInvalidation(int offHeapMB) throws Exception {
		String cacheName = "it_cache_" + offHeapMB;
		SqlToyContext context = new SqlToyContext();
		TranslateManager tm = realManager(context, cacheName, offHeapMB);

		HashMap<String, Object[]> data1 = data("u1", "Alice", "u2", "Bob");
		tm.putCacheData(cacheName, null, data1);

		// 核心假设:连续两次取数返回同一实例,索引按身份复用
		HashMap<String, Object[]> map1 = tm.getCacheData(cacheName, null);
		HashMap<String, Object[]> map2 = tm.getCacheData(cacheName, null);
		assertSame(map1, map2, "连续 getCacheData 须返回同一 map 实例(索引复用前提),offheap=" + offHeapMB);
		CacheMatchIndex idx1 = tm.getOrCreateMatchIndex(cacheName, null, map1);
		CacheMatchIndex idx2 = tm.getOrCreateMatchIndex(cacheName, null, map2);
		assertSame(idx1, idx2, "map 身份稳定时索引须复用,不得每查询重建");

		// 经真实缓存 map 等值命中正确
		Set<Object> matched = new HashSet<Object>();
		List<String> params = new ArrayList<String>(Arrays.asList("alice", "bob"));
		CacheArgExactMatcher.matchExact(map2, idx2, null, params, 0, new int[] { 1 }, 100, 0, null, matched::add);
		assertEquals(new HashSet<Object>(Arrays.asList("u1", "u2")), matched);

		// putCacheData 整体替换 → invalidate → 索引重建
		tm.putCacheData(cacheName, null, data("u3", "Carol"));
		HashMap<String, Object[]> map3 = tm.getCacheData(cacheName, null);
		CacheMatchIndex idx3 = tm.getOrCreateMatchIndex(cacheName, null, map3);
		assertNotSame(idx1, idx3, "putCacheData 后索引须失效重建");

		// clear → invalidate → 重新装入后索引重建
		tm.clear(cacheName, null);
		tm.putCacheData(cacheName, null, data("u4", "Dave"));
		HashMap<String, Object[]> map4 = tm.getCacheData(cacheName, null);
		CacheMatchIndex idx4 = tm.getOrCreateMatchIndex(cacheName, null, map4);
		assertNotSame(idx3, idx4, "clear 后索引须失效重建");
	}

	/** filterValue 端到端:真实 SqlToyContext + 真实 Ehcache,cache-arg 等值命中正确且索引复用。 */
	@Test
	public void filterValueEndToEndThroughRealEhcache() throws Exception {
		String cacheName = "it_e2e";
		SqlToyContext context = new SqlToyContext();
		TranslateManager tm = realManager(context, cacheName, 0);
		set(context, "translateManager", tm);
		tm.putCacheData(cacheName, null, data("u1", "Alice", "u2", "Bob", "t1", "Twin", "t2", "Twin"));

		ParamFilterModel model = new ParamFilterModel("cache-arg", new String[] { "userName" });
		model.setParam("userName");
		model.setCacheName(cacheName);
		model.setCacheKeyIndex(0);
		model.setCacheMappingIndexes(new int[] { 1 });
		model.setCacheMappingMax(100);
		model.setPriorMatchEqual(true);
		model.setCacheNotMatchedReturnSelf(false);

		// 重复参数经真实链路依次消费不同行(金标准)
		Object[] result = ParamFilterProcessor.filterValue(context, new String[] { "userName" },
				new Object[] { new Object[] { "twin", "twin" } }, Collections.singletonList(model));
		Set<String> keys = new HashSet<String>();
		for (Object o : (Object[]) result[0]) {
			keys.add(String.valueOf(o));
		}
		assertEquals(new HashSet<String>(Arrays.asList("t1", "t2")), keys);

		// 两次查询索引复用(map 身份稳定)
		CacheMatchIndex idx1 = tm.getOrCreateMatchIndex(cacheName, null, tm.getCacheData(cacheName, null));
		ParamFilterProcessor.filterValue(context, new String[] { "userName" }, new Object[] { "alice" },
				Collections.singletonList(model));
		CacheMatchIndex idx2 = tm.getOrCreateMatchIndex(cacheName, null, tm.getCacheData(cacheName, null));
		assertSame(idx1, idx2, "端到端多次查询索引须复用");
		assertTrue(idx1.lookupExact("alice", 0, 1).contains("u1"));
	}

	// ============ 接线辅助 ============

	private TranslateManager realManager(SqlToyContext context, String cacheName, int offHeapMB) throws Exception {
		TranslateManager tm = new TranslateManager();
		ehcache = new TranslateEhcacheManager();
		ehcache.init();
		set(tm, "sqlToyContext", context);
		set(tm, "translateCacheManager", ehcache);
		@SuppressWarnings("unchecked")
		IgnoreKeyCaseMap<String, TranslateConfigModel> translateMap = (IgnoreKeyCaseMap<String, TranslateConfigModel>) get(
				tm, "translateMap");
		TranslateConfigModel model = new TranslateConfigModel();
		model.setCache(cacheName);
		model.setDynamicCache(false);
		model.setHeap(1000);
		model.setOffHeap(offHeapMB);
		model.setKeepAlive(0);
		translateMap.put(cacheName, model);
		return tm;
	}

	private static HashMap<String, Object[]> data(String... keyNamePairs) {
		HashMap<String, Object[]> map = new HashMap<String, Object[]>();
		for (int i = 0; i < keyNamePairs.length; i += 2) {
			map.put(keyNamePairs[i], new Object[] { keyNamePairs[i], keyNamePairs[i + 1] });
		}
		return map;
	}

	private static void set(Object target, String field, Object value) throws Exception {
		Field f = target.getClass().getDeclaredField(field);
		f.setAccessible(true);
		f.set(target, value);
	}

	private static Object get(Object target, String field) throws Exception {
		Field f = target.getClass().getDeclaredField(field);
		f.setAccessible(true);
		return f.get(target);
	}
}
