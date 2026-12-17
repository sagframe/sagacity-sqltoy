package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.utils.SqlUtil;

/**
 * @description clearMark保留普通引号内的内容，清理引号外的注释。
 *              动态段使用整句注释规则，参数识别只读取清理后的SQL。
 * @author zhongxuchen
 */
public class SqlClearMarkSemanticsTest {

	@Test
	public void commentMarkersInQuotedTextAreKept() {
		assertEquals("select '/* x */' as v from t", SqlUtil.clearMark("select '/* x */' as v from t"));
		assertEquals("select 'a--b' as v from t", SqlUtil.clearMark("select 'a--b' as v from t"));
		assertEquals("select '/* x */' as v from t", SqlUtil.clearMark("select '/* x */' as v from t -- c", false));
	}

	@Test
	public void commentsOutsideLiteralsRemoved() {
		assertEquals("select 1", SqlUtil.clearMark("select 1 -- c"));
		assertEquals("select 1", SqlUtil.clearMark("select 1 /* c */", false));
		assertEquals("select /*+ index(t i) */ 1", SqlUtil.clearMark("select /*+ index(t i) */ 1 -- c"));
	}

	@Test
	public void malformedConstructsKeepTheirErrorMarkers() {
		assertTrue(SqlUtil.clearMark("select 1 'unclosed -- c", false).contains("'unclosed"));
		assertTrue(SqlUtil.clearMark("select 1 [unclosed -- c", false).contains("[unclosed"));
		assertTrue(SqlUtil.clearMark("select 1 #[and a=1 -- c", false).contains("#[and a=1"));
		String unclosedBlock = SqlUtil.clearMark("select 1 /* unclosed -- c", false);
		assertTrue(unclosedBlock.contains("/* unclosed"), "未闭合块注释原文应保留: " + unclosedBlock);
	}

	@Test
	public void literalsClosedAtEndKept() {
		// 恰好闭合于sql末尾的字面量不得被误判为未闭合而拆开
		assertEquals("select 'a--b'", SqlUtil.clearMark("select 'a--b'", false));
		assertEquals("select [a]]b]", SqlUtil.clearMark("select [a]]b]", false));
		assertEquals("select 'value'", SqlUtil.clearMark("select 'value'", false));
	}

	@Test
	public void macroSegmentCommentsRemovedLiteralArgsKept() {
		// 段内不做收尾:注释替换为空格后的残留空白原样保留(原空格+替换空格=2空格),写法由使用者负责
		assertEquals("select 1 #[and a=1  ]", SqlUtil.clearMark("select 1 #[and a=1 /* c */]", false));
		assertEquals("select 1 #[and a=1", SqlUtil.clearMark("select 1 #[and a=1 -- c]", false));
		// 基础引号保护行注释扫描。
		assertEquals("select 1 #[and name='--']", SqlUtil.clearMark("select 1 #[and name='--']", false));
	}
	@Test
	public void bracketInsideCommentDoesNotEndDynamicSegment() {
		String sql = "select 1 where 1=1 #[and 1=:wanted /* 结束符 ] */]";
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(sql, "postgresql", SqlType.search);
		assertFalse(config.getSql(null).contains("/*"));
		String[] names = { "wanted" };
		SqlToyResult included = SqlConfigParseUtils.processSql(config.getSql(null), names, new Object[] { 1 });
		assertEquals("select 1 where 1=?", included.getSql().trim().replaceAll("\\s+", " "));
		assertArrayEquals(new Object[] { 1 }, included.getParamsValue());
		SqlToyResult excluded = SqlConfigParseUtils.processSql(config.getSql(null), names, new Object[] { null });
		assertEquals("select 1 where 1=1", excluded.getSql().trim().replaceAll("\\s+", " "));
		assertEquals(0, excluded.getParamsValue().length);
	}
	@Test
	public void arrayCommentsDoNotChangePositionalParameterStyle() {
		for (String dialect : new String[] { "postgresql", "postgresql14", "kingbase", "opengauss", "h2" }) {
			for (String comment : new String[] { "/* :doc */", "-- :doc\n" }) {
				String sql = "select (array[1, " + comment + " 2])[2] where ?=1";
				SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(sql, dialect, SqlType.search);
				assertNull(config.getParamsName(), dialect);
				assertFalse(config.getSql(null).contains(":doc"), dialect);
				SqlToyResult result = SqlConfigParseUtils.processSql(config.getSql(null), null, new Object[] { 1 },
						dialect);
				assertArrayEquals(new Object[] { 1 }, result.getParamsValue(), dialect);
				assertFalse(SqlConfigParseUtils.parseCountSql(sql, dialect).contains(":doc"), dialect);
				assertFalse(SqlConfigParseUtils.clearCountSql(sql, dialect).contains(":doc"), dialect);
			}
		}
	}

