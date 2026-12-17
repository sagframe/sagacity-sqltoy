package org.sagacity.sqltoy.dialect;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;

/**
 * 回归：SQL Server 真库批 A2/A4/A5。
 * A2 mod操作数括号化(裸拼9%2+2静默错值);A4 ISO周负余数归一(1900年前日期错一天);
 * A5 时差和分差使用 DATEDIFF_BIG 避免中间秒差溢出，小时/分钟保持 int，秒/毫秒保留 bigint。
 * 真库值断言在 probe 库可用时执行,缺席按假设跳过(字符串断言恒跑)。
 */
public class SqlServerFunctionFixRegressionTest {
	private static final String URL = "jdbc:sqlserver://localhost:1434;encrypt=false;trustServerCertificate=true";
	private static boolean dbAvailable;

	@BeforeAll
	static void initialize() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
		try (Connection ignored = connection()) {
			dbAvailable = true;
		} catch (Throwable e) {
			dbAvailable = false;
		}
	}

	private static String c(String sql) {
		return FunctionUtils.getDialectSql(sql, "sqlserver");
	}

	private static Connection connection() throws SQLException {
		return DriverManager.getConnection(URL, "sa", "Sqltoy@2026");
	}

	private static String query(String sql) throws SQLException {
		Object value = queryValue(sql);
		return value == null ? null : value.toString();
	}

	private static Object queryValue(String sql) throws SQLException {
		try (Connection conn = connection();
				Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
			return rs.next() ? rs.getObject(1) : null;
		}
	}

	@Test
	public void modOperandsParenthesized() throws Exception {
		assertEquals("select ((9) % (2+2)) from t", c("select mod(9,2+2) from t"));
		assumeTrue(dbAvailable, "SQL Server probe absent");
		assertEquals("1", query(c("select mod(9,2+2)")));
		assertEquals("-1", query(c("select mod(-9,2)")));
		assertEquals("2", query(c("select mod(10,3+1)")));
	}

	@Test
	public void isoWeekNormalizesNegativeModulo() throws Exception {
		String converted = c("select date_trunc('week','1899-12-31')");
		assertTrue(converted.contains("%7+7)%7"), converted);
		assumeTrue(dbAvailable, "SQL Server probe absent");
		assertEquals("1899-12-25", query(converted));
		assertEquals("2024-02-26", query(c("select date_trunc('week','2024-02-29')")));
		assertEquals("1900-01-01", query(c("select date_trunc('week','1900-01-01')")));
	}

	@Test
	public void dateDiffKeepsPositionalDatesInSourceOrder() throws SQLException {
		String sql = c("select datediff(?,?), 10-datediff(cast(? as date),?), datediff(day,?,?)");
		assertEquals(sql, c(sql));
		assumeTrue(dbAvailable, "SQL Server probe absent");
		try (Connection conn = connection(); PreparedStatement ps = conn.prepareStatement(sql)) {
			for (int i = 1; i <= 6; i += 2) {
				ps.setString(i, "2024-01-02T00:00:00");
				ps.setString(i + 1, "2024-01-01T23:59:59");
			}
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				assertEquals(1, rs.getObject(1));
				assertEquals(9, rs.getObject(2));
				assertEquals(-1, rs.getObject(3));
			}
		}
	}

	@Test
	public void largeHourAndMinuteDifferencesKeepIntegerResults() throws SQLException {
		String dates = "'1950-01-01','2026-01-01'";
		String hours = c("select timestampdiff(hour," + dates + ")");
		String minutes = c("select timestampdiff(minute," + dates + ")");
		String seconds = c("select timestampdiff(second," + dates + ")");
		assertEquals("select CAST(DATEDIFF_BIG(SECOND," + dates + ")/3600 AS int)", hours);
		assertEquals("select CAST(DATEDIFF_BIG(SECOND," + dates + ")/60 AS int)", minutes);
		assertEquals("select DATEDIFF_BIG(SECOND," + dates + ")", seconds);
		assertEquals(hours, c(hours));
		assertEquals(minutes, c(minutes));
		assertEquals(seconds, c(seconds));

		assumeTrue(dbAvailable, "SQL Server probe absent");
		long expectedSeconds = ChronoUnit.SECONDS.between(LocalDateTime.of(1950, 1, 1, 0, 0),
				LocalDateTime.of(2026, 1, 1, 0, 0));
		assertTrue(expectedSeconds > Integer.MAX_VALUE, "用例须覆盖int溢出区间");
		assertEquals(Math.toIntExact(expectedSeconds / 3600), queryValue(hours));
		assertEquals(Math.toIntExact(expectedSeconds / 60), queryValue(minutes));
		assertEquals(Math.toIntExact(-expectedSeconds / 60),
				queryValue(c("select datediff(mi,'2026-01-01','1950-01-01')")));
		assertEquals(expectedSeconds, queryValue(seconds));
	}

	@Test
	public void unixTimestampHandlesDatesOutsideIntSecondRange() throws SQLException {
		String future = c("select unix_timestamp('2040-01-01 00:00:00')");
		String past = c("select unix_timestamp('1950-01-01 00:00:00')");
		assertTrue(future.toLowerCase().contains("datediff_big(second"), future);
		assertTrue(past.toLowerCase().contains("datediff_big(second"), past);
		assertEquals(future, c(future));
		assertEquals(past, c(past));

		assumeTrue(dbAvailable, "SQL Server probe absent");
		int offsetMinutes = ((Number) queryValue("select datepart(tzoffset, sysdatetimeoffset())")).intValue();
		long futureExpected = LocalDateTime.of(2040, 1, 1, 0, 0).toEpochSecond(java.time.ZoneOffset.UTC)
				- offsetMinutes * 60L;
		long pastExpected = LocalDateTime.of(1950, 1, 1, 0, 0).toEpochSecond(java.time.ZoneOffset.UTC)
				- offsetMinutes * 60L;
		assertEquals(futureExpected, queryValue(future));
		assertEquals(pastExpected, queryValue(past));
	}

	@Test
	public void millisecondDifferencesKeepBigintResults() throws SQLException {
		String start = "'2026-01-01T00:00:00.000'";
		String end = "'2026-01-25T20:31:23.648'";
		String positive = c("select datediff( ms ," + start + "," + end + ")");
		String negative = c("select datediff(millisecond," + end + "," + start + ")");
		assertEquals("select DATEDIFF_BIG(MILLISECOND," + start + "," + end + ")", positive);
		assertEquals("select DATEDIFF_BIG(MILLISECOND," + end + "," + start + ")", negative);
		assertEquals("select DATEDIFF_BIG(MILLISECOND,?,?)", c("select datediff(ms,?,?)"));
		assertEquals(positive, c(positive));
		assertEquals(negative, c(negative));
		assumeTrue(dbAvailable, "SQL Server probe absent");
		assertEquals(2147483648L, queryValue(positive));
		assertEquals(-2147483648L, queryValue(negative));
		assertEquals(1L, queryValue(c("select datediff(ms," + start + ",'2026-01-01T00:00:00.001')")));
	}

	@Test
	public void runtimeSqlFragmentIgnoresCommentsInFunctionArguments() throws SQLException {
		for (String expression : Arrays.asList("mod(9 /* , untouched ) */, 2+2)",
				"mod(9 /* outer /* inner */ , ) */, 2+2)", "mod(9 -- , )\n, 2+2)")) {
			SqlToyResult parsed = SqlConfigParseUtils.processSql("select @value(:expr)", new String[] { "expr" },
					new Object[] { expression }, "sqlserver");
			assertEquals("select ((9) % (2+2))", parsed.getSql());
			assertEquals(0, parsed.getParamsValue().length);
			if (dbAvailable) {
				assertEquals(1, queryValue(parsed.getSql()));
			}
		}
	}

	@Test
	public void datePartSpellingsKeepExistingValuesAndTypes() throws SQLException {
		assumeTrue(dbAvailable, "SQL Server probe absent");
		String dates = "'2026-01-01T10:59:59','2026-01-01T11:00:00'";
		assertEquals(1L, queryValue(c("select timestampdiff(second," + dates + ")")));
		assertEquals(1L, queryValue(c("select datediff( SECOND ," + dates + ")")));
		assertEquals(1L, queryValue(c("select datediff(s," + dates + ")")));
		assertEquals(-1L, queryValue(c("select datediff(s,'2026-01-01T11:00:00','2026-01-01T10:59:59')")));
		assertEquals(0, queryValue(c("select timestampdiff(mi," + dates + ")")));
		assertEquals(1, queryValue(c("select datediff(n," + dates + ")")));
		assertEquals(1, queryValue(c("select datediff( MINUTE ," + dates + ")")));
	}

	@Test
	public void sqlServerDateDiffPreservesTimeAndOffsetSemantics() throws SQLException {
		String hour = c("select datediff(hour,cast('01:59:00' as time),cast('02:00:00' as time))");
		String timeColumn = c("select datediff(hour,t1,t2) from "
				+ "(values(cast('01:59:00' as time),cast('02:00:00' as time))) v(t1,t2)");
		String timestampDiff = c(
				"select timestampdiff(hour,cast('2026-01-01 10:00:00' as time),cast('2026-01-01 12:30:00' as time))");
		String day = c("select timestampdiff(day,cast('2026-01-01' as date),cast('2026-01-02' as date))");
		String offset = c("select datediff(second,cast('2026-01-01 00:00:00 +00:00' as datetimeoffset),"
				+ "cast('2026-01-01 01:00:00 +01:00' as datetimeoffset))");
		assertTrue(hour.contains("DATEDIFF_BIG(SECOND"), hour);
		assertTrue(timeColumn.contains("DATEDIFF_BIG(SECOND"), timeColumn);
		assertTrue(timestampDiff.contains("DATEDIFF_BIG(SECOND"), timestampDiff);
		assertFalse(timestampDiff.toLowerCase().contains("timestampdiff"), timestampDiff);
		assertTrue(day.contains("DATEDIFF(DAY"), day);
		assertFalse(day.toLowerCase().contains("timestampdiff"), day);
		assertTrue(offset.contains("DATEDIFF_BIG(SECOND"), offset);
		assumeTrue(dbAvailable, "SQL Server probe absent");
		assertEquals(0, ((Number) queryValue(hour)).intValue());
		assertEquals(0, ((Number) queryValue(timeColumn)).intValue());
		assertEquals(2, ((Number) queryValue(timestampDiff)).intValue());
		assertEquals(1, ((Number) queryValue(day)).intValue());
		assertEquals(0L, ((Number) queryValue(offset)).longValue());
	}

	@Test
	public void aggregatePositionalDateFunctionsAreConverted() throws SQLException {
		String unix = c("select sum(unix_timestamp(?))");
		String diff = c("select sum(timestampdiff(second,?,?))");
		assertTrue(unix.toLowerCase().contains("datediff_big(second"), unix);
		assertFalse(unix.toLowerCase().contains("unix_timestamp"), unix);
		assertTrue(diff.contains("DATEDIFF_BIG(SECOND"), diff);
		assertFalse(diff.toLowerCase().contains("timestampdiff"), diff);
		assumeTrue(dbAvailable, "SQL Server probe absent");
		try (Connection conn = connection(); PreparedStatement ps = conn.prepareStatement(diff)) {
			ps.setString(1, "2026-01-01 10:59:59");
			ps.setString(2, "2026-01-01 11:00:00");
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				assertEquals(1, ((Number) rs.getObject(1)).intValue());
			}
		}
		int offsetSeconds = ((Number) queryValue("select datepart(tzoffset, sysdatetimeoffset()) * 60")).intValue();
		try (Connection conn = connection(); PreparedStatement ps = conn.prepareStatement(unix)) {
			ps.setString(1, "2040-01-01 00:00:00");
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				assertEquals(2208988800L - offsetSeconds, ((Number) rs.getObject(1)).longValue());
			}
		}
	}
}
