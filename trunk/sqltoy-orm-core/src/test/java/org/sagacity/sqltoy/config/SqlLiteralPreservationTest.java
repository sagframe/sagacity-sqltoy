package org.sagacity.sqltoy.config;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.dao.impl.DefaultLazyDaoImpl;
import org.sagacity.sqltoy.integration.impl.SimpleConnectionFactory;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.utils.SqlUtil;

/**
 * @description 验证SQL字面量和绑定参数中的注释标记及空白字符原样保留。
 * @author zhongxuchen
 */
public class SqlLiteralPreservationTest {
	@Test
	public void namedValuesKeepCommentTextThroughDaoBinding() {
		DefaultLazyDaoImpl dao = createDao();
		String sql = "select cast(:payload as varchar) as text_value /* :doc ? */ -- :tail ?";
		for (String value : Arrays.asList("/* business text */", "<!-- business text -->", "a--b", "-- data",
				"[a]]/*b*/]", "$tag$it's /* text */$tag$", "q'[it's -- data]'", "E'a\\'b /* text */'",
				"line1\n-- business text\nline2", "a\tb", "C:\\", "")) {
			QueryExecutor query = new QueryExecutor(sql).names("payload").values(value).blankNotNull()
					.resultType(String.class);
			assertEquals(Arrays.asList(value), dao.findByQuery(query).getRows(), value);
		}
	}

	@Test
	public void pathLiteralMatchesBoundValueInQueryAndCustomCount() {
		DefaultLazyDaoImpl dao = createDao();
		String from = " from (select 1 as id, cast(:path as varchar) as route) t"
				+ " where t.route='/api/**/orders' /* :doc ? */ and t.id=:id -- :tail";
		QueryExecutor query = new QueryExecutor("select t.id" + from).names("path", "id").values("/api/**/orders", 1)
				.resultType(Integer.class).countSql("select count(*)" + from);
		QueryResult<?> page = dao.findPageByQuery(new Page<>(1, 1), query);
		assertEquals(1L, page.getRecordCount());
		assertEquals(Arrays.asList(1), page.getRows());
	}

	private static DefaultLazyDaoImpl createDao() {
		JdbcDataSource source = new JdbcDataSource();
		source.setURL("jdbc:h2:mem:comment_bound_values");
		SqlToyContext context = new SqlToyContext();
		context.setDialect("h2");
		context.setConnectionFactory(new SimpleConnectionFactory());
		DefaultLazyDaoImpl dao = new DefaultLazyDaoImpl();
		dao.setSqlToyContext(context);
		dao.setDataSource(source);
		return dao;
	}

	private static String parse(String sql, String dialect) {
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(sql, dialect, SqlType.search);
		return config.getSql(null);
	}

	// 与框架解析链路一致:单参/两参同语义,这里显式用两参表达反斜杠转义开关(见 SqlClearMarkSemanticsTest)
	private static String clearMark(String sql) {
		return SqlUtil.clearMark(sql, false);
	}

	private static String clearMark(String sql, boolean backslashEscape) {
		return SqlUtil.clearMark(sql, backslashEscape);
	}

	@Test
	public void blockCommentMarkersInLiteralsArePreserved() {
		String sql = "select '/* not comment */' as x from t";
		assertEquals(sql, clearMark(sql));
		assertEquals(sql, parse(sql, "mysql").trim());
		assertTrue(clearMark("select 'a/*b*/c' as x from t").contains("'a/*b*/c'"));
	}

	@Test
	public void htmlCommentMarkersInLiteralsArePreserved() {
		String sql = "select '<!-- not comment -->' as x from t";
		assertEquals(sql, clearMark(sql));
		assertEquals(sql, parse(sql, "mysql").trim());
	}

	@Test
	public void doubledQuoteKeepsBlockMarkersInsideLiteral() {
		String sql = "select 'it''s /* ok */' as x from t";
		assertEquals(sql, clearMark(sql));
		assertEquals(sql, parse(sql, "mysql").trim());
	}

