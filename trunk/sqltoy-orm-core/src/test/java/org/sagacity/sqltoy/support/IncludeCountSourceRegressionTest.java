package org.sagacity.sqltoy.support;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;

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
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.integration.impl.SimpleConnectionFactory;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.plugins.datasource.impl.DefaultDataSourceSelector;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;

/**
 * 回归：@include 自定义 countSql 必须保留展开后的 count 源码（sourceCountSql），
 * 不能只挂载已转换产物；否则函数复制占位符时命名参数无值、realDialectFirst 下无法按真实方言重解析。
 */
public class IncludeCountSourceRegressionTest {
	private static final JdbcDataSource DATA_SOURCE = new JdbcDataSource();
	private static final JdbcDataSource REDO_SOURCE = new JdbcDataSource();
	private static final String FRAGMENT_ID = "inc_count_source_frag";
	private static final String MAIN_SQL = "select id from inc_count_source_t where cast(? as date) <= date '2024-03-01' and @include('"
			+ FRAGMENT_ID + "') order by id";
	// 变体主 SQL 不含 @include：本用例专门验证 count 的 @include 分支，主查询保持可被 variant 解析
	private static final String VARIANT_MAIN_SQL = "select id from inc_count_source_t where cast(? as date) <= date '2024-03-01' order by id";
	private static final String INCLUDE_COUNT_SQL = "select count(*) from inc_count_source_t"
			+ " where date_trunc('week',cast(? as date)) = date '2024-02-26' and @include('" + FRAGMENT_ID + "')";
	private static final String DIRECT_COUNT_SQL = "select count(*) from inc_count_source_t"
			+ " where date_trunc('week',cast(? as date)) = date '2024-02-26'";
	private static SqlToyContext context;

	private static final class Dao extends SqlToyDaoSupport {
		QueryResult page(QueryExecutor query) {
			// pageSize=1使当页满页,避免“不足一页按行数修正count”影响断言
			return findPageByQuery(new Page(1, 1), query);
		}
	}

	@BeforeAll
	static void initialize() throws Exception {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
		initDataSource(DATA_SOURCE, "jdbc:h2:mem:inc_count_source;DB_CLOSE_DELAY=-1");
		initDataSource(REDO_SOURCE, "jdbc:h2:mem:inc_count_source_redo;DB_CLOSE_DELAY=-1");
		context = newContext();
	}

	private static void initDataSource(JdbcDataSource dataSource, String url) throws Exception {
		dataSource.setURL(url);
		dataSource.setUser("sa");
		try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
			statement.execute("create table inc_count_source_t (id int primary key, d date)");
			statement.execute(
					"insert into inc_count_source_t values (1,date '2024-02-26'),(2,date '2024-02-27'),(3,date '2024-02-28')");
		}
	}

	private static SqlToyContext newContext() throws Exception {
		SqlToyContext sqlToyContext = new SqlToyContext();
		sqlToyContext.setConnectionFactory(new SimpleConnectionFactory());
		sqlToyContext.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment(
				"<sql id=\"" + FRAGMENT_ID + "\"><value>1=1</value></sql>", "UTF-8", "h2"));
		return sqlToyContext;
	}

	private static Dao dao(SqlToyContext sqlToyContext, DataSource dataSource) {
		Dao dao = new Dao();
		dao.setSqlToyContext(sqlToyContext);
		dao.setDataSource(dataSource);
		return dao;
	}

	@Test
	public void includeCountKeepsSourceForDuplicatedPlaceholder() {
		QueryResult result = dao(context, DATA_SOURCE)
				.page(new QueryExecutor(MAIN_SQL).values("2024-02-29").countSql(INCLUDE_COUNT_SQL));
		assertEquals(3L, result.getRecordCount(), "@include count 不得把 date_trunc 复制出的第二个占位符绑成 null");
		assertEquals(Arrays.asList(Arrays.asList(1)), result.getRows());
	}

	@Test
	public void directCountKeepsWorking() {
		QueryResult result = dao(context, DATA_SOURCE)
				.page(new QueryExecutor(MAIN_SQL).values("2024-02-29").countSql(DIRECT_COUNT_SQL));
		assertEquals(3L, result.getRecordCount());
		assertEquals(Arrays.asList(Arrays.asList(1)), result.getRows());
	}

	@Test
	public void includeCountWithPlainPlaceholderKeepsWorking() {
		String count = "select count(*) from inc_count_source_t where cast(? as date) <= date '2024-03-01' and @include('"
				+ FRAGMENT_ID + "')";
		QueryResult result = dao(context, DATA_SOURCE)
				.page(new QueryExecutor(MAIN_SQL).values("2024-02-29").countSql(count));
		assertEquals(3L, result.getRecordCount());
		assertEquals(Arrays.asList(Arrays.asList(1)), result.getRows());
	}

	@Test
	public void crossDbIncludeCountUsesRedoSource() throws Exception {
		SqlToyContext crossDbContext = new SqlToyContext();
		crossDbContext.setConnectionFactory(new SimpleConnectionFactory());
		crossDbContext.setRedoDataSources(new String[] { "redo" });
		crossDbContext.setDataSourceSelector(new DefaultDataSourceSelector() {
			@Override
			public DataSource getDataSourceBean(AppContext appContext, String dataSourceName) {
				return REDO_SOURCE;
			}
		});
		crossDbContext.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment(
				"<sql id=\"" + FRAGMENT_ID + "\"><value>1=1</value></sql>", "UTF-8", "h2"));
		QueryResult result = dao(crossDbContext, DATA_SOURCE)
				.page(new QueryExecutor(MAIN_SQL).values("2024-02-29").countSql(INCLUDE_COUNT_SQL));
		assertEquals(3L, result.getRecordCount(), "CrossDbAdapter 的 @include count 也须保留源码");
		assertEquals(Arrays.asList(Arrays.asList(1)), result.getRows());
	}

	@Test
	public void realDialectFirstIncludeCountReparsesForRealDialect() throws Exception {
		boolean previous = SqlToyConstants.realDialectFirst;
		SqlToyContext variantContext = new SqlToyContext();
		try {
			variantContext.setDialect("mysql");
			variantContext.setRealDialectFirst(true);
			SqlToyConstants.realDialectFirst = true;
			variantContext.setConnectionFactory(new SimpleConnectionFactory());
			variantContext.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment(
					"<sql id=\"inc_count_source_variant\"><value><![CDATA[" + VARIANT_MAIN_SQL + "]]></value></sql>", "UTF-8",
					"mysql"));
			variantContext.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment(
					"<sql id=\"inc_count_source_variant_h2\"><value><![CDATA[" + VARIANT_MAIN_SQL + "]]></value></sql>", "UTF-8",
					"h2"));
			variantContext.getScriptLoader().putSqlToyConfig(SqlXMLConfigParse.parseSagment(
					"<sql id=\"" + FRAGMENT_ID + "\"><value>1=1</value></sql>", "UTF-8", "h2"));
			QueryResult result = dao(variantContext, DATA_SOURCE).page(new QueryExecutor("inc_count_source_variant")
					.values("2024-02-29").countSql(INCLUDE_COUNT_SQL));
			assertEquals(3L, result.getRecordCount(),
					"realDialectFirst 下 @include count 必须按真实方言重解析，不能把配置方言产物发到真实库");
			assertEquals(Arrays.asList(Arrays.asList(1)), result.getRows());
		} finally {
			SqlToyConstants.realDialectFirst = previous;
			variantContext.setRealDialectFirst(previous);
		}
	}
}
