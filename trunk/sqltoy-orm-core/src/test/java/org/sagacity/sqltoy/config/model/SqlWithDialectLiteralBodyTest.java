package org.sagacity.sqltoy.config.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.SqlToyThreadDataHolder;
import org.sagacity.sqltoy.dialect.utils.DialectUtils;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;

/**
 * 验证 PostgreSQL 和 Oracle 字面量中的括号、撇号对 CTE 提取、集合查询和计数的影响。
 */
public class SqlWithDialectLiteralBodyTest {
	private Boolean jvmEscaping;
	private DBProfile threadProfile;

	@BeforeEach
	public void isolateBackslashConvention() {
		// isBackslashEscapeDialect分层为全局开关 > 线程连接档案 > 方言，清空前两层以单测方言这一层
		jvmEscaping = SqlToyConstants.backslashEscaping;
		threadProfile = SqlToyThreadDataHolder.getDBProfile();
		SqlToyConstants.backslashEscaping = null;
		SqlToyThreadDataHolder.clearDBProfile();
	}

	@AfterEach
	public void restoreBackslashConvention() {
		SqlToyConstants.backslashEscaping = jvmEscaping;
		SqlToyThreadDataHolder.setDBProfile(threadProfile);
	}

	@Test
	public void dollarQuotedBodyWithBracketParses() {
		// 修复前:$$ ( $$里的'('被计入深度，体配不上抛异常
		String sql = "with x as (select $$ ( $$ as v) select * from x";
		SqlWithAnalysis w = new SqlWithAnalysis(sql, DBType.POSTGRESQL);
		assertTrue(w.isHasWith());
		assertEquals(1, w.getWithSqlSet().size());
		assertEquals("x", w.getWithSqlSet().get(0)[0]);
		assertEquals("select $$ ( $$ as v", w.getWithSqlSet().get(0)[2]);
		assertEquals("with x as (select $$ ( $$ as v) ", w.getWithSql());
		assertEquals("select * from x", w.getRejectWithSql().trim());
	}

	@Test
	public void dollarQuotedBodyWithApostropheParsesAllCtes() {
		// 修复前:$$it's$$里的撇号使只认识'...'的扫描器引号奇偶错位，首个CTE体即配不上而抛异常
		String sql = "with x as (select $$it's$$ as v), y as (select 2 as id) select * from x join y on 1=1";
		SqlWithAnalysis w = new SqlWithAnalysis(sql, DBType.POSTGRESQL);
		assertEquals(2, w.getWithSqlSet().size());
		assertEquals("x", w.getWithSqlSet().get(0)[0]);
		assertEquals("y", w.getWithSqlSet().get(1)[0]);
		assertEquals("select $$it's$$ as v", w.getWithSqlSet().get(0)[2]);
		assertEquals("select 2 as id", w.getWithSqlSet().get(1)[2]);
		assertEquals("with x as (select $$it's$$ as v), y as (select 2 as id) ", w.getWithSql());
		assertEquals("select * from x join y on 1=1", w.getRejectWithSql().trim());
	}

	@Test
	public void escapeStringBodyParses() {
		// 修复前:E'it\'(s'按标准语义在\'的引号处认为字面量终结，随后的'又开启新字面量吞掉体的收尾括号
		String sql = "with x as (select E'it\\'(s' as v) select * from x";
		SqlWithAnalysis w = new SqlWithAnalysis(sql, DBType.POSTGRESQL);
		assertEquals(1, w.getWithSqlSet().size());
		assertEquals("select E'it\\'(s' as v", w.getWithSqlSet().get(0)[2]);
		assertEquals("select * from x", w.getRejectWithSql().trim());
	}

	@Test
	public void oracleQQuoteBodyParsesAllCtes() {
		// 修复前:q'[it's (]'里的撇号使引号奇偶错位、'('被计入深度
		String sql = "with x as (select q'[it's (]' as v), y as (select 2 from dual) select * from x, y";
		SqlWithAnalysis w = new SqlWithAnalysis(sql, DBType.ORACLE);
		assertEquals(2, w.getWithSqlSet().size());
		assertEquals("select q'[it's (]' as v", w.getWithSqlSet().get(0)[2]);
		assertEquals("select 2 from dual", w.getWithSqlSet().get(1)[2]);
		assertEquals("with x as (select q'[it's (]' as v), y as (select 2 from dual) ", w.getWithSql());
		assertEquals("select * from x, y", w.getRejectWithSql().trim());
	}

	@Test
	public void plainLiteralBodiesUnchanged() {
		String first = "select ')' as mark from t";
		String second = "select 'it''s ) ( ok' as v, (select 1) as c, 'a\\' as path from x";
		SqlWithAnalysis parsed = new SqlWithAnalysis("with x as (" + first + "), y as (" + second + ") select * from y");
		assertEquals(first, parsed.getWithSqlSet().get(0)[2]);
		assertEquals(second, parsed.getWithSqlSet().get(1)[2]);
		assertEquals("select * from y", parsed.getFootSql());
	}

