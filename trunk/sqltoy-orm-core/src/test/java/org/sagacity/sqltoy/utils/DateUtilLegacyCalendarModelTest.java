package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.WeekFields;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.TimeZone;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.config.model.DataType;
import org.sagacity.sqltoy.model.TimeUnit;

/**
 * 回归测试：瞬时与墙钟字段互转统一走遗留日历(GregorianCalendar)模型。
 * <p>
 * JDK 遗留日期 API(SimpleDateFormat/GregorianCalendar/java.sql 取值/JDBC 驱动)对时区首个转换点之前的日期按
 * raw offset 解释(Asia/Shanghai 在 1901-01-01 前为 +08:00),java.time 按地方平时 LMT(+08:05:43)。两套规则混用
 * 会让 1901 年前的墙钟偏移 5 分 43 秒(2026-12-25 MySQL 真库实证:1899-12-31 23:59:59 经驱动返回的 LocalDateTime
 * 映射到 Timestamp 字段后变为 1900-01-01 00:05:42)。本测试固定 default_zone=Asia/Shanghai 使该差异确定性可复现。
 * </p>
 */
public class DateUtilLegacyCalendarModelTest {

	private static final LocalDateTime PRE_1900 = LocalDateTime.of(1899, 12, 31, 23, 59, 59);

	private static String oldZoneProp;

	@BeforeAll
	public static void init() {
		oldZoneProp = System.getProperty("sqltoy.default_zone");
		System.setProperty("sqltoy.default_zone", "Asia/Shanghai");
	}

	@AfterAll
	public static void restore() {
		if (oldZoneProp == null) {
			System.clearProperty("sqltoy.default_zone");
		} else {
			System.setProperty("sqltoy.default_zone", oldZoneProp);
		}
	}

	/** 1901 年前:字符串/LocalDateTime → java.sql 取值,墙钟不得偏移 */
	@Test
	public void pre1900WallClockKeptWhenConvertingToSqlValues() throws Exception {
		// 驱动 getObject 返回 LocalDateTime(如 MySQL Connector/J),映射到 Timestamp 字段
		Object mapped = BeanUtil.convertType(PRE_1900, Types.TIMESTAMP, DataType.timestampType,
				"java.sql.Timestamp");
		assertEquals(Timestamp.valueOf(PRE_1900), mapped, "LocalDateTime->Timestamp 保墙钟");
		assertEquals("1899-12-31 23:59:59.0", mapped.toString());

		// 字符串 -> Timestamp / java.sql.Date / java.sql.Time
		assertEquals(Timestamp.valueOf(PRE_1900), DateUtil.getTimestamp("1899-12-31 23:59:59"), "字符串->Timestamp 保墙钟");
		assertEquals(java.sql.Date.valueOf("1899-12-31"), DateUtil.getSqlDate("1899-12-31"), "字符串->sql.Date 保日期");
		assertEquals(java.sql.Time.valueOf("08:00:00"),
				DateUtil.asTime(DateUtil.asLocalTime(DateUtil.parseString("1899-12-31 08:00:00"))), "字符串->sql.Time 保时间");
		// 纯日期字符串 -> LocalDateTime 取零点
		assertEquals(LocalDateTime.of(1899, 12, 31, 0, 0), DateUtil.convertLocalDateTime("1899-12-31"));
	}

	/** 1901 年前:Timestamp ↔ 瞬时 ↔ 字符串格式化,往返不得偏移 */
	@Test
	public void pre1900TimestampRoundTripsThroughInstantAndFormatting() {
		Timestamp base = Timestamp.valueOf(PRE_1900);
		// Timestamp -> util.Date 瞬时须与遗留口径一致(原 java.time 口径会早 5 分 43 秒)
		assertEquals(base.getTime(), DateUtil.convertDateObject(base).getTime(), "Timestamp->util.Date 瞬时");
		assertEquals("1899-12-31 23:59:59", DateUtil.formatDate(base, "yyyy-MM-dd HH:mm:ss"), "Timestamp 格式化保墙钟");
		assertEquals("1899-12-31 23:59:59",
				DateUtil.formatDate(new java.util.Date(base.getTime()), "yyyy-MM-dd HH:mm:ss"), "util.Date 格式化保墙钟");

		// 墙钟 -> 瞬时 -> 墙钟
		java.util.Date instant = DateUtil.asDate(PRE_1900);
		assertEquals(base.getTime(), instant.getTime(), "LocalDateTime->util.Date 瞬时");
		assertEquals(PRE_1900, DateUtil.asLocalDateTime(instant), "util.Date->LocalDateTime 保墙钟");
		assertEquals(LocalDate.of(1899, 12, 31), DateUtil.asLocalDate(instant));
		assertEquals(LocalTime.of(23, 59, 59), DateUtil.asLocalTime(instant));
		assertEquals(base.getTime(), DateUtil.asDate(PRE_1900.toLocalDate()).getTime() + PRE_1900.toLocalTime().toSecondOfDay()
				* 1000L, "asDate(LocalDate) 零点瞬时 + 当日秒数 = 当日时刻瞬时");
	}

