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
import java.sql.Timestamp;
import java.util.Properties;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyThreadDataHolder;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils;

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

	/**
	 * 本用例直接调用FunctionUtils(不经过processDataSource),按生产执行语义构造
	 * 有效的连接档案(dialect=mysql覆盖,realDBType/realDialect保留Kingbase探测事实)供函数转换识别真实库
	 */
	private static DBProfile effectiveProfile;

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
		effectiveProfile = DataSourceUtils.getDBProfile(conn).asEffective(DataSourceUtils.DBType.MYSQL, "mysql");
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
		DBProfile previous = SqlToyThreadDataHolder.getDBProfile();
		try {
			SqlToyThreadDataHolder.setDBProfile(effectiveProfile);
			return FunctionUtils.getDialectSql(sql, "mysql");
		} finally {
			if (previous == null) {
				SqlToyThreadDataHolder.clearDBProfile();
			} else {
				SqlToyThreadDataHolder.setDBProfile(previous);
			}
		}
	}

	/** 开发源写法已带单引号单位/已CAST时,Kingbase连接档案下转换结果不重复加引号/不重复CAST */
	@Test
	public void quotedUnitAndCastIdempotenceForKingbaseMysql() {
		DBProfile previous = SqlToyThreadDataHolder.getDBProfile();
		SqlToyThreadDataHolder.setDBProfile(effectiveProfile);
		try {
			assertEquals("select TIMESTAMPADD('WEEK', (1+0), create_time) from t",
					FunctionUtils.getDialectSql("select dateadd('week', 1+0, create_time) from t", "mysql"));
			assertEquals("select DATE_ADD(create_time, INTERVAL '1' DAY) from t",
					FunctionUtils.getDialectSql("select date_add(create_time, INTERVAL '1' DAY) from t", "mysql"));
			assertEquals("select timestampdiff('HOUR','2026-03-20 10:30:00','2026-03-21 10:30:00') from t",
					FunctionUtils.getDialectSql(
							"select datediff('hour','2026-03-20 10:30:00','2026-03-21 10:30:00') from t", "mysql"));
			assertEquals("select FROM_DAYS(TO_DAYS(CAST(create_time AS DATE)) - WEEKDAY(CAST(create_time AS DATE))) from t",
					FunctionUtils.getDialectSql("select trunc(create_time,'IW') from t", "mysql"));
			assertEquals("select FROM_DAYS(TO_DAYS(CAST(create_time AS DATE)) - WEEKDAY(CAST(create_time AS DATE))) from t",
					FunctionUtils.getDialectSql("select trunc(CAST(create_time AS DATE),'IW') from t", "mysql"));
			// 位置占位符安全:不复制/颠倒?参数
			assertEquals("select (-timestampdiff('MICROSECOND',?,?) * 0.000001) from t",
					FunctionUtils.getDialectSql("select extract(epoch from (? - ?)) from t", "mysql"));
			assertEquals("select trunc(CAST(? AS DATE),'IW') from t",
					FunctionUtils.getDialectSql("select trunc(?, 'IW') from t", "mysql"));
			assertEquals("select trunc(CAST(? AS DATE),'Q') from t",
					FunctionUtils.getDialectSql("select trunc(?, 'Q') from t", "mysql"));
			assertEquals("select trunc(CAST(? AS DATE),'Q') from t",
					FunctionUtils.getDialectSql("select date_trunc('quarter', ?) from t", "mysql"));
			assertEquals("select CAST(? AS DATE) from t",
					FunctionUtils.getDialectSql("select trunc(?, 'DD') from t", "mysql"));
			assertEquals("select add_months(?, ?) from t",
					FunctionUtils.getDialectSql("select add_months(?, ?) from t", "mysql"));
			assertEquals("select date_add(?, INTERVAL ? DAY) from t",
					FunctionUtils.getDialectSql("select date_add(?, INTERVAL ? DAY) from t", "mysql"));
			assertEquals("select TIMESTAMPADD('WEEK', (?), ?) from t",
					FunctionUtils.getDialectSql("select dateadd(week, ?, ?) from t", "mysql"));
			assertEquals("select timestampdiff('HOUR', ?, ?) from t",
					FunctionUtils.getDialectSql("select datediff(hour, ?, ?) from t", "mysql"));
		} finally {
			if (previous == null) {
				SqlToyThreadDataHolder.clearDBProfile();
			} else {
				SqlToyThreadDataHolder.setDBProfile(previous);
			}
		}
	}

	/** 静态XML SQL(启动期无连接档案解析)在运行期Kingbase连接档案下按sourceSql重适配为Kingbase兼容形态 */
	@Test
	public void staticSqlConfigReparseForKingbaseMysql() {
		// 启动期解析无线程档案:固化MySQL原生形态
		String raw = "select trunc(create_time,'IW'), trunc(cast(create_time as date),'DAY'), "
				+ "extract(epoch from (timestamp '2026-12-21 10:00:37.25' - timestamp '2026-12-21 10:00:00'))"
				+ " from sqltoy_probe_t1 where id=1";
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(raw, "mysql", SqlType.search);
		assertTrue(config.getSql("mysql").contains("timestampdiff(MICROSECOND,"), config.getSql("mysql"));
		DBProfile previous = SqlToyThreadDataHolder.getDBProfile();
		SqlToyThreadDataHolder.setDBProfile(effectiveProfile);
		try {
			String converted = config.getSql("mysql");
			assertTrue(converted.contains("timestampdiff('MICROSECOND',"), converted);
			assertTrue(converted.contains("FROM_DAYS(TO_DAYS(CAST(create_time AS DATE))"), converted);
			// 已CAST AS DATE入参不重复包装
			String castSql = FunctionUtils.getDialectSql("select trunc(cast(create_time as date),'IW') from t", "mysql");
			assertTrue(!castSql.contains("CAST(CAST("), castSql);
			assertTrue(castSql.contains("TO_DAYS(cast(create_time as date))"), castSql);
		} finally {
			if (previous == null) {
				SqlToyThreadDataHolder.clearDBProfile();
			} else {
				SqlToyThreadDataHolder.setDBProfile(previous);
			}
		}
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
	public void placeholderTruncUsesNativeKingbaseFunction() throws Exception {
		String quarterSql = convert("select trunc(?, 'Q') from sqltoy_probe_t1 where id=1");
		assertEquals("select trunc(CAST(? AS DATE),'Q') from sqltoy_probe_t1 where id=1", quarterSql,
				"带位置参数QUARTER改用Kingbase原生trunc,不复制?");
		assertEquals("2026-01-01", queryStringWithParam(quarterSql, "2026-03-20 10:30:00"));
		String weekSql = convert("select date_trunc('week', ?) from sqltoy_probe_t1 where id=1");
		assertEquals("select trunc(CAST(? AS DATE),'IW') from sqltoy_probe_t1 where id=1", weekSql,
				"date_trunc源同样归一为原生trunc且单次引用参数");
		assertEquals("2026-03-16", queryStringWithParam(weekSql, "2026-03-20 10:30:00"));
	}

	private String queryStringWithParam(String sql, String timestamp) throws Exception {
		try (PreparedStatement pst = conn.prepareStatement(sql)) {
			pst.setTimestamp(1, Timestamp.valueOf(timestamp));
			try (ResultSet rs = pst.executeQuery()) {
				rs.next();
				Object v = rs.getObject(1);
				return v == null ? null : v.toString();
			}
		}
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
