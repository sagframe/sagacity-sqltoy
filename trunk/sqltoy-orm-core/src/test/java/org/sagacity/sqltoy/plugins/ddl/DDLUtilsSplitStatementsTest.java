package org.sagacity.sqltoy.plugins.ddl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.model.IndexModel;
import org.sagacity.sqltoy.config.model.PartitionMeta;
import org.sagacity.sqltoy.model.ColumnMeta;
import org.sagacity.sqltoy.model.TableMeta;
import org.sagacity.sqltoy.plugins.ddl.impl.OracleDDLGenerator;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.ReservedWordsUtil;

/**
 * update 2026-12-05 建表DDL按顶层分号拆分的边界:字符串字面量、引号标识符、行/块注释内部的分号不是语句边界。
 * Oracle 26ai 起一次调用不再接受多条语句(ORA-03405),autoDDL 在服务器拒绝时依赖本拆分逐条执行
 */
public class DDLUtilsSplitStatementsTest {

	@AfterEach
	public void clearReservedWords() {
		ReservedWordsUtil.remove("order");
	}

	@Test
	public void semicolonsInsideLiteralsIdentifiersAndCommentsAreNotBoundaries() {
		// 字面量内的分号、''转义,以及作为字面量内容的 -- 与块注释符号
		assertEquals(Arrays.asList("comment on column t.a is 'x;y it''s -- no /* no'", "create index i on t (a)"),
				DDLUtils.splitTopLevelStatements(
						"comment on column t.a is 'x;y it''s -- no /* no';\r\ncreate index i on t (a)"));
		// 引号标识符内的分号
		assertEquals(Arrays.asList("create table t (\"a;b\" int)", "comment on table t is 'p;q'"),
				DDLUtils.splitTopLevelStatements("create table t (\"a;b\" int);\r\ncomment on table t is 'p;q'"));
		// 块注释内的分号与引号(分区缺值时的占位注释属此类)
		assertEquals(Arrays.asList("create table t (id int /* a;b it's */,\r\n  v int)", "create index i on t (id)"),
				DDLUtils.splitTopLevelStatements(
						"create table t (id int /* a;b it's */,\r\n  v int);\r\ncreate index i on t (id)"));
		// 行注释内的分号与引号
		assertEquals(Arrays.asList("create table t (id int -- a;b it's\r\n)", "create index i on t (id)"),
				DDLUtils.splitTopLevelStatements("create table t (id int -- a;b it's\r\n);\r\ncreate index i on t (id)"));
	}

	@Test
	public void emptyStatementsAreSkippedAndTrailingSemicolonIgnored() {
		assertEquals(Arrays.asList("a", "b"), DDLUtils.splitTopLevelStatements("a;;\r\n  ;b;"));
		assertEquals(Arrays.asList("select 1 from dual"), DDLUtils.splitTopLevelStatements("select 1 from dual"));
		assertTrue(DDLUtils.splitTopLevelStatements(null).isEmpty());
		assertTrue(DDLUtils.splitTopLevelStatements("  ;\r\n ").isEmpty());
		// 未闭合的字面量:余下整体视为一条
		assertEquals(Arrays.asList("a 'x;y"), DDLUtils.splitTopLevelStatements("a 'x;y"));
	}

