package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Properties;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;

/**
 * 回归(2026-12-23 复核主张3①):SQLServer 两参 substr(s,n) 转 substring(s,n,2147483647)。
 * 原 len(s) 三参形态二次引用 args[0],?串复制(substr(?,2)1->2、substr(?,?)2->3)破坏 JDBC 按位绑定;
 * 改 int 上限常量长度( substring 长度参数为 int,常量表达"从n到末尾",三参全版本2008+恒支持),
 * 常量不引用 args[0],无守卫无复制。负起点 substr(?, -n) 罕见 edge 仍挂基线(见 FunctionMatrixInvariantTest)。
 * 连接配置从 target/sqlserver-probe.properties 读取(不入库),缺席时真库用例跳过,结构断言恒跑。
 */
public class SqlServerSubstrTwoArgRealDbTest {

	private static final String TABLE = "sqltoy_probe_substr";
	private static Connection conn;
	private static boolean available = false;

	@BeforeAll
	public static void init() throws Exception {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
		File cfg = new File("target/sqlserver-probe.properties");
		if (!cfg.exists()) {
			return;
		}
		Properties p = new Properties();
		try (InputStream in = new FileInputStream(cfg)) {
			p.load(in);
		}
		try {
			Class.forName("com.microsoft.sqlserver.jdbc.SQLServerDriver");
			conn = DriverManager.getConnection(p.getProperty("url"), p.getProperty("username"), p.getProperty("password"));
			available = true;
		} catch (Exception e) {
			org.junit.jupiter.api.Assumptions.abort("sqlserver not reachable, skipped: " + e.getMessage());
		}
	}

	@AfterAll
	public static void destroy() throws Exception {
		if (conn != null) {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table " + TABLE);
			} catch (Exception ignore) {
				// ignore
			}
			conn.close();
		}
	}

	private static String c(String sql) {
		return FunctionUtils.getDialectSql(sql, "sqlserver");
	}

	private static int q(String s) {
		int n = 0;
		for (int i = 0; i < s.length(); i++) {
			if (s.charAt(i) == '?') {
				n++;
			}
		}
		return n;
	}

	/** 结构门禁:两参转常量长度三参,?守恒,不再含 len(二次引用) */
	@Test
	public void twoArgSubstrConvertsToConstantLengthThreeArg() {
		assertEquals("select substring(?,2,2147483647) from t", c("select substr(?,2) from t"));
		assertEquals("select substring(?,?,2147483647) from t", c("select substr(?,?) from t"));
		assertEquals("select substring(name,2,2147483647) from t", c("select substr(name,2) from t"));
		// 三参形态不受影响
		assertEquals("select substring(name,2,3) from t", c("select substr(name,2,3) from t"));
		for (String sql : new String[] { "select substr(?,2) from t", "select substr(?,?) from t",
				"select substr(name,2) from t" }) {
			String out = c(sql);
			assertEquals(q(sql), q(out), "占位符守恒: " + sql);
			assertFalse(out.contains("len("), "不得二次引用 args[0]: " + out);
		}
	}

	/** 真库:常量长度三参绑定正确(?=1/2)、短串与 varchar(max) 长串"从n到末尾"语义与 len(s) 等价 */
	@Test
	public void constantLengthBindsAndPreservesRestSemantics() throws Exception {
		assumeTrue(available, "sqlserver探针环境不可用,跳过");
		// ?串两参:绑定 admin -> dmin
		try (PreparedStatement ps = conn.prepareStatement(c("select substr(?,2)"))) {
			ps.setString(1, "admin");
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("dmin", rs.getString(1));
			}
		}
		// ?串+?起点两参:绑定 admin,2 -> dmin
		try (PreparedStatement ps = conn.prepareStatement(c("select substr(?,?)"))) {
			ps.setString(1, "admin");
			ps.setInt(2, 2);
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("dmin", rs.getString(1));
			}
		}
		// 列形态 + varchar(max) 长串不截断(20000 -> 从2取余 = 19999)
		try (Statement st = conn.createStatement()) {
			try {
				st.execute("drop table " + TABLE);
			} catch (Exception ignore) {
				// 首次不存在
			}
			st.execute("create table " + TABLE + " (id int primary key, name varchar(max))");
			st.execute("insert into " + TABLE + " values (1,'admin')");
			st.execute("insert into " + TABLE + " values (2,replicate(cast('x' as varchar(max)),20000))");
		}
		try (Statement st = conn.createStatement();
				ResultSet rs = st.executeQuery(c("select substr(name,2) from " + TABLE + " where id=1"))) {
			assertTrue(rs.next());
			assertEquals("dmin", rs.getString(1));
		}
		try (Statement st = conn.createStatement();
				ResultSet rs = st.executeQuery(c("select len(substr(name,2)) from " + TABLE + " where id=2"))) {
			assertTrue(rs.next());
			assertEquals(19999, rs.getInt(1), "varchar(max)20000 从2取余须19999,常量长度不截断");
		}
	}
}