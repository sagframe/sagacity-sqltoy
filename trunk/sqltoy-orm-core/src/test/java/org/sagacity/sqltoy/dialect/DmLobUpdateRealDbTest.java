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
import org.sagacity.sqltoy.dialect.impl.DMDialect;
import org.sagacity.sqltoy.dialect.utils.DMDialectUtils;
import org.sagacity.sqltoy.dialect.utils.DialectUtils;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.TableMeta;
import org.sagacity.sqltoy.plugins.IUnifyFieldsHandler;
import org.sagacity.sqltoy.plugins.ddl.DDLUtils;
import org.sagacity.sqltoy.plugins.ddl.impl.OracleDDLGenerator;
import org.sagacity.sqltoy.utils.DataSourceUtils;

/**
 * DM(达梦)TEXT/CLOB列弹性修改(update/updateAll)对null参数的截断缺陷回归。
 * 现象: 列中已有数据超过dm的VARCHAR上限(32767字节,中文按会话字符集2~3字节/字)时,
 * coalesce(?,列)传null报"-6108 字符串截断"——null参数被定型为VARCHAR后coalesce结果类型退化为
 * VARCHAR,需把列值转VARCHAR所致;setNull(CLOB)同样失败(非null长串反而正常)。
 * cast(? as CLOB)定型后两端同型,null保持原值/非null赋值均正常。
 * dm对同一句sql按首次执行的参数类型确定结果类型并经服务端计划缓存跨连接复用(DDL使其失效),
 * 故各真库用例先重建表,保证null参数是修复后语句的首次执行。
 * 连接配置从target/dm-probe.properties读取(不入库,避免凭据进入仓库),
 * 文件不存在时真库用例自动跳过(updateSqlCastsTextLobParam不依赖真库)。
 */
public class DmLobUpdateRealDbTest {

	private static final String TABLE = "sqltoy_probe_lob";

	/** update 2026-12-25 二进制LOB探针表(与文本表分离,互不干扰计划缓存) */
	private static final String TABLE_BIN = "sqltoy_probe_lob_bin";

	/** 超过dm VARCHAR上限(32767字节)的已有数据长度 */
	private static final int LONG_LEN = 40000;

	private static Connection conn;

	private static DBProfile profile;

	private static SqlToyContext context;

	private static final Dialect dialect = new DMDialect();

	private static boolean available = false;

	/** quickvo按源库(如mysql)元数据生成: jdbcType=VARCHAR + nativeType=LONGTEXT,达梦实际列为TEXT */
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

	/** 按达梦列实际类型映射: jdbcType=CLOB */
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