	@Test
	public void lineCommentMarkerInsideLiteralPreserved() {
		String sql = "select '-- not comment' as x from t";
		assertTrue(clearMark(sql).contains("'-- not comment'"));
		assertTrue(parse(sql, "mysql").contains("'-- not comment'"));
	}

	@Test
	public void multilineLiteralPreserved() {
		String sql = "select 'line1\n  line2' as x from t";
		assertTrue(clearMark(sql).contains("'line1\n  line2'"));
		assertTrue(parse(sql, "mysql").contains("'line1\n  line2'"), "parseSqlToyConfig 不得压缩字面量内空白");
	}

	@Test
	public void lineStartingWithDashDashInsideLiteralPreserved() {
		String sql = "select 'line1\n-- literal line\nline2' as x from t";
		assertTrue(clearMark(sql).contains("'line1\n-- literal line\nline2'"));
		assertTrue(parse(sql, "mysql").contains("'line1\n-- literal line\nline2'"));
	}

	@Test
	public void tabInsideLiteralPreserved() {
		String sql = "select 'a\tb' as x from t";
		assertTrue(parse(sql, "mysql").contains("'a\tb'"));
	}

	@Test
	public void multipleCommentsAndLiterals() {
		String sql = "select '/*a*/' as x /* real */, '--b' as y -- real\nfrom t";
		String cleared = clearMark(sql);
		assertTrue(cleared.contains("'/*a*/'"));
		assertTrue(cleared.contains("'--b'"));
		assertFalse(cleared.contains("real"));
		String normalized = SqlUtil.clearMistyChars(cleared, " ");
		assertTrue(normalized.contains("'/*a*/' as x"));
		assertTrue(normalized.contains("'--b' as y"));
		assertTrue(normalized.endsWith("from t"));
	}

	@Test
	public void commentsAdjacentToTokens() {
		assertEquals("select a b from t", SqlUtil.clearMistyChars(clearMark("select a/*c*/b from t"), " "));
		assertEquals("select a from t", SqlUtil.clearMistyChars(clearMark("select a--c\nfrom t"), " "));
		assertEquals("select 1 +2", SqlUtil.clearMistyChars(clearMark("select 1<!--c-->+2"), " "));
	}

	@Test
	public void crlfAndCrLineComments() {
		assertEquals("select a from t",
				SqlUtil.clearMistyChars(clearMark("select a -- c\r\nfrom t"), " "));
		assertEquals("select a from t", SqlUtil.clearMistyChars(clearMark("select a -- c\rfrom t"), " "));
	}

	@Test
	public void trailingSeparatorsAfterComments() {
		assertEquals("select 1", clearMark("select 1; -- c"));
		assertEquals("select 1", clearMark("select 1, /* c */"));
	}

	@Test
	public void mistyCharsMatrix() {
		assertEquals("a,b", SqlUtil.clearMistyChars("a\r\nb", ","));
		assertEquals("a,b", SqlUtil.clearMistyChars("a\n\nb", ","));
		assertEquals("a,,b", SqlUtil.clearMistyChars("a\t\tb", ","));
		assertEquals("a b", SqlUtil.clearMistyChars("a\tb", " "));
		assertEquals("'a\r\nb'", SqlUtil.clearMistyChars("'a\r\nb'", " "));
		assertEquals("\"a\n b\"", SqlUtil.clearMistyChars("\"a\n b\"", " "));
	}

	@Test
	public void parseKeepsParamsAroundComments() {
		String parsed = parse("select * from t where a=:a /* c */ and b=:b", "mysql");
		assertTrue(parsed.contains(":a") && parsed.contains(":b"), "注释剔除不得影响参数: " + parsed);
		assertFalse(parsed.contains("/* c */"));
	}

	@Test
	public void executableCommentPreserved() {
		String sql = "select /*!40101 SET NAMES utf8 */ 1";
		assertTrue(clearMark(sql).contains("/*!40101 SET NAMES utf8 */"));
	}

