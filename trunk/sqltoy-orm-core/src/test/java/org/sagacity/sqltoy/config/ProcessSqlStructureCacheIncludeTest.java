package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.config.model.SqlType;

/**
 * processSql 结构缓存与 {@code @include} 的真实链路集成测试。
 * <p>
 * 覆盖：{@code @include(sqlId)} / {@code @include(id="sqlId")} / {@code @include(:script)}
 * 三种展开形态；include 先于 processSql 展开，展开后的完整 SQL 参与结构键；动态片段不同文本
 * 但 presence 相同时不得互相命中；片段内出现 {@code @if}/{@code @loop}/{@code is :x} 时整句
 * 排除结构缓存；空片段走 {@code @blank}；countSql include；缓存命中后值敏感段仍按活值重算。
 * </p>
 */
public class ProcessSqlStructureCacheIncludeTest {

	private SqlToyContext context;

	@BeforeEach
	public void setUp() {
		context = new SqlToyContext();
		ProcessSqlStructureCache.clear();
		ProcessSqlStructureCache.setEnabled(true);
	}

	@AfterEach
	public void tearDown() {
		ProcessSqlStructureCache.clear();
		ProcessSqlStructureCache.setEnabled(true);
		if (context != null) {
			context.destroy();
			context = null;
		}
	}

	// ============ 1. 静态 include：展开发生在结构缓存之前 ============

	@Test
	public void staticIncludeExpandsBeforeCacheAndRebindsValues() throws Exception {
		put("frag_staff", "staff_name=:staffName", null);
		put("q_staff", "select * from sys_user where 1=1 @include(\"frag_staff\") #[and status=:status]", null);

		Map<String, Object> full = params("staffName", "A", "status", "1");
		SqlToyResult offFull = queryWithCache(false, "q_staff", "mysql", full);
		SqlToyResult onFull = queryWithCache(true, "q_staff", "mysql", full);
		SqlToyResult onFullAgain = query("q_staff", "mysql", full);

		assertTrue(onFull.getSql().contains("staff_name=?"), onFull.getSql());
		assertFalse(onFull.getSql().contains("@include"), onFull.getSql());
		assertResultEquals(offFull, onFull);
		assertResultEquals(offFull, onFullAgain);
		assertEquals(2, onFull.getParamsValue().length);
		assertEquals(1, ProcessSqlStructureCache.size());

		// 异 presence 不得命中已有条目：关闭缓存取基准(不清理，保留 full 条目)，
		// 再开启后 partial 必须 miss 并新增独立键
		Map<String, Object> onlyStaff = params("staffName", "B", "status", null);
		ProcessSqlStructureCache.setEnabled(false);
		SqlToyResult offPartial = query("q_staff", "mysql", onlyStaff);
		ProcessSqlStructureCache.setEnabled(true);
		SqlToyResult onPartial = query("q_staff", "mysql", onlyStaff);
		SqlToyResult onPartialAgain = query("q_staff", "mysql", onlyStaff);

		assertFalse(onPartial.getSql().contains("status=?"), onPartial.getSql());
		assertTrue(onPartial.getSql().contains("staff_name=?"), onPartial.getSql());
		assertResultEquals(offPartial, onPartial);
		assertResultEquals(offPartial, onPartialAgain);
		assertEquals(1, onPartial.getParamsValue().length);
		assertEquals("B", onPartial.getParamsValue()[0]);
		assertEquals(2, ProcessSqlStructureCache.size(), "不同 presence 应各自独立条目");
	}

	@Test
	public void staticIncludeIdFormAndDialectVariantUseHitKey() throws Exception {
		put("frag_id", "t.name like :name", null);
		put("frag_id_mysql", "ifnull(t.name,'') like :name", null);
		put("q_variant", "select * from t where 1=1 @include(id=\"frag_id\") #[and a=:a]", null);
		put("q_variant_mysql", "select * from t where 1=1 @include(id=\"frag_id\") #[and a=:a] and t.variant=1",
				null);

		// mysql 变体独立缓存在 q_variant_mysql 键位，base 不被污染
		SqlToyConfig mysql = context.getSqlToyConfig("q_variant", SqlType.search, "mysql", null);
		assertTrue(mysql.getSql("mysql").contains("ifnull"), mysql.getSql("mysql"));
		assertTrue(mysql.getSql("mysql").contains("t.variant=1"), mysql.getSql("mysql"));

		// oracle 仍取 base 片段
		SqlToyConfig oracle = context.getSqlToyConfig("q_variant", SqlType.search, "oracle", null);
		assertTrue(oracle.getSql("oracle").contains("like :name"), oracle.getSql("oracle"));
		assertFalse(oracle.getSql("oracle").contains("ifnull"), oracle.getSql("oracle"));

		Map<String, Object> params = params("name", "n%", "a", "A");
		SqlToyResult off = queryWithCache(false, "q_variant", "oracle", params);
		SqlToyResult on = queryWithCache(true, "q_variant", "oracle", params);
		assertResultEquals(off, on);
		assertTrue(ProcessSqlStructureCache.size() > 0);
	}

