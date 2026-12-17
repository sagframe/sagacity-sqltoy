package org.sagacity.sqltoy.plugins.function;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PGInterval;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.integration.impl.SimpleConnectionFactory;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.support.SqlToyDaoSupport;

class DateArgumentDialectTest extends SqlToyDaoSupport {
	@BeforeAll
	static void registerFunctions() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	@Test
	void dateParametersAreTypedOnceAcrossRepeatedConversion() {
		for (String dialect : Arrays.asList("postgresql", "postgresql14", "kingbase", "opengauss", "db2")) {
			for (String arg : Arrays.asList(":startDate", ":period.start", "?")) {
				for (String fn : Arrays.asList("year(%s)", "weekday(%s)", "dayofweek(%s)",
						"trunc(%s,'MM')", "date_add(%s,interval 5 day)")) {
					String sql = FunctionUtils.getDialectSql(String.format("select " + fn, arg), dialect);
					assertTrue(sql.contains("cast(" + arg + " as timestamp)"), dialect + " " + sql);
					assertEquals(sql, FunctionUtils.getDialectSql(sql, dialect), dialect);
				}
			}
		}
	}

	@Test
	void monthEndAndDateArithmeticTypeOnlyTheDateArgument() {
		assertEquals("select (cast(:d as timestamp) + make_interval(months => :n))",
				FunctionUtils.getDialectSql("select add_months(:d,:n)", "postgresql"));
		for (String arg : Arrays.asList("'2024-02-10'", ":d", "?")) {
			String lastDay = FunctionUtils.getDialectSql("select last_day(" + arg + ")", "postgresql");
			assertTrue(lastDay.contains("timestamp"), lastDay);
			assertEquals(lastDay, FunctionUtils.getDialectSql(lastDay, "postgresql"));
			assertEquals("select (cast(" + arg + " as timestamp) - 7 DAYS)",
					FunctionUtils.getDialectSql("select date_sub(" + arg + ",interval 1 week)", "db2"));
		}
	}

	@Test
	void dateTruncTypesLiteralsAndPreservesTheExplicitTimeZone() {
		for (String dialect : Arrays.asList("postgresql", "postgresql14", "kingbase", "opengauss", "db2", "h2")) {
			String sql = FunctionUtils.getDialectSql("select trunc('2024-02-10','MM')", dialect);
			assertTrue(sql.contains("timestamp"), dialect + " " + sql);
			assertEquals(sql, FunctionUtils.getDialectSql(sql, dialect), dialect);
		}
		for (String dialect : Arrays.asList("postgresql", "postgresql14", "kingbase", "opengauss", "db2", "h2")) {
			String sql = FunctionUtils.getDialectSql("select date_trunc('month','2024-02-10')", dialect);
			assertTrue(sql.contains("timestamp"), dialect + " " + sql);
			assertEquals(sql, FunctionUtils.getDialectSql(sql, dialect), dialect);
		}
		for (String unit : Arrays.asList("month", "week")) {
			String source = "select date_trunc('" + unit + "',:instant,'Asia/Shanghai')";
			assertEquals(source, FunctionUtils.getDialectSql(source, "postgresql"));
		}
		for (String dialect : Arrays.asList("oracle", "oracle11")) {
			String query = "select trunc('2024-02-10','MM') from dual";
			String expected = "select trunc(date '2024-02-10','MM') from dual";
			assertEquals(expected, FunctionUtils.getDialectSql(query, dialect));
			assertEquals(expected, FunctionUtils.getDialectSql(expected, dialect));
		}
	}

