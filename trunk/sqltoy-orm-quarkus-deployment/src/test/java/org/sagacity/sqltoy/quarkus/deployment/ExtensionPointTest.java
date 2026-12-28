package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.SqlToyDao;
import org.sagacity.sqltoy.dao.SqlToyLazyDao;
import org.sagacity.sqltoy.quarkus.QuarkusLettuceRedisIdGenerator;
import org.sagacity.sqltoy.quarkus.deployment.extension.AuditInterceptor;
import org.sagacity.sqltoy.quarkus.deployment.extension.CustomUnifyHandler;
import org.sagacity.sqltoy.quarkus.deployment.extension.NoopOverTimeHandler;
import org.sagacity.sqltoy.service.SqlToyCRUDService;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description 扩展点装配验证(@QuarkusTest 真实运行时):类名型扩展点支持"CDI bean 名称"与"实现类全限定名"两种
 *              配置形态——前者必须复用容器实例(保留容器注入能力),后者经反射实例化;并验证 Quarkus 环境下框架
 *              内部实现类默认指向扩展自带实现、DAO/Service 产物可注入。
 */
@QuarkusTest
public class ExtensionPointTest implements RealDbBackedTest {

	@Inject
	SqlToyContext sqlToyContext;

	@Inject
	CustomUnifyHandler customUnifyHandler;

	@Inject
	AuditInterceptor auditInterceptor;

	@Inject
	LightDao lightDao;

	@Inject
	SqlToyDao sqlToyDao;

	@Inject
	SqlToyLazyDao sqlToyLazyDao;

	@Inject
	SqlToyCRUDService crudService;

	@Test
	public void beanNameExtensionReusesContainerInstance() {
		// quarkus.sqltoy.unify-fields-handler=customUnifyHandler:SqlToyContext
		// 持有的是容器托管实例
		assertSame(customUnifyHandler, sqlToyContext.getUnifyFieldsHandler());
	}

	@Test
	public void classNameExtensionWithoutBeanDefinitionIsInstantiated() {
		// quarkus.sqltoy.over-time-sql-handler=类名:非 CDI bean,经反射实例化并完成类型校验
		assertNotNull(sqlToyContext.getOverTimeSqlHandler());
		assertTrue(sqlToyContext.getOverTimeSqlHandler() instanceof NoopOverTimeHandler);
		// 同一上下文内保持单实例(初始化时装配一次,而非每次调用重新实例化)
		assertSame(sqlToyContext.getOverTimeSqlHandler(), sqlToyContext.getOverTimeSqlHandler());
	}

	@Test
	public void interceptorsConfiguredByBeanNameAreInvoked() {
		// quarkus.sqltoy.sql-interceptors=auditInterceptor:拦截器是容器实例,内部 @Inject 可用
		assertEquals(1, sqlToyContext.getSqlInterceptors().size());
		assertSame(auditInterceptor, sqlToyContext.getSqlInterceptors().get(0));
		int before = auditInterceptor.executedCount();
		lightDao.getCount("quarkus_count_staff", null);
		assertTrue(auditInterceptor.executedCount() > before, "sql 执行应经过配置的拦截器");
		assertTrue(auditInterceptor.hasExecuted("sqltoy_staff_info"), "拦截器应拿到真实执行的 sql");
	}

	@Test
	public void frameworkImplementationsDefaultToQuarkusOnes() {
		// 引入 lettuce-core 时默认分布式 ID 生成器为扩展内置实现(否则 core 默认指向 spring-starter 的实现)
		assertEquals(QuarkusLettuceRedisIdGenerator.class.getName(), sqlToyContext.getDistributeIdGeneratorClass());
		// 引入 mongodb-driver-sync 时默认 Mongo 查询为扩展内置实现(参照 Solon 模式)
		assertEquals("org.sagacity.sqltoy.quarkus.QuarkusMongoQuery", sqlToyContext.getMongoQueryClass());
		// caffeine 翻译缓存管理器默认实现由 CaffeineTranslateCacheTest 以独立 profile 验证
	}

	@Test
	public void daoAndServiceProductsAreInjectable() {
		assertNotNull(sqlToyDao);
		assertNotNull(sqlToyLazyDao);
		assertNotNull(crudService);
		// 默认数据源在启动期完成装配
		assertNotNull(sqlToyContext.getDefaultDataSource());
	}
}