	@Test
	public void staticIncludeFragmentWithDirectivesIsExcludedFromCache() throws Exception {
		put("frag_if", "select * from t2 where 1=1 #[@if(:flag==1) and x=:x]", null);
		put("q_if", "select * from t where 1=1 @include(\"frag_if\")", null);
		ProcessSqlStructureCache.clear();
		SqlToyResult ifResult = query("q_if", "mysql", params("flag", 1, "x", "X"));
		assertTrue(ifResult.getSql().contains("x=?"), ifResult.getSql());
		assertEquals(0, ProcessSqlStructureCache.size(), "include 展开后含 @if 的 SQL 不得入结构缓存");

		put("frag_loop", "select * from t2 where id in (#[@loop(:ids, ':ids[i]', ',')])", null);
		put("q_loop", "select * from t where 1=1 @include(\"frag_loop\")", null);
		ProcessSqlStructureCache.clear();
		query("q_loop", "mysql", params("ids", Arrays.asList(1, 2)));
		assertEquals(0, ProcessSqlStructureCache.size(), "include 展开后含 @loop 的 SQL 不得入结构缓存");

		put("frag_is", "select * from t2 where 1=1 #[and c is :c]", null);
		put("q_is", "select * from t where 1=1 @include(\"frag_is\")", null);
		ProcessSqlStructureCache.clear();
		SqlToyResult isResult = query("q_is", "mysql", params("c", null));
		assertTrue(isResult.getSql().toLowerCase().contains(" is null"), isResult.getSql());
		assertEquals(0, ProcessSqlStructureCache.size(), "include 展开后含 is 谓词的 SQL 不得入结构缓存");

		// include 本身位于 @if 片段内部：loader 先展开 include，最终 SQL 仍含 @if，整句排除
		put("frag_in_if", "and x=:x", null);
		put("q_include_in_if",
				"select * from t where 1=1 #[@if(:flag==1) @include(\"frag_in_if\")]", null);
		ProcessSqlStructureCache.clear();
		SqlToyResult inIf = query("q_include_in_if", "mysql", params("flag", 1, "x", "X"));
		assertTrue(inIf.getSql().contains("x=?"), inIf.getSql());
		assertEquals(0, ProcessSqlStructureCache.size(), "include 位于 @if 内时仍不得入结构缓存");
	}

	// ============ 2. 动态 include：展开结果决定结构键 ============

	@Test
	public void dynamicIncludeDifferentFragmentsSamePresenceDoNotCollide() throws Exception {
		put("dq", "select * from t where 1=1 #[and a=:a] @include(:part)", null);

		Map<String, Object> status = params("part", "and t.status=:v", "a", "A", "v", "S");
		Map<String, Object> type = params("part", "and t.type=:v", "a", "A", "v", "S");

		SqlToyResult offStatus = queryWithCache(false, "dq", "mysql", status);
		SqlToyResult offType = queryWithCache(false, "dq", "mysql", type);
		assertTrue(offStatus.getSql().contains("t.status=?"), offStatus.getSql());
		assertTrue(offType.getSql().contains("t.type=?"), offType.getSql());

		ProcessSqlStructureCache.setEnabled(true);
		ProcessSqlStructureCache.clear();
		SqlToyResult onStatus = query("dq", "mysql", status);
		SqlToyResult onType = query("dq", "mysql", type);
		SqlToyResult onStatusAgain = query("dq", "mysql", status);

		assertTrue(onStatus.getSql().contains("t.status=?"), onStatus.getSql());
		assertTrue(onType.getSql().contains("t.type=?"), onType.getSql());
		assertNotEquals(onStatus.getSql(), onType.getSql(), "不同动态片段不得互相命中");
		assertResultEquals(offStatus, onStatus);
		assertResultEquals(offType, onType);
		assertResultEquals(offStatus, onStatusAgain);
		assertEquals(2, ProcessSqlStructureCache.size(), "两个不同展开 SQL 应各自成键");
	}

