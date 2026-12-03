package org.sagacity.sqltoy.plugins.ddl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.EntityManager;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.demo.vo.SysLoginLog;
import org.sagacity.sqltoy.model.TableMeta;
import org.sagacity.sqltoy.plugins.ddl.impl.DB2DDLGenerator;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * 建表DDL的schema拼接来源验证:DB2是会前置"schema."的三个生成器之一(DB2/Hana/SQLite),
 * createTableSql的schema参数只取决于调用方传入值(autoDDL运行期为conn.getSchema(),脚本文件生成为调用方显式参数),
 * 实体注解schema不参与CREATE TABLE文本;ignoreSchema开启时实体schema在解析期已被置空,
 * 存在性检查与外键排序自动回退连接当前schema,建表文本与传参null完全一致。
 */
public class Db2DdlSchemaPrefixTest {

	private EntityMeta parseSysLoginLog() throws Exception {
		// null context:与DDLFactory.createSqlFile独立脚本生成路径同构
		return new EntityManager().parseEntityMeta(null, SysLoginLog.class, true, false);
	}

	@Test
	public void nullSchemaProducesBareCreateTable() throws Exception {
		TableMeta tableMeta = DDLUtils.wrapTableMeta(parseSysLoginLog(), DBType.DB2);
		assertNotNull(tableMeta);
		String ddl = new DB2DDLGenerator().createTableSql(tableMeta, null, null, DBType.DB2);
		assertTrue(ddl.startsWith("CREATE TABLE sys_login_log"));
		// 实体注解的schema=common不得进入建表文本
		assertFalse(ddl.startsWith("CREATE TABLE common."));
	}

	@Test
	public void explicitSchemaIsHonoredForCallersThatPassIt() throws Exception {
		TableMeta tableMeta = DDLUtils.wrapTableMeta(parseSysLoginLog(), DBType.DB2);
		String ddl = new DB2DDLGenerator().createTableSql(tableMeta, "common", null, DBType.DB2);
		assertTrue(ddl.startsWith("CREATE TABLE common.sys_login_log"));
	}
}