	/**
	 * 真实生成器输出:注释含分号与转义引号、默认值含分号、保留字列、分区子句、索引——各语句独立成条且内容原样
	 */
	@Test
	public void oracleGeneratorOutputSplitsIntoSingleStatements() {
		ReservedWordsUtil.put("order");
		TableMeta table = new TableMeta();
		table.setTableName("split_probe");
		// 注释为 wrapTableMeta 的产出形态(' 已转义成 '')
		table.setRemarks("it''s a;b -- not a comment /* neither is this */");
		List<ColumnMeta> columns = new ArrayList<>();
		ColumnMeta id = new ColumnMeta();
		id.setColName("id");
		id.setDataType(java.sql.Types.BIGINT);
		id.setPK(true);
		id.setNullable(false);
		id.setComments("pk;id''s");
		ColumnMeta order = new ColumnMeta();
		order.setColName(ReservedWordsUtil.convertWord("order", DBType.ORACLE));
		order.setDataType(java.sql.Types.VARCHAR);
		order.setColumnSize(30);
		order.setNullable(true);
		order.setComments("order;col''x");
		ColumnMeta memo = new ColumnMeta();
		memo.setColName("memo");
		memo.setDataType(java.sql.Types.VARCHAR);
		memo.setColumnSize(50);
		memo.setNullable(true);
		memo.setDefaultValue("a;b");
		columns.add(id);
		columns.add(order);
		columns.add(memo);
		table.setColumns(columns);
		List<IndexModel> indexes = new ArrayList<>();
		indexes.add(new IndexModel("idx_split_probe", false, new String[] { "order", "memo" }, null));
		table.setIndexes(indexes);
		PartitionMeta partition = new PartitionMeta("RANGE", new String[] { "id" }, null);
		partition.setPartitionNames(new String[] { "p0", "p1" });
		partition.setPartitionValues(new String[] { "100", "MAXVALUE" });
		table.setPartitionMeta(partition);

		String ddl = new OracleDDLGenerator().createTableSql(table, null, null, DBType.ORACLE);
		List<String> statements = DDLUtils.splitTopLevelStatements(ddl);
		// 建表、表注释、两个列注释、索引各成一条
		assertEquals(5, statements.size(), () -> String.join("\n----\n", statements));
		assertTrue(statements.get(0).startsWith("CREATE TABLE split_probe"), statements.get(0));
		assertTrue(statements.get(0).contains("DEFAULT 'a;b'"), statements.get(0));
		assertTrue(statements.get(0).contains("PARTITION BY RANGE (id)"), statements.get(0));
		assertEquals("COMMENT ON TABLE split_probe IS 'it''s a;b -- not a comment /* neither is this */'",
				statements.get(1));
		assertEquals("COMMENT ON COLUMN split_probe.id IS 'pk;id''s'", statements.get(2));
		assertEquals("COMMENT ON COLUMN split_probe.\"order\" IS 'order;col''x'", statements.get(3));
		assertEquals("CREATE INDEX idx_split_probe ON split_probe (\"order\",memo)", statements.get(4));
		// 各条已去首尾空白,不含语句分隔分号(逐条执行时尾分号即 ORA-00911)
		for (String statement : statements) {
			assertEquals(statement.trim(), statement);
			assertFalse(statement.startsWith(";") || statement.endsWith(";"), statement);
		}
	}

	/**
	 * 自定义生成器可能产出触发器等PL/SQL块:块内分号不是语句边界,该语句及其后文本整体作为一条(退回整串发送的原有行为)
	 */
	@Test
	public void plSqlBlockAndRemainderAreKeptAsOnePiece() {
		String ddl = "create table t (id int);\r\nCREATE OR REPLACE TRIGGER trg_t BEFORE INSERT ON t FOR EACH ROW\r\n"
				+ "BEGIN\r\n  :new.id := 1;\r\nEND;\r\ncreate index i on t (id)";
		assertEquals(Arrays.asList("create table t (id int)",
				"CREATE OR REPLACE TRIGGER trg_t BEFORE INSERT ON t FOR EACH ROW\r\nBEGIN\r\n  :new.id := 1;\r\n"
						+ "END;\r\ncreate index i on t (id)"),
				DDLUtils.splitTopLevelStatements(ddl));
		// 整体即PL/SQL块;匿名块;关键字小写
		assertEquals(Arrays.asList("declare v int; begin null; end;"),
				DDLUtils.splitTopLevelStatements("declare v int; begin null; end;"));
		assertEquals(Arrays.asList("create table t (id int)", "begin null; end;"),
				DDLUtils.splitTopLevelStatements("create table t (id int);\nbegin null; end;"));
		// 其后的普通语句照常拆分
		assertEquals(Arrays.asList("create table t (id int)", "comment on table t is 'x'"),
				DDLUtils.splitTopLevelStatements("create table t (id int);\ncomment on table t is 'x'"));
	}
}
