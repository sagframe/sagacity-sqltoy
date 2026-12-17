package org.sagacity.sqltoy.support;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.Statement;
import java.util.List;

import javax.sql.DataSource;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.SqlXMLConfigParse;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.integration.impl.SimpleConnectionFactory;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.plugins.datasource.impl.DefaultDataSourceSelector;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;

/**
 * 回归：调用级自定义 countSql 必须隔离在配置副本上，不得写入共享缓存配置，
 * 否则同 sql 的后续无 count 查询会继承前一次的自定义 count（并发下互相污染）。
 */
public class CustomCountIsolationTest {
	private static final SqlToyContext CONTEXT = new SqlToyContext();
	private static final JdbcDataSource DATA_SOURCE = new JdbcDataSource();
	private static final String SQL = "select id from count_iso_t where id>=:minimum order by id";

	private static final class Dao extends SqlToyDaoSupport {
		QueryResult rows(QueryExecutor query) {
			return findByQuery(query);
		}

		QueryResult page(QueryExecutor query) {
			// pageSize=1使当页满页,规避findPage既有的"不足一页按行数修正count"启发式,令自定义count可区分
			return findPageByQuery(new Page(1, 1), query);
		}

		Long count(QueryExecutor query) {
			return getCountByQuery(query);
		}
	}

	@BeforeAll
	static void initialize() throws Exception {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
		CONTEXT.setConnectionFactory(new SimpleConnectionFactory());
		DATA_SOURCE.setURL("jdbc:h2:mem:count_isolation;DB_CLOSE_DELAY=-1");
		DATA_SOURCE.setUser("sa");
		try (Connection connection = DATA_SOURCE.getConnection(); Statement statement = connection.createStatement()) {
			statement.execute("create table count_iso_t (id int primary key, name varchar(30))");
			statement.execute("insert into count_iso_t values (1,'admin'),(2,'visitor')");
		}
	}

	@Test
	public void customCountDoesNotPolluteSharedConfig() {
		Dao dao = new Dao();
		dao.setSqlToyContext(CONTEXT);
		dao.setDataSource(DATA_SOURCE);

		QueryResult custom = dao.page(new QueryExecutor(SQL).names("minimum").values(2)
				.countSql("select count(*) from count_iso_t"));
		assertEquals(2L, custom.getRecordCount(), "自定义count应生效");
		assertEquals(Arrays.asList(Arrays.asList(2)), custom.getRows());

		SqlToyConfig shared = CONTEXT.getSqlToyConfig(SQL, SqlType.search, "h2", null);
		assertNull(shared.getCountSql(null), "共享配置不得被调用级count写入");

		QueryResult plain = dao.page(new QueryExecutor(SQL).names("minimum").values(2));
		assertEquals(1L, plain.getRecordCount(), "后续无count查询必须走默认count,不得继承前次自定义count");
		assertEquals(Arrays.asList(Arrays.asList(2)), plain.getRows());
	}

	@Test
	public void customCountDoesNotPoisonPageCountCache() {
		Dao dao = new Dao();
		dao.setSqlToyContext(CONTEXT);
		dao.setDataSource(DATA_SOURCE);
		org.sagacity.sqltoy.config.model.PageOptimize opt =
				new org.sagacity.sqltoy.config.model.PageOptimize().aliveSeconds(60).aliveMax(10);

		QueryResult custom = dao.page(new QueryExecutor(SQL).names("minimum").values(2).pageOptimize(opt)
				.countSql("select count(*) from count_iso_t where id>=99"));
		assertEquals(0L, custom.getRecordCount());

		QueryResult plain = dao.page(new QueryExecutor(SQL).names("minimum").values(2).pageOptimize(opt));
		assertEquals(1L, plain.getRecordCount(), "自定义count的0值缓存不得被同sql同参数的默认count查询命中");
		assertEquals(Arrays.asList(Arrays.asList(2)), plain.getRows());
	}

