package org.sagacity.sqltoy.translate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.FieldTranslate;
import org.sagacity.sqltoy.config.model.Translate;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.support.SqlToyDaoSupport;
import org.sagacity.sqltoy.translate.cache.impl.FIFODynamicFetchCacheManager;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;

class DynamicTranslationConcurrencyTest {

	@Test
	void concurrentCacheHitsAndTranslationValidationCompleteWithoutIteratorFailure() throws Exception {
		SqlToyContext context = new SqlToyContext();
		FIFODynamicFetchCacheManager cacheManager = new FIFODynamicFetchCacheManager();
		context.setDynamicFecthCacheManager(cacheManager);
		TranslateConfigModel config = new TranslateConfigModel();
		config.setCache("staff");
		config.setDynamicCache(true);
		config.setKeepAlive(-1);
		config.setDynamicCacheInitSize(1000);
		config.setDynamicCacheMaxSize(1000);
		HashMap<String, Object[]> cache = cacheManager.getDynamicCache(config, null);
		for (int i = 0; i < 1000; i++) {
			cache.put(Integer.toString(i), new Object[] { i, "staff-" + i });
		}
		TranslateManager manager = new TranslateManager();
		IgnoreKeyCaseMap<String, TranslateConfigModel> models = new IgnoreKeyCaseMap<>();
		models.put("staff", config);
		setField(manager, "translateMap", models);
		setField(manager, "sqlToyContext", context);
		HashMap<String, FieldTranslate> fields = fields(1);
		AtomicBoolean running = new AtomicBoolean(true);
		CountDownLatch started = new CountDownLatch(4);
		ExecutorService pool = Executors.newFixedThreadPool(4);
		List<Future<?>> readers = new ArrayList<>();
		try {
			for (int worker = 0; worker < 4; worker++) {
				final int offset = worker;
				readers.add(pool.submit(() -> {
					started.countDown();
					int index = offset;
					while (running.get()) {
						cache.get(Integer.toString(index++ % 1000));
					}
				}));
			}
			assertTrue(started.await(5, TimeUnit.SECONDS));
			for (int i = 0; i < 100_000; i++) {
				assertEquals(1, manager.getTranslates(fields).size());
			}
			assertThrows(IllegalArgumentException.class, () -> manager.getTranslates(fields(2)));
		} finally {
			running.set(false);
			pool.shutdown();
			for (Future<?> reader : readers) {
				reader.get(5, TimeUnit.SECONDS);
			}
			cacheManager.destroy();
		}
	}

	private HashMap<String, FieldTranslate> fields(int index) {
		FieldTranslate field = new FieldTranslate();
		field.colName = "staff_name";
		field.put(new Translate("staff").setColumn("staff_name").setIndex(index));
		HashMap<String, FieldTranslate> fields = new HashMap<>();
		fields.put("staff_name", field);
		return fields;
	}

	@Test
	void concurrentHitsAllowDaoCacheListingAndKeyLookup() throws Exception {
		SqlToyContext context = new SqlToyContext();
		FIFODynamicFetchCacheManager cacheManager = new FIFODynamicFetchCacheManager();
		context.setDynamicFecthCacheManager(cacheManager);
		TranslateConfigModel model = new TranslateConfigModel();
		model.setCache("staff");
		model.setDynamicCache(true);
		model.setKeepAlive(-1);
		model.setProperties(new String[] { "id", "name" });
		HashMap<String, Object[]> cache = cacheManager.getDynamicCache(model, null);
		for (int i = 0; i < 1000; i++) {
			cache.put(Integer.toString(i), new Object[] { Integer.toString(i), "staff-" + i });
		}
		TranslateManager manager = context.getTranslateManager();
		IgnoreKeyCaseMap<String, TranslateConfigModel> models = new IgnoreKeyCaseMap<>();
		models.put("staff", model);
		setField(manager, "translateMap", models);
		setField(manager, "sqlToyContext", context);
		CacheDao dao = new CacheDao();
		dao.setSqlToyContext(context);
		AtomicBoolean running = new AtomicBoolean(true);
		ExecutorService pool = Executors.newSingleThreadExecutor();
		CountDownLatch started = new CountDownLatch(1);
		Future<?> reader = pool.submit(() -> {
			started.countDown();
			int index = 0;
			while (running.get()) {
				cache.get(Integer.toString(index++ % 1000));
			}
		});
		try {
			assertTrue(started.await(5, TimeUnit.SECONDS));
			for (int i = 0; i < 100; i++) {
				assertEquals(1000, dao.rows().size());
				assertEquals("staff-9", cache.get("9")[1]);
			}
		} finally {
			running.set(false);
			pool.shutdown();
			reader.get(5, TimeUnit.SECONDS);
			cacheManager.destroy();
		}
	}

	private static class CacheDao extends SqlToyDaoSupport {
		List<?> rows() {
			return getTranslateCache("staff", null, java.util.Map.class);
		}
	}

	private void setField(TranslateManager manager, String name, Object value) throws Exception {
		Field field = TranslateManager.class.getDeclaredField(name);
		field.setAccessible(true);
		field.set(manager, value);
	}
}
