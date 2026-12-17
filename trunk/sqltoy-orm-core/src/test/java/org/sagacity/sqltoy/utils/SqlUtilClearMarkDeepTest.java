package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * clearMark(String,boolean)回归:
 * 1) 2026-12-08真实缺陷SQL(#[...]段内@loop含':ids[i]'循环下标,旧实现按首个"]"截断动态段,
 *    其后find_in_set闭合引号被误当字符串起点,导致段后全部注释不再剔除)完整回归;
 * 2) 注释形态矩阵(--、块注释、<!-- -->、oracle hint、mysql可执行注释)×位置×换行形态;
 * 3) 普通引号内的注释标记原样保留;
 * 4) #[...]动态段、循环下标、段后注释和段尾标点;
 * 5) 整句末尾分号/逗号/空白剔除与空输入;
 * 6) 与6.0.9扫描器的常规语料差分及已确认回归;
 * 7) 固定种子语料用于验证扫描结束和正常注释清理。
 *
 * 注意:clearMark只剔除末尾空白与一个分号/逗号,不剔除头部空白;注释替换为单个空格,
 * 注释前后原有空格保留,故断言中的空格数按"原空格+替换空格"精确计算。
 */
public class SqlUtilClearMarkDeepTest {

	// ==================== 1. 今日真实缺陷SQL ====================

	/** 海运资源(服务商货盘)查询真实sql:含中文行注释、CASE字面量、多个#[]段、@loop段内':ids[i]' */
	private static final String REAL_DEFECT_SQL = "SELECT\n"
		+ "                base.*\n"
		+ "            FROM\n"
		+ "              (\n"
		+ "                SELECT DISTINCT\n"
		+ "                    hp.pallet_id,-- 货盘ID\n"
		+ "                    hp.seq_no,-- 序号\n"
		+ "                    hp.channel_id,-- 频道ID\n"
		+ "                    hp.goods_sku_id,-- 货品ID\n"
		+ "                    hp.quantity,-- 数量\n"
		+ "                    hp.shipowner_quantity,-- 船东运量\n"
		+ "                    hp.last_freight_price,-- 最新单价\n"
		+ "                    hp.loading_port_id,-- 起始港ID\n"
		+ "                    hp.loading_port_name,-- 起始港名称\n"
		+ "                    hp.discharge_port_id,-- 卸货港ID\n"
		+ "                    hp.discharge_port_name,-- 卸货港名称\n"
		+ "                    hp.is_urgent,-- 是否加急【Y.是 N.否】\n"
		+ "                    hp.start_time,-- 受载期\n"
		+ "                    hp.start_range,-- 受载浮动天数\n"
		+ "                    hp.arrive_time,-- 到达日期\n"
		+ "                    hp.arrive_range,-- 到达浮动天数\n"
		+ "                    hp.timing_up_time,-- 定时上架时间\n"
		+ "                    hp.up_time,-- 上架时间\n"
		+ "                    hp.remove_time,-- 下架时间\n"
		+ "                    hp.create_time,-- 创建时间\n"
		+ "                    hp.up_status,-- 上下架状态【0-待上架 0.5-上架中 1-已上架  2-人工下架 3-系统下架 9-废弃】\n"
		+ "                    hp.GLOBAL_ID, -- 企业全网ID\n"
		+ "\t\t\t\t\thp.MEMBER_ID, -- 企业会员ID\n"
		+ "                    sku.goods_name goods_sku_name,-- 商品名称\n"
		+ "                    sku.uom_type,-- 计量单位\n"
		+ "                    sku.uom_type uom_type_value,-- 计量单位\n"
		+ "                CASE\n"
		+ "\n"
		+ "                        WHEN hp.up_status = '0.5'  THEN\n"
		+ "                        'NOT_STARTED'\n"
		+ "                        WHEN hp.up_status = '1' THEN\n"
		+ "                        'PROCESSING'\n"
		+ "                        WHEN hp.up_status IN ( '2', '3' ) THEN\n"
		+ "                        'OVER' ELSE NULL\n"
		+ "                    END pallet_status, -- 货盘状态【NOT_STARTED:未开始、PROCESSING:进行中、OVER:已结束】\n"
		+ "                CASE\n"
		+ "\t\t\t\tWHEN hp.up_status in ('0.5','1') AND hp.IS_URGENT='Y' THEN\n"
		+ "\t\t\t\t0 ELSE 1\n"
		+ "\t\t\t    END urgent\n"
		+ "\n"
		+ "            FROM\n"
		+ "                logistics_pallet hp\n"
		+ "                LEFT JOIN gd_goods_sku sku ON hp.goods_sku_id = sku.goods_sku_id\n"
		+ "            WHERE\n"
		+ "                hp.enabled = 1\n"
		+ "             and hp.up_status not in ('0', '9')\n"
		+ "            #[and sku.GOODS_SKU_ID = :goodsSkuId] -- 搜索条件【商品SKU编号】\n"
		+ "            #[and sku.GOODS_NAME like :goodsName] -- 搜索条件【商品名称】\n"
		+ "            #[and hp.channel_id = :channelId] -- 频道ID\n"
		+ "            #[@if(:palletStatus == 'PROCESSING' || :palletStatus == 'OVER') and hp.UP_TIME > :dateRange]   -- 上架时间(进行中,已结束取,上架时间)\n"
		+ "            #[@if(:palletStatus == 'NOT_STARTED') and hp.TIMING_UP_TIME > :dateRange]   -- TIMING_UP_TIME(未开始取,定时上架时间)\n"
		+ "            #[@if(:allState == 'all') and (hp.TIMING_UP_TIME > :dateRange or hp.UP_TIME > :dateRange )]   -- 未开始和进行中,已结束取的时间字段不一样。用来控制列表资源访问权限天数\n"
		+ "            #[and hp.start_time >= :beginStartTime ] -- 起始受载日期\n"
		+ "            #[and hp.start_time < :endStartTime    ] -- 截止受载日期\n"
		+ "            #[and hp.loading_port_id = :loadingPortId]      -- 起始港ID\n"
		+ "            #[@if(size(:dischargePortIds)>0) and (@loop(:dischargePortIds, \" find_in_set(':dischargePortIds[i]', hp.discharge_port_id) \", \" or \"))]  -- 目的港ID\n"
		+ "\n"
		+ "              ) base\n"
		+ "               WHERE\n"
		+ "                1 = 1 #[and base.pallet_status = :palletStatus] -- 货盘状态【NOT_STARTED:未开始、PROCESSING:进行中、OVER:已结束】\n"
		+ "                ORDER BY\n"
		+ "                base.UP_STATUS = 1 desc,           -- 上架状态为 已上架(1)倒序\n"
		+ "                base.UP_STATUS =0.5 desc,          -- 上架状态为 上架中(0.5)倒序\n"
		+ "                base.urgent asc,                   -- 按上架状态(0.5,1)和加急(Y)\n"
		+ "                base.UP_TIME DESC,                 -- 上架时间倒序\n"
		+ "                base.timing_up_time desc \t\t   -- 定时上架时间倒序\n";

