package org.sagacity.sqltoy.dialect.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Date;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * TDengine 单条 save 主键(主时间戳)为空时自动填充当前时间的赋值逻辑(不依赖数据库)。
 */
public class TDengineDialectSaveAutoFillTest {

	private static final TDengineDialect DIALECT = new TDengineDialect();

	private static SqlToyContext context;

	@BeforeAll
	public static void init() {
		context = new SqlToyContext();
	}

	@Entity(tableName = "sqltoy_td_autofill_ts")
	public static class TimestampKeyEntity implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ts")
		private Timestamp ts;

		@Column(name = "name")
		private String name;

		public Timestamp getTs() {
			return ts;
		}

		public void setTs(Timestamp ts) {
			this.ts = ts;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(tableName = "sqltoy_td_autofill_date")
	public static class DateKeyEntity implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ts")
		private Date ts;

		@Column(name = "name")
		private String name;

		public Date getTs() {
			return ts;
		}

		public void setTs(Date ts) {
			this.ts = ts;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(tableName = "sqltoy_td_autofill_ldt")
	public static class LocalDateTimeKeyEntity implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ts")
		private LocalDateTime ts;

		@Column(name = "name")
		private String name;

		public LocalDateTime getTs() {
			return ts;
		}

		public void setTs(LocalDateTime ts) {
			this.ts = ts;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(tableName = "sqltoy_td_autofill_long")
	public static class LongKeyEntity implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ts")
		private Long ts;

		@Column(name = "name")
		private String name;

		public Long getTs() {
			return ts;
		}

		public void setTs(Long ts) {
			this.ts = ts;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(tableName = "sqltoy_td_autofill_composite")
	public static class CompositeKeyEntity implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ts")
		private Timestamp ts;

		@Id
		@Column(name = "DEVICE_ID")
		private String deviceId;

		@Column(name = "name")
		private String name;

		public Timestamp getTs() {
			return ts;
		}

		public void setTs(Timestamp ts) {
			this.ts = ts;
		}

		public String getDeviceId() {
			return deviceId;
		}

		public void setDeviceId(String deviceId) {
			this.deviceId = deviceId;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Test
	public void fillsEmptyTimestampKeyWithCurrentTime() {
		TimestampKeyEntity entity = new TimestampKeyEntity();
		long before = System.currentTimeMillis();
		assertTrue(DIALECT.fillEmptyPKWithCurrentTime(context, entity), "时间戳主键为空应自动填充");
		long after = System.currentTimeMillis();
		assertNotNull(entity.getTs(), "填充后主键不应为空");
		assertTrue(entity.getTs().getTime() >= before && entity.getTs().getTime() <= after, "填充值应为当前时间");
	}

	@Test
	public void fillsDateAndLocalDateTimeKeyWithTheirOwnType() {
		DateKeyEntity dateEntity = new DateKeyEntity();
		assertTrue(DIALECT.fillEmptyPKWithCurrentTime(context, dateEntity), "Date 主键为空应自动填充");
		// 按字段自身类型填充,不能把 Timestamp 塞进 Date 字段
		assertEquals(Date.class, dateEntity.getTs().getClass(), "Date 字段应填 java.util.Date");

		LocalDateTimeKeyEntity localEntity = new LocalDateTimeKeyEntity();
		assertTrue(DIALECT.fillEmptyPKWithCurrentTime(context, localEntity), "LocalDateTime 主键为空应自动填充");
		assertNotNull(localEntity.getTs(), "填充后主键不应为空");
	}

	@Test
	public void keepsExistingPrimaryKeyValue() {
		TimestampKeyEntity entity = new TimestampKeyEntity();
		Timestamp given = Timestamp.valueOf("2026-01-01 00:00:00");
		entity.setTs(given);
		assertFalse(DIALECT.fillEmptyPKWithCurrentTime(context, entity), "主键已有值不应覆盖");
		assertEquals(given, entity.getTs(), "原有主键值应保持不变");
	}

	@Test
	public void doesNotFillNonTimeKey() {
		LongKeyEntity entity = new LongKeyEntity();
		assertFalse(DIALECT.fillEmptyPKWithCurrentTime(context, entity), "非时间类型主键不自动填充");
		assertNull(entity.getTs(), "非时间类型主键应保持为空");
	}

	@Test
	public void doesNotFillCompositeKey() {
		CompositeKeyEntity entity = new CompositeKeyEntity();
		assertFalse(DIALECT.fillEmptyPKWithCurrentTime(context, entity), "联合主键不自动填充");
		assertNull(entity.getTs(), "联合主键应保持为空");
		assertNull(entity.getDeviceId(), "联合主键应保持为空");
	}
}
