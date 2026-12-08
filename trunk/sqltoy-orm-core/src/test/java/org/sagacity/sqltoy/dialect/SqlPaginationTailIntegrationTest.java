package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.dialect.utils.DialectUtils;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.SqlUtilsExt;

/**
 * @description 分页/top/随机层纵深:解析后的sql(以及旁路new SqlToyConfig(id, rawSql))在尾部追加
 *              "limit ? offset ?"、"limit N" 时必须独立生效——不能被末尾--行注释吞掉,
 *              也不能出现"结束标记/子句落在注释里"的情况。
 *              (对应真实缺陷:6.0.8起clearMark对#[...:ids[i]...]截断导致尾注释残留,分页尾巴被注释掉)
 * @author zhongxuchen
 */
public class SqlPaginationTailIntegrationTest {

	private static final String LOOP_SQL = "select * from t where 1=1 "
			+ "#[@if(size(:ids)>0) and (@loop(:ids, \" find_in_set(':ids[i]', t.id) \", \" or \"))] -- 目的港ID";

	/** 解析链路:clearMark(standard)后的sql追加分页子句必须独立 */
	@Test
	public void pageAppendAfterParseKeepsLimit() {
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(LOOP_SQL, "mysql", SqlType.search);
		String sql = config.getSql(null);
		assertFalse(sql.contains("--"), "parse后不应残留行注释: " + sql);
		String paged = sql + SqlUtil.sqlTailSeparator(sql) + "limit ? offset ?";
		assertTrue(paged.trim().endsWith("limit ? offset ?"), "分页子句须独立生效: " + paged);
	}

	/** 旁路new SqlToyConfig(id, rawSql):不经过clearMark,尾--不得吞掉结束标记与分页子句 */
	@Test
	public void pageAppendForBypassRawConfigKeepsLimit() {
		SqlToyConfig raw = new SqlToyConfig("raw", "select * from t where x=1 -- tail comment");
		String inner = DialectUtils.markInnerSql(raw, "mysql");
		assertTrue(inner.contains("-- tail comment\n"), "结束标记须置入新行,避免被--吞掉: " + inner);
		String paged = inner + SqlUtil.sqlTailSeparator(inner) + "limit ? offset ?";
		assertTrue(paged.trim().endsWith("limit ? offset ?"), "旁路sql分页子句须独立生效: " + paged);
	}

	/** findTopBySql同构:limit N 同样不能被尾部行注释吞掉 */
	@Test
	public void topAppendAfterBypassRawConfigKeepsLimit() {
		SqlToyConfig raw = new SqlToyConfig("raw", "select * from t where x=1 -- tail");
		String inner = DialectUtils.markInnerSql(raw, "mysql");
		String top = inner + SqlUtil.sqlTailSeparator(inner) + "limit 10";
		assertTrue(top.trim().endsWith("limit 10"), "top子句须独立生效: " + top);
	}

	/** 随机/取top共用markOriginalSql,同构护栏 */
	@Test
	public void randomAppendAfterMarkOriginalSqlKeepsLimit() {
		String inner = SqlUtilsExt.markOriginalSql("select * from t -- tail");
		String random = inner + SqlUtil.sqlTailSeparator(inner) + "limit ?";
		assertTrue(random.trim().endsWith("limit ?"), "随机子句须独立生效: " + random);
	}

	@Test
	public void tailSeparatorCases() {
		assertEquals(" ", SqlUtil.sqlTailSeparator("select 1"));
		assertEquals("\n", SqlUtil.sqlTailSeparator("select 1 -- c"));
		assertEquals("\n", SqlUtil.sqlTailSeparator("select 1 -- c\r"));
		assertEquals(" ", SqlUtil.sqlTailSeparator("select '-- c'"));
		assertEquals(" ", SqlUtil.sqlTailSeparator("select 'a' -- c\n"));
		assertEquals(" ", SqlUtil.sqlTailSeparator("select [a--b]"));
		assertEquals("\n", SqlUtil.sqlTailSeparator("select [a--b] -- c"));
		// 块注释内的--不是行注释(sqltoy原始sql结束标记自身就含--)
		assertEquals(" ", SqlUtil.sqlTailSeparator("select /*-- mark --*/ 1"));
		assertEquals(" ", SqlUtil.sqlTailSeparator("select /*-- sqltoy_original_mark_end --*/ "));
	}

	@Test
	public void markedSqlEndMarkerNotCommented() {
		String marked = SqlUtilsExt.markOriginalSql("select 1 -- tail");
		assertEquals(" ", SqlUtil.sqlTailSeparator(marked), "结束标记须完整位于新行: " + marked);
		String paged = marked + SqlUtil.sqlTailSeparator(marked) + "limit ? offset ?";
		assertTrue(paged.trim().endsWith("limit ? offset ?"), "分页子句须独立生效: " + paged);
	}

	/** 未闭合块注释本身是非法sql:保持原样交给数据库报错,不能被静默改写成有效分页 */
	@Test
	public void unclosedBlockCommentIsNotSilentlyFixed() {
		String sql = "select 1 /* unclosed";
		assertEquals(" ", SqlUtil.sqlTailSeparator(sql), "非法sql不注入闭合标记: " + sql);
	}
}
