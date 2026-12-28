package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.service.SqlToyCRUDService;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description 嵌入式 Redis(jedis-mock)端到端验证:内置 Lettuce 分布式 ID 生成器在应用启动后被 sqltoy
 *              懒加载 初始化,连接地址来自
 *              quarkus.sqltoy.redis.uri(测试资源注入),distribute-id-key-namespace /
 *              distribute-id-cache-expire-days 配置真实落到 Redis 计数 key;测试内用独立
 *              Lettuce 连接直查复核。
 */
@QuarkusTest
@TestProfile(RedisIdGeneratorTest.NamespaceProfile.class)
@QuarkusTestResource(EmbeddedRedisResource.class)
public class RedisIdGeneratorTest implements RealDbBackedTest {

	/**
	 * 独立 profile:启用命名空间与较短的计数 key 保留天数(验证过期时间配置)
	 */
	public static class NamespaceProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("quarkus.sqltoy.distribute-id-key-namespace", "quarkus-ns",
					"quarkus.sqltoy.distribute-id-cache-expire-days", "7");
		}
	}

	private static final String SIGNATURE = "quarkus_biz";

	private static RedisClient verifyClient;

	private static StatefulRedisConnection<String, String> verifyConnection;

	@BeforeAll
	public static void openVerificationConnection() {
		// 独立连接:绕开 sqltoy 直接复核 Redis 中的真实计数 key
		verifyClient = RedisClient.create(EmbeddedRedisResource.uri());
		verifyConnection = verifyClient.connect();
	}

	@AfterAll
	public static void closeVerificationConnection() {
		if (verifyConnection != null) {
			verifyConnection.close();
		}
		if (verifyClient != null) {
			verifyClient.shutdown();
		}
	}

	@Inject
	LightDao lightDao;

	@Inject
	SqlToyCRUDService crudService;

	@Test
	public void bizIdIncrementsOnEmbeddedRedisWithNamespace() {
		// 嵌入式 Redis 为全新实例:计数从 1 开始并连续递增
		assertEquals(1L, lightDao.generateBizId(SIGNATURE, 1));
		assertEquals(2L, lightDao.generateBizId(SIGNATURE, 1));
		// 批量预留:一次取走 5 个号段,返回区间末值
		assertEquals(7L, lightDao.generateBizId(SIGNATURE, 5));
		// CRUDService 与 LightDao 同口径
		assertEquals(8L, crudService.generateBizId(SIGNATURE, 1));
	}

	@Test
	public void counterKeyCarriesFrameworkPrefixNamespaceAndTtl() {
		assertEquals(1L, lightDao.generateBizId("quarkus_sig_ttl", 1));
		RedisCommands<String, String> sync = verifyConnection.sync();
		// 最终 key = 固定框架标签 + 命名空间 + 签名
		assertEquals("1", sync.get("SQLTOY_GL_ID:quarkus-ns:quarkus_sig_ttl"));
		long ttl = sync.ttl("SQLTOY_GL_ID:quarkus-ns:quarkus_sig_ttl");
		// distribute-id-cache-expire-days=7
		assertTrue(ttl > 0 && ttl <= TimeUnit.DAYS.toSeconds(7), "计数 key 应带 7 天过期时间, ttl=" + ttl);
		// 配置了命名空间后不使用空命名空间的历史 key
		assertNull(sync.get("SQLTOY_GL_ID:quarkus_sig_ttl"));
		// 固定框架标签保证计数 key 可按前缀检索
		assertTrue(sync.keys("SQLTOY_GL_ID:quarkus-ns:quarkus_sig_ttl").size() == 1);
	}

	@Test
	public void differentSignaturesUseIndependentCounters() {
		assertEquals(1L, lightDao.generateBizId("quarkus_sig_a", 1));
		assertEquals(1L, lightDao.generateBizId("quarkus_sig_b", 1));
		assertEquals(2L, lightDao.generateBizId("quarkus_sig_a", 1));
		RedisCommands<String, String> sync = verifyConnection.sync();
		assertEquals("2", sync.get("SQLTOY_GL_ID:quarkus-ns:quarkus_sig_a"));
		assertEquals("1", sync.get("SQLTOY_GL_ID:quarkus-ns:quarkus_sig_b"));
	}
}
