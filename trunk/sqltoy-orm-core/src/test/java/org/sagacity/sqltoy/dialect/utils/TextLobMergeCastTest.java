package org.sagacity.sqltoy.dialect.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.model.FieldMeta;
import org.sagacity.sqltoy.dialect.Dialect;
import org.sagacity.sqltoy.dialect.impl.DB2Dialect;
import org.sagacity.sqltoy.dialect.impl.H2Dialect;
import org.sagacity.sqltoy.dialect.impl.OpenGaussDialect;
import org.sagacity.sqltoy.dialect.impl.PostgreSqlDialect;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * 回归(2026-12-23 第二批复核):
 * 1) H2 的文本LOB映射 @Column(type=VARCHAR,length=65535,nativeType=LONGTEXT) merge using-select
 *    曾按 VARCHAR(length) 定型,H2 真库 saveOrUpdate 静默截断到65535/Integer.MAX_VALUE精度报错;
 * 2) jdbcType=OTHER + nativeType=LONGTEXT/TEXT 曾落 else 原样 cast(? as LONGTEXT),PG/openGauss/DB2
 *    在 prepare 阶段报类型不存在。
 * 本测试断言各方言 helper 产物与DDL同口径,并在H2/PG/openGauss/DB2真库/内存库执行 saveOrUpdate。
 */
public class TextLobMergeCastTest {

	private static final String TABLE = "sqltoy_probe_textlob";

