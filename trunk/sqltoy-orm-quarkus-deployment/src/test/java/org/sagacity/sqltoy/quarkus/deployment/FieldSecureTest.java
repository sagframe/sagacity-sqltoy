package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.SecureCardInfo;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description 字段加解密端到端验证:测试内生成 RSA 密钥对(密钥材料不入库),经
 *              quarkus.sqltoy.secure-public-key / secure-private-key 注入扩展配置,实体
 *              @SecureConfig/ENCRYPT 字段写入时公钥加密落库、加载时私钥解密还原
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(FieldSecureTest.FieldSecureProfile.class)
public class FieldSecureTest implements RealDbBackedTest {

	private static final String PLAIN_CARD = "6222020200112345678";

	/**
	 * 密钥对静态单次生成:getConfigOverrides 可能被构建期/运行期多次调用,必须返回同一份密钥
	 */
	private static final Map<String, String> RSA_KEY_CONFIG = generateKeyConfig();

	private static Map<String, String> generateKeyConfig() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(1024);
			KeyPair pair = generator.generateKeyPair();
			return Map.of("quarkus.sqltoy.secure-public-key",
					Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()),
					"quarkus.sqltoy.secure-private-key",
					Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));
		} catch (Exception e) {
			throw new IllegalStateException("failed to generate test rsa keys", e);
		}
	}

	public static class FieldSecureProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return RSA_KEY_CONFIG;
		}
	}

	@Inject
	LightDao lightDao;

	@Test
	public void encryptedFieldRoundTripsViaEntityLoad() {
		lightDao.save(new SecureCardInfo("SEC-1", "持卡人甲", PLAIN_CARD));
		SecureCardInfo loaded = lightDao.loadByIds(SecureCardInfo.class, "SEC-1").get(0);
		assertNotNull(loaded);
		assertEquals(PLAIN_CARD, loaded.getBankCard(), "加载时应经私钥解密还原明文");
		assertEquals("持卡人甲", loaded.getOwnerName(), "非加密字段不受影响");
	}

	@Test
	public void databaseStoresCipherTextNotPlainText() {
		lightDao.save(new SecureCardInfo("SEC-2", "持卡人乙", PLAIN_CARD));
		String stored = lightDao.getValue("select bank_card from sqltoy_secure_card_info where id = 'SEC-2'", null,
				String.class);
		assertNotNull(stored);
		assertNotEquals(PLAIN_CARD, stored, "落库的必须是密文而非明文");
		assertTrue(stored.length() != PLAIN_CARD.length(), "RSA 密文长度应不同于明文: " + stored.length());
	}
}
