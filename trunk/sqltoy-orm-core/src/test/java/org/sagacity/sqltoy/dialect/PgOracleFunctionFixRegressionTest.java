package org.sagacity.sqltoy.dialect;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;

/**
 * 回归：步骤3 A8/A9/A7。PG双参truncate须cast numeric(double无重载);PG无类型字面量
 * ARRAY_AGG重载不唯一须cast text;Oracle TIMESTAMP+NUMBER降DATE丢小数秒须NUMTODSINTERVAL。
 * 含@include二次解析幂等断言(产物不得再被改写)。真库缺席按假设跳过,字符串断言恒跑。
 */
public class PgOracleFunctionFixRegressionTest {
	private static final String PG_URL = "jdbc:postgresql://localhost:5433/sqltoy_verify";
	private static final String ORA_URL = "jdbc:oracle:thin:@//localhost:1521/FREEPDB1";
	private static boolean pgAvailable;
	private static boolean oraAvailable;

	@BeforeAll
	static void initialize() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
		try (Connection ignored = DriverManager.getConnection(PG_URL, "postgres", "Sqltoy@2026")) {
			pgAvailable = true;
		} catch (Throwable e) {
			pgAvailable = false;
		}
		try (Connection ignored = DriverManager.getConnection(ORA_URL, "system", "Sqltoy@2026")) {
			oraAvailable = true;
		} catch (Throwable e) {
			oraAvailable = false;
		}
	}

	private static String c(String sql, String dialect) {
		return FunctionUtils.getDialectSql(sql, dialect);
	}

	private static String query(String url, String user, String pwd, String sql) throws Exception {
		try (Connection conn = DriverManager.getConnection(url, user, pwd);
				Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
			return rs.next() ? String.valueOf(rs.getObject(1)) : null;
		}
	}

	@Test
	public void pgTruncateCastsDoubleToNumeric() throws Exception {
		String converted = c("select truncate(123.456::float8,2)", "postgresql");
		assertEquals("select trunc(cast(123.456::float8 as numeric),2)", converted);
		// include二次解析幂等:trunc(产物不再被改写
		assertEquals(converted, c(converted, "postgresql"));
		assumeTrue(pgAvailable, "PG probe absent");
		assertEquals("123.45", query(PG_URL, "postgres", "Sqltoy@2026", converted));
		// 基线形态trunc(double,2)无重载,证明缺陷真实
		assertThrows(Exception.class,
				() -> query(PG_URL, "postgres", "Sqltoy@2026", "select trunc(123.456::float8,2)"));
	}

	@Test
	public void pgGroupConcatLiteralCastsToText() throws Exception {
		String converted = c("select group_concat('x') from gc_fix_t", "postgresql");
		assertTrue(converted.contains("ARRAY_AGG(cast('x' as text))"), converted);
		assertEquals(converted, c(converted, "postgresql"));
		assumeTrue(pgAvailable, "PG probe absent");
		try (Connection conn = DriverManager.getConnection(PG_URL, "postgres", "Sqltoy@2026");
				Statement st = conn.createStatement()) {
			st.execute("create table if not exists gc_fix_t(id int)");
			st.execute("delete from gc_fix_t");
			st.execute("insert into gc_fix_t values (1),(2)");
		}
		assertEquals("x,x", query(PG_URL, "postgres", "Sqltoy@2026", converted));
		assertThrows(Exception.class, () -> query(PG_URL, "postgres", "Sqltoy@2026",
				"select array_to_string(ARRAY_AGG('x'),',') from gc_fix_t"));
	}

	@Test
	public void oracleDateAddKeepsFractionalSeconds() throws Exception {
		String sql = "select to_char(date_add(timestamp '2024-02-29 10:20:30.123456', interval 2 day),'YYYY-MM-DD HH24:MI:SS.FF6') from dual";
		String converted = c(sql, "oracle");
		assertTrue(converted.contains("NUMTODSINTERVAL(2,'DAY')"), converted);
		assertEquals(converted, c(converted, "oracle"));
		assumeTrue(oraAvailable, "Oracle probe absent");
		assertEquals("2024-03-02 10:20:30.123456", query(ORA_URL, "system", "Sqltoy@2026", converted));
		// 基线形态TIMESTAMP+NUMBER降DATE,小数秒丢失(CAST回timestamp后FF6为0)
		assertEquals("2024-03-02 10:20:30.000000", query(ORA_URL, "system", "Sqltoy@2026",
				"select to_char(cast((timestamp '2024-02-29 10:20:30.123456' + 2) as timestamp),'YYYY-MM-DD HH24:MI:SS.FF6') from dual"));
		// WEEK单位转DAY*7,月年仍add_months
		assertTrue(c("select date_add(date '2024-02-29', interval 1 week) from dual", "oracle")
				.contains("NUMTODSINTERVAL((1)*7,'DAY')"));
		assertTrue(c("select date_add(date '2024-01-31', interval 1 month) from dual", "oracle")
				.contains("add_months("));
	}
}