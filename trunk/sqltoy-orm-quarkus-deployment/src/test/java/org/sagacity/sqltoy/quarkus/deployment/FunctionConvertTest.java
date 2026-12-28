package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfo;
import org.sagacity.sqltoy.quarkus.deployment.extension.UpperFunction;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description function-converts 配置应用内函数类的验证:函数类位于应用自身(Quarkus 下在子加载器), core
 *              经多加载器解析(优先 TCCL)加载并实例化;同时验证构建期把该类登记进 native 反射清单。 配置保留 default
 *              以不影响内置函数转换。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(FunctionConvertTest.FunctionConvertProfile.class)
public class FunctionConvertTest implements RealDbBackedTest {

	public static class FunctionConvertProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("quarkus.sqltoy.function-converts", "default," + UpperFunction.class.getName());
		}
	}

	@Inject
	LightDao lightDao;

	@Test
	public void appProvidedFunctionClassIsLoadedAndApplied() {
		lightDao.save(new StaffInfo("FN-1", "abc", 1));
		try {
			long before = UpperFunction.wrappedCount();
			String upper = lightDao.getValue(
					"select sqltoy_upper(staff_name) from sqltoy_staff_info where staff_id = 'FN-1'", null,
					String.class);
			assertEquals("ABC", upper, "应用内函数类应把 sqltoy_upper 转换为 upper");
			assertTrue(UpperFunction.wrappedCount() > before, "应用内函数类应被加载并实际参与转换");
		} finally {
			lightDao.deleteByIds(StaffInfo.class, "FN-1");
		}
	}

	@Test
	public void appProvidedFunctionClassIsRegisteredForNative() throws IOException {
		List<String> lines = SqlToyRegistrationProbe.readLines();
		String expected = SqlToyRegistrationProbe.fullReflectionLine(UpperFunction.class.getName());
		assertTrue(lines.contains(expected), "function-converts 配置的应用内函数类应登记 native 反射: " + expected);
	}
}