	@Test
	public void dynamicIncludeBlankOrMissingBecomesAtBlank() throws Exception {
		put("dq_blank", "select * from t where 1=1 #[and a=:a] @include(:part)", null);

		Map<String, Object> blank = params("part", "   ", "a", "A");
		SqlToyResult offBlank = queryWithCache(false, "dq_blank", "mysql", blank);
		SqlToyResult onBlank = queryWithCache(true, "dq_blank", "mysql", blank);
		SqlToyResult onBlankAgain = query("dq_blank", "mysql", blank);

		assertFalse(onBlank.getSql().toLowerCase().contains("@blank"), onBlank.getSql());
		assertFalse(onBlank.getSql().contains("part"), onBlank.getSql());
		assertTrue(onBlank.getSql().contains("a=?"), onBlank.getSql());
		assertResultEquals(offBlank, onBlank);
		assertResultEquals(offBlank, onBlankAgain);

		// 空串与空白串结构签名同为 PRESENT，且展开文本一致 → 命中同一条目，结果必须一致
		Map<String, Object> empty = params("part", "", "a", "A");
		SqlToyResult onEmpty = query("dq_blank", "mysql", empty);
		assertResultEquals(offBlank, onEmpty);

		// 片段参数缺失 → 结构签名 MISSING，独立条目但结果相同
		Map<String, Object> missing = params("a", "A");
		SqlToyResult onMissing = query("dq_blank", "mysql", missing);
		assertResultEquals(offBlank, onMissing);
		assertEquals(2, ProcessSqlStructureCache.size());
	}

	@Test
	public void dynamicIncludeFragmentDirectivesAreExcluded() throws Exception {
		put("dq_directive", "select * from t where 1=1 @include(:part)", null);

		ProcessSqlStructureCache.clear();
		query("dq_directive", "mysql", params("part", "#[@if(:flag==1) and x=:x]", "flag", 1, "x", "X"));
		assertEquals(0, ProcessSqlStructureCache.size(), "@if 片段不得入缓存");

		ProcessSqlStructureCache.clear();
		query("dq_directive", "mysql",
				params("part", "#[and id in (#[@loop(:ids, ':ids[i]', ',')])]", "ids", Arrays.asList(1, 2)));
		assertEquals(0, ProcessSqlStructureCache.size(), "@loop 片段不得入缓存");

		ProcessSqlStructureCache.clear();
		query("dq_directive", "mysql", params("part", "#[and c is :c]", "c", null));
		assertEquals(0, ProcessSqlStructureCache.size(), "is 片段不得入缓存");
	}

	@Test
	public void dynamicIncludeCanNestStaticInclude() throws Exception {
		put("frag_nested", "#[and t.kind=:kind]", null);
		put("dq_nested", "select * from t where 1=1 @include(:part)", null);
		Map<String, Object> params = params("part", "@include(\"frag_nested\")", "kind", "K");

		SqlToyResult off = queryWithCache(false, "dq_nested", "mysql", params);
		SqlToyResult on = queryWithCache(true, "dq_nested", "mysql", params);
		SqlToyResult onAgain = query("dq_nested", "mysql", params);

		assertTrue(on.getSql().contains("t.kind=?"), on.getSql());
		assertFalse(on.getSql().toLowerCase().contains("@include"), on.getSql());
		assertResultEquals(off, on);
		assertResultEquals(off, onAgain);
		assertTrue(ProcessSqlStructureCache.size() > 0);
	}

	// ============ 3. include 与值敏感段 / countSql ============

