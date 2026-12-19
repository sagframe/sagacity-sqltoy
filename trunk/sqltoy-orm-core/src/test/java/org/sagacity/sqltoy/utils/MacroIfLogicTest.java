package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.MacroIfLogic;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyResult;

/**
 * 宏@if逻辑(MacroIfLogic)处理的单元测试
 */
public class MacroIfLogicTest {

	@Test
	public void testArySize() {
		String sql = "!size(:statusAry) >=4";
		List params = new ArrayList();
		params.add(new Object[] { 1, 2 });
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, 1, 1);
		assertEquals(result, true);
	}

	@Test
	public void testInclude() {
		String sql = "!:statusAry include 4 ";
		List params = new ArrayList();
		params.add(new Object[] { 1, 2 });
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, 1, 1);
		assertEquals(result, true);
	}

	@Test
	public void testAnd() {
		String sql = ":status>='1' && :status<='3'";
		List params = new ArrayList();
		params.add(3);
		params.add(3);
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, 2, 1);
		assertEquals(result, true);
	}

	@Test
	public void testOr() {
		String sql = ":status!='1' || :status=='3'||:status=='2'";
		List params = new ArrayList();
		params.add(2);
		params.add(2);
		params.add(2);
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	// sqltoy @if() 逻辑兼容=和==场景
	@Test
	public void testEqual() {
		String sql = ":status='1' || :status == '2'";
		List params = new ArrayList();
		params.add(2);
		params.add(2);
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testBoolEqual() {
		String sql = ":status !=null && :status";
		List params = new ArrayList();
		params.add(true);
		params.add(true);
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testNotEqual() {
		String sql = ":status!='1' || :status<>'2'";
		List params = new ArrayList();
		params.add(2);
		params.add(2);
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testIn() {
		String sql = ":status in (1,2,4)";
		List params = new ArrayList();
		params.add(2);
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testInAllArgs() {
		String sql = ":status in (:statusList)";
		List params = new ArrayList();
		List item2List = new ArrayList();
		item2List.add(1);
		item2List.add(2);
		item2List.add(4);
		params.add(2);
		params.add(item2List);
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testMoreIn() {
		String sql = ":status in (1,2,4) || :type in (3,4,5)";
		List params = new ArrayList();
		params.add(5);
		params.add(4);
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testOut() {
		String sql = ":status out (1,2,4)";
		List params = new ArrayList();
		params.add(3);
		// params.add(3);
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testSplit() {
		String sql = ":status   '1,2,4'";
		String[] params = sql.split("\\s+");
		for (String str : params) {
			System.err.println("[" + str + "]");
		}
	}

	@Test
	public void testStartsWith() {
		String sql = ":status startswith 'a10'";
		List params = new ArrayList();
		params.add("a1011");
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testSize() {
		String sql = "size(:status)==2";
		List params = new ArrayList();
		params.add(new int[] { 1, 2 });
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testSize1() {
		String sql = "size(:status)==5";
		List params = new ArrayList();
		params.add("S0001");
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testTimeCompare() {
		String sql = ":bizDate>=:preBizDate-3600s";
		List params = new ArrayList();
		params.add(DateUtil.parseLocalDateTime("2026-6-1 18:20:00"));
		params.add(DateUtil.parseLocalDateTime("2026-6-1 19:20:00"));
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testNumCompare() {
		String sql = ":amt1>=(15600-:amt2)";
		List params = new ArrayList();
		params.add(700);
		params.add(15000);
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testEndsWith() {
		String sql = "@(:status) endswith '011'";
		List params = new ArrayList();
		params.add("a1011");
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 2);
		assertEquals(result, true);
	}

	// 日期形式的字面量不能被加减运算切割成算术表达式(2024-01-01曾被误算成2022.0导致判断颠倒)
	@Test
	public void testDateLiteralCompare() {
		String sql = ":beginDate <= '2024-01-01'";
		List params = new ArrayList();
		params.add("2023-06-01");
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	// 左侧日期参数与右侧日期字符串按日期格式比较,而非按toString()字符串比较
	@Test
	public void testDateParamEqualDateLiteral() {
		String sql = ":bizDate == '2026-06-01'";
		List params = new ArrayList();
		params.add(DateUtil.parseLocalDateTime("2026-6-1 18:20:00"));
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	@Test
	public void testDateParamLessDateLiteral() {
		String sql = ":bizDate < '2026-07-01'";
		List params = new ArrayList();
		params.add(DateUtil.parseLocalDateTime("2026-6-1 18:20:00"));
		boolean result = MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1);
		assertEquals(result, true);
	}

	// 同时含&&与||属写错的表达式:必须抛异常,不再静默返回 true/false
	@Test
	public void testMixedAndOrThrows() {
		String sql = ":status==1 && :type==2 || :flag==3";
		List params = new ArrayList();
		params.add(1);
		params.add(2);
		params.add(3);
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> MacroIfLogic.evalLogic(sql, params, 0, params.size(), 1));
		assertTrue(e.getMessage().contains("cannot mix"), "异常须指明混用原因: " + e.getMessage());
	}

	@Test
	public void testMixedAndOrWithEmptyCollectionThrows() {
		String sql = SqlUtil.clearMark("select * from t where 1=1 "
				+ "#[@if(:status==1 && :status==2 || :status==3) and name=:name]", false);
		assertThrows(IllegalArgumentException.class,
				() -> SqlConfigParseUtils.processSql(sql, new String[] { "status", "name" },
						new Object[] { new ArrayList<>(), "tom" }));
	}

	// 求值失败时解析/执行阶段直接抛异常,不得静默剔除或保留片段
	@Test
	public void testEvalFailureThrowsInsteadOfDroppingSegment() {
		String sql = SqlUtil.clearMark("select * from t where 1=1 #[@if(:status==1 && :type==2 || :flag==3) and name=:name]", false);
		assertThrows(IllegalArgumentException.class, () -> SqlConfigParseUtils.processSql(sql,
				new String[] { "status", "type", "flag", "name" }, new Object[] { 1, 2, 3, "tom" }));
	}

	@Test
	public void testInvalidDateArithmeticThrowsWithExpressionInMessage() {
		List params = new ArrayList();
		params.add("abc");
		params.add("not-a-date");
		IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
				() -> MacroIfLogic.evalLogic(":bizDate>:other+1s", params, 0, params.size(), 1));
		assertTrue(e.getMessage().contains("evaluation failed"), "异常须说明求值失败: " + e.getMessage());
		assertTrue(e.getMessage().contains("bizDate") || e.getMessage().contains("other"),
				"异常须带表达式线索: " + e.getMessage());
	}

	@Test
	public void testEmptyCollectionStillReturnsFalseWithoutThrow() {
		List params = new ArrayList();
		params.add(new ArrayList<>());
		assertFalse(MacroIfLogic.evalLogic(":status==1", params, 0, params.size(), 1),
				"空集合不参与判断,应正常返回 false,不得抛异常");
	}

	@Test
	public void testMixedAndOrInElseIfThrows() {
		String sql = SqlUtil.clearMark("select * from t where 1=1 "
				+ "#[@if(1==2) and a=1] #[@elseif(:status==1 && :type==2 || :flag==3) and b=2]");
		assertThrows(IllegalArgumentException.class,
				() -> SqlConfigParseUtils.processSql(sql, new String[] { "status", "type", "flag" },
						new Object[] { 1, 2, 3 }));
	}

	// 'HR-01' 这类编码字面量含 -/+ 且右段恰为数字,会被加减切割误判成算术式;
	// calculate 失败改为抛 IAE 后误入会中止整条查询,左段非数字时必须按原字面量比较
	@Test
	public void testCodeLiteralWithDashOrPlusComparesAsString() {
		assertTrue(MacroIfLogic.compare("HR-01", "==", "'HR-01'", null));
		assertTrue(MacroIfLogic.compare("CN-2", "==", "'CN-2'", null));
		assertTrue(MacroIfLogic.compare("X-100", "==", "'X-100'", null));
		assertTrue(MacroIfLogic.compare("ORDER-2024", "==", "'ORDER-2024'", null));
		assertTrue(MacroIfLogic.compare("v1.2-3", "==", "'v1.2-3'", null));
		assertTrue(MacroIfLogic.compare("A+2", "==", "'A+2'", null));
		assertFalse(MacroIfLogic.compare("HR-02", "==", "'HR-01'", null));
		assertTrue(MacroIfLogic.compare("HR-02", "!=", "'HR-01'", null));
	}

	@Test
	public void testNumericArithmeticAndDateLiteralUnaffected() {
		assertTrue(MacroIfLogic.compare("3.0", "==", "1+2", null), "真算术仍须求值");
		assertTrue(MacroIfLogic.compare("3.0", "==", "1 + 2", null), "算术表达式含空格仍须求值");
		assertTrue(MacroIfLogic.compare("3.0", "==", "1+ 2", null), "算术表达式右侧空格仍须求值");
		assertTrue(MacroIfLogic.compare("-1.0", "==", "(1)-2", null), "括号数字左段仍须求值,不得降级成字符串");
		assertTrue(MacroIfLogic.compare("-1.0", "==", "(1) - 2", null), "括号数字+空格仍须求值");
		assertTrue(MacroIfLogic.compare("2024-01-01", "==", "'2024-01-01'", null));
		assertTrue(MacroIfLogic.compare("HR01", "==", "'HR01'", null));
	}

	@Test
	public void testEvalLogicCodeLiteralEndToEnd() {
		List params = new ArrayList();
		params.add("HR-01");
		assertTrue(MacroIfLogic.evalLogic(":deptCode=='HR-01'", params, 0, params.size(), 1));
		List other = new ArrayList();
		other.add("HR-02");
		assertFalse(MacroIfLogic.evalLogic(":deptCode=='HR-01'", other, 0, other.size(), 1));
	}

	@Test
	public void testCodeLiteralIfSegmentSurvivesSqlParse() {
		String sql = SqlUtil
				.clearMark("select * from t where 1=1 #[@if(:deptCode=='HR-01') and dept_code=:deptCode]", false);
		SqlToyResult kept = SqlConfigParseUtils.processSql(sql, new String[] { "deptCode" },
				new Object[] { "HR-01" });
		assertTrue(kept.getSql().contains("dept_code"), "编码字面量 @if 成立时片段须保留: " + kept.getSql());
		SqlToyResult dropped = SqlConfigParseUtils.processSql(sql, new String[] { "deptCode" },
				new Object[] { "HR-02" });
		assertFalse(dropped.getSql().contains("dept_code"), "不成立时片段须剔除: " + dropped.getSql());
	}

	/**
	 * F1:复合括号算术 (1+2)-3 左段去括号后为 1+2(非纯数字),不得降级成字面量,
	 * 应整式求值为 0.0(calculate 输出形态)。修复前 compareValue 停留字面量 "(1+2)-3",
	 * 与 "0.0" 不等;修复后求值相等。
	 */
	@Test
	public void testCompoundParenArithmeticStillEvaluates() {
		assertTrue(MacroIfLogic.compare("0.0", "==", "(1+2)-3", null), "复合括号算术须整式求值,不得降级字面量");
		assertFalse(MacroIfLogic.compare("9.9", "==", "(1+2)-3", null));
	}

	/**
	 * F2:数字开头编码字面量 1-A/1+A(含剥引号后的 '1-A')走 firstStr 分支,
	 * calculate 失败须回落字面量比较,不得抛 IAE 中止查询。
	 */
	@Test
	public void testNumericLeadingCodeLiteralFallsBackToString() {
		assertTrue(MacroIfLogic.compare("1-A", "==", "'1-A'", null), "带引号数字开头编码须按字面量比较");
		assertTrue(MacroIfLogic.compare("1-A", "==", "1-A", null), "无引号数字开头编码须按字面量比较");
		assertTrue(MacroIfLogic.compare("1+A", "==", "'1+A'", null));
		assertTrue(MacroIfLogic.compare("2-B", "==", "'2-B'", null));
		assertFalse(MacroIfLogic.compare("1-B", "==", "'1-A'", null));
	}

	/** F2 端到端:数字开头编码 @if 片段成立保留、不成立剔除,不抛异常。 */
	@Test
	public void testNumericLeadingCodeLiteralEndToEnd() {
		String sql = SqlUtil.clearMark("select * from t where 1=1 #[@if(:unit=='1-A') and unit=:unit]", false);
		SqlToyResult kept = SqlConfigParseUtils.processSql(sql, new String[] { "unit" }, new Object[] { "1-A" });
		assertTrue(kept.getSql().contains("unit"), "数字开头编码 @if 成立时片段须保留: " + kept.getSql());
		SqlToyResult dropped = SqlConfigParseUtils.processSql(sql, new String[] { "unit" }, new Object[] { "1-B" });
		assertFalse(dropped.getSql().contains("unit"), "不成立时片段须剔除: " + dropped.getSql());
	}

	/**
	 * 字面量语境的 malformed 算术(如 1++2 走 firstStr 分支)calculate 失败回落字面量,
	 * 不抛异常(对齐旧契约);ExpressionUtil.calculate 自身仍抛 IAE(见 EdgeBatch6Test)。
	 */
	@Test
	public void testMalformedArithmeticInLiteralContextFallsBack() {
		assertTrue(MacroIfLogic.compare("1++2", "==", "1++2", null), "malformed 算术字面量语境回落原值");
		assertFalse(MacroIfLogic.compare("x", "==", "1++2", null));
	}
}
