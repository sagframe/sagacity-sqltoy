package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.plugins.EntityResultSetProxy;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfo;
import org.sagacity.sqltoy.quarkus.deployment.entity.StockInfo;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description quarkus.sqltoy.native-entity-proxies
 *              实体代理预生成验证:updateSaveFetch(entity, EntityUpdateCallback) 依赖
 *              &lt;实体&gt;$$SqltoyEntityProxy 子类,配置后该类在构建期生成并进入运行时类路径(应用启动前即可加载,
 *              不依赖运行期 ByteBuddy 动态生成),回调中 get 读 ResultSet 当前行、set 回写当前行;native
 *              镜像下这是 该能力可用的前提。同时验证未配置的实体仍走 JVM 下的动态生成回退路径。
 */
@QuarkusTest
public class EntityProxyTest implements RealDbBackedTest {

	@Inject
	LightDao lightDao;

	@Test
	public void preGeneratedProxyClassIsAvailableBeforeFirstUse() throws Exception {
		// 预生成类在应用类路径上(由 GeneratedClassBuildItem 产出),无需运行期动态定义
		Class<?> proxyClass = Class.forName(EntityResultSetProxy.proxyClassName(StockInfo.class), false,
				StockInfo.class.getClassLoader());
		assertNotNull(proxyClass);
		assertEquals(StockInfo.class, proxyClass.getSuperclass());
	}

	@Test
	public void updateSaveFetchUsesPreGeneratedProxy() {
		lightDao.save(new StockInfo("ST-1", "SC-1", 100));
		try {
			StockInfo query = new StockInfo();
			query.setStockId("ST-1");
			AtomicReference<Class<?>> callbackEntityClass = new AtomicReference<>();
			StockInfo result = lightDao.updateSaveFetch(query, (entity, rowIndex) -> {
				callbackEntityClass.set(entity.getClass());
				// entity 为代理:get 取 ResultSet 当前行
				assertEquals(100, entity.getStockNum().intValue());
				entity.setStockNum(entity.getStockNum() - 10);
			});
			assertNotNull(result);
			// 回调拿到的实体是预生成的代理类(与启动前加载到的同一个 Class)
			assertEquals(EntityResultSetProxy.proxyClassName(StockInfo.class), callbackEntityClass.get().getName());
			assertEquals(90, result.getStockNum().intValue());
			// set 已回写数据库
			List<StockInfo> reloaded = lightDao.loadByIds(StockInfo.class, "ST-1");
			assertEquals(1, reloaded.size());
			assertEquals(90, reloaded.get(0).getStockNum().intValue());
		} finally {
			lightDao.deleteByIds(StockInfo.class, "ST-1");
		}
	}

	@Test
	public void entityWithoutPreGeneratedProxyFallsBackToDynamicGeneration() {
		// StaffInfo 未配置 native-entity-proxies:JVM 下运行期动态生成代理,功能同样可用
		lightDao.save(new StaffInfo("PROXY-1", "代理测试", 1));
		try {
			StaffInfo query = new StaffInfo();
			query.setStaffId("PROXY-1");
			StaffInfo result = lightDao.updateSaveFetch(query, (entity, rowIndex) -> entity.setStatus(2));
			assertEquals(2, result.getStatus().intValue());
			assertEquals(2, lightDao.loadByIds(StaffInfo.class, "PROXY-1").get(0).getStatus().intValue());
		} finally {
			lightDao.deleteByIds(StaffInfo.class, "PROXY-1");
		}
	}

	@Test
	public void missingRecordInsertsInsteadOfInvokingCallback() {
		StockInfo query = new StockInfo("ST-NEW", "SC-NEW", 300);
		StockInfo result = lightDao.updateSaveFetch(query, (entity, rowIndex) -> entity.setStockNum(310), "stockCode");
		try {
			assertNotNull(result);
			// 插入分支直接使用实体值,不执行回调
			assertEquals(300, result.getStockNum().intValue());
			assertEquals(1, lightDao.loadByIds(StockInfo.class, "ST-NEW").size());
		} finally {
			lightDao.deleteByIds(StockInfo.class, "ST-NEW");
		}
	}
}