	@Test
	public void valueSensitivePhasesStillRunOnIncludeCacheHit() throws Exception {
		put("frag_value", "t.status=:status", null);
		put("q_value", "select * from t where 1=1 @include(\"frag_value\") #[and v=@value(:v)]", null);

		Map<String, Object> first = params("status", "1", "v", "X");
		SqlToyResult offFirst = queryWithCache(false, "q_value", "mysql", first);
		ProcessSqlStructureCache.setEnabled(true);
		ProcessSqlStructureCache.clear();
		SqlToyResult onFirst = query("q_value", "mysql", first);
		assertResultEquals(offFirst, onFirst);
		assertTrue(onFirst.getSql().contains("=X"), onFirst.getSql());

		// 同 presence、不同值：命中结构缓存后 @value 仍按活值重算
		Map<String, Object> second = params("status", "2", "v", "Y");
		SqlToyResult offSecond = queryWithCache(false, "q_value", "mysql", second);
		ProcessSqlStructureCache.setEnabled(true);
		ProcessSqlStructureCache.clear();
		query("q_value", "mysql", first);
		SqlToyResult onSecond = query("q_value", "mysql", second);
		assertResultEquals(offSecond, onSecond);
		assertTrue(onSecond.getSql().contains("=Y"), onSecond.getSql());
		assertFalse(onSecond.getSql().contains("=X"), onSecond.getSql());
	}

	@Test
	public void countSqlIncludeExpandsThroughLoaderThenCache() throws Exception {
		put("frag_count", "from t2 where 1=1 #[and x=:x]", null);
		SqlToyConfig config = put("q_count", "select * from t where 1=1 #[and a=:a]", null);
		config.setCountSql("select count(1) @include(\"frag_count\")");
		config.setHasIncludeSql(true);

		SqlToyConfig expanded = context.getSqlToyConfig("q_count", SqlType.search, "mysql", null);
		String countSql = expanded.getCountSql("mysql");
		assertTrue(countSql.contains("from t2 where 1=1 #[and x=:x]"), countSql);
		assertFalse(countSql.toLowerCase().contains("@include"), countSql);

		Map<String, Object> params = params("x", "X", "a", "A");
		SqlToyResult off = queryWithCache(false, "q_count", "mysql", params);
		SqlToyResult on = queryWithCache(true, "q_count", "mysql", params);
		SqlToyResult countResult;
		ProcessSqlStructureCache.setEnabled(true);
		ProcessSqlStructureCache.clear();
		SqlToyConfig again = context.getSqlToyConfig("q_count", SqlType.search, "mysql", null);
		countResult = SqlConfigParseUtils.processSql(again.getCountSql("mysql"), params, "mysql");
		assertTrue(countResult.getSql().contains("x=?"), countResult.getSql());
		assertEquals(1, countResult.getParamsValue().length);
		assertEquals("X", countResult.getParamsValue()[0]);
		assertEquals(1, ProcessSqlStructureCache.size(), "countSql 结构段也应入缓存");
		assertResultEquals(off, on);
	}

	// ============ 4. 容量、并发与销毁 ============

	@Test
	public void boundedCacheEvictsButKeepsResultsCorrect() {
		String[] names = { "a" };
		Object[] values = { "A" };
		String sql;
		ProcessSqlStructureCache.clear();
		for (int i = 0; i < 2200; i++) {
			sql = "select * from t where 1=1 #[and a=:a] /*" + i + "*/";
			SqlToyResult result = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
			assertTrue(result.getSql().contains("a=?"), result.getSql());
			assertEquals(1, result.getParamsValue().length);
		}
		assertTrue(ProcessSqlStructureCache.size() > 0);
		assertTrue(ProcessSqlStructureCache.size() <= 2048,
				"结构缓存必须有界，实际=" + ProcessSqlStructureCache.size());

		// 淘汰后的键重新计算仍须正确
		sql = "select * from t where 1=1 #[and a=:a] /*2199*/";
		SqlToyResult again = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		assertTrue(again.getSql().contains("a=?"), again.getSql());
		assertArrayEquals(values, again.getParamsValue());
	}

	@Test
	public void destroyKeepsSharedStructureCache() {
		String sql = "select * from t where 1=1 #[and a=:a]";
		SqlConfigParseUtils.processSql(sql, new String[] { "a" }, new Object[] { "A" }, "mysql");
		assertTrue(ProcessSqlStructureCache.size() > 0);
		context.destroy();
		assertTrue(ProcessSqlStructureCache.size() > 0,
				"SqlToyContext.destroy() 不应清空其它context仍可复用的JVM级共享结构缓存");
		context = null;
	}

