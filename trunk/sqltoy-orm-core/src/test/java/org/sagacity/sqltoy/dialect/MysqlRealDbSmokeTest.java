package org.sagacity.sqltoy.dialect;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.dialect.DialectFactory;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils;

/**
 * MySQL真实库冒烟:验证本轮函数转换/字面量安全/union-all-count改动在真实mysql上的最终效果。
 * 连接配置从target/mysql-probe.properties读取(该目录不入库,避免凭据进入仓库),
 * 文件不存在或连接失败时整组用例自动跳过。
 * 探针表sqltoy_probe_t1/t2由用例创建并在结束时清理。
 */
public class MysqlRealDbSmokeTest {

	private static Connection conn;

	private static SqlToyContext context;

	private static DataSource dataSource;

	private static boolean available = false;

	@BeforeAll
	public static void init() throws Exception {
		File cfg = new File("target/mysql-probe.properties");
		if (!cfg.exists()) {
			return;
		}
		Properties p = new Properties();
		try (InputStream in = new FileInputStream(cfg)) {
			p.load(in);
		}
		Class.forName("com.mysql.cj.jdbc.Driver");
		try {
			conn = DriverManager.getConnection(p.getProperty("url"), p.getProperty("username"),
					p.getProperty("password"));
		} catch (Exception e) {
			// update 2026-11-10 探针在但库不可达(容器已停)时整类跳过,与"未配置profile则跳过"语义一致
			org.junit.jupiter.api.Assumptions.abort("mysql not reachable, skipped: " + e.getMessage());
		}
		try (Statement st = conn.createStatement()) {
			st.execute("drop table if exists sqltoy_probe_t1");
			st.execute("drop table if exists sqltoy_probe_t2");
			st.execute("create table sqltoy_probe_t1 (id int primary key, name varchar(100), "
					+ "score decimal(10,2), create_time datetime)");
			st.execute("insert into sqltoy_probe_t1 values (1,'admin',88.5,'2026-01-15 10:30:00')");
			st.execute("insert into sqltoy_probe_t1 values (2,'user',72.0,'2026-03-20 14:00:00')");
			st.execute("create table sqltoy_probe_t2 (id int primary key, b decimal(10,2))");
			st.execute("insert into sqltoy_probe_t2 values (11,110.0)");
			st.execute("insert into sqltoy_probe_t2 values (12,120.0)");
		}
		dataSource = wrapMysql(p);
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
		FunctionUtils.setFunctionConverts(java.util.Arrays.asList("default",
				"org.sagacity.sqltoy.plugins.function.impl.DateDiff"));
		available = true;
	}

	private static DataSource wrapMysql(Properties p) {
		com.mysql.cj.jdbc.MysqlDataSource ds = new com.mysql.cj.jdbc.MysqlDataSource();
		ds.setURL(p.getProperty("url"));
		ds.setUser(p.getProperty("username"));
		ds.setPassword(p.getProperty("password"));
		return ds;
	}

