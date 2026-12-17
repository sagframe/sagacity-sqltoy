package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Foreign;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.ForeignModel;
import org.sagacity.sqltoy.demo.vo.SysLoginLog;

/**
 * ignoreEntitySchema(忽略实体schema)解析期行为矩阵:
 * 1.开启:注解schema不写入、tableName形如"schema.table"的前缀剥离、loadAllSql裸表名、
 * 外键外表名剥离、按裸表名反查实体命中;
 * 2.关闭(null context与显式关闭同义,即createSqlFile独立脚本生成路径):行为与历史完全一致;
 * 3.仅tableName带点而无schema属性:开启时剥离,关闭时保持原样;
 * 4.实体仅配置schema属性:开启时schema丢弃,表名不变;
 * 5.外键跨实体剥离后与目标实体裸表名对齐。
 */
public class IgnoreEntitySchemaParseTest {

	@Entity(tableName = "biz_schema.staff_info", schema = "biz_schema", comment = "员工信息")
	public static class StaffInfo {
		@Id
		@Column(name = "staff_id")
		private Long staffId;

		@Column(name = "staff_name")
		private String staffName;

		// 外键指向另一张带schema前缀的表
		@Foreign(table = "hr_schema.dept_info", field = "dept_id")
		@Column(name = "dept_id")
		private Long deptId;
	}

	@Entity(tableName = "hr_schema.dept_info")
	public static class DeptInfo {
		@Id
		@Column(name = "dept_id")
		private Long deptId;
	}

	// 仅tableName带点(隐含schema),未配置schema属性
	@Entity(tableName = "only_dotted.scm_tbl")
	public static class OnlyDottedTable {
		@Id
		@Column(name = "id")
		private Long id;
	}

	private static SqlToyContext newContext(boolean ignoreEntitySchema) {
		if (!ignoreEntitySchema) {
			return null;
		}
		SqlToyContext sqlToyContext = new SqlToyContext();
		sqlToyContext.setIgnoreEntitySchema(true);
		return sqlToyContext;
	}

	@Test
	public void ignoreOnSchemaDroppedAndTableNameStripped() throws Exception {
		SqlToyContext sqlToyContext = newContext(true);
		EntityManager entityManager = new EntityManager();
		EntityMeta entityMeta = entityManager.parseEntityMeta(sqlToyContext, StaffInfo.class, true, false);
		assertNotNull(entityMeta);
		assertNull(entityMeta.getSchema());
		assertEquals("staff_info", entityMeta.getTableName());
		assertEquals("staff_info", entityMeta.getSchemaTable(null, null));
		// 预生成的loadAllSql不带任何schema前缀
		assertFalse(entityMeta.getLoadAllSql().contains("biz_schema"));
		assertTrue(entityMeta.getLoadAllSql().endsWith(" from staff_info"));
		// 按裸表名反查实体命中
		assertNotNull(entityManager.getEntityMeta("staff_info"));
	}

	@Test
	public void ignoreOnForeignTableStripped() throws Exception {
		SqlToyContext sqlToyContext = newContext(true);
		EntityManager entityManager = new EntityManager();
		EntityMeta entityMeta = entityManager.parseEntityMeta(sqlToyContext, StaffInfo.class, true, false);
		ForeignModel foreignModel = entityMeta.getForeignFields().get("dept_info");
		assertNotNull(foreignModel);
		assertEquals("dept_info", foreignModel.getForeignTable());
		// 与目标实体剥离后的裸表名对齐,ddl外键排序键才能正确建边
		EntityMeta deptMeta = entityManager.parseEntityMeta(sqlToyContext, DeptInfo.class, true, false);
		assertEquals("dept_info", deptMeta.getTableName());
		assertNull(deptMeta.getSchema());
	}

	@Test
	public void ignoreOnSchemaOnlyEntity() throws Exception {
		SqlToyContext sqlToyContext = newContext(true);
		EntityManager entityManager = new EntityManager();
		// SysLoginLog仅schema属性、表名无点:schema丢弃,表名保持
		EntityMeta entityMeta = entityManager.parseEntityMeta(sqlToyContext, SysLoginLog.class, true, false);
		assertNull(entityMeta.getSchema());
		assertEquals("sys_login_log", entityMeta.getTableName());
		assertEquals("sys_login_log", entityMeta.getSchemaTable(null, null));
	}

	@Test
	public void ignoreOnDottedTableNameOnly() throws Exception {
		SqlToyContext sqlToyContext = newContext(true);
		EntityManager entityManager = new EntityManager();
		// 仅tableName带点、无schema属性:前缀同样剥离
		EntityMeta entityMeta = entityManager.parseEntityMeta(sqlToyContext, OnlyDottedTable.class, true, false);
		assertNull(entityMeta.getSchema());
		assertEquals("scm_tbl", entityMeta.getTableName());
		assertEquals("scm_tbl", entityMeta.getSchemaTable(null, null));
	}

	@Test
	public void ignoreOffKeepsHistoricalBehavior() throws Exception {
		// null context等价于开关关闭(createSqlFile独立脚本生成路径即此形态)
		SqlToyContext sqlToyContext = newContext(false);
		EntityManager entityManager = new EntityManager();
		EntityMeta entityMeta = entityManager.parseEntityMeta(sqlToyContext, StaffInfo.class, true, false);
		assertEquals("biz_schema", entityMeta.getSchema());
		assertEquals("biz_schema.staff_info", entityMeta.getTableName());
		// table已含schema前缀时去重不重复拼接(既有行为)
		assertEquals("biz_schema.staff_info", entityMeta.getSchemaTable(null, null));
		assertFalse(entityMeta.getLoadAllSql().endsWith(" from staff_info"));
		ForeignModel foreignModel = entityMeta.getForeignFields().get("hr_schema.dept_info");
		assertNotNull(foreignModel);
		assertEquals("hr_schema.dept_info", foreignModel.getForeignTable());
		// 反查键保持历史原样表名
		assertNotNull(entityManager.getEntityMeta("biz_schema.staff_info"));

		// 仅tableName带点、无schema属性:关闭时保持原样(schema为null,原样返回带点表名)
		EntityMeta dottedMeta = entityManager.parseEntityMeta(sqlToyContext, OnlyDottedTable.class, true, false);
		assertNull(dottedMeta.getSchema());
		assertEquals("only_dotted.scm_tbl", dottedMeta.getTableName());
		assertEquals("only_dotted.scm_tbl", dottedMeta.getSchemaTable(null, null));

		// 仅schema属性:关闭时schema保留
		EntityMeta loginMeta = entityManager.parseEntityMeta(sqlToyContext, SysLoginLog.class, true, false);
		assertEquals("common", loginMeta.getSchema());
		assertEquals("common.sys_login_log", loginMeta.getSchemaTable(null, null));
	}

	@Test
	public void explicitFalseSameAsNullContext() throws Exception {
		SqlToyContext sqlToyContext = new SqlToyContext();
		sqlToyContext.setIgnoreEntitySchema(false);
		EntityManager entityManager = new EntityManager();
		EntityMeta entityMeta = entityManager.parseEntityMeta(sqlToyContext, SysLoginLog.class, true, false);
		assertEquals("common", entityMeta.getSchema());
		assertEquals("common.sys_login_log", entityMeta.getSchemaTable(null, null));
	}
}