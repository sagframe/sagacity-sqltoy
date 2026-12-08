package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.model.SqlToyResult;

/**
 * processSql 多 {@code #[]} 同签名重复调用性能基线(优化前全管道 / 优化后结构缓存对比)。
 * <p>
 * 参与 surefire 默认扫描:断言结果正确 + 宽松耗时上限。数字见控制台与
 * docs/performance-analysis.md §4.1。
 * </p>
 */
public class ProcessSqlPerfTest {

	private static final int FRAGMENTS = 40;
	private static final int WARMUP = 30;
	private static final int MEASURE = 80;
	private static final long LOOSE_MAX_AVG_NANOS = 500_000_000L;

	private static final String SQL;
	private static final String[] NAMES;
	private static final Object[] VALUES;

	static {
		StringBuilder sb = new StringBuilder("select * from t_order t where 1=1");
		NAMES = new String[FRAGMENTS];
		VALUES = new Object[FRAGMENTS];
		for (int i = 0; i < FRAGMENTS; i++) {
			NAMES[i] = "p" + i;
			// 一半 null 一半有值 → 稳定 presence,锻炼裁剪
			VALUES[i] = (i % 2 == 0) ? "v" + i : null;
			sb.append(" #[and t.c").append(i).append("=:").append(NAMES[i]).append(']');
		}
		SQL = sb.toString();
	}

	@AfterEach
	public void resetCacheFlags() {
		ProcessSqlStructureCache.clear();
		ProcessSqlStructureCache.setEnabled(true);
	}

	@Test
	public void repeatedSameSignatureBaseline() {
		SqlToyResult expect = SqlConfigParseUtils.processSql(SQL, NAMES, VALUES, "mysql");
		int expectParams = expect.getParamsValue().length;
		String expectSql = expect.getSql();

		for (int i = 0; i < WARMUP; i++) {
			SqlToyResult once = SqlConfigParseUtils.processSql(SQL, NAMES, VALUES, "mysql");
			assertEquals(expectSql, once.getSql());
			assertEquals(expectParams, once.getParamsValue().length);
		}

		// 计时环不含断言,口径与 §4.1 文档一致
		long start = System.nanoTime();
		for (int i = 0; i < MEASURE; i++) {
			SqlConfigParseUtils.processSql(SQL, NAMES, VALUES, "mysql");
		}
		long elapsed = System.nanoTime() - start;
		double avgMs = elapsed / (double) MEASURE / 1_000_000.0;
		System.out.printf(Locale.ROOT,
				"[process-sql-perf] fragments=%d warmup=%d measure=%d avg=%.3f ms/op total=%.1f ms cache=%s%n",
				FRAGMENTS, WARMUP, MEASURE, avgMs, elapsed / 1_000_000.0,
				ProcessSqlStructureCache.isEnabled() ? "on" : "off");

		SqlToyResult after = SqlConfigParseUtils.processSql(SQL, NAMES, VALUES, "mysql");
		assertEquals(expectSql, after.getSql());
		assertEquals(expectParams, after.getParamsValue().length);
		assertTrue(elapsed / MEASURE < LOOSE_MAX_AVG_NANOS, "同签名重复 processSql 平均耗时过大(avgMs=" + avgMs + ")");
	}

	@Test
	public void cacheHitFasterOrEqualWhenEnabled() {
		ProcessSqlStructureCache.clear();
		ProcessSqlStructureCache.setEnabled(true);
		SqlConfigParseUtils.processSql(SQL, NAMES, VALUES, "mysql");
		assertTrue(ProcessSqlStructureCache.size() > 0, "40 片段 #[] SQL 应写入结构缓存");
		ProcessSqlStructureCache.clear();
		ProcessSqlStructureCache.setEnabled(false);
		long cold;
		try {
			cold = measureAvgNanos();
		} finally {
			ProcessSqlStructureCache.setEnabled(true);
		}
		ProcessSqlStructureCache.clear();
		for (int i = 0; i < 5; i++) {
			SqlConfigParseUtils.processSql(SQL, NAMES, VALUES, "mysql");
		}
		long hot = measureAvgNanos();
		double speedup = cold / (double) Math.max(hot, 1L);
		System.out.printf(Locale.ROOT, "[process-sql-perf] cache speedup cold/hot=%.2fx (cold=%d ns hot=%d ns)%n",
				speedup, cold, hot);
		assertTrue(speedup >= 1.2, "结构缓存命中应至少 1.2× 加速,实际=" + speedup);
	}

	private static long measureAvgNanos() {
		for (int i = 0; i < WARMUP; i++) {
			SqlConfigParseUtils.processSql(SQL, NAMES, VALUES, "mysql");
		}
		long start = System.nanoTime();
		for (int i = 0; i < MEASURE; i++) {
			SqlConfigParseUtils.processSql(SQL, NAMES, VALUES, "mysql");
		}
		return (System.nanoTime() - start) / MEASURE;
	}
}