	@AfterAll
	public static void destroy() throws Exception {
		if (conn != null) {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table if exists sqltoy_probe_t1");
				st.execute("drop table if exists sqltoy_probe_t2");
			}
			conn.close();
		}
	}

	private String convert(String sql, String dialect) {
		return FunctionUtils.getDialectSql(sql, dialect);
	}

	private Object querySingle(String sql) throws Exception {
		try (PreparedStatement pst = conn.prepareStatement(sql); ResultSet rs = pst.executeQuery()) {
			rs.next();
			return rs.getObject(1);
		}
	}

	/** mysql连接可用性(不可达时整组跳过而非报错) */
	@Test
	public void mysqlAvailable() {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "mysql探针环境不可用,跳过");
	}

	@Test
	public void functionExecutionMatrix() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "mysql探针环境不可用,跳过");
		// nvl -> ifnull
		assertEquals("admin",
				querySingle(convert("select nvl(name,'none') from sqltoy_probe_t1 where id=1", "mysql")).toString());
		// to_number单参 -> CAST AS DECIMAL(20,6)
		assertEquals(88.5, ((Number) querySingle(convert("select to_number('88.5') from dual", "mysql")))
				.doubleValue(), 0.000001, "单参to_number执行错误");
		assertEquals(88.5, ((Number) querySingle(
				convert("select to_number(score) from sqltoy_probe_t1 where id=1", "mysql"))).doubleValue(),
				0.000001, "数值列to_number执行错误");
		// to_date单参 -> DATE();2参 -> STR_TO_DATE+格式token互换
		assertEquals("2026-01-15", querySingle(
				convert("select to_date(create_time) from sqltoy_probe_t1 where id=1", "mysql")).toString());
		assertEquals("2024-01-01", querySingle(
				convert("select to_date('2024-01-01','yyyy-MM-dd') from dual", "mysql")).toString());
		// update 2026-10-9 大写oracle惯用形态(今日补YYYY/DD/MI/SS映射):转换后真库执行取值正确,
		// 修复前残留字面量致STR_TO_DATE错值(驱动以LocalDateTime返回,toString为ISO的T分隔形态)
		String mysqlUpToDate = querySingle(convert(
				"select to_date('2024-01-01 08:30:00','YYYY-MM-DD HH24:MI:SS') from dual", "mysql")).toString();
		org.junit.jupiter.api.Assertions.assertTrue(mysqlUpToDate.matches("2024-01-01[T ]08:30(:00)?"),
				"大写oracle形态应正确转STR_TO_DATE执行: " + mysqlUpToDate);
		// date_format原生;to_char转date_format
		assertEquals("2026-01-15", querySingle(
				convert("select date_format(create_time,'%Y-%m-%d') from sqltoy_probe_t1 where id=1", "mysql"))
				.toString());
		assertEquals("2026-01-15", querySingle(
				convert("select to_char(create_time,'yyyy-MM-dd') from sqltoy_probe_t1 where id=1", "mysql"))
				.toString());
		// to_char 24小时制
		assertEquals("2026-01-15 10:30:00", querySingle(convert(
				"select to_char(create_time,'yyyy-MM-dd HH:mm:ss') from sqltoy_probe_t1 where id=1", "mysql"))
				.toString());
		// datediff两参契约d1-d2原生保留;三参DAY口径统一转自然天差DATEDIFF(timestampdiff的DAY按完整24小时锚定)
		assertEquals(5L, ((Number) querySingle(convert("select datediff('2026-01-20','2026-01-15') from dual",
				"mysql"))).longValue(), "两参datediff=d1-d2");
		assertEquals(5L, ((Number) querySingle(convert("select datediff(day,'2026-01-15','2026-01-20') from dual",
				"mysql"))).longValue(), "三参datediff=d2-d1转DATEDIFF");
		assertEquals(5L, ((Number) querySingle(convert(
				"select timestampdiff(DAY,'2026-01-15','2026-01-20') from dual", "mysql"))).longValue(),
				"timestampdiff(DAY)口径统一转DATEDIFF");
		// 年/月口径统一为年月分量差('2026-01-31'→'2026-03-01'跨月边界=2,与他库同值;timestampdiff原生给1)
		assertEquals(2L, ((Number) querySingle(convert(
				"select datediff(month,'2026-01-31','2026-03-01') from dual", "mysql"))).longValue(),
				"月差应为年月分量差=2");
		// decode转case when(需显式启用)
		FunctionUtils.setFunctionConverts(java.util.Arrays
				.asList("org.sagacity.sqltoy.plugins.function.impl.Decode"));
		try {
			assertEquals("high", querySingle(convert(
					"select decode(score,88.5,'high','low') from sqltoy_probe_t1 where id=1", "mysql")).toString());
			assertEquals("low", querySingle(convert(
					"select decode(score,88.5,'high','low') from sqltoy_probe_t1 where id=2", "mysql")).toString());
		} finally {
			FunctionUtils.setFunctionConverts(java.util.Arrays.asList("default",
				"org.sagacity.sqltoy.plugins.function.impl.DateDiff"));
		}
		// group_concat原生;string_agg转group_concat
		assertEquals("admin-user", querySingle(
				convert("select group_concat(name separator '-') from sqltoy_probe_t1", "mysql")).toString());
		assertEquals("admin-user", querySingle(
				convert("select string_agg(name,'-') from sqltoy_probe_t1", "mysql")).toString());
			// update 2026-10-4 聚合排序子句跨库:listagg within group转ORDER BY…SEPARATOR并按id序拼接
			assertEquals("admin-user", querySingle(convert(
					"select listagg(name,'-') within group (order by id) from sqltoy_probe_t1", "mysql")).toString(),
					"listagg排序子句应转ORDER BY…SEPARATOR并按id序拼接");
			// update 2026-10-8 降序排序子句按id降序拼接(真库锁定ORDER BY方向语义)
			assertEquals("user-admin", querySingle(convert(
					"select listagg(name,'-') within group (order by id desc) from sqltoy_probe_t1", "mysql"))
					.toString(), "listagg降序排序子句应按id降序拼接");
		// update 2026-10-4 curdate/current_date原生透传并执行,返回今天日期
		String mysqlCurdate = querySingle(convert("select curdate() from dual", "mysql")).toString();
		org.junit.jupiter.api.Assertions.assertTrue(mysqlCurdate.matches("\\d{4}-\\d{2}-\\d{2}"),
				"curdate应返回今天日期: " + mysqlCurdate);
		// concat三参原生;concat_ws原生
		assertEquals("admin-x", querySingle(
				convert("select concat(name,'-','x') from sqltoy_probe_t1 where id=1", "mysql")).toString());
		// length/char_length(字符长度一致)
		assertEquals(5, ((Number) querySingle(
				convert("select length(name) from sqltoy_probe_t1 where id=1", "mysql"))).intValue());
		assertEquals(5, ((Number) querySingle(
				convert("select char_length(name) from sqltoy_probe_t1 where id=1", "mysql"))).intValue());
		// substr负起点(mysql原生形态)
		assertEquals("in", querySingle(
				convert("select substr(name,-2) from sqltoy_probe_t1 where id=1", "mysql")).toString());
		// trim三形态(mysql原生FROM形态)
		assertEquals("admin", querySingle(
				convert("select trim(both ' ' from ' admin ') from dual", "mysql")).toString());
		// if原生
		assertEquals("high", querySingle(
				convert("select if(score > 80, 'high', 'low') from sqltoy_probe_t1 where id=1", "mysql")).toString());
		// instr三参转locate
		assertEquals(2, ((Number) querySingle(convert("select instr(name,'dmi',1) from sqltoy_probe_t1 where id=1",
				"mysql"))).intValue());
		// strpos(pg系写法)转instr(参数序一致)
		assertEquals(2, ((Number) querySingle(convert("select strpos(name,'dmi') from sqltoy_probe_t1 where id=1",
				"mysql"))).intValue());
		// sysdate/now(fsp)转now()并正确执行
		assertNotNullNow(convert("select sysdate from dual", "mysql"));
		assertNotNullNow(convert("select now(6) from dual", "mysql"));
	}

	private void assertNotNullNow(String sql) throws Exception {
		Object v = querySingle(sql);
		assertNotNull(v, "时间函数执行结果不应为null: " + sql);
	}

	/** 字面量安全:字面量内的函数文本不得破坏语句,且语句在真实mysql上正确执行 */
	@Test
	public void literalSafetyOnRealMysql() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "mysql探针环境不可用,跳过");
		String literalNvl = convert("select name from sqltoy_probe_t1 where name='nvl(a,b)'", "mysql");
		assertEquals("select name from sqltoy_probe_t1 where name='nvl(a,b)'", literalNvl, "字面量nvl(a,b)不得被转换");
		assertEquals(0, countByQuery(literalNvl), "字面量比较语句应正常执行且无匹配");
		String literalSysdate = convert("select name from sqltoy_probe_t1 where remark='sysdate'", "mysql");
		assertEquals("select name from sqltoy_probe_t1 where remark='sysdate'", literalSysdate,
				"sysdate字面量不得转now()");
		String literalIf = convert("select name from sqltoy_probe_t1 where remark='if(a,b)'", "mysql");
		assertEquals("select name from sqltoy_probe_t1 where remark='if(a,b)'", literalIf, "if字面量不得转case when");
	}

	/** 位置参数(?)的三参instr:前两参均为?时须保序,真实mysql上不得静默返回0 */
	@Test
	public void positionalInstrThreeArgKeepsArgumentOrder() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "mysql探针环境不可用,跳过");
		String sql = convert("select instr(?,?,?)", "mysql");
		try (PreparedStatement pst = conn.prepareStatement(sql)) {
			pst.setString(1, "banana");
			pst.setString(2, "a");
			pst.setInt(3, 2);
			try (ResultSet rs = pst.executeQuery()) {
				rs.next();
				assertEquals(2, ((Number) rs.getObject(1)).intValue(), "sql=" + sql);
			}
		}
		// 四参charindex超出locate参数个数:保留原函数交目标库报错,不丢占位符
		assertEquals("select charindex(?,?,?,?)", convert("select charindex(?,?,?,?)", "mysql"));
	}

	/** union-all-count真实工厂链路:DialectFactory.getCountBySql在真实mysql上的计数 */
	@Test
	public void unionAllCountRealFactory() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "mysql探针环境不可用,跳过");
		// 双分支:t1两行+t2两行=4
		assertEquals(4L, unionAllCount(
				"select a from (select id a from sqltoy_probe_t1) x union all select b from sqltoy_probe_t2"),
				"双分支union-all-count真实执行错误");
		// 大写UNION ALL(REGEX修复激活)
		assertEquals(4L, unionAllCount(
				"select a from (select id a from sqltoy_probe_t1) x UNION ALL select b from sqltoy_probe_t2"),
				"大写UNION ALL应正确计数");
		// 字面量含' union all '文本:不得被拆分
		assertEquals(2L, unionAllCount("select remark from (select 'x' remark from sqltoy_probe_t1 where id=1) x "
				+ "where remark=' union all ' union all select b from sqltoy_probe_t2"),
				"字面量union all不得参与拆分");
	}

	@Test
	public void negativeSubstrUsesCharacterLengthAndKeepsPlaceholderBinding() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "mysql探针环境不可用,跳过");
		// 多字节字符:MySQL原生substr('中文',-3)应返回空串,不能用字节长度length()判断
		assertEquals("", querySingle(convert("select substr('\u4e2d\u6587',-3) from dual", "mysql")).toString());
		assertEquals("", querySingle(convert("select substr('\u4e2d\u6587',-3,1) from dual", "mysql")).toString());
		// 多字节非空结果的三参切片与原生一致
		assertEquals("bc", querySingle(convert("select substr('\u4e2d\u6587abc',-2) from dual", "mysql")).toString());
		assertEquals("\u6587a",
				querySingle(convert("select substr('\u4e2d\u6587abc',-4,2) from dual", "mysql")).toString());
		// NULL入参须保持原生NULL,不能因CASE ELSE ''变为空串;长度参数NULL同样不得提前返回空串
		assertNull(querySingle(convert("select substr(null,-2) from dual", "mysql")), "NULL串两参应返回NULL");
		assertNull(querySingle(convert("select substr('abc',-5,null) from dual", "mysql")), "NULL长度应返回NULL");
		// 位置占位符重复会导致JDBC绑定错位,必须保留原生substr形态
		String sql = convert("select substr(?, -3) from dual", "mysql");
		assertEquals("select substr(?, -3) from dual", sql);
		try (PreparedStatement pst = conn.prepareStatement(sql)) {
			pst.setString(1, "abcdef");
			try (ResultSet rs = pst.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("def", rs.getString(1));
			}
		}
	}

	@Test
	public void dynamicDateExpressionsExecute() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "mysql探针环境不可用,跳过");
		// Kingbase mysql兼容模式不接受INTERVAL后接列/表达式,MySQL mysql57同样走TIMESTAMPADD形态
		assertTrue(querySingle(convert("select dateadd(week,id,create_time) from sqltoy_probe_t1 where id=1",
				"mysql")).toString().startsWith("2026-01-22"), "周表达式");
		assertTrue(querySingle(convert("select add_months(create_time,id) from sqltoy_probe_t1 where id=1",
				"mysql")).toString().startsWith("2026-02-15"), "月表达式");
		assertTrue(querySingle(convert("select date_add(create_time, INTERVAL id DAY) from sqltoy_probe_t1 where id=1",
				"mysql")).toString().startsWith("2026-01-16"), "日表达式");
		assertTrue(querySingle(convert("select date_sub(create_time, INTERVAL id DAY) from sqltoy_probe_t1 where id=1",
				"mysql")).toString().startsWith("2026-01-14"), "负向日表达式");
	}

	private Long unionAllCount(String sql) throws Exception {
		SqlToyConfig config = new SqlToyConfig("mysql");
		config.setSql(sql);
		config.setUnionAllCount(true);
		QueryExecutor queryExecutor = new QueryExecutor(sql);
		return DialectFactory.getInstance().getCountBySql(context, queryExecutor, config, dataSource);
	}

	private int countByQuery(String sql) throws Exception {
		try (PreparedStatement pst = conn.prepareStatement(sql); ResultSet rs = pst.executeQuery()) {
			int n = 0;
			while (rs.next()) {
				n++;
			}
			return n;
		}
	}
}
