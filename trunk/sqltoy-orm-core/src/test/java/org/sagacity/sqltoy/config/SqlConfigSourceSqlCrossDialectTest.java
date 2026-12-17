package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;

/** sourceSql 必须保留 @virtualTable 宏，跨方言重解析时按目标方言重新展开。 */
public class SqlConfigSourceSqlCrossDialectTest {

	private static SqlToyConfig parse(String sql, String dialect) {
		return SqlConfigParseUtils.parseSqlToyConfig(sql, dialect, SqlType.search);
	}

	@Test
	public void sourceSqlKeepsVirtualTableMacroForCrossDialectAdaptation() {
		String sql = "select 1 v from @virtualTable() where 1=1";
		SqlToyConfig pg = parse(sql, "postgresql");
		assertTrue(pg.getSourceSql().contains("@virtualTable"), "sourceSql应保留虚表宏: " + pg.getSourceSql());
		assertFalse(pg.getSql("postgresql").contains("from dual"));
		assertTrue(pg.getSql("oracle").contains("from dual"), "postgresql源码切oracle应展开from dual");
		SqlToyConfig oracle = parse(sql, "oracle");
		assertFalse(oracle.getSql("postgresql").contains("from dual"),
				"oracle源码切postgresql不应残留from dual: " + oracle.getSql("postgresql"));
		assertFalse(oracle.getSql("postgresql").contains("@virtualTable"));
	}

	@Test
	public void sourceSqlKeepsVirtualTableMacroForUnionBranch() {
		String sql = "select '0' id @virtualTable() union select id from t";
		SqlToyConfig oracle = parse(sql, "oracle");
		String pg = oracle.getSql("postgresql");
		assertTrue(pg.contains("select '0' id") && pg.contains("union select id from t"), pg);
		assertFalse(pg.contains("from dual"), pg);
	}

	@Test
	public void countSqlExpandsVirtualTableByTargetDialect() {
		String sql = "select 1 @virtualTable()";
		String oracle = SqlConfigParseUtils.parseCountSql(sql, "oracle");
		assertTrue(oracle.contains("from dual"), oracle);
		assertFalse(oracle.contains("@virtualTable"));
		String pg = SqlConfigParseUtils.parseCountSql(sql, "postgresql");
		assertFalse(pg.contains("from dual"), pg);
		assertFalse(pg.contains("@virtualTable"));
	}
}
