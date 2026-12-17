package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.utils.SqlUtil;

/**
 * @description "#[...]动态段内含[:ids[i]]循环下标"时注释剔除回归:clearMark/clearMistyChars
 *              原按首个"]"收尾#[]段,段内[i]的"]"使其提前结束,紧随其后的find_in_set(':ids[i]',..)
 *              闭合引号被当成字符串起点,此后无配对引号致剩余sql原样保留、全部注释不再剔除。
 * @author zhongxuchen
 */
public class SqlDynamicSegmentCommentTest {
	/** 海运资源(服务商货盘)查询中的真实写法:@loop段内含:ids[i],段后跟行注释 */
	private static final String LOOP_SQL = "select * from t where 1=1 "
			+ "#[@if(size(:ids)>0) and (@loop(:ids, \" find_in_set(':ids[i]', t.id) \", \" or \"))] -- 目的港ID\n"
			+ "order by t.id -- 上架时间倒序";

	private static String parse(String sql, String dialect) {
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(sql, dialect, SqlType.search);
		return config.getSql(null);
	}

	// 与解析链路一致(单参/两参同语义,两参显式表达反斜杠开关)
	private static String clearMark(String sql) {
		return SqlUtil.clearMark(sql, false);
	}

	@Test
	public void clearMarkRemovesCommentsAfterLoopIndexSegment() {
		String cleared = clearMark(LOOP_SQL);
		assertFalse(cleared.contains("目的港ID"), "段后行注释应剔除: " + cleared);
		assertFalse(cleared.contains("上架时间倒序"), "sql尾部行注释应剔除: " + cleared);
		// 动态段本身不得被截断
		assertTrue(cleared.contains("#[@if(size(:ids)>0)"), "动态段起始内容丢失: " + cleared);
		assertTrue(cleared.contains("find_in_set(':ids[i]', t.id)"), "循环下标内容丢失: " + cleared);
		assertTrue(cleared.contains("\" or \"))]"), "动态段结尾被截断: " + cleared);
	}

	@Test
	public void clearMistyCharsKeepsProcessingAfterLoopIndexSegment() {
		String misty = SqlUtil.clearMistyChars(clearMark(LOOP_SQL), " ");
		assertFalse(misty.contains("目的港ID"), "压缩空白后不得残留注释: " + misty);
		assertFalse(misty.contains("上架时间倒序"), "压缩空白后不得残留注释: " + misty);
		assertTrue(misty.contains("find_in_set(':ids[i]', t.id)"), "循环段内容丢失: " + misty);
	}

	@Test
	public void parseSqlToyConfigRemovesCommentsAndKeepsDynamicSegment() {
		String parsed = parse(LOOP_SQL, "mysql");
		assertFalse(parsed.contains("--"), "解析后仍有行注释: " + parsed);
		assertFalse(parsed.contains("\n"), "解析后仍有换行,注释会把其后sql整段注释掉: " + parsed);
		assertTrue(parsed.contains("@loop"), "动态宏丢失: " + parsed);
		assertTrue(parsed.contains(":ids[i]"), "循环下标丢失: " + parsed);
	}

	@Test
	public void segmentWithoutInnerBracketUnchanged() {
		assertEquals("select 1 from t where 1=1 #[and t.id=:id]",
				clearMark("select 1 from t where 1=1 #[and t.id=:id] -- 条件"));
	}

	@Test
	public void segmentEndingWithIndexBracketStillClosed() {
		// 段尾紧跟[i]:嵌套的"[""]"按成对扫描,宏结尾的"]"仍能被正确识别
		assertEquals("select 1 from t where 1=1 #[and t.id=:ids[i]]",
				clearMark("select 1 from t where 1=1 #[and t.id=:ids[i]] -- 条件"));
	}

	@Test
	public void bracketTextUsesBaselineBlockCommentRule() {
		assertEquals("select [a]] ] from t", clearMark("select [a]]/*b*/] from t"));
		assertEquals("select [a]]b] from t", clearMark("select [a]]b] from t"));
	}

	@Test
	public void segmentTrailingCommaPreserved() {
		// 段尾逗号是"可选末项"写法(order by/group by/set 列表)的分隔符,不是整条sql的收尾逗号;
		// 段内递归剔注释时不得顺带剔除,否则该段保留时会少一个逗号(拼出 a desc b desc)
		assertEquals("select 1 from t order by #[@blank(:p) a desc,] b desc",
				clearMark("select 1 from t order by #[@blank(:p) a desc,] b desc"));
	}

	@Test
	public void blankSegmentKeepsOrderByCommaWhenParamPresent() {
		// 端到端:参数存在→@blank段保留,两个排序项之间必须仍有逗号
		SqlToyResult result = SqlConfigParseUtils.processSql(
				parse("select * from t order by #[@blank(:p) a desc,] b desc", "kingbase"),
				new String[] { "p" }, new Object[] { "PROCESSING" });
		String parsed = result.getSql().replaceAll("\\s+", " ").trim();
		assertTrue(parsed.endsWith("order by a desc, b desc"), parsed);
	}

	@Test
	public void blankSegmentDroppedStillLeavesValidOrderBy() {
		// 端到端:参数缺失→整段剔除,order by 退化为 b desc,不得残留悬空逗号
		SqlToyResult result = SqlConfigParseUtils.processSql(
				parse("select * from t order by #[@blank(:p) a desc,] b desc", "kingbase"),
				new String[] { "p" }, new Object[] { null });
		String parsed = result.getSql().replaceAll("\\s+", " ").trim();
		assertTrue(parsed.endsWith("order by b desc"), parsed);
	}
}
