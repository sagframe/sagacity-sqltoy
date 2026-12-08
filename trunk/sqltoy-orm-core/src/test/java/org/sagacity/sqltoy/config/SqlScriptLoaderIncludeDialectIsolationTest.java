package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;

/**
 * 静态 include 方言变体隔离的细化回归:被 include 的 sqlId 存在方言变体时,父 SQL 不按单一 key
 * 回写展开缓存,按查询方言重新展开。
 * <p>
 * 覆盖:base/变体两种先后顺序、id= 形态、dialect_sqlId 命名、mysql57 回退、一父多 include、
 * countSql-only、代码 SQL、父 SQL 方言变体、无变体仍缓存、null 方言、三方言、并发、动态父嵌套静态。
 * </p>
 */
public class SqlScriptLoaderIncludeDialectIsolationTest {

	private SqlScriptLoader loader;

	@BeforeEach
	public void setUp() {
		loader = new SqlScriptLoader();
	}

	@Test
	public void baseFallbackFirstThenVariantDialectReexpands() throws Exception {
		seedNameFragment();
		put("q_user", "select * from sys_user t where 1=1 @include(\"frag_name\")");

		// 反复交替,确认每次都会按当前方言重新展开(没有把首次结果固化)
		for (int i = 0; i < 3; i++) {
			String oracleSql = main("q_user", "oracle");
			assertTrue(oracleSql.contains("t.name like :name"), oracleSql);
			assertFalse(oracleSql.contains("t.db='mysql'"), oracleSql);
			assertTrue(loader.getSqlToyConfig("q_user").isHasIncludeSql(), "存在方言变体时父配置不得回写展开结果");

			String mysqlSql = main("q_user", "mysql");
			assertTrue(mysqlSql.contains("t.db='mysql'"), mysqlSql);
		}
	}

	@Test
	public void variantDialectFirstThenBaseFallbackReexpands() throws Exception {
		seedNameFragment();
		put("q_user", "select * from sys_user t where 1=1 @include(\"frag_name\")");

		String mysqlSql = main("q_user", "mysql");
		assertTrue(mysqlSql.contains("t.db='mysql'"), mysqlSql);
		assertTrue(loader.getSqlToyConfig("q_user").isHasIncludeSql());

		String oracleSql = main("q_user", "oracle");
		assertTrue(oracleSql.contains("t.name like :name"), oracleSql);
		assertFalse(oracleSql.contains("t.db='mysql'"), oracleSql);
	}

	@Test
	public void includeIdFormIsIsolated() throws Exception {
		seedNameFragment();
		put("q_user", "select * from sys_user t where 1=1 @include(id=\"frag_name\")");

		assertTrue(main("q_user", "oracle").contains("t.name like :name"));
		assertTrue(main("q_user", "mysql").contains("t.db='mysql'"));
	}

	@Test
	public void dialectSuffixNamingVariantIsDetected() throws Exception {
		put("frag_name", "t.name like :name");
		put("mysql_frag_name", "t.name like :name and t.db='mysql'");
		put("q_user", "select * from sys_user t where 1=1 @include(\"frag_name\")");

		// 先 oracle 回退 base,再 mysql 必须重新展开并命中 mysql_frag_name
		assertTrue(main("q_user", "oracle").contains("t.name like :name"));
		assertTrue(main("q_user", "mysql").contains("t.db='mysql'"));
	}

	@Test
	public void fallbackDialectVariantIsDetected() throws Exception {
		seedNameFragment();
		put("q_user", "select * from sys_user t where 1=1 @include(\"frag_name\")");

		// mysql57 无 frag_name_mysql57,回退 frag_name_mysql;仍属方言敏感
		String mysql57Sql = main("q_user", "mysql57");
		assertTrue(mysql57Sql.contains("t.db='mysql'"), mysql57Sql);
		assertTrue(loader.getSqlToyConfig("q_user").isHasIncludeSql());

		String oracleSql = main("q_user", "oracle");
		assertTrue(oracleSql.contains("t.name like :name"), oracleSql);
		assertFalse(oracleSql.contains("t.db='mysql'"), oracleSql);
	}

	@Test
	public void multipleIncludesOneVariantOneBaseReexpand() throws Exception {
		put("frag_a", "t.a=:a");
		put("frag_a_mysql", "t.a=:a and t.a_db='mysql'");
		put("frag_b", "t.b=:b");
		put("q_multi", "select * from t where 1=1 @include(\"frag_a\") @include(\"frag_b\")");

		String mysqlSql = main("q_multi", "mysql");
		assertTrue(mysqlSql.contains("t.a_db='mysql'"), mysqlSql);
		assertTrue(mysqlSql.contains("t.b=:b"), mysqlSql);

		String oracleSql = main("q_multi", "oracle");
		assertFalse(oracleSql.contains("t.a_db='mysql'"), oracleSql);
		assertTrue(oracleSql.contains("t.b=:b"), oracleSql);
	}

