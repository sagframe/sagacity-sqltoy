package org.sagacity.sqltoy.plugins.function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Properties;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.support.RealDbProbeSupport;

/**
 * update 2026-12-21 extract(epoch from ...) 跨库适配:pg 的 EPOCH 分量此前不在支持清单,所有方言原样放行,
 * 达梦/oracle/mysql/sqlserver 等报语法错。现按"两时间相减折秒"统一改写(单时间戳即减 1970-01-01),
 * 达梦/oracle 相减为天数、mysql 系/sqlserver/h2 为微秒差、sqlite 为儒略日差、db2/clickhouse/doris/starrocks
 * 为整秒差;pg 系原生保留。除 db2 外实参只出现一次且保持原序,位置占位符绑定不受影响。
 *
 * <p>
 * 执行语义由本类的 H2/sqlite 内存库用例与 dm/pg 探针用例(有 target/&lt;db&gt;-probe.properties 时)验证,
 * 其余库仅锁字符串形态。
 */
public class ExtractEpochDialectTest {

	/** 规范写法:两时间相减取秒(正是 RPT_PAGE_TABLE 这类耗时统计需要的形态) */
	private static final String DIFF = "select extract(epoch from (end_time - begin_time)) from t";

	private static final double TOLERANCE = 0.000001;

	@BeforeAll
	public static void init() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	private static String c(String sql, String dialect) {
		return FunctionUtils.getDialectSql(sql, dialect);
	}

