package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Properties;

import org.apache.iotdb.jdbc.IoTDBConnection;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;

/**
 * IoTDB 2.0 表模型首轮函数适配的真实库验证：用默认 functionConverts 改写后的 SQL
 * 直接执行在 IoTDB 上，确认返回值而不只是断言文本。
 *
 * <p>
 * 连接配置读取 target/iotdb-probe.properties，文件不存在或库不可达时整类跳过。
 * </p>
 */
public class IoTDBFunctionRealDbSmokeTest {

	private static final String PROBE_TABLE = "sqltoy_iotdb_function_probe";

	private static Connection conn;

	private static boolean available = false;

	@BeforeAll
	public static void init() throws Exception {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
		File cfg = new File("target/iotdb-probe.properties");
		if (!cfg.exists()) {
			org.junit.jupiter.api.Assumptions.abort("iotdb probe not configured, skipped: " + cfg.getPath());
		}
		Properties p = new Properties();
		try (InputStream in = new FileInputStream(cfg)) {
			p.load(in);
		}
		Class.forName("org.apache.iotdb.jdbc.IoTDBDriver");
		try {
			conn = DriverManager.getConnection(p.getProperty("url"), p.getProperty("username"),
					p.getProperty("password"));
		} catch (Exception e) {
			org.junit.jupiter.api.Assumptions.abort("iotdb not reachable, skipped: " + e.getMessage());
		}
		try (Statement st = conn.createStatement()) {
			st.execute("drop table if exists " + PROBE_TABLE);
			st.execute("create table " + PROBE_TABLE
					+ " (time TIMESTAMP TIME, device_id STRING TAG, name STRING FIELD, tags STRING FIELD, score DOUBLE FIELD, ts TIMESTAMP FIELD, ts2 TIMESTAMP FIELD)");
			st.execute("insert into " + PROBE_TABLE + " (time, device_id, name, tags, score, ts, ts2) values "
					+ "('2026-01-01 00:00:01', 'd1', 'abcdef', 'vip,user', 12.34, '2026-01-02 03:04:05', '2026-03-01 00:00:00')");
		}
		available = true;
	}

