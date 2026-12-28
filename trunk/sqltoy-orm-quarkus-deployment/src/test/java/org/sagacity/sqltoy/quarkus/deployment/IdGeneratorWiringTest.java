package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.BeanPkEntity;
import org.sagacity.sqltoy.quarkus.deployment.entity.ChildPkEntity;
import org.sagacity.sqltoy.quarkus.deployment.support.InheritedIdGenerator;
import org.sagacity.sqltoy.quarkus.deployment.support.NamedIdGenerator;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description 主键生成器装配验证:
 *              <li>@Id(generator) 声明在实体父类上:运行期沿父类链解析字段并使用该生成器(构建期收集同口径, 见
 *              SqlToyRegistrationProbeTest 的反射登记断言)</li>
 *              <li>@Id(generator="@bean(name)") 形式:经 AppContext 按 bean
 *              名称复用容器实例,而非反射新建</li>
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
public class IdGeneratorWiringTest implements RealDbBackedTest {

	@Inject
	LightDao lightDao;

	@Inject
	NamedIdGenerator namedIdGenerator;

	@Test
	public void inheritedIdGeneratorOnSuperclassIsUsed() {
		ChildPkEntity entity = new ChildPkEntity("父类主键");
		assertNull(entity.getId());
		lightDao.save(entity);
		assertNotNull(entity.getId(), "父类上声明的 @Id(generator) 应生效");
		assertTrue(entity.getId() > 5000, "应取自 InheritedIdGenerator 的号段: " + entity.getId());
		assertTrue(InheritedIdGenerator.isInitialized(), "生成器实例化后应被 sqltoy 调用 initialize");
		assertEquals("父类主键", lightDao.loadByIds(ChildPkEntity.class, entity.getId()).get(0).getName());
		lightDao.deleteByIds(ChildPkEntity.class, entity.getId());
	}

	@Test
	public void beanNamedGeneratorIsReusedFromContainer() {
		long before = namedIdGenerator.calls();
		BeanPkEntity entity = new BeanPkEntity("bean主键");
		assertNull(entity.getId());
		lightDao.save(entity);
		assertNotNull(entity.getId(), "@bean(name) 形式的主键生成器应生效");
		assertTrue(entity.getId() > 9000, "应取自容器内 NamedIdGenerator 的号段: " + entity.getId());
		// 计数落在注入的容器实例上:证明复用的是容器 bean 而非反射新建的副本
		assertTrue(namedIdGenerator.calls() > before, "应复用容器中的 @Named 生成器实例");
		assertEquals("bean主键", lightDao.loadByIds(BeanPkEntity.class, entity.getId()).get(0).getName());
		lightDao.deleteByIds(BeanPkEntity.class, entity.getId());
	}
}
