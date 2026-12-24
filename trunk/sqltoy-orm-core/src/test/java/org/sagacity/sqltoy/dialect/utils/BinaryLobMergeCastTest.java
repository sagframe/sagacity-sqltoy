package org.sagacity.sqltoy.dialect.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.Serializable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Properties;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.model.FieldMeta;
import org.sagacity.sqltoy.dialect.Dialect;
import org.sagacity.sqltoy.dialect.impl.DB2Dialect;
import org.sagacity.sqltoy.dialect.impl.DMDialect;
import org.sagacity.sqltoy.dialect.impl.H2Dialect;
import org.sagacity.sqltoy.dialect.impl.OpenGaussDialect;
import org.sagacity.sqltoy.dialect.impl.PostgreSqlDialect;
import org.sagacity.sqltoy.integration.ConnectionFactory;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.NativeTypeUtils;

/**
 * 回归(2026-12-23 复核主张2):二进制LOB(nativeType=blob/longblob/mediumblob/tinyblob,quickvo按mysql源
 * 生成,jdbcType常VARBINARY/LONGVARBINARY)的 merge using-select cast 必须与DDL同口径翻译为目标库类型
 * (pg系→bytea、dm/db2/h2→BLOB),不能落else原样 cast(? as LONGBLOB)——后者在pg/openGauss报type不存在、
 * db2报SQLCODE=-204、dm报无效数据类型(真库实证),saveOrUpdate/saveOrUpdateAll/saveAllIgnoreExist prepare即失败。
 *
 * <p>结构门禁(无DB恒跑):直接调各方言 wrapSelectFields 断言产物;真库DML(探针缺席自动跳过):
 * 建目标类型列后 saveOrUpdate 走 insert/matched/null弹性 三分支并读回字节校验。
 */
public class BinaryLobMergeCastTest {

	private static final String TABLE = "sqltoy_probe_binlob";

