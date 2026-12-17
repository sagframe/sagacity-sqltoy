package org.sagacity.sqltoy.plugins.ddl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.model.IndexModel;
import org.sagacity.sqltoy.config.model.MppTableMeta;
import org.sagacity.sqltoy.config.model.PartitionMeta;
import org.sagacity.sqltoy.model.ColumnMeta;
import org.sagacity.sqltoy.model.TableMeta;
import org.sagacity.sqltoy.plugins.ddl.impl.DorisDDLGenerator;
import org.sagacity.sqltoy.plugins.ddl.impl.H2DDLGenerator;
import org.sagacity.sqltoy.plugins.ddl.impl.OracleDDLGenerator;
import org.sagacity.sqltoy.plugins.ddl.impl.SqlServerDDLGenerator;
import org.sagacity.sqltoy.plugins.ddl.impl.StarRocksDDLGenerator;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.ReservedWordsUtil;

/**
 * update 2026-12-05 保留字列 autoDDL 一致性:列定义、主键、索引列、外键列、分区键、大小写折叠与比较须与 DML 同口径。
 * 覆盖 index 列加引号、foldColumnName 引号串不折叠、unquoteIdentifier 去引号比较;
 * 补:主键输出面不折叠引号内大小写、Doris/SR 保留字键列前置、SQLServer 扩展属性列名不带引用符、分区函数名不含引用符
 * (后四项均经真库实证:oracle ORA-00904/pg column named in key does not exist/doris Key columns should be a ordered
 * prefix/sqlserver Object is invalid 与 Incorrect syntax near)
 */
public class ReservedWordDdlConsistencyTest {

	@AfterEach
	public void clearReservedWords() {
		ReservedWordsUtil.remove("remark");
		ReservedWordsUtil.remove("comment");
		ReservedWordsUtil.remove("order");
	}

	/**
	 * 构造与 DDLUtils.wrapTableMeta 同口径的列(colName=ReservedWordsUtil.convertWord 后的方言引号形态)
	 */
	private static ColumnMeta column(String rawName, int dbType, boolean pk) {
		ColumnMeta column = new ColumnMeta();
		column.setColName(ReservedWordsUtil.convertWord(rawName, dbType));
		column.setDataType(pk ? java.sql.Types.BIGINT : java.sql.Types.INTEGER);
		column.setPK(pk);
		column.setNullable(!pk);
		return column;
	}

	private static TableMeta table(int dbType, String first, String second, String pkName) {
		TableMeta table = new TableMeta();
		table.setTableName("rw_probe");
		List<ColumnMeta> columns = new ArrayList<ColumnMeta>();
		columns.add(column(first, dbType, first.equals(pkName)));
		columns.add(column(second, dbType, second.equals(pkName)));
		table.setColumns(columns);
		return table;
	}

	@Test
	public void foldColumnNamePreservesQuotedAndFoldsPlain() {
		// 引号标识符(保留字)不折叠
		assertEquals("\"remark\"", DDLUtils.foldColumnName("\"remark\"", "upper"));
		assertEquals("`remark`", DDLUtils.foldColumnName("`remark`", "upper"));
		assertEquals("[remark]", DDLUtils.foldColumnName("[remark]", "lower"));
		// 普通列名按策略折叠(纯通用行为)
		assertEquals("USER_NAME", DDLUtils.foldColumnName("user_name", "upper"));
		assertEquals("user_name", DDLUtils.foldColumnName("USER_NAME", "lower"));
		// 未闭合引号不算引号标识符,按普通串折叠
		assertEquals("\"REMARK", DDLUtils.foldColumnName("\"remark", "upper"));
	}

	@Test
	public void unquoteIdentifierStripsPairedQuotesOnly() {
		assertEquals("remark", DDLUtils.unquoteIdentifier("\"remark\""));
		assertEquals("remark", DDLUtils.unquoteIdentifier("`remark`"));
		assertEquals("remark", DDLUtils.unquoteIdentifier("[remark]"));
		assertEquals("remark", DDLUtils.unquoteIdentifier("remark"));
		// 非配对不剥离
		assertEquals("\"remark", DDLUtils.unquoteIdentifier("\"remark"));
	}

