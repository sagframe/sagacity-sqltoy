package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.SqlToyDao;
import org.sagacity.sqltoy.dao.SqlToyLazyDao;
import org.sagacity.sqltoy.quarkus.deployment.override.CustomCrudService;
import org.sagacity.sqltoy.quarkus.deployment.override.CustomLightDao;
import org.sagacity.sqltoy.service.SqlToyCRUDService;

import io.quarkus.test.QuarkusExtensionTest;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description @DefaultBean 覆盖语义验证(QuarkusExtensionTest 独立应用):应用定义同类型 bean 时,
 *              扩展的默认产出自动退让(与 spring starter 的 @ConditionalOnMissingBean 口径一致);
 *              未被覆盖的类型仍由扩展默认产出。
 */
public class DefaultBeanOverrideTest {

	@RegisterExtension
	static final QuarkusExtensionTest config = new QuarkusExtensionTest()
			.withApplicationRoot(jar -> jar.addClasses(CustomLightDao.class, CustomCrudService.class))
			.overrideConfigKey("quarkus.datasource.db-kind", "h2")
			.overrideConfigKey("quarkus.datasource.username", "sa")
			.overrideConfigKey("quarkus.datasource.jdbc.url", "jdbc:h2:mem:sqltoy_override;DB_CLOSE_DELAY=-1");

	@Inject
	LightDao lightDao;

	@Inject
	SqlToyCRUDService crudService;

	@Inject
	SqlToyDao sqlToyDao;

	@Inject
	SqlToyLazyDao sqlToyLazyDao;

	@Test
	public void applicationBeansOverrideDefaultOnes() {
		assertTrue(lightDao instanceof CustomLightDao, "应用自定义 LightDao 应覆盖扩展默认产出");
		assertEquals(CustomLightDao.MARKER, ((CustomLightDao) lightDao).marker());
		assertTrue(crudService instanceof CustomCrudService, "应用自定义 SqlToyCRUDService 应覆盖扩展默认产出");
		assertEquals(CustomCrudService.MARKER, ((CustomCrudService) crudService).marker());
	}

	@Test
	public void uncoveredTypesStillUseExtensionDefaults() {
		assertNotNull(sqlToyDao, "未覆盖的 SqlToyDao 仍由扩展默认产出");
		assertNotNull(sqlToyLazyDao, "未覆盖的 SqlToyLazyDao 仍由扩展默认产出");
	}

	@Test
	public void overriddenDaoStillWorks() {
		Long value = lightDao.getValue("select 1", null, Long.class);
		assertEquals(1L, value, "覆盖后的 DAO 仍应正常执行查询");
	}
}
