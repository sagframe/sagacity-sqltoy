package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 自定义 countSql 注释清理：countSql 不经过 parseSqlToyConfig，挂载到 SqlToyConfig.countSql
 * 前按当前方言 clearMark 一次，避免注释干扰 #[]、命名参数与占位符识别。
 */
public class CustomCountSqlClearTest {

	private static final String COUNT_SQL = "select count(1) from t_order t where 1=1";

	@Test
	public void trailingLineCommentRemoved() {
		String cleaned = SqlConfigParseUtils.clearCountSql(COUNT_SQL.concat(" -- tail comment"), "mysql");
		assertFalse(cleaned.contains("--"), cleaned);
		assertTrue(cleaned.contains("count(1)"), cleaned);
	}

	@Test
	public void blockCommentRemovedButHintPreserved() {
		String cleaned = SqlConfigParseUtils.clearCountSql(
				"select /*+ index(t idx_order) */ count(1) /* 普通注释 */ from t_order t", "mysql");
		assertTrue(cleaned.contains("/*+ index(t idx_order) */"), cleaned);
		assertFalse(cleaned.contains("普通注释"), cleaned);
		assertTrue(cleaned.contains("count(1)"), cleaned);
	}

	@Test
	public void mysqlEscapedLiteralTailCommentRemoved() {
		String cleaned = SqlConfigParseUtils.clearCountSql(
				"select count(1) from t_order t where t.code='it\\'s' -- tail", "mysql");
		assertFalse(cleaned.contains("--"), cleaned);
		assertTrue(cleaned.contains("it\\'s"), cleaned);
	}

	@Test
	public void standardDialectAlsoRemovesTrailingComment() {
		String cleaned = SqlConfigParseUtils.clearCountSql(COUNT_SQL.concat(" -- tail"), "oracle");
		assertFalse(cleaned.contains("--"), cleaned);
		assertTrue(cleaned.contains("count(1)"), cleaned);
	}

	@Test
	public void nullAndBlankPassThrough() {
		assertNull(SqlConfigParseUtils.clearCountSql(null, "mysql"));
		assertEquals("  ", SqlConfigParseUtils.clearCountSql("  ", "mysql"));
	}
}