	@Test
	public void indexColumnQuotedConsistentlyWithColumnDefinition() {
		ReservedWordsUtil.put("remark");
		TableMeta table = table(DBType.ORACLE, "id", "remark", "id");
		List<IndexModel> indexes = new ArrayList<IndexModel>();
		indexes.add(new IndexModel("idx_rw_remark", false, new String[] { "remark" }, null));
		table.setIndexes(indexes);

		String ddl = new OracleDDLGenerator().createTableSql(table, null, null, DBType.ORACLE);
		// 列定义与索引列都应是双引号小写(与 DML 一致);索引语句单独断言,避免仅列定义加引号也能通过
		assertTrue(ddl.contains("\"remark\" INTEGER"), "列定义应按方言加引号: " + ddl);
		assertTrue(ddl.contains("CREATE INDEX idx_rw_remark ON rw_probe (\"remark\")"), "索引列应按方言加引号: " + ddl);
		assertFalse(ddl.contains("(remark)"), "索引列不得残留裸名: " + ddl);
	}

	/**
	 * 主键输出面:保留字主键经 DDLUtils.wrapTablePrimaryKeys 输出时与列定义同口径,引号内大小写不被折叠策略改写。
	 * 原实现把已是引号形态的列名拼串后整体 toLowerOrUpper,列定义"comment"、主键"COMMENT",
	 * oracle ORA-00904 / pg column "COMMENT" named in key does not exist / h2 Column "COMMENT" not found
	 */
	@Test
	public void primaryKeyKeepsQuotedCaseUnderFoldPolicy() {
		ReservedWordsUtil.put("comment");
		for (String policy : new String[] { null, "upper" }) {
			TableMeta table = table(DBType.ORACLE, "comment", "staff_name", "comment");
			String ddl = new OracleDDLGenerator().createTableSql(table, null, policy, DBType.ORACLE);
			assertTrue(ddl.contains("PRIMARY KEY (\"comment\")"), "主键须保持引号内原始大小写(policy=" + policy + "): " + ddl);
			assertFalse(ddl.contains("\"COMMENT\""), "引号标识符被整体折叠(policy=" + policy + "): " + ddl);
		}
		// 既有行为零变化:普通列的主键仍按策略折叠
		TableMeta plain = table(DBType.ORACLE, "staff_id", "staff_name", "staff_id");
		String plainDdl = new OracleDDLGenerator().createTableSql(plain, null, "upper", DBType.ORACLE);
		assertTrue(plainDdl.contains("PRIMARY KEY (STAFF_ID)"), "普通主键列仍按策略折叠: " + plainDdl);
		// 混合主键:普通列折叠、引号列原样,逐列拼接
		TableMeta mixed = table(DBType.ORACLE, "staff_id", "comment", "staff_id");
		mixed.getColumns().get(1).setPK(true);
		String mixedDdl = new OracleDDLGenerator().createTableSql(mixed, null, "upper", DBType.ORACLE);
		assertTrue(mixedDdl.contains("PRIMARY KEY (STAFF_ID,\"comment\")"), "混合主键逐列折叠: " + mixedDdl);
	}