	/** 真实sql中出现过的全部注释文案:剔除后一个都不允许残留 */
	private static final String[] REAL_COMMENT_TEXTS = { "货盘ID", "序号", "频道ID", "货品ID", "数量", "船东运量", "最新单价",
			"起始港ID", "起始港名称", "卸货港ID", "卸货港名称", "是否加急", "受载期", "受载浮动天数", "到达日期", "到达浮动天数", "定时上架时间", "上架时间",
			"下架时间", "创建时间", "上下架状态", "企业全网ID", "企业会员ID", "商品名称", "计量单位", "货盘状态", "搜索条件", "目的港ID", "上架状态为",
			"按上架状态", "定时上架时间倒序", "【", "】" };

	/**
	 * 真实sql中必须原样保留的关键片段:动态段(含@loop循环下标)、CASE字面量、排序字段。
	 */
	private static final String[] REAL_KEEP_FRAGMENTS = {
			"#[@if(size(:dischargePortIds)>0) and (@loop(:dischargePortIds, \" find_in_set(':dischargePortIds[i]', hp.discharge_port_id) \", \" or \"))]",
			"#[and sku.GOODS_SKU_ID = :goodsSkuId]", "#[and sku.GOODS_NAME like :goodsName]",
			"#[and hp.channel_id = :channelId]",
			"#[@if(:palletStatus == 'PROCESSING' || :palletStatus == 'OVER') and hp.UP_TIME > :dateRange]",
			"#[@if(:palletStatus == 'NOT_STARTED') and hp.TIMING_UP_TIME > :dateRange]",
			"#[@if(:allState == 'all') and (hp.TIMING_UP_TIME > :dateRange or hp.UP_TIME > :dateRange )]",
			"#[and hp.start_time >= :beginStartTime ]", "#[and hp.start_time < :endStartTime    ]",
			"#[and hp.loading_port_id = :loadingPortId]", "#[and base.pallet_status = :palletStatus]",
			"'0.5'", "'NOT_STARTED'", "'PROCESSING'", "'OVER'", "'Y'", "('0', '9')", "END pallet_status",
			"END urgent", "hp.MEMBER_ID", "base.timing_up_time desc" };

