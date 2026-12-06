package org.sagacity.sqltoy.quarkus.deployment;

import org.sagacity.sqltoy.translate.cache.impl.TranslateEhcacheManager;

import io.quarkus.test.junit.QuarkusTest;

/**
 * @project sagacity-sqltoy
 * @description 默认 profile(quarkus.sqltoy.cache-type 未配置,取默认值 ehcache)下的缓存翻译验证
 */
@QuarkusTest
public class EhcacheTranslateCacheTest extends AbstractTranslateCacheTest {

	@Override
	protected Class<? extends TranslateEhcacheManager> expectedCacheManager() {
		return TranslateEhcacheManager.class;
	}
}
