package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.utils.SqlUtil;

/**
 * @description "一眼就是注释"的必然剔除:支持的三类注释(行注释、块注释、html注释)只要不在
 *              已闭合字面量内部,无论出现在行首/缩进/语句中/语句尾/未闭合字面量前后/宏段内,
 *              都必须被剔除;字面量内部的注释标记是数据,必须保留。
 * @author zhongxuchen
 */
public class SqlObviousCommentTest {

	private static void assertGone(String sql, String... fragments) {
		String cleared = SqlUtil.clearMark(sql);
		for (String fragment : fragments) {
			assertFalse(cleared.contains(fragment), "注释片段[" + fragment + "]未被剔除,实际: " + cleared);
		}
	}

	@Test
	public void lineCommentsAtObviousPositions() {
		// 行首、缩进行首、分号后、逗号后、括号后、语句尾
		assertGone("-- head comment\nselect 1", "head comment");
		assertGone("select 1\n   -- indented comment\nfrom t", "indented comment");
		assertGone("select 1; -- after semi\nselect 2", "after semi");
		assertGone("select 1, -- after comma\n 2", "after comma");
		assertGone("select ( -- after paren\n 1 )", "after paren");
		assertGone("select 1 -- eof comment", "eof comment");
		// 行注释吞到行尾:同一行后续内容也属于注释
		assertGone("select 1 -- a -- b", "a -- b");
	}

	@Test
	public void blockCommentsAtObviousPositions() {
		assertGone("select /* a */ 1", "a");
		assertGone("select /* a\nb */ 1", "a", "b");
		assertGone("select 1 /* a */ + /* b */ 2", "a", "b");
		assertGone("select 1 <!-- html --> + 2", "html");
		// mysql可执行注释 / oracle hint 不属于可删除注释
		assertEquals("select /*!40101 SET NAMES utf8 */ + 2",
				SqlUtil.clearMark("select /*!40101 SET NAMES utf8 */ + 2"));
	}

	@Test
	public void commentsAdjacentToIncompleteLiterals() {
		// 注释在不完整字面量之前/之后/中间,都必须剔除
		assertGone("-- before\nselect 1 'unclosed -- c", "before", "unclosed -- c");
		assertGone("select 1 'unclosed /* b */", "b");
		assertGone("select 1 \"unclosed -- c", "unclosed -- c");
		assertGone("select 1 /* unclosed\nselect 2 -- c", "-- c");
		assertGone("select 1 <!-- unclosed\nselect 2 -- c", "-- c");
		assertGone("select 1 [unclosed -- c", "unclosed -- c");
		assertGone("select 1 #[and a=1 -- c]", "a=1 -- c");
	}

	@Test
	public void literalDataStillPreserved() {
		// 已闭合字面量内部:是数据,不是注释
		assertEquals("select '-- data'", SqlUtil.clearMark("select '-- data'"));
		assertEquals("select '/* data */'", SqlUtil.clearMark("select '/* data */'"));
		assertEquals("select 'a--b' from t", SqlUtil.clearMark("select 'a--b' from t -- c"));
		assertEquals("select \"a/*b*/c\" from t", SqlUtil.clearMark("select \"a/*b*/c\" from t -- c"));
	}

	@Test
	public void multipleCommentsMixedRemoved() {
		String cleared = SqlUtil.clearMark(
				"-- head\nselect /* b1 */ a, -- c1\n b from t -- c2\nwhere x=1 /* b2 */ -- c3");
		assertFalse(cleared.contains("head"), cleared);
		assertFalse(cleared.contains("b1"), cleared);
		assertFalse(cleared.contains("c1"), cleared);
		assertFalse(cleared.contains("c2"), cleared);
		assertFalse(cleared.contains("b2"), cleared);
		assertFalse(cleared.contains("c3"), cleared);
	}
}
