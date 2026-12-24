package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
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
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.GeneratedType;
import org.sagacity.sqltoy.dialect.impl.OracleDialect;
import org.sagacity.sqltoy.dialect.utils.DialectUtils;
import org.sagacity.sqltoy.integration.ConnectionFactory;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * 回归(2026-12-23 复核主张1):Oracle IDENTITY 主键的 save/saveAll 走 rejectId 反射(去主键,长N-1),
 * 而 resolveOracleLobBindTypes 原传入含主键全量类型(长N),长度不等即整段跳过 LOB 绑定适配——
 * 大文本仍按 VARCHAR/setString 绑定(旧 ojdbc 有 ORA-01461 风险),二进制仍按 VARBINARY。
 * 主键排末尾(EntityManager fieldList 非主键先入、ID 最后),rejectId 是全量字段前缀,类型前N-1项对齐,
 * 修复后按 fields 长度建数组切 CLOB/BLOB。既有 OracleLobUpdateRealDbTest 实体全为 ASSIGN 主键,未覆盖此路径。
 *
 * <p>结构门禁(无DB恒跑):反射调 resolveOracleLobBindTypes 断言 IDENTITY 前缀场景切 LOB 且匹配案行为不变;
 * 真库(探针缺席跳过):原生 GENERATED AS IDENTITY 表 save/saveAll 写 60000 字节中文 + 40000 字节 BLOB 读回校验。
 */
public class OracleIdentityLobSaveTest {

	private static final String TABLE = "sqltoy_probe_idlob";
	private static final String TABLE_GEN = "sqltoy_probe_idlob_gen";

	private static Connection conn;
	private static DBProfile profile;
	private static SqlToyContext context;
	private static final Dialect dialect = new OracleDialect();
	private static boolean available = false;

