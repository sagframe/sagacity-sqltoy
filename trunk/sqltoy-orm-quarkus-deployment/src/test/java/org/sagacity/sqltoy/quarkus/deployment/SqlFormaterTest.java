package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.extension.RecordingSqlFormater;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description sql-formater 验证:配置的实现类装配进上下文,debug 打印 SQL 时经其格式化
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(SqlFormaterTest.FormaterProfile.class)
public class SqlFormaterTest implements RealDbBackedTest {

	public static class FormaterProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("quarkus.sqltoy.sql-formater", RecordingSqlFormater.class.getName(),
					"quarkus.sqltoy.debug", "true");
		}
	}

	@Inject
	LightDao lightDao;

	@Test
	public void formaterIsWiredAndUsedOnDebugPrint() {
		// 上下文只提供 setter(初始化时推入 SqlExecuteStat),可观察面为格式化调用计数
		long before = RecordingSqlFormater.formats();
		lightDao.getValue("select count(1) from sqltoy_staff_info", null, Long.class);
		assertTrue(RecordingSqlFormater.formats() > before, "debug 打印 SQL 应经配置的格式化器");
	}
}
