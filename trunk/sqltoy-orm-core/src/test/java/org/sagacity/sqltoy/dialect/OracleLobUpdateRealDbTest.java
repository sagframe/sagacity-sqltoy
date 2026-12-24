package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.Serializable;
import java.lang.reflect.Method;
import java.sql.Clob;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.callback.UpdateRowHandler;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.FieldMeta;
import org.sagacity.sqltoy.config.model.PKStrategy;
import org.sagacity.sqltoy.dialect.impl.OracleDialect;
import org.sagacity.sqltoy.dialect.utils.DialectUtils;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.TableMeta;
import org.sagacity.sqltoy.plugins.IUnifyFieldsHandler;
import org.sagacity.sqltoy.plugins.ddl.DDLUtils;
import org.sagacity.sqltoy.plugins.ddl.impl.OracleDDLGenerator;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.NativeTypeUtils;

/**
 * Oracle CLOB列 + VARCHAR映射(quickvo按源库元数据生成 @Column(type=VARCHAR, nativeType=LONGTEXT))
 * 的弹性修改截断缺陷回归: 列中已有数据>4000字符时 nvl(?,列) 报 ORA-22835(Oracle把CLOB列值转VARCHAR2,
 * 非null参数同样报; update/updateAll 与 saveOrUpdate(merge into) 均受影响)。
 * 修复形态: 绑定阶段按字段元数据将文本LOB标量映射切CLOB/NCLOB。CLOB绑定下update/merge裸?即可,
 * 无需to_clob; NCLOB在Oracle23ai的NULL参数裸?仍报ORA-12704,保留to_nclob(?)。二进制LOB切BLOB后
 * 同样使用裸?(不使用to_blob)。
 * 连接配置从target/oracle-probe.properties读取(不入库,避免凭据进入仓库),
 * 文件不存在时真库用例自动跳过(SQL形态用例不依赖真库)。
 */
public class OracleLobUpdateRealDbTest {

	private static final String TABLE = "sqltoy_probe_lob";

	/** 超过Oracle VARCHAR2 SQL上限(4000字节)的已有数据长度 */
	private static final int LONG_LEN = 40000;

	private static Connection conn;

	private static DBProfile profile;

	private static SqlToyContext context;

	private static final Dialect dialect = new OracleDialect();

	private static boolean available = false;

