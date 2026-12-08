package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.utils.SqlUtil;

/**
 * @description 注释剔除场景矩阵(按"位置 × 注释形态"组合生成,带明确ground truth):
 *              1)字面量外的一眼注释必删(行首/缩进/语句中/语句尾/未闭合结构之后/宏段内);
 *              2)已闭合字面量内部的注释标记是数据,必留;
 *              3)未闭合字面量之后不得停摆,后续注释仍须删除;
 *              4)长sql多语句无状态泄漏,且clearMark幂等。
 * @author zhongxuchen
 */
public class SqlCommentScenarioMatrixTest {
	private static final String MARK = "CMT_";

	/** 注释可能出现的典型位置,$C为注释占位 */
	private static final String[] TEMPLATES = { "select 1 $C", "$C\nselect 1", "select $C 1",
			"select 1,$C\nfrom t", "select 1\n   $C\nfrom t", "select 1 /* x */ $C", "select ( $C 1 )",
			"select 1; $C", "select 1 -- a\n $C\nselect 2" };

	/** 行注释/块注释/html注释,内部刻意混入单双引号、中文括号、另一种注释标记 */
	private static final String[] MARKERS = { "-- CMT_L01", "-- it's CMT_L02", "-- 【注】'x' CMT_L03",
			"-- CMT_L04 /* inner */", "-- CMT_L05 \"q\"", "/* CMT_B01 */", "/* it's CMT_B02 */",
			"/* 【注】 CMT_B03 */", "/* CMT_B04 -- inner */", "/* CMT_B05\nline2 */", "<!-- CMT_H01 -->",
			"<!-- it's CMT_H02 -->", "<!-- 【注】 CMT_H03 -->" };

	@Test
	public void outsideCommentsAlwaysRemoved() {
		for (String template : TEMPLATES) {
			for (String marker : MARKERS) {
				String sql = template.replace("$C", marker);
				String cleared = SqlUtil.clearMark(sql);
				assertFalse(cleared.contains(MARK), "未剔除注释: in=" + sql + " out=" + cleared);
				assertEquals(cleared, SqlUtil.clearMark(cleared), "clearMark须幂等: in=" + sql);
			}
		}
	}

	@Test
	public void literalInternalMarkersPreserved() {
		String[] sqls = { "select 'CMT_L01 -- data' as v", "select 'CMT_B01 /* data */' as v",
				"select \"CMT_H01 <!-- data -->\" as v", "select `CMT_B02 /* data */` as v",
				"select 'a\n-- CMT_L02 literal line\nb' as v", "select q'[CMT_B03 /* data */]' from dual",
				"select $$CMT_B04 /* data */$$ as v", "select E'CMT_B05 /* data */' as v",
				"select 1 #[and name='CMT_L03 -- data']", "select 1 #[and name=\"CMT_B06 /* data */\"]" };
		for (String sql : sqls) {
			assertEquals(sql, SqlUtil.clearMark(sql), "字面量内标记不应被删除: " + sql);
		}
	}

	@Test
	public void commentsAfterIncompleteLiteralsRemoved() {
		String[] cases = { "select 1 'unclosed CMT_KEEP01 -- CMT_DROP01",
				"select 1 \"unclosed CMT_KEEP02 -- CMT_DROP02", "select 1 `unclosed CMT_KEEP03 -- CMT_DROP03",
				"select 1 [unclosed CMT_KEEP04 -- CMT_DROP04", "select 1 E'CMT_KEEP05 -- CMT_DROP05",
				"select 1 q'[CMT_KEEP06 -- CMT_DROP06", "select 1 $tag$CMT_KEEP07 -- CMT_DROP07",
				"select 1 /* unclosed CMT_KEEP08 -- CMT_DROP08",
				"select 1 <!-- unclosed CMT_KEEP09 -- CMT_DROP09",
				"select 1 #[and a=1 CMT_KEEP10 -- CMT_DROP10]",
				"select 1 #[and name like '%CMT_KEEP11 -- CMT_DROP11" };
		for (String sql : cases) {
			String cleared = SqlUtil.clearMark(sql);
			assertFalse(cleared.contains("CMT_DROP"), "未闭合结构后的注释须剔除: in=" + sql + " out=" + cleared);
			assertTrue(cleared.contains("CMT_KEEP"), "未闭合结构原文须保留: in=" + sql + " out=" + cleared);
		}
	}

	@Test
	public void commentsAtBoundaryPositions() {
		assertTrue(SqlUtil.clearMark("-- CMT_ONLY").trim().isEmpty());
		assertFalse(SqlUtil.clearMark("\n\n-- CMT_A\n\nselect 1\n\n-- CMT_B").contains(MARK));
		assertFalse(SqlUtil.clearMark("select 1 -- CMT_X\r\nfrom t -- CMT_Y").contains(MARK));
		assertFalse(SqlUtil.clearMark("select 1\t-- CMT_T\nfrom t").contains(MARK));
		assertFalse(SqlUtil.clearMark("select 1 -- 说明【括号】'单引号' CMT_CN").contains(MARK));
		assertFalse(SqlUtil.clearMark("/* 【注】'单引号' \"双引号\" CMT_CN2 */ select 1").contains(MARK));
	}

	@Test
	public void hintsAndExecutableCommentsPreserved() {
		String hint = "select /*+ index(t i) */ a from t -- CMT_X";
		String cleared = SqlUtil.clearMark(hint);
		assertTrue(cleared.contains("/*+ index(t i) */"), "hint须保留: " + cleared);
		assertFalse(cleared.contains("CMT_X"), "hint后的行注释须剔除: " + cleared);
		String executable = "/*!40101 SET NAMES utf8 */ select 1";
		assertEquals(executable, SqlUtil.clearMark(executable));
	}

	@Test
	public void deeplyNestedSegmentsDoNotOverflow() {
		StringBuilder sql = new StringBuilder("select 1 ");
		for (int i = 0; i < 3000; i++) {
			sql.append("#[and a").append(i).append("=1 ");
		}
		sql.append("]".repeat(3000)).append(" -- CMT_DEEP");
		String cleared = SqlUtil.clearMark(sql.toString());
		assertFalse(cleared.contains("CMT_DEEP"), "深层嵌套后注释仍须剔除");
		assertEquals(cleared, SqlUtil.clearMark(cleared), "深层嵌套结果须幂等");
	}

	@Test
	public void longSqlNoStateLeak() {
		StringBuilder sql = new StringBuilder();
		for (int i = 0; i < 500; i++) {
			sql.append("select '-- CMT_KEEP_").append(i).append("' as v").append(i).append(" /* CMT_DROP_B_")
					.append(i).append(" */ from t").append(i).append(" -- CMT_DROP_L_").append(i).append('\n');
		}
		String cleared = SqlUtil.clearMark(sql.toString());
		assertFalse(cleared.contains("CMT_DROP"), "长sql中注释须全部剔除");
		assertTrue(cleared.contains("CMT_KEEP_0"), "首条字面量须保留");
		assertTrue(cleared.contains("CMT_KEEP_499"), "末条字面量须保留");
		assertEquals(cleared, SqlUtil.clearMark(cleared), "长sql结果须幂等");
	}
}
