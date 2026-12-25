package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Properties;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;

/**
 * update 2026-12-22 KingbaseES V9(V009R001C010) MySQL兼容模式 + sqltoy方言映射d.kingbase=mysql 真库冒烟:
 * 验证mysql方言链在Kingbase mysql模式下的执行语义(字符串负起点、year/区间加减/日期截断/datediff周与年月分量/
 * to_date ISO格式/extract epoch)。连接配置从target/kingbase-mysql-probe.properties读取(不入库),探针表测完即删。
 *
 * <p>
 * 已知引擎边界:V009R001C010 mysql兼容模式未实现uuid()函数(真库报function uuid() does not exist),
 * 该函数在此模式下无法通过SQL层兜底(真实MySQL依赖原生uuid()),故本用例不断言uuid。
 */
public class KingbaseMysqlModeRealDbSmokeTest {

	private static Connection conn;

	@BeforeAll
	public static void init() throws Exception {
		FunctionUtils.setFunctionConverts(java.util.Arrays.asList("default"));
		File cfg = new File("target/kingbase-mysql-probe.properties");
		if (!cfg.exists()) {
			org.junit.jupiter.api.Assumptions.abort("kingbase mysql-mode probe not configured, skipped: " + cfg.getPath());
		}
		Properties p = new Properties();
		try (InputStream in = new FileInputStream(cfg)) {
			p.load(in);
		}
		Class.forName("com.kingbase8.Driver");
		try {
			conn = DriverManager.getConnection(p.getProperty("url"), p.getProperty("username"),
					p.getProperty("password"));
		} catch (Exception e) {
			org.junit.jupiter.api.Assumptions.abort("kingbase mysql-mode not reachable, skipped: " + e.getMessage());
		}
		try (Statement st = conn.createStatement()) {
			st.execute("drop table if exists sqltoy_probe_t1");
			st.execute("create table sqltoy_probe_t1 (id int primary key, name varchar(100), create_time timestamp)");
			st.execute("insert into sqltoy_probe_t1 values (1,'admin','2026-03-20 10:30:00')");
			st.execute("insert into sqltoy_probe_t1 values (2,'user','2026-03-20 10:30:00')");
		}
	}