	/** 1901 年之后:遗留日历与 java.time 结果逐毫秒一致(常规数据零行为变化) */
	@Test
	public void modernDatesMatchJavaTimeResults() {
		ZoneId zone = SqlToyConstants.getZoneId();
		LocalDateTime[] samples = { LocalDateTime.of(2026, 1, 15, 8, 30, 45, 123000000),
				LocalDateTime.of(1970, 1, 1, 0, 0, 0), LocalDateTime.of(1901, 1, 1, 0, 0, 0),
				LocalDateTime.of(2038, 1, 19, 3, 14, 8), LocalDateTime.of(2999, 12, 31, 23, 59, 59, 999000000),
				LocalDateTime.of(2024, 2, 29, 23, 59, 59) };
		for (LocalDateTime ldt : samples) {
			long expectedMillis = ldt.atZone(zone).toInstant().toEpochMilli();
			java.util.Date instant = DateUtil.asDate(ldt);
			assertEquals(expectedMillis, instant.getTime(), "asDate(LocalDateTime) " + ldt);
			assertEquals(ldt, DateUtil.asLocalDateTime(instant), "asLocalDateTime " + ldt);
			assertEquals(ldt.toLocalDate(), DateUtil.asLocalDate(instant), "asLocalDate " + ldt);
			assertEquals(ldt.toLocalTime(), DateUtil.asLocalTime(instant), "asLocalTime " + ldt);
			assertEquals(ldt.toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli(),
					DateUtil.asDate(ldt.toLocalDate()).getTime(), "asDate(LocalDate) " + ldt);
			assertEquals(Timestamp.valueOf(ldt), DateUtil.getTimestamp(ldt), "getTimestamp(LocalDateTime) " + ldt);
		}
		// between / 周数
		assertEquals(1L, DateUtil.between("2026-01-15", "2026-01-16", TimeUnit.DAYS));
		assertEquals(-2L, DateUtil.between("2026-01-15", "2026-01-13", TimeUnit.DAYS));
		assertEquals(25L, DateUtil.between("2026-01-15 00:00:00", "2026-01-16 01:00:00", TimeUnit.HOURS));
		assertEquals(1L, DateUtil.between("2026-01-15", "2026-02-10", TimeUnit.MONTHS));
		java.util.Date sample = DateUtil.parseString("2026-01-15");
		assertEquals(sample.toInstant().atZone(zone).toLocalDate().get(WeekFields.of(DayOfWeek.MONDAY, 1).weekOfYear()),
				DateUtil.getWeekOfYear(sample), "周数");
	}

	/** 1901 年前:字符串解析与格式化(同为遗留模型)往返一致 */
	@Test
	public void pre1900ParseFormatRoundTrip() {
		java.util.Date parsed = DateUtil.parseString("1900-12-31 12:00:00");
		assertEquals("1900-12-31 12:00:00", DateUtil.formatDate(parsed, "yyyy-MM-dd HH:mm:ss"));
		assertEquals(LocalDateTime.of(1900, 12, 31, 12, 0, 0), DateUtil.asLocalDateTime(parsed));
		assertEquals(parsed.getTime(), DateUtil.asDate(DateUtil.asLocalDateTime(parsed)).getTime(), "瞬时往返不变");
	}

