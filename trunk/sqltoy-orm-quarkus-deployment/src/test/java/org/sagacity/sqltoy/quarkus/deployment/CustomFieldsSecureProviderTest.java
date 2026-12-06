package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.SecureCardInfo;
import org.sagacity.sqltoy.quarkus.deployment.extension.Base64FieldsSecureProvider;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description fields-secure-provider 自定义提供者验证:类名装配后实体加密字段由该提供者接管
 *              (落库值为其 Base64 编码,加载还原明文)
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(CustomFieldsSecureProviderTest.ProviderProfile.class)
public class CustomFieldsSecureProviderTest implements RealDbBackedTest {

	public static class ProviderProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("quarkus.sqltoy.fields-secure-provider",
					Base64FieldsSecureProvider.class.getName());
		}
	}

	@Inject
	LightDao lightDao;

	@Test
	public void customProviderTakesOverEncryptAndDecrypt() {
		lightDao.save(new SecureCardInfo("CSP-1", "持卡人丙", "6222020000999888777"));
		String stored = lightDao.getValue("select bank_card from sqltoy_secure_card_info where id = 'CSP-1'", null,
				String.class);
		String expected = Base64.getEncoder()
				.encodeToString("6222020000999888777".getBytes(java.nio.charset.StandardCharsets.UTF_8));
		assertEquals(expected, stored, "落库值应是自定义提供者的 Base64 编码");
		assertEquals("6222020000999888777",
				lightDao.loadByIds(SecureCardInfo.class, "CSP-1").get(0).getBankCard(), "加载应经自定义提供者还原明文");
		assertNotNull(stored);
	}
}