	/**
	 * Doris/StarRocks 要求键列是 schema 的有序前缀:保留字主键不在首位时仍须前置。键列来自 pkColumns() 时自身
	 * 带引号,与列名比较须两侧都去引号(原只去左侧,保留字主键永不前置,doris 真库报 Key columns should be a
	 * ordered prefix of the schema);StarRocks PRIMARY 键列强制 NOT NULL 的键列集合同口径
	 */
	@Test
	public void dorisReservedKeyColumnStillOrderedFirst() {
		ReservedWordsUtil.put("comment");
		MppTableMeta olap = new MppTableMeta("OLAP", null, null, null, null, 0, null);
		TableMeta doris = table(DBType.DORIS, "staff_name", "comment", "comment");
		doris.setMppTableMeta(olap);
		String dorisDdl = new DorisDDLGenerator().createTableSql(doris, null, null, DBType.DORIS);
		assertTrue(dorisDdl.indexOf("`comment`") < dorisDdl.indexOf("staff_name"), "Doris 保留字键列应前置: " + dorisDdl);
		assertTrue(dorisDdl.contains("UNIQUE KEY(`comment`)"), "键列按方言加引号: " + dorisDdl);

		// StarRocks PRIMARY:键列前置 + 键列强制 NOT NULL(键列可空时由键列集合补 NOT NULL)
		TableMeta starRocks = table(DBType.STARROCKS, "staff_name", "comment", "comment");
		starRocks.getColumns().get(1).setNullable(true);
		starRocks.setMppTableMeta(olap);
		String srDdl = new StarRocksDDLGenerator().createTableSql(starRocks, null, null, DBType.STARROCKS);
		assertTrue(srDdl.indexOf("`comment`") < srDdl.indexOf("staff_name"), "StarRocks 保留字键列应前置: " + srDdl);
		assertTrue(srDdl.contains("`comment` BIGINT NOT NULL"), "StarRocks PRIMARY 键列须强制 NOT NULL: " + srDdl);
		assertTrue(srDdl.contains("PRIMARY KEY(`comment`)"), "键列按方言加引号: " + srDdl);
	}

	/**
	 * SQLServer 列注释走 sp_addextendedproperty,其列名参数按名称匹配、不带引用符:保留字列建成后实际列名是
	 * comment 而非 [comment],传 N'[comment]' 报 Object is invalid,且整批 DDL 在此中止,其后的索引不再执行
	 */
	@Test
	public void sqlServerColumnCommentUsesUnquotedColumnName() {
		ReservedWordsUtil.put("comment");
		TableMeta table = table(DBType.SQLSERVER, "id", "comment", "id");
		table.getColumns().get(1).setComments("column comment");
		for (String policy : new String[] { null, "upper" }) {
			String ddl = new SqlServerDDLGenerator().createTableSql(table, "dbo", policy, DBType.SQLSERVER);
			// 列定义保持引用符,扩展属性传去引用符后的同一名称
			assertTrue(ddl.contains("[comment] "), "列定义应保留引用符(policy=" + policy + "): " + ddl);
			assertTrue(ddl.contains("N'COLUMN',N'comment'"), "扩展属性列名不得带引用符(policy=" + policy + "): " + ddl);
			assertFalse(ddl.contains("N'[comment]'"), "扩展属性列名带了引用符(policy=" + policy + "): " + ddl);
		}
	}

	/**
	 * SQLServer 分区函数/方案名由"表名_分区键列名"派生,是标识符:保留字分区键带方括号时须去引用符后再派生
	 * (pf_t_[comment] 真库报 Incorrect syntax near)
	 */
	@Test
	public void sqlServerPartitionFunctionNameExcludesBrackets() {
		ReservedWordsUtil.put("comment");
		TableMeta table = table(DBType.SQLSERVER, "id", "comment", "id");
		PartitionMeta partitionMeta = new PartitionMeta("RANGE", new String[] { "comment" }, null);
		partitionMeta.setPartitionNames(new String[] { "p0", "p1" });
		partitionMeta.setPartitionValues(new String[] { "100", "200" });
		table.setPartitionMeta(partitionMeta);
		String ddl = new SqlServerDDLGenerator().createTableSql(table, "dbo", null, DBType.SQLSERVER);
		assertTrue(ddl.contains("CREATE PARTITION FUNCTION pf_rw_probe_comment ("), "分区函数名应去引用符: " + ddl);
		assertTrue(ddl.contains("CREATE PARTITION SCHEME ps_rw_probe_comment AS PARTITION pf_rw_probe_comment"),
				"分区方案名应去引用符: " + ddl);
		assertFalse(ddl.contains("pf_rw_probe_[comment]") || ddl.contains("ps_rw_probe_[comment]"),
				"分区函数/方案名含引用符: " + ddl);
	}

