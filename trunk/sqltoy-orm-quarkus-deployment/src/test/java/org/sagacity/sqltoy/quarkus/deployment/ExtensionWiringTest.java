package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.support.AppQueryExecutor;
import org.sagacity.sqltoy.quarkus.deployment.support.RecordingMongoQuery;
import org.sagacity.sqltoy.quarkus.deployment.support.SeqDistributeIdGenerator;
import org.sagacity.sqltoy.quarkus.deployment.vo.StaffDocVO;
import org.sagacity.sqltoy.quarkus.deployment.vo.StatusCountVO;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description 显式配置覆盖与构建期包扫描的装配验证:
 *              <li>task-executor.target-pool-name 指向应用内 Executor bean
 *              时复用容器实例,任务跑在应用池线程上</li>
 *              <li>mongo-query-class / distribute-id-generator-class 显式覆盖优先于按
 *              classpath 的默认装配</li>
 *              <li>native-reflection-packages 在构建期按包扫描并登记反射(探针逐项断言)</li>
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(ExtensionWiringTest.ExplicitOverrideProfile.class)
public class ExtensionWiringTest implements RealDbBackedTest {

	public static class ExplicitOverrideProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("quarkus.sqltoy.task-executor.target-pool-name", "appQueryExecutor",
					"quarkus.sqltoy.mongo-query-class", RecordingMongoQuery.class.getName(),
					"quarkus.sqltoy.distribute-id-generator-class", SeqDistributeIdGenerator.class.getName(),
					"quarkus.sqltoy.native-reflection-packages", "org.sagacity.sqltoy.quarkus.deployment.vo");
		}
	}

	@Inject
	SqlToyContext sqlToyContext;

	@Inject
	LightDao lightDao;

	@Inject
	AppQueryExecutor appQueryExecutor;

	@Test
	public void targetPoolNameReusesApplicationExecutorBean() throws InterruptedException {
		assertSame(appQueryExecutor, sqlToyContext.getTaskExecutor(), "应复用应用内 Executor bean 而非扩展自建池");
		AtomicReference<String> threadName = new AtomicReference<>();
		CountDownLatch latch = new CountDownLatch(1);
		sqlToyContext.getTaskExecutor().execute(() -> {
			threadName.set(Thread.currentThread().getName());
			latch.countDown();
		});
		assertTrue(latch.await(10, TimeUnit.SECONDS), "任务应在 10 秒内执行");
		assertEquals(AppQueryExecutor.THREAD_NAME, threadName.get(), "任务应跑在应用池的线程上");
	}

	@Test
	public void explicitMongoQueryClassOverridesClasspathDefault() {
		assertEquals(RecordingMongoQuery.class.getName(), sqlToyContext.getMongoQueryClass());
		long before = RecordingMongoQuery.findCalls();
		// 走配置指定的实现:内置 QuarkusMongoQuery 不应被使用
		assertTrue(lightDao.mongo().sql("quarkus_mongo_staff").resultType(StaffDocVO.class).find().isEmpty());
		assertTrue(RecordingMongoQuery.findCalls() > before, "查询应经过配置指定的 MongoQuery 实现");
		assertTrue(RecordingMongoQuery.isInitialized(), "指定实现应被 initialize");
	}

	@Test
	public void explicitDistributeIdGeneratorClassOverridesClasspathDefault() {
		assertEquals(SeqDistributeIdGenerator.class.getName(), sqlToyContext.getDistributeIdGeneratorClass());
		// 号段取自指定生成器(7000 起),而非内置 Lettuce 生成器
		assertTrue(lightDao.generateBizId("wiring_sig", 1) > 7000);
		assertTrue(SeqDistributeIdGenerator.isInitialized(), "指定生成器应被 initialize");
	}

	@Test
	public void nativeReflectionPackagesAreScannedAtBuildTime() throws IOException {
		List<String> lines = SqlToyRegistrationProbe.readLines();
		// 包扫描登记(StaffInfoVO 另由 native-reflection-classes 登记,这里用包内其余类证明扫描生效)
		assertTrue(lines.contains(SqlToyRegistrationProbe.fullReflectionLine(StaffDocVO.class.getName())),
				"native-reflection-packages 应登记包内的 StaffDocVO");
		assertTrue(lines.contains(SqlToyRegistrationProbe.fullReflectionLine(StatusCountVO.class.getName())),
				"native-reflection-packages 应登记包内的 StatusCountVO");
	}
}