	@Test
	public void countSqlOnlyIncludeWithVariantIsNotCached() throws Exception {
		put("frag_count", "from sys_user t where 1=1");
		put("frag_count_mysql", "from sys_user t where t.db='mysql'");
		SqlToyConfig config = put("q_page", "select * from sys_user t where 1=1 #[and t.id=:id]",
				"select count(1) @include(\"frag_count\")");

		String mysqlCount = count("q_page", "mysql");
		assertTrue(mysqlCount.contains("t.db='mysql'"), mysqlCount);

		String oracleCount = count("q_page", "oracle");
		assertFalse(oracleCount.contains("t.db='mysql'"), oracleCount);
		assertTrue(loader.getSqlToyConfig("q_page").isHasIncludeSql());
		assertEquals("select * from sys_user t where 1=1 #[and t.id=:id]", config.getSql());
	}

	@Test
	public void codeSqlIncludeWithVariantIsNotCached() throws Exception {
		seedNameFragment();
		String codeSql = "select * from sys_user t where 1=1 @include(\"frag_name\")";

		String oracleSql = loader.getSqlConfig(codeSql, SqlType.search, "oracle", null, false).getSql("oracle");
		assertTrue(oracleSql.contains("t.name like :name"), oracleSql);
		assertFalse(oracleSql.contains("t.db='mysql'"), oracleSql);

		String mysqlSql = loader.getSqlConfig(codeSql, SqlType.search, "mysql", null, false).getSql("mysql");
		assertTrue(mysqlSql.contains("t.db='mysql'"), mysqlSql);
	}

	@Test
	public void parentDialectVariantStillCorrect() throws Exception {
		seedNameFragment();
		put("q_user", "select * from sys_user t where 1=1 @include(\"frag_name\")");
		put("q_user_mysql", "select * from sys_user t where 1=1 @include(\"frag_name\")");

		assertTrue(main("q_user", "mysql").contains("t.db='mysql'"));
		String oracleSql = main("q_user", "oracle");
		assertTrue(oracleSql.contains("t.name like :name"), oracleSql);
		assertFalse(oracleSql.contains("t.db='mysql'"), oracleSql);
	}

	@Test
	public void mainAndCountSqlVariantsBothReexpanded() throws Exception {
		put("frag_main", "t.name like :name");
		put("frag_main_mysql", "t.name like :name and t.db='mysql'");
		put("frag_count", "from sys_user t where 1=1");
		put("frag_count_mysql", "from sys_user t where t.db='mysql'");
		put("q_page", "select * from sys_user t where 1=1 @include(\"frag_main\")",
				"select count(1) @include(\"frag_count\")");

		SqlToyConfig mysqlConfig = loader.getSqlConfig("q_page", SqlType.search, "mysql", null, false);
		assertTrue(mysqlConfig.getSql("mysql").contains("t.db='mysql'"), mysqlConfig.getSql("mysql"));
		assertTrue(mysqlConfig.getCountSql("mysql").contains("t.db='mysql'"), mysqlConfig.getCountSql("mysql"));

		SqlToyConfig oracleConfig = loader.getSqlConfig("q_page", SqlType.search, "oracle", null, false);
		assertFalse(oracleConfig.getSql("oracle").contains("t.db='mysql'"), oracleConfig.getSql("oracle"));
		assertFalse(oracleConfig.getCountSql("oracle").contains("t.db='mysql'"), oracleConfig.getCountSql("oracle"));
		assertTrue(loader.getSqlToyConfig("q_page").isHasIncludeSql());
	}

	@Test
	public void includeInsideIfWithVariantReexpandsPerDialect() throws Exception {
		seedNameFragment();
		put("q_if", "select * from sys_user t where 1=1 #[@if(:flag==1) @include(\"frag_name\")]");

		String mysqlSql = main("q_if", "mysql");
		assertTrue(mysqlSql.contains("t.db='mysql'"), mysqlSql);
		assertTrue(mysqlSql.contains("@if"), mysqlSql);

		String oracleSql = main("q_if", "oracle");
		assertTrue(oracleSql.contains("t.name like :name"), oracleSql);
		assertFalse(oracleSql.contains("t.db='mysql'"), oracleSql);
	}

	@Test
	public void oracle11FallbackVariantDetectedAfterBaseFirst() throws Exception {
		put("frag_name", "t.name like :name");
		put("frag_name_oracle", "t.name like :name and t.db='oracle'");
		put("q_user", "select * from sys_user t where 1=1 @include(\"frag_name\")");

		// db2 无变体,先回退 base;oracle11 回退 frag_name_oracle,必须重新展开
		assertFalse(main("q_user", "db2").contains("t.db="));
		assertTrue(main("q_user", "oracle11").contains("t.db='oracle'"));
	}

	@Test
	public void fastIncludeWithVariantReexpandsPerDialect() throws Exception {
		seedNameFragment();
		put("q_fast",
				"select * from sys_user t where 1=1 @include(\"frag_name\") @fast(select * from t2 where 1=1)");

		String mysqlSql = main("q_fast", "mysql");
		assertTrue(mysqlSql.contains("t.db='mysql'"), mysqlSql);

		String oracleSql = main("q_fast", "oracle");
		assertTrue(oracleSql.contains("t.name like :name"), oracleSql);
		assertFalse(oracleSql.contains("t.db='mysql'"), oracleSql);
	}

