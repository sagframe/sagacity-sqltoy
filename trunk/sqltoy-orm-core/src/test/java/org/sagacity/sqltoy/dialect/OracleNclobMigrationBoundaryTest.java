package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.Serializable;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Properties;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.dialect.impl.OracleDialect;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.TableMeta;
import org.sagacity.sqltoy.plugins.ddl.DDLUtils;
import org.sagacity.sqltoy.plugins.ddl.impl.OracleDDLGenerator;
import org.sagacity.sqltoy.utils.DataSourceUtils;

/**
 * update 2026-12-25 NCLOB族改型的存量列迁移边界实证(确认审查发现E)。
 * <p>
 * 背景:2026-12-23起 LONGNVARCHAR/NCLOB 族字段在Oracle的DDL由CLOB改NCLOB、DML由setString+裸nvl
 * 改to_nclob(?)+setNClob(三者口径自洽,新建表正常)。本探针验证:对旧版sqltoy DDL或手工建的
 * <b>存量CLOB列</b>,新DML报ORA-12704(字符集不匹配,与数据长度无关);旧式DML仅在列数据≤4000字符时
 * 可用(长数据行旧式本就报ORA-22835,属本窗口修复的原始缺陷)。回归边界=存量CLOB列的短数据行。
 * </p>
 * <p>
 * 连接配置从target/oracle-probe.properties读取(不入库),文件不存在或真库不可达时自动跳过。
 * </p>
 */
public class OracleNclobMigrationBoundaryTest {

	private static final String TABLE = "sqltoy_probe_nclob_mig";

	private static final int LONG_LEN = 40000;

	private static Connection conn;

	private static DBProfile profile;

	private static SqlToyContext context;

	private static final Dialect dialect = new OracleDialect();

	private static boolean available = false;