	/** quickvo按mysql LONGBLOB源生成:jdbcType=VARBINARY + nativeType=LONGBLOB,目标库实际列为bytea/BLOB */
	@Entity(tableName = TABLE)
	public static class BinaryLobVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.VARCHAR, length = 32)
		private String id;

		@Column(name = "PAYLOAD", type = java.sql.Types.VARBINARY, nativeType = "LONGBLOB")
		private byte[] payload;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		public String getId() {
			return id;
		}

		public void setId(String id) {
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

	/** jdbcType=BINARY(byte[]未显式type时的默认映射) + nativeType=LONGBLOB, DDL同样映射目标BLOB/BYTEA */
	@Entity(tableName = TABLE)
	public static class BinaryJdbcVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.VARCHAR, length = 32)
		private String id;

		@Column(name = "PAYLOAD", type = java.sql.Types.BINARY, nativeType = "LONGBLOB")
		private byte[] payload;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		public String getId() {
			return id;
		}

		public void setId(String id) {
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

	private static FieldMeta fm(int jdbcType, String nativeType) {
		FieldMeta f = new FieldMeta();
		f.setType(jdbcType);
		f.setNativeType(nativeType);
		return f;
	}

	private static String wrap(String dialect, FieldMeta f) {
		StringBuilder sb = new StringBuilder();
		if ("opengauss".equals(dialect)) {
			DBProfile og = new DBProfile("jdbc:opengauss://localhost:5432/postgres", "opengauss", DBType.OPENGAUSS,
					"openGauss", 5, null, null, false);
			OpenGaussDialectUtils.wrapSelectFields(sb, "PAYLOAD", f, og);
		} else if ("postgresql".equals(dialect)) {
			PostgreSqlDialectUtils.wrapSelectFields(sb, "PAYLOAD", f);
		} else if ("db2".equals(dialect)) {
			DB2DialectUtils.wrapSelectFields(sb, "PAYLOAD", f);
		} else if ("dm".equals(dialect)) {
			DMDialectUtils.wrapSelectFields(sb, "PAYLOAD", f);
		} else if ("h2".equals(dialect)) {
			H2DialectUtils.wrapSelectFields(sb, "PAYLOAD", f);
		}
		return sb.toString();
	}

	/**
	 * 结构门禁:VARBINARY/LONGVARBINARY/OTHER + blob族nativeType 的 merge cast 按目标方言定型,
	 * 绝不原样透传 LONGBLOB/MEDIUMBLOB/TINYBLOB(与DDL binaryLobDdlType同口径)
	 */
	@Test
	public void binaryLobMergeCastMatchesDdlTarget() {
		// pg系→bytea
		for (String d : new String[] { "postgresql", "opengauss" }) {
			for (int jt : new int[] { java.sql.Types.VARBINARY, java.sql.Types.LONGVARBINARY, java.sql.Types.OTHER,
					java.sql.Types.BINARY }) {
				for (String nt : new String[] { "LONGBLOB", "mediumblob", "TINYBLOB", "blob" }) {
					String out = wrap(d, fm(jt, nt));
					assertEquals("cast(? as bytea) as PAYLOAD", out, d + " jt=" + jt + " nt=" + nt);
				}
			}
		}
		// dm/h2→cast BLOB
		for (String d : new String[] { "dm", "h2" }) {
			for (int jt : new int[] { java.sql.Types.VARBINARY, java.sql.Types.LONGVARBINARY, java.sql.Types.BINARY }) {
				String out = wrap(d, fm(jt, "LONGBLOB"));
				assertEquals("cast(? as BLOB) as PAYLOAD", out, d + " jt=" + jt);
			}
		}
		// db2→裸?(与BLOB分支一致)
		for (int jt : new int[] { java.sql.Types.VARBINARY, java.sql.Types.LONGVARBINARY, java.sql.Types.BINARY }) {
			assertEquals("? as PAYLOAD", wrap("db2", fm(jt, "LONGBLOB")), "db2 jt=" + jt);
		}
		// 判定精度:仅nativeType blob族归二进制LOB,小二进制/RAW不误伤(与DDL isBinaryLob(nativeType,null)同口径)
		assertTrue(NativeTypeUtils.isBinaryLob("LONGBLOB", null));
		assertTrue(NativeTypeUtils.isBinaryLob("mediumblob", null));
		assertFalse(NativeTypeUtils.isBinaryLob("RAW(16)", null), "显式RAW不属blob族");
		assertFalse(NativeTypeUtils.isBinaryLob("varbinary(100)", null));
		assertFalse(NativeTypeUtils.isBinaryLob(null, null));
		assertFalse(NativeTypeUtils.isBinaryLob("", null));
	}

	/** 真库DML:各目标库建bytea/BLOB列后saveOrUpdate三分支(insert/matched赋值/matched null弹性)读回校验 */
	@Test
	public void saveOrUpdateBinaryLobOnRealDbs() throws Exception {
		// pg(5433 vanilla)/openGauss(5432)/dm/db2 探针 + h2内存
		runRealDb("pg-probe.properties", "org.postgresql.Driver", new PostgreSqlDialect(), "bytea");
		runRealDb("opengauss-probe.properties", "org.opengauss.Driver", new OpenGaussDialect(), "bytea");
		runRealDb("dm-probe.properties", "dm.jdbc.driver.DmDriver", new DMDialect(), "BLOB");
		runRealDb("db2-probe.properties", "com.ibm.db2.jcc.DB2Driver", new DB2Dialect(), "BLOB");
		runH2();
	}

	private static void runH2() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:binlob;DB_CLOSE_DELAY=-1", "sa", "")) {
			DBProfile profile = DataSourceUtils.getDBProfile(conn);
			SqlToyContext context = context();
			createTable(conn, "BLOB");
			exercise(context, new H2Dialect(), conn, profile, "h2");
			exerciseJdbcBinary(context, new H2Dialect(), conn, profile, "h2");
		}
	}

	private static void runRealDb(String probeFile, String driver, Dialect dialect, String colType) throws Exception {
		File cfg = new File("target/" + probeFile);
		if (!cfg.exists()) {
			return;
		}
		Properties p = new Properties();
		try (InputStream in = new FileInputStream(cfg)) {
			p.load(in);
		}
		Connection conn;
		try {
			Class.forName(driver);
			conn = DriverManager.getConnection(p.getProperty("url"), p.getProperty("username"), p.getProperty("password"));
		} catch (Throwable e) {
			return; // 探针环境不可用,跳过该库
		}
		try {
			DBProfile profile = DataSourceUtils.getDBProfile(conn);
			createTable(conn, colType);
			exercise(context(), dialect, conn, profile, probeFile);
			exerciseJdbcBinary(context(), dialect, conn, profile, probeFile);
		} finally {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table " + TABLE);
			} catch (Exception ignore) {
				// ignore
			}
			conn.close();
		}
	}

	private static SqlToyContext context() {
		SqlToyContext context = new SqlToyContext();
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
		return context;
	}

	private static void createTable(Connection conn, String colType) throws Exception {
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE);
			} catch (Exception ignore) {
				// 首次不存在
			}
			// DB2 主键列须显式 NOT NULL(SQLCODE=-542),其余库亦兼容
			st.execute("create table " + TABLE + " (id varchar(32) not null primary key, payload " + colType
					+ ", memo varchar(100))");
		}
	}

	/** insert分支(新主键)→matched赋值→matched null弹性保留,逐分支读回字节校验 */
	private static void exercise(SqlToyContext context, Dialect dialect, Connection conn, DBProfile profile, String label)
			throws Exception {
		byte[] big = new byte[40000];
		java.util.Arrays.fill(big, (byte) 7);
		// insert分支:merge using-select 的 cast 在此 prepare,缺陷形态 cast(? as LONGBLOB) 会直接报错
		BinaryLobVO ins = new BinaryLobVO();
		ins.setId("a");
		ins.setPayload(big);
		ins.setMemo("ins");
		dialect.saveOrUpdate(context, ins, null, conn, profile, null, null);
		assertPayload(conn, "a", big, "ins", label + " insert");

		// matched赋值:更新为新字节
		byte[] upd = new byte[10000];
		java.util.Arrays.fill(upd, (byte) 9);
		BinaryLobVO m = new BinaryLobVO();
		m.setId("a");
		m.setPayload(upd);
		m.setMemo("upd");
		dialect.saveOrUpdate(context, m, null, conn, profile, null, null);
		assertPayload(conn, "a", upd, "upd", label + " matched-assign");

		// matched null弹性:payload为null保留原值,memo更新
		BinaryLobVO n = new BinaryLobVO();
		n.setId("a");
		n.setMemo("null-keep");
		dialect.saveOrUpdate(context, n, null, conn, profile, null, null);
		assertPayload(conn, "a", upd, "null-keep", label + " matched-null");
	}

	private static void exerciseJdbcBinary(SqlToyContext context, Dialect dialect, Connection conn, DBProfile profile,
			String label) throws Exception {
		byte[] big = new byte[40000];
		java.util.Arrays.fill(big, (byte) 11);
		BinaryJdbcVO ins = new BinaryJdbcVO();
		ins.setId("b");
		ins.setPayload(big);
		ins.setMemo("jdbc-ins");
		dialect.saveOrUpdate(context, ins, null, conn, profile, null, null);
		assertPayload(conn, "b", big, "jdbc-ins", label + " jdbc-BINARY insert");
		byte[] upd = new byte[10000];
		java.util.Arrays.fill(upd, (byte) 12);
		BinaryJdbcVO m = new BinaryJdbcVO();
		m.setId("b");
		m.setPayload(upd);
		m.setMemo("jdbc-upd");
		dialect.saveOrUpdate(context, m, null, conn, profile, null, null);
		assertPayload(conn, "b", upd, "jdbc-upd", label + " jdbc-BINARY matched-assign");
		BinaryJdbcVO n = new BinaryJdbcVO();
		n.setId("b");
		n.setMemo("jdbc-null-keep");
		dialect.saveOrUpdate(context, n, null, conn, profile, null, null);
		assertPayload(conn, "b", upd, "jdbc-null-keep", label + " jdbc-BINARY matched-null");
	}

	private static void assertPayload(Connection conn, String id, byte[] expected, String memo, String msg)
			throws Exception {
		try (PreparedStatement pst = conn.prepareStatement("select payload, memo from " + TABLE + " where id=?")) {
			pst.setString(1, id);
			try (ResultSet rs = pst.executeQuery()) {
				assertTrue(rs.next(), msg + ": row absent");
				byte[] bytes = rs.getBytes(1);
				assertTrue(java.util.Arrays.equals(expected, bytes),
						msg + ": payload mismatch (len=" + (bytes == null ? -1 : bytes.length) + ")");
				assertEquals(memo, rs.getString(2), msg + ": memo");
			}
		}
	}
}
