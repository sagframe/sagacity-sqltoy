package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.utils.SqlUtil;

/**
 * @description 不完整字面量场景(引号/方括号/E'/q-quote/$tag$/宏未闭合):注释剔除不得因
 *              未闭合结构整体停摆;未闭合结构原文保留,其后的注释仍须剔除(fail-open)。
 * @author zhongxuchen
 */
public class SqlIncompleteLiteralTest {

	@Test
	public void unclosedQuotesKeepTextButRemoveComments() {
		assertEquals("select 1 'unclosed", SqlUtil.clearMark("select 1 'unclosed -- c"));
		assertEquals("select 1 \"unclosed", SqlUtil.clearMark("select 1 \"unclosed -- c"));
		assertEquals("select 1 `unclosed", SqlUtil.clearMark("select 1 `unclosed -- c"));
		assertEquals("select 1 E'abc", SqlUtil.clearMark("select 1 E'abc -- c"));
		assertEquals("select 1 q'[abc", SqlUtil.clearMark("select 1 q'[abc -- c"));
		assertEquals("select 1 q'{abc", SqlUtil.clearMark("select 1 q'{abc -- c"));
		assertEquals("select 1 $tag$abc", SqlUtil.clearMark("select 1 $tag$abc -- c"));
		// 不完整字面量后没有注释时原文不动
		assertEquals("select 1 'abc", SqlUtil.clearMark("select 1 'abc"));
	}

	@Test
	public void unclosedBracketKeepTextButRemoveComments() {
		assertEquals("select 1 [unclosed", SqlUtil.clearMark("select 1 [unclosed -- c"));
		// 括号未闭合不影响注释剔除
		assertEquals("select 1 (unclosed", SqlUtil.clearMark("select 1 (unclosed -- c"));
	}

	@Test
	public void unclosedBlockAndHtmlComments() {
		// 未闭合块注释/ html注释:原文保留,其后的行注释仍剔除
		assertEquals("select 1 /* unclosed", SqlUtil.clearMark("select 1 /* unclosed -- c"));
		assertEquals("select 1 <!-- unclosed", SqlUtil.clearMark("select 1 <!-- unclosed -- c"));
		assertEquals("select 1 /* unclosed\nselect 2",
				SqlUtil.clearMark("select 1 /* unclosed\nselect 2 -- c"));
		assertEquals("select 1 <!-- unclosed\nselect 2",
				SqlUtil.clearMark("select 1 <!-- unclosed\nselect 2 -- c"));
	}

	@Test
	public void unclosedLiteralDoesNotProtectLaterComments() {
		// 未闭合引号内的块注释标记:引号未闭合,按普通文本处理,块注释照样剔除
		assertEquals("select 1 'unclosed", SqlUtil.clearMark("select 1 'unclosed /* b */"));
		// 多行:后续行的注释同样剔除,换行保留
		assertEquals("select 1 'unclosed  \nfrom t", SqlUtil.clearMark("select 1 'unclosed -- c\nfrom t"));
		assertEquals("select 1  \n'unclosed", SqlUtil.clearMark("select 1 -- c\n'unclosed -- d"));
		// 前一行注释正常剔除,后一行不完整字面量不回溯影响
		assertEquals("select 1 'a''", SqlUtil.clearMark("select 1 'a'' -- c"));
	}

	@Test
	public void unclosedMacroSegment() {
		// 宏段未闭合:段内不完整引号与段外注释均按普通文本处理,注释照删
		assertEquals("select 1 #[and name like '%", SqlUtil.clearMark("select 1 #[and name like '% -- c"));
		assertEquals("select 1 #[and a=1]", SqlUtil.clearMark("select 1 #[and a=1] -- c"));
		// 宏段内字面量参数保留,段内行注释剔除
		assertEquals("select 1 #[and a='--']", SqlUtil.clearMark("select 1 #[and a='--' -- c]"));
	}

	@Test
	public void backslashEscapeSemantics() {
		// 标准SQL(反斜杠不转义):末尾引号闭合,注释剔除
		assertEquals("select 'a\\'", SqlUtil.clearMark("select 'a\\' -- c", false));
		// mysql系(反斜杠转义):引号未闭合,按普通文本继续,注释同样剔除
		assertEquals("select 'a\\'", SqlUtil.clearMark("select 'a\\' -- c", true));
	}

	@Test
	public void dollarParameterAndHintInsideIncompleteLiteral() {
		// $1是参数占位,不是美元引用字符串
		assertEquals("select 1 $1", SqlUtil.clearMark("select 1 $1 -- c"));
		// 不完整引号内的oracle hint属于原文,不按注释剔除
		assertEquals("select 1 'abc /*+ hint */", SqlUtil.clearMark("select 1 'abc /*+ hint */"));
	}

	@Test
	public void incompleteLiteralDoesNotAffectPrecedingSql() {
		String cleared = SqlUtil.clearMark(
				"select a, /* c1 */ b from t -- c2\nwhere x='v' -- c3\nand y='unclosed -- c4");
		assertFalse(cleared.contains("c1"), "块注释须剔除: " + cleared);
		assertFalse(cleared.contains("c2"), "行注释须剔除: " + cleared);
		assertFalse(cleared.contains("c3"), "行注释须剔除: " + cleared);
		assertFalse(cleared.contains("c4"), "不完整字面量后的注释须剔除: " + cleared);
	}
}