	@Test
	public void realDefectSqlAllCommentsRemovedBothModes() {
		for (boolean esc : new boolean[] { false, true }) {
			String cleared = SqlUtil.clearMark(REAL_DEFECT_SQL, esc);
			for (String comment : REAL_COMMENT_TEXTS) {
				assertFalse(cleared.contains(comment), "esc=" + esc + " 注释残留:" + comment + "\n" + cleared);
			}
			assertFalse(cleared.contains("--"), "esc=" + esc + " 仍有行注释标记:\n" + cleared);
			for (String keep : REAL_KEEP_FRAGMENTS) {
				assertTrue(cleared.contains(keep), "esc=" + esc + " 关键片段丢失:" + keep + "\n" + cleared);
			}
			assertEquals(cleared, SqlUtil.clearMark(cleared, esc), "esc=" + esc + " 不幂等");
		}
		// 本sql无反斜杠转义语义,两种开关结果一致
		assertEquals(SqlUtil.clearMark(REAL_DEFECT_SQL, false), SqlUtil.clearMark(REAL_DEFECT_SQL, true));
	}

	@Test
	public void realDefectSqlOldImplementationFails() {
		// 差分基线:6.0.9扫描器按首个"]"截断#[]段,@loop段内[i]使其提前收尾,
		// 其后find_in_set(':ids[i]',..)的闭合引号被当成字符串起点,剩余sql原样保留、注释不再剔除
		String old = oldClearMark(REAL_DEFECT_SQL, false);
		assertTrue(old.contains("目的港ID"), "旧实现应复现缺陷(段后注释残留)");
		assertTrue(old.contains("定时上架时间倒序"), "旧实现应复现缺陷(尾部注释残留)");
		String now = SqlUtil.clearMark(REAL_DEFECT_SQL, false);
		assertFalse(now.contains("目的港ID"), "新实现必须剔除段后注释");
		assertFalse(now.contains("定时上架时间倒序"), "新实现必须剔除尾部注释");
	}

	@Test
	public void loopIndexSegmentMinimalVariants() {
		assertEquals("select 1 from t where 1=1 #[and t.id=:ids[i]]",
				SqlUtil.clearMark("select 1 from t where 1=1 #[and t.id=:ids[i]] -- 条件", false));
		assertEquals("select 1 from t where 1=1 #[and t.id=:ids[i]]",
				SqlUtil.clearMark("select 1 from t where 1=1 #[and t.id=:ids[i]] /* 条件 */", false));
		assertEquals("select 1 from t where 1=1 #[and t.id=:ids[i]]",
				SqlUtil.clearMark("select 1 from t where 1=1 #[and t.id=:ids[i]] <!-- 条件 -->", false));
		String multi = "#[and (@loop(:ids, \" find_in_set(':ids[i]', t.id) \", \" or \"))] -- c1\n"
				+ "#[and (@loop(:ids2, \" find_in_set(':ids2[i]', t.id2) \", \" or \"))] -- c2";
		String cleared = SqlUtil.clearMark("select 1 from t where 1=1 " + multi, false);
		assertFalse(cleared.contains("c1"), cleared);
		assertFalse(cleared.contains("c2"), cleared);
		assertTrue(cleared.contains("':ids[i]'"), cleared);
		assertTrue(cleared.contains("':ids2[i]'"), cleared);
	}

	// ==================== 2. 注释形态矩阵 ====================

	@Test
	public void lineCommentMatrix() {
		assertEquals("select 1", SqlUtil.clearMark("select 1 -- c", false));
		assertEquals("select 1", SqlUtil.clearMark("select 1--c", false));
		assertEquals("select 1", SqlUtil.clearMark("select 1\t--c", false));
		// 头部行注释:替换空格+保留换行,头部空白不trim
		assertEquals(" \nselect 1", SqlUtil.clearMark("-- header\nselect 1", false));
		assertEquals("", SqlUtil.clearMark("-- only comment", false));
		assertEquals("", SqlUtil.clearMark("--", false));
		assertEquals("select 1", SqlUtil.clearMark("select 1 --- triple dash", false));
		// 换行保留:行注释后的sql不被吞掉(原空格+替换空格=2空格)
		assertEquals("select 1  \nfrom t", SqlUtil.clearMark("select 1 -- c\nfrom t", false));
		assertEquals("select 1  \r\nfrom t", SqlUtil.clearMark("select 1 -- c\r\nfrom t", false));
		assertEquals("select 1  \rfrom t", SqlUtil.clearMark("select 1 -- c\rfrom t", false));
		// 单个'-'不是注释;减号表达式不受影响
		assertEquals("select 1 - 2", SqlUtil.clearMark("select 1 - 2", false));
		assertEquals("select a-b from t", SqlUtil.clearMark("select a-b from t", false));
		assertEquals("select 1 - -2", SqlUtil.clearMark("select 1 - -2 -- c", false));
	}

