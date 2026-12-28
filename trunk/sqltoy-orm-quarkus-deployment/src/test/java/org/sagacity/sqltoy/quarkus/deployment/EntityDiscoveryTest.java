package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.SqlToyBuildTimeInfo;
import org.sagacity.sqltoy.quarkus.deployment.entity.AbstractBaseEntity;
import org.sagacity.sqltoy.quarkus.deployment.entity.AbstractStaffEntity;
import org.sagacity.sqltoy.quarkus.deployment.entity.DeptInfo;
import org.sagacity.sqltoy.quarkus.deployment.entity.DictDetail;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfo;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfoDetail;
import org.sagacity.sqltoy.quarkus.deployment.vo.StaffInfoVO;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description 构建期实体发现与资源展开(@QuarkusTest 真实增强+运行时):测试配置中未写 annotated-classes /
 *              packages-to-scan,实体完全由 Jandex
 *              索引自动发现;验证发现口径(含 @SqlToyEntity、排除抽象类与 非实体 VO)、启动期注册(autoDDL
 *              建表)、sql.xml 与翻译配置在构建期被展开为资源清单。
 */
@QuarkusTest
public class EntityDiscoveryTest implements RealDbBackedTest {

	@Inject
	SqlToyBuildTimeInfo buildTimeInfo;

	@Inject
	SqlToyContext sqlToyContext;

	@Inject
	LightDao lightDao;

	@Test
	public void entitiesAreDiscoveredFromJandexIndexWithoutConfiguration() {
		List<String> names = buildTimeInfo.getEntityClassNames();
		assertTrue(names.contains(StaffInfo.class.getName()), "@Entity 实体应被发现");
		assertTrue(names.contains(StaffInfoDetail.class.getName()), "@OneToOne 级联目标实体应被发现");
		assertTrue(names.contains(DeptInfo.class.getName()), "@SqlToyEntity + @Entity 应被发现(且不重复)");
		assertEquals(1, names.stream().filter(DeptInfo.class.getName()::equals).count(), "两条注解路径应去重");
		assertTrue(names.contains(DictDetail.class.getName()));
		// 抽象的 @Entity 类与普通父类不算实体(与 EntityScanner.isSqlToyEntity 口径一致)
		assertFalse(names.contains(AbstractStaffEntity.class.getName()), "抽象 @Entity 类不应注册");
		assertFalse(names.contains(AbstractBaseEntity.class.getName()), "无注解的父类不应注册");
		assertFalse(names.contains(StaffInfoVO.class.getName()), "非实体 VO 不应作为实体注册");
	}

	@Test
	public void entitiesAreRegisteredAtStartupAndTablesAutoCreated() {
		ConcurrentHashMap<String, EntityMeta> entities = sqlToyContext.getEntityManager().getAllEntities();
		assertTrue(entities.containsKey(StaffInfo.class.getName()));
		assertTrue(entities.containsKey(StaffInfoDetail.class.getName()));
		assertTrue(entities.containsKey(DeptInfo.class.getName()));
		assertTrue(entities.containsKey(DictDetail.class.getName()));
		assertFalse(entities.containsKey(AbstractStaffEntity.class.getName()));
		assertEquals("sqltoy_staff_info", entities.get(StaffInfo.class.getName()).getTableName());
		// 抽象 @Entity 类未注册,autoDDL 也不会为它建表
		assertThrows(RuntimeException.class,
				() -> lightDao.getCount("select count(1) from sqltoy_abstract_entity", null));
	}

	@Test
	public void tablesForDiscoveredEntitiesExist() {
		// 表存在即可(其他测试可能已写入数据,不做精确计数断言)
		assertTrue(lightDao.getCount("quarkus_count_staff", null) >= 0);
		assertTrue(lightDao.getCount("select count(1) from sqltoy_staff_detail", null) >= 0);
		assertTrue(lightDao.getCount("select count(1) from sqltoy_dept_info", null) >= 0);
		assertTrue(lightDao.getCount("select count(1) from sqltoy_dict_detail", null) >= 0);
	}

	@Test
	public void sqlAndTranslateResourcesResolvedAtBuildTime() {
		// sql-resources-dir=classpath:sqltoy 在增强期展开为具体的 .sql.xml 资源(native 以清单方式加载)
		assertTrue(buildTimeInfo.getSqlXmlResources().contains("sqltoy/staff.sql.xml"),
				buildTimeInfo.getSqlXmlResources().toString());
		// 默认翻译配置位置 classpath:sqltoy-translate.xml 同样被展开
		assertTrue(buildTimeInfo.getTranslateConfigResources().contains("sqltoy-translate.xml"),
				buildTimeInfo.getTranslateConfigResources().toString());
	}
}