	@Test
	public void diffConversionsByDialect() {
		// 达梦:时间戳相减折秒(乘 86400 后为数值,保留小数秒)
		assertEquals("select ((CAST(end_time AS TIMESTAMP) - CAST(begin_time AS TIMESTAMP)) * 86400) from t",
				c(DIFF, "dm"));
		// oracle:timestamp 相减为 interval 不能乘,转 DATE 相减得天数;DATE 无小数秒
		assertEquals("select ROUND((CAST(end_time AS DATE) - CAST(begin_time AS DATE)) * 86400, 6) from t",
				c(DIFF, "oracle"));
		assertEquals("select ROUND((CAST(end_time AS DATE) - CAST(begin_time AS DATE)) * 86400, 6) from t",
				c(DIFF, "oracle11"));
		// OceanBase Oracle 模式按 oracle 分支处理(用户定案):不单建 OB Oracle 租户验证,改写形态与 oracle 完全一致
		assertEquals(c(DIFF, "oracle"), c(DIFF, "oceanbase"));
		assertEquals(
				c("select extract(epoch from ('2026-12-21 10:00:37.25' - '2026-12-21 10:00:00')) from t", "oracle"),
				c("select extract(epoch from ('2026-12-21 10:00:37.25' - '2026-12-21 10:00:00')) from t", "oceanbase"));
		// mysql 系:timestampdiff 为 d2-d1,取负得 d1-d2 且实参保持原序;微秒差乘系数避免除法截断
		assertEquals("select (-timestampdiff(MICROSECOND,end_time,begin_time) * 0.000001) from t", c(DIFF, "mysql"));
		assertEquals("select (-timestampdiff(MICROSECOND,end_time,begin_time) * 0.000001) from t", c(DIFF, "mysql57"));
		assertEquals("select (-timestampdiff(MICROSECOND,end_time,begin_time) * 0.000001) from t", c(DIFF, "tidb"));
		// doris/starrocks 的微秒单位未经真库验证,只取整秒
		assertEquals("select (-timestampdiff(SECOND,end_time,begin_time)) from t", c(DIFF, "doris"));
		assertEquals("select (-timestampdiff(SECOND,end_time,begin_time)) from t", c(DIFF, "starrocks"));
		// sqlserver:datediff_big 避免与 1970 基准比较时 int 溢出
		assertEquals("select (-DATEDIFF_BIG(MICROSECOND,end_time,begin_time) * 0.000001) from t",
				c(DIFF, "sqlserver"));
		// h2 不接受字符串日期,实参统一 CAST AS TIMESTAMP
		assertEquals(
				"select (-DATEDIFF(MICROSECOND,CAST(end_time AS TIMESTAMP),CAST(begin_time AS TIMESTAMP)) * 0.000001) from t",
				c(DIFF, "h2"));
		// db2:DAYS()*86400+MIDNIGHT_SECONDS(),整秒精度;DAYS()/MIDNIGHT_SECONDS()返回INTEGER,乘86400前转BIGINT防2038溢出
		assertEquals(
				"select (CAST(DAYS(end_time) - DAYS(begin_time) AS BIGINT) * 86400 + (MIDNIGHT_SECONDS(end_time) - MIDNIGHT_SECONDS(begin_time))) from t",
				c(DIFF, "db2"));
		// hana:seconds_between 为 d2-d1,取负
		assertEquals("select (-SECONDS_BETWEEN(CAST(end_time AS TIMESTAMP),CAST(begin_time AS TIMESTAMP))) from t",
				c(DIFF, "hana"));
		// clickhouse:epoch 秒差(整秒),同一时区换算故差值不受服务器时区影响
		assertEquals(
				"select (toInt64(toUnixTimestamp(toDateTime(end_time))) - toInt64(toUnixTimestamp(toDateTime(begin_time)))) from t",
				c(DIFF, "clickhouse"));
		// sqlite:儒略日相减折秒,按毫秒精度取整;裸列名区分 TEXT 与毫秒 INTEGER 两种存储形态
		String lite = c(DIFF, "sqlite");
		assertTrue(lite.startsWith("select round((") && lite.contains("* 86400.0, 3)"), lite);
		assertTrue(lite.contains(
				"case when typeof(end_time) in ('integer','real') then strftime('%J',end_time/1000.0,'unixepoch','localtime') else strftime('%J',end_time) end"),
				lite);
		// oracle 字面量:不带小数走 to_date、带小数走 to_timestamp('…ff') 再转 DATE(to_date 遇小数秒 ORA-01830;
		// timestamp 字面量相减是 interval 不能乘,必须转 DATE)
		assertEquals(
				"select ROUND((CAST(timestamp '2026-12-21 10:00:37.25' AS DATE) - CAST(timestamp '2026-12-21 10:00:00' AS DATE)) * 86400, 6) from t",
				c("select extract(epoch from (timestamp '2026-12-21 10:00:37.25' - timestamp '2026-12-21 10:00:00')) from t",
						"oracle"));
		assertEquals(
				"select ROUND((CAST(to_timestamp('2026-12-21 10:00:37.25','yyyy-MM-dd hh24:mi:ss.ff') AS DATE) - to_date('2026-12-21 10:00:00','yyyy-MM-dd hh24:mi:ss')) * 86400, 6) from t",
				c("select extract(epoch from ('2026-12-21 10:00:37.25' - '2026-12-21 10:00:00')) from t", "oracle"));
		// db2 字面量无类型信息,DAY/MIDNIGHT_SECONDS 前统一 CAST AS TIMESTAMP(否则 -245 类型歧义);乘86400前转BIGINT防2038溢出
		assertEquals(
				"select (CAST(DAYS(CAST('2026-12-21 10:00:37.25' AS TIMESTAMP)) - DAYS(CAST('2026-12-21 10:00:00' AS TIMESTAMP)) AS BIGINT) * 86400 + (MIDNIGHT_SECONDS(CAST('2026-12-21 10:00:37.25' AS TIMESTAMP)) - MIDNIGHT_SECONDS(CAST('2026-12-21 10:00:00' AS TIMESTAMP)))) from t",
				c("select extract(epoch from ('2026-12-21 10:00:37.25' - '2026-12-21 10:00:00')) from t", "db2"));
	}

