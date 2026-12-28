package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlExecuteStat;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.extension.RecordingFirstBizCodeTrace;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description first-biz-code-trace 验证:配置的实现类装配进 SqlExecuteStat,首调定位经其返回业务栈帧
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(FirstBizCodeTraceTest.TraceProfile.class)
public class FirstBizCodeTraceTest implements RealDbBackedTest {

	public static class TraceProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			// 首调定位在 SQL 执行报告(debug 打印)里触发,需开启 debug
			return Map.of("quarkus.sqltoy.first-biz-code-trace", RecordingFirstBizCodeTrace.class.getName(),
					"quarkus.sqltoy.debug", "true");
		}
	}

	@Inject
	LightDao lightDao;

	@Test
	public void traceIsWiredAndInvoked() {
		assertNotNull(SqlExecuteStat.firstBizCodeTrace, "first-biz-code-trace 应装配进 SqlExecuteStat");
		assertEquals(RecordingFirstBizCodeTrace.class, SqlExecuteStat.firstBizCodeTrace.getClass());
		long before = RecordingFirstBizCodeTrace.called();
		lightDao.getValue("select count(1) from sqltoy_staff_info", null, Long.class);
		assertTrue(RecordingFirstBizCodeTrace.called() > before, "执行 SQL 应触发首调定位");
		assertNotNull(SqlExecuteStat.getFirstTrace(), "应返回业务栈帧");
	}
}
