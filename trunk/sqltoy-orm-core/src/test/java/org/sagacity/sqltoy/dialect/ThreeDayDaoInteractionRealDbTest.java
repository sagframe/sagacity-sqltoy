package org.sagacity.sqltoy.dialect;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PGInterval;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.support.RealDbProbeSupport;

import com.alibaba.druid.pool.DruidDataSource;

class ThreeDayDaoInteractionRealDbTest {

	@BeforeAll
	static void registerFunctions() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	@Test
	void mysqlPositionalMonthDifferenceKeepsQueryAndCustomCountConsistent() throws Exception {
		try (DruidDataSource source = source("mysql")) {
			SqlToyContext context = new SqlToyContext();
			context.setDefaultDataSource(source);
			context.initialize();
			String table = "stx_month_" + Long.toHexString(System.nanoTime());
			try (Connection connection = source.getConnection(); Statement statement = connection.createStatement()) {
				statement.execute("create table " + table + "(id int primary key,done_at datetime)");
				try {
					statement.execute("insert into " + table + " values(1,'2024-02-01'),(2,'2024-02-02')");
					LightDao dao = new DefaultLightDaoImpl(context);
					String from = " from " + table + " where timestampdiff(month,?,done_at)=0";
					String query = "select id" + from + " order by id";
					Timestamp begin = Timestamp.valueOf("2024-01-31 00:00:00");
					assertEquals(Arrays.asList(Arrays.asList(1), Arrays.asList(2)),
							dao.findByQuery(new QueryExecutor(query).values(begin)).getRows());
					for (boolean custom : new boolean[] { false, true }) {
						QueryExecutor executor = new QueryExecutor(query).values(begin);
						if (custom) {
							executor.countSql("select count(*)" + from);
						}
						QueryResult page = dao.findPageByQuery(new Page(1, 1), executor);
						assertEquals(2L, page.getRecordCount(), "custom count=" + custom);
						assertEquals(Arrays.asList(Arrays.asList(1)), page.getRows(), "custom count=" + custom);
					}
				} finally {
					statement.execute("drop table " + table);
				}
			} finally {
				context.destroy();
			}
		}
	}

	private DruidDataSource source(String database) {
		Properties properties = RealDbProbeSupport.load(database);
		assumeTrue(properties != null && RealDbProbeSupport.isReachable(properties.getProperty("url")),
				database + " probe unavailable");
		DruidDataSource source = new DruidDataSource();
		// Druid 的 JdbcUtils 驱动映射表未收录 jdbc:vastbase, 须显式指定驱动类。
		if ("vastbase".equals(database)) {
			source.setDriverClassName("cn.com.vastbase.Driver");
		}
		source.setUrl(properties.getProperty("url"));
		source.setUsername(properties.getProperty("username"));
		source.setPassword(properties.getProperty("password"));
		source.setMaxActive(3);
		source.setMaxWait(5000);
		return source;
	}

	@Test
	void db2AddMonthsAcceptsJdbcDateParametersAndLiterals() throws Exception {
		try (DruidDataSource source = source("db2")) {
			SqlToyContext context = new SqlToyContext();
			context.setDefaultDataSource(source);
			context.initialize();
			try {
				LightDao dao = new DefaultLightDaoImpl(context);
				for (int months : new int[] { -1, 1, 2 }) {
					String expected = months == -1 ? "2025-12-31" : months == 1 ? "2026-02-28" : "2026-03-31";
					Timestamp date = Timestamp.valueOf("2026-01-31 10:30:00");
					List<QueryExecutor> queries = Arrays.asList(
							new QueryExecutor("select add_months(?, " + months + ") from sysibm.sysdummy1").values(date),
							new QueryExecutor("select add_months(:start, :months) from sysibm.sysdummy1")
									.names("start", "months").values(date, months),
							new QueryExecutor("select add_months('2026-01-31', " + months + ") from sysibm.sysdummy1"),
							new QueryExecutor("select add_months(d, " + months + ") from (values "
									+ "(timestamp '2026-01-31 10:30:00')) t(d)"));
					for (QueryExecutor query : queries) {
						Object value = ((List<?>) dao.findByQuery(query).getRows().get(0)).get(0);
						assertEquals(expected, value.toString().substring(0, 10));
					}
				}
			} finally {
				context.destroy();
			}
		}
	}

	@Test
	void postgresDateParametersExecuteThroughDaoAndPagination() throws Exception {
		verifyDateArguments("pg");
	}

	@Test
	void postgresOverloadsRespectTheCurrentParameterTypeAndTimeZone() throws Exception {
		try (DruidDataSource source = source("pg")) {
			SqlToyContext context = new SqlToyContext();
			context.setDefaultDataSource(source);
			context.initialize();
			try {
				LightDao dao = new DefaultLightDaoImpl(context);
				String sql = "select extract(year from :d), extract(month from date_trunc('month',:d)) #[where :id=1]";
				PGInterval interval = new PGInterval(2, 3, 4, 5, 6, 7);
				for (Object value : Arrays.asList(LocalDate.of(2024, 2, 10), interval, Timestamp.valueOf("2024-02-10 12:34:56"))) {
					QueryExecutor query = new QueryExecutor(sql).names("id", "d").values(1, value);
					List<?> row = (List<?>) dao.findByQuery(query).getRows().get(0);
					assertEquals(value == interval ? 2 : 2024, ((Number) row.get(0)).intValue());
					assertEquals(value == interval ? 3 : 2, ((Number) row.get(1)).intValue());
				}
				QueryExecutor zoned = new QueryExecutor("select date_trunc('week',:d,'Asia/Shanghai') at time zone 'UTC'")
						.names("d").values(OffsetDateTime.parse("2024-02-11T19:00:00Z"));
				assertEquals(Arrays.asList(Arrays.asList(Timestamp.valueOf("2024-02-11 16:00:00"))), dao.findByQuery(zoned).getRows());
			} finally {
				context.destroy();
			}
		}
	}