	@Test
	public void singleTimestampAndDatePartSources() {
		String single = "select extract(epoch from begin_time) from t";
		assertEquals("select ((CAST(begin_time AS TIMESTAMP) - TIMESTAMP '1970-01-01 00:00:00') * 86400) from t",
				c(single, "dm"));
		assertEquals("select ROUND((CAST(begin_time AS DATE) - DATE '1970-01-01') * 86400, 6) from t",
				c(single, "oracle"));
		assertEquals("select (-timestampdiff(MICROSECOND,begin_time,'1970-01-01 00:00:00') * 0.000001) from t",
				c(single, "mysql"));
		assertEquals(
				"select (-DATEDIFF(MICROSECOND,CAST(begin_time AS TIMESTAMP),CAST('1970-01-01 00:00:00' AS TIMESTAMP)) * 0.000001) from t",
				c(single, "h2"));
		// date_part 源与 extract 同路径
		assertEquals(c(DIFF, "dm"), c("select date_part('epoch', end_time - begin_time) from t", "dm"));
		// 占位符实参单个引用一次,sqlite 按 JDBC setTimestamp 的毫秒整数口径
		String sqliteParam = c("select extract(epoch from (? - begin_time)) from t", "sqlite");
		assertTrue(sqliteParam.contains("strftime('%J',?/1000.0,'unixepoch','localtime')"), sqliteParam);
	}

	@Test
	public void pgFamilyKeepsNative() {
		String[] pgFamily = { "postgresql", "postgresql14", "opengauss", "gaussdb", "mogdb", "vastbase", "stardb",
				"kingbase", "highgo", "oscar" };
		for (String dialect : pgFamily) {
			// 列/表达式形态原样保留
			assertEquals(DIFF, c(DIFF, dialect), dialect + " 原生支持 extract(epoch),列形态不得改写");
			assertEquals("select extract(epoch from begin_time) from t",
					c("select extract(epoch from begin_time) from t", dialect), dialect);
			// 裸字符串字面量在 pg 系无法定界(operator is not unique / opengauss 按数值减法解析),
			// 补 ::timestamp 定型;已定型字面量与列不动
			assertEquals(
					"select extract(epoch from (('2026-12-21 10:00:37.25')::timestamp - ('2026-12-21 10:00:00')::timestamp)) from t",
					c("select extract(epoch from ('2026-12-21 10:00:37.25' - '2026-12-21 10:00:00')) from t", dialect),
					dialect + " 裸字面量应补 ::timestamp");
			assertEquals("select extract(epoch from (('2026-12-21 10:00:00')::timestamp)) from t",
					c("select extract(epoch from '2026-12-21 10:00:00') from t", dialect), dialect);
			assertEquals("select extract(epoch from timestamp '2026-12-21 10:00:00') from t",
					c("select extract(epoch from timestamp '2026-12-21 10:00:00') from t", dialect), dialect);
			// date 字面量相减在 pg 是整数天,须转 timestamp 才能取秒
			assertEquals(
					"select extract(epoch from ((date '2026-12-21')::timestamp - (date '2026-12-20')::timestamp)) from t",
					c("select extract(epoch from (date '2026-12-21' - date '2026-12-20')) from t", dialect), dialect);
			// 定型后二次转换不再变化
			String once = c("select extract(epoch from ('2026-12-21 10:00:37.25' - '2026-12-21 10:00:00')) from t",
					dialect);
			assertEquals(once, c(once, dialect), dialect + " 定型后应幂等");
		}
	}

