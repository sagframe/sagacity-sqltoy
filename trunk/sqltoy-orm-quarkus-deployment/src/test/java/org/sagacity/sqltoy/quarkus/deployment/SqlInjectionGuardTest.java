package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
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
 * @description quarkus.sqltoy.sql-injection-regexes 覆盖内置注入校验关键字的验证:自定义正则注入进
 *              SqlUtil 注入关键字表后,sql.xml 中 level="SQL_KEYWORD" 的
 *              &lt;sql-injection&gt; 参数过滤器按该正则校验参数值——命中即拒绝并给出明确信息,干净值不受影响
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(SqlInjectionGuardTest.InjectionRegexProfile.class)
public class SqlInjectionGuardTest implements RealDbBackedTest {

	public static class InjectionRegexProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("quarkus.sqltoy.sql-injection-regexes[0]", "(?i)drop\\s+table");
		}
	}

	@Inject
	LightDao lightDao;

	/**
	 * 沿异常因果链查找标记文本(sqltoy 可能把过滤异常包进 DataAccessException)
	 */
	private static String causeChainMessage(Throwable throwable) {
		StringBuilder messages = new StringBuilder();
		for (Throwable current = throwable; current != null; current = current.getCause()) {
			if (current.getMessage() != null) {
				messages.append(current.getMessage()).append('\n');
			}
		}
		return messages.toString();
	}

	@Test
	public void cleanParamPassesAndReturnsMatchedRow() {
		lightDao.save(new StaffInfo("INJ-1", "注入校验甲", 1));
		Map<String, Object> params = Map.of("staffName", "注入校验甲");
		List<StaffInfoVO> rows = lightDao.find("quarkus_injection_check", params, StaffInfoVO.class);
		assertEquals(1, rows.size());
		assertEquals("INJ-1", rows.get(0).getStaffId());
		lightDao.deleteByIds(StaffInfo.class, "INJ-1");
	}

	@Test
	public void injectionSignatureIsRejected() {
		Map<String, Object> params = Map.of("staffName", "x'; drop table sqltoy_staff_info--");
		RuntimeException e = assertThrows(RuntimeException.class,
				() -> lightDao.find("quarkus_injection_check", params, StaffInfoVO.class));
		assertTrue(causeChainMessage(e).contains("failed the sql injection validation"),
				"应命中注入校验并拒绝,实际: " + causeChainMessage(e));
		// 拒绝发生在过滤阶段,数据未被破坏
		assertTrue(lightDao.getValue("select count(1) from sqltoy_staff_info", null, Long.class).intValue() >= 0);
	}
}