	@Test
	public void blockCommentMatrix() {
		assertEquals("select 1", SqlUtil.clearMark("select 1 /* c */", false));
		assertEquals("select 1", SqlUtil.clearMark("select 1/* c */", false));
		// 头部块注释:替换空格+原有空格保留,头部不trim
		assertEquals("  select 1", SqlUtil.clearMark("/* header */ select 1", false));
		assertEquals("select   1", SqlUtil.clearMark("select /* multi\nline\ncomment */ 1", false));
		assertEquals("select 1", SqlUtil.clearMark("select/**/1", false));
		// 块注释替换为空白,不得把相邻token粘连
		assertEquals("select a b from t", SqlUtil.clearMark("select a/*c*/b from t", false));
		// sql块注释不嵌套:首个*/即收尾,其后文本保留(原空格+替换空格+原空格=3空格)
		assertEquals("select 1   c */", SqlUtil.clearMark("select 1 /* a /* b */ c */", false));
		// /*/ 未闭合(起始/*后无*/)
		assertTrue(SqlUtil.clearMark("select 1 /*/", false).contains("/*/"));
		// 相邻多个块注释
		assertEquals("select 1", SqlUtil.clearMark("select 1 /* c1 */ /* c2 */", false));
	}

	@Test
	public void hintAndExecutableCommentPreserved() {
		assertEquals("select /*+ index(t i) */ 1 from t",
				SqlUtil.clearMark("select /*+ index(t i) */ 1 from t -- c", false));
		assertEquals("/*+ FULL(t) */ select 1", SqlUtil.clearMark("/*+ FULL(t) */ select 1 /* c */", false));
		assertEquals("select /*!40101 SET NAMES utf8 */ 1",
				SqlUtil.clearMark("select /*!40101 SET NAMES utf8 */ 1 -- c", false));
		// 可执行注释内部的--不参与剔除
		assertEquals("/*!40101 SET -- x */", SqlUtil.clearMark("/*!40101 SET -- x */", false));
		// /*+与/*!之外(如/*空格)是普通注释(原空格+替换空格+原空格=3空格)
		assertEquals("select   1", SqlUtil.clearMark("select /* + not hint */ 1", false));
		assertEquals("select   1", SqlUtil.clearMark("select /* ! not exec */ 1", false));
		// hint未闭合:保留起始标记,其后行注释仍剔除
		assertEquals("select /*+ unclosed", SqlUtil.clearMark("select /*+ unclosed -- c", false));
	}

	@Test
	public void htmlCommentMatrix() {
		assertEquals("select 1", SqlUtil.clearMark("select 1 <!-- c -->", false));
		assertEquals("select 1 +2", SqlUtil.clearMark("select 1<!--c-->+2", false));
		assertEquals("select 1", SqlUtil.clearMark("select<!---->1", false));
		assertEquals("select   1", SqlUtil.clearMark("select <!-- a -- b --> 1", false));
		assertEquals("select   1", SqlUtil.clearMark("select <!-- multi\nline --> 1", false));
		// 未闭合:保留起始标记,其后行注释仍剔除
		// <!与<!-不构成html注释
		assertEquals("select 1 <! x", SqlUtil.clearMark("select 1 <! x", false));
	}

	@Test
	public void mixedCommentsInOneSql() {
		String sql = "-- head\nselect /*+ hint */ a, /* c1 */ b <!-- c2 --> from t -- tail\nwhere 1=1 /* c3 */";
		String cleared = SqlUtil.clearMark(sql, false);
		assertFalse(cleared.contains("c1"), cleared);
		assertFalse(cleared.contains("c2"), cleared);
		assertFalse(cleared.contains("c3"), cleared);
		assertFalse(cleared.contains("head"), cleared);
		assertFalse(cleared.contains("tail"), cleared);
		assertTrue(cleared.contains("/*+ hint */"), cleared);
		// 原空格+替换空格:a,与b之间3空格,b与from之间3空格
		assertTrue(cleared.contains("a,   b   from t"), cleared);
		assertTrue(cleared.contains("where 1=1"), cleared);
	}

	// ==================== 3. 字面量保真 × 转义开关 ====================

	@Test
	public void singleQuoteLiteralPreservation() {
		String[] literals = { "'a--b'", "'a''b'", "'--'", "'*/'",
				"'line1\nline2'", "'line1\n-- literal\nline2'", "'中文【注释】'", "''", "'a;b'", "'a,b'" };
		for (String lit : literals) {
			String sql = "select " + lit + " as v from t";
			assertEquals(sql, SqlUtil.clearMark(sql, false), "字面量被破坏:" + lit);
			assertEquals(sql, SqlUtil.clearMark(sql + " -- c", false), "字面量后注释未剔除:" + lit);
		}
		// 相邻字符串(sql拼接写法)各自保真
		assertEquals("select 'a' 'b' from t", SqlUtil.clearMark("select 'a' 'b' from t -- c", false));
	}