	@Test
	public void noVariantStillCachesIncludeExpansion() throws Exception {
		put("frag_common", "t.name like :name");
		put("q_common", "select * from sys_user t where 1=1 @include(\"frag_common\")");

		assertTrue(main("q_common", "mysql").contains("t.name like :name"));
		assertFalse(loader.getSqlToyConfig("q_common").isHasIncludeSql(), "无方言变体时应保持一次展开后回写缓存");

		String oracleSql = main("q_common", "oracle");
		assertTrue(oracleSql.contains("t.name like :name"), oracleSql);
	}

	@Test
	public void nullDialectFallsBackThenVariantDialectReexpands() throws Exception {
		seedNameFragment();
		put("q_user", "select * from sys_user t where 1=1 @include(\"frag_name\")");

		String baseSql = loader.getSqlConfig("q_user", SqlType.search, null, null, false).getSql(null);
		assertTrue(baseSql.contains("t.name like :name"), baseSql);
		assertFalse(baseSql.contains("t.db='mysql'"), baseSql);
		assertTrue(loader.getSqlToyConfig("q_user").isHasIncludeSql());

		assertTrue(main("q_user", "mysql").contains("t.db='mysql'"));
	}

	@Test
	public void threeDialectsBaseFirstThenEachVariantReexpands() throws Exception {
		put("frag_name", "t.name like :name");
		put("frag_name_mysql", "t.name like :name and t.db='mysql'");
		put("frag_name_oracle", "t.name like :name and t.db='oracle'");
		put("q_user", "select * from sys_user t where 1=1 @include(\"frag_name\")");

		// db2 没有变体,先回退 base;随后 mysql/oracle 必须各自重新展开
		String db2Sql = main("q_user", "db2");
		assertFalse(db2Sql.contains("t.db="), db2Sql);
		assertTrue(main("q_user", "mysql").contains("t.db='mysql'"));
		assertTrue(main("q_user", "oracle").contains("t.db='oracle'"));
	}

	@Test
	public void dynamicParentNestingStaticIncludeReexpandsPerDialect() throws Exception {
		seedNameFragment();
		put("q_dynamic", "select * from sys_user t where 1=1 @include(:part)");
		Map<String, Object> params = new HashMap<String, Object>();
		params.put("part", "@include(\"frag_name\")");

		String mysqlSql = loader.getSqlConfig("q_dynamic", SqlType.search, "mysql", params, false).getSql("mysql");
		assertTrue(mysqlSql.contains("t.db='mysql'"), mysqlSql);

		String oracleSql = loader.getSqlConfig("q_dynamic", SqlType.search, "oracle", params, false).getSql("oracle");
		assertTrue(oracleSql.contains("t.name like :name"), oracleSql);
		assertFalse(oracleSql.contains("t.db='mysql'"), oracleSql);
	}

	@Test
	public void concurrentDialectQueriesKeepTheirOwnFragments() throws Exception {
		seedNameFragment();
		put("q_concurrent", "select * from sys_user t where 1=1 @include(\"frag_name\")");

		final int threads = 6;
		final int loops = 40;
		final CountDownLatch start = new CountDownLatch(1);
		final CountDownLatch done = new CountDownLatch(threads);
		final AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
		for (int i = 0; i < threads; i++) {
			final boolean mysql = (i % 2 == 0);
			new Thread(() -> {
				try {
					start.await();
					for (int k = 0; k < loops; k++) {
						String sql = main("q_concurrent", mysql ? "mysql" : "oracle");
						if (mysql) {
							if (!sql.contains("t.db='mysql'")) {
								throw new AssertionError("mysql 片段错乱:" + sql);
							}
						} else if (sql.contains("t.db='mysql'")) {
							throw new AssertionError("oracle 命中 mysql 片段:" + sql);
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
			throw new AssertionError("并发方言查询失败", failure.get());
		}
	}

	private void seedNameFragment() throws Exception {
		put("frag_name", "t.name like :name");
		put("frag_name_mysql", "t.name like :name and t.db='mysql'");
	}

	private SqlToyConfig put(String id, String sql) throws Exception {
		return put(id, sql, null);
	}

	private SqlToyConfig put(String id, String sql, String countSql) throws Exception {
		SqlToyConfig config = new SqlToyConfig(id, sql);
		if (SqlToyConstants.INCLUDE_PATTERN.matcher(sql).find()) {
			config.setHasIncludeSql(true);
		}
		if (countSql != null) {
			config.setCountSql(countSql);
			if (SqlToyConstants.INCLUDE_PATTERN.matcher(countSql).find()) {
				config.setHasIncludeSql(true);
			}
		}
		loader.putSqlToyConfig(config);
		return config;
	}

	private String main(String id, String dialect) {
		return loader.getSqlConfig(id, SqlType.search, dialect, null, false).getSql(dialect);
	}

	private String count(String id, String dialect) {
		return loader.getSqlConfig(id, SqlType.search, dialect, null, false).getCountSql(dialect);
	}
}