	/**
	 * update 2026-12-25 DST时区语义锁定(America/New_York):
	 * 间隙时刻(春拨02:30不存在)遗留日历与java.time一致前移;重叠时刻(秋拨01:30出现两次)
	 * 遗留日历取后一偏移(EST -05:00),与java.sql.Timestamp.valueOf/SDF同口径——
	 * 注意这与java.time atZone取前一偏移(EDT -04:00)差1小时,属遗留模型的有意选择。
	 */
	@Test
	public void dstGapAndOverlapFollowLegacyCalendarModel() {
		String old = System.getProperty("sqltoy.default_zone");
		TimeZone oldTz = TimeZone.getDefault();
		System.setProperty("sqltoy.default_zone", "America/New_York");
		// java.sql.valueOf按JVM默认时区编码,须与框架时区一致才能与asDate同口径比对
		TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"));
		try {
			ZoneId ny = ZoneId.of("America/New_York");
			// 间隙:两模型均前移到03:30 EDT
			LocalDateTime gap = LocalDateTime.of(2024, 3, 10, 2, 30);
			assertEquals(gap.atZone(ny).toInstant().toEpochMilli(), DateUtil.asDate(gap).getTime(),
					"DST间隙时刻与java.time一致");
			assertEquals(Timestamp.valueOf(gap).getTime(), DateUtil.asDate(gap).getTime(),
					"DST间隙时刻与java.sql.valueOf一致");
			// 重叠:遗留取后一偏移EST(-05:00),java.time取前一偏移EDT(-04:00)
			LocalDateTime overlap = LocalDateTime.of(2024, 11, 3, 1, 30);
			long legacyMillis = ZonedDateTime.of(overlap, ZoneOffset.ofHours(-5)).toInstant().toEpochMilli();
			assertEquals(legacyMillis, DateUtil.asDate(overlap).getTime(), "DST重叠时刻取后一偏移(EST)");
			assertEquals(legacyMillis, Timestamp.valueOf(overlap).getTime(), "DST重叠时刻与java.sql.valueOf同口径");
			assertEquals(overlap, DateUtil.asLocalDateTime(DateUtil.asDate(overlap)), "重叠时刻墙钟往返不变");
			assertEquals(legacyMillis - 3600000L, overlap.atZone(ny).toInstant().toEpochMilli(),
					"java.time取前一偏移(EDT),瞬时比遗留模型早1小时(固化差异认知)");
		} finally {
			TimeZone.setDefault(oldTz);
			if (old == null) {
				System.clearProperty("sqltoy.default_zone");
			} else {
				System.setProperty("sqltoy.default_zone", old);
			}
		}
	}

	/**
	 * update 2026-12-25 1901年前映射到ZonedDateTime/OffsetDateTime目标须保留瞬时:
	 * 原asLocalDateTime(遗留墙钟).atZone(java.time规则)会按LMT重解释偏移5分43秒(343秒),
	 * 收口为convertDateObject/asDate转瞬时后toInstant().atZone保留瞬时。
	 */
	@Test
	public void pre1900JavaTimeTargetsKeepInstant() throws Exception {
		java.util.Date instant = DateUtil.asDate(PRE_1900);
		// util.Date(遗留瞬时) → ZonedDateTime/OffsetDateTime
		Object zoned = BeanUtil.convertType(instant, Types.TIMESTAMP_WITH_TIMEZONE, DataType.zonedDateTimeType,
				"java.time.ZonedDateTime");
		assertEquals(instant.getTime(), ((ZonedDateTime) zoned).toInstant().toEpochMilli(),
				"util.Date->ZonedDateTime 保留瞬时");
		Object offset = BeanUtil.convertType(instant, Types.TIMESTAMP_WITH_TIMEZONE, DataType.offsetDateTimeType,
				"java.time.OffsetDateTime");
		assertEquals(instant.getTime(), ((OffsetDateTime) offset).toInstant().toEpochMilli(),
				"util.Date->OffsetDateTime 保留瞬时");
		// Timestamp(墙钟容器) → ZonedDateTime:经convertDateObject归一后瞬时与asDate一致
		Object zonedFromTs = BeanUtil.convertType(Timestamp.valueOf(PRE_1900), Types.TIMESTAMP_WITH_TIMEZONE,
				DataType.zonedDateTimeType, "java.time.ZonedDateTime");
		assertEquals(instant.getTime(), ((ZonedDateTime) zonedFromTs).toInstant().toEpochMilli(),
				"Timestamp->ZonedDateTime 保留瞬时");
		// LocalDateTime(纯墙钟输入) → ZonedDateTime/OffsetDateTime:经asDate遗留模型转瞬时
		Object zonedFromLdt = BeanUtil.convertType(PRE_1900, Types.TIMESTAMP_WITH_TIMEZONE, DataType.zonedDateTimeType,
				"java.time.ZonedDateTime");
		assertEquals(instant.getTime(), ((ZonedDateTime) zonedFromLdt).toInstant().toEpochMilli(),
				"LocalDateTime->ZonedDateTime 经遗留模型保留瞬时");
		Object offsetFromLdt = BeanUtil.convertType(PRE_1900, Types.TIMESTAMP_WITH_TIMEZONE,
				DataType.offsetDateTimeType, "java.time.OffsetDateTime");
		assertEquals(instant.getTime(), ((OffsetDateTime) offsetFromLdt).toInstant().toEpochMilli(),
				"LocalDateTime->OffsetDateTime 经遗留模型保留瞬时");
		// 现代日期零变化:与java.time atZone结果一致
		LocalDateTime modern = LocalDateTime.of(2026, 12, 25, 10, 30, 45);
		Object modernZoned = BeanUtil.convertType(modern, Types.TIMESTAMP_WITH_TIMEZONE, DataType.zonedDateTimeType,
				"java.time.ZonedDateTime");
		assertEquals(modern.atZone(SqlToyConstants.getZoneId()).toInstant().toEpochMilli(),
				((ZonedDateTime) modernZoned).toInstant().toEpochMilli(), "现代日期与java.time一致");
	}

