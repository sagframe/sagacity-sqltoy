package org.sagacity.sqltoy.plugins.function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;

/**
 * 日期参数定型不得重复套 CAST:
 * 1) H2 datediff 既对显式 cast 实参又经 getDialectSql 二次处理会 CAST(CAST(...));
 * 2) Oracle/Oracle11/DB2/DM unix_timestamp 对已定型 timestamp 再包 timestamp cast;
 * 3) IoTDB 日期函数对已 cast 的 timestamp 实参重复套同类 CAST。
 */
class FunctionDuplicateCastRegressionTest {

	@BeforeAll
	static void registerFunctions() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	private static String compact(String sql) {
		return sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
	}

	@Test
	void topLevelCastDetectionRequiresWholeCastExpression() {
		assertTrue(FunctionUtils.isTopLevelCastTo(" CAST(ts AS TIMESTAMP) ", "TIMESTAMP"));
		assertTrue(FunctionUtils.isTopLevelCastTo("cast(foo(bar(1)) as timestamp)", "timestamp"));
		assertTrue(FunctionUtils.isTopLevelCastTo("CAST(CASE WHEN x=1 THEN y ELSE z END AS DATE)", "DATE"));
		assertFalse(FunctionUtils.isTopLevelCastTo("CAST(ts AS TIMESTAMP) + CAST(x AS TIMESTAMP)", "TIMESTAMP"));
		assertFalse(FunctionUtils.isTopLevelCastTo("CAST(ts AS DATE)", "TIMESTAMP"));
		assertFalse(FunctionUtils.isTopLevelCastTo("CAST('as timestamp' AS DATE)", "TIMESTAMP"));
		assertFalse(FunctionUtils.isTopLevelCastTo("ts", "TIMESTAMP"));
		assertFalse(FunctionUtils.isTopLevelCastTo(null, "TIMESTAMP"));
	}

	@Test
	void h2DateDiffDoesNotStackDateOrTimestampCastsAcrossRepeatedConversion() {
		for (String source : Arrays.asList("select datediff(day,ts,ts2) from t",
				"select datediff(week,ts,ts2) from t", "select datediff(month,ts,ts2) from t",
				"select timestampdiff(hour,ts,ts2) from t",
				"select datediff(day,cast(ts as timestamp),cast(ts2 as timestamp)) from t",
				"select datediff(month,cast(ts as timestamp),cast(ts2 as timestamp)) from t",
				"select datediff(day,date_add(ts,interval 1 day),current_date) from t")) {
			String once = FunctionUtils.getDialectSql(source, "h2");
			assertEquals(once, FunctionUtils.getDialectSql(once, "h2"), source);
			assertFalse(compact(once).contains("cast(cast(tsastimestamp)astimestamp)"), once);
			assertFalse(compact(once).contains("cast(cast(tsasdate)asdate)"), once);
		}
		// 既有Named参数形态仍按原样定型
		assertEquals("select DATEDIFF(DAY,CAST(:b AS TIMESTAMP),CAST(:a AS TIMESTAMP)) from t",
				FunctionUtils.getDialectSql("select datediff(:a,:b) from t", "h2"));
	}

	@Test
	void unixTimestampDoesNotRecastAlreadyTimestampTypedArgument() {
		for (String dialect : Arrays.asList("oracle", "oracle11", "db2", "dm")) {
			String source = "select unix_timestamp(cast(ts as timestamp)) from t";
			String once = FunctionUtils.getDialectSql(source, dialect);
			assertEquals(once, FunctionUtils.getDialectSql(once, dialect), dialect);
			assertFalse(compact(once).contains("cast(cast(tsastimestamp)astimestamp)"), dialect + " " + once);
		}
		// 未显式 cast 的列仍按原逻辑包 timestamp
		String oracle = FunctionUtils.getDialectSql("select unix_timestamp(ts) from t", "oracle");
		assertTrue(oracle.contains("from_tz(cast(ts as timestamp), sessiontimezone)"), oracle);
	}

	@Test
	void iotdbDateFunctionsDoNotRecastAlreadyTimestampTypedArgument() {
		for (String source : Arrays.asList(
				"select datediff(day,cast(ts as timestamp),cast(ts2 as timestamp)) from t",
				"select datediff(month,cast(ts as timestamp),cast(ts2 as timestamp)) from t",
				"select dateadd(day,1,cast(ts as timestamp)) from t",
				"select date_add(cast(ts as timestamp),interval 1 day) from t",
				"select date_trunc('month',cast(ts as timestamp)) from t",
				"select last_day(cast(ts as timestamp)) from t",
				"select weekday(cast(ts as timestamp)) from t",
				"select dayofweek(cast(ts as timestamp)) from t",
				"select unix_timestamp(cast(ts as timestamp)) from t",
				"select to_date(cast(ts as timestamp)) from t")) {
			String once = FunctionUtils.getDialectSql(source, "iotdb");
			assertEquals(once, FunctionUtils.getDialectSql(once, "iotdb"), source);
			assertFalse(compact(once).contains("cast(cast(tsastimestamp)astimestamp)"), once);
		}
		// 已显式 CAST 的 to_date 实参原样保留,不再次套 CAST
		assertEquals("select cast(ts as timestamp) from t",
				FunctionUtils.getDialectSql("select to_date(cast(ts as timestamp)) from t", "iotdb"));
	}

	@Test
	void iotdbNestedDateFunctionsCollapseRepeatedTimestampCastInActualParsePath() {
		String source = "select datediff(day, date_add(ts, interval 1 day), current_date) from t";
		String converted = FunctionUtils.getDialectSql(source, "iotdb");
		assertFalse(compact(converted).contains("astimestamp)astimestamp"), converted);
		assertEquals(converted, FunctionUtils.getDialectSql(converted, "iotdb"));

		// 走 sqltoy 实际 SQL 解析入口,首次解析后(非二次调用工具方法)就不应残留相邻同型 CAST
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(source, "iotdb", SqlType.search);
		String parsed = config.getSql("iotdb");
		assertEquals(converted.trim(), parsed.trim());
		assertFalse(compact(parsed).contains("astimestamp)astimestamp"), parsed);
		assertEquals(parsed, config.getSql("iotdb"));
	}

	@Test
	void iotdbTimestampCastCleanupOnlyCollapsesRedundantTopLevelCasts() {
		String source = "select to_date(ts), 'CAST(CAST(x AS TIMESTAMP) AS TIMESTAMP)', "
				+ "cast(cast(ts as timestamp) as timestamp), "
				+ "cast(cast(cast(ts as timestamp) as timestamp) as timestamp), "
				+ "cast(cast(ts as date) as timestamp), cast(cast(ts as timestamp) + 1 as timestamp) from t";
		String converted = FunctionUtils.getDialectSql(source, "iotdb");
		assertTrue(converted.contains("'CAST(CAST(x AS TIMESTAMP) AS TIMESTAMP)'"), converted);
		assertFalse(compact(converted).contains("cast(cast(tsastimestamp)astimestamp)"), converted);
		assertTrue(compact(converted).contains("cast(cast(tsasdate)astimestamp)"), converted);
		assertTrue(compact(converted).contains("cast(cast(tsastimestamp)+1astimestamp)"), converted);
		assertEquals(converted, FunctionUtils.getDialectSql(converted, "iotdb"));
	}
}