	@Entity(tableName = TABLE)
	public static class TextLenVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.VARCHAR, length = 32)
		private String id;

		@Column(name = "CONFIG_SCRIPT", type = java.sql.Types.VARCHAR, length = 65535, nativeType = "LONGTEXT")
		private String configScript;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		public String getId() { return id; }
		public void setId(String id) { this.id = id; }
		public String getConfigScript() { return configScript; }
		public void setConfigScript(String configScript) { this.configScript = configScript; }
		public String getMemo() { return memo; }
		public void setMemo(String memo) { this.memo = memo; }
	}

	@Entity(tableName = TABLE)
	public static class TextMaxVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.VARCHAR, length = 32)
		private String id;

		@Column(name = "CONFIG_SCRIPT", type = java.sql.Types.VARCHAR, length = 2147483647, nativeType = "LONGTEXT")
		private String configScript;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		public String getId() { return id; }
		public void setId(String id) { this.id = id; }
		public String getConfigScript() { return configScript; }
		public void setConfigScript(String configScript) { this.configScript = configScript; }
		public String getMemo() { return memo; }
		public void setMemo(String memo) { this.memo = memo; }
	}

	@Entity(tableName = TABLE)
	public static class OtherTextVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.VARCHAR, length = 32)
		private String id;

		@Column(name = "CONFIG_SCRIPT", type = java.sql.Types.OTHER, nativeType = "LONGTEXT")
		private String configScript;

		@Column(name = "MEMO", type = java.sql.Types.VARCHAR, length = 100)
		private String memo;

		public String getId() { return id; }
		public void setId(String id) { this.id = id; }
		public String getConfigScript() { return configScript; }
		public void setConfigScript(String configScript) { this.configScript = configScript; }
		public String getMemo() { return memo; }
		public void setMemo(String memo) { this.memo = memo; }
	}

	private static FieldMeta fm(int jdbcType, String nativeType, int length) {
		FieldMeta f = new FieldMeta();
		f.setType(jdbcType);
		f.setNativeType(nativeType);
		f.setLength(length);
		return f;
	}

	private static String wrap(String dialect, FieldMeta f) {
		StringBuilder sb = new StringBuilder();
		if ("opengauss".equals(dialect)) {
			DBProfile og = new DBProfile("jdbc:opengauss://localhost:5432/postgres", "opengauss", DBType.OPENGAUSS,
					"openGauss", 5, null, null, false);
			OpenGaussDialectUtils.wrapSelectFields(sb, "CONFIG_SCRIPT", f, og);
		} else if ("postgresql".equals(dialect)) {
			PostgreSqlDialectUtils.wrapSelectFields(sb, "CONFIG_SCRIPT", f);
		} else if ("db2".equals(dialect)) {
			DB2DialectUtils.wrapSelectFields(sb, "CONFIG_SCRIPT", f);
		} else if ("h2".equals(dialect)) {
			H2DialectUtils.wrapSelectFields(sb, "CONFIG_SCRIPT", f);
		}
		return sb.toString();
	}

	/** 结构门禁:文本LOB nativeType优先于VARCHAR(length)与else原样nativeType cast */
	@Test
	public void textLobMergeCastMatchesDdlTarget() {
		for (int length : new int[] { 65535, Integer.MAX_VALUE }) {
			for (String d : new String[] { "postgresql", "opengauss" }) {
				assertEquals("cast(? as text) as CONFIG_SCRIPT",
						wrap(d, fm(java.sql.Types.VARCHAR, "LONGTEXT", length)), d + " len=" + length);
			}
			assertEquals("cast(? as CLOB) as CONFIG_SCRIPT",
					wrap("h2", fm(java.sql.Types.VARCHAR, "LONGTEXT", length)), "h2 len=" + length);
			assertEquals("? as CONFIG_SCRIPT", wrap("db2", fm(java.sql.Types.VARCHAR, "LONGTEXT", length)),
					"db2 len=" + length);
		}
		for (String nativeType : new String[] { "LONGTEXT", "TEXT", "NCLOB" }) {
			assertEquals("cast(? as text) as CONFIG_SCRIPT",
					wrap("postgresql", fm(java.sql.Types.OTHER, nativeType, 0)), "pg " + nativeType);
			assertEquals("cast(? as text) as CONFIG_SCRIPT",
					wrap("opengauss", fm(java.sql.Types.OTHER, nativeType, 0)), "og " + nativeType);
			assertEquals("? as CONFIG_SCRIPT", wrap("db2", fm(java.sql.Types.OTHER, nativeType, 0)),
					"db2 " + nativeType);
			assertEquals("cast(? as CLOB) as CONFIG_SCRIPT",
					wrap("h2", fm(java.sql.Types.OTHER, nativeType, 0)), "h2 " + nativeType);
		}
		// 普通 VARCHAR(100) 不误伤
		assertEquals("cast(? as VARCHAR(100)) as CONFIG_SCRIPT",
				wrap("h2", fm(java.sql.Types.VARCHAR, "varchar(100)", 100)));
		assertEquals("? as CONFIG_SCRIPT", wrap("postgresql", fm(java.sql.Types.VARCHAR, "varchar(100)", 100)));
	}

	private static void recreate(Connection conn, String colType) throws Exception {
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE);
			} catch (Exception ignore) {
				// 首次不存在
			}
			st.execute("create table " + TABLE + " (ID varchar(32) not null primary key, CONFIG_SCRIPT " + colType
					+ ", MEMO varchar(100))");
		}
	}

	private static String readConfig(Connection conn, String id) throws Exception {
		try (PreparedStatement ps = conn.prepareStatement("select CONFIG_SCRIPT from " + TABLE + " where ID=?")) {
			ps.setString(1, id);
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? rs.getString(1) : null;
			}
		}
	}

	private static String readMemo(Connection conn, String id) throws Exception {
		try (PreparedStatement ps = conn.prepareStatement("select MEMO from " + TABLE + " where ID=?")) {
			ps.setString(1, id);
			try (ResultSet rs = ps.executeQuery()) {
				return rs.next() ? rs.getString(1) : null;
			}
		}
	}

	/** H2 真库:H2建CLOB,65535与Integer.MAX_VALUE两种quickvo长度均写100000字符不截断,matched null保留原值 */
	@Test
	public void h2TextLobWithLengthDoesNotTruncate() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:textloblen;DB_CLOSE_DELAY=-1", "sa", "")) {
			recreate(conn, "CLOB");
			DBProfile profile = DataSourceUtils.getDBProfile(conn);
			SqlToyContext context = new SqlToyContext();
			H2Dialect dialect = new H2Dialect();
			String big = repeatText("a", 100000);
			TextLenVO len = new TextLenVO();
			len.setId("len");
			len.setConfigScript(big);
			len.setMemo("len");
			dialect.saveOrUpdate(context, len, null, conn, profile, null, null);
			assertEquals(big, readConfig(conn, "len"), "VARCHAR(65535)+LONGTEXT must not truncate on H2");
			TextMaxVO max = new TextMaxVO();
			max.setId("max");
			max.setConfigScript(big);
			max.setMemo("max");
			dialect.saveOrUpdate(context, max, null, conn, profile, null, null);
			assertEquals(big, readConfig(conn, "max"), "VARCHAR(Integer.MAX_VALUE)+LONGTEXT must not error/truncate on H2");
			TextLenVO keep = new TextLenVO();
			keep.setId("len");
			keep.setMemo("keep");
			dialect.saveOrUpdate(context, keep, null, conn, profile, null, null);
			assertEquals(big, readConfig(conn, "len"), "matched null must keep long text");
			assertEquals("keep", readMemo(conn, "len"));
			// OTHER + 文本LOB在H2同样走CLOB
			OtherTextVO other = new OtherTextVO();
			other.setId("other");
			other.setConfigScript(big);
			other.setMemo("other");
			dialect.saveOrUpdate(context, other, null, conn, profile, null, null);
			assertEquals(big, readConfig(conn, "other"), "OTHER+LONGTEXT on H2");
		}
	}

	private static Connection connect(String probeFile, String driver) throws Exception {
		File cfg = new File("target/" + probeFile);
		if (!cfg.exists()) {
			return null;
		}
		Properties p = new Properties();
		try (InputStream in = new FileInputStream(cfg)) {
			p.load(in);
		}
		try {
			Class.forName(driver);
			return DriverManager.getConnection(p.getProperty("url"), p.getProperty("username"), p.getProperty("password"));
		} catch (Throwable e) {
			return null;
		}
	}

	/** 真库:jdbcType=OTHER + nativeType=LONGTEXT 在PG/openGauss/DB2走saveOrUpdate insert/matched null */
	@Test
	public void otherTextLobSaveOrUpdateOnRealDbs() throws Exception {
		runOther("pg-probe.properties", "org.postgresql.Driver", "text", new PostgreSqlDialect());
		runOther("opengauss-probe.properties", "org.opengauss.Driver", "text", new OpenGaussDialect());
		runOther("db2-probe.properties", "com.ibm.db2.jcc.DB2Driver", "CLOB", new DB2Dialect());
	}

	private static void runOther(String probeFile, String driver, String colType, Dialect dialect) throws Exception {
		Connection conn = connect(probeFile, driver);
		if (conn == null) {
			return;
		}
		try {
			recreate(conn, colType);
			DBProfile profile = DataSourceUtils.getDBProfile(conn);
			SqlToyContext context = new SqlToyContext();
			String big = repeatText("中", 20000);
			OtherTextVO vo = new OtherTextVO();
			vo.setId("a");
			vo.setConfigScript(big);
			vo.setMemo("ins");
			dialect.saveOrUpdate(context, vo, null, conn, profile, null, null);
			assertEquals(big, readConfig(conn, "a"), probeFile + " insert");
			OtherTextVO keep = new OtherTextVO();
			keep.setId("a");
			keep.setMemo("null-keep");
			dialect.saveOrUpdate(context, keep, null, conn, profile, null, null);
			assertEquals(big, readConfig(conn, "a"), probeFile + " matched null keeps long text");
			assertEquals("null-keep", readMemo(conn, "a"), probeFile + " memo");
			// VARCHAR(length)+LONGTEXT在真库同样走目标文本LOB口径,不得被VARCHAR(length)截断
			String ascii = repeatText("a", 100000);
			TextLenVO len = new TextLenVO();
			len.setId("len");
			len.setConfigScript(ascii);
			len.setMemo("len");
			dialect.saveOrUpdate(context, len, null, conn, profile, null, null);
			assertEquals(ascii, readConfig(conn, "len"), probeFile + " VARCHAR(65535)+LONGTEXT");
		} finally {
			try (Statement st = conn.createStatement()) {
				try {
					st.execute("drop table " + TABLE);
				} catch (Exception ignore) {
					// ignore
				}
			}
			conn.close();
		}
	}

	// jre8同步适配:String.repeat(JDK11)改循环拼接
	private static String repeatText(String text, int count) {
		StringBuilder sb = new StringBuilder(text.length() * Math.max(count, 0));
		for (int i = 0; i < count; i++) {
			sb.append(text);
		}
		return sb.toString();
	}
}
