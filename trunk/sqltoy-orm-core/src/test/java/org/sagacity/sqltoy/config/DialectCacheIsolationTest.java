package org.sagacity.sqltoy.config;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.abort;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.integration.impl.SimpleConnectionFactory;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.support.SqlToyDaoSupport;

/**
 * 回归：B2 方言缓存隔离与源码保留。代码SQL缓存键须含方言/类型/空白策略(原键缺方言致跨方言复用错配);
 * 配置保留转换前源码,其他方言从源码重新适配(转换产物不可逆,如to_char→strftime);
 * include取源码展开;count源码跨方言重解析;setSql后旧方言缓存作废。
 */
public class DialectCacheIsolationTest {
	private static final String TO_CHAR_SQL = "select to_char('2024-02-29','yyyy-MM-dd')";

	@BeforeAll
	static void initialize() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	private static String query(Connection connection, String sql) throws SQLException {
		try (Statement st = connection.createStatement(); ResultSet rs = st.executeQuery(sql)) {
			return rs.next() ? String.valueOf(rs.getObject(1)) : null;
		}
	}

	@Test
	public void codeSqlCacheIsolatedByDialect() throws Exception {
		SqlScriptLoader loader = new SqlScriptLoader();
		String sqlite = loader.getSqlConfig(TO_CHAR_SQL, SqlType.search, "sqlite", null, true).getSql();
		String pg = loader.getSqlConfig(TO_CHAR_SQL, SqlType.search, "postgresql", null, true).getSql();
		String sqliteAgain = loader.getSqlConfig(TO_CHAR_SQL, SqlType.search, "sqlite", null, true).getSql();
		assertTrue(sqlite.contains("strftime("), sqlite);
		assertTrue(pg.contains("to_char("), pg);
		assertEquals(sqlite, sqliteAgain, "双向交替不得互串");
		try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:")) {
			assertEquals("2024-02-29", query(connection, sqlite));
		}
	}

	@Test
	public void codeSqlCacheExecutesPostgresqlAfterSqlite() throws Exception {
		Connection probe;
		try {
			probe = DriverManager.getConnection("jdbc:postgresql://localhost:5433/sqltoy_verify",
				"postgres", "Sqltoy@2026");
		} catch (SQLException e) {
			abort("PostgreSQL probe unavailable, SQLSTATE=" + e.getSQLState());
			return;
		}
		// jre8同步适配:try-with-resources直接引用effectively final变量(JDK9)改显式变量
		try (Connection closeableProbe = probe) {
			SqlScriptLoader loader = new SqlScriptLoader();
			loader.getSqlConfig(TO_CHAR_SQL, SqlType.search, "sqlite", null, true);
			String pg = loader.getSqlConfig(TO_CHAR_SQL, SqlType.search, "postgresql", null, true).getSql();
			assertEquals("2024-02-29", query(closeableProbe, pg));
		}
	}

	@Test
	public void xmlConfigReParsesFromSourceForOtherDialect() throws Exception {
		SqlToyConfig config = SqlXMLConfigParse.parseSagment(
				"<sql id=\"dialect_source\"><value>" + TO_CHAR_SQL + "</value></sql>", "UTF-8", "sqlite");
		assertTrue(config.getSql("sqlite").contains("strftime("));
		String pg = config.getSql("postgresql");
		assertTrue(pg.contains("to_char("), pg);
		// clone后setSql不得污染原配置,且旧方言缓存作废
		SqlToyConfig clone = config.clone();
		clone.setSql("select 17");
		assertEquals("select 17", clone.getSql("postgresql"));
		assertTrue(config.getSql("postgresql").contains("to_char("));
	}

	@Test
	public void includeExpandsFromSourceNotConvertedProduct() throws Exception {
		SqlScriptLoader loader = new SqlScriptLoader();
		loader.putSqlToyConfig(SqlXMLConfigParse.parseSagment(
				"<sql id=\"b2_fragment\"><value>select to_char(create_time,'yyyy-MM-dd') from t</value></sql>",
				"UTF-8", "sqlite"));
		SqlToyConfig parent = SqlXMLConfigParse.parseSagment(
				"<sql id=\"b2_parent\"><value>@include('b2_fragment')</value></sql>", "UTF-8", "sqlite");
		loader.putSqlToyConfig(parent);
		SqlToyConfig resolved = loader.getSqlConfig("b2_parent", SqlType.search, "sqlite", null, true);
		assertTrue(resolved.getSql().contains("strftime("), resolved.getSql());
		String pg = resolved.getSql("postgresql");
		assertTrue(pg.contains("to_char("), pg);
		assertTrue(!pg.contains("strftime("), "include展开不得在sqlite产物上二次适配: " + pg);
	}

	@Test
	public void countSqlReParsesFromSourceForOtherDialect() throws Exception {
		SqlToyConfig config = SqlXMLConfigParse.parseSagment("<sql id=\"b2_count\">\n"
			+ "  <value>select id from t</value>\n"
			+ "  <count-sql>select count(*) from t where to_char(create_time,'yyyy-MM-dd')='2024-02-29'</count-sql>\n"
			+ "</sql>\n", "UTF-8", "sqlite");
		assertTrue(config.getCountSql("sqlite").contains("strftime("));
		String pg = config.getCountSql("postgresql");
		assertTrue(pg.contains("to_char("), pg);
		assertTrue(!pg.contains("strftime("), pg);
	}

	@Test
	public void countCommentDoesNotActivateDynamicInclude() throws Exception {
		SqlScriptLoader loader = new SqlScriptLoader();
		SqlToyConfig config = SqlXMLConfigParse.parseSagment("<sql id=\"b2_commented_include\">\n"
			+ "  <value>select id from t</value>\n"
			+ "  <count-sql>select count(*) from t -- example @include(:unused)</count-sql>\n"
			+ "</sql>\n", "UTF-8", "h2");
		loader.putSqlToyConfig(config);
		assertFalse(config.isHasIncludeSql());
		assertSame(config, loader.getSqlConfig("b2_commented_include", SqlType.search, "h2", null, true));
	}

	@Test
	public void fastSettersReplaceWarmedDialectFragmentsOnClone() {
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(
				"with seed as (select 1 as id) select to_char('2024-02-29','yyyy-MM-dd') "
						+ "from @fast(select id from seed) v", "sqlite", SqlType.search);
		String dialect = "postgresql";
		String mainSql = config.getSql(dialect);
		String fastSql = config.getFastSql(dialect);
		config.getFastPreSql(dialect);
		config.getFastTailSql(dialect);
		config.getFastWithSql(dialect);

		SqlToyConfig clone = config.clone();
		clone.setFastSql("select 7 as id");
		clone.setFastPreSql("select 7 from ");
		clone.setFastTailSql(" v2");
		clone.setFastWithSql("with seed as (select 7 as id)");
		assertEquals("select 7 as id", clone.getFastSql(dialect));
		assertEquals("select 7 from", clone.getFastPreSql(dialect).trim());
		assertEquals("v2", clone.getFastTailSql(dialect).trim());
		assertEquals("with seed as (select 7 as id)", clone.getFastWithSql(dialect));
		clone.clearDialectSql();
		assertEquals("select 7 as id", clone.getFastSql(dialect));
		assertEquals(mainSql, clone.getSql(dialect));
		assertEquals(fastSql, config.getFastSql(dialect));
	}

	@Test
	public void sourceSettersInvalidateWarmedDialectSql() {
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig("select 11", "sqlite", SqlType.search);
		SqlConfigParseUtils.configureCountSql(config, "select 31", "sqlite");
		assertEquals("select 11", config.getSql("postgresql").trim());
		assertEquals("select 31", config.getCountSql("postgresql").trim());

		config.setSourceSql("select 22");
		config.setSourceCountSql("select 42");
		assertEquals("select 22", config.getSql("postgresql").trim());
		assertEquals("select 42", config.getCountSql("postgresql").trim());
	}

	@Test
	public void xmlPositionalPageReplaysMainSqlFromSource() throws Exception {
		String sql = "select id, " + DATE_LABEL + " as day_label from " + PAGE_ROWS + " where id >= ? order by id";
		assertPage("sqlite", sql, null, Arrays.asList(2, "2024-02-29"), 1L, 2);
	}

	@Test
	public void xmlPositionalPageReplaysExplicitCountFromSource() throws Exception {
		String sql = "select id from " + PAGE_ROWS + " where id >= ? order by id";
		String count = "select count(*) from " + PAGE_ROWS + " where " + DATE_LABEL
				+ " = '2024-02-29' /* ? in comment */ and id >= ?";
		assertPage("sqlite", sql, count, Arrays.asList(2), 1L, 2);
	}

	@Test
	public void xmlPositionalPageKeepsSourceParameterOrderWhenFunctionsSwapArguments() throws Exception {
		String where = " where id >= ? and instr(?, ?) = 2";
		assertPage("sqlserver", "select id from " + PAGE_ROWS + where + " order by id",
				"select count(*) from " + PAGE_ROWS + where, Arrays.asList(2), 1L, 2, "abcd", "bc");
	}

	@Test
	// jre8同步适配:H2 2.2.224(最后的Java 8兼容线)引擎限制——CTE在派生表/@fast包装内引用时,CTE体内的
	// ?参数绑定后查询恒返回0行(原生PreparedStatement可复现,非框架缺陷;6.0的H2 2.5.252无此行为),
	// 按H2版本守卫跳过(守卫实现见 org.sagacity.sqltoy.lambda.H2LegacyChainedCteParamBug)
	@org.junit.jupiter.api.condition.DisabledIf(value = "org.sagacity.sqltoy.lambda.H2LegacyChainedCteParamBug#h2LegacyChainedCteParamBug",
			disabledReason = "H2≤2.2.224引擎限制:CTE经派生表包装后体内?参数绑定恒0行")
	public void xmlPositionalFastPageReplaysCteAndKeepsParametersInAllFragments() throws Exception {
		String sql = "with selected_ids as (select id from " + PAGE_ROWS + " where id >= ? and " + DATE_LABEL
				+ " = '2024-02-29') select f.id from @fast(select id from selected_ids where id <= ? order by id) f"
				+ " where f.id <> ? order by f.id";
		assertPage("sqlite", sql, null, Arrays.asList(1), 2L, 1, 2, 3);
	}

	@Test
	public void xmlPositionalPageCountsSourceParamsBeforeFunctionExpansion() throws Exception {
		String where = " where id >= ? and date_trunc('week', cast(? as date)) = date '2024-02-26'";
		assertPage("h2", "select id from " + PAGE_ROWS + where + " order by id",
				"select count(*) from " + PAGE_ROWS + where, Arrays.asList(2), 1L, 2, "2024-02-29");
	}

	@Test
	public void xmlNamedFastPageBindsExplicitCountByName() throws Exception {
		String sql = "select f.id from @fast(select id from " + PAGE_ROWS + " where id >= :minimum and "
				+ DATE_LABEL + " = '2024-02-29' order by id) f #[where f.id <= :maximum] order by f.id";
		String count = "select count(*) from " + PAGE_ROWS + " where id <= :maximum and id >= :minimum";
		// jre8同步适配:Map.of(JDK9)改LinkedHashMap
		Map<String, Object> pageParams = new LinkedHashMap<>();
		pageParams.put("minimum", 2);
		pageParams.put("maximum", 3);
		assertPage("sqlite", sql, count, Arrays.asList(2), 1L,
				new QueryExecutor(PAGE_SQL_ID, pageParams));
	}

	private static final String PAGE_SQL_ID = "dialect_cache_page";
	private static final String PAGE_ROWS = "(select 1 as id union all select 2) records";
	private static final String DATE_LABEL = "to_char(cast('2024-02-29' as date),'yyyy-MM-dd')";

	private static void assertPage(String sourceDialect, String sql, String countSql, List<Object> row,
			long recordCount, Object... params) throws Exception {
		assertPage(sourceDialect, sql, countSql, row, recordCount, new QueryExecutor(PAGE_SQL_ID).values(params));
	}

	private static void assertPage(String sourceDialect, String sql, String countSql, List<Object> row,
			long recordCount, QueryExecutor query) throws Exception {
		String countXml = countSql == null ? "" : "<count-sql><![CDATA[" + countSql + "]]></count-sql>";
		SqlToyConfig config = SqlXMLConfigParse.parseSagment(
				"<sql id=\"" + PAGE_SQL_ID + "\"><value><![CDATA[" + sql + "]]></value>" + countXml + "</sql>",
				"UTF-8", sourceDialect);
		String cachedSql = config.getSql("h2");
		String cachedCount = config.getCountSql("h2");
		SqlToyContext context = new SqlToyContext();
		context.setConnectionFactory(new SimpleConnectionFactory());
		context.getScriptLoader().putSqlToyConfig(config);
		JdbcDataSource dataSource = new JdbcDataSource();
		dataSource.setURL("jdbc:h2:mem:dialect_cache_page");
		dataSource.setUser("sa");
		class Dao extends SqlToyDaoSupport {
			QueryResult page() {
				return findPageByQuery(new Page<>(1, 1), query);
			}
		}
		Dao dao = new Dao();
		dao.setSqlToyContext(context);
		dao.setDataSource(dataSource);
		QueryResult result = dao.page();
		assertEquals(recordCount, result.getRecordCount());
		assertEquals(Arrays.asList(row), result.getRows());
		assertEquals(cachedSql, config.getSql("h2"));
		assertEquals(cachedCount, config.getCountSql("h2"));
	}

	@Test
	public void blankToNullAndSqlTypeParticipateInCacheKey() {
		SqlScriptLoader loader = new SqlScriptLoader();
		SqlToyConfig blankTrue = loader.getSqlConfig(TO_CHAR_SQL, SqlType.search, "sqlite", null, true);
		SqlToyConfig blankFalse = loader.getSqlConfig(TO_CHAR_SQL, SqlType.search, "sqlite", null, false);
		assertTrue(blankTrue != blankFalse, "blankToNull不同须独立缓存条目");
		SqlToyConfig updateType = loader.getSqlConfig(TO_CHAR_SQL, SqlType.update, "sqlite", null, true);
		assertTrue(blankTrue != updateType, "sqlType不同须独立缓存条目");
	}
}