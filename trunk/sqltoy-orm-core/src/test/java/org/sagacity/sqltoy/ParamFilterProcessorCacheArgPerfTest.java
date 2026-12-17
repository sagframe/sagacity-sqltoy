package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.model.ParamFilterModel;
import org.sagacity.sqltoy.translate.TranslateManager;

/**
 * cache-arg 等值匹配性能基线(优化前全表扫 / 优化后 Hash 直查对比)。
 * <p>
 * 参与 surefire 默认扫描:断言结果正确 + 宽松耗时上限(只防挂死,<b>不</b> lock 加速比)。
 * 优化前后本机区间见 docs/performance-analysis.md §3.1(约一个数量级,跨跑批波动约 2~5 倍)。
 * </p>
 */
public class ParamFilterProcessorCacheArgPerfTest {

	private static final int CACHE_ROWS = 10_000;
	private static final int WARMUP = 30;
	private static final int MEASURE = 80;
	/** CI 只防极端挂死;稀疏 10k 行本机通常远低于此,勿把本阈值当作加速比门禁。 */
	private static final long LOOSE_MAX_AVG_NANOS = 500_000_000L; // 500ms/op

	private static final HashMap<String, Object[]> LARGE_CACHE = new HashMap<String, Object[]>(CACHE_ROWS * 2);

	static {
		for (int i = 0; i < CACHE_ROWS; i++) {
			String key = "k" + i;
			LARGE_CACHE.put(key, new Object[] { key, "Name" + i, "Org" + (i % 100), i % 3 });
		}
	}

	@Test
	public void exactMatchBaselineOnTenThousandRows() throws Exception {
		ParamFilterModel model = new ParamFilterModel("cache-arg", new String[] { "userName" });
		model.setParam("userName");
		model.setCacheName("large_user_cache");
		model.setCacheKeyIndex(0);
		model.setCacheMappingIndexes(new int[] { 1 });
		model.setCacheMappingMax(500);
		model.setPriorMatchEqual(true);
		model.setCacheNotMatchedReturnSelf(false);

		SqlToyContext context = contextWith(LARGE_CACHE);
		String needle = "Name" + (CACHE_ROWS - 1);

		for (int i = 0; i < WARMUP; i++) {
			Object[] once = ParamFilterProcessor.filterValue(context, new String[] { "userName" },
					new Object[] { needle }, Collections.singletonList(model));
			assertMatched(once[0], "k" + (CACHE_ROWS - 1));
		}

		long start = System.nanoTime();
		for (int i = 0; i < MEASURE; i++) {
			Object[] once = ParamFilterProcessor.filterValue(context, new String[] { "userName" },
					new Object[] { needle }, Collections.singletonList(model));
			assertMatched(once[0], "k" + (CACHE_ROWS - 1));
		}
		long elapsed = System.nanoTime() - start;
		double avgMs = elapsed / (double) MEASURE / 1_000_000.0;
		System.out.printf(Locale.ROOT,
				"[cache-arg-perf] exact priorMatchEqual rows=%d warmup=%d measure=%d avg=%.3f ms/op total=%.1f ms%n",
				CACHE_ROWS, WARMUP, MEASURE, avgMs, elapsed / 1_000_000.0);

		assertTrue(elapsed / MEASURE < LOOSE_MAX_AVG_NANOS,
				"等值匹配平均耗时过大(avgMs=" + avgMs + "),请检查环境或回归");
	}

	@Test
	public void multiExactParamsBaseline() throws Exception {
		ParamFilterModel model = new ParamFilterModel("cache-arg", new String[] { "userName" });
		model.setParam("userName");
		model.setCacheName("large_user_cache");
		model.setCacheKeyIndex(0);
		model.setCacheMappingIndexes(new int[] { 1 });
		model.setCacheMappingMax(500);
		model.setPriorMatchEqual(true);
		model.setCacheNotMatchedReturnSelf(false);

		SqlToyContext context = contextWith(LARGE_CACHE);
		Object[] needles = new Object[] { "Name0", "Name100", "Name9999" };
		String[] expectKeys = new String[] { "k0", "k100", "k9999" };

		for (int i = 0; i < WARMUP; i++) {
			Object[] once = ParamFilterProcessor.filterValue(context, new String[] { "userName" },
					new Object[] { needles }, Collections.singletonList(model));
			assertMatchedAll(once[0], expectKeys);
		}

		long start = System.nanoTime();
		for (int i = 0; i < MEASURE; i++) {
			Object[] once = ParamFilterProcessor.filterValue(context, new String[] { "userName" },
					new Object[] { needles }, Collections.singletonList(model));
			assertMatchedAll(once[0], expectKeys);
		}
		long elapsed = System.nanoTime() - start;
		double avgMs = elapsed / (double) MEASURE / 1_000_000.0;
		System.out.printf(Locale.ROOT,
				"[cache-arg-perf] multi-exact priorMatchEqual rows=%d params=3 measure=%d avg=%.3f ms/op%n", CACHE_ROWS,
				MEASURE, avgMs);
		assertTrue(elapsed / MEASURE < LOOSE_MAX_AVG_NANOS, "多参数等值平均耗时过大(avgMs=" + avgMs + ")");
	}

	private static void assertMatched(Object matched, String expectedKey) {
		Object[] keys = (Object[]) matched;
		assertEquals(1, keys.length);
		assertEquals(expectedKey, keys[0]);
	}

	private static void assertMatchedAll(Object matched, String... expectedKeys) {
		Object[] keys = (Object[]) matched;
		assertEquals(expectedKeys.length, keys.length);
		for (String expected : expectedKeys) {
			boolean found = false;
			for (Object key : keys) {
				if (expected.equals(key)) {
					found = true;
					break;
				}
			}
			assertTrue(found, "缺少 key:" + expected);
		}
	}

	private static SqlToyContext contextWith(HashMap<String, Object[]> cacheData) throws Exception {
		SqlToyContext context = new SqlToyContext();
		TranslateManager fake = new TranslateManager() {
			@Override
			public HashMap<String, Object[]> getCacheData(String cacheName, String cacheType) {
				return cacheData;
			}
		};
		Field field = SqlToyContext.class.getDeclaredField("translateManager");
		field.setAccessible(true);
		field.set(context, fake);
		return context;
	}
}
