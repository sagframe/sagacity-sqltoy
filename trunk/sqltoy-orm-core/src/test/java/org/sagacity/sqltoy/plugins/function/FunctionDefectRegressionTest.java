package org.sagacity.sqltoy.plugins.function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;

/**
 * @description 函数转换缺陷回归:格式模型(Oracle mm/HH、Java HH:mm)、posstr参数序、
 *              position解析、trim(from)、string_agg排序、SQL Server周锚定、current_timestamp、
 *              串尾关键字、substr单参健壮性。SQL文本级用例无需数据库;H2/SQLite子集做真执行断言。
 * @author zhongxuchen
 */
@DisplayName("函数转换缺陷回归测试")
public class FunctionDefectRegressionTest {

	@BeforeAll
	public static void init() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	private static String c(String sql, String dialect) {
		return FunctionUtils.getDialectSql(sql, dialect);
	}

	private static String n(String sql) {
		return sql == null ? null : sql.replaceAll("\\s+", " ").trim();
	}

	@Test
	@DisplayName("Oracle小写mm(月)不得被当作分钟")
	public void oracleLowercaseMonth() {
		assertEquals("select date_format(t,'%Y-%m-%d') from t", n(c("select to_char(t,'yyyy-mm-dd') from t", "mysql")));
		assertEquals("select date_format(toDateTime(t),'%Y-%m-%d') from t",
				n(c("select to_char(t,'yyyy-mm-dd') from t", "clickhouse")));
		assertEquals("select strftime('%Y-%m-%d',case when typeof(t) in ('integer','real') then datetime(t/1000,'unixepoch','localtime') else datetime(t) end) from t",
				n(c("select to_char(t,'yyyy-mm-dd') from t", "sqlite")));
		assertEquals("select date_format(t,'%Y-%m-%d %H:%i:%s') from t",
				n(c("select to_char(t,'yyyy-mm-dd hh24:mi:ss') from t", "mysql")));
		assertEquals("select CAST(t AS DATE) from t", n(c("select to_date(t,'yyyy-mm-dd') from t", "mysql")));
		assertEquals("select parsedatetime(t,'yyyy-MM-dd') from t", n(c("select to_date(t,'yyyy-mm-dd') from t", "h2")));
	}

	@Test
	@DisplayName("HH默认24小时制,hh为12小时制,HH24恒为24小时")
	public void hhTwelveHour() {
		// 裸HH按框架约定=24小时(与DateFormat/Oracle/PG分支一致)
		assertEquals("select date_format(t,'%H:%i') from t", n(c("select to_char(t,'HH:MI') from t", "mysql")));
		assertEquals("select strftime('%H:%M',case when typeof(t) in ('integer','real') then datetime(t/1000,'unixepoch','localtime') else datetime(t) end) from t",
				n(c("select to_char(t,'HH:MI') from t", "sqlite")));
		assertEquals("select STR_TO_DATE(t,'%H:%i') from t", n(c("select to_date(t,'HH:MI') from t", "mysql")));
		// 小写hh为12小时制
		assertEquals("select date_format(t,'%h:%i') from t", n(c("select to_char(t,'hh:MI') from t", "mysql")));
		assertEquals("select strftime('%I:%M',case when typeof(t) in ('integer','real') then datetime(t/1000,'unixepoch','localtime') else datetime(t) end) from t",
				n(c("select to_char(t,'hh:MI') from t", "sqlite")));
		assertEquals("select STR_TO_DATE(t,'%h:%i') from t", n(c("select to_date(t,'hh:MI') from t", "mysql")));
		// SQLServer:.NET的HH=24小时,hh=12小时,裸HH不再降级为12小时
		assertEquals("select FORMAT(t,'HH:mm') from t", n(c("select to_char(t,'HH:MI') from t", "sqlserver")));
		assertEquals("select FORMAT(t,'hh:mm') from t", n(c("select to_char(t,'hh:MI') from t", "sqlserver")));
		// H2的to_char原生HH为12小时,裸HH须归一为HH24
		assertEquals("select to_char(t,'HH24:MI') from t", n(c("select to_char(t,'HH:MI') from t", "h2")));
		assertEquals("select to_char(t,'hh:MI') from t", n(c("select to_char(t,'hh:MI') from t", "h2")));
		// H2 PARSEDATETIME取Java令牌:HH=24小时,hh=12小时
		assertEquals("select parsedatetime(t,'HH:mm') from t", n(c("select to_date(t,'HH:MI') from t", "h2")));
		assertEquals("select parsedatetime(t,'hh:mm') from t", n(c("select to_date(t,'hh:MI') from t", "h2")));
	}

	@Test
	@DisplayName("Java风格HH:mm到SQLServer/SQLite/DB2应保持24小时+分钟")
	public void javaTimePattern() {
		assertEquals("select FORMAT(t,'yyyy-MM-dd HH:mm:ss') from t",
				n(c("select date_format(t,'yyyy-MM-dd HH:mm:ss') from t", "sqlserver")));
		assertEquals("select strftime('%Y-%m-%d %H:%M:%S',case when typeof(t) in ('integer','real') then datetime(t/1000,'unixepoch','localtime') else datetime(t) end) from t",
				n(c("select date_format(t,'yyyy-MM-dd HH:mm:ss') from t", "sqlite")));
		assertEquals("select VARCHAR_FORMAT(t,'yyyy-MM-dd HH24:MI:SS') from t",
				n(c("select date_format(t,'yyyy-MM-dd HH:mm:ss') from t", "db2")));
		assertEquals("select FORMAT(t,'yyyy-MM-dd HH:mm:ss') from t",
				n(c("select to_char(t,'yyyy-MM-dd HH:mm:ss') from t", "sqlserver")));
		// update 2026-10-19 sqlserver 2025真库实测:FORMAT不接受varchar首参,字面量须CAST定型
		assertEquals("select FORMAT(CAST('2026-03-20 14:30:45' AS datetime),'yyyy-MM-dd HH:mm:ss') from t",
				n(c("select date_format('2026-03-20 14:30:45','yyyy-MM-dd HH:mm:ss') from t", "sqlserver")));
	}

