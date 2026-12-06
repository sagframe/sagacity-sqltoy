package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.plugins.formater.SqlFormater;
import org.sagacity.sqltoy.plugins.formater.impl.DefaultSqlFormater;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * 执行报告 debug sql 真实出口:renderPlainSql(拟合参数+格式化) 再 highlightSql(按需 ANSI),
 * 与 SqlExecuteStat 渲染循环同口径;plainSql 供 OverTimeSql 等结构化模型,恒不含 ANSI
 */
public class SqlExecuteStatRenderDebugSqlTest {

	@AfterEach
	public void reset() {
		SqlExecuteStat.setSqlFormater(null);
		SqlExecuteStat.setSqlHighlight(false);
		SqlExecuteStat.setSqlHighlighter(null);
	}

	@Test
	public void formaterAppliedForBatchStyleSql() {
		SqlExecuteStat.setSqlFormater(new SqlFormater() {
			@Override
			public String format(String sql, String dialect) {
				return "FORMATTED:" + sql;
			}
		});
		String out = SqlExecuteStat
				.highlightSql(SqlExecuteStat.renderPlainSql("insert into t(a) values (?)", new Object[] { 1 }, DBType.H2, "h2"), "h2");
		assertEquals("FORMATTED:insert into t(a) values (1)", out);
	}

	@Test
	public void highlightAppliedWhenEnabled() {
		assumeTrue(System.getenv("NO_COLOR") == null, "NO_COLOR set, skip ANSI assertions");
		SqlExecuteStat.setSqlHighlight(true);
		String out = SqlExecuteStat.highlightSql(SqlExecuteStat.renderPlainSql("select 1 from dual", null, DBType.ORACLE, "oracle"), "oracle");
		assertTrue(out.contains("\u001B[36m"), "ANSI keyword color present");
		assertTrue(out.contains("\u001B[0m"), "ANSI reset present");
	}

	@Test
	public void highlightSkippedWhenDisabled() {
		SqlExecuteStat.setSqlHighlight(false);
		String out = SqlExecuteStat.highlightSql(SqlExecuteStat.renderPlainSql("select 1 from dual", null, DBType.ORACLE, "oracle"), "oracle");
		assertFalse(out.contains("\u001B["), "no ANSI when highlight off");
		assertEquals("select 1 from dual", out);
	}

	@Test
	public void formatThenHighlightOrder() {
		assumeTrue(System.getenv("NO_COLOR") == null, "NO_COLOR set, skip ANSI assertions");
		SqlExecuteStat.setSqlFormater(new SqlFormater() {
			@Override
			public String format(String sql, String dialect) {
				return "SELECT x FROM t";
			}
		});
		SqlExecuteStat.setSqlHighlight(true);
		String out = SqlExecuteStat.highlightSql(SqlExecuteStat.renderPlainSql("raw", null, DBType.MYSQL, "mysql"), "mysql");
		assertTrue(out.startsWith("\u001B[36mSELECT\u001B[0m"), "format result then highlight");
		assertTrue(out.contains("\u001B[36mFROM\u001B[0m"));
	}

	@Test
	public void formaterFailureFallsBack() {
		SqlExecuteStat.setSqlFormater(new SqlFormater() {
			@Override
			public String format(String sql, String dialect) {
				throw new IllegalStateException("boom");
			}
		});
		String out = SqlExecuteStat.highlightSql(SqlExecuteStat.renderPlainSql("select 1", null, DBType.H2, "h2"), "h2");
		assertEquals("select 1", out);
	}

	@Test
	public void formaterLinkageErrorFallsBack() {
		SqlExecuteStat.setSqlFormater(new SqlFormater() {
			@Override
			public String format(String sql, String dialect) {
				throw new NoClassDefFoundError("com/alibaba/druid/sql/SQLUtils");
			}
		});
		String out = SqlExecuteStat.renderPlainSql("select 1", null, DBType.H2, "h2");
		assertEquals("select 1", out);
	}

	@Test
	public void defaultFormaterFormatsWithDruid() {
		String out = new DefaultSqlFormater().format("select a,b from t where x=1", "mysql");
		assertTrue(out.contains("\n"), "druid formatter should produce multiline SQL: " + out);
	}

	@Test
	public void plainRenderStaysAnsiFreeEvenWhenHighlightEnabled() {
		SqlExecuteStat.setSqlHighlight(true);
		String out = SqlExecuteStat.renderPlainSql("select 1 from dual", null, DBType.ORACLE, "oracle");
		assertEquals("select 1 from dual", out);
		assertFalse(out.contains("\u001B["), "plain sql must not carry ANSI codes");
	}
}