	/**
	 * update 2026-12-25 亚毫秒精度保留:LocalDateTime带微秒/纳秒映射到ZonedDateTime/OffsetDateTime
	 * 不得截断到毫秒(经asInstant挂回原纳秒);现代日期与java.time atZone逐纳秒一致,
	 * 1901年前瞬时按遗留日历口径且纳秒保留。
	 */
	@Test
	public void localDateTimeToJavaTimeTargetsKeepNanos() throws Exception {
		LocalDateTime modern = LocalDateTime.of(2026, 12, 25, 10, 30, 45, 123456789);
		ZoneId zone = SqlToyConstants.getZoneId();
		// asInstant 本体:现代逐纳秒一致、null容错
		assertEquals(modern.atZone(zone).toInstant(), DateUtil.asInstant(modern), "asInstant现代逐纳秒一致");
		assertEquals(null, DateUtil.asInstant(null), "asInstant null容错");
		// ZonedDateTime/OffsetDateTime 目标纳秒保留
		Object z = BeanUtil.convertType(modern, Types.TIMESTAMP_WITH_TIMEZONE, DataType.zonedDateTimeType,
				"java.time.ZonedDateTime");
		assertEquals(123456789, ((ZonedDateTime) z).getNano(), "ZonedDateTime保留纳秒");
		assertEquals(modern.atZone(zone).toInstant(), ((ZonedDateTime) z).toInstant(), "ZonedDateTime瞬时逐纳秒一致");
		Object o = BeanUtil.convertType(modern, Types.TIMESTAMP_WITH_TIMEZONE, DataType.offsetDateTimeType,
				"java.time.OffsetDateTime");
		assertEquals(123456789, ((OffsetDateTime) o).getNano(), "OffsetDateTime保留纳秒");
		assertEquals(modern.atZone(zone).toInstant(), ((OffsetDateTime) o).toInstant(), "OffsetDateTime瞬时逐纳秒一致");
		// 1901年前:遗留瞬时口径 + 纳秒保留
		LocalDateTime pre = PRE_1900.withNano(123456789);
		Object zPre = BeanUtil.convertType(pre, Types.TIMESTAMP_WITH_TIMEZONE, DataType.zonedDateTimeType,
				"java.time.ZonedDateTime");
		assertEquals(123456789, ((ZonedDateTime) zPre).getNano(), "1901年前ZonedDateTime保留纳秒");
		assertEquals(DateUtil.asDate(pre).getTime(), ((ZonedDateTime) zPre).toInstant().toEpochMilli(),
				"1901年前瞬时与遗留日历asDate毫秒口径一致");
	}
}
