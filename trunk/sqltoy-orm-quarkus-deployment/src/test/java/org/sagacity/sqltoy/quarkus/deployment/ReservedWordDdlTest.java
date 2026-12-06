package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Locale;

import org.junit.jupiter.api.Test;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description reserved-words 配置下的 autoDDL 验证:保留字列的列注释与索引须随建表一并落地。sqlserver 列注释走
 *              sp_addextendedproperty,列名参数带引用符时报 Object is invalid 且整批 DDL 在此中止,其后的 CREATE INDEX
 *              不再执行——修复前实体无注释无索引,用例全绿而缺口不可见;oracle 26ai 起一次调用不再接受多条语句
 *              (ORA-03405),带注释/索引的多语句建表DDL须拆成单条执行,四库同口径覆盖这两处
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
@QuarkusTest
@TestProfile(ReservedWordsTest.ReservedWordsProfile.class)
public class ReservedWordDdlTest implements RealDbBackedTest {

	private static final String TABLE = "sqltoy_reserved_word_comment_info";

	private static final String COLUMN_COMMENT = "保留字备注";

	private static final String INDEX_NAME = "idx_sqltoy_rwc_remark";

	@Inject
	AgroalDataSource dataSource;

	@Test
	public void reservedColumnCommentAndIndexAreCreatedByAutoDdl() throws Exception {
		// 表名未加引号,各库按自身规则折叠大小写(oracle/H2 大写、pg 小写、sqlserver 原样),逐形态探测
		String[] tableForms = { TABLE, TABLE.toLowerCase(Locale.ROOT), TABLE.toUpperCase(Locale.ROOT) };
		String dbKind = System.getProperty("quarkus.datasource.db-kind", "h2").toLowerCase(Locale.ROOT);
		try (Connection conn = dataSource.getConnection()) {
			// 先按连接自身的 schema 找,找不到再放开 schema(放开后可见其他 schema 下的同名表)
			String[] schemas = { conn.getSchema(), null };
			DatabaseMetaData metaData = conn.getMetaData();
			String remarks = null;
			boolean indexExists = false;
				for (String tableForm : tableForms) {
					for (String schema : schemas) {
						// 列注释取法按库:oracle/sqlserver 驱动的 DatabaseMetaData#getColumns 不回填 REMARKS,直接查数据字典/扩展属性
						if (remarks == null) {
							if ("oracle".equals(dbKind)) {
								remarks = oracleColumnComment(conn, tableForm);
							} else if ("mssql".equals(dbKind)) {
								remarks = mssqlColumnComment(conn, schema, tableForm);
							} else {
								remarks = columnComment(metaData, conn.getCatalog(), schema, tableForm);
							}
						}
					if (!indexExists) {
						// unique 传 false(只取唯一索引时查不到非唯一索引);approximate 传 true(不触发精确统计)
						try (ResultSet rs = metaData.getIndexInfo(conn.getCatalog(), schema, tableForm, false, true)) {
							while (rs.next()) {
								if (INDEX_NAME.equalsIgnoreCase(rs.getString("INDEX_NAME"))
										&& "remark".equalsIgnoreCase(rs.getString("COLUMN_NAME"))) {
									indexExists = true;
								}
							}
						}
					}
				}
			}
			assertEquals(COLUMN_COMMENT, remarks, "保留字列的列注释应随 autoDDL 落库");
			assertTrue(indexExists, "保留字列上的索引应随 autoDDL 创建(DDL 批处理不得在此前的语句中止)");
		}
	}

	/**
	 * 经 JDBC 元数据取 remark 列的注释(H2/PG 均回填 REMARKS)。列名模式用 % 取回全部列再在本地匹配:
	 * 未加引号的标识符按库折叠大小写(H2 大写、pg 小写),以小写列名做模式在大小写敏感匹配下取不到
	 */
	private static String columnComment(DatabaseMetaData metaData, String catalog, String schema, String tableForm)
			throws Exception {
		try (ResultSet rs = metaData.getColumns(catalog, schema, tableForm, "%")) {
			while (rs.next()) {
				if ("remark".equalsIgnoreCase(rs.getString("COLUMN_NAME"))) {
					return rs.getString("REMARKS");
				}
			}
		}
		return null;
	}

	/**
	 * oracle 驱动的 DatabaseMetaData#getColumns 不回填 REMARKS(23.26 实测各列恒为 null),
	 * 列注释直接查当前用户的数据字典(建表用的即本连接用户;表名/列名匹配区分大小写,由调用方逐形态传入)
	 */
	private static String oracleColumnComment(Connection conn, String tableForm) throws Exception {
		try (PreparedStatement st = conn.prepareStatement(
				"select comments from user_col_comments where table_name = ? and column_name = ?")) {
			st.setString(1, tableForm);
			st.setString(2, "remark");
			try (ResultSet rs = st.executeQuery()) {
				return rs.next() ? rs.getString(1) : null;
			}
		}
	}

	/**
	 * sqlserver 驱动的 DatabaseMetaData#getColumns 不回填 REMARKS(13.6.2 实测各列恒为 null),
	 * 列注释直接查扩展属性(生成器经 sp_addextendedproperty 写入 MS_Description)
	 */
	private static String mssqlColumnComment(Connection conn, String schema, String tableForm) throws Exception {
		String objectId = (schema == null ? "" : "[" + schema + "].") + "[" + tableForm + "]";
		try (PreparedStatement st = conn.prepareStatement("select cast(ep.value as nvarchar(4000)) from sys.columns c "
				+ "join sys.extended_properties ep on ep.major_id = c.object_id and ep.minor_id = c.column_id "
				+ "and ep.name = 'MS_Description' where c.object_id = object_id(?) and c.name = ?")) {
			st.setString(1, objectId);
			st.setString(2, "remark");
			try (ResultSet rs = st.executeQuery()) {
				return rs.next() ? rs.getString(1) : null;
			}
		}
	}
}
