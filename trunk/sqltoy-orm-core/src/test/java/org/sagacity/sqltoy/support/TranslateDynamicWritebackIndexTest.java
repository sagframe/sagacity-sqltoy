package org.sagacity.sqltoy.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.translate.CacheArgExactMatcher;
import org.sagacity.sqltoy.translate.CacheMatchIndex;
import org.sagacity.sqltoy.translate.DynamicCacheFetch;
import org.sagacity.sqltoy.translate.TranslateHandler;
import org.sagacity.sqltoy.translate.TranslateManager;
import org.sagacity.sqltoy.translate.cache.impl.FIFODynamicFetchCacheManager;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;

/**
 * SqlToyDaoSupport#translate 动态缓存回写(cache.putAll)后必须失效 cache-arg 等值倒排,
 * 否则新回写的 key 在下次 clear/检测/淘汰前都查不到(与 TranslateUtils 动态 putAll 路径对齐)。
 */
public class TranslateDynamicWritebackIndexTest {

	private static final String CACHE_NAME = "dyn_user_cache";

	private static final TranslateHandler HANDLER = new TranslateHandler() {
		@Override
		public Object getKey(Object row) {
			return ((Object[]) row)[0];
		}

		@Override
		public void setName(Object row, String name) {
			((Object[]) row)[1] = name;
		}
	};

	@Test
	public void dynamicWritebackInvalidatesMatchIndex() throws Exception {
		SqlToyContext context = new SqlToyContext();
		TranslateManager translateManager = new TranslateManager() {
			@Override
			public TranslateConfigModel getCacheConfig(String cacheName) {
				return dynamicModel(cacheName);
			}
		};
		FIFODynamicFetchCacheManager cacheManager = new FIFODynamicFetchCacheManager();
		cacheManager.setTranslateManager(translateManager);
		// SqlToyContext 仅在 initialize 中创建并注入 translateManager,用例直接反射置入
		Field field = SqlToyContext.class.getDeclaredField("translateManager");
		field.setAccessible(true);
		field.set(context, translateManager);
		context.setDynamicFecthCacheManager(cacheManager);
		context.setDynamicCacheFetch(new FakeDynamicCacheFetch());

		HashMap<String, Object[]> dynamicCache = cacheManager.getDynamicCache(dynamicModel(CACHE_NAME), null);
		CacheMatchIndex before = translateManager.getOrCreateMatchIndex(CACHE_NAME, null, dynamicCache);
		before.ensureColumns(0, 1);
		assertEquals(0, exactMatch(translateManager, dynamicCache, "user-9").size(), "回写前不应命中");

		Dao dao = new Dao();
		dao.setSqlToyContext(context);
		List<Object[]> rows = new ArrayList<Object[]>();
		rows.add(new Object[] { "k9", null });
		dao.doTranslate(rows, CACHE_NAME, null);
		assertEquals("User-9", rows.get(0)[1], "回写后应立即完成翻译");
		assertTrue(dynamicCache.containsKey("k9"));

		CacheMatchIndex after = translateManager.getOrCreateMatchIndex(CACHE_NAME, null, dynamicCache);
		assertNotSame(before, after, "动态缓存回写后等值倒排必须失效");
		assertEquals(java.util.Collections.singleton("k9"), exactMatch(translateManager, dynamicCache, "user-9"),
				"失效后等值匹配须命中新回写的行");
	}

	private static java.util.Set<Object> exactMatch(TranslateManager translateManager,
			HashMap<String, Object[]> cache, String param) {
		CacheMatchIndex index = translateManager.getOrCreateMatchIndex(CACHE_NAME, null, cache);
		List<String> low = new ArrayList<String>();
		low.add(param.toLowerCase(Locale.ROOT));
		java.util.Set<Object> matched = new java.util.HashSet<Object>();
		CacheArgExactMatcher.matchExact(cache, index, new ArrayList<String>(low), low, 0, new int[] { 1 }, 500, 0,
				null, matched::add);
		return matched;
	}

	private static TranslateConfigModel dynamicModel(String cacheName) {
		TranslateConfigModel model = new TranslateConfigModel();
		model.setCache(cacheName);
		model.setDynamicCache(true);
		model.setDynamicCacheInitSize(8);
		model.setDynamicCacheMaxSize(64);
		model.setDynamicCacheLoadFactor(0.75F);
		model.setKeepAlive(0);
		return model;
	}

	private static class Dao extends SqlToyDaoSupport {
		void doTranslate(List<Object[]> dataSet, String cacheName, String cacheType) {
			translate(dataSet, cacheName, cacheType, Integer.valueOf(1), HANDLER);
		}
	}

	/** 批量未命中时回写 {"k9": {"k9","User-9"}} */
	private static class FakeDynamicCacheFetch implements DynamicCacheFetch {
		@Override
		public void initialize(AppContext appContext) {
		}

		@Override
		public Object[] getCache(String cacheName, String cacheType, String sid, String[] properties, String key) {
			return "k9".equals(key) ? new Object[] { "k9", "User-9" } : null;
		}

		@Override
		public Map<String, Object[]> getCache(String cacheName, String cacheType, String sid, String[] properties,
				String[] keys) {
			Map<String, Object[]> result = new HashMap<String, Object[]>();
			result.put("k9", new Object[] { "k9", "User-9" });
			return result;
		}
	}
}
