package org.sagacity.sqltoy.translate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;

/**
 * 翻译缓存拉取失败策略:getServiceData / TranslateFactory.getCacheData 的 fail-fast 与 warn。
 */
public class TranslateFetchFailPolicyTest {

	public static class DictService {
		public List<Object[]> loadOk(String type) {
			return Collections.singletonList(new Object[] { "k1", "v1" });
		}

		public List<Object[]> loadBoom(String type) {
			throw new IllegalStateException("boom-" + type);
		}
	}

	@Test
	public void normalizeAcceptsSynonyms() {
		assertEquals(SqlToyContext.TRANSLATE_FETCH_FAIL_POLICY_FAIL_FAST,
				SqlToyContext.normalizeTranslateFetchFailPolicy(null));
		assertEquals(SqlToyContext.TRANSLATE_FETCH_FAIL_POLICY_FAIL_FAST,
				SqlToyContext.normalizeTranslateFetchFailPolicy(" throw "));
		assertEquals(SqlToyContext.TRANSLATE_FETCH_FAIL_POLICY_WARN,
				SqlToyContext.normalizeTranslateFetchFailPolicy("LEGACY"));
		assertEquals(SqlToyContext.TRANSLATE_FETCH_FAIL_POLICY_FAIL_FAST,
				SqlToyContext.normalizeTranslateFetchFailPolicy("unknown"));
	}

	@Test
	public void getServiceDataFailFastOnMissingBean() {
		SqlToyContext context = contextWithBean("dictService", new DictService());
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> context.getServiceData("missingBean", "loadOk", new Object[] { "t" }));
		assertTrue(ex.getMessage().contains("getServiceData"));
		assertTrue(ex.getMessage().contains("missingBean"));
		assertTrue(ex.getMessage().contains("not found"));
	}

	@Test
	public void getServiceDataWarnReturnsNullOnMissingBean() {
		SqlToyContext context = contextWithBean("dictService", new DictService());
		context.setTranslateFetchFailPolicy(SqlToyContext.TRANSLATE_FETCH_FAIL_POLICY_WARN);
		assertNull(context.getServiceData("missingBean", "loadOk", new Object[] { "t" }));
	}

	@Test
	public void getServiceDataFailFastWrapsInvokeException() {
		SqlToyContext context = contextWithBean("dictService", new DictService());
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> context.getServiceData("dictService", "loadBoom", new Object[] { "t1" }));
		assertTrue(ex.getMessage().contains("dictService"));
		assertTrue(ex.getMessage().contains("loadBoom"));
		assertNotNull(ex.getCause());
		assertTrue(causeChainContains(ex, "boom-t1"), "cause 链应保留原始业务异常信息");
	}

	@Test
	public void getServiceDataWarnReturnsNullOnInvokeException() {
		SqlToyContext context = contextWithBean("dictService", new DictService());
		context.setTranslateFetchFailPolicy("soft");
		assertNull(context.getServiceData("dictService", "loadBoom", new Object[] { "t1" }));
	}

	@Test
	public void getCacheDataServiceFailFastThrows() {
		SqlToyContext context = contextWithBean("dictService", new DictService());
		TranslateConfigModel model = serviceCacheModel("dictService", "loadBoom");
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> TranslateFactory.getCacheData(context, model, "t1"));
		assertTrue(ex.getMessage().contains("sqltoy:"));
		assertTrue(ex.getMessage().contains("dictService") || ex.getMessage().contains("staffDict"));
		assertTrue(causeChainContains(ex, "boom-t1"));
	}

	@Test
	public void getCacheDataServiceWarnReturnsNull() {
		SqlToyContext context = contextWithBean("dictService", new DictService());
		context.setTranslateFetchFailPolicy(SqlToyContext.TRANSLATE_FETCH_FAIL_POLICY_WARN);
		TranslateConfigModel model = serviceCacheModel("dictService", "loadBoom");
		HashMap<String, Object[]> cache = TranslateFactory.getCacheData(context, model, "t1");
		assertNull(cache, "warn 策略下拉取失败应返回 null(与'成功但无数据'一致,不返回空 map)");
	}

	@Test
	public void getCacheDataServiceSuccessStillWorksUnderFailFast() {
		SqlToyContext context = contextWithBean("dictService", new DictService());
		TranslateConfigModel model = serviceCacheModel("dictService", "loadOk");
		HashMap<String, Object[]> cache = TranslateFactory.getCacheData(context, model, "t1");
		assertNotNull(cache);
		assertEquals(1, cache.size());
		assertTrue(cache.containsKey("k1"));
		assertEquals("v1", cache.get("k1")[1]);
	}

	@Test
	public void blankBeanNameStillReturnsNullWithoutPolicy() {
		SqlToyContext context = new SqlToyContext();
		assertNull(context.getServiceData(null, "m", new Object[] {}));
		assertNull(context.getServiceData("bean", "  ", new Object[] {}));
	}

	// ============ 辅助 ============

	private static boolean causeChainContains(Throwable ex, String fragment) {
		Throwable cur = ex;
		while (cur != null) {
			if (cur.getMessage() != null && cur.getMessage().contains(fragment)) {
				return true;
			}
			cur = cur.getCause();
		}
		return false;
	}

	private static TranslateConfigModel serviceCacheModel(String service, String method) {
		TranslateConfigModel model = new TranslateConfigModel();
		model.setCache("staffDict");
		model.setType("service");
		model.setService(service);
		model.setMethod(method);
		return model;
	}

	private static SqlToyContext contextWithBean(String beanName, Object bean) {
		final Map<String, Object> beans = new HashMap<String, Object>();
		beans.put(beanName, bean);
		SqlToyContext sqlToyContext = new SqlToyContext();
		sqlToyContext.setAppContext(new AppContext() {
			@Override
			public boolean containsBean(String name) {
				return beans.containsKey(name);
			}

			@Override
			public Object getBean(String name) {
				Object value = beans.get(name);
				if (value == null) {
					throw new IllegalArgumentException("No bean named '" + name + "'");
				}
				return value;
			}

			@Override
			public <T> T getBean(Class<T> requiredType) {
				return null;
			}

			@Override
			public <T> Map<String, T> getBeansOfType(Class<T> type) {
				return new HashMap<String, T>();
			}
		});
		return sqlToyContext;
	}
}