	@Test
	public void doubleQuoteAndBacktickPreservation() {
		assertEquals("select \"a--b\" from t", SqlUtil.clearMark("select \"a--b\" from t -- c", false));
		assertEquals("select \"a/*b*/c\" from t", SqlUtil.clearMark("select \"a/*b*/c\" from t /* c */", false));
		assertEquals("select \"a\"\"/*b*/\" from t", SqlUtil.clearMark("select \"a\"\"/*b*/\" from t -- c", false));
		assertEquals("select `a--b` from t", SqlUtil.clearMark("select `a--b` from t -- c", false));
		assertEquals("select `a/*b*/c` from t", SqlUtil.clearMark("select `a/*b*/c` from t /* c */", false));
		assertEquals("select `a``/*b*/` from t", SqlUtil.clearMark("select `a``/*b*/` from t -- c", false));
	}

	@Test
	public void backslashEscapeModeSemantics() {
		// false(标准sql):反斜杠是普通字符,'a\'即闭合字符串,其后注释剔除
		assertEquals("select 'a\\' from t", SqlUtil.clearMark("select 'a\\' from t -- c", false));
		// true(mysql系):\'是转义,字符串延续到下一个未转义引号
		assertEquals("select 'a\\'b' from t", SqlUtil.clearMark("select 'a\\'b' from t -- c", true));
		assertEquals("select 'a\\\\' from t", SqlUtil.clearMark("select 'a\\\\' from t -- c", true));
		// true模式下\'后无闭合引号:未闭合降级,其后注释仍剔除
		assertEquals("select 'a\\'", SqlUtil.clearMark("select 'a\\' -- c", true));
		// false模式下同一sql:'a\'闭合,注释剔除
		assertEquals("select 'a\\'", SqlUtil.clearMark("select 'a\\' -- c", false));
		// 双引号/反引号在true模式下同样支持反斜杠转义(mysql口径)
		assertEquals("select \"a\\\"b\" from t", SqlUtil.clearMark("select \"a\\\"b\" from t -- c", true));
		assertEquals("select `a\\`b` from t", SqlUtil.clearMark("select `a\\`b` from t -- c", true));
		// 两种模式结果必须不同的场景:转义引号改变字符串闭合点,进而改变注释是否被剔除
		String escSql = "select 'a\\' -- c\nb' from t";
		String asFalse = SqlUtil.clearMark(escSql, false);
		String asTrue = SqlUtil.clearMark(escSql, true);
		assertNotEquals(asFalse, asTrue, "反斜杠开关必须影响结果");
		assertFalse(asFalse.contains("-- c"), "false模式:'a\\'闭合,注释应剔除:" + asFalse);
		assertTrue(asTrue.contains("-- c"), "true模式:\\'转义,注释在字符串内应保留:" + asTrue);
	}

	// ==================== 4. #[...]动态段口径 ====================

	@Test
	public void dynamicSegmentInnerCommentsRemoved() {
		// 段内是宏DSL:块注释/行注释剔除,字面量内标记保留
		// 段内不做收尾:注释替换为空格后的残留空白原样保留(原空格+替换空格=2空格),写法由使用者负责
		assertEquals("select 1 #[and a=1  ]", SqlUtil.clearMark("select 1 #[and a=1 /* c */]", false));
		assertEquals("select 1 #[and a=1", SqlUtil.clearMark("select 1 #[and a=1 -- c] order by b", false));
		// 段内行注释:替换空格+保留换行(原空格+替换空格=2空格)
		assertEquals("select 1 #[and a=1  \nand b=2]", SqlUtil.clearMark("select 1 #[and a=1 -- c\nand b=2]", false));
		assertEquals("select 1 #[and name='--']", SqlUtil.clearMark("select 1 #[and name='--']", false));
		assertEquals("select 1 #[and name='/*x*/']", SqlUtil.clearMark("select 1 #[and name='/*x*/']", false));
		assertEquals("select 1 #[and name=\"a--b\"]", SqlUtil.clearMark("select 1 #[and name=\"a--b\"]", false));
		// 段内字面量含成对"]"/"[":括号配对扫描不提前收尾
		assertEquals("select 1 #[and name=']']", SqlUtil.clearMark("select 1 #[and name=']'] -- c", false));
		assertEquals("select 1 #[and name='[']", SqlUtil.clearMark("select 1 #[and name='['] -- c", false));
	}

	@Test
	public void dynamicSegmentNestedBrackets() {
		// 多层嵌套下标/数组写法:成对扫描定位段尾
		assertEquals("select 1 #[and t.id=:ids[i]]", SqlUtil.clearMark("select 1 #[and t.id=:ids[i]] -- c", false));
		assertEquals("select 1 #[and t.a=:m[k][j]]", SqlUtil.clearMark("select 1 #[and t.a=:m[k][j]] -- c", false));
		assertEquals("select 1 #[@if(:a[0]>0) and t.b=:b]",
				SqlUtil.clearMark("select 1 #[@if(:a[0]>0) and t.b=:b] -- c", false));
		// 段内嵌套时，注释剔除后保留内段尾部空格。
		assertEquals("select 1 #[and a=1   #[and b=2  ]]",
				SqlUtil.clearMark("select 1 #[and a=1 /* c1 */ #[and b=2 /* c2 */]]", false));
		// 相邻动态段(原空格+替换空格+原空格=3空格)
		assertEquals("select 1 #[and a=1]   #[and b=2]",
				SqlUtil.clearMark("select 1 #[and a=1] /* c */ #[and b=2]", false));
	}

