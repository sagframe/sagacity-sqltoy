package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.QIgnStaff;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description ignoreEntitySchema
 *              开启态端到端(quarkus.sqltoy.ignore-entity-schema=true): 解析期剥离
 *              "schema.table" 的隐含 schema(实体声明的 sqltoy_q_ignx 在测试库中不存在), autoDDL
 *              落到连接默认 schema、CRUD 全链路可用,EntityMeta 中不再携带 schema 信息。
 *              对照(关闭态保持前缀、表不被创建)见 {@link IgnoreEntitySchemaOffTest}。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
@QuarkusTest
@TestProfile(IgnoreEntitySchemaOnTest.IgnoreSchemaOnProfile.class)
public class IgnoreEntitySchemaOnTest implements RealDbBackedTest {

	public static class IgnoreSchemaOnProfile implements QuarkusTestProfile {
		@Override
		public java.util.Map<String, String> getConfigOverrides() {
			return java.util.Map.of("quarkus.sqltoy.ignore-entity-schema", "true");
		}
	}

	@Inject
	LightDao lightDao;

	@Inject
	SqlToyContext sqlToyContext;

	@Test
	public void parseStripsSchemaPrefixFromEntityMeta() {
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(QIgnStaff.class);
		assertEquals("sqltoy_q_ign_staff", entityMeta.getTableName(), "解析期应剥离隐含 schema 前缀");
		assertTrue(entityMeta.getSchema() == null || entityMeta.getSchema().isBlank(),
				"不应再携带 schema: " + entityMeta.getSchema());
	}

	@Test
	public void autoDdlAndCrudLandOnDefaultSchema() {
		// 本应用启动期 autoDDL 若仍带着 sqltoy_q_ignx 前缀会建表失败(仅告警),
		// 这里 CRUD 全链路可用即证明表已建在默认 schema
		QIgnStaff staff = new QIgnStaff("IGN-1", "切库甲", 1);
		lightDao.save(staff);
		try {
			QIgnStaff loaded = lightDao.loadByIds(QIgnStaff.class, "IGN-1").get(0);
			assertEquals("切库甲", loaded.getStaffName());
			loaded.setStatus(2);
			assertEquals(1L, lightDao.update(loaded));
			assertEquals(Integer.valueOf(2), lightDao.loadByIds(QIgnStaff.class, "IGN-1").get(0).getStatus());
		} finally {
			lightDao.deleteByIds(QIgnStaff.class, "IGN-1");
		}
	}
}