	/** 声明NCLOB映射:旧版DDL建CLOB列,新版DDL建NCLOB列、DML走to_nclob+setNClob */
	@Entity(tableName = TABLE)
	public static class NclobVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "CONFIG_SCRIPT", type = java.sql.Types.NCLOB)
		private String configScript;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getConfigScript() {
			return configScript;
		}

		public void setConfigScript(String configScript) {
			this.configScript = configScript;
		}

		public String getMemo() {
			return memo;
		}

		public void setMemo(String memo) {
			this.memo = memo;
		}
	}

	/** 声明LONGNVARCHAR映射:与NCLOB同族,旧版DDL同样建CLOB列 */
	@Entity(tableName = TABLE)
	public static class LongNVarcharVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "CONFIG_SCRIPT", type = java.sql.Types.LONGNVARCHAR)
		private String configScript;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getConfigScript() {
			return configScript;
		}

		public void setConfigScript(String configScript) {
			this.configScript = configScript;
		}

		public String getMemo() {
			return memo;
		}

		public void setMemo(String memo) {
			this.memo = memo;
		}
	}

	@BeforeAll
	public static void init() throws Exception {
		File cfg = new File("target/oracle-probe.properties");
		if (!cfg.exists()) {
			return;
		}
		Properties p = new Properties();
		try (InputStream in = new FileInputStream(cfg)) {
			p.load(in);
		}
		try {
			conn = DriverManager.getConnection(p.getProperty("url"), p.getProperty("username"), p.getProperty("password"));
		} catch (Exception e) {
			return;
		}
		profile = DataSourceUtils.getDBProfile(conn);
		context = new SqlToyContext();
		context.setConnectionFactory(new org.sagacity.sqltoy.integration.ConnectionFactory() {
			@Override
			public Connection getConnection(DataSource ds) {
				try {
					return ds.getConnection();
				} catch (Exception e) {
					throw new RuntimeException(e);
				}
			}

			@Override
			public void releaseConnection(Connection c, DataSource ds) {
				try {
					if (c != null) {
						c.close();
					}
				} catch (Exception e) {
					// ignore
				}
			}
		});
		available = true;
	}

	@AfterAll
	public static void destroy() throws Exception {
		if (conn != null) {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table " + TABLE);
			} catch (Exception e) {
				// ignore
			}
			conn.close();
		}
	}

	/**
	 * 新版DDL口径:LONGNVARCHAR/NCLOB族在Oracle生成NCLOB列(改型事实确认)
	 */
	@Test
	public void newDdlCreatesNclobColumn() throws Exception {
		for (Class<?> vo : new Class<?>[] { NclobVO.class, LongNVarcharVO.class }) {
			EntityMeta entityMeta = new SqlToyContext().getEntityMeta(vo);
			TableMeta tableMeta = DDLUtils.wrapTableMeta(entityMeta, DataSourceUtils.DBType.ORACLE);
			String ddl = new OracleDDLGenerator().createTableSql(tableMeta, null, null, DataSourceUtils.DBType.ORACLE);
			assertTrue(ddl.contains("CONFIG_SCRIPT NCLOB"), vo.getSimpleName() + ": " + ddl);
		}
	}

	/**
	 * 旧式DML(setString+裸nvl,即2026-12-23前的sqltoy形态)在存量CLOB列上原本可用的范围:
	 * 列中已有数据≤4000字符时,null保留原值、非null短文本赋值均成功。
	 * 注意:列数据>4000字符时旧式本就报ORA-22835(nvl把CLOB列值转VARCHAR2,null参数同样报,真库实证)——
	 * 那是本窗口绑定切换修复的原始缺陷。故回归边界是:存量CLOB列的短数据行原本可用,新代码对其报ORA-12704;
	 * 长数据行新旧均失败(旧ORA-22835/新ORA-12704),不构成回归。
	 */
	@Test
	public void oldStyleDmlWorksOnLegacyClobColumn() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateTable("CLOB");
		seedRow(1, 100);
		// null弹性保留(旧式setNull(VARCHAR)+裸nvl,列数据≤4000字符)
		try (PreparedStatement pst = conn
				.prepareStatement("update " + TABLE + " set config_script=nvl(?,config_script),memo=? where id=?")) {
			pst.setNull(1, java.sql.Types.VARCHAR);
			pst.setString(2, "old-null");
			pst.setInt(3, 1);
			assertEquals(1, pst.executeUpdate());
		}
		assertRow(1, 100, "old-null");
		// 非null短文本赋值(旧式setString,≤4000字节在旧式下可用)
		String shortVal = repeat('短', 100);
		try (PreparedStatement pst = conn
				.prepareStatement("update " + TABLE + " set config_script=nvl(?,config_script),memo=? where id=?")) {
			pst.setString(1, shortVal);
			pst.setString(2, "old-val");
			pst.setInt(3, 1);
			assertEquals(1, pst.executeUpdate());
		}
		assertRow(1, shortVal.length(), "old-val");
		assertEquals(shortVal, readConfigScript(1));
	}

	/**
	 * 新DML(to_nclob+setNClob)对存量CLOB列:update弹性修改报ORA-12704(字符集不匹配),
	 * NCLOB与LONGNVARCHAR两种声明均回归——确认审查发现E
	 */
	@Test
	public void newUpdateOnLegacyClobColumnRegresses() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		NclobVO nclobVo = new NclobVO();
		nclobVo.setId(1);
		nclobVo.setMemo("mig1");
		recreateTable("CLOB");
		seedRow(1, LONG_LEN);
		expectOra12704(() -> dialect.update(context, nclobVo, null, false, null, null, conn, profile, null),
				"NCLOB映射update存量CLOB列");

		LongNVarcharVO longVo = new LongNVarcharVO();
		longVo.setId(1);
		longVo.setMemo("mig2");
		recreateTable("CLOB");
		seedRow(1, LONG_LEN);
		expectOra12704(() -> dialect.update(context, longVo, null, false, null, null, conn, profile, null),
				"LONGNVARCHAR映射update存量CLOB列");

		// 短文本赋值同样回归(证明非仅长值问题:to_nclob的NCLOB与CLOB列字符集不匹配,与长度无关)
		recreateTable("CLOB");
		seedRow(1, 100);
		NclobVO shortVo = new NclobVO();
		shortVo.setId(1);
		shortVo.setConfigScript(repeat('短', 100));
		expectOra12704(() -> dialect.update(context, shortVo, null, false, null, null, conn, profile, null),
				"NCLOB映射短值赋值存量CLOB列");
	}

	/**
	 * 新DML对存量CLOB列:saveOrUpdate(merge into)同样报ORA-12704
	 */
	@Test
	public void newSaveOrUpdateOnLegacyClobColumnRegresses() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateTable("CLOB");
		seedRow(1, LONG_LEN);
		NclobVO vo = new NclobVO();
		vo.setId(1);
		vo.setMemo("mig3");
		expectOra12704(() -> dialect.saveOrUpdate(context, vo, null, conn, profile, null, null),
				"NCLOB映射saveOrUpdate存量CLOB列");
	}

	/**
	 * 对照组:列迁移为NCLOB后(或新版DDL新建表),新DML完全正常——null保留长原值、非null长文本赋值
	 */
	@Test
	public void newDmlWorksAfterColumnMigratedToNclob() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateTable("NCLOB");
		seedRow(1, LONG_LEN);
		NclobVO vo = new NclobVO();
		vo.setId(1);
		vo.setMemo("new-null");
		assertEquals(Long.valueOf(1), dialect.update(context, vo, null, false, null, null, conn, profile, null));
		assertRow(1, LONG_LEN, "new-null");

		String zh = repeat('中', 20000);
		vo.setConfigScript(zh);
		assertEquals(Long.valueOf(1), dialect.update(context, vo, null, false, null, null, conn, profile, null));
		assertRow(1, zh.length(), "new-null");
		assertEquals(zh, readConfigScript(1));
	}

	private interface SqlAction {
		void run() throws Exception;
	}

	private static void expectOra12704(SqlAction action, String scene) throws Exception {
		try {
			action.run();
			fail(scene + ": 预期ORA-12704但执行成功(存量CLOB列未回归,发现E不成立)");
		} catch (Throwable e) {
			Throwable t = e;
			boolean found = false;
			while (t != null) {
				if (t.getMessage() != null && t.getMessage().contains("12704")) {
					found = true;
					break;
				}
				t = t.getCause();
			}
			assertTrue(found, scene + ": 预期ORA-12704,实际: " + e);
		}
	}

	private static void recreateTable(String lobType) throws Exception {
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE);
			} catch (Exception e) {
				// ignore
			}
			st.execute("create table " + TABLE + " (id number(10) primary key, config_script " + lobType
					+ ", memo varchar2(100))");
		}
	}

	private static void seedRow(int id, int len) throws Exception {
		try (PreparedStatement pst = conn.prepareStatement("delete from " + TABLE + " where id=?")) {
			pst.setInt(1, id);
			pst.executeUpdate();
		}
		try (PreparedStatement pst = conn.prepareStatement("insert into " + TABLE + " values(?,?,?)")) {
			pst.setInt(1, id);
			Clob clob = conn.createClob();
			clob.setString(1, repeat('x', len));
			pst.setClob(2, clob);
			pst.setString(3, "seed");
			pst.executeUpdate();
		}
	}

	private static String readConfigScript(int id) throws Exception {
		try (PreparedStatement pst = conn.prepareStatement("select config_script from " + TABLE + " where id=?")) {
			pst.setInt(1, id);
			try (ResultSet rs = pst.executeQuery()) {
				rs.next();
				return rs.getString(1);
			}
		}
	}

	private static void assertRow(int id, int expectedLen, String expectedMemo) throws Exception {
		try (PreparedStatement pst = conn
				.prepareStatement("select config_script, memo from " + TABLE + " where id=?")) {
			pst.setInt(1, id);
			try (ResultSet rs = pst.executeQuery()) {
				assertTrue(rs.next(), "row " + id + " absent");
				String script = rs.getString(1);
				assertEquals(expectedLen, script == null ? -1 : script.length(), "config_script length of row " + id);
				assertEquals(expectedMemo, rs.getString(2), "memo of row " + id);
			}
		}
	}

	private static String repeat(char ch, int len) {
		char[] chars = new char[len];
		java.util.Arrays.fill(chars, ch);
		return new String(chars);
	}
}