	@Test
	public void onlyStatementTailIsTrimmed() {
		assertEquals("select 1 #[and a=1   ]", SqlUtil.clearMark("select 1 #[and a=1   ]", false));
		assertEquals("select 1 #[and a=1,]", SqlUtil.clearMark("select 1 #[and a=1,];  ", false));
		assertEquals("select 1 #[and a=1;]", SqlUtil.clearMark("select 1 #[and a=1;],  ", false));
	}

	@Test
	public void commentsRemovedInsideNestedDynamicSegments() {
		int levels = 3;
		StringBuilder sb = new StringBuilder("select 1 ");
		for (int k = 0; k < levels; k++) {
			sb.append("#[and a=1 /* c */ ");
		}
		sb.append("x");
		for (int k = 0; k < levels; k++) {
			sb.append("]");
		}
		String sql = sb.toString();
		String out = SqlUtil.clearMark(sql, false);
		assertNotNull(out);
		assertEquals(sql.replace("/* c */", " "), out);
		// 段结构完整:首尾#[]配对未被破坏
		assertTrue(out.startsWith("select 1 #[and a=1"), "浅层段起始丢失:" + out.substring(0, Math.min(60, out.length())));
		assertTrue(out.endsWith("]"), "段尾丢失");
		// 幂等:二次剔除结构稳定
		assertEquals(out, SqlUtil.clearMark(out, false), "超深嵌套结果须幂等");
	}

	@Test
	public void parameterIndexAndAdjacentSegmentsKeepOrdinaryCommentsSeparate() {
		assertEquals("select 1 #[and t.a=:m[k][j]]   #[and b=:b  ]",
				SqlUtil.clearMark("select 1 #[and t.a=:m[k][j]] /* c */ #[and b=:b /* ] */]", false));
		assertEquals("select 1 #[and a=:a  \r\n] order by b",
				SqlUtil.clearMark("select 1 #[and a=:a -- c ]\r\n] order by b", false));
	}

	@Test
	public void hashWithoutBracketIsPlainChar() {
		// '#'后非'['时按普通字符处理(框架不识别mysql#行注释,维持原口径)
		assertEquals("select 1 # x", SqlUtil.clearMark("select 1 # x", false));
		assertEquals("select '#[not segment]'", SqlUtil.clearMark("select '#[not segment]'", false));
	}

	@Test
	public void closedExactlyAtEof() {
		// 普通引号和动态段结束符紧邻SQL末尾。
		assertEquals("select 'abc'", SqlUtil.clearMark("select 'abc'", false));
		assertEquals("select \"abc\"", SqlUtil.clearMark("select \"abc\"", false));
		assertEquals("select 1 #[and a=1]", SqlUtil.clearMark("select 1 #[and a=1]", false));
		// 闭合引号后跟注释:注释剔除
		assertEquals("select 'abc'", SqlUtil.clearMark("select 'abc' -- c", false));
	}

	@Test
	public void blankAndNullInput() {
		assertEquals(null, SqlUtil.clearMark(null, false));
		assertEquals(null, SqlUtil.clearMark(null, true));
		assertEquals("", SqlUtil.clearMark("", false));
		assertEquals("   ", SqlUtil.clearMark("   ", false));
		assertEquals("\n\t", SqlUtil.clearMark("\n\t", false));
	}

	@Test
	public void tailTrimSemantics() {
		assertEquals("", SqlUtil.clearMark("-- comment\n/* another comment */", false));
		assertEquals("select 1", SqlUtil.clearMark("select 1;", false));
		assertEquals("select 1", SqlUtil.clearMark("select 1; -- c", false));
		assertEquals("select 1", SqlUtil.clearMark("select 1, /* c */", false));
		assertEquals("select 1", SqlUtil.clearMark("select 1;\n\t ", false));
		assertEquals("select 1", SqlUtil.clearMark("select 1 -- c\n", false));
		// 只剔除一个末尾分号/逗号(保持原行为,故;;不幂等,属设计口径)
		assertEquals("select 1;", SqlUtil.clearMark("select 1;;", false));
		// 字面量内的分号/逗号不受影响
		assertEquals("select ';'", SqlUtil.clearMark("select ';'", false));
		assertEquals("select 'a;'", SqlUtil.clearMark("select 'a;' -- c", false));
		assertEquals("select ','", SqlUtil.clearMark("select ','", false));
		// 纯注释输入剔除后为空
		assertEquals("", SqlUtil.clearMark("/* only */", false));
		assertEquals("", SqlUtil.clearMark("<!-- only -->", false));
	}