	@Test
	public void compactFromAndMultilineArgument() {
		// update 2026-12-22 from后无空格/参数内换行均应识别(此前FROM_PATTERN要求from后\s+,整条SQL原样放行)
		String compact = "select extract(epoch from(end_time - begin_time)) from t";
		assertEquals(c(DIFF, "dm"), c(compact, "dm"));
		assertEquals(c(DIFF, "mysql"), c(compact, "mysql"));
		String multiline = "select extract(epoch from (\n end_time - begin_time\n)) from t";
		assertEquals(c(DIFF, "dm"), c(multiline, "dm"));
		// PG裸字面量紧凑写法同样应补::timestamp定型
		String compactLiteral = "select extract(epoch from('2026-12-21 10:00:37.25' - '2026-12-21 10:00:00')) from t";
		assertEquals(
				"select extract(epoch from (('2026-12-21 10:00:37.25')::timestamp - ('2026-12-21 10:00:00')::timestamp)) from t",
				c(compactLiteral, "postgresql"));
		assertEquals(c(compactLiteral, "postgresql"), c(c(compactLiteral, "postgresql"), "postgresql"));
		// 词边界:fromage 不是FROM分隔符,不得误匹配
		String fromage = "select extract(epoch fromage) from t";
		assertEquals(fromage, c(fromage, "dm"));
	}

	@Test
	public void unhandledFormsStayUnchanged() {
		// interval 运算不是时间戳差,不做换算(各库原生语义差异大,保留原样响亮)
		String interval = "select extract(epoch from interval '1 day') from t";
		assertEquals(interval, c(interval, "dm"));
		assertEquals(interval, c(interval, "mysql"));
		String mixed = "select extract(epoch from now() - interval '1 day') from t";
		// now() 由 Now 转换器换成 sysdate,interval 运算本身保持原样,EPOCH 不做换算
		assertEquals("select extract(epoch from sysdate - interval '1 day') from t", c(mixed, "dm"));
		// 多个减号/一元负号无法判定被减数与减数,原样保留
		String chain = "select extract(epoch from a - b - c) from t";
		assertEquals(chain, c(chain, "dm"));
		String unary = "select extract(epoch from -a) from t";
		assertEquals(unary, c(unary, "dm"));
		// iotdb 无对应换算,原样保留
		assertEquals(DIFF, c(DIFF, "iotdb"));
		// db2 模板两次引用实参,位置占位符数量会变化,守卫保留原 SQL(命名参数可安全重复展开)
		assertEquals("select extract(epoch from (? - ?)) from t",
				c("select extract(epoch from (? - ?)) from t", "db2"));
	}

	@Test
	public void conversionIsIdempotent() {
		String[] dialects = { "dm", "oracle", "mysql", "tidb", "doris", "starrocks", "sqlserver", "h2", "sqlite",
				"db2", "hana", "clickhouse", "postgresql", "opengauss", "kingbase", "oscar", "iotdb" };
		for (String dialect : dialects) {
			String once = c(DIFF, dialect);
			assertEquals(once, c(once, dialect), dialect + " 二次转换应不再变化");
			String single = c("select extract(epoch from begin_time) from t", dialect);
			assertEquals(single, c(single, dialect), dialect + " 单时间戳形态二次转换应不再变化");
		}
	}

