package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.utils.SqlUtil;

/**
 * @description clearMark 的语义边界:单参与两参是同一套字面量保真语义(字符串/标识符内部的
 *              注释标记保留);字面量外的注释必删;遇到未闭合结构按普通字符继续(fail-open),
 *              不得吞掉后续注释;#[...]段按"["/"]"成对定位,段内注释同样剔除
 *              (段内字符串参数里的--/块注释是数据,保留)。
 * @author zhongxuchen
 */
public class SqlClearMarkSemanticsTest {

	@Test
	public void literalMarkersPreserved() {
		assertEquals("select '/* x */' as v from t", SqlUtil.clearMark("select '/* x */' as v from t"));
		assertEquals("select 'a--b' as v from t", SqlUtil.clearMark("select 'a--b' as v from t"));
		assertEquals("select '/* x */' as v from t", SqlUtil.clearMark("select '/* x */' as v from t", false));
	}

	@Test
	public void commentsOutsideLiteralsRemoved() {
		assertEquals("select 1", SqlUtil.clearMark("select 1 -- c"));
		assertEquals("select 1", SqlUtil.clearMark("select 1 /* c */", false));
		assertEquals("select /*+ index(t i) */ 1", SqlUtil.clearMark("select /*+ index(t i) */ 1 -- c"));
	}

	@Test
	public void unclosedConstructDoesNotSwallowFollowingComments() {
		// 未闭合引号/方括号/动态段/hint 都不得吞掉后续文本,其后的注释仍须剔除
		assertEquals("select 1 'unclosed", SqlUtil.clearMark("select 1 'unclosed -- c", false));
		assertEquals("select 1 [unclosed", SqlUtil.clearMark("select 1 [unclosed -- c", false));
		assertEquals("select 1 #[and a=1", SqlUtil.clearMark("select 1 #[and a=1 -- c", false));
		String unclosedBlock = SqlUtil.clearMark("select 1 /* unclosed -- c", false);
		assertTrue(unclosedBlock.contains("/* unclosed"), "未闭合块注释原文应保留: " + unclosedBlock);
		assertFalse(unclosedBlock.contains("-- c"), "未闭合块注释之后的注释仍须剔除: " + unclosedBlock);
	}

	@Test
	public void literalsClosedAtEndKept() {
		// 恰好闭合于sql末尾的字面量不得被误判为未闭合而拆开
		assertEquals("select 'a--b'", SqlUtil.clearMark("select 'a--b'", false));
		assertEquals("select [a]]b]", SqlUtil.clearMark("select [a]]b]", false));
		assertEquals("select '/* x */'", SqlUtil.clearMark("select '/* x */'", false));
	}

	@Test
	public void macroSegmentCommentsRemovedLiteralArgsKept() {
		assertEquals("select 1 #[and a=1]", SqlUtil.clearMark("select 1 #[and a=1 /* c */]", false));
		assertEquals("select 1 #[and a=1]", SqlUtil.clearMark("select 1 #[and a=1 -- c]", false));
		// 段内字符串参数中的--是数据,必须保留
		assertEquals("select 1 #[and name='--']", SqlUtil.clearMark("select 1 #[and name='--']", false));
	}
}