	@Test
	public void customCountAdaptsFunctionsWithNamedAndPositionalParameters() {
		// 让同一条查询也经过 CrossDbAdapter 的独立 count 挂载流程。
		SqlToyContext context = new SqlToyContext();
		context.setConnectionFactory(new SimpleConnectionFactory());
		context.setRedoDataSources(new String[] { "countVerify" });
		context.setDataSourceSelector(new DefaultDataSourceSelector() {
			@Override
			public DataSource getDataSourceBean(AppContext appContext, String dataSourceName) {
				return DATA_SOURCE;
			}
		});
		Dao dao = new Dao();
		dao.setSqlToyContext(context);
		dao.setDataSource(DATA_SOURCE);
		String named = " from count_iso_t where find_in_set(name,:roles)>0 #[and id>=:minimum]";
		String positional = " from count_iso_t where find_in_set(name,?)>0 #[and id>=?]";
		for (String from : Arrays.asList(named, positional)) {
			for (Integer minimum : new Integer[] { null, 2 }) {
				QueryExecutor query = new QueryExecutor("select id" + from + " order by id")
						.values("admin,visitor", minimum).countSql("select count(*)" + from);
				if (from.equals(named)) {
					query.names("roles", "minimum");
				}
				QueryResult result = dao.page(query);
				assertEquals(minimum == null ? 2L : 1L, result.getRecordCount(), from);
				assertEquals(Arrays.asList(Arrays.asList(minimum == null ? 1 : 2)), result.getRows(), from);
			}
		}
	}

	@Test
	public void codeFastPaginationBindsOuterConditionParameters() {
		Dao dao = new Dao();
		dao.setSqlToyContext(CONTEXT);
		dao.setDataSource(DATA_SOURCE);
		String sql = "select v.id from @fast(select id from count_iso_t order by id) v where v.id>=?";
		QueryResult result = dao.page(new QueryExecutor(sql).values(1));
		assertEquals(2L, result.getRecordCount());
		assertEquals(Arrays.asList(Arrays.asList(1)), result.getRows());
		String allParts = "select ? as marker, v.id from @fast(select id from count_iso_t where id>=? order by id)"
				+ " v where v.id>=?";
		QueryResult withAllParts = dao.page(new QueryExecutor(allParts).values(99, 2, 2));
		assertEquals(1L, withAllParts.getRecordCount());
		assertEquals(Arrays.asList(Arrays.asList(99, 2)), withAllParts.getRows());
	}