	/** IDENTITY 主键 + CLOB(VARCHAR+LONGTEXT映射) + BLOB(VARBINARY+LONGBLOB映射) */
	@Entity(tableName = TABLE)
	public static class IdentityLobVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id(strategy = "identity")
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "CONFIG_SCRIPT", type = java.sql.Types.VARCHAR, nativeType = "LONGTEXT")
		private String configScript;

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

		public String getConfigScript() {
			return configScript;
		}

		public void setConfigScript(String configScript) {
			this.configScript = configScript;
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

	/**
	 * IDENTITY 主键 + 数据库计算列(generatedType) + CLOB/BLOB LOB映射字段。
	 * 计算列在 EntityMeta 元数据中排头部,memoLen 在 save/saveAll 中必须被剔除:
	 * 若仍残留于 fields/types 数组,Oracle 插入虚拟列会立即报 ORA-54013;同时校验
	 * resolveOracleLobBindTypes 按 rejectId 前缀重建类型时不会因计算列计数错位。
	 */
	@Entity(tableName = TABLE_GEN)
	public static class GeneratedLobIdentityVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id(strategy = "identity")
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "CONFIG_SCRIPT", type = java.sql.Types.VARCHAR, nativeType = "LONGTEXT")
		private String configScript;

		@Column(name = "PAYLOAD", type = java.sql.Types.VARBINARY, nativeType = "LONGBLOB")
		private byte[] payload;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		@Column(name = "MEMO_LEN", type = java.sql.Types.INTEGER, defaultValue = "length(memo)", generatedType = GeneratedType.VIRTUAL)
		private Integer memoLen;

		public Integer getId() { return id; }
		public void setId(Integer id) { this.id = id; }
		public String getConfigScript() { return configScript; }
		public void setConfigScript(String configScript) { this.configScript = configScript; }
		public byte[] getPayload() { return payload; }
		public void setPayload(byte[] payload) { this.payload = payload; }
		public String getMemo() { return memo; }
		public void setMemo(String memo) { this.memo = memo; }
		public Integer getMemoLen() { return memoLen; }
		public void setMemoLen(Integer memoLen) { this.memoLen = memoLen; }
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
			conn = DriverManager.getConnection(p.getProperty("url"), p.getProperty("username"), p.getProperty("password"));
		} catch (Exception e) {
			org.junit.jupiter.api.Assumptions.abort("oracle not reachable, skipped: " + e.getMessage());
		}
		profile = DataSourceUtils.getDBProfile(conn);
		context = new SqlToyContext();
		context.setConnectionFactory(new ConnectionFactory() {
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
				} catch (Exception ignore) {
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
			} catch (Exception ignore) {
				// ignore
			}
			try (Statement st = conn.createStatement()) {
				st.execute("drop table " + TABLE_GEN + " purge");
			} catch (Exception ignore) {
				// ignore
			}
			conn.close();
		}
	}

	private static int indexOf(String[] arr, String name) {
		for (int i = 0; i < arr.length; i++) {
			if (arr[i].equalsIgnoreCase(name)) {
				return i;
			}
		}
		throw new IllegalStateException("field absent: " + name);
	}

	private static Integer[] resolve(EntityMeta meta, String[] fields, Integer[] types, int dbType) throws Exception {
		Method m = DialectUtils.class.getDeclaredMethod("resolveOracleLobBindTypes", EntityMeta.class, String[].class,
				Integer[].class, Integer.class);
		m.setAccessible(true);
		return (Integer[]) m.invoke(null, meta, fields, types, Integer.valueOf(dbType));
	}

	/**
	 * 结构门禁:IDENTITY 的 fields=rejectId(短)/types=full(长)前缀对齐场景须切 CLOB/BLOB 且返回长度=fields;
	 * ASSIGN 匹配案行为不变;非 Oracle 原样返回
	 */
	@Test
	public void resolveLobBindTypesHandlesIdentityRejectIdPrefix() throws Exception {
		EntityMeta meta = new SqlToyContext().getEntityMeta(IdentityLobVO.class);
		String[] rejectId = meta.getRejectIdFieldArray(true);
		String[] full = meta.getFieldsArray(true);
		Integer[] fullTypes = meta.getFieldsTypeArray(true);
		assertEquals(full.length - 1, rejectId.length, "单主键排末尾,rejectId 为全量前缀");
		int cs = indexOf(rejectId, "configScript");
		int pl = indexOf(rejectId, "payload");
		int memo = indexOf(rejectId, "memo");

		// IDENTITY:修复前长度不等整段跳过(返回 fullTypes 未切),修复后按前缀对齐切 LOB
		Integer[] identityTypes = resolve(meta, rejectId, fullTypes, DBType.ORACLE);
		assertEquals(rejectId.length, identityTypes.length, "返回长度须与 fields(rejectId) 对齐");
		assertEquals(Integer.valueOf(java.sql.Types.CLOB), identityTypes[cs], "configScript 切 CLOB");
		assertEquals(Integer.valueOf(java.sql.Types.BLOB), identityTypes[pl], "payload 切 BLOB");
		assertEquals(Integer.valueOf(java.sql.Types.VARCHAR), identityTypes[memo], "memo 保持 VARCHAR");

		// ASSIGN 匹配案:fields=full,types=full,行为不变(全量切 LOB,主键类型保留)
		Integer[] assignTypes = resolve(meta, full, fullTypes, DBType.ORACLE);
		assertEquals(full.length, assignTypes.length);
		assertEquals(Integer.valueOf(java.sql.Types.CLOB), assignTypes[indexOf(full, "configScript")]);
		assertEquals(Integer.valueOf(java.sql.Types.BLOB), assignTypes[indexOf(full, "payload")]);
		assertEquals(Integer.valueOf(java.sql.Types.INTEGER), assignTypes[indexOf(full, "id")]);

		// 非 Oracle:原样返回(不做 LOB 切换)
		assertSame(fullTypes, resolve(meta, rejectId, fullTypes, DBType.MYSQL));
	}

	/**
	 * 计算列 + IDENTITY + LOB 组合门禁:计算列在 true 变体中已被剔除,rejectId 前缀仍与类型数组对齐;
	 * 类型数组重建须传回长度=rejectId 且 CLOB/BLOB 正确切换。
	 */
	@Test
	public void generatedColumnKeepsIdentityLobBindArraysAligned() throws Exception {
		EntityMeta meta = new SqlToyContext().getEntityMeta(GeneratedLobIdentityVO.class);
		assertEquals(1, meta.getGeneratedColsCnt(), "一个计算列");
		String[] nonGenerated = meta.getFieldsArray(true);
		Integer[] nonGeneratedTypes = meta.getFieldsTypeArray(true);
		String[] rejectId = meta.getRejectIdFieldArray(true);
		assertEquals(4, nonGenerated.length, "true变体应剔除memoLen: configScript,payload,memo,id");
		assertEquals(nonGenerated.length, nonGeneratedTypes.length, "fields与types(true)同源同长");
		for (String f : nonGenerated) {
			assertTrue(!"memoLen".equalsIgnoreCase(f), "计算列不得出现在写入字段数组: " + f);
		}
		for (String f : rejectId) {
			assertTrue(!"memoLen".equalsIgnoreCase(f), "计算列不得出现在rejectId字段数组: " + f);
		}
		assertEquals(3, rejectId.length, "rejectId = 非主键且非计算列");
		assertEquals(4, nonGenerated.length, "全量(true)含末尾主键");
		assertEquals("id", nonGenerated[nonGenerated.length - 1], "主键仍在末尾");

		Integer[] resolved = resolve(meta, rejectId, nonGeneratedTypes, DBType.ORACLE);
		assertEquals(rejectId.length, resolved.length, "重建结果与rejectId严格对齐");
		assertEquals(Integer.valueOf(java.sql.Types.CLOB), resolved[indexOf(rejectId, "configScript")]);
		assertEquals(Integer.valueOf(java.sql.Types.BLOB), resolved[indexOf(rejectId, "payload")]);
		assertEquals(Integer.valueOf(java.sql.Types.VARCHAR), resolved[indexOf(rejectId, "memo")]);
	}

	/** 真库:IDENTITY save 省略主键由库自增,60000字节中文(CLOB)+40000字节(BLOB)经绑定切换写入并回取主键读回 */
	@Test
	public void identitySaveWritesLongTextAndBlob() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateTable();
		String zh = repeat('中', 20000);
		byte[] bytes = new byte[40000];
		java.util.Arrays.fill(bytes, (byte) 3);
		IdentityLobVO vo = new IdentityLobVO();
		vo.setConfigScript(zh);
		vo.setPayload(bytes);
		vo.setMemo("s1");
		Object id = dialect.save(context, vo, conn, profile, null);
		assertNotNull(id, "IDENTITY save 须回取生成主键");
		assertRow(((Number) id).intValue(), zh, bytes, "s1");
	}

	/** 真库:IDENTITY saveAll 批量自增,多行长文本+BLOB均经绑定切换写入 */
	@Test
	public void identitySaveAllWritesLongTextAndBlob() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateTable();
		String zh = repeat('中', 20000);
		byte[] bytes = new byte[40000];
		java.util.Arrays.fill(bytes, (byte) 4);
		List<IdentityLobVO> rows = new ArrayList<IdentityLobVO>();
		for (int i = 0; i < 2; i++) {
			IdentityLobVO vo = new IdentityLobVO();
			vo.setConfigScript(zh);
			vo.setPayload(bytes);
			vo.setMemo("b" + i);
			rows.add(vo);
		}
		dialect.saveAll(context, rows, 200, null, conn, profile, null, null);
		try (Statement st = conn.createStatement();
				ResultSet rs = st.executeQuery("select config_script, payload, memo from " + TABLE + " order by id")) {
			int count = 0;
			while (rs.next()) {
				assertEquals(zh, rs.getString(1), "saveAll row " + count + " config_script");
				assertTrue(java.util.Arrays.equals(bytes, rs.getBytes(2)), "saveAll row " + count + " payload");
				assertEquals("b" + count, rs.getString(3), "saveAll row " + count + " memo");
				count++;
			}
			assertEquals(2, count, "saveAll 须写入2行");
		}
	}

	/** 真库:计算列+IDENTITY+LOB组合,save/saveAll均不写计算列(设了memoLen也不得入库),LOB长值完整写入 */
	@Test
	public void generatedColumnIdentityLobSaveAndSaveAll() throws Exception {
		assumeTrue(available, "oracle探针环境不可用,跳过");
		recreateGeneratedTable();
		String zh = repeat('中', 20000);
		byte[] bytes = new byte[40000];
		java.util.Arrays.fill(bytes, (byte) 5);
		GeneratedLobIdentityVO vo = new GeneratedLobIdentityVO();
		vo.setConfigScript(zh);
		vo.setPayload(bytes);
		vo.setMemo("g1");
		// 故意赋错值:计算列应在写入字段数组中被剔除,数据库按length(memo)=2生成
		vo.setMemoLen(Integer.valueOf(999));
		Object id = dialect.save(context, vo, conn, profile, null);
		assertNotNull(id, "IDENTITY save回取主键");
		assertGeneratedRow(((Number) id).intValue(), zh, bytes, "g1", 2);
		assertEquals(Integer.valueOf(999), vo.getMemoLen(), "实体侧未被错误回写");

		recreateGeneratedTable();
		List<GeneratedLobIdentityVO> rows = new ArrayList<GeneratedLobIdentityVO>();
		for (int i = 0; i < 2; i++) {
			GeneratedLobIdentityVO row = new GeneratedLobIdentityVO();
			row.setConfigScript(zh);
			row.setPayload(bytes);
			row.setMemo("b" + i);
			row.setMemoLen(Integer.valueOf(888));
			rows.add(row);
		}
		dialect.saveAll(context, rows, 200, null, conn, profile, null, null);
		try (Statement st = conn.createStatement();
				ResultSet rs = st.executeQuery("select config_script, payload, memo, memo_len from " + TABLE_GEN
						+ " order by id")) {
			int count = 0;
			while (rs.next()) {
				assertEquals(zh, rs.getString(1), "saveAll row " + count + " config_script");
				assertTrue(java.util.Arrays.equals(bytes, rs.getBytes(2)), "saveAll row " + count + " payload");
				assertEquals("b" + count, rs.getString(3), "saveAll row " + count + " memo");
				assertEquals(2, rs.getInt(4), "saveAll row " + count + " 计算列由数据库生成");
				count++;
			}
			assertEquals(2, count, "saveAll 须写入2行");
		}
	}

	private static void recreateTable() throws Exception {
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE + " purge");
			} catch (Exception ignore) {
				// 首次不存在
			}
			st.execute("create table " + TABLE + " (id number(10) generated by default as identity primary key, "
					+ "config_script clob, payload blob, memo varchar2(100))");
		}
	}

	private static void recreateGeneratedTable() throws Exception {
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE_GEN + " purge");
			} catch (Exception ignore) {
				// 首次不存在
			}
			st.execute("create table " + TABLE_GEN + " (id number(10) generated by default as identity primary key, "
					+ "config_script clob, payload blob, memo varchar2(100), "
					+ "memo_len number generated always as (length(memo)))");
		}
	}

	private static void assertGeneratedRow(int id, String expectedText, byte[] expectedBytes, String expectedMemo,
			int expectedMemoLen) throws Exception {
		try (PreparedStatement pst = conn.prepareStatement(
				"select config_script, payload, memo, memo_len from " + TABLE_GEN + " where id=?")) {
			pst.setInt(1, id);
			try (ResultSet rs = pst.executeQuery()) {
				assertTrue(rs.next(), "row " + id + " absent");
				assertEquals(expectedText, rs.getString(1), "config_script of row " + id);
				assertTrue(java.util.Arrays.equals(expectedBytes, rs.getBytes(2)), "payload of row " + id);
				assertEquals(expectedMemo, rs.getString(3), "memo of row " + id);
				assertEquals(expectedMemoLen, rs.getInt(4), "computed memo_len of row " + id);
			}
		}
	}

	private static void assertRow(int id, String expectedText, byte[] expectedBytes, String expectedMemo)
			throws Exception {
		try (PreparedStatement pst = conn
				.prepareStatement("select config_script, payload, memo from " + TABLE + " where id=?")) {
			pst.setInt(1, id);
			try (ResultSet rs = pst.executeQuery()) {
				assertTrue(rs.next(), "row " + id + " absent");
				assertEquals(expectedText, rs.getString(1), "config_script of row " + id);
				assertTrue(java.util.Arrays.equals(expectedBytes, rs.getBytes(2)), "payload of row " + id);
				assertEquals(expectedMemo, rs.getString(3), "memo of row " + id);
			}
		}
	}

	private static String repeat(char ch, int len) {
		char[] chars = new char[len];
		java.util.Arrays.fill(chars, ch);
		return new String(chars);
	}
}