	@Test
	@DisplayName("字符串日期字面量在Oracle/PG/H2的日期格式化须显式定型")
	public void dateLiteralTyping() {
		// Oracle:to_char('...','hh24..')按数字隐式转换报ORA-01722,包to_date
		assertEquals(
				"select to_char(to_date('2026-03-20 14:30:45','yyyy-MM-dd hh24:mi:ss'),'hh24:mi:ss') from t",
				n(c("select date_format('2026-03-20 14:30:45','HH24:MI:SS') from t", "oracle")));
		// PG:to_char(unknown,unknown)重载歧义,字面量::timestamp
		assertEquals("select to_char(('2026-03-20 14:30:45'::timestamp),'hh24:mi:ss') from t",
				n(c("select date_format('2026-03-20 14:30:45','HH24:MI:SS') from t", "postgresql")));
		// H2:formatdatetime不接受字符串字面量,CAST AS TIMESTAMP
		assertEquals(
				"select formatdatetime(CAST('2026-03-20 14:30:45' AS TIMESTAMP),'HH:mm:ss') from t",
				n(c("select date_format('2026-03-20 14:30:45','HH24:MI:SS') from t", "h2")));
	}

	@Test
	@DisplayName("left/right长度0或负数在Oracle/SQLite不得返回整串")
	public void leftRightNonPositive() {
		assertEquals("select substr('abcdef',1,0) from t", n(c("select right('abcdef',0) from t", "oracle")));
		assertEquals("select substr('abcdef',1,0) from t", n(c("select left('abcdef',-1) from t", "sqlite")));
	}

	@Test
	@DisplayName("mid拼写到SQLite须换名为substr")
	public void midOnSqlite() {
		assertEquals("select substr('abcdef',2,3) from t", n(c("select mid('abcdef',2,3) from t", "sqlite")));
	}

	@Test
	@DisplayName("substr起点0按各库首位统一:0视作从开头")
	public void substrZeroStart() {
		// MySQL的0是空串特例,要表达"从开头"须转1
		assertEquals("select substr('abcdef',1,2) from t", n(c("select substr('abcdef',0,2) from t", "mysql")));
		assertEquals("select substr('abcdef',1,2) from t", n(c("select substr('abcdef',0,2) from t", "oracle")));
		assertEquals("select substring('abcdef',1,2) from t",
				n(c("select substr('abcdef',0,2) from t", "sqlserver")));
		assertEquals("select substring('abcdef',1,2) from t",
				n(c("select substr('abcdef',0,2) from t", "postgresql")));
		assertEquals("select substr('abcdef',1,2) from t", n(c("select substr('abcdef',0,2) from t", "sqlite")));
		assertEquals("select substr('abcdef',1,2) from t",
				n(c("select substr('abcdef',0,2) from t", "clickhouse")));
		// 两参同样:0->1,取整串
		assertEquals("select substr('abcdef',1) from t", n(c("select substr('abcdef',0) from t", "mysql")));
	}

	@Test
	public void mysqlNegativeSubstrUsesCharacterLengthAndGuardsPositionalArgs() {
		assertEquals("select case when char_length(name)<2 then '' else RIGHT(name,2) end from t",
				n(c("select substr(name,-2) from t", "mysql")));
		assertEquals("select case when char_length(name)<2 then '' else RIGHT(name,2) end from t",
				n(c("select substr(name,-2) from t", "mysql57")));
		assertEquals("select LEFT(case when char_length(name)<3 then '' else RIGHT(name,3) end,2) from t",
				n(c("select substr(name,-3,2) from t", "mysql")));
		// 位置占位符不能被CASE重复引用,数量变化时保留原生SQL,保证参数绑定不错位
		assertEquals("select substr(?, -3) from t", c("select substr(?, -3) from t", "mysql"));
		assertEquals("select substr(?, -3, 2) from t", c("select substr(?, -3, 2) from t", "mysql"));
		assertEquals("select substr(?, -3) from t", c("select substr(?, -3) from t", "mysql57"));
		// 字符串字面量里的问号不是占位符,仍按负起点规则转换
		assertEquals("select case when char_length('?')<2 then '' else RIGHT('?',2) end from t",
				n(c("select substr('?',-2) from t", "mysql")));
		// NULL入参保持MySQL原生NULL语义:2参不落空串分支,3参长度NULL经过LEFT(...,NULL)仍为NULL
		assertEquals("select case when char_length(null)<2 then '' else RIGHT(null,2) end from t",
				n(c("select substr(null,-2) from t", "mysql")));
		assertEquals(
				"select LEFT(case when char_length('abc')<5 then '' else RIGHT('abc',5) end,null) from t",
				n(c("select substr('abc',-5,null) from t", "mysql")));
	}