	@Test
	public void dateDiffBindsDatesInSourceOrderForQueriesAndCounts() throws Exception {
		Dao dao = new Dao();
		dao.setSqlToyContext(CONTEXT);
		dao.setDataSource(DATA_SOURCE);
		String from = " from count_iso_t where datediff(?, ?) = 1";
		String sql = "select id" + from + " order by id";
		String count = "select count(*)" + from;
		CONTEXT.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment(
				"<sql id=\"count_iso_date_diff\"><value>" + sql + "</value></sql>", "UTF-8", "h2"));
		String earlier = "2024-01-01 23:59:59";
		String later = "2024-01-02 00:00:00";
		for (String source : Arrays.asList(sql, "count_iso_date_diff")) {
			for (boolean positive : new boolean[] { true, false }) {
				Object[] dates = positive ? new Object[] { later, earlier } : new Object[] { earlier, later };
				assertEquals(positive ? Arrays.asList(Arrays.asList(1), Arrays.asList(2)) : Arrays.asList(),
						dao.rows(new QueryExecutor(source).values(dates)).getRows(), source);
				assertEquals(positive ? 2L : 0L, dao.count(new QueryExecutor(source).values(dates).countSql(count)), source);
				for (QueryResult page : Arrays.asList(dao.page(new QueryExecutor(source).values(dates)),
						dao.page(new QueryExecutor(source).values(dates).countSql(count)))) {
					assertEquals(positive ? 2L : 0L, page.getRecordCount(), source);
					assertEquals(positive ? Arrays.asList(Arrays.asList(1)) : Arrays.asList(), page.getRows(), source);
				}
			}
		}
		String named = " from count_iso_t where datediff(:finish,:start) = 1";
		QueryResult page = dao.page(new QueryExecutor("select id" + named + " order by id").names("start", "finish")
				.values(earlier, later).countSql("select count(*)" + named));
		assertEquals(2L, page.getRecordCount());
		assertEquals(Arrays.asList(Arrays.asList(1)), page.getRows());
	}

	@Test
	public void dateDiffBindsFallbackDateBeforeReferenceDate() {
		Dao dao = new Dao();
		dao.setSqlToyContext(CONTEXT);
		dao.setDataSource(DATA_SOURCE);
		String from = " from (values (1,cast(null as timestamp)),(2,timestamp '2026-12-05 10:00:00')) t(id,done_at)"
				+ " where datediff(coalesce(done_at,?),?)>30";
		String sql = "select id" + from + " order by id";
		// 未完成的记录按 10 月 1 日计算，仅 12 月 5 日完成的记录距 11 月 1 日超过 30 天。
		for (QueryResult page : Arrays.asList(dao.page(new QueryExecutor(sql).values("2026-10-01", "2026-11-01")),
				dao.page(new QueryExecutor(sql).values("2026-10-01", "2026-11-01").countSql("select count(*)" + from)))) {
			assertEquals(1L, page.getRecordCount());
			assertEquals(Arrays.asList(Arrays.asList(2)), page.getRows());
		}
	}

	@Test
	public void positionalCustomCountBindsRepeatedExpressionAndFinalParameter() {
		Dao dao = new Dao();
		dao.setSqlToyContext(CONTEXT);
		dao.setDataSource(DATA_SOURCE);
		String sql = "select id from count_iso_t where cast(? as date) < date '2024-03-01' and id>=? order by id";
		for (String dateExpression : Arrays.asList("cast(? as date)", "date_trunc('week',cast(? as date))")) {
			String countSql = "select count(*) from count_iso_t where " + dateExpression
					+ " < date '2024-03-01' and id >= ?";
			QueryResult result = dao.page(new QueryExecutor(sql).values("2024-02-29", 2).countSql(countSql));
			assertEquals(1L, result.getRecordCount(), countSql);
			assertEquals(Arrays.asList(Arrays.asList(2)), result.getRows(), countSql);
		}
	}

	@Test
	public void includedFastFragmentKeepsPagingAfterParentFilter() throws Exception {
		CONTEXT.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment("<sql id=\"count_iso_fast_rows\"><value>@fast(select id from count_iso_t order by id)</value></sql>\n", "UTF-8", "h2"));
		String sql = "select v.id from @include('count_iso_fast_rows') v where v.id>=:minimum order by v.id";
		CONTEXT.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment(
				"<sql id=\"count_iso_parent\"><value>" + sql + "</value></sql>", "UTF-8", "h2"));
		Dao dao = new Dao();
		dao.setSqlToyContext(CONTEXT);
		dao.setDataSource(DATA_SOURCE);
		for (String query : Arrays.asList(sql, "count_iso_parent")) {
			QueryResult result = dao.page(new QueryExecutor(query).names("minimum").values(2));
			assertEquals(1L, result.getRecordCount(), query);
			assertEquals(Arrays.asList(Arrays.asList(2)), result.getRows(), query);
		}
	}

	@Test
	public void countCanIncludeFastFragmentInXmlAndQueryExecutor() throws Exception {
		CONTEXT.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment("<sql id=\"count_iso_fast_count\"><value>@fast(select count(*) as n from count_iso_t)</value></sql>\n", "UTF-8", "h2"));
		String countSql = "select c.n from @include('count_iso_fast_count') c";
		String sql = "select id from count_iso_t order by id";
		CONTEXT.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment(String.format("<sql id=\"count_iso_count_parent\"><value>%s</value><count-sql>%s</count-sql></sql>\n", sql, countSql), "UTF-8", "h2"));
		Dao dao = new Dao();
		dao.setSqlToyContext(CONTEXT);
		dao.setDataSource(DATA_SOURCE);
		for (QueryExecutor query : Arrays.asList(new QueryExecutor("count_iso_count_parent"),
				new QueryExecutor(sql).countSql(countSql))) {
			QueryResult result = dao.page(query);
			assertEquals(2L, result.getRecordCount());
			assertEquals(Arrays.asList(Arrays.asList(1)), result.getRows());
		}
	}

	@Test
	public void xmlCountRejectsDuplicateFromQueryExecutor() throws Exception {
		String id = "count_iso_duplicate";
		CONTEXT.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment("<sql id=\"count_iso_duplicate\">\n"
			+ "  <value>select id from count_iso_t where id=2</value>\n"
			+ "  <count-sql>select count(*) from count_iso_t where id=2</count-sql>\n"
			+ "</sql>\n", "UTF-8", "h2"));
		Dao dao = new Dao();
		dao.setSqlToyContext(CONTEXT);
		dao.setDataSource(DATA_SOURCE);
		String secondCount = "select count(*) from count_iso_t";
		DataAccessException pageError = assertThrows(DataAccessException.class,
				() -> dao.page(new QueryExecutor(id).countSql(secondCount)));
		assertTrue(pageError.getMessage().contains(id), pageError.getMessage());
		DataAccessException countError = assertThrows(DataAccessException.class,
				() -> dao.count(new QueryExecutor(id).countSql(secondCount)));
		assertTrue(countError.getMessage().contains(id), countError.getMessage());
		assertEquals(1L, dao.page(new QueryExecutor(id)).getRecordCount());
		assertEquals(1L, dao.count(new QueryExecutor(id)));
	}

	@Test
	public void countConflictIsAlsoCheckedOnRealDialectVariant() throws Exception {
		boolean previous = SqlToyConstants.realDialectFirst;
		SqlToyContext context = new SqlToyContext();
		try {
			context.setDialect("mysql");
			context.setRealDialectFirst(true);
			context.setConnectionFactory(new SimpleConnectionFactory());
			context.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment("<sql id=\"count_iso_variant\"><value>select id from count_iso_t</value></sql>\n", "UTF-8", "mysql"));
			context.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment("<sql id=\"count_iso_variant_h2\">\n"
				+ "  <value>select id from count_iso_t where id=2</value>\n"
				+ "  <count-sql>select count(*) from count_iso_t where id=2</count-sql>\n"
				+ "</sql>\n", "UTF-8", "h2"));
			Dao dao = new Dao();
			dao.setSqlToyContext(context);
			dao.setDataSource(DATA_SOURCE);
			DataAccessException error = assertThrows(DataAccessException.class, () -> dao.page(
					new QueryExecutor("count_iso_variant").countSql("select count(*) from count_iso_t")));
			assertTrue(error.getMessage().contains("count_iso_variant_h2"), error.getMessage());
			assertEquals(1L, dao.count(new QueryExecutor("count_iso_variant")));
		} finally {
			context.setRealDialectFirst(previous);
		}
	}

	@Test
	public void customCountSurvivesRealDialectVariant() throws Exception {
		boolean previous = SqlToyConstants.realDialectFirst;
		SqlToyContext context = new SqlToyContext();
		try {
			context.setDialect("mysql");
			context.setRealDialectFirst(true);
			// 本测试手工建立上下文，同步正常 initialize() 写入的方言开关。
			SqlToyConstants.realDialectFirst = context.isRealDialectFirst();
			context.setConnectionFactory(new SimpleConnectionFactory());
			String id = "count_iso_custom_variant";
			context.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment(String.format("<sql id=\"count_iso_custom_variant\"><value>%s</value></sql>\n", SQL), "UTF-8", "mysql"));
			SqlToyConfig variant = SqlXMLConfigParse.parseSagment("<sql id=\"count_iso_custom_variant_h2\">\n"
				+ "  <value>select id from count_iso_t where id>=:minimum order by id desc</value>\n"
				+ "</sql>\n", "UTF-8", "h2");
			context.getScriptLoader().putSqlToyConfig(variant);
			Dao dao = new Dao();
			dao.setSqlToyContext(context);
			dao.setDataSource(DATA_SOURCE);
			org.sagacity.sqltoy.config.model.PageOptimize optimize =
					new org.sagacity.sqltoy.config.model.PageOptimize().aliveSeconds(60).aliveMax(10);

			String count = "select count(*) from count_iso_t where id>=:minimum";
			for (String countSql : Arrays.asList(count + " and id=2", count + " and find_in_set(name,'visitor')>0",
					count + " @include(:countFilter)")) {
				QueryResult custom = dao.page(new QueryExecutor(id).names("minimum", "countFilter")
						.values(1, "and id=2").pageOptimize(optimize).countSql(countSql));
				assertEquals(1L, custom.getRecordCount(), countSql);
				assertEquals(Arrays.asList(Arrays.asList(2)), custom.getRows(), countSql);
			}

			assertNull(variant.getCountSql(null));
			assertNull(variant.getSourceCountSql());
			QueryResult plain = dao.page(new QueryExecutor(id).names("minimum").values(1).pageOptimize(optimize));
			assertEquals(2L, plain.getRecordCount());
			assertEquals(Arrays.asList(Arrays.asList(2)), plain.getRows());
		} finally {
			SqlToyConstants.realDialectFirst = previous;
			context.setRealDialectFirst(previous);
		}
	}

	@Test
	public void setCountSqlInvalidatesDialectConversionCache() {
		SqlToyConfig config = new SqlToyConfig("mysql");
		config.setSql("select id from count_iso_t order by id");
		config.setCountSql("select count(*) from count_iso_t where id=1");
		assertEquals("select count(*) from count_iso_t where id=1", config.getCountSql("h2"));
		config.setCountSql("select count(*) from count_iso_t");
		assertEquals("select count(*) from count_iso_t", config.getCountSql("h2"),
				"count文本变更后不得读到旧count的方言转换缓存");
	}
}