	@Test
	public void tailTrimLeavesSpaceBeforeRemovedSemicolon() {
		// 已知口径(新旧一致,非本次回归):先trim尾部空白、再删一个;/,,删除后其前的空白不再二次trim。
		// 故"select 1 ;"->"select 1 "(留尾空格),需二次clearMark才->"select 1"。
		// 下游clearMistyChars压缩空白,解析链路无影响;此处记录现状,幂等模糊用\n1后缀规避此口径。
		assertEquals("select 1 ", SqlUtil.clearMark("select 1 ;", false));
		assertEquals("select 1", SqlUtil.clearMark("select 1 ", false));
		assertEquals(oldClearMark("select 1 ;", false), SqlUtil.clearMark("select 1 ;", false));
		assertEquals("select 1 ", SqlUtil.clearMark("select 1 ,", false));
	}

	// ==================== 6. 幂等与差分 ====================

	/** 幂等/差分共用语料:覆盖各字面量、注释、动态段形态(均不以;;/,结尾,保证幂等) */
	private static final String[] CORPUS = { "select 1", "select 1 -- c", "select 1 /* c */", "select 1 <!-- c -->",
			"select 'a--b' from t", "select 'value' from t", "select \"a--b\" from t", "select `a--b` from t",
			"select /*+ index(t i) */ 1 from t", "select /*!40101 SET NAMES utf8 */ 1",
			"select 1 from t where 1=1 #[and t.id=:id] -- c",
			"select 1 from t where 1=1 #[and t.id=:ids[i]] -- c",
			"select 1 #[@if(size(:ids)>0) and (@loop(:ids, \" find_in_set(':ids[i]', t.id) \", \" or \"))] -- c\norder by t.id -- c2",
			"select 1 #[and a=1 /* c */]", "select 1 #[and name='--']", "select 1 #[and name=']'] -- c",
			"select 1;", "select 1, /* c */", "-- only", "/* only */", "",
			"select a-b from t", "select 1 - -2",
			"select 'a''b' from t", "select 'line1\n-- literal\nline2' from t", REAL_DEFECT_SQL };

	@Test
	public void idempotentAcrossCorpus() {
		for (String sql : CORPUS) {
			for (boolean esc : new boolean[] { false, true }) {
				String once = SqlUtil.clearMark(sql, esc);
				assertEquals(once, SqlUtil.clearMark(once, esc), "不幂等 esc=" + esc + " in=" + sql);
			}
		}
	}

	@Test
	public void ordinaryCorpusAgreesWithPreviousScanner() {
		String[] safe = { "select 1", "select 1 -- c", "select 1 /* c */", "select 1 <!-- c -->",
				"select 'a--b' from t", "select 'value' from t", "select \"value\" from t",
				"select `a--b` from t", "select [value] from t", "select [a[b] from t",
				"select /*+ index(t i) */ 1 from t -- c", "select /*!40101 SET NAMES utf8 */ 1",
				"select E'value' from t -- c", "select e'a--b' from t", "select $tag$value$tag$ from t -- c",
				"select $$value$$ from t", "select $1 from t -- c", "select q'[value]' from t -- c",
				"select q'{value}' from t", "select Q'!value!' from t", "select 'a''b' from t -- c",
				"select 'line1\n-- literal\nline2' from t", "select a/*c*/b from t", "select 1<!--c-->+2",
				"select 1 -- c\r\nfrom t -- c2", "select 1;", "select 1, /* c */", "-- only", "/* only */",
				"select 1 /* a /* b */ c */", "select date'2020-01-01' from t",
				"select 'a\\\\' from t -- c", "select 'a' 'b' from t",
				"select 1 /* c1 */ /* c2 */", "select a-b from t", "select 1 - -2 -- c" };
		for (String sql : safe) {
			for (boolean esc : new boolean[] { false, true }) {
				assertEquals(oldClearMark(sql, esc), SqlUtil.clearMark(sql, esc),
						"新旧不一致 esc=" + esc + " in=" + sql);
			}
		}
	}

	@Test
	public void oldFailsNewPassesOnDefectCorpus() {
		// 缺陷场景:旧实现注释残留,新实现剔除干净
		String[] defect = { "select 1 from t where 1=1 #[and t.id=:ids[i]] -- 条件",
				"select 1 #[@if(size(:ids)>0) and (@loop(:ids, \" find_in_set(':ids[i]', t.id) \", \" or \"))] -- c\norder by t.id -- c2",
				"select 1 #[and t.a=:m[k][j]] -- c", "select 1 #[and name=']'] -- c" };
		for (String sql : defect) {
			String old = oldClearMark(sql, false);
			String now = SqlUtil.clearMark(sql, false);
			assertTrue(old.contains("--"), "旧实现应复现缺陷(注释残留):" + sql);
			assertFalse(now.contains("--"), "新实现必须剔除注释:" + sql);
		}
	}