	@Test
	public void pgFamilyNegativeSubstrPositionalArgsUseValuesSubquery() throws Exception {
		String expectedTwo = "select (select case when length(s)<2 then '' else RIGHT(s,2) end from (values (?)) sqltoy_args(s)) from t";
		String expectedThree = "select (select substring(case when length(s)<2 then '' else RIGHT(s,2) end,1,m) from (values (?, ?)) sqltoy_args(s,m)) from t";
		for (String dialect : new String[] { "postgresql", "postgresql14", "gaussdb", "opengauss", "mogdb",
				"vastbase", "stardb", "oscar", "kingbase", "highgo", "h2" }) {
			String two = c("select substr(?, -2) from t", dialect);
			String three = c("select substr(?, -2, ?) from t", dialect);
			assertEquals(expectedTwo, two, dialect);
			assertEquals(expectedThree, three, dialect);
			assertEquals(1, two.chars().filter(ch -> ch == '?').count(), dialect + " two-arg ? count");
			assertEquals(2, three.chars().filter(ch -> ch == '?').count(), dialect + " three-arg ? count");
		}
		// SQL Server uses len() instead of length(), same single-evaluation shape.
		assertEquals("select (select case when len(s)<2 then '' else RIGHT(s,2) end from (values (?)) sqltoy_args(s)) from t",
				c("select substr(?, -2) from t", "sqlserver"));
		assertEquals(
				"select (select substring(case when len(s)<2 then '' else RIGHT(s,2) end,1,m) from (values (?, ?)) sqltoy_args(s,m)) from t",
				c("select substr(?, -2, ?) from t", "sqlserver"));
		// 仅长度参数含?时不得把列放入派生表(会触发H2相关子查询外层列不可见);被截串含?而长度为列时
		// 只把被截串放进values,长度表达式留在查询表达式中。
		assertEquals("select substring(case when length(name)<2 then '' else RIGHT(name,2) end,1,?) from t",
				c("select substr(name,-2,?) from t", "postgresql"));
		assertEquals(
				"select (select substring(case when length(s)<2 then '' else RIGHT(s,2) end,1, length(name)) from (values (?)) sqltoy_args(s)) from t",
				c("select substr(?, -2, length(name)) from t", "postgresql"));
		assertEquals("select substring(case when len(name)<2 then '' else RIGHT(name,2) end,1,?) from t",
				c("select substr(name,-2,?) from t", "sqlserver"));
		assertEquals(
				"select (select substring(case when len(s)<2 then '' else RIGHT(s,2) end,1, len(name)) from (values (?)) sqltoy_args(s)) from t",
				c("select substr(?, -2, length(name)) from t", "sqlserver"));

		String h2Two = c("select substr(?, -2) from (select 1) x", "h2");
		String h2Three = c("select substr(?, -2, ?) from (select 1) x", "h2");
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:pgsubstr_vals;DB_CLOSE_DELAY=-1", "sa", "");
				PreparedStatement ps = conn.prepareStatement(h2Two)) {
			ps.setString(1, "admin");
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("in", rs.getString(1));
			}
			ps.setString(1, "a");
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("", rs.getString(1));
			}
			ps.setNull(1, java.sql.Types.VARCHAR);
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				assertNull(rs.getString(1));
			}
			try (PreparedStatement ps3 = conn.prepareStatement(h2Three)) {
				ps3.setString(1, "abc");
				ps3.setNull(2, java.sql.Types.INTEGER);
				try (ResultSet rs = ps3.executeQuery()) {
					assertTrue(rs.next());
					assertNull(rs.getString(1), "short string with NULL length must stay NULL");
				}
				ps3.setString(1, "abcdef");
				ps3.setInt(2, 2);
				try (ResultSet rs = ps3.executeQuery()) {
					assertTrue(rs.next());
					assertEquals("ef", rs.getString(1));
				}
			}
		}
		String h2ColumnBase = c("select substr(name,-2,?) from (select 'abcdef' as name) x", "h2");
		assertFalse(h2ColumnBase.contains("values (name"), h2ColumnBase);
		String h2LengthColumn = c("select substr(?, -2, length(name)) from (select 'abcdef' as name) x", "h2");
		assertFalse(h2LengthColumn.contains("(values (?, length(name))"), "长度列不得被放进派生表:" + h2LengthColumn);
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:pgsubstr_mixed;DB_CLOSE_DELAY=-1", "sa", "")) {
			try (PreparedStatement ps = conn.prepareStatement(h2ColumnBase)) {
				ps.setInt(1, 2);
				try (ResultSet rs = ps.executeQuery()) {
					assertTrue(rs.next());
					assertEquals("ef", rs.getString(1));
				}
			}
			try (PreparedStatement ps = conn.prepareStatement(h2LengthColumn)) {
				ps.setString(1, "abcdef");
				try (ResultSet rs = ps.executeQuery()) {
					assertTrue(rs.next());
					assertEquals("ef", rs.getString(1));
				}
			}
		}
	}

	@Test
	@DisplayName("to_date含时间token在PG/HANA/CH/SQLite保留时分秒")
	public void toDatePreservesTime() {
		String src = "select to_date('2026-03-20 14:30:45','yyyy-MM-dd hh24:mi:ss') from t";
		assertEquals("select to_timestamp('2026-03-20 14:30:45','yyyy-MM-dd hh24:mi:ss') from t",
				n(c(src, "postgresql")));
		assertEquals("select to_timestamp('2026-03-20 14:30:45','yyyy-MM-dd hh24:mi:ss') from t", n(c(src, "hana")));
		assertEquals("select toDateTime('2026-03-20 14:30:45', '" + SqlToyConstants.getZoneId().getId()
				+ "') from t", n(c(src, "clickhouse")));
		assertEquals("select datetime('2026-03-20 14:30:45') from t", n(c(src, "sqlite")));
	}

	@Test
	@DisplayName("instr四参:有REGEXP_INSTR的库套用,原生库透传,其余原样")
	public void instrFourArg() {
		String src = "select instr('abcabc','abc',1,2) from t";
		// ② REGEXP_INSTR族
		assertEquals("select REGEXP_INSTR('abcabc','abc',1,2) from t", n(c(src, "sqlserver")));
		assertEquals("select REGEXP_INSTR('abcabc','abc',1,2) from t", n(c(src, "mysql")));
		assertEquals("select REGEXP_INSTR('abcabc','abc',1,2) from t", n(c(src, "oceanbase")));
		assertEquals("select regexp_instr('abcabc','abc',1,2) from t", n(c(src, "postgresql")));
		assertEquals("select regexp_instr('abcabc','abc',1,2) from t", n(c(src, "opengauss")));
		// ① 原生四参透传
		assertEquals(src, n(c(src, "oracle")));
		assertEquals(src, n(c(src, "db2")));
		assertEquals(src, n(c(src, "h2")));
		assertEquals(src, n(c(src, "hana")));
		// ③ 无简单等价物:原样输出
		assertEquals(src, n(c(src, "sqlite")));
		assertEquals(src, n(c(src, "clickhouse")));
		assertEquals(src, n(c(src, "mysql57")));
	}

	@Test
	@DisplayName("OceanBase的datediff按oracle系生成(与OceanBaseDialect一致)")
	public void oceanbaseDateDiff() {
		String sql = n(c("select datediff(day,'2026-03-01','2026-03-20') from dual", "oceanbase"));
		assertEquals("select (TRUNC(to_date('2026-03-20','yyyy-MM-dd')) - TRUNC(to_date('2026-03-01','yyyy-MM-dd'))) from dual",
				sql);
	}

	@Test
	@DisplayName("DB2 posstr为haystack-first,跨库不得反转参数")
	public void posstrArgumentOrder() {
		assertEquals("select instr(name,'-') from t", n(c("select posstr(name,'-') from t", "oracle")));
		assertEquals("select charindex('-',name) from t", n(c("select posstr(name,'-') from t", "sqlserver")));
		assertEquals("select position('-' in name) from t", n(c("select posstr(name,'-') from t", "postgresql")));
		assertEquals("select posstr(name,'-') from t", n(c("select posstr(name,'-') from t", "db2")));
		assertEquals("select position(name,'-') from t", n(c("select posstr(name,'-') from t", "clickhouse")));
	}

	@Test
	@DisplayName("position(...in...)只按顶层关键字切分")
	public void positionLiteralWithIn() {
		assertEquals("select charindex('a','x in y') from t",
				n(c("select position('a' in 'x in y') from t", "sqlserver")));
		assertEquals("select instr('x in y','a') from t", n(c("select position('a' in 'x in y') from t", "oracle")));
	}

	@Test
	@DisplayName("标准trim(from col)在各目标库正确改写")
	public void trimFromForm() {
		assertEquals("select trim(both ' ' from name) from t", n(c("select trim(from name) from t", "h2")));
		assertEquals("select rtrim(ltrim(name)) from t", n(c("select trim(from name) from t", "sqlserver")));
		assertEquals("select trim(name) from t", n(c("select trim(from name) from t", "sqlite")));
		// update 2026-10-19 真库实测:mysql/oracle不接受省略剔除字符的trim(from x)
		// (mysql 1064/oracle ORA-30000),须改写为等价单参trim
		assertEquals("select trim(name) from t", n(c("select trim(from name) from t", "mysql")));
		assertEquals("select trim(name) from t", n(c("select trim(from name) from t", "oracle")));
		assertEquals("select ltrim(name) from t", n(c("select trim(leading from name) from t", "mysql")));
	}

	@Test
	@DisplayName("string_agg排序子句在SQLServer/PG间正确转换")
	public void stringAggOrdering() {
		assertEquals("select string_agg(name,'-') within group (order by id) from t",
				n(c("select string_agg(name,'-' order by id) from t", "sqlserver")));
		assertEquals("select string_agg(name,'-' order by id) from t",
				n(c("select string_agg(name,'-') within group (order by id) from t", "postgresql")));
		// 多列数值拼接不得用+做加法;CONCAT+null守卫保持mysql concat语义
		String sqlServerMulti = n(c("select group_concat(a,b) from t", "sqlserver"));
		assertEquals("select string_agg(case when a is null or b is null then null else concat(a,b) end,',') from t",
				sqlServerMulti);
	}

	@Test
	@DisplayName("SQL Server周截断按ISO周一锚定,不受DATEFIRST影响")
	public void sqlServerWeekTruncation() {
		assertEquals("select DATEADD(day,-((DATEDIFF(day,0,create_time)%7+7)%7),CONVERT(date,create_time)) from t",
				n(c("select trunc(create_time,'IW') from t", "sqlserver")));
	}

	@Test
	@DisplayName("current_timestamp到Oracle保留TIMESTAMP WITH TIME ZONE语义")
	public void currentTimestampOracle() {
		assertEquals("select CURRENT_TIMESTAMP from t", n(c("select current_timestamp from t", "oracle")));
		assertEquals("select CURRENT_TIMESTAMP(6) from t", n(c("select current_timestamp(6) from t", "oracle")));
	}

	@Test
	@DisplayName("SQL末尾的裸关键字也必须转换")
	public void trailingKeyword() {
		assertEquals("select now()", n(c("select sysdate", "postgresql")));
		assertEquals("select CAST(GETDATE() AS date)", n(c("select current_date", "sqlserver")));
	}

	@Test
	@DisplayName("非法单参substr不得抛ArrayIndexOutOfBoundsException")
	public void malformedSubstrKept() {
		assertEquals("select substr(name) from t", n(c("select substr(name) from t", "postgresql")));
	}

	@Test
	@DisplayName("H2/SQLite可执行子集:改写产物真实执行结果正确")
	public void executableOnEmbeddedDatabases() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:funcdefect;DB_CLOSE_DELAY=-1", "sa", "");
				Statement st = conn.createStatement()) {
			assertEquals("x", query(st, c("select trim(from '  x  ') from (select 1) x", "h2")));
			assertTrue(query(st, c("select to_date('2026-03-20','yyyy-mm-dd') from (select 1) x", "h2"))
					.startsWith("2026-03-20"));
			// HH默认24小时、hh为12小时的真执行锁定
			assertEquals("14:30",
					query(st, c("select to_char(timestamp '2026-03-20 14:30:45','HH:MI') from (select 1) x", "h2")));
			assertEquals("02:30",
					query(st, c("select to_char(timestamp '2026-03-20 14:30:45','hh:MI') from (select 1) x", "h2")));
			// 字符串字面量日期格式化:H2 formatdatetime须CAST定型
			assertEquals("2026-03-20 14:30:45", query(st,
					c("select date_format('2026-03-20 14:30:45','yyyy-MM-dd HH:mm:ss') from (select 1) x", "h2")));
		}
		try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
				Statement st = conn.createStatement()) {
			assertEquals("2026-03-20", query(st, c("select to_char('2026-03-20','yyyy-mm-dd') from (select 1) x", "sqlite")));
			assertEquals("2026-03-20 10:30:45",
					query(st, c("select date_format('2026-03-20 10:30:45','yyyy-MM-dd HH:mm:ss') from (select 1) x", "sqlite")));
			assertEquals("x", query(st, c("select trim(from '  x  ') from (select 1) x", "sqlite")));
			assertEquals("14:30",
					query(st, c("select to_char('2026-03-20 14:30:45','HH:MI') from (select 1) x", "sqlite")));
			assertEquals("02:30",
					query(st, c("select to_char('2026-03-20 14:30:45','hh:MI') from (select 1) x", "sqlite")));
			// to_date含时间token:SQLite用datetime保留时分秒
			assertEquals("2026-03-20 14:30:45", query(st,
					c("select to_date('2026-03-20 14:30:45','yyyy-MM-dd hh24:mi:ss') from (select 1) x", "sqlite")));
		}
	}

	@Test
	public void nativeOuterCallKeepsConvertedInnerCall() throws Exception {
		String sql = c("select substr(mid(?,2,3),?,2)", "sqlite");
		assertEquals("select substr(substr(?,2,3),?,2)", sql);
		assertEquals("select nvl2(nvl(null,'x'),'yes','no') from dual",
				c("select nvl2(ifnull(null,'x'),'yes','no') from dual", "oracle"));
		String unsupported = "select substr(mid('abcdef',2,3) /* 保留 */)";
		assertEquals(unsupported, c(unsupported, "sqlite"));
		assertEquals(unsupported + ", substr('x',1,1)", c(unsupported + ", mid('x',1,1)", "sqlite"));
		try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
				PreparedStatement st = conn.prepareStatement(sql)) {
			st.setString(1, "abcdef");
			st.setInt(2, 2);
			try (ResultSet rs = st.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("cd", rs.getString(1));
			}
		}
	}

	@Test
	public void concatWsPropagatesNullSeparatorWithoutDroppingArguments() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
				Statement st = conn.createStatement()) {
			assertEquals("null", query(st, c("select concat_ws(NULL,'a',NULL)", "sqlite")));
			assertEquals("null", query(st, c("select concat_ws(t.sep,'a','b') from (select NULL as sep) t", "sqlite")));
			assertEquals("ab", query(st, c("select concat_ws('','a','b')", "sqlite")));
			assertEquals("a-b", query(st, c("select concat_ws(t.sep,'a',NULL,'b') from (select '-' as sep) t", "sqlite")));
		}
		assertEquals("select (case when ? is null then null else concat(?,'') end)",
				c("select concat_ws(?,?)", "sqlserver"));
		String positional = c("select concat_ws(?,?)", "h2");
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:");
				PreparedStatement st = conn.prepareStatement(positional)) {
			st.setString(1, "-");
			st.setString(2, "value");
			try (ResultSet rs = st.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("value", rs.getString(1));
			}
			st.setNull(1, java.sql.Types.VARCHAR);
			try (ResultSet rs = st.executeQuery()) {
				assertTrue(rs.next());
				assertNull(rs.getObject(1));
			}
		}
	}
	@Test
	@DisplayName("H2位置分隔符+列参数不再生成引用外层列的相关派生表")
	public void concatWsPositionalSeparatorWithColumnArgumentOnH2() throws Exception {
		String converted = c("select concat_ws(?, name, 'x') from w", "h2");
		// 只把分隔符放进values,列参数留在标量子查询的select列表
		assertTrue(converted.contains("from (values (?)) sqltoy_args(ws_arg0)"), converted);
		assertFalse(converted.contains("values (?, name"), converted);
		assertEquals(1, converted.chars().filter(ch -> ch == '?').count(), converted);
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:");
				Statement ddl = conn.createStatement()) {
			ddl.execute("create table w(name varchar(20))");
			ddl.execute("insert into w values('ab')");
			try (PreparedStatement st = conn.prepareStatement(converted)) {
				st.setString(1, "-");
				try (ResultSet rs = st.executeQuery()) {
					assertTrue(rs.next());
					assertEquals("ab-x", rs.getString(1));
				}
				// 分隔符为NULL时仍返回NULL（与MySQL语义一致）
				st.setNull(1, java.sql.Types.VARCHAR);
				try (ResultSet rs = st.executeQuery()) {
					assertTrue(rs.next());
					assertNull(rs.getObject(1));
				}
			}
		}
	}

	@Test
	public void concatWsNativeNullGuardIsStableAndBindsInOrder() throws Exception {
		String named = c("select concat_ws(:sep,:first,:second)", "sqlserver");
		assertTrue(named.contains("(:sep) is null"), named);
		assertEquals(named, c(named, "sqlserver"));
		assertEquals("select concat_ws('-',a,b) from t", c("select concat_ws('-',a,b) from t", "sqlserver"));
		String nullable = c("select concat_ws(nullif(t.sep,''),t.x,t.y) from t", "sqlserver");
		assertTrue(nullable.contains("(nullif(t.sep,'')) is null"), nullable);
		assertEquals(nullable, c(nullable, "sqlserver"));
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:");
				PreparedStatement st = conn.prepareStatement(c("select concat_ws(?,?,?)", "h2"))) {
			st.setString(1, "-");
			st.setString(2, "left");
			st.setString(3, "right");
			try (ResultSet rs = st.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("left-right", rs.getString(1));
			}
			st.setNull(1, java.sql.Types.VARCHAR);
			try (ResultSet rs = st.executeQuery()) {
				assertTrue(rs.next());
				assertNull(rs.getString(1));
			}
		}
	}

	@Test
	public void h2MixedColumnAndPositionalValueRemainsExecutable() throws Exception {
		String source = "select concat_ws(?, name, ?) from (select 'ab' as name) w";
		String sql = c(source, "h2");
		try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:");
				PreparedStatement statement = connection.prepareStatement(sql)) {
			statement.setString(1, "-");
			statement.setString(2, "x");
			try (ResultSet rows = statement.executeQuery()) {
				assertTrue(rows.next());
				assertEquals("ab-x", rows.getString(1), sql);
			}
		}
	}

	@Test
	public void decodeMatchesLiteralNullSearchInOrder() throws Exception {
		String decode = "select decode(status,'A','active',NULL,'missing','NULL','literal',status)"
				+ " from (select %s as status) t";
		try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
				Statement st = conn.createStatement()) {
			assertEquals("missing", query(st, c(String.format(decode, "null"), "sqlite")));
			assertEquals("active", query(st, c(String.format(decode, "'A'"), "sqlite")));
			assertEquals("literal", query(st, c(String.format(decode, "'NULL'"), "sqlite")));
			assertEquals("B", query(st, c(String.format(decode, "'B'"), "sqlite")));
			assertEquals("first", query(st, c("select decode(null,null,'first',null,'second','other')", "sqlite")));
		}
		String oracle =String.format(decode, "null");
		for (String dialect : new String[] { "oracle", "dm", "h2" }) {
			assertEquals(oracle, c(oracle, dialect));
		}
	}

	@Test
	public void instrKeepsPositionalArgumentsInSourceOrder() {
		assertEquals("select strpos(?,?)", c("select instr(?,?)", "postgresql"));
		assertEquals("select strpos(?,?)", c("select posstr(?,?)", "kingbase"));
		assertEquals("select posstr(?,?)", c("select instr(?,?)", "db2"));
		assertEquals("select locate_in_string(?,?,?)", c("select instr(?,?,?)", "db2"));
		assertEquals("select charindex(?,'a?')", c("select instr('a?',?)", "sqlserver"));
		assertEquals("select charindex(?,name,2) from t", c("select instr(name,?,2) from t", "sqlserver"));
		assertEquals("select position(:needle in :text)", c("select instr(:text,:needle)", "postgresql"));
		String src = "select instr(?,?,?)";
		for (String dialect : new String[] { "sqlserver", "postgresql", "sqlite" }) {
			assertEquals(src, c(src, dialect), dialect);
		}
	}

	@Test
	public void positionalInstrFamilyPreservesArgumentOrder() throws Exception {
		// MySQL系/H2: charindex/position 与 locate(needle,haystack[,start]) 同序,不能再对调为 instr(?,?)
		assertEquals("select locate(?,?)", c("select charindex(?,?)", "mysql"));
		assertEquals("select locate(?,?,?)", c("select charindex(?,?,?)", "mysql"));
		assertEquals("select locate(?,?)", c("select charindex(?,?)", "h2"));
		assertEquals("select locate(?,?)", c("select position(? in ?)", "tidb"));
		assertEquals("select locate(?,?)", c("select position(? in ?)", "starrocks"));
		// Oracle系/DM: instr(haystack,needle) 必须换序,用 dual 派生列按源顺序绑定
		for (String dialect : Arrays.asList("oracle", "oracle11", "dm", "oceanbase")) {
			for (String source : Arrays.asList("select charindex(?,?)", "select position(? in ?)", "select locate(?,?)")) {
				String sql = n(c(source, dialect));
				assertTrue(sql.contains("select ? as sqltoy_arg0, ? as sqltoy_arg1 from dual"), dialect + " " + sql);
				assertTrue(sql.contains("instr(sqltoy_arg1, sqltoy_arg0)"), dialect + " " + sql);
				assertFalse(sql.contains("instr(?,?)"), dialect + " " + sql);
			}
		}
		String oracle3 = n(c("select charindex(?,?,?)", "oracle"));
		assertTrue(oracle3.contains("instr(sqltoy_arg1, sqltoy_arg0, sqltoy_arg2)"), oracle3);
		assertTrue(oracle3.contains("? as sqltoy_arg0, ? as sqltoy_arg1, ? as sqltoy_arg2 from dual"), oracle3);
		// CH/SQLite/HANA 用派生列保持绑定顺序
		assertTrue(n(c("select locate(?,?)", "clickhouse")).contains("position(sqltoy_arg1, sqltoy_arg0)"));
		assertTrue(n(c("select charindex(?,?)", "sqlite")).contains("instr(sqltoy_arg1, sqltoy_arg0)"));
		assertTrue(n(c("select position(? in ?)", "hana")).contains("from dummy"));
		// H2/SQLite 真执行: 按源顺序绑定(子串,源串)应得 2 而不是 0
		for (String dialect : Arrays.asList("h2", "sqlite")) {
			try (Connection conn = "h2".equals(dialect)
					? DriverManager.getConnection("jdbc:h2:mem:instr_pos_order;DB_CLOSE_DELAY=-1", "sa", "")
					: DriverManager.getConnection("jdbc:sqlite::memory:")) {
				for (String source : Arrays.asList("select charindex(?,?)", "select position(? in ?)",
						"select locate(?,?)")) {
					String sql = c(source, dialect);
					try (PreparedStatement pst = conn.prepareStatement(sql)) {
						pst.setString(1, "dmi");
						pst.setString(2, "admin");
						try (ResultSet rs = pst.executeQuery()) {
							rs.next();
							assertEquals(2, rs.getInt(1), dialect + " " + source + " sql=" + sql);
						}
					}
				}
			}
		}
	}

	@Test
	public void positionalInstrThreeAndFourArgKeepEveryArgument() {
		// Oracle系/DM: charindex四参(第4参occurrence)须整体带入派生列,丢参即静默退化为"首次出现位置"
		for (String dialect : Arrays.asList("oracle", "oracle11", "dm")) {
			String four = n(c("select charindex(?,?,?,?)", dialect));
			assertTrue(four.contains("instr(sqltoy_arg1, sqltoy_arg0, sqltoy_arg2, sqltoy_arg3)"), dialect + " " + four);
			assertTrue(four.contains("? as sqltoy_arg3 from dual"), dialect + " " + four);
			assertEquals(four, n(c(four, dialect)), dialect + " 产物二次转换须幂等: " + four);
		}
		// MySQL系: 三参instr(str,sub,pos)前两参均为位置参数时同样保序(原locate(?,?,?)文本对调是空操作,静默返回0)
		for (String dialect : Arrays.asList("mysql", "mysql57", "tidb", "doris", "starrocks")) {
			String three = n(c("select instr(?,?,?)", dialect));
			assertTrue(three.contains("locate(sqltoy_arg1, sqltoy_arg0, sqltoy_arg2)"), dialect + " " + three);
			assertTrue(three.contains("? as sqltoy_arg0, ? as sqltoy_arg1, ? as sqltoy_arg2) sqltoy_args"), dialect + " " + three);
			assertEquals(three, n(c(three, dialect)), dialect + " 产物二次转换须幂等: " + three);
			// 含字面量的三参instr保持既有输出
			assertEquals("select locate(dmi,admin,2)", c("select instr(admin,dmi,2)", dialect), dialect);
		}
		// MySQL系/H2: 四参charindex超出locate参数个数,保留原函数交目标库响亮报错(不得丢占位符)
		for (String dialect : Arrays.asList("mysql", "mysql57", "tidb", "doris", "starrocks", "h2")) {
			assertEquals("select charindex(?,?,?,?)", c("select charindex(?,?,?,?)", dialect), dialect);
		}
		// hana: 三参派生列走 from dummy
		assertTrue(n(c("select charindex(?,?,?)", "hana")).contains("locate(sqltoy_arg1, sqltoy_arg0, sqltoy_arg2)"));
	}

	@Test
	public void dmDateAddTimeUnitsUseDecimalDivisor() {
		assertEquals("select (create_time + 5/24.0) from t",
				n(c("select date_add(create_time, INTERVAL 5 HOUR) from t", "dm")));
		assertEquals("select (create_time + 2/24.0) from t",
				n(c("select dateadd(hour,2,create_time) from t", "dm")));
		assertEquals("select (create_time + 30/1440.0) from t",
				n(c("select dateadd(minute,30,create_time) from t", "dm")));
		assertEquals("select (create_time + 45/86400.0) from t",
				n(c("select dateadd(second,45,create_time) from t", "dm")));
		assertEquals("select (create_time - 30/1440.0) from t",
				n(c("select date_sub(create_time, INTERVAL 30 MINUTE) from t", "dm")));
		// Oracle 仍走 NUMTODSINTERVAL(无须小数除)
		assertTrue(c("select dateadd(hour,2,create_time) from t", "oracle").contains("NUMTODSINTERVAL"));
	}

	@Test
	public void functionNameAndParenthesisMustBeAdjacent() {
		for (String gap : new String[] { " ", "\t", "\n" }) {
			String sql =String.format(("select nvl%1$s(a,b), instr%1$s(a,b), substr%1$s(a,1,2), find_in_set%1$s('a',tags),"
					+ " lpad%1$s(name,4,'0'), current_timestamp%1$s(6), sysdate%1$s(), systimestamp%1$s(),"
					+ " current_date%1$s() from t"), gap);
			assertEquals(sql, c(sql, "sqlserver"));
		}
	}

	@Test
	public void decodeMatchesRuntimeNullAndKeepsBranchOrder() throws Exception {
		String src = "select decode(status,?, 'match','miss') from (select cast(null as text) as status) t";
		try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
				PreparedStatement st = conn.prepareStatement(c(src, "sqlite"))) {
			st.setNull(1, java.sql.Types.VARCHAR);
			try (ResultSet rs = st.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("match", rs.getString(1));
			}
			st.setString(1, "NULL");
			try (ResultSet rs = st.executeQuery()) {
				assertTrue(rs.next());
				assertEquals("miss", rs.getString(1));
			}
		}
		String named = "select decode(t.status,:search,'first',NULL,'second','default') from t";
		assertTrue(c(named, "postgresql").contains("(t.status) is not distinct from (:search)"));
		assertTrue(c(named, "sqlserver").contains("(t.status) is null and (:search) is null"));
		assertTrue(c(src, "sqlserver").contains("from (values (status,?))"));
		assertTrue(c(src, "doris").contains("(status)<=>(?)"));
		assertTrue(c(src, "clickhouse").contains("when status=? then"));
	}

	@Test
	public void sqlServerKeepsScalarExpressionsWhereSubqueriesAreRestricted() {
		String concat = "select max(concat_ws(?,?,?)) from t";
		String instr = "select sum(coalesce(instr(?,?),0)) from t";
		String grouped = "select count(*) from t group by t.id, concat_ws(?,t.x,t.y)";
		String output = "insert into t output concat_ws(?,inserted.x,inserted.y) values ('a','b')";
		assertEquals(concat, c(concat, "sqlserver"));
		assertEquals(instr, c(instr, "sqlserver"));
		assertEquals(grouped, c(grouped, "sqlserver"));
		assertEquals(output, c(output, "sqlserver"));
		String ordered = "select t.id from t group by t.id,t.x,t.y order by concat_ws(?,t.x,t.y)";
		assertTrue(c(ordered, "sqlserver").contains("from (values (?,t.x,t.y))"));
		String decode = "select sum(decode(t.name,?,1,0)) from t";
		assertEquals(decode, c(decode, "sqlserver"));
		assertTrue(c("select max(concat_ws(:sep,:a,:b)) from t", "sqlserver").contains("(:sep) is null"));
	}

	@Test
	public void db2TimePartsTypeParameters() {
		assertEquals("select EXTRACT(HOUR FROM cast(:d as timestamp)) from sysibm.sysdummy1",
				n(c("select extract(hour from :d) from sysibm.sysdummy1", "db2")));
		assertEquals("select date_trunc('hour',cast(:d as timestamp)) from sysibm.sysdummy1",
				n(c("select date_trunc('hour',:d) from sysibm.sysdummy1", "db2")));
		assertEquals("select hour(cast(:d as timestamp)) from sysibm.sysdummy1",
				n(c("select hour(:d) from sysibm.sysdummy1", "db2")));
	}

	@Test
	public void concatWsAvoidsCoalesceWithMultipleParameters() {
		for (String dialect : Arrays.asList("oracle", "db2")) {
			String sql = n(c("select concat_ws('-', :a, :b, :c) from t", dialect));
			assertTrue(sql.contains("when :a is null and :b is null"), dialect + " " + sql);
			assertFalse(sql.contains("coalesce(:a,:b)"), dialect + " " + sql);
		}
	}

	@Test
	public void db2SubstrGuardIsIdempotent() {
		for (String sql : Arrays.asList("select substr(:a,2,3) from sysibm.sysdummy1",
				"select substr(:a,2) from sysibm.sysdummy1", "select substr('abcdef',2,3) from sysibm.sysdummy1",
				"select substr(:a,-3,2) from sysibm.sysdummy1")) {
			String once = c(sql, "db2");
			assertEquals(once, c(once, "db2"), sql);
		}
	}

	@Test
	public void openGaussDateDiffTruncatesTimePart() {
		for (String sql : Arrays.asList("select datediff(day,'2026-01-15 10:30:00','2026-01-20 09:00:00')",
				"select datediff('2026-01-15 10:30:00','2026-01-20 09:00:00')")) {
			String converted = c(sql, "opengauss");
			assertFalse(converted.contains("::date -"), converted);
			assertTrue(converted.contains("::timestamp"), converted);
		}
	}

	@Test
	public void concatWsGuardsNamedNullSeparator() {
		for (String dialect : Arrays.asList("oracle", "oracle11", "db2", "hana")) {
			String sql = n(c("select concat_ws(:sep,:a,:b) from t", dialect));
			assertTrue(sql.contains("case when :sep is null then null else"), dialect + " " + sql);
		}
	}

	@Test
	public void clickHouseDateDiffUsesElapsedUnitsAndIsIdempotent() {
		String hour = c("select datediff(hour,'2026-01-15 10:30:00','2026-01-15 12:00:00')", "clickhouse");
		assertTrue(hour.contains("toUnixTimestamp") && hour.contains("intDiv"), hour);
		assertEquals(hour, c(hour, "clickhouse"));
		String minute = c("select datediff(minute,'2026-01-15 10:30:00','2026-01-15 12:00:00')", "clickhouse");
		assertTrue(minute.contains("intDiv") && minute.contains(",60)"), minute);
		String second = c("select datediff(second,'2026-01-15 10:30:00','2026-01-15 12:00:00')", "clickhouse");
		assertFalse(second.contains("dateDiff("), second);
	}

	@Test
	public void clickHouseBareCurrentDateUsesToday() {
		String bare = c("select current_date from t", "clickhouse");
		assertTrue(bare.contains("today()"), bare);
		assertEquals(bare, c(bare, "clickhouse"));
	}

	private static String query(Statement st, String sql) throws Exception {
		try (ResultSet rs = st.executeQuery(sql)) {
			rs.next();
			return String.valueOf(rs.getObject(1));
		}
	}
}