	@Test
	public void dialectLiteralsInSecondCte() {
		String pgBody = "select $tag$ ) $tag$ as v, E'a\\'(b' as s from x";
		SqlWithAnalysis pg = new SqlWithAnalysis("with x as (select 1), y as (" + pgBody + ") select * from y",
				DBType.POSTGRESQL);
		assertEquals(pgBody, pg.getWithSqlSet().get(1)[2]);
		assertEquals("select * from y", pg.getFootSql());
		String oracleBody = "select q'[it's (]' as v from x";
		SqlWithAnalysis oracle = new SqlWithAnalysis(
				"with x as (select 1 as id from dual), y as (" + oracleBody + ") select * from y", DBType.ORACLE);
		assertEquals(oracleBody, oracle.getWithSqlSet().get(1)[2]);
		assertEquals("select * from y", oracle.getFootSql());
	}

	@Test
	public void plainLiteralInputsMatchTheFormerScannerExhaustively() {
		parseExhaustive(new char[] { '(', ')', 'a', '\'', ' ' }, 8);
	}

	@Test
	public void backslashInputsMatchTheFormerScannerExhaustively() {
		parseExhaustive(new char[] { '(', ')', '\'', '\\', ' ' }, 7);
	}

	// 用原扫描器独立计算普通字符串下的闭合位置，分别校验标准 SQL 和 MySQL 转义规则。
	private static void parseExhaustive(char[] alphabet, int maxLength) {
		String prefix = "with a as (";
		int combos = 1;
		for (int len = 0; len <= maxLength; len++) {
			char[] chars = new char[len];
			for (int code = 0; code < combos; code++) {
				int v = code;
				for (int i = 0; i < len; i++) {
					chars[i] = alphabet[v % alphabet.length];
					v /= alphabet.length;
				}
				String sql = prefix + new String(chars) + ") select * from a";
				for (boolean backslashEscape : new boolean[] { false, true }) {
					int end = StringUtil.getSymMarkIndexSkipQuoted("(", ")", sql, 0, backslashEscape);
					if (end < 0) {
						assertThrows(IllegalArgumentException.class, () -> new SqlWithAnalysis(sql, backslashEscape), sql);
					} else {
						SqlWithAnalysis parsed = new SqlWithAnalysis(sql, backslashEscape);
						assertEquals(1, parsed.getWithSqlSet().size(), sql);
						assertEquals(sql.substring(prefix.length(), end), parsed.getWithSqlSet().get(0)[2], sql);
					}
				}
			}
			combos *= alphabet.length;
		}
	}

	@Test
	public void hasUnionNoLongerThrowsForNestedWithAfterEscapeString() {
		// 修复前(掩码改写后):hasWith认出嵌套with -> SqlWithAnalysis解析时体的括号配不上而抛异常
		String sql = "select a from t1 where x = E'a\\'b' union all (with x as (select E'c\\'d' as a) select * from x)";
		assertTrue(SqlUtil.hasUnion(sql, false));
	}

	@Test
	public void countBySqlAcceptsDollarQuotedCteBody() throws Exception {
		// 修复前:getCountBySql在SqlWithAnalysis处抛IllegalArgumentException，count查询无法执行
		String sql = "with x as (select $$it's$$ as v from t) select * from x";
		SqlToyConfig config = new SqlToyConfig(null);
		config.setHasWith(true);
		CountRecorder recorder = new CountRecorder();
		Long count = DialectUtils.getCountBySql(new SqlToyContext(), config, sql, new Object[0], false, null,
				recorder.connection(), DBType.POSTGRESQL);
		assertEquals(Long.valueOf(7L), count);
		// with定义原样置前(count改写不触碰$$里的内容)，主体改写为对x的直接计数；空白归一后比较
		String countSql = recorder.sql.replaceAll("\\s+", " ").trim();
		assertTrue(countSql.startsWith("with x as (select $$it's$$ as v from t)"), "实际count语句:" + recorder.sql);
		assertTrue(countSql.endsWith("select count(1) from x"), "实际count语句:" + recorder.sql);
	}

	/**
	 * 仅支持count查询所需方法的Connection mock：记录prepareStatement的语句，查询固定返回一行7
	 */
	private static final class CountRecorder {
		String sql;

		Connection connection() {
			final AtomicBoolean open = new AtomicBoolean(true);
			ResultSet resultSet = (ResultSet) Proxy.newProxyInstance(CountRecorder.class.getClassLoader(),
					new Class<?>[] { ResultSet.class }, (proxy, method, args) -> {
						if ("next".equals(method.getName())) {
							return open.getAndSet(false);
						}
						if ("getLong".equals(method.getName())) {
							return Long.valueOf(7L);
						}
						return defaultReturn(method.getReturnType());
					});
			PreparedStatement statement = (PreparedStatement) Proxy.newProxyInstance(
					CountRecorder.class.getClassLoader(), new Class<?>[] { PreparedStatement.class },
					(proxy, method, args) -> {
						if ("executeQuery".equals(method.getName())) {
							return resultSet;
						}
						return defaultReturn(method.getReturnType());
					});
			return (Connection) Proxy.newProxyInstance(CountRecorder.class.getClassLoader(),
					new Class<?>[] { Connection.class }, (proxy, method, args) -> {
						if ("prepareStatement".equals(method.getName()) && args != null && args[0] instanceof String) {
							sql = (String) args[0];
							return statement;
						}
						return defaultReturn(method.getReturnType());
					});
		}

		private static Object defaultReturn(Class<?> type) {
			if (type == boolean.class) {
				return false;
			}
			if (type == int.class) {
				return 0;
			}
			if (type == long.class) {
				return 0L;
			}
			return null;
		}
	}
}
