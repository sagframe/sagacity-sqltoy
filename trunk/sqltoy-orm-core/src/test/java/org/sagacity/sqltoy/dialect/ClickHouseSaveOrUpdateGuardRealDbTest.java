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
 * ClickHouse 真实库守卫:saveOrUpdate 主键为空也不得回退为 save。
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
		assertTrue(ex.getMessage().contains("不支持 saveOrUpdate"), ex.getMessage());
		assertEquals(0L, rowCount(), "拒绝发生在回退 save 之前,不应写入数据");
	}
}