	@Test
	public void arrayCommentsKeepOnlyTheActualNamedParameter() {
		for (String dialect : new String[] { "postgresql", "kingbase", "opengauss", "h2" }) {
			String sql = "select (array[1, /* :doc ? */ 2])[2] where :wanted=1 -- :tail ?";
			SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(sql, dialect, SqlType.search);
			assertArrayEquals(new String[] { "wanted" }, config.getParamsName(), dialect);
			SqlToyResult result = SqlConfigParseUtils.processSql(config.getSql(null), new String[] { "wanted" },
					new Object[] { 1 }, dialect);
			assertArrayEquals(new Object[] { 1 }, result.getParamsValue(), dialect);
			assertFalse(result.getSql().contains(":doc"), dialect);
			assertFalse(result.getSql().contains(":tail"), dialect);
		}
	}

	@Test
	public void lineCommentsCannotPairBlockMarkersAcrossAnActiveCondition() {
		String sql = "select id from orders where active=1 -- /*\n"
				+ "and tenant_id=:tenantId\n-- */\norder by id";
		String expected = "select id from orders where active=1 and tenant_id=:tenantId order by id";
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(sql, "h2", SqlType.search);
		assertEquals(expected, config.getSql(null).trim().replaceAll("\\s+", " "));
		assertArrayEquals(new String[] { "tenantId" }, config.getParamsName());
		String count = SqlConfigParseUtils.parseCountSql(sql.replace("select id", "select count(*)"), "h2");
		assertTrue(count.contains("and tenant_id=:tenantId"), count);
		String mask = SqlUtil.maskSqlComments(sql, false, org.sagacity.sqltoy.utils.DataSourceUtils.DBType.H2);
		assertEquals(sql.length(), mask.length());
		assertEquals(sql.indexOf(":tenantId"), mask.indexOf(":tenantId"));
	}

	@Test
	public void commentMaskKeepsFunctionOffsetsAndTemplatePunctuation() {
		String sql = "select nvl(name, '/api/**/orders') /* :doc ? */ from t -- tail\n"
				+ "order by #[@blank(:priority) priority desc,] created_at desc;";
		String mask = SqlUtil.maskSqlComments(sql, false, org.sagacity.sqltoy.utils.DataSourceUtils.DBType.H2);
		assertEquals(sql.length(), mask.length());
		assertEquals(sql.indexOf("from t"), mask.indexOf("from t"));
		assertEquals(sql.indexOf("created_at"), mask.indexOf("created_at"));
		assertTrue(mask.contains("'/api/**/orders'"));
		assertTrue(mask.contains("priority desc,]"));
		assertTrue(mask.endsWith(";"));
		assertFalse(mask.contains(":doc"));
		assertFalse(mask.contains("-- tail"));
	}

	@Test
	public void arrayStringValuesKeepCommentMarkers() {
		String sql = "select (array['a--b', /* :doc */ '/*x*/'])[2 /* position */]";
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(sql, "postgresql", SqlType.search);
		assertEquals("select (array['a--b',   '/*x*/'])[2  ]", config.getSql(null).trim());
	}
	@Test
	public void likeWithoutSpaceBeforeLiteralDoesNotStartEscapeString() {
		for (String escapedWith : new String[] { "''", "'!'" }) {
			String sql = "select 'C:\\' like'C:\\' /* 比较路径 */ escape " + escapedWith;
			SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(sql, "postgresql", SqlType.search);
			assertEquals("select 'C:\\' like'C:\\'   escape " + escapedWith, config.getSql(null).trim());
		}
	}
}