	@Test
	public void randomDynamicIncludeCorpusMatchesCacheOff() throws Exception {
		put("dq_fuzz", "select * from t where 1=1 #[and a=:a] @include(:part)", null);
		put("frag_fuzz", "#[and t.nested=:nested]", null);
		String[] fragments = { "and t.f0=:v", "and t.f1 like :v", "and t.f2 in (:v)", "#[and t.f3=:v]",
				"#[and t.f4 like :v]", "#[@blank(:v) and t.f5=:v]", "", "   ", "@include(\"frag_fuzz\")" };
		Object[] values = { "X", "", null, Collections.emptyList(), Arrays.asList(1, 2) };
		Random random = new Random(20261208L);
		for (int i = 0; i < 45; i++) {
			String fragment = fragments[random.nextInt(fragments.length)];
			Map<String, Object> params = params("part", fragment, "a", values[random.nextInt(values.length)], "v",
					values[random.nextInt(values.length)], "nested", "N");
			ProcessSqlStructureCache.setEnabled(false);
			ProcessSqlStructureCache.clear();
			SqlToyResult off = query("dq_fuzz", "mysql", params);
			ProcessSqlStructureCache.setEnabled(true);
			ProcessSqlStructureCache.clear();
			SqlToyResult on = query("dq_fuzz", "mysql", params);
			SqlToyResult onAgain = query("dq_fuzz", "mysql", params);
			assertResultEquals(off, on);
			assertResultEquals(off, onAgain);
		}
	}

	@Test
	public void concurrentDynamicIncludesDoNotCrossTalk() throws Exception {
		put("dq_concurrent", "select * from t where 1=1 #[and a=:a] @include(:part)", null);
		final Map<String, Object> status = params("part", "and t.status=:v", "a", "A", "v", "S");
		final Map<String, Object> type = params("part", "and t.type=:v", "a", "A", "v", "S");

		// 先各跑一次建立缓存，再并发读写
		query("dq_concurrent", "mysql", status);
		query("dq_concurrent", "mysql", type);
		final int threads = 8;
		final int loops = 40;
		final CountDownLatch start = new CountDownLatch(1);
		final CountDownLatch done = new CountDownLatch(threads);
		final AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
		for (int t = 0; t < threads; t++) {
			final boolean useStatus = (t % 2 == 0);
			new Thread(() -> {
				try {
					start.await();
					for (int i = 0; i < loops; i++) {
						Map<String, Object> params = useStatus ? status : type;
						SqlToyResult r = query("dq_concurrent", "mysql", params);
						String expected = useStatus ? "t.status=?" : "t.type=?";
						if (!r.getSql().contains(expected) || r.getParamsValue().length != 2
								|| !"A".equals(r.getParamsValue()[0]) || !"S".equals(r.getParamsValue()[1])) {
							throw new AssertionError("并发结果错乱:" + r.getSql() + " "
									+ Arrays.toString(r.getParamsValue()));
						}
					}
				} catch (Throwable e) {
					failure.compareAndSet(null, e);
				} finally {
					done.countDown();
				}
			}).start();
		}
		start.countDown();
		done.await();
		if (failure.get() != null) {
			throw new AssertionError("并发执行失败", failure.get());
		}
	}

	// ============ helpers ============

	private SqlToyConfig put(String id, String sql, String dialect) throws Exception {
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(sql, dialect, SqlType.search);
		config.setId(id);
		if (SqlToyConstants.INCLUDE_PATTERN.matcher(sql).find()) {
			config.setHasIncludeSql(true);
		}
		context.getScriptLoader().putSqlToyConfig(config);
		return config;
	}

	private SqlToyResult query(String sqlId, String dialect, Map<String, Object> params) {
		SqlToyConfig config = context.getSqlToyConfig(sqlId, SqlType.search, dialect, params);
		return SqlConfigParseUtils.processSql(config.getSql(dialect), params, dialect);
	}

	private SqlToyResult queryWithCache(boolean enabled, String sqlId, String dialect, Map<String, Object> params) {
		ProcessSqlStructureCache.setEnabled(enabled);
		ProcessSqlStructureCache.clear();
		return query(sqlId, dialect, params);
	}

	private static Map<String, Object> params(Object... keyValues) {
		Map<String, Object> map = new LinkedHashMap<String, Object>();
		for (int i = 0; i < keyValues.length; i += 2) {
			map.put((String) keyValues[i], keyValues[i + 1]);
		}
		return map;
	}

	private static void assertResultEquals(SqlToyResult expected, SqlToyResult actual) {
		assertNotNull(actual, "实际结果不得为null");
		assertEquals(expected.getSql(), actual.getSql(), "SQL不一致");
		assertArrayEquals(expected.getParamsValue(), actual.getParamsValue(), "参数值不一致");
	}
}