	// ==================== 6.0.9扫描器副本(差分基线) ====================

	private static final String BLANK = " ";

	private static String oldClearMark(String sql, boolean backslashEscape) {
		if (sql == null || sql.trim().isEmpty()) {
			return sql;
		}
		StringBuilder out = new StringBuilder(sql.length());
		int n = sql.length();
		int i = 0;
		while (i < n) {
			char c = sql.charAt(i);
			if ((c == 'E' || c == 'e') && i + 1 < n && sql.charAt(i + 1) == '\'') {
				int end = oldFindQuotedEnd(sql, i + 1, '\'', true, false);
				out.append(sql, i, end);
				i = end;
				continue;
			}
			if (c == '$') {
				int end = oldFindDollarQuoteEnd(sql, i);
				if (end > i) {
					out.append(sql, i, end);
					i = end;
					continue;
				}
			}
			if ((c == 'q' || c == 'Q') && i + 1 < n && sql.charAt(i + 1) == '\'') {
				int end = oldFindQQuoteEnd(sql, i);
				if (end > i) {
					out.append(sql, i, end);
					i = end;
					continue;
				}
			}
			if (c == '\'' || c == '"' || c == '`') {
				int end = oldFindQuotedEnd(sql, i, c, backslashEscape, false);
				out.append(sql, i, end);
				i = end;
				continue;
			}
			if (c == '[') {
				int end = oldFindQuotedEnd(sql, i, ']', false, true);
				out.append(sql, i, end);
				i = end;
				continue;
			}
			if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
				out.append(BLANK);
				i += 2;
				while (i < n && sql.charAt(i) != '\n' && sql.charAt(i) != '\r') {
					i++;
				}
				continue;
			}
			if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
				if (i + 2 < n && (sql.charAt(i + 2) == '+' || sql.charAt(i + 2) == '!')) {
					int end = sql.indexOf("*/", i + 2);
					if (end == -1) {
						out.append(sql, i, n);
						break;
					}
					out.append(sql, i, end + 2);
					i = end + 2;
					continue;
				}
				int end = sql.indexOf("*/", i + 2);
				if (end == -1) {
					out.append(sql, i, n);
					break;
				}
				out.append(BLANK);
				i = end + 2;
				continue;
			}
			if (c == '<' && i + 3 < n && sql.charAt(i + 1) == '!' && sql.charAt(i + 2) == '-'
					&& sql.charAt(i + 3) == '-') {
				int end = sql.indexOf("-->", i + 4);
				if (end == -1) {
					out.append(sql, i, n);
					break;
				}
				out.append(BLANK);
				i = end + 3;
				continue;
			}
			out.append(c);
			i++;
		}
		int end = out.length();
		while (end > 0 && Character.isWhitespace(out.charAt(end - 1))) {
			end--;
		}
		if (end > 0 && (out.charAt(end - 1) == ';' || out.charAt(end - 1) == ',')) {
			end--;
		}
		return out.substring(0, end);
	}

	private static int oldFindQuotedEnd(String sql, int start, char quote, boolean backslashEscape, boolean bracket) {
		int i = start + 1;
		int n = sql.length();
		while (i < n) {
			char c = sql.charAt(i);
			if (!bracket && backslashEscape && c == '\\' && i + 1 < n) {
				i += 2;
				continue;
			}
			if (c == quote) {
				if (i + 1 < n && sql.charAt(i + 1) == quote) {
					i += 2;
					continue;
				}
				return i + 1;
			}
			i++;
		}
		return n;
	}

	private static int oldFindDollarQuoteEnd(String sql, int start) {
		int n = sql.length();
		int j = start + 1;
		if (j < n && (Character.isLetter(sql.charAt(j)) || sql.charAt(j) == '_')) {
			j++;
			while (j < n && (Character.isLetterOrDigit(sql.charAt(j)) || sql.charAt(j) == '_')) {
				j++;
			}
		}
		if (j >= n || sql.charAt(j) != '$') {
			return -1;
		}
		String delimiter = sql.substring(start, j + 1);
		int close = sql.indexOf(delimiter, j + 1);
		return close < 0 ? -1 : close + delimiter.length();
	}

	private static int oldFindQQuoteEnd(String sql, int start) {
		int n = sql.length();
		if (start + 2 >= n) {
			return -1;
		}
		char open = sql.charAt(start + 2);
		char close;
		switch (open) {
		case '[':
			close = ']';
			break;
		case '{':
			close = '}';
			break;
		case '(':
			close = ')';
			break;
		case '<':
			close = '>';
			break;
		default:
			close = open;
			break;
		}
		int end = sql.indexOf(close + "'", start + 3);
		return end < 0 ? -1 : end + 2;
	}
}
