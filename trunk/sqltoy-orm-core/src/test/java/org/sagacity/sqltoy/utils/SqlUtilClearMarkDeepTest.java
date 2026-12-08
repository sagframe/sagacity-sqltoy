package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;

/**
 * clearMark(String,boolean)广泛深度回归:
 * 1) 2026-12-08真实缺陷SQL(#[...]段内@loop含':ids[i]'循环下标,旧实现按首个"]"截断动态段,
 *    其后find_in_set闭合引号被误当字符串起点,导致段后全部注释不再剔除)完整回归;
 * 2) 注释形态矩阵(--、块注释、<!-- -->、oracle hint、mysql可执行注释)×位置×换行形态;
 * 3) 字面量保真(单引号/双引号/反引号/方括号/PostgreSQL E''与美元引用/Oracle q-quote)×反斜杠转义开关;
 * 4) #[...]动态段与sqlserver方括号标识符的口径区分、段内注释剔除、段内字面量保真、段内尾部空白剔除;
 * 5) 未闭合降级(不整段吞掉后续sql,其后注释仍剔除)、末尾分号/逗号/空白剔除、幂等;
 * 6) 与旧6.0.8实现差分:缺陷场景旧错新对;无#[]段且无未闭合标记的场景新旧必须完全一致(防回归);
 * 7) 固定种子随机模糊:字面量/注释/动态段token拼接,校验不抛异常、幂等、字面量保真、注释剔除。
 *
 * 注意:clearMark只剔除末尾空白与一个分号/逗号,不剔除头部空白;注释替换为单个空格,
 * 注释前后原有空格保留,故断言中的空格数按"原空格+替换空格"精确计算。
 */
public class SqlUtilClearMarkDeepTest {

	// ==================== 1. 今日真实缺陷SQL ====================

	/** 海运资源(服务商货盘)查询真实sql:含中文行注释、CASE字面量、多个#[]段、@loop段内':ids[i]' */
	private static final String REAL_DEFECT_SQL = """
			SELECT
			                base.*
			            FROM
			              (
			                SELECT DISTINCT
			                    hp.pallet_id,-- 货盘ID
			                    hp.seq_no,-- 序号
			                    hp.channel_id,-- 频道ID
			                    hp.goods_sku_id,-- 货品ID
			                    hp.quantity,-- 数量
			                    hp.shipowner_quantity,-- 船东运量
			                    hp.last_freight_price,-- 最新单价
			                    hp.loading_port_id,-- 起始港ID
			                    hp.loading_port_name,-- 起始港名称
			                    hp.discharge_port_id,-- 卸货港ID
			                    hp.discharge_port_name,-- 卸货港名称
			                    hp.is_urgent,-- 是否加急【Y.是 N.否】
			                    hp.start_time,-- 受载期
			                    hp.start_range,-- 受载浮动天数
			                    hp.arrive_time,-- 到达日期
			                    hp.arrive_range,-- 到达浮动天数
			                    hp.timing_up_time,-- 定时上架时间
			                    hp.up_time,-- 上架时间
			                    hp.remove_time,-- 下架时间
			                    hp.create_time,-- 创建时间
			                    hp.up_status,-- 上下架状态【0-待上架 0.5-上架中 1-已上架  2-人工下架 3-系统下架 9-废弃】
			                    hp.GLOBAL_ID, -- 企业全网ID
								hp.MEMBER_ID, -- 企业会员ID
			                    sku.goods_name goods_sku_name,-- 商品名称
			                    sku.uom_type,-- 计量单位
			                    sku.uom_type uom_type_value,-- 计量单位
			                CASE

			                        WHEN hp.up_status = '0.5'  THEN
			                        'NOT_STARTED'
			                        WHEN hp.up_status = '1' THEN
			                        'PROCESSING'
			                        WHEN hp.up_status IN ( '2', '3' ) THEN
			                        'OVER' ELSE NULL
			                    END pallet_status, -- 货盘状态【NOT_STARTED:未开始、PROCESSING:进行中、OVER:已结束】
			                CASE
							WHEN hp.up_status in ('0.5','1') AND hp.IS_URGENT='Y' THEN
							0 ELSE 1
						    END urgent

			            FROM
			                logistics_pallet hp
			                LEFT JOIN gd_goods_sku sku ON hp.goods_sku_id = sku.goods_sku_id
			            WHERE
			                hp.enabled = 1
			             and hp.up_status not in ('0', '9')
			            #[and sku.GOODS_SKU_ID = :goodsSkuId] -- 搜索条件【商品SKU编号】
			            #[and sku.GOODS_NAME like :goodsName] -- 搜索条件【商品名称】
			            #[and hp.channel_id = :channelId] -- 频道ID
			            #[@if(:palletStatus == 'PROCESSING' || :palletStatus == 'OVER') and hp.UP_TIME > :dateRange]   -- 上架时间(进行中,已结束取,上架时间)
			            #[@if(:palletStatus == 'NOT_STARTED') and hp.TIMING_UP_TIME > :dateRange]   -- TIMING_UP_TIME(未开始取,定时上架时间)
			            #[@if(:allState == 'all') and (hp.TIMING_UP_TIME > :dateRange or hp.UP_TIME > :dateRange )]   -- 未开始和进行中,已结束取的时间字段不一样。用来控制列表资源访问权限天数
			            #[and hp.start_time >= :beginStartTime ] -- 起始受载日期
			            #[and hp.start_time < :endStartTime    ] -- 截止受载日期
			            #[and hp.loading_port_id = :loadingPortId]      -- 起始港ID
			            #[@if(size(:dischargePortIds)>0) and (@loop(:dischargePortIds, " find_in_set(':dischargePortIds[i]', hp.discharge_port_id) ", " or "))]  -- 目的港ID

			              ) base
			               WHERE
			                1 = 1 #[and base.pallet_status = :palletStatus] -- 货盘状态【NOT_STARTED:未开始、PROCESSING:进行中、OVER:已结束】
			                ORDER BY
			                base.UP_STATUS = 1 desc,           -- 上架状态为 已上架(1)倒序
			                base.UP_STATUS =0.5 desc,          -- 上架状态为 上架中(0.5)倒序
			                base.urgent asc,                   -- 按上架状态(0.5,1)和加急(Y)
			                base.UP_TIME DESC,                 -- 上架时间倒序
			                base.timing_up_time desc 		   -- 定时上架时间倒序
			""";

