package org.sagacity.sqltoy.support;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.translate.TranslateManager;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;

/**
 * translateFetchFailPolicy=warn 或缓存未配置时 getCacheData 返回 null,
 * getTranslateCache 必须按空缓存处理而不是 NPE。
 */
public class TranslateCacheNullGuardTest {

	private static class Dao extends SqlToyDaoSupport {
		List<Object> translate(String cacheName) {
			return getTranslateCache(cacheName, null, Object.class);
		}
	}

	@Test
	public void nullCacheDataReturnsEmptyList() throws Exception {
		SqlToyContext context = new SqlToyContext();
		Field field = SqlToyContext.class.getDeclaredField("translateManager");
		field.setAccessible(true);
		field.set(context, new TranslateManager() {
			@Override
			public TranslateConfigModel getCacheConfig(String cacheName) {
				return new TranslateConfigModel();
			}

			@Override
			public HashMap<String, Object[]> getCacheData(String cacheName, String cacheType) {
				return null;
			}
		});
		Dao dao = new Dao();
		dao.setSqlToyContext(context);
		assertTrue(dao.translate("warnPolicyCache").isEmpty(), "null 缓存应返回空集合,不得 NPE");
	}
}