	/** update 2026-12-25 二进制LOB对称回归:quickvo按源库(mysql)元数据生成 jdbcType=VARBINARY + nativeType=LONGBLOB,达梦实际列为BLOB */
	@Entity(tableName = TABLE_BIN)
	public static class LongBlobAsVarbinaryVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "PAYLOAD", type = java.sql.Types.VARBINARY, nativeType = "LONGBLOB")
		private byte[] payload;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public byte[] getPayload() {
			return payload;
		}

		public void setPayload(byte[] payload) {
			this.payload = payload;
		}

		public String getMemo() {
			return memo;
		}

		public void setMemo(String memo) {
			this.memo = memo;
		}
	}

	/** update 2026-12-25 按达梦列实际类型映射: jdbcType=BLOB */
	@Entity(tableName = TABLE_BIN)
	public static class LongBlobAsBlobVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "PAYLOAD", type = java.sql.Types.BLOB)
		private byte[] payload;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public byte[] getPayload() {
			return payload;
		}

		public void setPayload(byte[] payload) {
			this.payload = payload;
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
		File cfg = new File("target/dm-probe.properties");
		if (!cfg.exists()) {
			return;
		}
		Properties p = new Properties();
		try (InputStream in = new FileInputStream(cfg)) {
			p.load(in);
		}
		Class.forName("dm.jdbc.driver.DmDriver");
		conn = DriverManager.getConnection(p.getProperty("url"), p.getProperty("username"), p.getProperty("password"));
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
				st.execute("drop table " + TABLE);
			} catch (Exception e) {
				// ignore
			}
			try (Statement st = conn.createStatement()) {
				st.execute("drop table " + TABLE_BIN);
			} catch (Exception e) {
				// ignore
			}
			conn.close();
		}
	}

	/**
	 * 不依赖真库:update语句对文本LOB字段以cast(? as CLOB)定型,普通字符串字段保持裸?形态
	 */
	@Test
	public void updateSqlCastsTextLobParam() throws Exception {
		DBProfile dm = new DBProfile("jdbc:dm://localhost:5236", "dm", DataSourceUtils.DBType.DM, "DM DBMS", 8, null,
				null, false);
		String varcharMapped = updateSql(LongTextAsVarcharVO.class, dm);
		assertTrue(varcharMapped.contains("CONFIG_SCRIPT=COALESCE(cast(? as CLOB),CONFIG_SCRIPT)"), varcharMapped);
		assertTrue(varcharMapped.contains("MEMO=COALESCE(?,MEMO)"), varcharMapped);
		String clobMapped = updateSql(LongTextAsClobVO.class, dm);
		assertTrue(clobMapped.contains("CONFIG_SCRIPT=COALESCE(cast(? as CLOB),CONFIG_SCRIPT)"), clobMapped);
	}

	/**
	 * 字段为null的弹性修改: 列中长文本原值保留,其余字段正常更新(两种映射形态)
	 */
	@Test
	public void updateKeepsLongTextWhenFieldIsNull() throws Exception {
		assumeTrue(available, "dm探针环境不可用,跳过");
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
	 * 字段有值的修改: 长文本正确写入(中英文均覆盖),为null的普通字段保持原值
	 */
	@Test
	public void updateAssignsLongTextWhenFieldHasValue() throws Exception {
		assumeTrue(available, "dm探针环境不可用,跳过");
		recreateTable();
		seedRow(1, LONG_LEN);
		String zh = repeat('中', 20000);
		LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
		vo.setId(1);
		vo.setConfigScript(zh);
		assertEquals(Long.valueOf(1), dialect.update(context, vo, null, false, null, null, conn, profile, null));
		assertRow(1, zh.length(), "seed");
		assertEquals(zh, readConfigScript(1));

		recreateTable();
		seedRow(2, LONG_LEN);
		LongTextAsClobVO clobVo = new LongTextAsClobVO();
		clobVo.setId(2);
		clobVo.setConfigScript(repeat('x', LONG_LEN));
		assertEquals(Long.valueOf(1), dialect.update(context, clobVo, null, false, null, null, conn, profile, null));
		assertRow(2, LONG_LEN, "seed");
	}

	/**
	 * 批量弹性修改(updateAll): 多行长文本均原值保留(两种映射形态)
	 */
	@Test
	public void updateAllKeepsLongTextWhenFieldIsNull() throws Exception {
		assumeTrue(available, "dm探针环境不可用,跳过");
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

		recreateTable();
		seedRow(1, LONG_LEN);
		seedRow(2, LONG_LEN);
		List<LongTextAsClobVO> clobList = new ArrayList<LongTextAsClobVO>();
		LongTextAsClobVO c = new LongTextAsClobVO();
		c.setId(1);
		c.setMemo("c1");
		LongTextAsClobVO d = new LongTextAsClobVO();
		d.setId(2);
		d.setMemo("c2");
		clobList.add(c);
		clobList.add(d);
		assertEquals(Long.valueOf(2),
				dialect.updateAll(context, clobList, 200, null, null, null, conn, profile, null, null));
		assertRow(1, LONG_LEN, "c1");
		assertRow(2, LONG_LEN, "c2");
	}

	/**
	 * 不依赖真库:saveOrUpdate(merge into)的using select对文本LOB字段以cast(? as CLOB)定型,普通字段保持裸?
	 */
	@Test
	public void saveOrUpdateSqlCastsTextLobParam() throws Exception {
		DBProfile dm = new DBProfile("jdbc:dm://localhost:5236", "dm", DataSourceUtils.DBType.DM, "DM DBMS", 8, null,
				null, false);
		String varcharMapped = mergeSql(LongTextAsVarcharVO.class, dm);
		assertTrue(varcharMapped.contains("cast(? as CLOB) as CONFIG_SCRIPT"), varcharMapped);
		assertTrue(varcharMapped.contains("? as MEMO"), varcharMapped);
		assertTrue(varcharMapped.contains("COALESCE(tv.CONFIG_SCRIPT,ta.CONFIG_SCRIPT)"), varcharMapped);
		String clobMapped = mergeSql(LongTextAsClobVO.class, dm);
		assertTrue(clobMapped.contains("cast(? as CLOB) as CONFIG_SCRIPT"), clobMapped);
	}

	/**
	 * saveOrUpdate(merge into)弹性修改: 已存在行长文本null时原值保留、普通字段更新;新行insert分支
	 */
	@Test
	public void saveOrUpdateKeepsLongTextWhenFieldIsNull() throws Exception {
		assumeTrue(available, "dm探针环境不可用,跳过");
		recreateTable();
		seedRow(1, LONG_LEN);
		LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
		vo.setId(1);
		vo.setMemo("m1");
		dialect.saveOrUpdate(context, vo, null, conn, profile, null, null);
		assertRow(1, LONG_LEN, "m1");

		recreateTable();
		seedRow(2, LONG_LEN);
		LongTextAsClobVO clobVo = new LongTextAsClobVO();
		clobVo.setId(2);
		clobVo.setMemo("m2");
		dialect.saveOrUpdate(context, clobVo, null, conn, profile, null, null);
		assertRow(2, LONG_LEN, "m2");

		// 不存在的行走insert分支(null文本可插入)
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
	public void saveOrUpdateAssignsLongTextWhenFieldHasValue() throws Exception {
		assumeTrue(available, "dm探针环境不可用,跳过");
		recreateTable();
		seedRow(1, LONG_LEN);
		String zh = repeat('中', 20000);
		LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
		vo.setId(1);
		vo.setConfigScript(zh);
		dialect.saveOrUpdate(context, vo, null, conn, profile, null, null);
		assertRow(1, zh.length(), "seed");
		assertEquals(zh, readConfigScript(1));

		recreateTable();
		LongTextAsVarcharVO ins = new LongTextAsVarcharVO();
		ins.setId(3);
		ins.setConfigScript(repeat('y', 30000));
		ins.setMemo("ins");
		dialect.saveOrUpdate(context, ins, null, conn, profile, null, null);
		assertRow(3, 30000, "ins");
		assertEquals(repeat('y', 30000), readConfigScript(3));
	}

	/**
	 * 实体映射生成DDL(DDLUtils.wrapTableMeta+OracleDDLGenerator)并在DM真库建表执行:
	 * VARCHAR+LONGTEXT 映射生成 CONFIG_SCRIPT CLOB 列,建表后sqltoy弹性修改可用
	 */
	@Test
	public void generatedDdlCreatesUsableLobColumn() throws Exception {
		assumeTrue(available, "dm探针环境不可用,跳过");
		EntityMeta entityMeta = new SqlToyContext().getEntityMeta(LongTextAsVarcharVO.class);
		TableMeta tableMeta = DDLUtils.wrapTableMeta(entityMeta, DataSourceUtils.DBType.DM);
		String ddl = new OracleDDLGenerator().createTableSql(tableMeta, null, null, DataSourceUtils.DBType.DM);
		assertTrue(ddl.contains("CONFIG_SCRIPT CLOB"), ddl);
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE);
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
	 * 判定边界: jdbcType为CLOB族、或nativeType基础名属于文本LOB族(大小写/带长度修饰均可);
	 * 普通字符串/数值/json族等不受影响
	 */
	@Test
	public void textLobFieldPredicate() {
		String[] lobNatives = { "LONGTEXT", "text", "Text(2147483647)", "mediumtext", "tinytext", "CLOB", "nclob",
				"longvarchar" };
		for (String nativeType : lobNatives) {
			assertTrue(DMDialectUtils.isTextLobField(field(nativeType, java.sql.Types.VARCHAR)), nativeType);
		}
		int[] lobJdbcs = { java.sql.Types.CLOB, java.sql.Types.NCLOB, java.sql.Types.LONGVARCHAR,
				java.sql.Types.LONGNVARCHAR };
		for (int jdbcType : lobJdbcs) {
			assertTrue(DMDialectUtils.isTextLobField(field(null, jdbcType)), "jdbcType=" + jdbcType);
		}
		String[] plainNatives = { null, "", "varchar(100)", "VARCHAR", "nvarchar(max)", "json", "jsonb", "blob", "image",
				"char(10)", "number(10,2)" };
		for (String nativeType : plainNatives) {
			assertFalse(DMDialectUtils.isTextLobField(field(nativeType, java.sql.Types.VARCHAR)),
					String.valueOf(nativeType));
		}
	}

	private static FieldMeta field(String nativeType, int jdbcType) {
		return new FieldMeta("f", "F", null, nativeType, jdbcType, true, false, 0, 0, 0);
	}

	/**
	 * updateRow(updateSaveFetch锁行+可更新ResultSet)写TEXT/CLOB:VARCHAR+LONGTEXT映射经rs.updateString
	 * 写60000字节成功,null弹性保留原值(DM用SCROLL_INSENSITIVE可更新集,真库实证)
	 */
	@Test
	public void updateRowWritesTextAndKeepsOnNull() throws Exception {
		assumeTrue(available, "dm探针环境不可用,跳过");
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

	/** 构造仅写指定字段的UpdateRowHandler(经setValConsumer→SqlUtilsExt.resultUpdate) */
	private static UpdateRowHandler writeFieldHandler(String field, Object value) {
		return new UpdateRowHandler() {
			@Override
			public void updateRow(ResultSet rs, int index, java.util.function.BiConsumer<String, Object> consumer) {
				consumer.accept(field, value);
			}
		};
	}

	/**
	 * insert(save):VARCHAR+LONGTEXT映射写TEXT/CLOB列,60000字节中文与40000字节ASCII均成功
	 * (insert不走coalesce,裸?+setString即可,验证DM大文本insert无截断)
	 */
	@Test
	public void saveAssignsLongText() throws Exception {
		assumeTrue(available, "dm探针环境不可用,跳过");
		String zh = repeat('中', 20000);
		recreateTable();
		LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
		vo.setId(1);
		vo.setConfigScript(zh);
		vo.setMemo("s1");
		dialect.save(context, vo, conn, profile, null);
		assertRow(1, zh.length(), "s1");
		assertEquals(zh, readConfigScript(1));

		recreateTable();
		LongTextAsVarcharVO ascii = new LongTextAsVarcharVO();
		ascii.setId(2);
		ascii.setConfigScript(repeat('x', LONG_LEN));
		ascii.setMemo("s2");
		dialect.save(context, ascii, conn, profile, null);
		assertRow(2, LONG_LEN, "s2");
	}

	/**
	 * 批量insert(saveAll):多行60000字节中文长文本均成功写入
	 */
	@Test
	public void saveAllAssignsLongText() throws Exception {
		assumeTrue(available, "dm探针环境不可用,跳过");
		String zh = repeat('中', 20000);
		recreateTable();
		List<LongTextAsVarcharVO> rows = new ArrayList<LongTextAsVarcharVO>();
		for (int i = 0; i < 2; i++) {
			LongTextAsVarcharVO vo = new LongTextAsVarcharVO();
			vo.setId(11 + i);
			vo.setConfigScript(zh);
			vo.setMemo("b" + i);
			rows.add(vo);
		}
		dialect.saveAll(context, rows, 200, null, conn, profile, null, null);
		assertRow(11, zh.length(), "b0");
		assertRow(12, zh.length(), "b1");
		assertEquals(zh, readConfigScript(11));
		assertEquals(zh, readConfigScript(12));
	}

	private String updateSql(Class<?> entityClass, DBProfile dbProfile) throws Exception {
		EntityMeta entityMeta = context == null ? new SqlToyContext().getEntityMeta(entityClass)
				: context.getEntityMeta(entityClass);
		Method method = DialectUtils.class.getDeclaredMethod("generateUpdateSql", IUnifyFieldsHandler.class,
				DBProfile.class, EntityMeta.class, String[].class, String.class);
		method.setAccessible(true);
		return (String) method.invoke(null, null, dbProfile, entityMeta, null, TABLE);
	}

	private String mergeSql(Class<?> entityClass, DBProfile dbProfile) throws Exception {
		SqlToyContext ctx = context == null ? new SqlToyContext() : context;
		EntityMeta entityMeta = ctx.getEntityMeta(entityClass);
		return DialectUtils.getSaveOrUpdateSql(ctx, null, dbProfile, entityMeta, PKStrategy.ASSIGN, null, "dual", null,
				true, null);
	}

	/** 重建探针表(同时使dm服务端对update语句的计划缓存失效) */
	private static void recreateTable() throws Exception {
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE);
			} catch (Exception e) {
				// 首次运行表不存在,忽略
			}
			st.execute("create table " + TABLE + " (id number(10) primary key, config_script text, memo varchar(100))");
		}
	}

	/** 写入一行指定长度的长文本(memo为seed) */
	private static void seedRow(int id, int len) throws Exception {
		try (PreparedStatement pst = conn
				.prepareStatement("delete from " + TABLE + " where id=?")) {
			pst.setInt(1, id);
			pst.executeUpdate();
		}
		try (PreparedStatement pst = conn.prepareStatement("insert into " + TABLE + " values(?,?,?)")) {
			pst.setInt(1, id);
			pst.setString(2, repeat('x', len));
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

	// ==================== update 2026-12-25 二进制LOB弹性修改对称回归 ====================

	/**
	 * 不依赖真库:update语句对二进制LOB字段以cast(? as BLOB)定型(与文本LOB cast CLOB、merge侧cast BLOB同口径),
	 * 普通字符串字段保持裸?形态
	 */
	@Test
	public void updateSqlCastsBinaryLobParam() throws Exception {
		DBProfile dm = new DBProfile("jdbc:dm://localhost:5236", "dm", DataSourceUtils.DBType.DM, "DM DBMS", 8, null,
				null, false);
		String varbinaryMapped = updateSql(LongBlobAsVarbinaryVO.class, dm);
		assertTrue(varbinaryMapped.contains("PAYLOAD=COALESCE(cast(? as BLOB),PAYLOAD)"), varbinaryMapped);
		assertTrue(varbinaryMapped.contains("MEMO=COALESCE(?,MEMO)"), varbinaryMapped);
		String blobMapped = updateSql(LongBlobAsBlobVO.class, dm);
		assertTrue(blobMapped.contains("PAYLOAD=COALESCE(cast(? as BLOB),PAYLOAD)"), blobMapped);
	}

	/**
	 * 字段为null的弹性修改: 列中已有超32767字节二进制原值保留,其余字段正常更新(两种映射形态)
	 */
	@Test
	public void updateKeepsLongBlobWhenFieldIsNull() throws Exception {
		assumeTrue(available, "dm探针环境不可用,跳过");
		recreateBinTable();
		seedBinRow(1, LONG_LEN);
		LongBlobAsVarbinaryVO vo = new LongBlobAsVarbinaryVO();
		vo.setId(1);
		vo.setMemo("u1");
		assertEquals(Long.valueOf(1), dialect.update(context, vo, null, false, null, null, conn, profile, null));
		assertBinRow(1, LONG_LEN, "u1");

		recreateBinTable();
		seedBinRow(2, LONG_LEN);
		LongBlobAsBlobVO blobVo = new LongBlobAsBlobVO();
		blobVo.setId(2);
		blobVo.setMemo("u2");
		assertEquals(Long.valueOf(1), dialect.update(context, blobVo, null, false, null, null, conn, profile, null));
		assertBinRow(2, LONG_LEN, "u2");
	}

	/**
	 * 字段有值的修改: 超长二进制正确写入且内容一致,为null的普通字段保持原值
	 */
	@Test
	public void updateAssignsLongBlobWhenFieldHasValue() throws Exception {
		assumeTrue(available, "dm探针环境不可用,跳过");
		recreateBinTable();
		seedBinRow(1, LONG_LEN);
		byte[] data = bytes(LONG_LEN, (byte) 7);
		LongBlobAsVarbinaryVO vo = new LongBlobAsVarbinaryVO();
		vo.setId(1);
		vo.setPayload(data);
		assertEquals(Long.valueOf(1), dialect.update(context, vo, null, false, null, null, conn, profile, null));
		assertBinRow(1, LONG_LEN, "seed");
		assertTrue(java.util.Arrays.equals(data, readPayload(1)), "payload content mismatch");

		recreateBinTable();
		seedBinRow(2, LONG_LEN);
		LongBlobAsBlobVO blobVo = new LongBlobAsBlobVO();
		blobVo.setId(2);
		blobVo.setPayload(bytes(LONG_LEN, (byte) 9));
		assertEquals(Long.valueOf(1), dialect.update(context, blobVo, null, false, null, null, conn, profile, null));
		assertBinRow(2, LONG_LEN, "seed");
	}

	/**
	 * 批量弹性修改(updateAll): 多行超长二进制均原值保留(两种映射形态)
	 */
	@Test
	public void updateAllKeepsLongBlobWhenFieldIsNull() throws Exception {
		assumeTrue(available, "dm探针环境不可用,跳过");
		recreateBinTable();
		seedBinRow(1, LONG_LEN);
		seedBinRow(2, LONG_LEN);
		List<LongBlobAsVarbinaryVO> list = new ArrayList<LongBlobAsVarbinaryVO>();
		LongBlobAsVarbinaryVO a = new LongBlobAsVarbinaryVO();
		a.setId(1);
		a.setMemo("b1");
		LongBlobAsVarbinaryVO b = new LongBlobAsVarbinaryVO();
		b.setId(2);
		b.setMemo("b2");
		list.add(a);
		list.add(b);
		assertEquals(Long.valueOf(2),
				dialect.updateAll(context, list, 200, null, null, null, conn, profile, null, null));
		assertBinRow(1, LONG_LEN, "b1");
		assertBinRow(2, LONG_LEN, "b2");

		recreateBinTable();
		seedBinRow(1, LONG_LEN);
		seedBinRow(2, LONG_LEN);
		List<LongBlobAsBlobVO> blobList = new ArrayList<LongBlobAsBlobVO>();
		LongBlobAsBlobVO c = new LongBlobAsBlobVO();
		c.setId(1);
		c.setMemo("c1");
		LongBlobAsBlobVO d = new LongBlobAsBlobVO();
		d.setId(2);
		d.setMemo("c2");
		blobList.add(c);
		blobList.add(d);
		assertEquals(Long.valueOf(2),
				dialect.updateAll(context, blobList, 200, null, null, null, conn, profile, null, null));
		assertBinRow(1, LONG_LEN, "c1");
		assertBinRow(2, LONG_LEN, "c2");
	}

	/** 重建二进制探针表(同时使dm服务端计划缓存失效) */
	private static void recreateBinTable() throws Exception {
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE_BIN);
			} catch (Exception e) {
				// 首次运行表不存在,忽略
			}
			st.execute("create table " + TABLE_BIN + " (id number(10) primary key, payload blob, memo varchar(100))");
		}
	}

	/** 写入一行指定长度的二进制(memo为seed) */
	private static void seedBinRow(int id, int len) throws Exception {
		try (PreparedStatement pst = conn.prepareStatement("delete from " + TABLE_BIN + " where id=?")) {
			pst.setInt(1, id);
			pst.executeUpdate();
		}
		try (PreparedStatement pst = conn.prepareStatement("insert into " + TABLE_BIN + " values(?,?,?)")) {
			pst.setInt(1, id);
			pst.setBytes(2, bytes(len, (byte) 1));
			pst.setString(3, "seed");
			pst.executeUpdate();
		}
	}

	private static byte[] readPayload(int id) throws Exception {
		try (PreparedStatement pst = conn.prepareStatement("select payload from " + TABLE_BIN + " where id=?")) {
			pst.setInt(1, id);
			try (ResultSet rs = pst.executeQuery()) {
				rs.next();
				return rs.getBytes(1);
			}
		}
	}

	private static void assertBinRow(int id, int expectedLen, String expectedMemo) throws Exception {
		try (PreparedStatement pst = conn
				.prepareStatement("select payload, memo from " + TABLE_BIN + " where id=?")) {
			pst.setInt(1, id);
			try (ResultSet rs = pst.executeQuery()) {
				assertTrue(rs.next(), "row " + id + " absent");
				byte[] payload = rs.getBytes(1);
				assertEquals(expectedLen, payload == null ? -1 : payload.length, "payload length of row " + id);
				assertEquals(expectedMemo, rs.getString(2), "memo of row " + id);
			}
		}
	}

	private static byte[] bytes(int len, byte fill) {
		byte[] data = new byte[len];
		java.util.Arrays.fill(data, fill);
		return data;
	}
}
