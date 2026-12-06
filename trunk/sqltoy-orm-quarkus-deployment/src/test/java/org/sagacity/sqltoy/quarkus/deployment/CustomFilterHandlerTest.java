package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfo;
import org.sagacity.sqltoy.quarkus.deployment.vo.StaffInfoVO;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description custom-filter-handler 自定义参数过滤器验证:配置的实现类把参数值转大写后再参与查询
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(CustomFilterHandlerTest.HandlerProfile.class)
public class CustomFilterHandlerTest implements RealDbBackedTest {

	public static class HandlerProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("quarkus.sqltoy.custom-filter-handler",
					"org.sagacity.sqltoy.quarkus.deployment.extension.UpperParamFilterHandler");
		}
	}

	@Inject
	LightDao lightDao;

	@Test
	public void customHandlerTransformsParamBeforeQuery() {
		// 落库存大写形态,查询参数为小写:过滤器应把参数转大写后命中
		lightDao.save(new StaffInfo("CH-1", "UPPER:PROCESSED", 1));
		try {
			Map<String, Object> params = Map.of("staffName", "upper:processed");
			List<StaffInfoVO> rows = lightDao.find("quarkus_custom_handler", params, StaffInfoVO.class);
			assertEquals(1, rows.size());
			assertEquals("CH-1", rows.get(0).getStaffId());
		} finally {
			lightDao.deleteByIds(StaffInfo.class, "CH-1");
		}
	}

	@Test
	public void customHandlerOnlyAffectsConfiguredStatement() {
		// 过滤器是语句级的:未声明 custom-handler 的语句参数不被转换
		lightDao.save(new StaffInfo("CH-2", "upper:direct", 1));
		try {
			List<StaffInfoVO> rows = lightDao.find(
					"select staff_id from sqltoy_staff_info where staff_name = :staffName",
					Map.of("staffName", "upper:direct"), StaffInfoVO.class);
			assertEquals(1, rows.size(), "未配置过滤器的语句应按原始参数值查询");
			assertTrue(lightDao.find("quarkus_custom_handler", Map.of("staffName", "upper:direct"), StaffInfoVO.class)
					.isEmpty(), "小写值未经转换不应命中");
		} finally {
			lightDao.deleteByIds(StaffInfo.class, "CH-2");
		}
	}
}
