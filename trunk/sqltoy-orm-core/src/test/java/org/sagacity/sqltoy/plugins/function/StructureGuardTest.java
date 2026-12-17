package org.sagacity.sqltoy.plugins.function;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 回归：表名/CTE/别名结构守卫(B1-2)。insert into X(、create table X(、WITH [RECURSIVE] X(col)、
 * 逗号并列CTE的X(col)、AS 裸别名、IF NOT EXISTS X(、REFERENCES X(、CREATE [UNIQUE] INDEX ... ON [ONLY] X(、
 * CREATE FUNCTION X(、CREATE [MATERIALIZED] VIEW X(col) 均为标识符定义,不得当函数改写;
 * Oracle START WITH year(...)是真函数必须放行;FROM 表函数带列定义清单 X(...) AS (id integer) 是真实调用
 * (不是CTE),必须照常转换。无AS别名列清单属极边缘不规范形态,不覆盖。
 */
public class StructureGuardTest {

	@BeforeAll
	static void initialize() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	private static String c(String sql, String dialect) {
		return FunctionUtils.getDialectSql(sql, dialect);
	}

	private static String query(Statement st, String sql) throws Exception {
		try (ResultSet rs = st.executeQuery(sql)) {
			return rs.next() ? String.valueOf(rs.getObject(1)) : null;
		}
	}

	@Test
	public void insertAndCreateTableNamesPreserved() throws Exception {
		String insert = "insert into concat(id,label) values(1,'x')";
		assertEquals(insert, c(insert, "sqlite"));
		assertEquals(insert, c(insert, "kingbase"));
		String create = "create table year(id int)";
		assertEquals(create, c(create, "sqlite"));
		try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:"); Statement st = conn.createStatement()) {
			st.execute(c(create, "sqlite"));
			st.execute(c("insert into year(id) values(2024)", "sqlite"));
			assertEquals("2024", query(st, c("select id from year", "sqlite")));
			st.execute("create table concat(id int, label text)");
			st.execute(c(insert, "sqlite"));
			assertEquals("x", query(st, c("select label from concat where id=1", "sqlite")));
		}
	}

	@Test
	public void cteNamesPreservedIncludingRecursive() throws Exception {
		String cte = "WITH year(id) AS (select 2024) select id from year";
		assertEquals(cte, c(cte, "sqlite"));
		assertEquals(cte, c(cte, "kingbase"));
		String recursive = "with recursive year(id) as (values(1) union all select id+1 from year where id<3) select max(id) from year";
		assertEquals(recursive, c(recursive, "sqlite"));
		try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:"); Statement st = conn.createStatement()) {
			assertEquals("2024", query(st, c(cte, "sqlite")));
			assertEquals("3", query(st, c(recursive, "sqlite")));
		}
	}

	@Test
	public void bareAliasesPreserved() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:"); Statement st = conn.createStatement()) {
			String sql = "select 7 as sysdate";
			assertEquals(sql, c(sql, "sqlite"));
			assertEquals("7", query(st, c(sql, "sqlite")));
			String multi = "select 1 as now,2 as current_timestamp";
			assertEquals(multi, c(multi, "sqlite"));
		}
	}

	@Test
	public void oracleStartWithIsRealFunctionAndConverts() {
		String sql = "select 1 from dual start with year(date '2024-02-29')=2024 connect by level<=1";
		String converted = c(sql, "oracle");
		assertTrue(converted.contains("EXTRACT(YEAR FROM"), converted);
	}

	@Test
	public void normalCallsAndMixedUnaffected() throws Exception {
		assertEquals("select EXTRACT(YEAR FROM create_time) from t", c("select year(create_time) from t", "oracle"));
		// insert目标表名跳过,select源内真实函数仍转换
		String mixed = "insert into concat(id,label) select 1,concat(a,b) from t";
		String converted = c(mixed, "sqlite");
		assertTrue(converted.startsWith("insert into concat(id,label) select 1,"), converted);
		assertTrue(converted.contains("(a)||(b)"), converted);
		// CTE定义名跳过,CTE体内真实函数仍转换
		String cteBody = "with year(id) as (select year(create_time) from t) select id from year";
		String convertedCte = c(cteBody, "sqlite");
		assertTrue(convertedCte.startsWith("with year(id) as (select "), convertedCte);
		assertTrue(convertedCte.contains("strftime('%Y'"), convertedCte);
	}

	/**
	 * 回归:逗号并列CTE的列清单(B1-2补充)。此前第二CTE起前词为空被当函数改写,strpos等单参适配器还会越界;
	 * 首个CTE/递归CTE已由with/recursive前词覆盖,此处锁定第二个起的CTE名。
	 */
	@Test
	public void commaSeparatedCteColumnListsPreserved() throws Exception {
		String two = "with a as (select 1), year(id) as (select 2) select id from year";
		assertEquals(two, c(two, "sqlite"));
		assertEquals(two, c(two, "oracle"));
		String three = "with a as (select 1), concat(id,label) as (select 2), month(id) as (select 3) select 1";
		assertEquals(three, c(three, "sqlite"));
		// 逗号前带换行
		String newline = "with a as (select 1)\n, year(id) as (select 2) select 1";
		assertEquals(newline, c(newline, "sqlite"));
		// 递归CTE后并列
		String recursive = "with recursive a as (values(1)), year(id) as (select 2) select 1";
		assertEquals(recursive, c(recursive, "sqlite"));
		// PG/SQLite物化修饰形态
		String materialized = "with a as (select 1), year(id) as not materialized (select 2) select 1";
		assertEquals(materialized, c(materialized, "sqlite"));
		// 子查询内嵌WITH同样只跳过CTE名
		String nested = "select * from (with a as (select 1), year(id) as (select 2) select id from year) x";
		assertEquals(nested, c(nested, "sqlite"));
		// CTE体内真实函数仍须转换
		String body = "with a as (select 1), year(id) as (select year(create_time) from t) select id from year";
		String converted = c(body, "oracle");
		assertTrue(converted.startsWith("with a as (select 1), year(id) as (select EXTRACT(YEAR FROM create_time)"),
				converted);
		try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
				Statement st = conn.createStatement()) {
			assertEquals("2", query(st, c(two, "sqlite")));
		}
	}

	/**
	 * 回归:DDL定义位(B1-2补充):IF NOT EXISTS/CREATE INDEX ... ON/REFERENCES/CREATE FUNCTION 后是标识符,
	 * 而JOIN ... ON后的同名函数仍须转换。
	 */
	@Test
	public void ddlIdentifierPositionsPreserved() {
		assertEquals("create table if not exists year(id int)",
				c("create table if not exists year(id int)", "sqlite"));
		assertEquals("create index idx on year(id)", c("create index idx on year(id)", "oracle"));
		assertEquals("create unique index idx on year(id)", c("create unique index idx on year(id)", "oracle"));
		assertEquals("create index concurrently idx on year(id)",
				c("create index concurrently idx on year(id)", "postgresql"));
		assertEquals("create index audit_year_idx on only year(id)",
				c("create index audit_year_idx on only year(id)", "postgresql"));
		assertEquals("create index if not exists idx on only year(id)",
				c("create index if not exists idx on only year(id)", "postgresql"));
		assertEquals("create bitmap index idx on year(id)", c("create bitmap index idx on year(id)", "oracle"));
		assertEquals("create nonclustered columnstore index idx on sysdate(id)",
				c("create nonclustered columnstore index idx on sysdate(id)", "sqlserver"));
		// 非索引语境下同样函数必须转换,证明上述断言非空转
		assertTrue(c("select year(id) from t", "oracle").contains("EXTRACT(YEAR FROM id)"));
		assertTrue(c("select sysdate(id) from t", "sqlserver").contains("sysdatetime()"));
		assertEquals("create nonclustered index idx on year(id)",
				c("create nonclustered index idx on year(id)", "sqlserver"));
		assertEquals("create fulltext index idx on year(id)",
				c("create fulltext index idx on year(id)", "mysql"));
		assertEquals("create table t (id int references year(id))",
				c("create table t (id int references year(id))", "oracle"));
		assertEquals("create function year(x int) returns int",
				c("create function year(x int) returns int", "sqlite"));
		assertEquals("create or replace view year(id) as select 1",
				c("create or replace view year(id) as select 1", "oracle"));
		assertEquals("create materialized view year(id) as select 1",
				c("create materialized view year(id) as select 1", "postgresql"));
		// 索引表达式内的函数是真调用,仍须转换
		assertTrue(c("create index idx on t (year(d))", "postgresql").contains("EXTRACT(YEAR FROM d)"));
		// JOIN ... ON后的真实函数不得被CREATE INDEX守卫误伤
		String join = "select * from t join u on year(t.d)=2024";
		assertTrue(c(join, "oracle").contains("EXTRACT(YEAR FROM t.d)"), c(join, "oracle"));
	}

	/**
	 * 回归:标识符定义被误识别后的单参适配器越界(instr/charindex/locate/strpos/posstr至少两参)
	 */
	@Test
	public void singleArgumentCallsDoNotThrow() {
		String cte = "with a as (select 1), strpos(id) as (select 2) select 1";
		assertEquals(cte, c(cte, "sqlite"));
		String ddl = "create table if not exists instr(id int)";
		assertEquals(ddl, c(ddl, "sqlserver"));
		// 真实单参错误写法原样保留交数据库报错,不得抛ArrayIndexOutOfBoundsException
		assertEquals("select instr(name) from t", c("select instr(name) from t", "sqlserver"));
	}

	/**
	 * 回归(D1真库):FROM表函数带列定义清单 `f(...) AS (id integer)` 是真实调用而非CTE,
	 * 自定义函数适配器必须照常转换(仅凭") AS ("判定会把这类合法写法整体跳过,真库表现为函数不存在)。
	 */
	@Test
	public void tableFunctionWithColumnDefinitionListStillConverts() {
		String sql = "select id from audit_json_row('{\"id\":7}') as (id integer)";
		FunctionUtils.setFunctionConverts(Arrays.asList(JsonRowConvert.class.getName()));
		try {
			assertEquals("select id from json_to_record('{\"id\":7}') as (id integer)", c(sql, "postgresql"));
		} finally {
			FunctionUtils.setFunctionConverts(Arrays.asList("default"));
		}
		// 内置函数的表函数形态同样按函数调用转换
		assertTrue(c("select id from year(d) as (id integer)", "oracle").contains("EXTRACT(YEAR FROM d)"));
	}

	/**
	 * 回归(D2真库):索引守卫必须逐句生效——CREATE INDEX的ON不得跨语句吞掉下一条UPDATE/SELECT中
	 * JOIN ... ON后的函数转换(静默0行更新);分号分隔与SQL Server允许的仅换行分隔、反向顺序均逐句独立。
	 */
	@Test
	public void createIndexGuardDoesNotCrossSemicolon() {
		String batch = "create index audit_batch_idx on #sqltoy_review(id); "
				+ "update target set hit=1 from #sqltoy_review target "
				+ "join (values ('admin')) as sample(code) on substring(sample.code,-2,2)='in'";
		String converted = c(batch, "sqlserver");
		assertTrue(converted.startsWith("create index audit_batch_idx on #sqltoy_review(id);"), converted);
		assertFalse(converted.contains("on substring(sample.code,-2,2)"), converted);
		assertTrue(converted.contains("len(sample.code)"), converted);
		// 反向顺序:第二条索引语句的表名仍须保持,第一条JOIN ON函数仍须转换
		String reversed = "select * from t join u on year(t.d)=2024; create index idx on year(id)";
		String convertedReversed = c(reversed, "oracle");
		assertTrue(convertedReversed.startsWith("select * from t join u on EXTRACT(YEAR FROM t.d)=2024;"),
				convertedReversed);
		assertTrue(convertedReversed.endsWith("create index idx on year(id)"), convertedReversed);
		// SQL Server批处理允许省略分号:仅换行分隔时同样须逐句独立
		String newlineBatch = "create index audit_batch_idx on #sqltoy_review(id)\n" + "update target set hit=1 from "
				+ "#sqltoy_review target join (values ('admin')) as sample(code) on substring(sample.code,-2,2)='in'";
		String convertedNewline = c(newlineBatch, "sqlserver");
		assertFalse(convertedNewline.contains("on substring(sample.code,-2,2)"), convertedNewline);
		assertTrue(convertedNewline.contains("len(sample.code)"), convertedNewline);
		String reversedNewline = "select * from t join u on year(t.d)=2024\ncreate index idx on year(id)";
		String convertedReversedNewline = c(reversedNewline, "oracle");
		assertTrue(convertedReversedNewline.startsWith("select * from t join u on EXTRACT(YEAR FROM t.d)=2024\n"),
				convertedReversedNewline);
		assertTrue(convertedReversedNewline.endsWith("create index idx on year(id)"), convertedReversedNewline);
	}

	@Test
	public void laterCteKeepsNameAfterConversionInEarlierCte() {
		String sql = "with stats(x) as (select substr('abcd',2,2)), "
				+ "substr(x,y) as (select 'c','d') select substr.x from stats cross join substr";
		assertEquals(sql.replace("select substr(", "select substring("), c(sql, "postgresql"));
	}

	@Test
	public void spacedTableAliasWithColumnListKeepsOriginalSql() {
		String sql = "select nvl.a from (values ('a','b')) nvl (a,b)";
		assertEquals(sql, c(sql, "postgresql"));
	}

	@Test
	public void indexNameWithDigitIsReadAsOneIdentifier() {
		String sql = "create index index1 on nvl(id,label)";
		assertEquals(sql, c(sql, "postgresql"));
		String expressionIndex = "create index index1 on nvl((nvl(label,'x')))";
		assertEquals("create index index1 on nvl((coalesce(label,'x')))", c(expressionIndex, "postgresql"));
	}
	/**
	 * 探针用最小自定义适配器:audit_json_row(...) -> json_to_record(...)
	 */
	public static class JsonRowConvert extends IFunction {
		private static final java.util.regex.Pattern PATTERN = java.util.regex.Pattern
				.compile("(?i)\\Waudit_json_row\\(");

		@Override
		public String dialects() {
			return ALL;
		}

		@Override
		public java.util.regex.Pattern regex() {
			return PATTERN;
		}

		@Override
		public String wrap(int dialect, String functionName, boolean hasArgs, String... args) {
			if (args != null && args.length == 1) {
				return "json_to_record(" + args[0] + ")";
			}
			return IGNORE;
		}
	}
}