	@AfterAll
	public static void destroy() throws Exception {
		if (conn != null) {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table if exists " + PROBE_TABLE);
			} catch (Exception e) {
				// ignore
			}
			conn.close();
		}
	}

	private static String convert(String sql) {
		return FunctionUtils.getDialectSql(sql, "iotdb");
	}

	private static Object queryFirst(String sql) throws Exception {
		try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
			if (!rs.next()) {
				fail("query returned no row: " + sql);
			}
			return rs.getObject(1);
		}
	}

	private static void assertIntResult(int expected, String sourceSql) throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String converted = convert(sourceSql);
		Object value = queryFirst(converted);
		assertNotNull(value, sourceSql + " => " + converted);
		assertEquals(expected, ((Number) value).intValue(), sourceSql + " => " + converted);
	}

	private static void assertStringResult(String expected, String sourceSql) throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String converted = convert(sourceSql);
		Object value = queryFirst(converted);
		assertNotNull(value, sourceSql + " => " + converted);
		assertEquals(expected, String.valueOf(value), sourceSql + " => " + converted);
	}

	private static void assertLongResult(long expected, String sourceSql) throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String converted = convert(sourceSql);
		Object value = queryFirst(converted);
		assertNotNull(value, sourceSql + " => " + converted);
		assertEquals(expected, ((Number) value).longValue(), sourceSql + " => " + converted);
	}

	private static void assertDoubleResult(double expected, String sourceSql) throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String converted = convert(sourceSql);
		Object value = queryFirst(converted);
		assertNotNull(value, sourceSql + " => " + converted);
		assertEquals(expected, ((Number) value).doubleValue(), 0.0001d, sourceSql + " => " + converted);
	}

	private static void assertNullResult(String sourceSql) throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String converted = convert(sourceSql);
		assertNull(queryFirst(converted), sourceSql + " => " + converted);
	}

	@Test
	public void instrFamilyExecutesAsNativeStrpos() throws Exception {
		assertIntResult(3, "select strpos('abcdef','c')");
		assertIntResult(3, "select posstr('abcdef','c')");
		assertIntResult(3, "select instr('abcdef','c')");
		assertIntResult(3, "select locate('c','abcdef')");
		assertIntResult(3, "select charindex('c','abcdef')");
		assertIntResult(3, "select position('c' in 'abcdef')");
	}

	@Test
	public void substrFamilyExecutesAsNativeSubstring() throws Exception {
		assertStringResult("bcd", "select substr('abcdef',2,3)");
		assertStringResult("bcd", "select substring('abcdef',2,3)");
		assertStringResult("bcd", "select mid('abcdef',2,3)");
		assertStringResult("bcdef", "select substr('abcdef',2)");
		assertStringResult("abc", "select substr('abcdef',0,3)");
	}

	@Test
	public void lengthFamilyExecutesAsNativeLength() throws Exception {
		assertIntResult(6, "select length('abcdef')");
		assertIntResult(6, "select char_length('abcdef')");
		assertIntResult(6, "select character_length('abcdef')");
		assertIntResult(6, "select len('abcdef')");
		// IoTDB LENGTH 按字符数计数，不是字节数
		assertIntResult(2, "select char_length('\u4e2d\u6587')");
	}

	@Test
	public void nowFamilyExecutesAsNativeNow() throws Exception {
		for (String expr : new String[] { "now()", "sysdate", "getdate()", "current_timestamp", "systimestamp" }) {
			String sourceSql = "select " + expr;
			String converted = convert(sourceSql);
			Object value = queryFirst(converted);
			assertNotNull(value, sourceSql + " => " + converted);
			assertTrue(value instanceof Number, sourceSql + " => " + converted + " returned: " + value);
			assertTrue(((Number) value).longValue() > 0, sourceSql + " => " + converted + " returned: " + value);
		}
	}

	@Test
	public void nvlFamilyExecutesAsCoalesceOrCase() throws Exception {
		assertStringResult("x", "select nvl(cast(null as string),'x')");
		assertStringResult("x", "select ifnull(cast(null as string),'x')");
		assertStringResult("n", "select nvl2(cast(null as string),'y','n')");
		assertIntResult(1, "select isnull(cast(null as string))");
	}

	@Test
	public void alreadyWorkingConversionsStillExecute() throws Exception {
		assertStringResult("abc", "select trim(' abc ') from " + PROBE_TABLE);
		assertStringResult("a-b", "select concat('a','-','b') from " + PROBE_TABLE);
		assertStringResult("a", "select if(score>1,'a','b') from " + PROBE_TABLE);
		assertStringResult("a", "select decode(1,1,'a','b') from " + PROBE_TABLE);
		assertIntResult(2026, "select year(ts) from " + PROBE_TABLE);
		assertIntResult(1, "select month(ts) from " + PROBE_TABLE);
		assertIntResult(2, "select day(ts) from " + PROBE_TABLE);
		assertIntResult(2026, "select extract(year from ts) from " + PROBE_TABLE);
	}

	@Test
	public void modExecutesAsPercentOperator() throws Exception {
		assertIntResult(2, "select mod(5,3)");
		assertIntResult(-2, "select mod(-5,3)");
	}

	@Test
	public void leftRightExecuteAsSubstring() throws Exception {
		assertStringResult("ab", "select left(name,2) from " + PROBE_TABLE);
		assertStringResult("ef", "select right(name,2) from " + PROBE_TABLE);
		assertStringResult("", "select left(name,0) from " + PROBE_TABLE);
		assertStringResult("", "select right(name,-1) from " + PROBE_TABLE);
	}

	@Test
	public void toNumberExecutesAsDoubleCast() throws Exception {
		assertDoubleResult(12.34d, "select to_number('12.34')");
		assertDoubleResult(12.34d, "select to_number(score) from " + PROBE_TABLE);
		assertDoubleResult(42.0d, "select to_number('42')");
	}

	@Test
	public void unixTimestampExecutesInSeconds() throws Exception {
		long expected = ((Number) queryFirst("select cast(ts as int64)/1000 from " + PROBE_TABLE)).longValue();
		assertLongResult(expected, "select unix_timestamp(ts) from " + PROBE_TABLE);
		long actual = ((Number) queryFirst(convert("select unix_timestamp()"))).longValue();
		assertTrue(Math.abs(actual - System.currentTimeMillis() / 1000L) < 120L,
				"unix_timestamp() 应接近当前秒: " + actual);
	}

	@Test
	public void fromUnixTimeRoundTripsTimestamp() throws Exception {
		String source = "select from_unixtime(unix_timestamp(ts)) from " + PROBE_TABLE;
		String converted = convert(source);
		String value = String.valueOf(queryFirst(converted));
		assertTrue(value.startsWith("2026-01-02 03:04:05"), source + " => " + converted + " => " + value);
	}

	@Test
	public void dateTruncExecutesWithLocalOrigin() throws Exception {
		assertStringResult("2026-01-01 00:00:00.0",
				"select date_trunc('month',ts) from " + PROBE_TABLE);
		assertStringResult("2026-01-01 00:00:00.0", "select trunc(ts,'MM') from " + PROBE_TABLE);
		assertStringResult("2026-01-02 00:00:00.0", "select date_trunc('day',ts) from " + PROBE_TABLE);
		assertStringResult("2025-12-29 00:00:00.0", "select date_trunc('week',ts) from " + PROBE_TABLE);
		assertStringResult("2026-01-01 00:00:00.0", "select date_trunc('quarter',ts) from " + PROBE_TABLE);
		assertStringResult("2026-01-01 00:00:00.0", "select date_trunc('year',ts) from " + PROBE_TABLE);
	}

	@Test
	public void currentDateReturnsTodayDate() throws Exception {
		String expected = java.time.LocalDate.now().toString();
		assertStringResult(expected, "select curdate() from " + PROBE_TABLE);
	}

	@Test
	public void findInSetExecutesWithOrdinalResult() throws Exception {
		assertIntResult(1, "select find_in_set('vip',tags) from " + PROBE_TABLE);
		assertIntResult(2, "select find_in_set('user',tags) from " + PROBE_TABLE);
		assertIntResult(0, "select find_in_set('missing',tags) from " + PROBE_TABLE);
		assertIntResult(1,
				"select count(1) from " + PROBE_TABLE + " where find_in_set('vip',tags)>0");
		assertIntResult(0, "select find_in_set('vip','')");
		assertIntResult(0, "select find_in_set('',tags) from " + PROBE_TABLE);
		assertIntResult(0, "select find_in_set('vip,user',tags) from " + PROBE_TABLE);
		assertNullResult("select find_in_set('vip',cast(null as string))");
		assertNullResult("select find_in_set(cast(null as string),tags) from " + PROBE_TABLE);
	}

	@Test
	public void concatWsExecutesAndSkipsNullArguments() throws Exception {
		assertStringResult("abcdef-vip,user", "select concat_ws('-',name,tags) from " + PROBE_TABLE);
		assertStringResult("abcdef",
				"select concat_ws('-',name,cast(null as string)) from " + PROBE_TABLE);
		assertStringResult("vip,user",
				"select concat_ws('-',cast(null as string),tags) from " + PROBE_TABLE);
	}

	@Test
	public void concatWsHandlesMultipleNullableColumnsAndDynamicSeparator() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String table = "sqltoy_iotdb_concat_probe";
		try (Statement st = conn.createStatement()) {
			st.execute("drop table if exists " + table);
			st.execute("create table " + table
					+ " (time TIMESTAMP TIME, device_id STRING TAG, name STRING FIELD, tags STRING FIELD, remark STRING FIELD, sep STRING FIELD)");
			st.execute("insert into " + table + " (time,device_id,name,tags,remark,sep) values "
					+ "('2026-01-01 00:00:01','d1','a',null,'c','-')");
			st.execute("insert into " + table + " (time,device_id,name,tags,remark,sep) values "
					+ "('2026-01-01 00:00:02','d2',null,'b','d','-')");
			st.execute("insert into " + table + " (time,device_id,name,tags,remark,sep) values "
					+ "('2026-01-01 00:00:03','d3','a','b',null,',')");
			st.execute("insert into " + table + " (time,device_id,name,tags,remark,sep) values "
					+ "('2026-01-01 00:00:04','d4',null,null,'d','-')");
			st.execute("insert into " + table + " (time,device_id,name,tags,remark,sep) values "
					+ "('2026-01-01 00:00:05','d5','a','b','c',null)");
		}
		try {
			String row = " from " + table + " where device_id = 'd";
			assertStringResult("a", "select concat_ws('-',name,tags)" + row + "1'");
			assertStringResult("a-c", "select concat_ws('-',name,tags,remark)" + row + "1'");
			assertStringResult("b-d", "select concat_ws('-',name,tags,remark)" + row + "2'");
			assertStringResult("a-b", "select concat_ws('-',name,tags,remark)" + row + "3'");
			assertStringResult("d", "select concat_ws('-',name,tags,remark)" + row + "4'");
			assertStringResult("a-b-c", "select concat_ws('-',name,tags,remark)" + row + "5'");
			assertStringResult("a-c", "select concat_ws(sep,name,tags,remark)" + row + "1'");
			assertStringResult("a,b", "select concat_ws(sep,name,tags,remark)" + row + "3'");
			assertStringResult("d", "select concat_ws(sep,name,tags,remark)" + row + "4'");
			assertNullResult("select concat_ws(sep,name,tags,remark)" + row + "5'");
		} finally {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table if exists " + table);
			} catch (Exception ignored) {
				// ignore cleanup
			}
		}
	}

	@Test
	public void dateFormatAndToCharExecuteWithIotdbFormat() throws Exception {
		assertStringResult("2026-01-02", "select date_format(ts,'%Y-%m-%d') from " + PROBE_TABLE);
		assertStringResult("2026-01-02 03:04:05",
				"select date_format(ts,'%Y-%m-%d %H:%i:%s') from " + PROBE_TABLE);
		assertStringResult("2026-01-02 03:04:05",
				"select date_format(ts,'yyyy-MM-dd HH:mm:ss') from " + PROBE_TABLE);
		assertStringResult("2026-01-02 03:04:05",
				"select to_char(ts,'YYYY-MM-DD HH24:MI:SS') from " + PROBE_TABLE);
		assertStringResult("2026-01-02", "select to_char(ts,'yyyy-MM-dd') from " + PROBE_TABLE);
	}

	/**
	 * date_format/to_char 的入参须 CAST AS TIMESTAMP:IoTDB 对未定型的 now() 与绑定参数按 UTC
	 * 渲染(差会话时区,甚至前一天/前一月),字符串参数还会报 701 Invalid format string。
	 * 列本身已定型不受影响(上一个用例覆盖)。
	 */
	@Test
	public void dateFormatNowAndBoundParametersUseSessionTimeZone() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String zone = ((IoTDBConnection) conn).getTimeZone();
		String localDate = LocalDate.now(ZoneId.of(zone)).toString();
		String nowFmt = String.valueOf(
				queryFirst(convert("select date_format(now(),'%Y-%m-%d %H:%i:%s') from " + PROBE_TABLE)));
		assertTrue(nowFmt.startsWith(localDate),
				"date_format(now()) 应按会话时区渲染当天日期,实际:" + nowFmt + " 期望日期:" + localDate);
		String nowToChar = String.valueOf(
				queryFirst(convert("select to_char(now(),'yyyy-MM-dd HH:mm:ss') from " + PROBE_TABLE)));
		assertEquals(nowFmt.substring(0, 10), nowToChar.substring(0, 10),
				"date_format 与 to_char 的 now() 渲染日期应一致");
		String paramSql = convert("select date_format(?,'%Y-%m-%d %H:%i:%s') from " + PROBE_TABLE);
		try (PreparedStatement pst = conn.prepareStatement(paramSql)) {
			pst.setTimestamp(1, Timestamp.valueOf("2026-03-01 02:00:00"));
			try (ResultSet rs = pst.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("2026-03-01 02:00:00", rs.getString(1), "Timestamp 参数应按会话时区渲染(不跨月偏移)");
			}
		}
		try (PreparedStatement pst = conn.prepareStatement(paramSql)) {
			pst.setString(1, "2026-03-01 02:00:00");
			try (ResultSet rs = pst.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("2026-03-01 02:00:00", rs.getString(1), "字符串参数应解析为会话时区时间(不报701)");
			}
		}
	}

	@Test
	public void weekdayAndDayofweekExecuteThroughExtractDow() throws Exception {
		assertIntResult(4, "select weekday(ts) from " + PROBE_TABLE);
		assertIntResult(6, "select dayofweek(ts) from " + PROBE_TABLE);
		assertIntResult(6, "select weekday('2026-01-04')");
		assertIntResult(1, "select dayofweek('2026-01-04')");
	}

	@Test
	public void toDateSingleArgumentExecutesAsTimestampCast() throws Exception {
		assertStringResult("2026-01-02 00:00:00.0", "select to_date('2026-01-02')");
		assertStringResult("2026-01-02 03:04:05.0", "select to_date(ts) from " + PROBE_TABLE);
	}

	@Test
	public void dateDiffExecutesWithContractDirectionAndUnits() throws Exception {
		assertIntResult(-58, "select datediff(ts,ts2) from " + PROBE_TABLE);
		assertIntResult(58, "select datediff(day,ts,ts2) from " + PROBE_TABLE);
		assertIntResult(8, "select datediff(week,ts,ts2) from " + PROBE_TABLE);
		assertIntResult(-8, "select datediff(week,ts2,ts) from " + PROBE_TABLE);
		assertIntResult(1388, "select timestampdiff(hour,ts,ts2) from " + PROBE_TABLE);
		assertIntResult(83335, "select timestampdiff(minute,ts,ts2) from " + PROBE_TABLE);
		assertIntResult(5000155, "select timestampdiff(second,ts,ts2) from " + PROBE_TABLE);
		assertIntResult(2, "select datediff(month,ts,ts2) from " + PROBE_TABLE);
		assertIntResult(0, "select datediff(year,ts,ts2) from " + PROBE_TABLE);
	}

	@Test
	public void dateAddExecutesForFixedDurationUnits() throws Exception {
		assertStringResult("2026-01-03 03:04:05.0", "select dateadd(day,1,ts) from " + PROBE_TABLE);
		assertStringResult("2026-01-02 02:04:05.0",
				"select date_sub(ts, interval 1 hour) from " + PROBE_TABLE);
		assertStringResult("2026-01-16 03:04:05.0",
				"select date_add(ts, interval 2 week) from " + PROBE_TABLE);
	}

	@Test
	public void nestedDateFunctionsExecuteCorrectlyAfterRedundantCastCollapse() throws Exception {
		// 外层 datediff 先于内层 date_add/unix_timestamp 转换:确认折叠重复 CAST 后仍能真实执行且结果正确
		assertIntResult(57, "select datediff(day, date_add(ts, interval 1 day), ts2) from " + PROBE_TABLE);
		assertIntResult(-57, "select datediff(day, ts2, date_add(ts, interval 1 day)) from " + PROBE_TABLE);
		assertIntResult(24, "select timestampdiff(hour, ts, date_add(ts, interval 1 day)) from " + PROBE_TABLE);
		assertLongResult(86400L,
				"select unix_timestamp(date_add(ts, interval 1 day)) - unix_timestamp(ts) from " + PROBE_TABLE);
	}

	@Test
	public void truncateExecutesForLiteralNonNegativeScale() throws Exception {
		assertDoubleResult(12.3d, "select truncate(score,1) from " + PROBE_TABLE);
		assertDoubleResult(12.0d, "select truncate(score,0) from " + PROBE_TABLE);
		assertDoubleResult(-12.34d, "select truncate(-12.345,2)");
	}

	@Test
	public void lastDayExecutesForMonthEndAndLeapYear() throws Exception {
		assertStringResult("2026-01-31 00:00:00.0", "select last_day(ts) from " + PROBE_TABLE);
		assertStringResult("2026-03-31 00:00:00.0", "select last_day(ts2) from " + PROBE_TABLE);
		assertStringResult("2024-02-29 00:00:00.0", "select last_day('2024-02-15')");
	}

	private static long epochAt(String zone, String date, int hour) {
		return ZonedDateTime.of(LocalDate.parse(date).atTime(hour, 0), ZoneId.of(zone)).toInstant().toEpochMilli();
	}

	@Test
	public void dstTimezonesUseCalendarDatesForDateDiffAndLastDay() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		IoTDBConnection iotdb = (IoTDBConnection) conn;
		String originalZone = iotdb.getTimeZone();
		try {
			iotdb.setTimeZone("America/Los_Angeles");
			long mar8 = epochAt("America/Los_Angeles", "2026-03-08", 0);
			long mar9 = epochAt("America/Los_Angeles", "2026-03-09", 0);
			long mar15 = epochAt("America/Los_Angeles", "2026-03-15", 0);
			assertIntResult(1, "select datediff(day,CAST(" + mar8 + " AS TIMESTAMP),CAST(" + mar9 + " AS TIMESTAMP))");
			assertIntResult(-1, "select datediff(day,CAST(" + mar9 + " AS TIMESTAMP),CAST(" + mar8 + " AS TIMESTAMP))");
			assertIntResult(7, "select datediff(day,CAST(" + mar8 + " AS TIMESTAMP),CAST(" + mar15 + " AS TIMESTAMP))");
			assertIntResult(1, "select datediff(week,CAST(" + mar8 + " AS TIMESTAMP),CAST(" + mar15 + " AS TIMESTAMP))");
			assertLongResult(epochAt("America/Los_Angeles", "2026-03-31", 0),
					"select CAST(last_day(CAST(" + epochAt("America/Los_Angeles", "2026-03-15", 12) + " AS TIMESTAMP)) AS INT64)");

			iotdb.setTimeZone("Europe/Berlin");
			long berlinMar29 = epochAt("Europe/Berlin", "2026-03-29", 0);
			long berlinMar30 = epochAt("Europe/Berlin", "2026-03-30", 0);
			assertIntResult(1,
					"select datediff(day,CAST(" + berlinMar29 + " AS TIMESTAMP),CAST(" + berlinMar30 + " AS TIMESTAMP))");
			assertLongResult(epochAt("Europe/Berlin", "2026-03-31", 0),
					"select CAST(last_day(CAST(" + epochAt("Europe/Berlin", "2026-03-15", 12) + " AS TIMESTAMP)) AS INT64)");
			assertLongResult(epochAt("Europe/Berlin", "2026-10-31", 0),
					"select CAST(last_day(CAST(" + epochAt("Europe/Berlin", "2026-10-15", 12) + " AS TIMESTAMP)) AS INT64)");

			iotdb.setTimeZone("Australia/Sydney");
			assertLongResult(epochAt("Australia/Sydney", "2026-10-31", 0),
					"select CAST(last_day(CAST(" + epochAt("Australia/Sydney", "2026-10-15", 12) + " AS TIMESTAMP)) AS INT64)");
			assertLongResult(epochAt("Australia/Sydney", "2026-04-30", 0),
					"select CAST(last_day(CAST(" + epochAt("Australia/Sydney", "2026-04-05", 12) + " AS TIMESTAMP)) AS INT64)");
		} finally {
			iotdb.setTimeZone(originalZone);
		}
	}
}
