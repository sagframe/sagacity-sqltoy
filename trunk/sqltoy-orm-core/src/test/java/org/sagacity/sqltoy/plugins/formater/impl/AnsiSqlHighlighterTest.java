package org.sagacity.sqltoy.plugins.formater.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.utils.DataSourceUtils;

/**
 * AnsiSqlHighlighter 方言关键词着色与字面量/注释保护
 */
public class AnsiSqlHighlighterTest {

	private final AnsiSqlHighlighter highlighter = new AnsiSqlHighlighter();

	/**
	 * 字面量反斜杠语义走 sqltoy 权威判定(SqlConfigParseUtils.isBackslashEscape),
	 * 其方言表由 SqlToyContext 启动时填充;脱离容器单测需自行初始化,否则全部回落 UNDEFINE
	 */
	@BeforeAll
	public static void initDialectMap() {
		DataSourceUtils.initialize();
	}

	@Test
	public void resolveFamilyByDialect() {
		assertEquals("mysql", AnsiSqlHighlighter.resolveFamily("h2"));
		assertEquals("mysql", AnsiSqlHighlighter.resolveFamily("mysql"));
		assertEquals("oracle", AnsiSqlHighlighter.resolveFamily("oracle"));
		assertEquals("oracle", AnsiSqlHighlighter.resolveFamily("dm"));
		assertEquals("pg", AnsiSqlHighlighter.resolveFamily("postgresql"));
		assertEquals("pg", AnsiSqlHighlighter.resolveFamily("kingbase"));
		assertEquals("sqlserver", AnsiSqlHighlighter.resolveFamily("sqlserver"));
		assertEquals("clickhouse", AnsiSqlHighlighter.resolveFamily("clickhouse"));
		assertEquals("generic", AnsiSqlHighlighter.resolveFamily(null));
	}

	@Test
	public void highlightKeywordsAndLeaveStringUntouched() {
		assumeTrue(System.getenv("NO_COLOR") == null, "NO_COLOR set, skip ANSI assertions");
		String sql = "SELECT id FROM t WHERE name = 'select'";
		String out = highlighter.highlight(sql, "mysql");
		assertTrue(out.contains("\u001B[36mSELECT\u001B[0m"), "SELECT keyword colored");
		assertTrue(out.contains("\u001B[36mFROM\u001B[0m"), "FROM keyword colored");
		assertTrue(out.contains("\u001B[32m'select'\u001B[0m"), "string literal green");
		// 字符串内的 select 不应再被关键字着色拆开
		assertFalse(out.contains("\u001B[36mselect\u001B[0m'\u001B[0m")
				|| out.matches("(?s).*'\\u001B\\[36mselect\\u001B\\[0m'.*"));
	}

	@Test
	public void highlightNumbersAndComments() {
		assumeTrue(System.getenv("NO_COLOR") == null, "NO_COLOR set, skip ANSI assertions");
		String sql = "SELECT 12.5 -- note\nFROM dual";
		String out = highlighter.highlight(sql, "oracle");
		assertTrue(out.contains("\u001B[33m12.5\u001B[0m"), "number colored");
		assertTrue(out.contains("\u001B[90m-- note\u001B[0m"), "line comment colored");
	}

	@Test
	public void oracleDialectRecognizesRownum() {
		assumeTrue(System.getenv("NO_COLOR") == null, "NO_COLOR set, skip ANSI assertions");
		String sql = "SELECT * FROM t WHERE ROWNUM <= 10";
		String oracleOut = highlighter.highlight(sql, "oracle");
		String mysqlOut = highlighter.highlight(sql, "mysql");
		assertTrue(oracleOut.contains("\u001B[36mROWNUM\u001B[0m"), "oracle treats ROWNUM as keyword");
		assertFalse(mysqlOut.contains("\u001B[36mROWNUM\u001B[0m"), "mysql does not treat ROWNUM as keyword");
	}

	@Test
	public void pgDialectRecognizesReturning() {
		assumeTrue(System.getenv("NO_COLOR") == null, "NO_COLOR set, skip ANSI assertions");
		String sql = "INSERT INTO t(id) VALUES (1) RETURNING id";
		String pgOut = highlighter.highlight(sql, "postgresql");
		assertTrue(pgOut.contains("\u001B[36mRETURNING\u001B[0m"), "pg treats RETURNING as keyword");
	}

	@Test
	public void blockCommentPreserved() {
		assumeTrue(System.getenv("NO_COLOR") == null, "NO_COLOR set, skip ANSI assertions");
		String sql = "SELECT /* select */ 1";
		String out = highlighter.highlight(sql, "h2");
		assertTrue(out.contains("\u001B[90m/* select */\u001B[0m"), "block comment colored as whole");
	}

	/**
	 * 标准SQL方言(oracle/pg/h2/sqlite/kingbase/sqlserver/dm)字面量内反斜杠是普通字符,
	 * 'C:\' 即在第二个引号处终结;此前对所有方言一律按mysql风格识别 \' 会把后续整段SQL吞进字符串色
	 */
	@Test
	public void standardSqlDialectBackslashDoesNotEscapeQuote() {
		assumeTrue(System.getenv("NO_COLOR") == null, "NO_COLOR set, skip ANSI assertions");
		String sql = "select 'C:\\' from dual where x = 1";
		for (String dialect : new String[] { "oracle", "postgresql", "h2", "sqlite", "kingbase", "sqlserver", "dm" }) {
			String out = highlighter.highlight(sql, dialect);
			assertTrue(out.contains("\u001B[32m'C:\\'\u001B[0m"),
					dialect + ": 反斜杠非转义字符,字面量应在第二个引号处终结: " + out);
			assertTrue(out.contains("\u001B[36mfrom\u001B[0m"), dialect + ": 字面量外的from应被着色: " + out);
			assertTrue(out.contains("\u001B[36mwhere\u001B[0m"), dialect + ": 字面量外的where应被着色: " + out);
		}
	}

	/**
	 * mysql系(含oceanbase——其关键字族归oracle但反斜杠语义归mysql)\' 不终结字面量,
	 * 与 SqlConfigParseUtils.isBackslashEscape 的解析口径保持一致
	 */
	@Test
	public void mysqlFamilyBackslashStillEscapesQuote() {
		assumeTrue(System.getenv("NO_COLOR") == null, "NO_COLOR set, skip ANSI assertions");
		String sql = "select 'a\\'b' from t where x = 1";
		for (String dialect : new String[] { "mysql", "mysql57", "tidb", "doris", "starrocks", "oceanbase" }) {
			String out = highlighter.highlight(sql, dialect);
			assertTrue(out.contains("\u001B[32m'a\\'b'\u001B[0m"), dialect + ": \\' 不终结字面量,整串应为绿色: " + out);
			assertTrue(out.contains("\u001B[36mfrom\u001B[0m"), dialect + ": 字面量外的from应被着色: " + out);
		}
	}
}
