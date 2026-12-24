package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.Serializable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Properties;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.support.RealDbProbeSupport;

import com.clickhouse.jdbc.ClickHouseDataSource;

/**
 * ClickHouse 真实库守卫:空主键 saveOrUpdate 不得写入空主键行。
 * 刻意设计(ClickHouseDialect 2026-12-19):不覆写 supportsSaveOrUpdate,空主键 saveOrUpdate
 * 回退 save 属历史行为保留,由 rejectEmptyPKOnSave 在 save 写入前拒绝(空主键守卫消息)。
 * 用 assign 主键、Nullable(UInt32) 的实体使这条 save 路径本身可执行，避免被驱动不支持
 * prepareStatement(sql, String[]) 的 identity 路径干扰。
 */
public class ClickHouseSaveOrUpdateGuardRealDbTest {

	private static final String TABLE = "sqltoy_ch_saveorupdate_guard";

	private static ClickHouseDataSource dataSource;

	private static String url;

	private static LightDao lightDao;

	private static boolean available = false;

	@Entity(tableName = TABLE)
	public static class ChProbe implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id(strategy = "assign")
		@Column(name = "ID")
		private Integer id;

		@Column(name = "NAME")
		private String name;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@BeforeAll
	public static void init() throws Exception {
		File cfg = new File("target/clickhouse-probe.properties");
		if (!cfg.exists()) {
			return;
		}
		Properties p = new Properties();
		try (InputStream in = new FileInputStream(cfg)) {
			p.load(in);
		}
		url = p.getProperty("url");
		if (!RealDbProbeSupport.isReachable(url)) {
			return;
		}
		Class.forName("com.clickhouse.jdbc.ClickHouseDriver");
		try (Connection conn = DriverManager.getConnection(url); Statement st = conn.createStatement()) {
			st.execute("drop table if exists " + TABLE);
			st.execute("create table " + TABLE + " (ID Nullable(UInt32), NAME String) "
					+ "engine = MergeTree() order by tuple()");
		}
		dataSource = new ClickHouseDataSource(url);
		SqlToyContext context = new SqlToyContext();
		context.setDefaultDataSource(dataSource);
		context.initialize();
		lightDao = new DefaultLightDaoImpl(context);
		available = true;
	}

	@AfterAll
	public static void destroy() throws Exception {
		if (!available) {
			return;
		}
		try (Connection conn = DriverManager.getConnection(url); Statement st = conn.createStatement()) {
			st.execute("drop table if exists " + TABLE);
		}
	}

	private static long rowCount() throws Exception {
		try (Connection conn = DriverManager.getConnection(url); Statement st = conn.createStatement();
				ResultSet rs = st.executeQuery("select count(*) from " + TABLE)) {
			rs.next();
			return rs.getLong(1);
		}
	}

	@Test
	public void emptyPrimaryKeySaveOrUpdateIsRejectedBeforeFallbackWrite() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "clickhouse probe not reachable, skipped");
		ChProbe probe = new ChProbe();
		probe.setName("guard-empty-pk");
		DataAccessException ex = assertThrows(DataAccessException.class, () -> lightDao.saveOrUpdate(probe));
		assertNotNull(ex.getMessage(), "应给出明确的拒绝原因");
		// update 2026-12-24 对齐刻意设计(ClickHouseDialect 2026-12-19:不覆写 supportsSaveOrUpdate,
		// 空主键 saveOrUpdate 回退 save 属历史行为保留,由 rejectEmptyPKOnSave 在 save 处拒绝):
		// 拒绝消息为空主键守卫文本(非"不支持 saveOrUpdate"),且拒绝发生在写入之前故无落库
		// jre8同步适配:上游6.0.22断言英文消息(309日志中译英),本线保持中文消息,断言对齐中文文案
		assertTrue(ex.getMessage().contains("主键为空"), ex.getMessage());
		assertTrue(ex.getMessage().contains("不会执行 save"), ex.getMessage());
		assertEquals(0L, rowCount(), "空主键守卫在写入前拒绝,不应写入数据");
	}
}
