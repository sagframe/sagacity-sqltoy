package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * 回归测试：字面量掩码(SqlUtil.maskSqlQuotes，SqlConfigParseUtils.maskLiterals的底层实现)在sql不含任何可起引字符时
 * 不做逐字符扫描、直接返回同一引用。maskLiterals改写到SqlUtil后丢了原实现"无单引号直接返回"的快速通道：结果仍是
 * 同一引用(扫描全串后发现无需掩码才返回原串)，但常规sql每次都要扫描(7千字符约9微秒，原实现约0.1微秒)。
 * 掩码只由'、"、`、[、$tag$、e'、q'触发，故不含这些字符时结果必然不变；本类同时固化各类字面量的掩码形态
 */
public class SqlUtilMaskQuotesFastPathTest {

	@Test
	public void maskLiteralsReturnsSameReferenceWithoutQuoteCharacters() {
		String[] sqls = { "select a.id, a.name from t_order a where a.status = :status and a.create_time >= :begin order by a.id",
				"select * from t where a = ? and b = :b #[and c = ?]",
				// 双引号/反引号/方括号不是字面量掩码的起引字符
				"select \"name\", `code`, [qty] from t where id = :id",
				"update t set a = :a where id = :id #[and b = ?] -- note\n and c = :c", "" };
		for (String sql : sqls) {
			for (boolean backslashEscape : new boolean[] { false, true }) {
				assertSame(sql, SqlConfigParseUtils.maskLiterals(sql, backslashEscape), "sql:" + sql);
				assertSame(sql, SqlUtil.maskSqlLiterals(sql, backslashEscape), "sql:" + sql);
			}
		}
	}

	@Test
	public void maskSqlQuotesReturnsSameReferenceWithoutQuoteCharacters() {
		String sql = "select a.id, b.name from t_order a join t_customer b on a.cid = b.id where a.status = :status";
		assertSame(sql, SqlUtil.maskSqlQuotes(sql, false, DBType.UNDEFINE));
		// 非方括号方言的[不参与掩码:逐字符扫描后同样原样返回
		String bracket = "select [a(b] from t";
		assertSame(bracket, SqlUtil.maskSqlQuotes(bracket, false, DBType.MYSQL));
	}

	@Test
	public void fastPathLeavesEveryStringWithoutQuoteStartUnchanged() {
		// 穷举:不含'与$的任意串(含引号外的其它符号)掩码后与原串是同一对象
		char[] alphabet = { 'a', 'E', 'q', ':', '?', '"', '`', '[', '(', ')', '\\', ' ' };
		long total = 0;
		for (int len = 0; len <= 4; len++) {
			long combos = 1;
			for (int i = 0; i < len; i++) {
				combos *= alphabet.length;
			}
			for (long code = 0; code < combos; code++) {
				char[] chars = new char[len];
				long v = code;
				for (int i = 0; i < len; i++) {
					chars[i] = alphabet[(int) (v % alphabet.length)];
					v /= alphabet.length;
				}
				String sql = new String(chars);
				total++;
				for (boolean backslashEscape : new boolean[] { false, true }) {
					assertSame(sql, SqlConfigParseUtils.maskLiterals(sql, backslashEscape), "sql:[" + sql + "]");
				}
				if (sql.indexOf('"') == -1 && sql.indexOf('`') == -1 && sql.indexOf('[') == -1) {
					assertSame(sql, SqlUtil.maskSqlQuotes(sql, false, DBType.SQLSERVER), "sql:[" + sql + "]");
				}
			}
		}
		assertEquals(1 + 12 + 144 + 1728 + 20736, total);
	}

	@Test
	public void maskLiteralsStillMasksEveryLiteralKind() {
		// 快速通道只前置了"必然不变"的判断，各类字面量的掩码形态保持原样(等长，单引号边界保留)
		assertEquals("select " + "'" + spaces(2) + "'" + " as v", mask("select 'a(' as v", false));
		// mysql系\'转义引号属字面量内容
		assertEquals("select " + "'" + spaces(4) + "'" + " as v", mask("select 'a\\'(' as v", true));
		// PostgreSQL E''：前缀e一并置空，\'不终结字面量(与backslashEscape开关无关)
		assertEquals("select " + spaces(1) + "'" + spaces(2) + "'" + " as v", mask("select E'a(' as v", false));
		assertEquals("select " + spaces(1) + "'" + spaces(4) + "'" + " as v", mask("select e'a\\'(' as v", false));
		// PostgreSQL $tag$：整段(含分隔符)置空
		assertEquals("select " + spaces(6) + " as v", mask("select $$a($$ as v", false));
		assertEquals("select " + spaces(12) + " as v", mask("select $tag$a($tag$ as v", false));
		// Oracle q''：前缀q置空，定界符之间([a(]共4字符)置空
		assertEquals("select " + spaces(1) + "'" + spaces(4) + "'" + " as v", mask("select q'[a(]' as v", false));
		// 未闭合的字面量:其后内容全部置空
		assertEquals("select " + "'" + spaces(4), mask("select 'a(b(", false));
	}

	@Test
	public void maskSqlQuotesStillMasksIdentifiers() {
		assertEquals("select " + spaces(6) + " as v",
				SqlUtil.maskSqlQuotes("select \"it's\" as v", false, DBType.UNDEFINE));
		assertEquals("select " + spaces(6) + " as v", SqlUtil.maskSqlQuotes("select `it's` as v", true, DBType.MYSQL));
		assertEquals("select " + spaces(5) + " from t",
				SqlUtil.maskSqlQuotes("select [a(b] from t", false, DBType.SQLSERVER));
		assertEquals("select " + spaces(5) + " from t",
				SqlUtil.maskSqlQuotes("select [a(b] from t", false, DBType.SQLITE));
	}

	private static String spaces(int count) {
		// jre8同步适配:" ".repeat(count)(JDK11)改charFill
		return charFill(' ', count);
	}

	private static String mask(String sql, boolean backslashEscape) {
		String masked = SqlConfigParseUtils.maskLiterals(sql, backslashEscape);
		assertEquals(sql.length(), masked.length(), "掩码须与原串等长:" + sql);
		return masked;
	}

	// jre8同步适配:String.repeat(JDK11)改循环拼接
	private static String charFill(char c, int count) {
		StringBuilder sb = new StringBuilder(Math.max(count, 0));
		for (int i = 0; i < count; i++) {
			sb.append(c);
		}
		return sb.toString();
	}

	private static String repeatText(String text, int count) {
		StringBuilder sb = new StringBuilder(text.length() * Math.max(count, 0));
		for (int i = 0; i < count; i++) {
			sb.append(text);
		}
		return sb.toString();
	}
}