	@Test
	public void h2ExecutesConvertedEpoch() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:extractepoch;DB_CLOSE_DELAY=-1", "sa", "");
				Statement st = conn.createStatement()) {
			st.execute("drop table if exists probe_t");
			st.execute("create table probe_t(id int primary key, begin_time timestamp, end_time timestamp)");
			st.execute("insert into probe_t values(1,timestamp '2026-12-21 10:00:00',timestamp '2026-12-21 10:00:37.25')");
			assertEquals(37.25, one(conn,
					c("select extract(epoch from (end_time - begin_time)) from probe_t where id = 1", "h2")), TOLERANCE,
					"h2 差值应保留小数秒");
			assertEquals(-37.25, one(conn,
					c("select extract(epoch from (begin_time - end_time)) from probe_t where id = 1", "h2")), TOLERANCE,
					"h2 负差值符号应正确");
			// 单时间戳:按无时区墙钟差口径(与 pg 对 timestamp 的原生语义一致)
			assertEquals(1797847200d, one(conn,
					c("select extract(epoch from timestamp '2026-12-21 10:00:00')", "h2")), 0.001, "h2 单时间戳epoch");
			// 条件中夹占位符:实参只引用一次,绑定次序不变
			try (PreparedStatement ps = conn.prepareStatement(
					c("select count(*) from probe_t where extract(epoch from (? - begin_time)) > ?", "h2"))) {
				ps.setTimestamp(1, Timestamp.valueOf("2026-12-21 10:00:40"));
				ps.setDouble(2, 2d);
				try (ResultSet rs = ps.executeQuery()) {
					rs.next();
					assertEquals(1, rs.getInt(1), "h2 where 占位符应命中");
				}
			}
		}
	}

	@Test
	public void sqliteExecutesConvertedEpoch() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:"); Statement st = conn.createStatement()) {
			st.execute("create table probe_t(id integer primary key, begin_time, end_time)");
			// 第1行文本存储(外部工具写入),第2行 JDBC setTimestamp 写入(毫秒 INTEGER),两种形态都要算对
			st.execute("insert into probe_t values(1,'2026-12-21 10:00:00','2026-12-21 10:00:37.25')");
			try (PreparedStatement ps = conn.prepareStatement("insert into probe_t values(2,?,?)")) {
				ps.setTimestamp(1, Timestamp.valueOf("2026-12-21 10:00:00"));
				ps.setTimestamp(2, Timestamp.valueOf("2026-12-21 10:00:37.25"));
				ps.executeUpdate();
			}
			for (int id = 1; id <= 2; id++) {
				assertEquals(37.25,
						one(conn, c("select extract(epoch from (end_time - begin_time)) from probe_t where id = " + id,
								"sqlite")),
						TOLERANCE, "sqlite 第" + id + "行差值应保留毫秒精度");
				assertEquals(1797847200d,
						one(conn, c("select extract(epoch from begin_time) from probe_t where id = " + id, "sqlite")),
						0.001, "sqlite 第" + id + "行单时间戳epoch");
			}
			// 毫秒整数绑定参数在条件中同样可用
			try (PreparedStatement ps = conn.prepareStatement(
					c("select count(*) from probe_t where extract(epoch from (? - begin_time)) > ?", "sqlite"))) {
				ps.setTimestamp(1, Timestamp.valueOf("2026-12-21 10:00:40"));
				ps.setDouble(2, 2d);
				try (ResultSet rs = ps.executeQuery()) {
					rs.next();
					assertEquals(2, rs.getInt(1), "sqlite where 占位符应命中两行");
				}
			}
		}
	}

	@Test
	public void dmRealDbWhenProbeConfigured() throws Exception {
		Properties probe = probe("dm");
		try (Connection conn = DriverManager.getConnection(probe.getProperty("url"), probe.getProperty("username"),
				probe.getProperty("password"))) {
			assertEquals(37.25, one(conn, c(
					"select extract(epoch from (timestamp '2026-12-21 10:00:37.25' - timestamp '2026-12-21 10:00:00')) from dual",
					"dm")), 0.0001, "dm 差值");
			assertEquals(-37.25, one(conn, c(
					"select extract(epoch from (timestamp '2026-12-21 10:00:00' - timestamp '2026-12-21 10:00:37.25')) from dual",
					"dm")), 0.0001, "dm 负差值");
			assertEquals(0.17, one(conn, c(
					"select extract(epoch from (timestamp '2026-12-21 10:00:00.17' - timestamp '2026-12-21 10:00:00')) from dual",
					"dm")), 0.0001, "dm 亚秒");
			assertEquals(1797847200d, one(conn,
					c("select extract(epoch from timestamp '2026-12-21 10:00:00') from dual", "dm")), 0.001,
					"dm 单时间戳");
			// 位置占位符保持原序:差值>2 秒应成立
			try (PreparedStatement ps = conn.prepareStatement(
					c("select count(*) from dual where extract(epoch from (? - ?)) > ?", "dm"))) {
				ps.setTimestamp(1, Timestamp.valueOf("2026-12-21 10:00:40"));
				ps.setTimestamp(2, Timestamp.valueOf("2026-12-21 10:00:00"));
				ps.setDouble(3, 2d);
				try (ResultSet rs = ps.executeQuery()) {
					rs.next();
					assertEquals(1, rs.getInt(1), "dm 占位符绑定次序");
				}
			}
		}
	}

	@Test
	public void db2RealDbWhenProbeConfigured() throws Exception {
		Properties probe = probe("db2");
		try (Connection conn = DriverManager.getConnection(probe.getProperty("url"), probe.getProperty("username"),
				probe.getProperty("password"))) {
			// 整秒精度:37.25截断为37;单时间戳2040验证BIGINT防2038溢出(旧INTEGER运算SQLCODE -803)
			assertEquals(37d, one(conn, c(
					"select extract(epoch from ('2026-12-21 10:00:37.25' - '2026-12-21 10:00:00')) from sysibm.sysdummy1",
					"db2")), 0.0001, "db2 差值(整秒)");
			assertEquals(2208988800d, one(conn, c(
					"select extract(epoch from '2040-01-01 00:00:00') from sysibm.sysdummy1", "db2")), 0.5,
					"db2 2040单时间戳(需BIGINT防溢出)");
		}
	}

	@Test
	public void postgresRealDbWhenProbeConfigured() throws Exception {
		Properties probe = probe("pg");
		try (Connection conn = DriverManager.getConnection(probe.getProperty("url"), probe.getProperty("username"),
				probe.getProperty("password"))) {
			// pg 系原生形态,转换器不改写,这里锁的是"规范写法在 pg 上的原生语义"
			assertEquals(37.25, one(conn, c(
					"select extract(epoch from (timestamp '2026-12-21 10:00:37.25' - timestamp '2026-12-21 10:00:00'))",
					"postgresql")), 0.000001, "pg 差值");
			// 紧凑from(写法裸字面量:经FROM_PATTERN识别后补::timestamp定型可执行
			assertEquals(37.25, one(conn, c(
					"select extract(epoch from('2026-12-21 10:00:37.25' - '2026-12-21 10:00:00'))", "postgresql")),
					0.000001, "pg 紧凑写法裸字面量");
			assertEquals(-37.25, one(conn, c(
					"select extract(epoch from (timestamp '2026-12-21 10:00:00' - timestamp '2026-12-21 10:00:37.25'))",
					"postgresql")), 0.000001, "pg 负差值");
			assertEquals(1797847200d,
					one(conn, c("select extract(epoch from timestamp '2026-12-21 10:00:00')", "postgresql")), 0.001,
					"pg 单时间戳");
			// pg 需要显式定型(case when 的两个分支类型必须一致),sqltoy 下由 cast(? as timestamp) 承担
			try (PreparedStatement ps = conn.prepareStatement(c(
					"select case when extract(epoch from (cast(? as timestamp) - cast(? as timestamp))) > ? then 1 else 0 end",
					"postgresql"))) {
				ps.setTimestamp(1, Timestamp.valueOf("2026-12-21 10:00:40"));
				ps.setTimestamp(2, Timestamp.valueOf("2026-12-21 10:00:00"));
				ps.setDouble(3, 2d);
				try (ResultSet rs = ps.executeQuery()) {
					rs.next();
					assertEquals(1, rs.getInt(1), "pg 占位符绑定次序");
				}
			}
		}
	}

	private static Properties probe(String prefix) {
		Properties probe = RealDbProbeSupport.load(prefix);
		assumeTrue(probe != null && RealDbProbeSupport.isReachable(probe.getProperty("url")),
				prefix + " 真库探针未配置或不可达,跳过该库用例");
		return probe;
	}

	private static double one(Connection conn, String sql) throws Exception {
		try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
			assertTrue(rs.next(), "查询无结果: " + sql);
			return rs.getDouble(1);
		}
	}
}