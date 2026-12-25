package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.TimeZone;

import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.TimeUnit;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.SqlXMLConfigParse;
import org.sagacity.sqltoy.config.model.ParamFilterModel;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.model.ParamsFilter;
import org.sagacity.sqltoy.ParamFilterProcessor;

/**
 * 回归测试：(a)clone filter对原始类型数组不再CCE且产出独立副本;
 * (b)排他filter的update-value含时区偏移(如+08:00)不再NumberFormatException,增减日期表达式语义不变;
 * (c)not-equals对比值无法解析为日期时跳过对比不再NPE(与filterEquals防护对称);
 * (d)l-like/r-like支持append-str拼接:appendStr经转义处理(其中%转为字面量\)后拼在%和值之间,通配符仅由补充的%提供
 */
public class ParamFilterUtilsRegressionTest {

	@Test
	public void cloneFilterHandlesPrimitiveArray() {
		int[] ids = { 1, 2, 3 };
		ParamFilterModel filter = new ParamFilterModel();
		filter.setFilterType("clone");
		filter.setParams(new String[] { "ids" });
		filter.setParam("ids");
		filter.setUpdateParams(new String[] { "idsCopy" });
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "ids", "idsCopy" },
				new Object[] { ids, null }, Collections.singletonList(filter));
		// 修复前:(Object[])强转int[]直接ClassCastException
		Object cloned = result[1];
		assertTrue(cloned instanceof Object[]);
		Object[] clonedAry = (Object[]) cloned;
		assertEquals(3, clonedAry.length);
		assertEquals(1, ((Number) clonedAry[0]).intValue());
		assertEquals(3, ((Number) clonedAry[2]).intValue());
		assertNotSame(ids, cloned);
	}

	@Test
	public void cloneFilterStillClonesObjectArray() {
		String[] names = { "a", "b" };
		ParamFilterModel filter = new ParamFilterModel();
		filter.setFilterType("clone");
		filter.setParams(new String[] { "names" });
		filter.setParam("names");
		filter.setUpdateParams(new String[] { "namesCopy" });
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "names", "namesCopy" },
				new Object[] { names, null }, Collections.singletonList(filter));
		assertNotSame(names, result[1]);
		assertEquals("a", ((Object[]) result[1])[0]);
	}

	@Test
	public void exclusiveUpdateValueWithTimezoneOffsetNoException() {
		ParamFilterModel filter = new ParamFilterModel();
		filter.setFilterType("exclusive");
		filter.setParams(new String[] { "status" });
		filter.setParam("status");
		filter.setCompareType("==");
		filter.setCompareValues(new String[] { "A" });
		filter.setUpdateParams(new String[] { "endDate" });
		filter.setUpdateValue("2023-05-20 10:20:30.500+08:00");
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "status", "endDate" },
				new Object[] { "A", new Date() }, Collections.singletonList(filter));
		// 修复前:parseDateStr对"+08:00"执行Integer.parseInt抛NumberFormatException
		assertNotNull(result);
		assertEquals("A", result[0]);
	}

	@Test
	public void exclusiveDateArithmeticUnchanged() {
		ParamFilterModel filter = new ParamFilterModel();
		filter.setFilterType("exclusive");
		filter.setParams(new String[] { "status" });
		filter.setParam("status");
		filter.setCompareType("==");
		filter.setCompareValues(new String[] { "A" });
		filter.setUpdateParams(new String[] { "endDate" });
		filter.setUpdateValue("sysdate()-2d");
		long before = System.currentTimeMillis();
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "status", "endDate" },
				new Object[] { "A", new Date() }, Collections.singletonList(filter));
		assertTrue(result[1] instanceof Date);
		long diffDays = (before - ((Date) result[1]).getTime()) / (1000L * 3600 * 24);
		assertTrue(diffDays == 1 || diffDays == 2, "应约等于2天前,实际:" + diffDays);
	}

	@Test
	public void notEqualsWithUnparseableDateContrastSkipsInsteadOfNpe() {
		ParamFilterModel filter = new ParamFilterModel();
		filter.setFilterType("exclusive");
		filter.setParams(new String[] { "status" });
		filter.setParam("status");
		filter.setCompareType("<>");
		filter.setCompareValues(new String[] { "not-a-date-xx" });
		filter.setUpdateParams(new String[] { "endDate" });
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "status", "endDate" },
				new Object[] { new Date(), new Date() }, Collections.singletonList(filter));
		// 修复前:参照日期解析为null后compareTo抛NPE;修复后跳过对比,排他成立,endDate置null
		assertNotNull(result);
		assertTrue(result[0] instanceof Date);
		assertNull(result[1]);
	}

	private static ParamFilterModel toDateFilter(String param, String format, String incrementTime) {
		ParamFilterModel filter = new ParamFilterModel();
		filter.setFilterType("to-date");
		filter.setParams(new String[] { param });
		filter.setFormat(format);
		if (incrementTime != null) {
			filter.setIncrementTime(incrementTime);
		}
		return filter;
	}

	@Test
	public void firstOfYearAndLastOfYearBehaviorUnchanged() {
		// first_of_year/last_of_year内部由拼字符串改为直接构造Date,对外结果类型和值必须保持一致
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "beginDate" },
				new Object[] { "20260826" }, Collections.singletonList(toDateFilter("beginDate", "first_of_year", null)));
		assertTrue(result[0] instanceof LocalDate);
		assertEquals(LocalDate.of(2026, 1, 1), result[0]);

		// 年末+1天跨年到次年1月1日
		result = ParamFilterProcessor.filterValue(null, new String[] { "endDate" },
				new Object[] { "20260826" }, Collections.singletonList(toDateFilter("endDate", "last_of_year", "1")));
		assertTrue(result[0] instanceof LocalDate);
		assertEquals(LocalDate.of(2027, 1, 1), result[0]);
	}

	@Test
	public void firstOfQuarterAndLastOfQuarter() {
		// 2026-08-26属Q3:季度首日7月1日、末日9月30日,默认localdate类型
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "beginDate" },
				new Object[] { "20260826" },
				Collections.singletonList(toDateFilter("beginDate", "first_of_quarter", null)));
		assertTrue(result[0] instanceof LocalDate);
		assertEquals(LocalDate.of(2026, 7, 1), result[0]);

		result = ParamFilterProcessor.filterValue(null, new String[] { "endDate" },
				new Object[] { "20260826" },
				Collections.singletonList(toDateFilter("endDate", "last_of_quarter", null)));
		assertTrue(result[0] instanceof LocalDate);
		assertEquals(LocalDate.of(2026, 9, 30), result[0]);

		// 季度末日+1天跨到下一季度首日
		result = ParamFilterProcessor.filterValue(null, new String[] { "endDate" },
				new Object[] { "20260826" },
				Collections.singletonList(toDateFilter("endDate", "last_of_quarter", "1")));
		assertEquals(LocalDate.of(2026, 10, 1), result[0]);

		// 别名归一:first_quarter_day/last_quarter_day与规范关键字等价
		result = ParamFilterProcessor.filterValue(null, new String[] { "beginDate" },
				new Object[] { "20260826" },
				Collections.singletonList(toDateFilter("beginDate", "FIRST_OF_QUARTER", null)));
		assertEquals(LocalDate.of(2026, 7, 1), result[0]);
	}

	private static ParamFilterModel dateDiffFilter(String target, String first, String second, TimeUnit unit) {
		ParamFilterModel filter = new ParamFilterModel();
		filter.setFilterType("date_diff");
		filter.setParams(new String[] { first, second });
		filter.setParam(target);
		if (unit != null) {
			filter.setTimeUnit(unit);
		}
		return filter;
	}

	@Test
	public void dateDiffBindsSingleSignedInt() {
		String[] args = { "beginDate", "endDate", "days" };
		// 正向: end-begin = 61 天(2026-03-20→2026-05-20),目标days单个int
		Object[] result = ParamFilterProcessor.filterValue(null, args,
				new Object[] { "2026-03-20 10:30:00", "2026-05-20 10:30:00", null },
				Collections.singletonList(dateDiffFilter("days", "beginDate", "endDate", null)));
		assertEquals(61L, ((Number) result[2]).longValue());
		// 负向: end<begin 保留负号(不取绝对值)
		result = ParamFilterProcessor.filterValue(null, args,
				new Object[] { "2026-05-20 10:30:00", "2026-03-20 10:30:00", null },
				Collections.singletonList(dateDiffFilter("days", "beginDate", "endDate", null)));
		assertEquals(-61L, ((Number) result[2]).longValue());
		// 小时单位
		result = ParamFilterProcessor.filterValue(null, args,
				new Object[] { "2026-03-20 10:30:00", "2026-03-21 10:30:00", null },
				Collections.singletonList(dateDiffFilter("days", "beginDate", "endDate", TimeUnit.HOURS)));
		assertEquals(24L, ((Number) result[2]).longValue());
		// 任一源null→目标null(动态段剔除语义)
		result = ParamFilterProcessor.filterValue(null, args,
				new Object[] { "2026-03-20 10:30:00", null, null },
				Collections.singletonList(dateDiffFilter("days", "beginDate", "endDate", null)));
		assertNull(result[2]);
		// 源/目标参数未声明→响亮报错
		assertThrows(IllegalArgumentException.class, () -> ParamFilterProcessor.filterValue(null,
				new String[] { "beginDate", "endDate" }, new Object[] { "2026-03-20", "2026-05-20" },
				Collections.singletonList(dateDiffFilter("days", "beginDate", "endDate", null))));
	}

	@Test
	public void dateDiffMonthsYearsUseCalendarComponentDiff() {
		String[] args = { "beginDate", "endDate", "diff" };
		// MONTHS 分量差(与DateDiff一致):2026-01-15→2026-02-10=1(非完整月0)
		Object[] result = ParamFilterProcessor.filterValue(null, args,
				new Object[] { "2026-01-15", "2026-02-10", null },
				Collections.singletonList(dateDiffFilter("diff", "beginDate", "endDate", TimeUnit.MONTHS)));
		assertEquals(1L, ((Number) result[2]).longValue());
		// YEARS 分量差:2026-12-31→2027-01-01=1(非完整年0)
		result = ParamFilterProcessor.filterValue(null, args,
				new Object[] { "2026-12-31", "2027-01-01", null },
				Collections.singletonList(dateDiffFilter("diff", "beginDate", "endDate", TimeUnit.YEARS)));
		assertEquals(1L, ((Number) result[2]).longValue());
		// 负向分量差
		result = ParamFilterProcessor.filterValue(null, args,
				new Object[] { "2026-02-10", "2026-01-15", null },
				Collections.singletonList(dateDiffFilter("diff", "beginDate", "endDate", TimeUnit.MONTHS)));
		assertEquals(-1L, ((Number) result[2]).longValue());
	}

	@Test
	public void dateDiffSourceParamsMergedIntoFullParamNames() {
		// 缺陷1回归:sql只声明:days,源beginDate/endDate由调用方传入,
		// getFullParamNames必须并入源+目标,否则装配丢弃源值致filterDateDiff报错
		SqlToyConfig config = new SqlToyConfig("mysql");
		config.setParamsName(new String[] { "days" });
		config.addFilter(dateDiffFilter("days", "beginDate", "endDate", null));
		String[] full = config.getFullParamNames();
		List<String> lower = new ArrayList<>();
		for (String s : full) {
			lower.add(s.toLowerCase());
		}
		assertTrue(lower.contains("days"), "target merged");
		assertTrue(lower.contains("begindate"), "source1 merged");
		assertTrue(lower.contains("enddate"), "source2 merged");
	}

	@Test
	public void xmlDateDiffIncrementUnitRejectsUnsupportedValue() throws Exception {
		String xml = "<sql id=\"dateDiffBadUnit\"><filters>"
				+ "<date-diff params=\"beginDate,endDate\" param=\"diff\" increment-unit=\"week\"/></filters>"
				+ "<value>select * from t where diff=:diff</value></sql>";
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> SqlXMLConfigParse.parseSagment(xml, "utf-8", "mysql"));
		assertTrue(ex.getMessage().contains("increment-unit"), ex.getMessage());
		assertTrue(ex.getMessage().contains("days/hours/minutes/seconds/milliseconds/months/years"),
				ex.getMessage());
	}

	@Test
	public void xmlDateDiffIncrementUnitAcceptsSingularPluralAndDefaultsDays() throws Exception {
		String xml = "<sql id=\"dateDiffMonths\"><filters>"
				+ "<date-diff params=\"beginDate,endDate\" param=\"diff\" increment-unit=\"month\"/></filters>"
				+ "<value>select * from t where diff=:diff</value></sql>";
		ParamFilterModel months = findDateDiffFilter(
				SqlXMLConfigParse.parseSagment(xml, "utf-8", "mysql").getFilters());
		assertEquals(TimeUnit.MONTHS, months.getTimeUnit());

		xml = "<sql id=\"dateDiffDefaultUnit\"><filters>"
				+ "<date-diff params=\"beginDate,endDate\" param=\"diff\"/></filters>"
				+ "<value>select * from t where diff=:diff</value></sql>";
		assertEquals(TimeUnit.DAYS, findDateDiffFilter(
				SqlXMLConfigParse.parseSagment(xml, "utf-8", "mysql").getFilters()).getTimeUnit());
	}

	@Test
	public void xmlToDateKeepsTolerantUnknownIncrementUnit() throws Exception {
		String xml = "<sql id=\"toDateUnknownUnit\"><filters>"
				+ "<to-date params=\"d\" increment-unit=\"bogus\"/></filters>"
				+ "<value>select * from t where d=:d</value></sql>";
		List<ParamFilterModel> filters = SqlXMLConfigParse.parseSagment(xml, "utf-8", "mysql").getFilters();
		ParamFilterModel toDate = null;
		for (ParamFilterModel filter : filters) {
			if ("to-date".equals(filter.getFilterType())) {
				toDate = filter;
			}
		}
		assertNotNull(toDate);
		assertEquals(TimeUnit.DAYS, toDate.getTimeUnit());
	}

	private static ParamFilterModel findDateDiffFilter(List<ParamFilterModel> filters) {
		for (ParamFilterModel filter : filters) {
			if ("date_diff".equals(filter.getFilterType())) {
				return filter;
			}
		}
		throw new AssertionError("date_diff filter not found in " + filters);
	}

	@Test
	public void javaApiDateDiffFluentCombinesAndComputes() {
		// Java侧简洁策略:ParamsFilter.dateDiff fluent → combineFilters 映射 asName→param → filterValue 算差
		ParamsFilter pf = new ParamsFilter("beginDate", "endDate").dateDiff("days", TimeUnit.MONTHS);
		List<ParamFilterModel> combined = ParamFilterProcessor.combineFilters(null,
				Collections.singletonList(pf));
		ParamFilterModel model = combined.get(0);
		assertEquals("date_diff", model.getFilterType());
		assertEquals("days", model.getParam());
		assertEquals("beginDate", model.getParams()[0]);
		assertEquals("endDate", model.getParams()[1]);
		assertEquals(TimeUnit.MONTHS, model.getTimeUnit());
		Object[] result = ParamFilterProcessor.filterValue(null,
				new String[] { "beginDate", "endDate", "days" },
				new Object[] { "2026-01-15", "2026-02-10", null }, combined);
		assertEquals(1L, ((Number) result[2]).longValue());
		// 校验:源参数非2个/目标空白 响亮报错
		assertThrows(IllegalArgumentException.class, () -> new ParamsFilter("onlyOne").dateDiff("days"));
		assertThrows(IllegalArgumentException.class, () -> new ParamsFilter("a", "b").dateDiff(" "));
	}

	@Test
	public void weekAndDateDiffConsistentAcrossConfiguredZoneVsJvmZone() throws Exception {
		// 回归:JVM=UTC 而 sqltoy.default_zone=Asia/Shanghai 时,整条日期链路统一按框架时区(getZoneId),
		// 不再出现周首末日错一天。DateUtil 的 SimpleDateFormat 缓存是 ThreadLocal,须在新线程
		// (fresh缓存,setDefault后创建)里跑,避免当前测试线程早先按旧时区缓存的 SDF 干扰。
		TimeZone oldTz = TimeZone.getDefault();
		String oldZoneProp = System.getProperty("sqltoy.default_zone");
		final Object[][] out = new Object[9][1];
		try {
			TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
			System.setProperty("sqltoy.default_zone", "Asia/Shanghai");
			Thread worker = new Thread(() -> {
				String[] fmts = { "first_of_week", "last_of_week", "first_of_month", "last_of_month",
						"first_of_year", "last_of_year", "first_of_quarter", "last_of_quarter" };
				for (int i = 0; i < fmts.length; i++) {
					out[i][0] = ParamFilterProcessor.filterValue(null, new String[] { "d" },
							new Object[] { "2026-12-24" },
							Collections.singletonList(toDateFilter("d", fmts[i], null)))[0];
				}
				// date_diff 跨时区不漂移:UTC 20:00 与次日 00:00 按框架时区天差=1
				out[8][0] = ParamFilterProcessor.filterValue(null,
						new String[] { "beginDate", "endDate", "days" },
						new Object[] { "2026-03-20 20:00:00", "2026-03-21 00:00:00", null },
						Collections.singletonList(dateDiffFilter("days", "beginDate", "endDate", null)))[2];
			});
			worker.start();
			worker.join();
			assertEquals(LocalDate.of(2026, 12, 21), out[0][0]);
			assertEquals(LocalDate.of(2026, 12, 27), out[1][0]);
			assertEquals(LocalDate.of(2026, 12, 1), out[2][0]);
			assertEquals(LocalDate.of(2026, 12, 31), out[3][0]);
			assertEquals(LocalDate.of(2026, 1, 1), out[4][0]);
			assertEquals(LocalDate.of(2026, 12, 31), out[5][0]);
			assertEquals(LocalDate.of(2026, 10, 1), out[6][0]);
			assertEquals(LocalDate.of(2026, 12, 31), out[7][0]);
			assertEquals(1L, ((Number) out[8][0]).longValue());
		} finally {
			TimeZone.setDefault(oldTz);
			if (oldZoneProp == null) {
				System.clearProperty("sqltoy.default_zone");
			} else {
				System.setProperty("sqltoy.default_zone", oldZoneProp);
			}
		}
	}

	@Test
	public void javaSqlDateHelpersAndFormat2ChinaFollowConfiguredZone() throws Exception {
		// 回归:配置sqltoy.default_zone≠JVM时区时,java.sql.*辅助转换/format2China/to-date(timestamp/time)
		// 与asLocalDate/asLocalDateTime/asLocalTime统一按getZoneId,不再出现JVM时区导致的偏一天/二次换算偏移
		TimeZone oldTz = TimeZone.getDefault();
		String oldZoneProp = System.getProperty("sqltoy.default_zone");
		try {
			// 方向一:JVM=UTC,框架时区=Asia/Shanghai
			runJavaSqlDateZoneProbe("UTC", "Asia/Shanghai");
			// 方向二:JVM=Asia/Shanghai,框架时区=UTC(验证asSqlDate/getSqlDate(LocalDate)不偏一天)
			runJavaSqlDateZoneProbe("Asia/Shanghai", "UTC");
		} finally {
			TimeZone.setDefault(oldTz);
			if (oldZoneProp == null) {
				System.clearProperty("sqltoy.default_zone");
			} else {
				System.setProperty("sqltoy.default_zone", oldZoneProp);
			}
		}
	}

	@Test
	public void jdbcWallClockBindingUnderCrossZone() throws Exception {
		// JDBC墙钟口径端到端:JVM=UTC且框架时区=Asia/Shanghai时,各种入参经SqlUtil绑定到H2的DATE/TIMESTAMP
		// 均写入手写墙钟2024-01-01 00:30,读回按墙钟还原(不因JVM/框架时区差异偏移)
		TimeZone oldTz = TimeZone.getDefault();
		String oldZoneProp = System.getProperty("sqltoy.default_zone");
		final Throwable[] error = new Throwable[1];
		try {
			TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
			System.setProperty("sqltoy.default_zone", "Asia/Shanghai");
			Thread worker = new Thread(() -> {
				try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:wallclock_probe;DB_CLOSE_DELAY=-1",
						"sa", ""); Statement st = conn.createStatement()) {
					st.execute("drop table if exists wall_probe");
					// H2的java.sql.Date/Timestamp换算跟随会话时区(默认取进程首次加载时JVM时区),
					// 显式把会话时区对齐本worker的JVM默认时区,模拟JVM默认=UTC的真实运行环境
					st.execute("SET TIME ZONE 'UTC'");
					st.execute("create table wall_probe(id int primary key, ts timestamp, d date)");
					DBProfile profile = DataSourceUtils.getDBProfile(conn);
					// 1.LocalDateTime/LocalDate 2.字符串(按框架时区解析) 3.java.util.Date(框架时区instant)
					// 4.to-date filter产出的Timestamp
					ParamFilterModel filter = toDateFilter("ts", "yyyy-MM-dd HH:mm:ss", null);
					filter.setType("timestamp");
					Timestamp filterTs = (Timestamp) ParamFilterProcessor.filterValue(null, new String[] { "ts" },
							new Object[] { "2024-01-01 00:30:00" }, Collections.singletonList(filter))[0];
					Object[][] cases = {
							{ LocalDateTime.of(2024, 1, 1, 0, 30), LocalDate.of(2024, 1, 1) },
							{ "2024-01-01 00:30:00", "2024-01-01" },
							{ DateUtil.parse("2024-01-01 00:30:00", "yyyy-MM-dd HH:mm:ss"),
									DateUtil.parse("2024-01-01", "yyyy-MM-dd") },
							{ filterTs, DateUtil.getSqlDate("2024-01-01") } };
					int id = 0;
					try (PreparedStatement pst = conn.prepareStatement("insert into wall_probe values(?,?,?)")) {
						for (Object[] cs : cases) {
							id++;
							SqlUtil.setParamsValue(null, conn, profile, pst,
									new Object[] { id, cs[0], cs[1] },
									new Integer[] { Types.INTEGER, Types.TIMESTAMP, Types.DATE }, 0);
							pst.executeUpdate();
						}
					}
					// 用数据库侧CAST成文本断言实际落入的墙钟(H2驱动getDate/getTimestamp按进程启动时默认时区换算,
					// 本测试运行期改了JVM默认时区,读回对象毫秒会受H2缓存时区影响,不代表写入值)
					int rowCnt = 0;
					try (PreparedStatement pst = conn.prepareStatement(
							"select id, CAST(d AS VARCHAR), CAST(ts AS VARCHAR) from wall_probe order by id");
							ResultSet rs = pst.executeQuery()) {
						while (rs.next()) {
							rowCnt++;
							assertEquals("2024-01-01", rs.getString(2), "row" + rs.getInt(1) + " date wall");
							assertTrue(rs.getString(3).startsWith("2024-01-01 00:30"),
									"row" + rs.getInt(1) + " ts wall=" + rs.getString(3));
						}
					}
					assertEquals(cases.length, rowCnt);
				} catch (Throwable e) {
					error[0] = e;
				}
			});
			worker.start();
			worker.join();
			if (error[0] != null) {
				throw new RuntimeException(error[0]);
			}
		} finally {
			TimeZone.setDefault(oldTz);
			if (oldZoneProp == null) {
				System.clearProperty("sqltoy.default_zone");
			} else {
				System.setProperty("sqltoy.default_zone", oldZoneProp);
			}
		}
	}

	private static void runJavaSqlDateZoneProbe(String jvmZone, String sqltoyZone) throws Exception {
		TimeZone.setDefault(TimeZone.getTimeZone(jvmZone));
		System.setProperty("sqltoy.default_zone", sqltoyZone);
		final Object[][] out = new Object[19][1];
		Thread worker = new Thread(() -> {
			LocalDate d = LocalDate.of(2024, 1, 1);
			LocalDateTime ldt = LocalDateTime.of(2024, 1, 1, 0, 30);
			out[0][0] = DateUtil.format2China("2024-01-01");
			out[1][0] = DateUtil.format2China("2024-01-01 00:30:00");
			out[2][0] = DateUtil.asLocalDate(DateUtil.getSqlDate(d));
			out[3][0] = DateUtil.asLocalDate(DateUtil.getSqlDate(ldt));
			out[4][0] = DateUtil.asLocalDateTime(DateUtil.getTimestamp(ldt));
			// JDBC墙钟口径:OffsetDateTime取自身墙钟字段(LocalDateTime),经JVM默认时区编码为Timestamp
			out[5][0] = DateUtil.asLocalDateTime(DateUtil
					.getTimestamp(OffsetDateTime.of(2024, 1, 1, 0, 30, 0, 0, ZoneOffset.ofHours(8))));
			out[6][0] = DateUtil.asLocalDate(DateUtil.asSqlDate(d));
			out[7][0] = DateUtil.asLocalTime(DateUtil.asTime(LocalTime.of(0, 30)));
			// to-date type=timestamp/time: 按框架时区取墙钟Local*,再valueOf(JVM默认时区)编码
			ParamFilterModel tsFilter = toDateFilter("ts", "yyyy-MM-dd HH:mm:ss", null);
			tsFilter.setType("timestamp");
			Object ts = ParamFilterProcessor.filterValue(null, new String[] { "ts" },
					new Object[] { "2024-01-01 00:30:00" }, Collections.singletonList(tsFilter))[0];
			out[8][0] = DateUtil.asLocalDateTime((Date) ts);
			out[9][0] = (ts instanceof java.sql.Timestamp);
			ParamFilterModel timeFilter = toDateFilter("tm", "HH:mm:ss", null);
			timeFilter.setType("time");
			Object tm = ParamFilterProcessor.filterValue(null, new String[] { "tm" }, new Object[] { "00:30:00" },
					Collections.singletonList(timeFilter))[0];
			out[10][0] = DateUtil.asLocalTime((Date) tm);
			out[11][0] = (tm instanceof java.sql.Time);
			// SqlUtilsExt.getDefaultValue 当前时间默认分支: LocalTime/OffsetTime/OffsetDateTime 按框架时区
			out[12][0] = SqlUtilsExt.getDefaultValue(null, "", java.sql.Types.TIME, false);
			out[13][0] = ((java.time.OffsetTime) SqlUtilsExt.getDefaultValue(null, "",
					java.sql.Types.TIME_WITH_TIMEZONE, false)).getOffset();
			out[14][0] = ((OffsetDateTime) SqlUtilsExt.getDefaultValue(null, "",
					java.sql.Types.TIMESTAMP_WITH_TIMEZONE, false)).getOffset();
			// 字符串入参的java.sql墙钟容器:toString按JVM默认时区渲染应等于配置时区的墙钟(探针两项)
			out[15][0] = DateUtil.getSqlDate("2024-01-01").toString();
			out[16][0] = DateUtil.getTimestamp("2024-01-01").toString();
			out[17][0] = ts.toString();
			out[18][0] = tm.toString();
		});
		worker.start();
		worker.join();
		assertEquals("2024年1月1日", out[0][0], "format2China date, zone=" + sqltoyZone);
		assertEquals("2024年1月1日0时30分0秒", out[1][0], "format2China datetime, zone=" + sqltoyZone);
		assertEquals(LocalDate.of(2024, 1, 1), out[2][0], "getSqlDate(LocalDate), zone=" + sqltoyZone);
		assertEquals(LocalDate.of(2024, 1, 1), out[3][0], "getSqlDate(LocalDateTime), zone=" + sqltoyZone);
		assertEquals(LocalDateTime.of(2024, 1, 1, 0, 30), out[4][0], "getTimestamp(LocalDateTime), zone=" + sqltoyZone);
		assertEquals(LocalDateTime.of(2024, 1, 1, 0, 30), out[5][0],
				"getTimestamp(OffsetDateTime) wall clock, zone=" + sqltoyZone);
		assertEquals(LocalDate.of(2024, 1, 1), out[6][0], "asSqlDate, zone=" + sqltoyZone);
		assertEquals(LocalTime.of(0, 30), out[7][0], "asTime, zone=" + sqltoyZone);
		assertEquals(LocalDateTime.of(2024, 1, 1, 0, 30), out[8][0], "to-date timestamp, zone=" + sqltoyZone);
		assertEquals(Boolean.TRUE, out[9][0], "to-date timestamp type, zone=" + sqltoyZone);
		assertEquals(LocalTime.of(0, 30), out[10][0], "to-date time, zone=" + sqltoyZone);
		assertEquals(Boolean.TRUE, out[11][0], "to-date time type, zone=" + sqltoyZone);
		assertEquals("2024-01-01", out[15][0], "getSqlDate(String) wall clock toString, zone=" + sqltoyZone);
		assertEquals("2024-01-01 00:00:00.0", out[16][0],
				"getTimestamp(String) wall clock toString, zone=" + sqltoyZone);
		assertEquals("2024-01-01 00:30:00.0", out[17][0], "to-date timestamp toString, zone=" + sqltoyZone);
		assertEquals("00:30:00", out[18][0], "to-date time toString, zone=" + sqltoyZone);
		// SqlUtilsExt 默认当前时间分支按框架时区(与JVM时区无关)
		LocalTime actualDefaultTime = (LocalTime) out[12][0];
		LocalTime expectedDefaultTime = LocalTime.now(ZoneId.of(sqltoyZone));
		long diffSec = Math.abs(actualDefaultTime.toSecondOfDay() - expectedDefaultTime.toSecondOfDay());
		diffSec = Math.min(diffSec, 86400 - diffSec);
		assertTrue(diffSec <= 5, "getDefaultValue TIME uses framework zone, zone=" + sqltoyZone);
		ZoneOffset expectedOffset = ZoneId.of(sqltoyZone).getRules().getOffset(Instant.now());
		assertEquals(expectedOffset, out[13][0], "getDefaultValue TIME_WITH_TIMEZONE offset, zone=" + sqltoyZone);
		assertEquals(expectedOffset, out[14][0], "getDefaultValue TIMESTAMP_WITH_TIMEZONE offset, zone=" + sqltoyZone);
	}

	@Test
	public void defaultFilterQuarterKeywords() {
		// default filter的parseDateStr路径补季度关键字(相对now),与to-date口径一致;
		// 期望值按运行当日独立推算,避免硬编码日期
		LocalDate today = LocalDate.now();
		int qFirstMonth = ((today.getMonthValue() - 1) / 3) * 3 + 1;
		LocalDate qFirst = LocalDate.of(today.getYear(), qFirstMonth, 1);
		LocalDate qLast = qFirst.plusMonths(3).minusDays(1);

		ParamFilterModel filter = new ParamFilterModel();
		filter.setFilterType("default");
		filter.setParams(new String[] { "d" });
		filter.setDataType("localdate");
		filter.setValues(new Object[] { "first_of_quarter" });
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "d" }, new Object[] { null },
				Collections.singletonList(filter));
		assertEquals(qFirst, result[0], "default first_of_quarter");

		filter.setValues(new Object[] { "last_of_quarter" });
		result = ParamFilterProcessor.filterValue(null, new String[] { "d" }, new Object[] { null },
				Collections.singletonList(filter));
		assertEquals(qLast, result[0], "default last_of_quarter");
	}

	@Test
	@SuppressWarnings("unchecked")
	public void nullElementWithFirstOfWeekNoNpe() {
		// 2026-08-26是周三,所在周周一为2026-08-24
		List<Object> dates = new ArrayList<Object>();
		dates.add(null);
		dates.add("20260826");
		// 修复前:集合含null元素,first_of_week分支asLocalDate(null).with(...)抛NPE
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "queryDate" },
				new Object[] { dates }, Collections.singletonList(toDateFilter("queryDate", "first_of_week", null)));
		List<Object> processed = (List<Object>) result[0];
		assertNull(processed.get(0));
		assertEquals(LocalDate.of(2026, 8, 24), processed.get(1));
	}

	@Test
	@SuppressWarnings("unchecked")
	public void nullElementWithIncrementNoException() {
		// null元素配合增量时间:修复前addDay(null,...)抛IllegalArgumentException
		List<Object> dates = new ArrayList<Object>();
		dates.add(null);
		dates.add("20260826");
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "queryDate" },
				new Object[] { dates },
				Collections.singletonList(toDateFilter("queryDate", "yyyyMMdd", "1")));
		List<Object> processed = (List<Object>) result[0];
		assertNull(processed.get(0));
		assertEquals(LocalDate.of(2026, 8, 27), processed.get(1));
	}

	@Test
	public void formatMismatchFallsBackToAutoParsing() {
		// format与实际字符串存在差异时,按format解析失败自动回退智能识别,结果与不配format一致
		// 分隔符不匹配
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "d1" },
				new Object[] { "2026/08/26" }, Collections.singletonList(toDateFilter("d1", "yyyy-MM-dd", null)));
		assertEquals(LocalDate.of(2026, 8, 26), result[0]);
		// 纯数字串配分隔符format
		result = ParamFilterProcessor.filterValue(null, new String[] { "d2" },
				new Object[] { "20260826" }, Collections.singletonList(toDateFilter("d2", "yyyy-MM-dd", null)));
		assertEquals(LocalDate.of(2026, 8, 26), result[0]);
		// 字符串长于format(带时间,format只有日期):前缀截断到天
		result = ParamFilterProcessor.filterValue(null, new String[] { "d3" },
				new Object[] { "2026-08-26 13:22:11" },
				Collections.singletonList(toDateFilter("d3", "yyyy-MM-dd", null)));
		assertEquals(LocalDate.of(2026, 8, 26), result[0]);
		// 字符串短于format(只有日期,format含时间):回退自动识别补零点,类型按format推断为localdatetime
		result = ParamFilterProcessor.filterValue(null, new String[] { "d4" },
				new Object[] { "2026-08-26" },
				Collections.singletonList(toDateFilter("d4", "yyyy-MM-dd HH:mm:ss", null)));
		assertEquals(LocalDateTime.of(2026, 8, 26, 0, 0), result[0]);
		// 13位毫秒时间戳不受format影响
		result = ParamFilterProcessor.filterValue(null, new String[] { "d5" },
				new Object[] { "1693020000000" },
				Collections.singletonList(toDateFilter("d5", "yyyy-MM-dd", null)));
		assertEquals(LocalDate.of(2023, 8, 26), result[0]);
		// 日期对象输入忽略format
		result = ParamFilterProcessor.filterValue(null, new String[] { "d6" },
				new Object[] { LocalDate.of(2026, 8, 26) },
				Collections.singletonList(toDateFilter("d6", "yyyy-MM-dd", null)));
		assertEquals(LocalDate.of(2026, 8, 26), result[0]);
	}

	@Test
	public void ambiguousDateStringHonorsDeclaredFormat() {
		// 歧义串05-03-2024:修复前自动识别按yy/MM/dd猜测出错误日期,修复后按声明的dd-MM-yyyy解析为2024年3月5日
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "d" },
				new Object[] { "05-03-2024" }, Collections.singletonList(toDateFilter("d", "dd-MM-yyyy", null)));
		assertEquals(LocalDate.of(2024, 3, 5), result[0]);
	}

	private static ParamFilterModel likeFilter(String type, String appendStr) {
		ParamFilterModel filter = new ParamFilterModel();
		filter.setFilterType(type);
		filter.setParams(new String[] { "route" });
		filter.setParam("route");
		filter.setAppendStr(appendStr);
		return filter;
	}

	@Test
	public void rLikeAppendStrConcatenatesBeforePercent() {
		// 场景:树形路由 category_route like concat(:oldRoute, ',%'),改为r-like+append-str=","后等价于 like :oldRoute
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "route" }, new Object[] { "100" },
				Collections.singletonList(likeFilter("r-like", ",")));
		assertEquals("100,%", result[0]);
	}

	@Test
	public void rLikeAppendStrTrailingPercentEscaped() {
		// appendStr按转义处理后拼接:其中%转为字面量\%,不做去除,通配符仅由r-like补充的%提供
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "route" }, new Object[] { "100" },
				Collections.singletonList(likeFilter("r-like", ",%%")));
		assertEquals("100,\\%\\%%", result[0]);
	}

	@Test
	public void rLikeBlankAppendStrKeepsOldBehavior() {
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "route" }, new Object[] { "100" },
				Collections.singletonList(likeFilter("r-like", null)));
		assertEquals("100%", result[0]);
		result = ParamFilterProcessor.filterValue(null, new String[] { "route" }, new Object[] { "100" },
				Collections.singletonList(likeFilter("r-like", "")));
		assertEquals("100%", result[0]);
	}

	@Test
	public void lLikeAppendStrConcatenatesAfterPercent() {
		// 镜像场景:category_route like concat('%,', :newRoute),l-like+append-str=","等价于 like :newRoute
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "route" }, new Object[] { "300" },
				Collections.singletonList(likeFilter("l-like", ",")));
		assertEquals("%,300", result[0]);
	}

	@Test
	public void lLikeAppendStrLeadingPercentEscaped() {
		// appendStr按转义处理后拼接:其中%转为字面量\%,不做去除,通配符仅由l-like补充的%提供
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "route" }, new Object[] { "300" },
				Collections.singletonList(likeFilter("l-like", "%%,")));
		assertEquals("%\\%\\%,300", result[0]);
	}

	@Test
	public void lLikeBlankAppendStrKeepsOldBehavior() {
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "route" }, new Object[] { "300" },
				Collections.singletonList(likeFilter("l-like", null)));
		assertEquals("%300", result[0]);
	}

	@Test
	@SuppressWarnings("unchecked")
	public void rLikeAppendStrAppliesToEachCollectionElement() {
		List<Object> routes = new ArrayList<Object>();
		routes.add("100");
		routes.add("200");
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "route" }, new Object[] { routes },
				Collections.singletonList(likeFilter("r-like", ",")));
		List<Object> processed = (List<Object>) result[0];
		assertEquals("100,%", processed.get(0));
		assertEquals("200,%", processed.get(1));
	}

	/**
	 * update 2026-12-25 date_diff目标不得为源之一:运行期兜底(直构model)与fluent入口均响亮报错,
	 * 大小写无关;正常目标不受影响
	 */
	@Test
	public void dateDiffTargetMustNotBeSourceParam() {
		ParamFilterModel f = new ParamFilterModel();
		f.setFilterType("date_diff");
		f.setParams(new String[] { "beginDate", "endDate" });
		f.setParam("beginDate");
		assertThrows(IllegalArgumentException.class, () -> ParamFilterProcessor.filterValue(null,
				new String[] { "beginDate", "endDate" }, new Object[] { "2026-01-01", "2026-01-10" },
				Collections.singletonList(f)));
		f.setParam("BEGINDATE");
		assertThrows(IllegalArgumentException.class, () -> ParamFilterProcessor.filterValue(null,
				new String[] { "beginDate", "endDate" }, new Object[] { "2026-01-01", "2026-01-10" },
				Collections.singletonList(f)));
		assertThrows(IllegalArgumentException.class,
				() -> new ParamsFilter("beginDate", "endDate").dateDiff("endDate"));
		// 正常目标不受影响
		ParamFilterModel ok = new ParamFilterModel();
		ok.setFilterType("date_diff");
		ok.setParams(new String[] { "beginDate", "endDate" });
		ok.setParam("days");
		Object[] result = ParamFilterProcessor.filterValue(null, new String[] { "beginDate", "endDate", "days" },
				new Object[] { "2026-01-01", "2026-01-10", null }, Collections.singletonList(ok));
		assertEquals(9L, result[2]);
	}
}
