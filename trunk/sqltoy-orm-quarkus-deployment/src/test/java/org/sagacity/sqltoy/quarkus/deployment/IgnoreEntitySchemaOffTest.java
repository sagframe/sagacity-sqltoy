package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.QIgnStaff;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description ignoreEntitySchema 关闭态(默认)对照:解析保留 "schema.table" 完整前缀,
 *              autoDDL 对不存在的 schema 建表失败仅告警(core 既有语义:不阻断启动),
 *              数据库中不应出现任何位置的该表——锁定关闭态不发生 schema 剥离。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
@QuarkusTest
public class IgnoreEntitySchemaOffTest implements RealDbBackedTest {

	@Inject
	LightDao lightDao;

	@Inject
	SqlToyContext sqlToyContext;

	@Test
	public void parseKeepsSchemaPrefixWhenFlagOff() {
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(QIgnStaff.class);
		assertEquals("sqltoy_q_ignx.sqltoy_q_ign_staff", entityMeta.getTableName(), "关闭态应保留完整隐含前缀");
	}

	@Test
	public void tableIsNotCreatedAnywhereWhenFlagOff() {
		// autoDDL 尝试建 sqltoy_q_ignx.sqltoy_q_ign_staff 必然失败(schema 不存在,仅告警);
		// 直接查询该限定表名应抛"表不存在"错——跨方言 portable(oracle 无 information_schema,故不按信息架构计数)
		assertThrows(RuntimeException.class,
				() -> lightDao.getCount("select count(1) from sqltoy_q_ignx.sqltoy_q_ign_staff", null),
				"关闭态下表不应被创建到任何 schema");
	}
}
