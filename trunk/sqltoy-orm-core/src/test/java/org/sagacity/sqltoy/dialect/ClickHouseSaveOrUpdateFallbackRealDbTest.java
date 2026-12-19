package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import org.sagacity.sqltoy.SqlToyConstants;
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
 * ClickHouse 真实库:saveOrUpdate 主键为空时保持回退 save 的历史行为;主键策略产号后主键仍为空则拒绝执行 save
 * (ClickHouse 不校验主键约束,否则会静默写入空主键记录);主键非空仍拒绝。
 * 无生成器的实体用 Nullable(UInt32) 主键列,便于核对是否写入了空主键记录。
 */
public class ClickHouseSaveOrUpdateFallbackRealDbTest {

	private static final String TABLE = "sqltoy_ch_saveorupdate_fallback";

	private static final String GEN_TABLE = "sqltoy_ch_saveorupdate_fallback_gen";

	private static final String IDENTITY_TABLE = "sqltoy_ch_saveorupdate_fallback_identity";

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
	 * 配置了主键生成器的实体:回退 save 时由生成器产号。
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

	/**
	 * identity 策略的实体:ClickHouse 无自增列,驱动也不支持取回自增主键(实测)。
	 */
	@Entity(tableName = IDENTITY_TABLE)
	public static class ChIdentityProbe implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id(strategy = "identity")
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
			st.execute("drop table if exists " + IDENTITY_TABLE);
			st.execute("create table " + IDENTITY_TABLE + " (ID Int64, NAME String) engine = MergeTree() order by ID");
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
			st.execute("drop table if exists " + IDENTITY_TABLE);
		}
	}

	private static long count(String sql) throws Exception {
		try (Connection conn = DriverManager.getConnection(url); Statement st = conn.createStatement();
				ResultSet rs = st.executeQuery(sql)) {
			rs.next();
			return rs.getLong(1);
		}
	}

	private static long rowCount(String table) throws Exception {
		return count("select count(*) from " + table);
	}

	private static long countById(String table, long id) throws Exception {
		return count("select count(*) from " + table + " where ID = " + id);
	}

	private static long countNullId(String table) throws Exception {
		return count("select count(*) from " + table + " where ID is null");
	}

	/**
	 * 回退 save 属历史行为:主键为空时 saveOrUpdate 等价于 save,主键生成器产号后正常写入。
	 */
	@Test
	public void emptyPrimaryKeyWithIdGeneratorFallsBackToSave() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "clickhouse probe not reachable, skipped");
		ChGenProbe probe = new ChGenProbe();
		probe.setName("fallback-empty-pk-generator");
		Long result = lightDao.saveOrUpdate(probe);
		assertEquals(1L, result.longValue(), "空主键 saveOrUpdate 应回退为 save 并返回 1");
		assertNotNull(probe.getId(), "回退 save 应经生成器产生主键");
		assertEquals(1L, countById(GEN_TABLE, probe.getId()), "应以生成器产号写入 1 行");
	}

	/**
	 * 未配置主键生成器:产号后主键仍为空,回退 save 被拒绝,不再写入空主键记录。
	 */
	@Test
	public void emptyPrimaryKeyWithoutGeneratorIsRejected() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "clickhouse probe not reachable, skipped");
		ChProbe probe = new ChProbe();
		probe.setName("reject-empty-pk-assign");
		DataAccessException ex = assertThrows(DataAccessException.class, () -> lightDao.saveOrUpdate(probe));
		assertTrue(ex.getMessage().contains("was not assigned by any primary key strategy"), ex.getMessage());
		assertEquals(0L, countNullId(TABLE), "拒绝后不应写入空主键记录");
	}

	/**
	 * 显式 save 同样适用:主键为空且没有策略赋值时拒绝,不再写入空主键记录。
	 */
	@Test
	public void explicitSaveWithoutGeneratorIsRejected() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "clickhouse probe not reachable, skipped");
		ChProbe probe = new ChProbe();
		probe.setName("reject-explicit-save");
		DataAccessException ex = assertThrows(DataAccessException.class, () -> lightDao.save(probe));
		assertTrue(ex.getMessage().contains("save is not executed"), ex.getMessage());
		assertEquals(0L, countNullId(TABLE), "拒绝后不应写入空主键记录");
	}

	/**
	 * identity 策略:ClickHouse 无自增列,驱动也不支持取回自增主键,直接给出明确原因。
	 */
	@Test
	public void emptyPrimaryKeyWithIdentityStrategyIsRejected() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "clickhouse probe not reachable, skipped");
		ChIdentityProbe probe = new ChIdentityProbe();
		probe.setName("reject-empty-pk-identity");
		DataAccessException ex = assertThrows(DataAccessException.class, () -> lightDao.saveOrUpdate(probe));
		assertTrue(ex.getMessage().contains("does not support the identity primary key strategy"), ex.getMessage());
		assertNull(probe.getId(), "identity 在 ClickHouse 上不会取得主键");
		assertEquals(0L, rowCount(IDENTITY_TABLE), "拒绝后不应写入数据");
	}

	/**
	 * 主键非空时没有回退:ClickHouse 无 UPSERT,仍由方言拒绝且不写库。
	 */
	@Test
	public void nonEmptyPrimaryKeyIsStillRejected() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "clickhouse probe not reachable, skipped");
		ChProbe probe = new ChProbe();
		probe.setId(7);
		probe.setName("fallback-nonempty-pk");
		DataAccessException ex = assertThrows(DataAccessException.class, () -> lightDao.saveOrUpdate(probe));
		assertTrue(ex.getMessage().contains(SqlToyConstants.UN_SUPPORT_MESSAGE), ex.getMessage());
		assertEquals(0L, countById(TABLE, 7L), "主键非空不回退 save,不应写入数据");
	}
}
