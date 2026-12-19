package org.sagacity.sqltoy.dialect.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.sql.Timestamp;
import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * IoTDB 单条 save 主键缺项处理的赋值与校验逻辑(不依赖数据库):时间为空自动填充当前时间,TAG 为空拒绝。
 */
public class IoTDBDialectSaveEmptyKeyTest {

	private static final IoTDBDialect DIALECT = new IoTDBDialect();

	private static SqlToyContext context;

	@BeforeAll
	public static void init() {
		context = new SqlToyContext();
	}

	@Entity(tableName = "sqltoy_iotdb_emptykey_unit")
	public static class TimeTagEntity implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "time")
		private Timestamp time;

		@Id
		@Column(name = "device_id")
		private String deviceId;

		@Id
		@Column(name = "region")
		private String region;

		@Column(name = "model")
		private String model;

		public TimeTagEntity() {
		}

		public TimeTagEntity(Timestamp time, String deviceId, String region, String model) {
			this.time = time;
			this.deviceId = deviceId;
			this.region = region;
			this.model = model;
		}

		public Timestamp getTime() {
			return time;
		}

		public void setTime(Timestamp time) {
			this.time = time;
		}

		public String getDeviceId() {
			return deviceId;
		}

		public void setDeviceId(String deviceId) {
			this.deviceId = deviceId;
		}

		public String getRegion() {
			return region;
		}

		public void setRegion(String region) {
			this.region = region;
		}

		public String getModel() {
			return model;
		}

		public void setModel(String model) {
			this.model = model;
		}
	}

	/**
	 * 时间字段不叫 time,靠 @Column(name = "time") 识别
	 */
	@Entity(tableName = "sqltoy_iotdb_emptykey_unit")
	public static class RenamedTimeEntity implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "time")
		private LocalDateTime eventTime;

		@Id
		@Column(name = "device_id")
		private String deviceId;

		@Column(name = "model")
		private String model;

		public RenamedTimeEntity() {
		}

		public RenamedTimeEntity(LocalDateTime eventTime, String deviceId, String model) {
			this.eventTime = eventTime;
			this.deviceId = deviceId;
			this.model = model;
		}

		public LocalDateTime getEventTime() {
			return eventTime;
		}

		public void setEventTime(LocalDateTime eventTime) {
			this.eventTime = eventTime;
		}

		public String getDeviceId() {
			return deviceId;
		}

		public void setDeviceId(String deviceId) {
			this.deviceId = deviceId;
		}

		public String getModel() {
			return model;
		}

		public void setModel(String model) {
			this.model = model;
		}
	}

	@Entity(tableName = "sqltoy_iotdb_emptykey_unit")
	public static class LongTimeEntity implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "time")
		private Long time;

		@Id
		@Column(name = "device_id")
		private String deviceId;

		@Column(name = "model")
		private String model;

		public LongTimeEntity() {
		}

		public LongTimeEntity(Long time, String deviceId, String model) {
			this.time = time;
			this.deviceId = deviceId;
			this.model = model;
		}

		public Long getTime() {
			return time;
		}

		public void setTime(Long time) {
			this.time = time;
		}

		public String getDeviceId() {
			return deviceId;
		}

		public void setDeviceId(String deviceId) {
			this.deviceId = deviceId;
		}

		public String getModel() {
			return model;
		}

		public void setModel(String model) {
			this.model = model;
		}
	}

	@Test
	public void fillsEmptyTimeWhenTagsPresent() {
		TimeTagEntity entity = new TimeTagEntity(null, "d1", "r1", "m");
		long before = System.currentTimeMillis();
		assertTrue(DIALECT.fillEmptyTimeAndValidateTags(context, entity), "时间为空且 TAG 齐全时应自动填充");
		long after = System.currentTimeMillis();
		assertNotNull(entity.getTime(), "填充后时间不应为空");
		assertTrue(entity.getTime().getTime() >= before && entity.getTime().getTime() <= after, "填充值应为当前时间");
		assertEquals("d1", entity.getDeviceId(), "TAG 列不应被改动");
		assertEquals("r1", entity.getRegion(), "TAG 列不应被改动");
	}

	@Test
	public void identifiesTimeColumnByColumnName() {
		RenamedTimeEntity entity = new RenamedTimeEntity(null, "d1", "m");
		assertTrue(DIALECT.fillEmptyTimeAndValidateTags(context, entity), "按列名 time 识别时间列并填充");
		assertNotNull(entity.getEventTime(), "填充后时间不应为空");
	}

	@Test
	public void keepsExistingValues() {
		Timestamp given = Timestamp.valueOf("2026-01-01 00:00:00");
		TimeTagEntity entity = new TimeTagEntity(given, "d1", "r1", "m");
		assertFalse(DIALECT.fillEmptyTimeAndValidateTags(context, entity), "主键齐全时不应有填充");
		assertEquals(given, entity.getTime(), "原有时间应保持不变");
	}

	@Test
	public void rejectsEmptyTagWithColumnName() {
		Timestamp ts = Timestamp.valueOf("2026-01-01 00:00:00");
		TimeTagEntity deviceNull = new TimeTagEntity(ts, null, "r1", "m");
		UnsupportedOperationException ex = assertThrows(UnsupportedOperationException.class,
				() -> DIALECT.fillEmptyTimeAndValidateTags(context, deviceNull));
		assertTrue(ex.getMessage().contains("TAG"), "应说明是 TAG 列为空:" + ex.getMessage());
		assertTrue(ex.getMessage().contains("device_id"), "应指出具体的 TAG 列:" + ex.getMessage());

		TimeTagEntity regionNull = new TimeTagEntity(ts, "d1", null, "m");
		UnsupportedOperationException ex2 = assertThrows(UnsupportedOperationException.class,
				() -> DIALECT.fillEmptyTimeAndValidateTags(context, regionNull));
		assertTrue(ex2.getMessage().contains("region"), "应指出具体的 TAG 列:" + ex2.getMessage());
	}

	@Test
	public void doesNotFillNonTimeType() {
		LongTimeEntity entity = new LongTimeEntity(null, "d1", "m");
		assertFalse(DIALECT.fillEmptyTimeAndValidateTags(context, entity), "非时间类型不自动填充");
		assertNull(entity.getTime(), "非时间类型应保持为空(交由数据库拒绝)");
	}
}
