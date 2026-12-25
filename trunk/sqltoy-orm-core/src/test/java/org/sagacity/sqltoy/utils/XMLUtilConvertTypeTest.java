package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Time;
import java.sql.Timestamp;

import org.junit.jupiter.api.Test;

/**
 * update 2026-12-25 XMLUtil.convertType 的 java.sql.Time 分支返回 sql.Time 墙钟容器
 * (原返回 util.Date,与同方法 java.sql.Date/Timestamp 分支不一致,声明 java.sql.Time 的
 * pivot 默认值下游强转 ClassCastException)。
 */
public class XMLUtilConvertTypeTest {

	@Test
	public void timeTypeReturnsSqlTime() {
		Object v = XMLUtil.convertType("08:30:45", "java.sql.time");
		assertTrue(v instanceof java.sql.Time,
				"java.sql.time应返回java.sql.Time,实际: " + (v == null ? "null" : v.getClass().getName()));
		assertEquals(Time.valueOf("08:30:45"), v);
		Object v2 = XMLUtil.convertType("08:30:45", "time");
		assertTrue(v2 instanceof java.sql.Time, "time别名应返回java.sql.Time");
		assertEquals(Time.valueOf("08:30:45"), v2);
	}

	@Test
	public void dateAndTimestampTypesConsistent() {
		assertTrue(XMLUtil.convertType("2026-12-25", "java.sql.date") instanceof java.sql.Date);
		assertTrue(XMLUtil.convertType("2026-12-25 08:30:45", "java.sql.timestamp") instanceof Timestamp);
	}

	@Test
	public void blankValueReturnsNull() {
		assertEquals(null, XMLUtil.convertType("", "java.sql.time"));
		assertEquals(null, XMLUtil.convertType(null, "java.sql.time"));
	}
}