	@Test
	public void allLiteralFormsMatrix() {
		String[] literals = { "'value'", "'--c'", "'it''s value'", "\"value\"", "`value`", "[value]",
				"$$value$$", "$tag$value$tag$", "q'[value]'", "q'{value}'", "q'<value>'" };
		for (String literal : literals) {
			String sql = "select " + literal + " as x from t";
			assertEquals(sql, clearMark(sql), "clearMark 破坏字面量: " + literal);
			assertTrue(SqlUtil.clearMistyChars(sql, " ").contains(literal), "clearMistyChars 破坏字面量: " + literal);
			assertTrue(parse(sql, "mysql").contains(literal), "parseSqlToyConfig 破坏字面量: " + literal);
			String cleared = clearMark(sql);
			assertEquals(cleared, clearMark(cleared), "clearMark 应幂等: " + literal);
			String misty = SqlUtil.clearMistyChars(sql, " ");
			assertEquals(misty, SqlUtil.clearMistyChars(misty, " "), "clearMistyChars 应幂等: " + literal);
		}
	}

	@Test
	public void realCommentsStillRemoved() {
		assertFalse(clearMark("select 'a' /* real comment */ from t").contains("real comment"));
		assertFalse(clearMark("select 'a' from t -- real comment").contains("real comment"));
		assertFalse(parse("select 'a' /* real comment */ from t", "mysql").contains("real comment"));
	}

	@Test
	public void apostropheInsideCommentDoesNotEatFollowingSql() {
		String sql = "select a -- don't touch\nfrom t";
		String normalized = SqlUtil.clearMistyChars(clearMark(sql), " ");
		assertEquals("select a from t", normalized);
		assertFalse(normalized.contains("don't"));
	}

	@Test
	public void hintCommentStillPreserved() {
		String sql = "select /*+ index(t) */ '/* literal */' from t";
		String cleared = clearMark(sql);
		assertTrue(cleared.contains("/*+ index(t) */"), "hint 应保留: " + cleared);
		assertTrue(cleared.contains("'/* literal */'"));
	}

	@Test
	public void doubleQuotesAndBackticksProtectBlockMarkers() {
		assertEquals("select \"a/*b*/c\" from t", clearMark("select \"a/*b*/c\" from t"));
		assertEquals("select `a/*b*/c` from t", clearMark("select `a/*b*/c` from t"));
		assertEquals("select [a c] from t", clearMark("select [a/*b*/c] from t"));
	}

	@Test
	public void mistyCharsOutsideCollapsedInsidePreserved() {
		assertEquals("a b", SqlUtil.clearMistyChars("a \n b", " "));
		assertEquals("'a\n b'", SqlUtil.clearMistyChars("'a\n b'", " "));
		assertEquals("'a\tb'", SqlUtil.clearMistyChars("'a\tb'", " "));
	}

	@Test
	public void embeddedDatabasesReturnLiteralValues() throws Exception {
		String block = parse("select '/* not comment */' as x from (select 1) t", "h2");
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:literal_preserve;DB_CLOSE_DELAY=-1", "sa", "");
				Statement st = conn.createStatement()) {
			assertEquals("/* not comment */", query(st, block));
			assertEquals("<!-- not comment -->",
					query(st, parse("select '<!-- not comment -->' as x from (select 1) t", "h2")));
			assertEquals("line1\n  line2",
					query(st, parse("select 'line1\n  line2' as x from (select 1) t", "h2")));
			assertEquals("-- not comment", query(st, parse("select '-- not comment' as x from (select 1) t", "h2")));
		}
		try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:");
				Statement st = conn.createStatement()) {
			assertEquals("/* not comment */",
					query(st, parse("select '/* not comment */' as x from (select 1) t", "sqlite")));
			assertEquals("a\tb", query(st, parse("select 'a\tb' as x from (select 1) t", "sqlite")));
		}
	}

	private static String query(Statement st, String sql) throws Exception {
		try (ResultSet rs = st.executeQuery(sql)) {
			rs.next();
			return String.valueOf(rs.getObject(1));
		}
	}
}