	/**
	 * autoDDL 执行前的保留字引用符转换(DDLUtils.convertReservedWords)须跳过字符串字面量,同时保住注解预引用的保留字列名。
	 * 整段DDL直接经convertSql:与保留字同名的字面量被改成标识符(sqlserver 扩展属性列名参数 N'comment'→N[comment],
	 * 整批语法错;列注释/默认值同理);干脆不转换:注解写 [comment] 的列(convertWord 对其原样返回)在非 sqlserver 库上语法错
	 */
	@Test
	public void autoDdlConversionSkipsLiteralsButKeepsPreQuotedNames() throws Exception {
		ReservedWordsUtil.put("comment");
		// 注解预引用([comment])的列:wrapTableMeta 经 convertWord 后仍是 [comment];列注释恰为保留字本身
		TableMeta table = table(DBType.H2, "id", "[comment]", "id");
		assertEquals("[comment]", table.getColumns().get(1).getColName(), "convertWord 对预引用列名原样返回");
		table.getColumns().get(1).setComments("comment");
		String ddl = new H2DDLGenerator().createTableSql(table, null, null, DBType.H2);
		// 对照:不跳过字面量时注释文本被改成标识符
		assertTrue(ReservedWordsUtil.convertSql(ddl, DBType.H2).contains("COMMENT \"comment\""), "对照前提不成立: " + ddl);
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:rwReservedDdl", "sa", "")) {
			try (Statement st = conn.createStatement()) {
				st.execute(DDLUtils.convertReservedWords(ddl, DBType.H2));
				// 列按方言引用符建成;注释字面量原样落库
				try (ResultSet rs = st.executeQuery("select remarks from information_schema.columns "
						+ "where upper(table_name) = 'RW_PROBE' and upper(column_name) = 'COMMENT'")) {
					assertTrue(rs.next(), "预引用的保留字列应建成: " + ddl);
					assertEquals("comment", rs.getString(1), "列注释字面量不得被改成标识符");
				}
			}
		}
	}

	/**
	 * 转换跨方言口径:标识符的三种引用形态按方言换引号,单引号字面量(含 '' 转义)原样保留;无单引号时与 convertSql 一致
	 */
	@Test
	public void autoDdlConversionKeepsLiteralsAcrossDialects() {
		ReservedWordsUtil.put("comment");
		ReservedWordsUtil.put("order");
		// oracle/pgsql:默认值、列注释里的保留字字面量原样保留;[comment]/`comment`/"comment" 三种形态均转成双引号
		String pgDdl = "CREATE TABLE rw_probe\r\n(\r\n   [comment] VARCHAR(50) DEFAULT 'order',\r\n   id VARCHAR(32)\r\n);\r\n"
				+ "COMMENT ON COLUMN rw_probe.`comment` IS 'order''s comment'";
		assertEquals("CREATE TABLE rw_probe\r\n(\r\n   \"comment\" VARCHAR(50) DEFAULT 'order',\r\n   id VARCHAR(32)\r\n);\r\n"
				+ "COMMENT ON COLUMN rw_probe.\"comment\" IS 'order''s comment'",
				DDLUtils.convertReservedWords(pgDdl, DBType.POSTGRESQL));
		// sqlserver:扩展属性的列名参数、注释值都是字面量,不得被改成 [comment]/[order]
		String sqlServerDdl = "CREATE TABLE rw_probe\r\n(\r\n   [comment] NVARCHAR(255),\r\n   id NVARCHAR(32) NOT NULL,\r\n"
				+ "   PRIMARY KEY (id)\r\n);\r\n"
				+ "EXECUTE sp_addextendedproperty N'MS_Description',N'order',N'SCHEMA',dbo,N'TABLE',N'rw_probe',N'COLUMN',N'comment'";
		assertEquals(sqlServerDdl, DDLUtils.convertReservedWords(sqlServerDdl, DBType.SQLSERVER));
		// 无单引号:与 convertSql 结果一致;null 原样返回
		String noLiteral = "CREATE INDEX idx_rw_remark ON rw_probe ([comment])";
		assertEquals(ReservedWordsUtil.convertSql(noLiteral, DBType.ORACLE),
				DDLUtils.convertReservedWords(noLiteral, DBType.ORACLE));
		assertNull(DDLUtils.convertReservedWords(null, DBType.ORACLE));
	}
}
