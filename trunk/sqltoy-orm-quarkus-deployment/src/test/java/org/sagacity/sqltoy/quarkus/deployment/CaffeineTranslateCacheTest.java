package org.sagacity.sqltoy.quarkus.deployment;

import java.util.Map;

import org.sagacity.sqltoy.quarkus.cache.QuarkusTranslateCaffeineManager;
import org.sagacity.sqltoy.translate.cache.TranslateCacheManager;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * @project sagacity-sqltoy
 * @description quarkus.sqltoy.cache-type=caffeine 下的缓存翻译验证:以独立 profile 重新启动应用,
 *              翻译缓存管理器切换为扩展内置的纯 Caffeine 实现(QuarkusTranslateCaffeineManager)
 */
@QuarkusTest
@TestProfile(CaffeineTranslateCacheTest.CaffeineProfile.class)
public class CaffeineTranslateCacheTest extends AbstractTranslateCacheTest {

	public static class CaffeineProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("quarkus.sqltoy.cache-type", "caffeine");
		}
	}

	@Override
	protected Class<? extends TranslateCacheManager> expectedCacheManager() {
		return QuarkusTranslateCaffeineManager.class;
	}
}
