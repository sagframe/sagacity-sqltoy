package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.logging.LogRecord;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfo;

import io.quarkus.test.LogCollectingTestResource;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description 启动日志健康检查(@QuarkusTest + LogCollectingTestResource):
 *              <li>quarkus.sqltoy.* 全部键被配置根识别,不产生 "Unrecognized configuration"
 *              告警</li>
 *              <li>事务提交路径无 agroal "Closing ... prior to commit" 关闭时序告警(连接在
 *              beforeCompletion 归还)</li>
 *              <li>sqltoy 出现在 "Installed features" 中(扩展被正确安装)</li>
 */
@QuarkusTest
@QuarkusTestResource(LogCollectingTestResource.class)
public class StartupLogTest implements RealDbBackedTest {

	@Inject
	LightDao lightDao;

	@Inject
	StaffTxService txService;

	@Test
	public void sqlToyConfigKeysAreAllRecognized() {
		List<LogRecord> records = LogCollectingTestResource.current().getRecords();
		assertFalse(records.isEmpty(), "应采集到启动日志");
		List<String> unrecognized = records
				.stream().map(LogCollectingTestResource::format).filter(message -> message != null
						&& message.contains("Unrecognized configuration") && message.contains("quarkus.sqltoy"))
				.toList();
		assertTrue(unrecognized.isEmpty(), "quarkus.sqltoy.* 不应出现未识别配置告警: " + unrecognized);
	}

	@Test
	public void sqlToyFeatureIsInstalled() {
		List<LogRecord> records = LogCollectingTestResource.current().getRecords();
		String features = records.stream().map(LogCollectingTestResource::format)
				.filter(message -> message != null && message.contains("Installed features")).findFirst().orElse(null);
		assertTrue(features != null && features.contains("sqltoy"), "sqltoy 应出现在已安装特性中: " + features);
	}

	@Test
	public void transactionCommitHasNoConnectionCloseTimingWarning() {
		// 触发一次真实事务提交(实体保存 + xml sql 变更),再检查日志
		txService.saveInTx("LOG-1");
		lightDao.deleteByIds(StaffInfo.class, "LOG-1");
		List<LogRecord> records = LogCollectingTestResource.current().getRecords();
		List<String> timingWarnings = records.stream().map(LogCollectingTestResource::format)
				.filter(message -> message != null && message.contains("prior to commit")).toList();
		assertTrue(timingWarnings.isEmpty(), "事务提交不应出现连接关闭时序告警: " + timingWarnings);
	}
}