	/** 真实sql中出现过的全部注释文案:剔除后一个都不允许残留 */
	private static final String[] REAL_COMMENT_TEXTS = { "货盘ID", "序号", "频道ID", "货品ID", "数量", "船东运量", "最新单价",
			"起始港ID", "起始港名称", "卸货港ID", "卸货港名称", "是否加急", "受载期", "受载浮动天数", "到达日期", "到达浮动天数", "定时上架时间", "上架时间",
			"下架时间", "创建时间", "上下架状态", "企业全网ID", "企业会员ID", "商品名称", "计量单位", "货盘状态", "搜索条件", "目的港ID", "上架状态为",
			"按上架状态", "定时上架时间倒序", "【", "】" };

	/**
	 * 真实sql中必须原样保留的关键片段:动态段(含@loop循环下标)、CASE字面量、排序字段。
	 * 注意:段内递归剔除会trim段内容尾部空白,故start_time两段末尾原有空格被去除(与探针实测一致)。
	 */
	private static final String[] REAL_KEEP_FRAGMENTS = {
			"#[@if(size(:dischargePortIds)>0) and (@loop(:dischargePortIds, \" find_in_set(':dischargePortIds[i]', hp.discharge_port_id) \", \" or \"))]",
			"#[and sku.GOODS_SKU_ID = :goodsSkuId]", "#[and sku.GOODS_NAME like :goodsName]",
			"#[and hp.channel_id = :channelId]",
			"#[@if(:palletStatus == 'PROCESSING' || :palletStatus == 'OVER') and hp.UP_TIME > :dateRange]",
			"#[@if(:palletStatus == 'NOT_STARTED') and hp.TIMING_UP_TIME > :dateRange]",
			"#[@if(:allState == 'all') and (hp.TIMING_UP_TIME > :dateRange or hp.UP_TIME > :dateRange )]",
			"#[and hp.start_time >= :beginStartTime]", "#[and hp.start_time < :endStartTime]",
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
		// 差分基线:旧6.0.8实现按首个"]"截断#[]段,@loop段内[i]使其提前收尾,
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
		assertEquals("select 1 <!-- unclosed", SqlUtil.clearMark("select 1 <!-- unclosed -- c", false));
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
		String[] literals = { "'a--b'", "'/* x */'", "'<!-- y -->'", "'a''b'", "'--'", "'/*'", "'*/'", "'<!--'",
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
		assertEquals("select \"a/*b*/c\" from t", SqlUtil.clearMark("select \"a/*b*/c\" from t", false));
		assertEquals("select \"a\"\"/*b*/\" from t", SqlUtil.clearMark("select \"a\"\"/*b*/\" from t", false));
		assertEquals("select `a--b` from t", SqlUtil.clearMark("select `a--b` from t -- c", false));
		assertEquals("select `a/*b*/c` from t", SqlUtil.clearMark("select `a/*b*/c` from t", false));
		assertEquals("select `a``/*b*/` from t", SqlUtil.clearMark("select `a``/*b*/` from t", false));
	}

	@Test
	public void bracketIdentifierPreservation() {
		assertEquals("select [a--b] from t", SqlUtil.clearMark("select [a--b] from t -- c", false));
		assertEquals("select [a/*b*/c] from t", SqlUtil.clearMark("select [a/*b*/c] from t", false));
		assertEquals("select [a]]b] from t", SqlUtil.clearMark("select [a]]b] from t", false));
		assertEquals("select [a]]/*b*/] from t", SqlUtil.clearMark("select [a]]/*b*/] from t", false));
		// 方括号标识符内'['是普通字符,首个']'收尾(sqlserver口径)
		assertEquals("select [a[b] from t", SqlUtil.clearMark("select [a[b] from t", false));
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

	@Test
	public void postgresEscapeStringAlwaysBackslash() {
		// E''不受方言开关影响,恒按反斜杠转义
		for (boolean esc : new boolean[] { false, true }) {
			assertEquals("select E'a\\'b /* not comment */' from t",
					SqlUtil.clearMark("select E'a\\'b /* not comment */' from t -- c", esc));
			assertEquals("select e'a--b' from t", SqlUtil.clearMark("select e'a--b' from t -- c", esc));
			assertEquals("select E'/*x*/'", SqlUtil.clearMark("select E'/*x*/' /* c */", esc));
		}
		// 未闭合E''降级:其后注释仍剔除
		assertEquals("select E'abc", SqlUtil.clearMark("select E'abc -- c", false));
		// date'...'类型字面量(尾字符e触发E''路径)常规内容不受影响
		assertEquals("select date'2020-01-01' from t", SqlUtil.clearMark("select date'2020-01-01' from t -- c", false));
	}

	@Test
	public void dollarQuotePreservation() {
		assertEquals("select $$a--b$$ from t", SqlUtil.clearMark("select $$a--b$$ from t -- c", false));
		assertEquals("select $tag$a/*b*/c$tag$ from t", SqlUtil.clearMark("select $tag$a/*b*/c$tag$ from t -- c", false));
		assertEquals("select $tag$it's /* x */$tag$ from t",
				SqlUtil.clearMark("select $tag$it's /* x */$tag$ from t", false));
		// 不同tag嵌套:内层$b$不终结外层$a$
		assertEquals("select $a$ x $b$ y $b$ z $a$ from t",
				SqlUtil.clearMark("select $a$ x $b$ y $b$ z $a$ from t -- c", false));
		assertEquals("select $$$$", SqlUtil.clearMark("select $$$$", false));
		// $1位置参数不是美元引用
		assertEquals("select $1", SqlUtil.clearMark("select $1 -- c", false));
		// 未闭合美元引用降级
		assertEquals("select $tag$abc", SqlUtil.clearMark("select $tag$abc -- c", false));
	}

	@Test
	public void oracleQQuotePreservation() {
		String[] forms = { "q'[a--b]'", "q'{a/*b*/c}'", "q'(a<!--b-->c)'", "q'<a--b>'", "q'!a/*b*/c!'",
				"Q'[it's /* x */]'", "q'[a'b]'" };
		for (String q : forms) {
			String sql = "select " + q + " from t";
			assertEquals(sql, SqlUtil.clearMark(sql, false), "q-quote被破坏:" + q);
			assertEquals(sql, SqlUtil.clearMark(sql + " -- c", false), "q-quote后注释未剔除:" + q);
		}
		// 未闭合q-quote降级
		assertEquals("select q'[abc", SqlUtil.clearMark("select q'[abc -- c", false));
		assertEquals("select q'{abc", SqlUtil.clearMark("select q'{abc -- c", false));
	}

	// ==================== 4. #[...]动态段口径 ====================

	@Test
	public void dynamicSegmentInnerCommentsRemoved() {
		// 段内是宏DSL:块注释/行注释剔除,字面量内标记保留
		assertEquals("select 1 #[and a=1]", SqlUtil.clearMark("select 1 #[and a=1 /* c */]", false));
		assertEquals("select 1 #[and a=1]", SqlUtil.clearMark("select 1 #[and a=1 -- c]", false));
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
		// 段内嵌套#[]:递归剔除各自段内注释(原空格+替换空格+原空格=3空格)
		assertEquals("select 1 #[and a=1   #[and b=2]]",
				SqlUtil.clearMark("select 1 #[and a=1 /* c1 */ #[and b=2 /* c2 */]]", false));
		// 相邻动态段(原空格+替换空格+原空格=3空格)
		assertEquals("select 1 #[and a=1]   #[and b=2]",
				SqlUtil.clearMark("select 1 #[and a=1] /* c */ #[and b=2]", false));
	}

	@Test
	public void dynamicSegmentContentTailTrimmed() {
		// 段内递归复用clearMark,段内容尾部空白/一个分号逗号被trim(今日修复引入的行为,记录以防误改)
		assertEquals("select 1 #[and a=1]", SqlUtil.clearMark("select 1 #[and a=1   ]", false));
		assertEquals("select 1 #[and a=1]", SqlUtil.clearMark("select 1 #[and a=1,]", false));
		assertEquals("select 1 #[and a=1]", SqlUtil.clearMark("select 1 #[and a=1;]", false));
		// 段内容尾部是字面量/括号时不trim
		assertEquals("select 1 #[and name='a ']", SqlUtil.clearMark("select 1 #[and name='a ']", false));
		assertEquals("select 1 #[and (a=1 )]", SqlUtil.clearMark("select 1 #[and (a=1 )]", false));
	}

	@Test
	public void dynamicSegmentUnclosedDegrades() {
		// 未闭合#[]段:不整段吞掉后续sql,其后注释仍剔除
		assertEquals("select 1 #[and a=1", SqlUtil.clearMark("select 1 #[and a=1 -- c", false));
		assertEquals("select 1 #[and name like '%", SqlUtil.clearMark("select 1 #[and name like '% -- c", false));
		// 段内未闭合块注释:保留起始标记
		String cleared = SqlUtil.clearMark("select 1 #[and a=1 /* unclosed]", false);
		assertTrue(cleared.contains("/* unclosed"), cleared);
	}

	@Test
	public void deepNestedSegmentBoundedRecursion() {
		// 递归深度守卫(MAX_DYNAMIC_SEGMENT_DEPTH=64):超深嵌套不得StackOverflowError,
		// 浅层(<64)段内注释正常剔除,超深层(>=64)段内容原文保留(仅终止递归)。
		// 用300层嵌套验证守卫确实生效(远超64),且getSymMarkIndex成对定位在深嵌套下仍正确。
		int levels = 300;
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
		assertNotNull(out, "超深嵌套不得抛异常/StackOverflowError");
		// 超深层原文保留:仍含块注释标记
		assertTrue(out.contains("/* c */"), "超深层段内容应原文保留");
		// 浅层注释被剔除:输出比输入短
		assertTrue(out.length() < sql.length(), "浅层段内注释应被剔除使输出变短");
		// 段结构完整:首尾#[]配对未被破坏
		assertTrue(out.startsWith("select 1 #[and a=1"), "浅层段起始丢失:" + out.substring(0, Math.min(60, out.length())));
		assertTrue(out.endsWith("]"), "段尾丢失");
		// 幂等:二次剔除结构稳定
		assertEquals(out, SqlUtil.clearMark(out, false), "超深嵌套结果须幂等");
	}

	@Test
	public void normalNestedSegmentStillRecurses() {
		// 守卫不影响正常1~2层嵌套:段内注释照常剔除(原空格+替换空格+原空格=3空格)
		assertEquals("select 1 #[and a=1   #[and b=2]]",
				SqlUtil.clearMark("select 1 #[and a=1 /* c1 */ #[and b=2 /* c2 */]]", false));
		assertEquals("select 1 #[and a=1]", SqlUtil.clearMark("select 1 #[and a=1 /* c */]", false));
	}

	@Test
	public void hashWithoutBracketIsPlainChar() {
		// '#'后非'['时按普通字符处理(框架不识别mysql#行注释,维持原口径)
		assertEquals("select 1 # x", SqlUtil.clearMark("select 1 # x", false));
		assertEquals("select '#[not segment]'", SqlUtil.clearMark("select '#[not segment]'", false));
	}

	// ==================== 5. 未闭合降级与边界 ====================

	@Test
	public void unclosedMarksDegradeGracefully() {
		// 未闭合引号:按普通字符继续,其后注释仍剔除(非法sql交数据库报错)
		assertEquals("select 1 'unclosed", SqlUtil.clearMark("select 1 'unclosed -- c", false));
		assertEquals("select 1 \"unclosed", SqlUtil.clearMark("select 1 \"unclosed -- c", false));
		assertEquals("select 1 `unclosed", SqlUtil.clearMark("select 1 `unclosed -- c", false));
		assertEquals("select 1 [unclosed", SqlUtil.clearMark("select 1 [unclosed -- c", false));
		assertEquals("select 1 'unclosed  \nfrom t", SqlUtil.clearMark("select 1 'unclosed -- c\nfrom t", false));
		// 未闭合块注释/html注释:保留起始标记,其后行注释仍剔除
		assertEquals("select 1 /* unclosed", SqlUtil.clearMark("select 1 /* unclosed -- c", false));
		assertEquals("select 1 <!-- unclosed", SqlUtil.clearMark("select 1 <!-- unclosed -- c", false));
		assertEquals("select 1 /* unclosed\nselect 2", SqlUtil.clearMark("select 1 /* unclosed\nselect 2 -- c", false));
		// 双写引号后未闭合:'a''是未闭合字符串(''为转义)
		assertEquals("select 1 'a''", SqlUtil.clearMark("select 1 'a'' -- c", false));
	}

	@Test
	public void closedExactlyAtEof() {
		// 恰好闭合于串尾:不得误判为未闭合
		assertEquals("select 'abc'", SqlUtil.clearMark("select 'abc'", false));
		assertEquals("select \"abc\"", SqlUtil.clearMark("select \"abc\"", false));
		assertEquals("select [abc]", SqlUtil.clearMark("select [abc]", false));
		assertEquals("select 1 #[and a=1]", SqlUtil.clearMark("select 1 #[and a=1]", false));
		assertEquals("select E'abc'", SqlUtil.clearMark("select E'abc'", false));
		assertEquals("select $$abc$$", SqlUtil.clearMark("select $$abc$$", false));
		assertEquals("select q'[abc]'", SqlUtil.clearMark("select q'[abc]'", false));
		// 闭合引号后跟注释:注释剔除
		assertEquals("select 'abc'", SqlUtil.clearMark("select 'abc' -- c", false));
		assertEquals("select [abc]", SqlUtil.clearMark("select [abc] /* c */", false));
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
			"select 'a--b' from t", "select '/* x */' from t", "select \"a/*b*/c\" from t", "select `a--b` from t",
			"select [a]]/*b*/] from t", "select /*+ index(t i) */ 1 from t", "select /*!40101 SET NAMES utf8 */ 1",
			"select E'a\\'b /* x */' from t", "select $tag$a--b$tag$ from t", "select q'[a--b]' from t",
			"select 1 from t where 1=1 #[and t.id=:id] -- c",
			"select 1 from t where 1=1 #[and t.id=:ids[i]] -- c",
			"select 1 #[@if(size(:ids)>0) and (@loop(:ids, \" find_in_set(':ids[i]', t.id) \", \" or \"))] -- c\norder by t.id -- c2",
			"select 1 #[and a=1 /* c */]", "select 1 #[and name='--']", "select 1 #[and name=']'] -- c",
			"select 1 'unclosed -- c", "select 1 /* unclosed -- c", "select 1 <!-- unclosed -- c",
			"select 1 #[and a=1 -- c", "select 1;", "select 1, /* c */", "-- only", "/* only */", "",
			"select date'2020-01-01' from t", "select $1 from t", "select a-b from t", "select 1 - -2",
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
	public void oldNewAgreeWhenNoSegmentAndNoUnclosed() {
		// 防回归:无#[]段且无未闭合标记时,新实现与旧6.0.8必须完全一致
		// (新实现的未闭合降级与#[]成对定位是仅有的两处行为变更)
		String[] safe = { "select 1", "select 1 -- c", "select 1 /* c */", "select 1 <!-- c -->",
				"select 'a--b' from t", "select '/* x */' from t", "select \"a/*b*/c\" from t",
				"select `a--b` from t", "select [a]]/*b*/] from t", "select [a[b] from t",
				"select /*+ index(t i) */ 1 from t -- c", "select /*!40101 SET NAMES utf8 */ 1",
				"select E'a\\'b /* x */' from t -- c", "select e'a--b' from t", "select $tag$a--b$tag$ from t -- c",
				"select $$a--b$$ from t", "select $1 from t -- c", "select q'[a--b]' from t -- c",
				"select q'{a/*b*/c}' from t", "select Q'!a--b!' from t", "select 'a''b' from t -- c",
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

	// ==================== 7. 随机模糊 ====================

	/** 字面量token:内部携带注释标记,剔除后必须原样保留 */
	private static final String[] LITERAL_TOKENS = { "'a--b'", "'/* x */'", "'<!-- y -->'", "'a''b'", "'--'",
			"'/*'", "'*/'", "'中文【注】'", "''", "\"a--b\"", "\"a/*b*/c\"", "\"a\"\"b\"", "`a--b`", "`a/*b*/c`",
			"`a``b`", "[a--b]", "[a/*b*/c]", "[a]]b]", "E'a\\'b /* x */'", "e'a--b'", "$$a--b$$",
			"$tag$a/*b*/c$tag$", "$a$ x $b$ y $b$ z $a$", "q'[a--b]'", "q'{a/*b*/c}'", "q'(a<!--b-->c)'",
			"q'<a--b>'", "q'!a/*b*/c!'", "Q'[it's /* x */]'", "date'2020-01-01'" };

	/**
	 * 动态段token:含循环下标/嵌套括号/段内字面量。
	 * 注意:不含"#[and name=']']"与"#[and name='[']"——段内字符串含未配对"]"或"["时,
	 * getSymMarkIndex(引号不感知)把字符串内括号当真实括号配对:']'使段尾提前收尾,'['使段尾向后
	 * 多找一个"]"而吞掉后续sql,与解析器processNullConditions同口径(新旧实现同此局限)。
	 * 孤立场景(其后无括号)靠未闭合降级/preEnd回退可还原原文,已在dynamicSegmentInnerCommentsRemoved断言;
	 * 模糊中排除以免级联干扰全局字面量保真/注释剔除断言。真实缺陷SQL的':ids[i]'括号配对,不受此局限影响。
	 */
	private static final String[] SEGMENT_TOKENS = { "#[and t.id=:id]", "#[and t.id=:ids[i]]",
			"#[and t.a=:m[k][j]]", "#[@if(:a[0]>0) and t.b=:b]",
			"#[@if(size(:ids)>0) and (@loop(:ids, \" find_in_set(':ids[i]', t.id) \", \" or \"))]",
			"#[and name='--']", "#[and name='/*x*/']",
			"#[and a=1 /* c */]", "#[and a=1 -- c\nand b=2]", "#[and a=1 #[and b=2 /* c2 */]]" };

	private static final String[] PLAIN_TOKENS = { "select", "a", "b", "t.c", "1", "0.5", ":param", "?", "from",
			"t", "where", "1=1", "and", "or", "(", ")", ">=", "<=", "||", "desc", "asc", "$1", "a-b", "-2" };

	/** 注释token:payload互不相同,便于精确断言剔除/保留 */
	private static final String[] BLOCK_COMMENTS = { "/*BLOCK_CMT*/", "/* multi\nline BLOCK_CMT */" };
	private static final String[] HTML_COMMENTS = { "<!--HTML_CMT-->", "<!-- multi\nline HTML_CMT -->" };
	private static final String[] KEEP_COMMENTS = { "/*+ HINT_KEEP */", "/*!40101 EXEC_KEEP */" };

	@Test
	public void fuzzLiteralAndCommentPreservation() {
		Random rnd = new Random(20261208L);
		for (int round = 0; round < 3000; round++) {
			StringBuilder sql = new StringBuilder();
			List<String> literals = new ArrayList<>();
			List<String> keeps = new ArrayList<>();
			int tokens = 3 + rnd.nextInt(12);
			for (int k = 0; k < tokens; k++) {
				if (k > 0) {
					sql.append(' ');
				}
				int kind = rnd.nextInt(10);
				if (kind < 3) {
					String lit = LITERAL_TOKENS[rnd.nextInt(LITERAL_TOKENS.length)];
					literals.add(lit);
					sql.append(lit);
				} else if (kind < 5) {
					sql.append(SEGMENT_TOKENS[rnd.nextInt(SEGMENT_TOKENS.length)]);
				} else if (kind < 7) {
					sql.append("--LINE_CMT").append(rnd.nextInt(100)).append('\n');
				} else if (kind < 8) {
					sql.append(BLOCK_COMMENTS[rnd.nextInt(BLOCK_COMMENTS.length)]);
				} else if (kind < 9) {
					sql.append(HTML_COMMENTS[rnd.nextInt(HTML_COMMENTS.length)]);
				} else if (kind == 9) {
					String keep = KEEP_COMMENTS[rnd.nextInt(KEEP_COMMENTS.length)];
					keeps.add(keep);
					sql.append(keep);
				} else {
					sql.append(PLAIN_TOKENS[rnd.nextInt(PLAIN_TOKENS.length)]);
				}
			}
			// 末尾追加普通token:保证输出不以;/,/空白结尾,幂等断言不受单次tail-trim口径干扰
			sql.append(" 1");
			String input = sql.toString();
			for (boolean esc : new boolean[] { false, true }) {
				String out = SqlUtil.clearMark(input, esc);
				assertEquals(out, SqlUtil.clearMark(out, esc), "模糊不幂等 esc=" + esc + " in=" + input);
				for (String lit : literals) {
					assertTrue(out.contains(lit), "模糊字面量丢失 esc=" + esc + " lit=" + lit + " in=" + input);
				}
				for (String keep : keeps) {
					assertTrue(out.contains(keep), "模糊hint/可执行注释丢失 esc=" + esc + " keep=" + keep + " in=" + input);
				}
				assertFalse(out.contains("BLOCK_CMT"), "模糊块注释残留 esc=" + esc + " in=" + input);
				assertFalse(out.contains("HTML_CMT"), "模糊html注释残留 esc=" + esc + " in=" + input);
				assertFalse(out.contains("LINE_CMT"), "模糊行注释残留 esc=" + esc + " in=" + input);
			}
		}
	}

	@Test
	public void fuzzRandomCharSoupNeverThrowsAndIdempotent() {
		// 完全随机字符汤(含未闭合/非法形态):只要求不抛异常、幂等、不无限循环
		char[] alphabet = "select'\"`[]#$/*-<!>\\;,\n\r\t abcEeQq0123456789".toCharArray();
		Random rnd = new Random(60812L);
		for (int round = 0; round < 5000; round++) {
			int len = rnd.nextInt(80);
			StringBuilder sb = new StringBuilder(len);
			for (int k = 0; k < len; k++) {
				sb.append(alphabet[rnd.nextInt(alphabet.length)]);
			}
			// 末尾追加换行+1:换行终止行注释,保证1不被吞掉且输出不以;/,/空白结尾,
			// 规避单次tail-trim口径(删;后其前空白不再二次trim)导致的非幂等
			sb.append("\n1");
			String input = sb.toString();
			for (boolean esc : new boolean[] { false, true }) {
				String out = SqlUtil.clearMark(input, esc);
				assertEquals(out, SqlUtil.clearMark(out, esc), "字符汤不幂等 esc=" + esc + " in=" + input);
			}
		}
	}

	// ==================== 旧6.0.8实现副本(差分基线,勿改) ====================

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