	@AfterAll
	public static void destroy() throws Exception {
		if (conn != null) {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table if exists sqltoy_probe_t1");
			} catch (Exception e) {
				// ignore
			}
			conn.close();
		}
	}

	private String convert(String sql) {
		return FunctionUtils.getDialectSql(sql, "mysql");
	}

	private String queryString(String sql) throws Exception {
		try (PreparedStatement pst = conn.prepareStatement(sql); ResultSet rs = pst.executeQuery()) {
			rs.next();
			Object v = rs.getObject(1);
			return v == null ? null : v.toString();
		}
	}

	private double queryDouble(String sql) throws Exception {
		try (PreparedStatement pst = conn.prepareStatement(sql); ResultSet rs = pst.executeQuery()) {
			rs.next();
			return rs.getDouble(1);
		}
	}

	@Test
	public void stringFunctions() throws Exception {
		assertEquals("in", queryString(convert("select substr(name,-2) from sqltoy_probe_t1 where id=1")),
				"mysql方言负起点两参应转case+RIGHT并取末2位");
		assertEquals("mi", queryString(convert("select substr(name,-3,2) from sqltoy_probe_t1 where id=1")),
				"mysql方言负起点三参应转case+LEFT(RIGHT(...))");
		assertEquals("bc", queryString(convert("select substr('\u4e2d\u6587abc',-2) from sqltoy_probe_t1 where id=1")),
				"多字节非空结果：char_length与RIGHT按字符计数");
		assertEquals("\u6587a",
				queryString(convert("select substr('\u4e2d\u6587abc',-4,2) from sqltoy_probe_t1 where id=1")),
				"多字节三参切片与MySQL同值");
		assertNull(queryString(convert("select substr(null,-2) from sqltoy_probe_t1 where id=1")),
				"NULL字符串须保持NULL语义");
		assertNull(queryString(convert("select substr('abc',-5,null) from sqltoy_probe_t1 where id=1")),
				"NULL长度参数须保持NULL语义");
	}

	@Test
	public void dateFunctions() throws Exception {
		assertEquals(2026d, queryDouble(convert("select year(create_time) from sqltoy_probe_t1 where id=1")), 0.001,
				"year应转EXTRACT(YEAR FROM ...)执行");
		assertTrue(queryString(convert("select add_months(create_time,2) from sqltoy_probe_t1 where id=1"))
				.startsWith("2026-05-20"), "add_months区间字面量须带引号且月末钳制");
		assertTrue(queryString(convert("select date_add(create_time, INTERVAL 1 MONTH) from sqltoy_probe_t1 where id=1"))
				.startsWith("2026-04-20"), "date_add字面量周期间隔带引号执行");
		assertTrue(queryString(convert("select date_sub(create_time, INTERVAL 3 DAY) from sqltoy_probe_t1 where id=1"))
				.startsWith("2026-03-17"), "date_sub负向字面量区间带引号执行");
		assertTrue(queryString(convert("select dateadd(week,1,create_time) from sqltoy_probe_t1 where id=1"))
				.startsWith("2026-03-27"), "WEEK单位按7天折算DAY兼容Kingbase");
		assertTrue(queryString(convert("select to_date('2026-03-20','yyyy-MM-dd') from sqltoy_probe_t1 where id=1"))
				.startsWith("2026-03-20"), "ISO日期格式to_date转CAST AS DATE");
	}

	@Test
	public void truncAndDateDiffFunctions() throws Exception {
		assertTrue(queryString(convert("select trunc(create_time,'Q') from sqltoy_probe_t1 where id=1"))
				.startsWith("2026-01-01"), "季度截断跨兼容形态");
		assertTrue(queryString(convert("select trunc(create_time,'IW') from sqltoy_probe_t1 where id=1"))
				.startsWith("2026-03-16"), "ISO周截断跨兼容形态");
		assertEquals(3d, queryDouble(convert(
				"select datediff(week,'2026-03-02','2026-03-23') from sqltoy_probe_t1 where id=1")), 0.001,
				"周差按DIV整数截断");
		assertEquals(0d, queryDouble(convert("select datediff(year,create_time,create_time) from sqltoy_probe_t1 where id=1")),
				0.001, "年分量差列形态");
		assertEquals(0d, queryDouble(convert("select datediff(month,create_time,create_time) from sqltoy_probe_t1 where id=1")),
				0.001, "月分量差列形态");
		// 列/表达式月数、周数与负向日数走TIMESTAMPADD(Kingbase mysql模式拒绝INTERVAL后接表达式)
		assertTrue(queryString(convert("select dateadd(week,id,create_time) from sqltoy_probe_t1 where id=1"))
				.startsWith("2026-03-27"), "动态周数");
		assertTrue(queryString(convert("select add_months(create_time,id) from sqltoy_probe_t1 where id=1"))
				.startsWith("2026-04-20"), "动态月数");
		assertTrue(queryString(
				convert("select date_add(create_time, INTERVAL id DAY) from sqltoy_probe_t1 where id=1"))
				.startsWith("2026-03-21"), "动态天数");
		assertTrue(queryString(
				convert("select date_sub(create_time, INTERVAL id DAY) from sqltoy_probe_t1 where id=1"))
				.startsWith("2026-03-19"), "动态负向天数");
	}

	@Test
	public void negativeSubstrUsesCharacterLength() throws Exception {
		// KingbaseES mysql兼容模式需走CASE+RIGHT,多字节字符仍按字符数判断
		assertEquals("", queryString(convert("select substr('\u4e2d\u6587',-3) from sqltoy_probe_t1 where id=1")));
		assertEquals("", queryString(convert("select substr('\u4e2d\u6587',-3,1) from sqltoy_probe_t1 where id=1")));
	}

	@Test
	public void extractEpoch() throws Exception {
		assertEquals(37.25, queryDouble(convert(
				"select extract(epoch from (timestamp '2026-12-21 10:00:37.25' - timestamp '2026-12-21 10:00:00')) from sqltoy_probe_t1 where id=1")),
				0.0001, "mysql方言timestampdiff微秒差保留小数秒");
	}
}