	@Test
	void postgresArrayAndQuotedTextExecuteThroughDao() throws Exception {
		try (DruidDataSource source = source("pg")) {
			SqlToyContext context = new SqlToyContext();
			context.setDefaultDataSource(source);
			context.initialize();
			try {
				LightDao dao = new DefaultLightDaoImpl(context);
				assertEquals(Arrays.asList(Arrays.asList(2)), dao.findByQuery(
						new QueryExecutor("select nvl((array[[1,2],[3,4]])[1][2],0)")).getRows());
				for (String literal : Arrays.asList("E'can\\'t -- keep /* text */'",
						"$body$can't -- keep /* text */$body$")) {
					assertEquals(Arrays.asList(Arrays.asList("can't -- keep /* text */", "fallback")), dao.findByQuery(
							new QueryExecutor("select " + literal + ", nvl(null,'fallback')")).getRows());
				}
			} finally {
				context.destroy();
			}
		}
	}

	@Test
	void db2DateParametersExecuteThroughDaoAndPagination() throws Exception {
		verifyDateArguments("db2");
	}

	@Test
	void kingbaseDateParametersExecuteThroughDaoAndPagination() throws Exception {
		verifyDateArguments("kingbase");
	}

	@Test
	void openGaussDateParametersExecuteThroughDaoAndPagination() throws Exception {
		verifyDateArguments("opengauss");
	}

	@Test
	void vastbaseDateParametersExecuteThroughDaoAndPagination() throws Exception {
		verifyDateArguments("vastbase");
	}

	@Test
	void vastbaseStringDateArgumentsAndLiteralTruncExecute() throws Exception {
		try (DruidDataSource source = source("vastbase")) {
			SqlToyContext context = new SqlToyContext();
			context.setDefaultDataSource(source);
			context.initialize();
			try {
				LightDao dao = new DefaultLightDaoImpl(context);
				for (String expression : Arrays.asList("date_trunc('month',:d)", "trunc(:d,'MM')")) {
					for (Object value : Arrays.asList("2024-02-10", LocalDate.of(2024, 2, 10))) {
						Object actual = ((List<?>) dao.findByQuery(
								new QueryExecutor("select " + expression).names("d").values(value)).getRows().get(0))
										.get(0);
						assertEquals("2024-02-01", actual.toString().substring(0, 10),
								"vastbase " + expression + " value=" + value.getClass().getSimpleName());
					}
				}
				for (String sql : Arrays.asList("select date_trunc('month','2024-02-10')",
						"select trunc('2024-02-10','MM')")) {
					Object actual = ((List<?>) dao.findByQuery(new QueryExecutor(sql)).getRows().get(0)).get(0);
					assertEquals("2024-02-01", actual.toString().substring(0, 10), "vastbase " + sql);
				}
				// openGauss 系原生 add_months/last_day 没有 timestamptz 重载, 带时区参数须能执行。
				OffsetDateTime instant = OffsetDateTime.parse("2024-02-10T20:00:00Z");
				for (String expression : Arrays.asList("add_months(:d,1)", "last_day(:d)")) {
					Object actual = ((List<?>) dao.findByQuery(
							new QueryExecutor("select " + expression).names("d").values(instant)).getRows().get(0))
									.get(0);
					assertNotNull(actual, "vastbase " + expression + " OffsetDateTime");
				}
			} finally {
				context.destroy();
			}
		}
	}

	private void verifyDateArguments(String database) throws Exception {
		try (DruidDataSource source = source(database)) {
			SqlToyContext context = new SqlToyContext();
			context.setDefaultDataSource(source);
			context.initialize();
			try {
				LightDao dao = new DefaultLightDaoImpl(context);
				String tail = database.equals("db2") ? " from sysibm.sysdummy1" : "";
				Timestamp date = Timestamp.valueOf("2026-01-15 10:30:00");
				String[] expressions = { "year(:d)", "month(:d)", "day(:d)", "weekday(:d)", "dayofweek(:d)",
						"trunc(:d,'MM')", "add_months(:d,1)", "last_day(:d)", "date_add(:d,interval 5 day)" };
				String[] expected = { "2026", "1", "15", "3", "5", "2026-01-01", "2026-02-15", "2026-01-31",
						"2026-01-20" };
				for (int i = 0; i < expressions.length; i++) {
					String query = "select " + expressions[i] + tail;
					Object value = ((List<?>) dao.findByQuery(new QueryExecutor(query).names("d").values(date))
							.getRows().get(0)).get(0);
					String actual = value.toString();
					if (i < 5) {
						assertEquals(Integer.parseInt(expected[i]), ((Number) value).intValue(), database + " " + query);
					} else {
						assertEquals(expected[i], actual.substring(0, 10), database + " " + query);
					}
				}
				String from = " from (values (1),(2)) t(id) where year(:d)=2026 and id>=:minimum"
						+ " and extract(year from :d)=2026 and date_trunc('month',:d)=timestamp '2026-01-01 00:00:00'";
				QueryResult page = dao.findPageByQuery(new Page(1, 1), new QueryExecutor("select id" + from + " order by id")
						.names("d", "minimum").values(date, 2).countSql("select count(*)" + from));
				assertEquals(1L, page.getRecordCount());
				assertEquals(2, ((Number) ((List<?>) page.getRows().get(0)).get(0)).intValue());
			} finally {
				context.destroy();
			}
		}
	}
}