	/** quickvo按源库元数据生成: jdbcType=VARCHAR + nativeType=LONGTEXT,Oracle实际列为CLOB */
	@Entity(tableName = TABLE)
	public static class LongTextAsVarcharVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "CONFIG_SCRIPT", type = java.sql.Types.VARCHAR, nativeType = "LONGTEXT")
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

	/** 按Oracle列实际类型映射: jdbcType=CLOB(既有正常路径,不应被改动) */
	@Entity(tableName = TABLE)
	public static class LongTextAsClobVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "CONFIG_SCRIPT", type = java.sql.Types.CLOB)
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

	/** NCLOB列 + VARCHAR映射(nativeType=NCLOB):须走to_nclob,不能按普通文本处理 */
	@Entity(tableName = TABLE)
	public static class NclobAsVarcharVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "CONFIG_SCRIPT", type = java.sql.Types.VARCHAR, nativeType = "NCLOB")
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

	/** NCLOB列 + NCLOB映射:原nvl(?,列)+setNull(NCLOB)/setNClob仍报ORA-12704,同样须to_nclob */
	@Entity(tableName = TABLE)
	public static class NclobAsNclobVO implements Serializable {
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

	/** BLOB列 + VARBINARY映射(nativeType=LONGBLOB):Oracle绑定类型切BLOB(setBlob),SQL保持裸? */
	@Entity(tableName = TABLE)
	public static class BinaryAsVarbinaryVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "CONFIG_SCRIPT", type = java.sql.Types.VARBINARY, nativeType = "LONGBLOB")
		private byte[] configScript;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public byte[] getConfigScript() {
			return configScript;
		}

		public void setConfigScript(byte[] configScript) {
			this.configScript = configScript;
		}

		public String getMemo() {
			return memo;
		}

		public void setMemo(String memo) {
			this.memo = memo;
		}
	}

	/** 无显式type的byte[]字段(EntityManager映射Types.BINARY):Oracle绑定类型同样切BLOB */
	@Entity(tableName = TABLE)
	public static class BinaryDefaultVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "CONFIG_SCRIPT")
		private byte[] configScript;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public byte[] getConfigScript() {
			return configScript;
		}

		public void setConfigScript(byte[] configScript) {
			this.configScript = configScript;
		}

		public String getMemo() {
			return memo;
		}

		public void setMemo(String memo) {
			this.memo = memo;
		}
	}

	/** BLOB列 + BLOB映射:走setBlob/setNull(BLOB)原本正常,SQL保持裸?不变 */
	@Entity(tableName = TABLE)
	public static class BinaryAsBlobVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "CONFIG_SCRIPT", type = java.sql.Types.BLOB, nativeType = "LONGBLOB")
		private byte[] configScript;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public byte[] getConfigScript() {
			return configScript;
		}

		public void setConfigScript(byte[] configScript) {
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
			Class.forName("oracle.jdbc.driver.OracleDriver");
			conn = DriverManager
					.getConnection(p.getProperty("url"), p.getProperty("username"), p.getProperty("password"));
		} catch (Exception e) {
			org.junit.jupiter.api.Assumptions.abort("oracle not reachable, skipped: " + e.getMessage());
		}
		recreateTable();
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
				st.execute("drop table " + TABLE + " purge");
			} catch (Exception e) {
				// ignore
			}
			conn.close();
		}
	}

	/**
	 * 不依赖真库:Oracle CLOB列不论VARCHAR映射还是CLOB映射,update均使用裸?;
	 * 绑定阶段负责切为CLOB(setClob),无需to_clob
	 */
	@Test
	public void updateSqlKeepsBareParamForVarcharMappedTextLob() throws Exception {
		for (int dbType : new int[] { DataSourceUtils.DBType.ORACLE, DataSourceUtils.DBType.ORACLE11 }) {
			DBProfile oracle = new DBProfile("jdbc:oracle:thin:@//localhost:1521/FREEPDB1", "oracle", dbType, "Oracle",
					19, null, null, false);
			String varcharMapped = updateSql(LongTextAsVarcharVO.class, oracle);
			assertTrue(varcharMapped.contains("CONFIG_SCRIPT=nvl(?,CONFIG_SCRIPT)"), varcharMapped);
			assertTrue(varcharMapped.contains("MEMO=nvl(?,MEMO)"), varcharMapped);
			String clobMapped = updateSql(LongTextAsClobVO.class, oracle);
			assertTrue(clobMapped.contains("CONFIG_SCRIPT=nvl(?,CONFIG_SCRIPT)"), clobMapped);
		}
	}

	/**
	 * 不依赖真库:Oracle CLOB列saveOrUpdate(merge into) using select使用裸?,无需to_clob
	 */
	@Test
	public void mergeSqlKeepsBareParamForVarcharMappedTextLob() throws Exception {
		DBProfile oracle = new DBProfile("jdbc:oracle:thin:@//localhost:1521/FREEPDB1", "oracle",
				DataSourceUtils.DBType.ORACLE, "Oracle", 19, null, null, false);
		String varcharMapped = mergeSql(LongTextAsVarcharVO.class, oracle);
		assertTrue(varcharMapped.contains("? as CONFIG_SCRIPT"), varcharMapped);
		assertTrue(varcharMapped.contains("? as MEMO"), varcharMapped);
		String clobMapped = mergeSql(LongTextAsClobVO.class, oracle);
		assertTrue(clobMapped.contains("? as CONFIG_SCRIPT"), clobMapped);
	}

	/**
	 * 实体映射生成DDL(DDLUtils.wrapTableMeta+OracleDDLGenerator)并在Oracle真库建表执行:
	 * VARCHAR+LONGTEXT 映射生成CONFIG_SCRIPT CLOB列,建表后sqltoy弹性修改可用
	 */
	@Test
	public void generatedDdlCreatesUsableLobColumn() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		EntityMeta entityMeta = new SqlToyContext().getEntityMeta(LongTextAsVarcharVO.class);
		TableMeta tableMeta = DDLUtils.wrapTableMeta(entityMeta, DataSourceUtils.DBType.ORACLE);
		String ddl = new OracleDDLGenerator().createTableSql(tableMeta, null, null, DataSourceUtils.DBType.ORACLE);
		assertTrue(ddl.contains("CONFIG_SCRIPT CLOB"), ddl);
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE + " purge");
			} catch (Exception e) {
				// ignore
			}
		}
		for (String statement : DDLUtils.splitTopLevelStatements(ddl)) {
			try (Statement st = conn.createStatement()) {
				st.execute(statement);
			}
		}
		seedRow(1, LONG_LEN);
		LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
		vo.setId(1);
		vo.setMemo("ddl1");
		assertEquals(Long.valueOf(1), dialect.update(context, vo, null, false, null, null, conn, profile, null));
		assertRow(1, LONG_LEN, "ddl1");
	}

	/**
	 * 判定边界(NativeTypeUtils.isTextLob): jdbcType为CLOB族或nativeType基础名为文本LOB族;
	 * 普通字符串/数值/json等不受影响
	 */
	@Test
	public void textLobPredicate() {
		for (String nativeType : new String[] { "LONGTEXT", "text", "Text(2147483647)", "CLOB", "nclob",
				"longvarchar", "mediumtext", "tinytext" }) {
			assertTrue(NativeTypeUtils.isTextLob(nativeType, java.sql.Types.VARCHAR), nativeType);
		}
		for (int jdbcType : new int[] { java.sql.Types.CLOB, java.sql.Types.NCLOB, java.sql.Types.LONGVARCHAR,
				java.sql.Types.LONGNVARCHAR }) {
			assertTrue(NativeTypeUtils.isTextLob(null, jdbcType), "jdbcType=" + jdbcType);
		}
		for (String nativeType : new String[] { null, "", "varchar2(100)", "VARCHAR", "nvarchar2(200)", "json", "jsonb",
				"blob", "number(10,2)" }) {
			assertFalse(NativeTypeUtils.isTextLob(nativeType, java.sql.Types.VARCHAR), String.valueOf(nativeType));
		}
		for (String nativeType : new String[] { "NCLOB", "nclob(100)", "longnvarchar" }) {
			assertTrue(NativeTypeUtils.isNationalTextLob(nativeType, java.sql.Types.VARCHAR), nativeType);
		}
		for (int jdbcType : new int[] { java.sql.Types.NCLOB, java.sql.Types.LONGNVARCHAR }) {
			assertTrue(NativeTypeUtils.isNationalTextLob(null, jdbcType), "jdbcType=" + jdbcType);
		}
		for (String nativeType : new String[] { null, "", "CLOB", "longtext", "text", "varchar2(100)" }) {
			assertFalse(NativeTypeUtils.isNationalTextLob(nativeType, java.sql.Types.VARCHAR),
					String.valueOf(nativeType));
		}
		// Oracle 11g绑定兼容:文本LOB的标量映射切CLOB/NCLOB;普通VARCHAR与原生CLOB/NCLOB映射不变
		assertEquals(Integer.valueOf(java.sql.Types.CLOB),
				NativeTypeUtils.getTextLobBindType("LONGTEXT", java.sql.Types.VARCHAR));
		assertEquals(Integer.valueOf(java.sql.Types.CLOB),
				NativeTypeUtils.getTextLobBindType(null, java.sql.Types.LONGVARCHAR));
		assertEquals(Integer.valueOf(java.sql.Types.NCLOB),
				NativeTypeUtils.getTextLobBindType("NCLOB", java.sql.Types.VARCHAR));
		assertEquals(Integer.valueOf(java.sql.Types.NCLOB),
				NativeTypeUtils.getTextLobBindType(null, java.sql.Types.NCLOB));
		assertEquals(Integer.valueOf(java.sql.Types.VARCHAR),
				NativeTypeUtils.getTextLobBindType("varchar2(100)", java.sql.Types.VARCHAR));
	}

	/**
	 * 字段为null的弹性修改: 列中长文本原值保留,其余字段正常更新(VARCHAR映射生效;CLOB映射为既有路径回归)
	 */
	@Test
	public void updateKeepsLongTextWhenFieldIsNull() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateTable();
		seedRow(1, LONG_LEN);
		LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
		vo.setId(1);
		vo.setMemo("u1");
		assertEquals(Long.valueOf(1), dialect.update(context, vo, null, false, null, null, conn, profile, null));
		assertRow(1, LONG_LEN, "u1");

		recreateTable();
		seedRow(2, LONG_LEN);
		LongTextAsClobVO clobVo = new LongTextAsClobVO();
		clobVo.setId(2);
		clobVo.setMemo("u2");
		assertEquals(Long.valueOf(1), dialect.update(context, clobVo, null, false, null, null, conn, profile, null));
		assertRow(2, LONG_LEN, "u2");
	}

	/**
	 * 字段有值的修改: 长文本正确写入(VARCHAR映射用中文5000字符;CLOB映射用20000字符),null普通字段保持原值
	 */
	@Test
	public void updateAssignsTextWhenFieldHasValue() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateTable();
		seedRow(1, LONG_LEN);
		String zh = repeat('中', 5000);
		LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
		vo.setId(1);
		vo.setConfigScript(zh);
		assertEquals(Long.valueOf(1), dialect.update(context, vo, null, false, null, null, conn, profile, null));
		assertRow(1, zh.length(), "seed");
		assertEquals(zh, readConfigScript(1));

		recreateTable();
		seedRow(2, LONG_LEN);
		String zhLong = repeat('中', 20000);
		LongTextAsClobVO clobVo = new LongTextAsClobVO();
		clobVo.setId(2);
		clobVo.setConfigScript(zhLong);
		assertEquals(Long.valueOf(1), dialect.update(context, clobVo, null, false, null, null, conn, profile, null));
		assertRow(2, zhLong.length(), "seed");
		assertEquals(zhLong, readConfigScript(2));
	}

	/**
	 * 批量弹性修改(updateAll): 多行长文本均原值保留
	 */
	@Test
	public void updateAllKeepsLongTextWhenFieldIsNull() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateTable();
		seedRow(1, LONG_LEN);
		seedRow(2, LONG_LEN);
		List<LongTextAsVarcharVO> list = new ArrayList<LongTextAsVarcharVO>();
		LongTextAsVarcharVO a = new LongTextAsVarcharVO();
		a.setId(1);
		a.setMemo("b1");
		LongTextAsVarcharVO b = new LongTextAsVarcharVO();
		b.setId(2);
		b.setMemo("b2");
		list.add(a);
		list.add(b);
		assertEquals(Long.valueOf(2),
				dialect.updateAll(context, list, 200, null, null, null, conn, profile, null, null));
		assertRow(1, LONG_LEN, "b1");
		assertRow(2, LONG_LEN, "b2");
	}

	/**
	 * saveOrUpdate(merge into)弹性修改: 已存在行长文本null时原值保留、普通字段更新;新行insert分支
	 */
	@Test
	public void saveOrUpdateKeepsLongTextWhenFieldIsNull() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateTable();
		seedRow(1, LONG_LEN);
		LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
		vo.setId(1);
		vo.setMemo("m1");
		dialect.saveOrUpdate(context, vo, null, conn, profile, null, null);
		assertRow(1, LONG_LEN, "m1");

		recreateTable();
		LongTextAsVarcharVO ins = new LongTextAsVarcharVO();
		ins.setId(3);
		ins.setMemo("m3");
		dialect.saveOrUpdate(context, ins, null, conn, profile, null, null);
		assertRow(3, -1, "m3");
	}

	/**
	 * saveOrUpdate(merge into): 非null长文本赋值生效,新行插入生效
	 */
	@Test
	public void saveOrUpdateAssignsTextWhenFieldHasValue() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateTable();
		seedRow(1, LONG_LEN);
		String zh = repeat('中', 5000);
		LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
		vo.setId(1);
		vo.setConfigScript(zh);
		dialect.saveOrUpdate(context, vo, null, conn, profile, null, null);
		assertRow(1, zh.length(), "seed");
		assertEquals(zh, readConfigScript(1));

		recreateTable();
		LongTextAsVarcharVO ins = new LongTextAsVarcharVO();
		ins.setId(3);
		ins.setConfigScript(repeat('y', 10000));
		ins.setMemo("ins");
		dialect.saveOrUpdate(context, ins, null, conn, profile, null, null);
		assertRow(3, 10000, "ins");
		assertEquals(repeat('y', 10000), readConfigScript(3));
	}

	/**
	 * 普通insert路径:VARCHAR映射的CLOB/NCLOB列写入长文本,验证绑定类型切换为CLOB/NCLOB而非setString
	 */
	@Test
	public void saveAssignsLongText() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		String zh = repeat('\u4e2d', 5000);
		recreateTable();
		LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
		vo.setId(11);
		vo.setConfigScript(zh);
		vo.setMemo("s1");
		dialect.save(context, vo, conn, profile, null);
		assertRow(11, zh.length(), "s1");
		assertEquals(zh, readConfigScript(11));

		recreateNclobTable();
		NclobAsVarcharVO nvo = new NclobAsVarcharVO();
		nvo.setId(12);
		nvo.setConfigScript(zh);
		nvo.setMemo("s2");
		dialect.save(context, nvo, conn, profile, null);
		assertRow(12, zh.length(), "s2");
		assertEquals(zh, readConfigScript(12));
	}

	/**
	 * 批量insert路径:VARCHAR映射的CLOB/NCLOB列写入长文本
	 */
	@Test
	public void saveAllAssignsLongText() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		String zh = repeat('\u4e2d', 5000);
		recreateTable();
		List<LongTextAsVarcharVO> clobRows = new ArrayList<LongTextAsVarcharVO>();
		for (int i = 0; i < 2; i++) {
			LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
			vo.setId(21 + i);
			vo.setConfigScript(zh);
			vo.setMemo("b" + i);
			clobRows.add(vo);
		}
		dialect.saveAll(context, clobRows, 200, null, conn, profile, null, null);
		assertRow(21, zh.length(), "b0");
		assertRow(22, zh.length(), "b1");
		assertEquals(zh, readConfigScript(21));
		assertEquals(zh, readConfigScript(22));

		recreateNclobTable();
		List<NclobAsVarcharVO> nclobRows = new ArrayList<NclobAsVarcharVO>();
		for (int i = 0; i < 2; i++) {
			NclobAsVarcharVO vo = new NclobAsVarcharVO();
			vo.setId(31 + i);
			vo.setConfigScript(zh);
			vo.setMemo("n" + i);
			nclobRows.add(vo);
		}
		dialect.saveAll(context, nclobRows, 200, null, conn, profile, null, null);
		assertRow(31, zh.length(), "n0");
		assertRow(32, zh.length(), "n1");
		assertEquals(zh, readConfigScript(31));
		assertEquals(zh, readConfigScript(32));
	}

	/**
	 * update 2026-12-23 Oracle文本LOB绑定类型切换(CLOB/NCLOB)验证:中文字符20000个(60000字节,
	 * 超过setString 32767字节上限)在update/saveOrUpdate/save与NCLOB update路径均可写入
	 */
	@Test
	public void textLobBindSwitchAllowsLongTextBeyondSetStringLimit() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		String huge = repeat('\u4e2d', 20000);
		// update
		recreateTable();
		seedRow(1, LONG_LEN);
		LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
		vo.setId(1);
		vo.setConfigScript(huge);
		assertEquals(Long.valueOf(1), dialect.update(context, vo, null, false, null, null, conn, profile, null));
		assertRow(1, huge.length(), "seed");
		assertEquals(huge, readConfigScript(1));
		// saveOrUpdate
		recreateTable();
		seedRow(1, LONG_LEN);
		vo.setMemo("m1");
		dialect.saveOrUpdate(context, vo, null, conn, profile, null, null);
		assertRow(1, huge.length(), "m1");
		assertEquals(huge, readConfigScript(1));
		// save
		recreateTable();
		LongTextAsVarcharVO ins = new LongTextAsVarcharVO();
		ins.setId(5);
		ins.setConfigScript(huge);
		ins.setMemo("s1");
		dialect.save(context, ins, conn, profile, null);
		assertRow(5, huge.length(), "s1");
		assertEquals(huge, readConfigScript(5));
		// NCLOB update(VARCHAR映射 + to_nclob + NCLOB绑定)
		recreateNclobTable();
		seedNclobRow(2, LONG_LEN);
		NclobAsVarcharVO nvo = new NclobAsVarcharVO();
		nvo.setId(2);
		nvo.setConfigScript(huge);
		assertEquals(Long.valueOf(1), dialect.update(context, nvo, null, false, null, null, conn, profile, null));
		assertRow(2, huge.length(), "seed");
		assertEquals(huge, readConfigScript(2));
	}

	/**
	 * 不依赖真库:NCLOB的VARCHAR映射与NCLOB映射都必须to_nclob(CLOB字符集不同),
	 * 包括update和merge using select两条SQL路径
	 */
	@Test
	public void nclobSqlUsesToNclobForAllTextLobMappings() throws Exception {
		DBProfile oracle = new DBProfile("jdbc:oracle:thin:@//localhost:1521/FREEPDB1", "oracle",
				DataSourceUtils.DBType.ORACLE, "Oracle", 19, null, null, false);
		for (Class<?> entityClass : new Class<?>[] { NclobAsVarcharVO.class, NclobAsNclobVO.class }) {
			String update = updateSql(entityClass, oracle);
			assertTrue(update.contains("CONFIG_SCRIPT=nvl(to_nclob(?),CONFIG_SCRIPT)"), update);
			String merge = mergeSql(entityClass, oracle);
			assertTrue(merge.contains("to_nclob(?) as CONFIG_SCRIPT"), merge);
		}
	}

	/**
	 * NCLOB列+VARCHAR映射/NCLOB映射的update:null保留长原值,非null长文本正确赋值
	 */
	@Test
	public void updateKeepsAndAssignsNclob() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateNclobTable();
		seedNclobRow(1, LONG_LEN);
		NclobAsVarcharVO varcharVo = new NclobAsVarcharVO();
		varcharVo.setId(1);
		varcharVo.setMemo("u1");
		assertEquals(Long.valueOf(1), dialect.update(context, varcharVo, null, false, null, null, conn, profile, null));
		assertRow(1, LONG_LEN, "u1");

		recreateNclobTable();
		seedNclobRow(2, LONG_LEN);
		NclobAsNclobVO nclobVo = new NclobAsNclobVO();
		nclobVo.setId(2);
		nclobVo.setMemo("u2");
		assertEquals(Long.valueOf(1), dialect.update(context, nclobVo, null, false, null, null, conn, profile, null));
		assertRow(2, LONG_LEN, "u2");

		String zh = repeat('\u4e2d', 5000);
		recreateNclobTable();
		seedNclobRow(1, LONG_LEN);
		varcharVo.setConfigScript(zh);
		assertEquals(Long.valueOf(1), dialect.update(context, varcharVo, null, false, null, null, conn, profile, null));
		assertRow(1, zh.length(), "u1");
		assertEquals(zh, readConfigScript(1));

		recreateNclobTable();
		seedNclobRow(2, LONG_LEN);
		nclobVo.setConfigScript(zh);
		assertEquals(Long.valueOf(1), dialect.update(context, nclobVo, null, false, null, null, conn, profile, null));
		assertRow(2, zh.length(), "u2");
		assertEquals(zh, readConfigScript(2));
	}

	/**
	 * NCLOB列 saveOrUpdate(merge into):已有行长文本null保留/非null赋值,覆盖VARCHAR映射与NCLOB映射
	 */
	@Test
	public void saveOrUpdateKeepsAndAssignsNclob() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateNclobTable();
		seedNclobRow(1, LONG_LEN);
		NclobAsVarcharVO varcharVo = new NclobAsVarcharVO();
		varcharVo.setId(1);
		varcharVo.setMemo("m1");
		dialect.saveOrUpdate(context, varcharVo, null, conn, profile, null, null);
		assertRow(1, LONG_LEN, "m1");

		recreateNclobTable();
		seedNclobRow(2, LONG_LEN);
		NclobAsNclobVO nclobVo = new NclobAsNclobVO();
		nclobVo.setId(2);
		nclobVo.setMemo("m2");
		dialect.saveOrUpdate(context, nclobVo, null, conn, profile, null, null);
		assertRow(2, LONG_LEN, "m2");

		String zh = repeat('\u4e2d', 5000);
		recreateNclobTable();
		seedNclobRow(1, LONG_LEN);
		varcharVo.setConfigScript(zh);
		dialect.saveOrUpdate(context, varcharVo, null, conn, profile, null, null);
		assertRow(1, zh.length(), "m1");
		assertEquals(zh, readConfigScript(1));

		recreateNclobTable();
		seedNclobRow(2, LONG_LEN);
		nclobVo.setConfigScript(zh);
		dialect.saveOrUpdate(context, nclobVo, null, conn, profile, null, null);
		assertRow(2, zh.length(), "m2");
		assertEquals(zh, readConfigScript(2));
	}

	/**
	 * NCLOB列 批量弹性修改(updateAll):VARCHAR+NCLOB映射(to_nclob+NCLOB绑定),null字段多行原值保留
	 */
	@Test
	public void updateAllKeepsNclobWhenFieldIsNull() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateNclobTable();
		seedNclobRow(1, LONG_LEN);
		seedNclobRow(2, LONG_LEN);
		List<NclobAsVarcharVO> list = new ArrayList<NclobAsVarcharVO>();
		NclobAsVarcharVO a = new NclobAsVarcharVO();
		a.setId(1);
		a.setMemo("n1");
		NclobAsVarcharVO b = new NclobAsVarcharVO();
		b.setId(2);
		b.setMemo("n2");
		list.add(a);
		list.add(b);
		assertEquals(Long.valueOf(2),
				dialect.updateAll(context, list, 200, null, null, null, conn, profile, null, null));
		assertRow(1, LONG_LEN, "n1");
		assertRow(2, LONG_LEN, "n2");
	}

	/**
	 * 不依赖真库:BLOB列下VARBINARY/BINARY/OTHER映射的SQL保持裸?(Oracle绑定类型由
	 * resolveOracleLobBindTypes切BLOB走setBlob/setNull(BLOB)),type=BLOB映射同样裸?
	 */
	@Test
	public void binarySqlKeepsBarePlaceholderForBlobBind() throws Exception {
		DBProfile oracle = new DBProfile("jdbc:oracle:thin:@//localhost:1521/FREEPDB1", "oracle",
				DataSourceUtils.DBType.ORACLE, "Oracle", 19, null, null, false);
		for (Class<?> entityClass : new Class<?>[] { BinaryAsVarbinaryVO.class, BinaryDefaultVO.class }) {
			String update = updateSql(entityClass, oracle);
			assertTrue(update.contains("CONFIG_SCRIPT=nvl(?,CONFIG_SCRIPT)"), update);
			String merge = mergeSql(entityClass, oracle);
			assertTrue(merge.contains("? as CONFIG_SCRIPT"), merge);
		}
		String blobUpdate = updateSql(BinaryAsBlobVO.class, oracle);
		assertTrue(blobUpdate.contains("CONFIG_SCRIPT=nvl(?,CONFIG_SCRIPT)"), blobUpdate);
		String blobMerge = mergeSql(BinaryAsBlobVO.class, oracle);
		assertTrue(blobMerge.contains("? as CONFIG_SCRIPT"), blobMerge);
		assertTrue(NativeTypeUtils.isBinaryLob("LONGBLOB", java.sql.Types.VARBINARY));
		assertTrue(NativeTypeUtils.isBinaryLob(null, java.sql.Types.BINARY));
		assertTrue(NativeTypeUtils.isBinaryLob("mediumblob", java.sql.Types.OTHER));
		assertFalse(NativeTypeUtils.isBinaryLob("varbinary(100)", java.sql.Types.VARCHAR));
		// Oracle 11g绑定兼容:二进制LOB的非BLOB映射切BLOB走setBlob;普通标量保持原绑定类型
		assertEquals(Integer.valueOf(java.sql.Types.BLOB),
				NativeTypeUtils.getBinaryLobBindType("LONGBLOB", java.sql.Types.VARBINARY));
		assertEquals(Integer.valueOf(java.sql.Types.BLOB),
				NativeTypeUtils.getBinaryLobBindType(null, java.sql.Types.BINARY));
		assertEquals(Integer.valueOf(java.sql.Types.BLOB),
				NativeTypeUtils.getLobBindType("mediumblob", java.sql.Types.OTHER));
		assertEquals(Integer.valueOf(java.sql.Types.VARCHAR),
				NativeTypeUtils.getBinaryLobBindType("varbinary(100)", java.sql.Types.VARCHAR));
	}

	/**
	 * BLOB列+VARBINARY/BINARY映射的update:null保留长原值,非null字节正确赋值
	 */
	@Test
	public void updateKeepsAndAssignsBlob() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateBlobTable();
		seedBlobRow(1, LONG_LEN);
		BinaryAsVarbinaryVO vo = new BinaryAsVarbinaryVO();
		vo.setId(1);
		vo.setMemo("u1");
		assertEquals(Long.valueOf(1), dialect.update(context, vo, null, false, null, null, conn, profile, null));
		assertBlobRow(1, LONG_LEN, "u1");

		recreateBlobTable();
		seedBlobRow(2, LONG_LEN);
		BinaryDefaultVO defaultVo = new BinaryDefaultVO();
		defaultVo.setId(2);
		defaultVo.setMemo("u2");
		assertEquals(Long.valueOf(1), dialect.update(context, defaultVo, null, false, null, null, conn, profile, null));
		assertBlobRow(2, LONG_LEN, "u2");

		recreateBlobTable();
		seedBlobRow(1, LONG_LEN);
		byte[] bytes = new byte[5000];
		java.util.Arrays.fill(bytes, (byte) 7);
		vo.setConfigScript(bytes);
		assertEquals(Long.valueOf(1), dialect.update(context, vo, null, false, null, null, conn, profile, null));
		assertBlobRow(1, 5000, "u1");
		assertTrue(java.util.Arrays.equals(bytes, readBlob(1)));
	}

	/**
	 * BLOB列 saveOrUpdate(merge into):matched null保留长原值/非null赋值;insert分支生效
	 */
	@Test
	public void saveOrUpdateKeepsAndAssignsBlob() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateBlobTable();
		seedBlobRow(1, LONG_LEN);
		BinaryAsVarbinaryVO vo = new BinaryAsVarbinaryVO();
		vo.setId(1);
		vo.setMemo("m1");
		dialect.saveOrUpdate(context, vo, null, conn, profile, null, null);
		assertBlobRow(1, LONG_LEN, "m1");

		byte[] bytes = new byte[5000];
		java.util.Arrays.fill(bytes, (byte) 9);
		recreateBlobTable();
		seedBlobRow(1, LONG_LEN);
		vo.setConfigScript(bytes);
		dialect.saveOrUpdate(context, vo, null, conn, profile, null, null);
		assertBlobRow(1, 5000, "m1");
		assertTrue(java.util.Arrays.equals(bytes, readBlob(1)));

		recreateBlobTable();
		BinaryAsVarbinaryVO ins = new BinaryAsVarbinaryVO();
		ins.setId(3);
		ins.setMemo("m3");
		dialect.saveOrUpdate(context, ins, null, conn, profile, null, null);
		assertBlobRow(3, -1, "m3");

		byte[] small = new byte[] { 1, 2, 3 };
		ins.setId(4);
		ins.setConfigScript(small);
		ins.setMemo("m4");
		dialect.saveOrUpdate(context, ins, null, conn, profile, null, null);
		assertBlobRow(4, 3, "m4");
		assertTrue(java.util.Arrays.equals(small, readBlob(4)));
	}

	/**
	 * BLOB列 insert(save):VARBINARY/BINARY映射绑定切BLOB(setBlob),40000字节(>32767)写入成功
	 */
	@Test
	public void saveAssignsBlob() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		byte[] bytes = new byte[LONG_LEN];
		java.util.Arrays.fill(bytes, (byte) 3);
		recreateBlobTable();
		BinaryAsVarbinaryVO vo = new BinaryAsVarbinaryVO();
		vo.setId(1);
		vo.setConfigScript(bytes);
		vo.setMemo("s1");
		dialect.save(context, vo, conn, profile, null);
		assertBlobRow(1, LONG_LEN, "s1");
		assertTrue(java.util.Arrays.equals(bytes, readBlob(1)));

		recreateBlobTable();
		BinaryDefaultVO defaultVo = new BinaryDefaultVO();
		defaultVo.setId(2);
		defaultVo.setConfigScript(bytes);
		defaultVo.setMemo("s2");
		dialect.save(context, defaultVo, conn, profile, null);
		assertBlobRow(2, LONG_LEN, "s2");
		assertTrue(java.util.Arrays.equals(bytes, readBlob(2)));
	}

	/**
	 * BLOB列 批量insert(saveAll):多行40000字节均经setBlob写入成功
	 */
	@Test
	public void saveAllAssignsBlob() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		byte[] bytes = new byte[LONG_LEN];
		java.util.Arrays.fill(bytes, (byte) 4);
		recreateBlobTable();
		List<BinaryAsVarbinaryVO> rows = new ArrayList<BinaryAsVarbinaryVO>();
		for (int i = 0; i < 2; i++) {
			BinaryAsVarbinaryVO vo = new BinaryAsVarbinaryVO();
			vo.setId(11 + i);
			vo.setConfigScript(bytes);
			vo.setMemo("b" + i);
			rows.add(vo);
		}
		dialect.saveAll(context, rows, 200, null, conn, profile, null, null);
		assertBlobRow(11, LONG_LEN, "b0");
		assertBlobRow(12, LONG_LEN, "b1");
		assertTrue(java.util.Arrays.equals(bytes, readBlob(11)));
		assertTrue(java.util.Arrays.equals(bytes, readBlob(12)));
	}

	/**
	 * BLOB列 批量弹性修改(updateAll):null字段多行长字节均原值保留(setNull(BLOB))
	 */
	@Test
	public void updateAllKeepsBlobWhenFieldIsNull() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateBlobTable();
		seedBlobRow(1, LONG_LEN);
		seedBlobRow(2, LONG_LEN);
		List<BinaryAsVarbinaryVO> list = new ArrayList<BinaryAsVarbinaryVO>();
		BinaryAsVarbinaryVO a = new BinaryAsVarbinaryVO();
		a.setId(1);
		a.setMemo("u1");
		BinaryAsVarbinaryVO b = new BinaryAsVarbinaryVO();
		b.setId(2);
		b.setMemo("u2");
		list.add(a);
		list.add(b);
		assertEquals(Long.valueOf(2),
				dialect.updateAll(context, list, 200, null, null, null, conn, profile, null, null));
		assertBlobRow(1, LONG_LEN, "u1");
		assertBlobRow(2, LONG_LEN, "u2");
	}

	/**
	 * updateRow(updateSaveFetch锁行+可更新ResultSet)写CLOB:VARCHAR+LONGTEXT映射经rs.updateString
	 * 写60000字节成功,null弹性保留原值(ResultSet写值由驱动处理LOB转换,与nvl/coalesce类型归一不同)
	 */
	@Test
	public void updateRowWritesClobAndKeepsOnNull() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		String zh = repeat('中', 20000);
		recreateTable();
		seedRow(1, LONG_LEN);
		LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
		vo.setId(1);
		dialect.updateSaveFetch(context, vo, writeFieldHandler("configScript", zh), -1, null, conn, profile, null);
		assertRow(1, zh.length(), "seed");
		assertEquals(zh, readConfigScript(1));

		recreateTable();
		seedRow(1, LONG_LEN);
		dialect.updateSaveFetch(context, vo, writeFieldHandler("configScript", null), -1, null, conn, profile, null);
		assertRow(1, LONG_LEN, "seed");
	}

	/**
	 * updateRow写NCLOB:VARCHAR+NCLOB映射经rs.updateString写60000字节成功
	 */
	@Test
	public void updateRowWritesNclob() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		String zh = repeat('中', 20000);
		recreateNclobTable();
		seedNclobRow(1, LONG_LEN);
		NclobAsVarcharVO vo = new NclobAsVarcharVO();
		vo.setId(1);
		dialect.updateSaveFetch(context, vo, writeFieldHandler("configScript", zh), -1, null, conn, profile, null);
		assertRow(1, zh.length(), "seed");
		assertEquals(zh, readConfigScript(1));
	}

	/**
	 * updateRow写BLOB:VARBINARY+LONGBLOB映射经rs.updateBytes写40000字节成功
	 */
	@Test
	public void updateRowWritesBlob() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		byte[] bytes = new byte[LONG_LEN];
		java.util.Arrays.fill(bytes, (byte) 6);
		recreateBlobTable();
		seedBlobRow(1, LONG_LEN);
		BinaryAsVarbinaryVO vo = new BinaryAsVarbinaryVO();
		vo.setId(1);
		dialect.updateSaveFetch(context, vo, writeFieldHandler("configScript", bytes), -1, null, conn, profile, null);
		assertBlobRow(1, LONG_LEN, "seed");
		assertTrue(java.util.Arrays.equals(bytes, readBlob(1)));
	}

	/** 构造仅写指定字段的UpdateRowHandler(经setValConsumer→SqlUtilsExt.resultUpdate) */
	private static UpdateRowHandler writeFieldHandler(String field, Object value) {
		return new UpdateRowHandler() {
			@Override
			public void updateRow(ResultSet rs, int index, java.util.function.BiConsumer<String, Object> consumer) {
				consumer.accept(field, value);
			}
		};
	}

	private String updateSql(Class<?> entityClass, DBProfile dbProfile) throws Exception {
		EntityMeta entityMeta = new SqlToyContext().getEntityMeta(entityClass);
		Method method = DialectUtils.class.getDeclaredMethod("generateUpdateSql", IUnifyFieldsHandler.class,
				DBProfile.class, EntityMeta.class, String[].class, String.class);
		method.setAccessible(true);
		return (String) method.invoke(null, null, dbProfile, entityMeta, null, TABLE);
	}

	private String mergeSql(Class<?> entityClass, DBProfile dbProfile) throws Exception {
		SqlToyContext ctx = new SqlToyContext();
		EntityMeta entityMeta = ctx.getEntityMeta(entityClass);
		return DialectUtils.getSaveOrUpdateSql(ctx, null, dbProfile, entityMeta, PKStrategy.ASSIGN, null, "dual", null,
				true, null);
	}

	/** 重建探针表 */
	private static void recreateTable() throws Exception {
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE + " purge");
			} catch (Exception e) {
				// 首次运行表不存在,忽略
			}
			st.execute("create table " + TABLE + " (id number(10) primary key, config_script clob, memo varchar2(100))");
		}
	}

	/** 写入一行指定长度的长文本(memo为seed) */
	private static void seedRow(int id, int len) throws Exception {
		try (PreparedStatement del = conn.prepareStatement("delete from " + TABLE + " where id=?")) {
			del.setInt(1, id);
			del.executeUpdate();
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

	/** 重建NCLOB探针表 */
	private static void recreateNclobTable() throws Exception {
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE + " purge");
			} catch (Exception e) {
				// 首次运行表不存在,忽略
			}
			st.execute("create table " + TABLE + " (id number(10) primary key, config_script nclob, memo varchar2(100))");
		}
	}

	/** 写入NCLOB长文本种子行 */
	private static void seedNclobRow(int id, int len) throws Exception {
		try (PreparedStatement del = conn.prepareStatement("delete from " + TABLE + " where id=?")) {
			del.setInt(1, id);
			del.executeUpdate();
		}
		try (PreparedStatement pst = conn.prepareStatement("insert into " + TABLE + " values(?,?,?)")) {
			pst.setInt(1, id);
			java.sql.NClob nclob = conn.createNClob();
			nclob.setString(1, repeat('x', len));
			pst.setNClob(2, nclob);
			pst.setString(3, "seed");
			pst.executeUpdate();
		}
	}

	/** 重建BLOB探针表 */
	private static void recreateBlobTable() throws Exception {
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE + " purge");
			} catch (Exception e) {
				// 首次运行表不存在,忽略
			}
			st.execute("create table " + TABLE + " (id number(10) primary key, config_script blob, memo varchar2(100))");
		}
	}

	/** 写入BLOB长字节种子行(memo为seed) */
	private static void seedBlobRow(int id, int len) throws Exception {
		try (PreparedStatement del = conn.prepareStatement("delete from " + TABLE + " where id=?")) {
			del.setInt(1, id);
			del.executeUpdate();
		}
		try (PreparedStatement pst = conn.prepareStatement("insert into " + TABLE + " values(?,?,?)")) {
			pst.setInt(1, id);
			byte[] bytes = new byte[len];
			java.util.Arrays.fill(bytes, (byte) 5);
			java.sql.Blob blob = conn.createBlob();
			blob.setBytes(1, bytes);
			pst.setBlob(2, blob);
			pst.setString(3, "seed");
			pst.executeUpdate();
		}
	}

	private static byte[] readBlob(int id) throws Exception {
		try (PreparedStatement pst = conn.prepareStatement("select config_script from " + TABLE + " where id=?")) {
			pst.setInt(1, id);
			try (ResultSet rs = pst.executeQuery()) {
				rs.next();
				return rs.getBytes(1);
			}
		}
	}

	private static void assertBlobRow(int id, int expectedLen, String expectedMemo) throws Exception {
		try (PreparedStatement pst = conn
				.prepareStatement("select config_script, memo from " + TABLE + " where id=?")) {
			pst.setInt(1, id);
			try (ResultSet rs = pst.executeQuery()) {
				assertTrue(rs.next(), "row " + id + " absent");
				byte[] bytes = rs.getBytes(1);
				assertEquals(expectedLen, bytes == null ? -1 : bytes.length, "config_script length of row " + id);
				assertEquals(expectedMemo, rs.getString(2), "memo of row " + id);
			}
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
