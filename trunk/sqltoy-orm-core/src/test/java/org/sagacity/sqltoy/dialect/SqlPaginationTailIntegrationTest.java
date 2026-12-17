package org.sagacity.sqltoy.dialect;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.dao.impl.DefaultLazyDaoImpl;
import org.sagacity.sqltoy.dialect.utils.DialectUtils;
import org.sagacity.sqltoy.integration.impl.SimpleConnectionFactory;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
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

	/**
	 * 边界对照:经过 clearMark/parseSqlToyConfig 的 SQL 注释已被剔除(含 mysql \' 字面量场景,
	 * 未闭合引号会降级为普通字符后继续剔注释);只有旁路 {@code new SqlToyConfig(id, rawSql)}
	 * 未走 clearMark 时注释才会保留,此时才需要 sqlTailSeparator 兜底。
	 */
	@Test
	public void clearMarkRemovesTailCommentSoRawBypassOnly() {
		String sql = "select * from t where c='it\\'s' -- tail comment";
		assertFalse(SqlUtil.clearMark(sql).contains("--"), "clearMark 必须剔除行注释");
		assertFalse(SqlConfigParseUtils.parseSqlToyConfig(sql, null, SqlType.search).getSql().contains("--"),
				"parseSqlToyConfig 必须剔除行注释");
		assertTrue(new SqlToyConfig("raw", sql).getSql(null).contains("--"),
				"旁路 raw SQL 未经 clearMark,注释保留,才是兜底场景");
	}

	/**
	 * 回归:mysql 反斜杠转义("it\'s")会让标准引号语义下的奇偶错位,末尾--被误判为字面量内容;
	 * 保守兜底须补换行,否则markOriginalSql结束标记与分页子句被注释吞掉。
	 * 仅针对未经 clearMark 的旁路 raw SQL(见 clearMarkRemovesTailCommentSoRawBypassOnly)。
	 */
	@Test
	public void mysqlEscapedLiteralTailCommentKeepsLimit() {
		String sql = "select * from t where c='it\\'s' -- tail comment";
		assertEquals("\n", SqlUtil.sqlTailSeparator(sql));
		String marked = SqlUtilsExt.markOriginalSql(sql);
		assertTrue(marked.contains("-- tail comment\n"), "结束标记须进入新行: " + marked);
		String paged = marked + SqlUtil.sqlTailSeparator(marked) + "limit ? offset ?";
		assertTrue(paged.trim().endsWith("limit ? offset ?"), "分页子句须独立生效: " + paged);
	}

	/**
	 * 回归:PG dollar-quote 内偶数个单引号与 Oracle q-quote 同样会误导标准引号状态,
	 * 末尾--须走保守兜底补换行。
	 */
	@Test
	public void otherDialectLiteralsTailCommentStillSeparated() {
		assertEquals("\n", SqlUtil.sqlTailSeparator("select $$it''s$$ -- tail"));
		assertEquals("\n", SqlUtil.sqlTailSeparator("select q'[it's]' -- tail"));
	}

	/** 未闭合块注释本身是非法sql:保持原样交给数据库报错,不能被静默改写成有效分页 */
	@Test
	public void unclosedBlockCommentIsNotSilentlyFixed() {
		String sql = "select 1 /* unclosed";
		assertEquals(" ", SqlUtil.sqlTailSeparator(sql), "非法sql不注入闭合标记: " + sql);
	}
	@Test
	public void dynamicOrderCommaChangesPaginationOnlyWhenSegmentIsIncluded() {
		String sql = "select id from (select 1 as id, 0 as is_urgent, 30 as create_time "
				+ "union all select 2, 1, 10 union all select 3, 1, 20) as base "
				+ "order by #[@blank(:palletStatus) base.is_urgent desc,] base.create_time desc";
		DefaultLazyDaoImpl dao = newH2Dao();
		QueryResult present = dao.findPageByQuery(new Page<>(1, 1),
				new QueryExecutor(sql, new String[] { "palletStatus" }, new Object[] { "OPEN" }).resultType(Integer.class));
		assertEquals(3L, present.getRecordCount());
		assertEquals(Arrays.asList(3), present.getRows());
		QueryResult missing = dao.findPageByQuery(new Page<>(1, 1),
				new QueryExecutor(sql, new String[] { "palletStatus" }, new Object[] { null }).resultType(Integer.class));
		assertEquals(3L, missing.getRecordCount());
		assertEquals(Arrays.asList(1), missing.getRows());
	}

	@Test
	public void quotedLoopParameterAndTailCommentKeepPageOffset() {
		String sql = "select base.id from (select 1 as id union all select 2 union all select 3) as base where 1=1 "
				+ "#[@if(size(:ids)>0) and (@loop(:ids, \" cast(':ids[i]' as integer)=base.id \", \" or \"))] "
				+ "order by base.id -- 目的港ID";
		QueryExecutor query = new QueryExecutor(sql, new String[] { "ids" }, new Object[] { new Integer[] { 1, 3 } })
				.resultType(Integer.class);
		QueryResult page = newH2Dao().findPageByQuery(new Page<>(1, 2), query);
		assertEquals(2L, page.getRecordCount());
		assertEquals(Arrays.asList(3), page.getRows());
	}

	private static DefaultLazyDaoImpl newH2Dao() {
		JdbcDataSource dataSource = new JdbcDataSource();
		dataSource.setURL("jdbc:h2:mem:sqlCommentPage");
		dataSource.setUser("sa");
		SqlToyContext context = new SqlToyContext();
		context.setDialect("h2");
		context.setConnectionFactory(new SimpleConnectionFactory());
		DefaultLazyDaoImpl dao = new DefaultLazyDaoImpl();
		dao.setSqlToyContext(context);
		dao.setDataSource(dataSource);
		return dao;
	}
}