	@Test
	void postgresResolvesOverloadedFunctionsPerExecution() {
		String query = "select :id, '?', extract(year from :d), date_trunc('month',:d) #[where :flag=1]";
		String sql = FunctionUtils.getDialectSql(query, "postgresql");
		PGInterval span = new PGInterval(2, 3, 4, 5, 6, 7);
		for (Object value : Arrays.asList(LocalDate.of(2024, 2, 10), span, "2024-02-10", OffsetDateTime.parse("2024-02-10T20:00Z"),
				LocalDateTime.of(2024, 2, 10, 12, 0), span)) {
			SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "d", "id", "flag" },
					new Object[] { value, 7, 1 }, "postgresql");
			String arg = value == span || value instanceof OffsetDateTime ? "?" : "cast(? as timestamp)";
			assertTrue(result.getSql().contains("EXTRACT(YEAR FROM " + arg + "), date_trunc('month'," + arg + ")"),
					result.getSql());
			assertEquals(Arrays.asList(7, value, value, 1), Arrays.asList(result.getParamsValue()));
		}
	}

	@Test
	void highgoResolvesOverloadedFunctionsPerExecution() {
		String query = "select extract(year from :d), date_trunc('month',:d)";
		String sql = FunctionUtils.getDialectSql(query, "highgo");
		for (Object value : Arrays.asList(LocalDate.of(2024, 2, 10),
				Timestamp.valueOf("2024-02-10 12:30:00"))) {
			SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "d" },
					new Object[] { value }, "highgo");
			assertTrue(result.getSql().contains(
					"EXTRACT(YEAR FROM cast(? as timestamp)), date_trunc('month',cast(? as timestamp))"),
					result.getSql());
		}
	}

	@Test
	void pgDerivedDateFunctionParamsAreTyped() {
		for (String dialect : Arrays.asList("postgresql", "postgresql14", "kingbase", "opengauss", "highgo", "gaussdb",
				"mogdb", "vastbase", "stardb", "oscar")) {
			for (String expression : Arrays.asList("weekday(:d)", "dayofweek(:d)",
					"date_add(:d,interval 5 day)")) {
				String sql = FunctionUtils.getDialectSql("select " + expression, dialect);
				SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "d" },
						new Object[] { LocalDate.of(2024, 2, 10) }, dialect);
				assertTrue(result.getSql().contains("cast(? as timestamp)"),
						dialect + " " + expression + " -> " + result.getSql());
			}
		}
		// add_months/last_day 在 HighGo/openGauss 等原生函数中可直接接受日期/时间戳参数，
		// 真库验证无需额外 cast；PostgreSQL core 无原生 add_months，不在本断言范围。
		for (String dialect : Arrays.asList("openGauss", "kingbase", "highgo", "gaussdb", "mogdb", "vastbase", "stardb",
				"oscar")) {
			for (String expression : Arrays.asList("add_months(:d,1)", "last_day(:d)")) {
				String sql = FunctionUtils.getDialectSql("select " + expression, dialect);
				SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "d" },
						new Object[] { LocalDate.of(2024, 2, 10) }, dialect);
				assertFalse(result.getSql().contains("cast(? as timestamp)"),
						dialect + " " + expression + " -> " + result.getSql());
			}
		}
	}

	@Test
	void pgDerivedDateArgumentsAreCastOnce() {
		LocalDate day = LocalDate.of(2024, 2, 10);
		for (String dialect : Arrays.asList("postgresql", "postgresql14", "kingbase", "opengauss", "highgo", "gaussdb",
				"mogdb", "vastbase", "stardb", "oscar")) {
			String sql = FunctionUtils.getDialectSql(
					"select extract(year from :d), date_trunc('month',:d)", dialect);
			SqlToyResult once = SqlConfigParseUtils.processSql(sql, new String[] { "d" },
					new Object[] { day }, dialect);
			assertTrue(once.getSql().contains("cast(? as timestamp)"), dialect + " " + once.getSql());
			assertFalse(once.getSql().contains("cast(cast("), dialect + " " + once.getSql());
			SqlToyResult twice = SqlConfigParseUtils.processSql(once.getSql(), null, once.getParamsValue(), dialect);
			assertEquals(once.getSql().trim(), twice.getSql().trim(), dialect);
			assertFalse(twice.getSql().contains("cast(cast("), dialect + " " + twice.getSql());
		}
	}

	@Test
	void pgDerivedNativeMonthFunctionsTypeStringAndOffsetArguments() {
		for (Object value : Arrays.asList(OffsetDateTime.parse("2024-02-10T20:00:00Z"), "2024-02-10",
				"2024-02-10 12:30:00")) {
			for (String dialect : Arrays.asList("postgresql", "postgresql14", "kingbase", "opengauss", "highgo", "gaussdb",
					"mogdb", "vastbase", "stardb", "oscar")) {
				for (String expression : Arrays.asList("add_months(:d,1)", "last_day(:d)")) {
					String sql = FunctionUtils.getDialectSql("select " + expression, dialect);
					SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "d" },
							new Object[] { value }, dialect);
					// openGauss 系原生 add_months/last_day 没有 timestamptz 重载(vastbase 真库实测),
					// HighGo 对 varchar 实参也无隐式转换(真库实测); 带时区实参和 ISO String 须降为 timestamp。
					assertTrue(result.getSql().contains("cast(? as timestamp)"), dialect + " " + expression + " "
							+ value.getClass().getSimpleName() + " -> " + result.getSql());
					assertFalse(result.getSql().contains("cast(cast("), dialect + " " + result.getSql());
					SqlToyResult twice = SqlConfigParseUtils.processSql(result.getSql(), null, result.getParamsValue(),
							dialect);
					assertEquals(result.getSql().trim(), twice.getSql().trim(), dialect);
				}
			}
		}
	}

	@Test
	void pgDerivedTruncTypesParametersAndLiteralsOnTheirOwn() {
		LocalDate day = LocalDate.of(2024, 2, 10);
		for (String dialect : Arrays.asList("postgresql", "postgresql14", "kingbase", "opengauss", "highgo", "gaussdb",
				"mogdb", "vastbase", "stardb", "oscar")) {
			for (String expression : Arrays.asList("date_trunc('month',:d)", "trunc(:d,'MM')")) {
				String sql = FunctionUtils.getDialectSql("select " + expression, dialect);
				for (Object value : Arrays.asList(day, "2024-02-10")) {
					SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "d" },
							new Object[] { value }, dialect);
					// 单函数 SQL 必须自行具备定型: 不能因同条 SQL 里还有 extract 而被掩盖。
					assertTrue(result.getSql().contains("cast(? as timestamp)"),
							dialect + " " + expression + " " + value.getClass().getSimpleName() + " -> "
									+ result.getSql());
					assertFalse(result.getSql().contains("cast(cast("), dialect + " " + result.getSql());
					SqlToyResult twice = SqlConfigParseUtils.processSql(result.getSql(), null,
							result.getParamsValue(), dialect);
					assertEquals(result.getSql().trim(), twice.getSql().trim(), dialect);
				}
			}
			for (String source : Arrays.asList("select trunc('2024-02-10','MM')",
					"select date_trunc('month','2024-02-10')")) {
				String converted = FunctionUtils.getDialectSql(source, dialect);
				assertTrue(converted.contains("timestamp"), dialect + " " + converted);
				assertEquals(converted, FunctionUtils.getDialectSql(converted, dialect), dialect);
			}
		}
	}

	@Test
	void runtimeTypingRespectsNativeSqlAndRegisteredAdapters() {
		String query = "select pg_catalog.date_trunc('day',?), pg_catalog. date_trunc('month',?),"
				+ " date_trunc('day',?,'UTC'), extract(year from cast(? as date)), custom_date_trunc('day',?)";
		LocalDate day = LocalDate.of(2024, 2, 10);
		SqlToyResult result = SqlConfigParseUtils.processSql(query, null, new Object[] { day, day, day, day, day },
				"postgresql");
		assertEquals(query, result.getSql().trim());
		try {
			FunctionUtils.setFunctionConverts(Arrays.asList("nvl"));
			String nativeSql = "select extract(year from ?), date_trunc('month',?)";
			result = SqlConfigParseUtils.processSql(nativeSql, null, new Object[] { day, day }, "postgresql");
			assertEquals(nativeSql, result.getSql().trim());
		} finally {
			registerFunctions();
		}
	}

	@Test
	void preserveColumnsExpressionsAndExplicitTypes() {
		String db2 = "select dayofweek(:d,2) from sysibm.sysdummy1";
		assertEquals(db2, FunctionUtils.getDialectSql(db2, "db2"));
		for (String dialect : Arrays.asList("postgresql", "kingbase", "opengauss", "db2", "h2")) {
			for (String arg : Arrays.asList("t.created_at", "coalesce(t.created_at,:fallback)", "cast(:d as date)")) {
				String sql = FunctionUtils.getDialectSql("select year(" + arg + "), date_trunc('month'," + arg + ")", dialect);
				assertTrue(sql.contains(arg) && !sql.contains("as timestamp"), dialect + " " + sql);
			}
			assertEquals("select trunc(:amount,2)", FunctionUtils.getDialectSql("select trunc(:amount,2)", dialect));
		}
		for (String function : Arrays.asList("extract(year from :period)", "date_part('year',:period)",
				"date_trunc('month',:period)")) {
			String sql = FunctionUtils.getDialectSql("select " + function, "postgresql");
			assertTrue(!sql.contains("cast("), sql);
		}
	}

	@Test
	void h2BindsDatesInPageAndCustomCount() {
		JdbcDataSource source = new JdbcDataSource();
		source.setURL("jdbc:h2:mem:date_arguments");
		SqlToyContext context = new SqlToyContext();
		context.setConnectionFactory(new SimpleConnectionFactory());
		setSqlToyContext(context);
		setDataSource(source);
		String from = " from (values (1,timestamp '2024-02-11 12:00:00'),(2,timestamp '2024-02-12 12:00:00')) t(id,ts)"
				+ " where ts>=date_trunc('month',:startDate) and ts<date_add(:startDate,interval 5 day)"
				+ " and week(:startDate)=5 and id>=:minimum";
		QueryExecutor query = new QueryExecutor("select id" + from + " order by id").names("startDate", "minimum")
				.values(LocalDate.of(2024, 2, 10), 2).countSql("select count(*)" + from);
		QueryResult page = findPageByQuery(new Page(1, 1), query);
		assertEquals(1L, page.getRecordCount());
		assertEquals(Arrays.asList(Arrays.asList(2)), page.getRows());
		QueryResult result = findByQuery(new QueryExecutor("select add_months(?,1), date_add(?,interval 5 day)")
				.values(Timestamp.valueOf("2024-01-31 12:34:56"), LocalDate.of(2024, 2, 10)));
		assertEquals(Arrays.asList(Arrays.asList(Timestamp.valueOf("2024-02-29 12:34:56"), Timestamp.valueOf("2024-02-15 00:00:00"))),
				result.getRows());
	}

	@Test
	void timePartsTypeParametersAcrossDialects() {
		for (String dialect : Arrays.asList("postgresql", "postgresql14", "kingbase", "opengauss")) {
			for (String fn : Arrays.asList("hour(%s)", "minute(%s)", "second(%s)")) {
				String sql = FunctionUtils.getDialectSql(String.format("select " + fn, ":d"), dialect);
				assertFalse(sql.contains("cast("), dialect + " " + sql);
				SqlToyResult timestamp = SqlConfigParseUtils.processSql(sql, new String[] { "d" },
						new Object[] { Timestamp.valueOf("2024-02-10 12:30:00") }, dialect);
				assertTrue(timestamp.getSql().contains("cast(? as timestamp)"), timestamp.getSql());
				SqlToyResult interval = SqlConfigParseUtils.processSql(sql, new String[] { "d" },
						new Object[] { new PGInterval(0, 0, 0, 2, 30, 0) }, dialect);
				assertFalse(interval.getSql().contains("cast("), interval.getSql());
			}
		}
		for (String fn : Arrays.asList("hour(%s)", "minute(%s)", "second(%s)")) {
			String sql = FunctionUtils.getDialectSql(String.format("select " + fn, ":d"), "db2");
			assertTrue(sql.contains("cast(:d as timestamp)"), "db2 " + sql);
		}
		for (String unit : Arrays.asList("hour", "minute", "second")) {
			for (String dialect : Arrays.asList("kingbase", "opengauss", "db2", "h2")) {
				String sql = FunctionUtils.getDialectSql("select date_trunc('" + unit + "',:d)", dialect);
				assertTrue(sql.contains("cast(:d as timestamp)"), dialect + " " + sql);
			}
			for (String dialect : Arrays.asList("postgresql", "postgresql14")) {
				String raw = "select date_trunc('" + unit + "',:d)";
				assertEquals(raw, FunctionUtils.getDialectSql(raw, dialect), dialect);
				SqlToyResult timestamp = SqlConfigParseUtils.processSql(raw, new String[] { "d" },
						new Object[] { Timestamp.valueOf("2024-02-10 12:30:00") }, dialect);
				assertTrue(timestamp.getSql().contains("cast(? as timestamp)"), timestamp.getSql());
				SqlToyResult interval = SqlConfigParseUtils.processSql(raw, new String[] { "d" },
						new Object[] { new PGInterval(2, 3, 4, 5, 6, 7) }, dialect);
				assertEquals("select date_trunc('" + unit + "',?)", interval.getSql().trim(), dialect);
			}
		}
	}

	@Test
	void postgresNonDateExtractPartsTypeRuntimeValues() {
		for (String fn : Arrays.asList("extract(hour from :d)", "extract(dow from :d)", "extract(week from :d)",
				"date_part('hour', :d)", "date_trunc('hour', :d)")) {
			String sql = FunctionUtils.getDialectSql("select " + fn, "postgresql");
			SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "d" },
					new Object[] { "2024-02-10 12:30:00" }, "postgresql");
			assertTrue(result.getSql().contains("cast(? as timestamp)"), result.getSql());
		}
	}

	@Test
	void oracleTimePartsAreIdempotent() {
		for (String dialect : Arrays.asList("oracle", "oracle11", "dm")) {
			for (String fn : Arrays.asList("hour(:d)", "minute(:d)", "second(:d)")) {
				String once = FunctionUtils.getDialectSql("select " + fn + " from dual", dialect);
				assertTrue(once.contains("CAST(:d AS TIMESTAMP)"), dialect + " " + once);
				assertEquals(once, FunctionUtils.getDialectSql(once, dialect), dialect);
			}
		}
	}

	@Test
	void oracleCurrentDateIsIdempotent() {
		for (String dialect : Arrays.asList("oracle", "oracle11", "dm", "oceanbase")) {
			for (String fn : Arrays.asList("current_date()", "curdate()")) {
				String once = FunctionUtils.getDialectSql("select " + fn, dialect);
				assertEquals("select TRUNC(CURRENT_DATE)", once, dialect);
				assertEquals(once, FunctionUtils.getDialectSql(once, dialect), dialect);
			}
		}
	}

	@Test
	void oracleTruncOfCurrentDateStillConverts() {
		for (String dialect : Arrays.asList("oracle", "oracle11", "dm", "oceanbase")) {
			for (String fn : Arrays.asList("trunc(current_date())", "trunc(curdate())")) {
				String once = FunctionUtils.getDialectSql("select " + fn + " from dual", dialect);
				assertEquals("select trunc(TRUNC(CURRENT_DATE)) from dual", once, dialect);
				assertEquals(once, FunctionUtils.getDialectSql(once, dialect), dialect);
			}
		}
	}

}
