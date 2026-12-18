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

	private static final String GEN_TABLE = "sqltoy_ch_saveorupdate_guard_gen";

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

	/**
	 * 配置了主键生成器的实体:生成器产号发生在 save 路径内。
	 */
	@Entity(tableName = GEN_TABLE)
	public static class ChGenProbe implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id(generator = "org.sagacity.sqltoy.plugins.id.impl.SnowflakeIdGenerator")
		@Column(name = "ID")
		private Long id;

		@Column(name = "NAME")
		private String name;

		public Long getId() {
			return id;
		}

		public void setId(Long id) {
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
			st.execute("drop table if exists " + GEN_TABLE);
			st.execute("create table " + GEN_TABLE + " (ID Int64, NAME String) engine = MergeTree() order by ID");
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
			st.execute("drop table if exists " + GEN_TABLE);
		}
	}

	private static long rowCount(String table) throws Exception {
		try (Connection conn = DriverManager.getConnection(url); Statement st = conn.createStatement();
				ResultSet rs = st.executeQuery("select count(*) from " + table)) {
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
		assertEquals(0L, rowCount(TABLE), "拒绝发生在回退 save 之前,不应写入数据");
	}

	/**
	 * 守卫加入前,配置了主键生成器的实体经 saveOrUpdate 空主键回退 save 可以正常产号并插入,
	 * 是当时唯一真正可用的路径;不配生成器时同一回退会写入 NULL/0 主键,identity 策略则报驱动原文。
	 * ClickHouse 无 UPSERT,saveOrUpdate 语义不因是否配置生成器而改变:同样在回退 save 之前拒绝,
	 * 显式 save 仍受支持。
	 */
	@Test
	public void emptyPrimaryKeyWithIdGeneratorIsRejectedBeforeFallbackSave() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "clickhouse probe not reachable, skipped");
		ChGenProbe probe = new ChGenProbe();
		probe.setName("guard-empty-pk-generator");
		DataAccessException ex = assertThrows(DataAccessException.class, () -> lightDao.saveOrUpdate(probe));
		assertNotNull(ex.getMessage(), "应给出明确的拒绝原因");
		assertTrue(ex.getMessage().contains("不支持 saveOrUpdate"), ex.getMessage());
		// 分库解析(getSharding 的 wrapIdValue)先于守卫判断,实体此时已被生成器赋了主键,但不会写库
		assertEquals(0L, rowCount(GEN_TABLE), "拒绝发生在回退 save 之前,不应写入数据");
		// 显式 save 是受支持的写入方式:生成器产号后正常插入
		ChGenProbe saved = new ChGenProbe();
		saved.setName("guard-explicit-save");
		Object pk = lightDao.save(saved);
		assertNotNull(pk, "save 应经生成器产生主键");
		assertEquals(1L, rowCount(GEN_TABLE), "显式 save 应写入1行");
	}
}
