package org.sagacity.sqltoy.translate;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.translate.model.CacheCheckResult;
import org.sagacity.sqltoy.translate.model.CheckerConfigModel;

/**
 * 翻译缓存变化检测(service 模式)检测时间入参兼容:
 * 存量 Date/Timestamp 形参直传 Timestamp,LocalDateTime/LocalDate 形参按类型转换。
 */
public class TranslateServiceCheckTimeArgTest {

	public static class TimeService {
		public List<Object[]> checkDate(Date lastUpdateTime) {
			return Collections.singletonList(new Object[] { "date", lastUpdateTime.getClass().getSimpleName() });
		}

		public List<Object[]> checkTimestamp(Timestamp lastUpdateTime) {
			return Collections.singletonList(new Object[] { "timestamp", lastUpdateTime.getClass().getSimpleName() });
		}

		public List<Object[]> checkLocalDateTime(LocalDateTime lastUpdateTime) {
			return Collections.singletonList(new Object[] { "ldt", lastUpdateTime.toString() });
		}

		public List<Object[]> checkLocalDate(LocalDate lastUpdateTime) {
			return Collections.singletonList(new Object[] { "ld", lastUpdateTime.toString() });
		}

		public List<Object[]> checkNullableLocalDateTime(LocalDateTime lastUpdateTime) {
			return Collections.singletonList(new Object[] { "ldtNull", String.valueOf(lastUpdateTime) });
		}
	}

	private static final Timestamp CHECK_TIME = Timestamp.valueOf("2026-12-24 01:02:03");

	@Test
	public void serviceCheckAdaptsTimestampToLocalDateTime() throws Exception {
		CacheCheckResult result = check("checkLocalDateTime");
		assertEquals("ldt", result.getCacheName());
		assertEquals("2026-12-24T01:02:03", result.getCacheType());
	}

	@Test
	public void serviceCheckAdaptsTimestampToLocalDate() throws Exception {
		CacheCheckResult result = check("checkLocalDate");
		assertEquals("ld", result.getCacheName());
		assertEquals("2026-12-24", result.getCacheType());
	}

	@Test
	public void serviceCheckKeepsTimestampForDateParameter() throws Exception {
		CacheCheckResult result = check("checkDate");
		assertEquals("date", result.getCacheName());
		assertEquals("Timestamp", result.getCacheType());
	}

	@Test
	public void serviceCheckKeepsTimestampForTimestampParameter() throws Exception {
		CacheCheckResult result = check("checkTimestamp");
		assertEquals("timestamp", result.getCacheName());
		assertEquals("Timestamp", result.getCacheType());
	}

	@Test
	public void serviceCheckPassesNullCheckTimeWithoutNpe() throws Exception {
		CheckerConfigModel checkerConfig = new CheckerConfigModel().setType("service").setService("timeService")
				.setMethod("checkNullableLocalDateTime").setCache("dict").setIncrement(false);
		List<CacheCheckResult> results = TranslateFactory.doCheckWithFailure(contextWithBean("timeService",
				new TimeService()), checkerConfig, null);
		assertEquals("ldtNull", results.get(0).getCacheName());
		assertEquals("null", results.get(0).getCacheType());
	}

	private static CacheCheckResult check(String method) throws Exception {
		CheckerConfigModel checkerConfig = new CheckerConfigModel().setType("service").setService("timeService")
				.setMethod(method).setCache("dict").setIncrement(false);
		List<CacheCheckResult> results = TranslateFactory.doCheckWithFailure(contextWithBean("timeService",
				new TimeService()), checkerConfig, CHECK_TIME);
		return results.get(0);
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