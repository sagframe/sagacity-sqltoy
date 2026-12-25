package org.sagacity.sqltoy.translate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicReference;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.integration.impl.SimpleConnectionFactory;
import org.sagacity.sqltoy.translate.model.CacheCheckResult;
import org.sagacity.sqltoy.translate.model.CheckerConfigModel;
import org.sagacity.sqltoy.utils.DateUtil;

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

	public static class OverloadedTimeService {
		public List<Object[]> check(Date lastUpdateTime) {
			return Collections.singletonList(new Object[] { "overloadDate", lastUpdateTime.getClass().getSimpleName() });
		}

		public List<Object[]> check(LocalDateTime lastUpdateTime) {
			return Collections.singletonList(new Object[] { "overloadLdt", lastUpdateTime.toString() });
		}
	}

	public static class LocalDateTimeFirstOverloadedTimeService {
		public List<Object[]> check(LocalDateTime lastUpdateTime) {
			return Collections.singletonList(new Object[] { "overloadLdt", lastUpdateTime.toString() });
		}

		public List<Object[]> check(Date lastUpdateTime) {
			return Collections.singletonList(new Object[] { "overloadDate", lastUpdateTime.getClass().getSimpleName() });
		}
	}

	public static class AmbiguousOverloadTimeService {
		public List<Object[]> check(String notTime) {
			return Collections.singletonList(new Object[] { "string", notTime });
		}

		public List<Object[]> check(LocalDateTime lastUpdateTime) {
			return Collections.singletonList(new Object[] { "ldt", lastUpdateTime.toString() });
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

	@Test
	public void serviceCheckKeepsTimestampWhenOverloadsHaveDifferentFirstParamTypes() throws Exception {
		CheckerConfigModel checkerConfig = new CheckerConfigModel().setType("service")
				.setService("overloadedService").setMethod("check").setCache("dict").setIncrement(false);
		List<CacheCheckResult> results = TranslateFactory.doCheckWithFailure(contextWithBean("overloadedService",
				new OverloadedTimeService()), checkerConfig, CHECK_TIME);
		assertEquals("overloadDate", results.get(0).getCacheName());
		assertEquals("Timestamp", results.get(0).getCacheType());
	}

	@Test
	public void serviceCheckDispatchesWhenLocalDateTimeOverloadDeclaredFirst() throws Exception {
		CheckerConfigModel checkerConfig = new CheckerConfigModel().setType("service")
				.setService("localDateTimeFirstService").setMethod("check").setCache("dict").setIncrement(false);
		List<CacheCheckResult> results = TranslateFactory.doCheckWithFailure(
				contextWithBean("localDateTimeFirstService", new LocalDateTimeFirstOverloadedTimeService()),
				checkerConfig, CHECK_TIME);
		assertEquals("overloadLdt", results.get(0).getCacheName());
		assertEquals("2026-12-24T01:02:03", results.get(0).getCacheType());
	}

	/**
	 * update 2026-12-25 B1语义锁定:同名重载属歧义声明,首个签名(String)与检测时间实参不符时
	 * 由 getServiceData fail-fast 响亮报错(声明即契约,不做运行时重载适配)。
	 */
	@Test
	public void serviceCheckFailsLoudOnAmbiguousOverload() {
		SqlToyContext context = contextWithBean("ambiguousService", new AmbiguousOverloadTimeService());
		context.setTranslateFetchFailPolicy("fail-fast");
		CheckerConfigModel checkerConfig = new CheckerConfigModel().setType("service")
				.setService("ambiguousService").setMethod("check").setCache("dict").setIncrement(false);
		assertThrows(IllegalArgumentException.class,
				() -> TranslateFactory.doCheckWithFailure(context, checkerConfig, CHECK_TIME));
	}

	@Test
	public void sqlCheckBindsPreCheckTimeWallClockUnderCrossZone() throws Exception {
		// update 2026-12-25:JVM=UTC而default_zone=Asia/Shanghai时,watcher按框架时区墙钟生成的Timestamp
		// 经SQL检测实参转换后绑定值仍须保持08:00,不得因getTime()+util.Date二次换算偏移为16:00
		TimeZone oldTz = TimeZone.getDefault();
		String oldZoneProp = System.getProperty("sqltoy.default_zone");
		final Object[][] out = new Object[2][1];
		final Throwable[] error = new Throwable[1];
		try {
			TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
			System.setProperty("sqltoy.default_zone", "Asia/Shanghai");
			Thread worker = new Thread(() -> {
				try (Connection realConn = DriverManager
						.getConnection("jdbc:h2:mem:translate_zone_probe;DB_CLOSE_DELAY=-1", "sa", "")) {
					final AtomicReference<Object> bound = new AtomicReference<>();
					Connection connProxy = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
							new Class[] { Connection.class }, (p, m, a) -> {
								if ("prepareStatement".equals(m.getName()) && a != null && a.length > 0
										&& a[0] instanceof String) {
									PreparedStatement realPst = (PreparedStatement) m.invoke(realConn, a);
									return Proxy.newProxyInstance(getClass().getClassLoader(),
											new Class[] { PreparedStatement.class }, (p2, m2, a2) -> {
												if (a2 != null && a2.length >= 2) {
													String name = m2.getName();
													if ("setTimestamp".equals(name) || "setObject".equals(name)
															|| "setDate".equals(name) || "setTime".equals(name)) {
														bound.set(a2[1]);
													}
												}
												return m2.invoke(realPst, a2);
											});
								}
								return m.invoke(realConn, a);
							});
					DataSource ds = (DataSource) Proxy.newProxyInstance(getClass().getClassLoader(),
							new Class[] { DataSource.class }, (p, m, a) -> {
								if ("getConnection".equals(m.getName())) {
									return connProxy;
								}
								Class<?> rt = m.getReturnType();
								return rt == boolean.class ? Boolean.FALSE : (rt.isPrimitive() ? 0 : null);
							});
					SqlToyContext context = new SqlToyContext();
					context.setConnectionFactory(new SimpleConnectionFactory());
					context.setDataSourceSelector((appContext, pointDataSouce, sqlDataSourceName, injectDataSource,
							defaultDataSource) -> ds);
					Timestamp preCheck = DateUtil.getTimestamp(Instant.parse("2026-12-25T00:00:00Z").toEpochMilli());
					out[0][0] = preCheck.toString();
					CheckerConfigModel checkerConfig = new CheckerConfigModel().setType("sql")
							.setSql("select cast(? as timestamp) as cache_time where 1=0").setCache("dict");
					TranslateFactory.doCheckWithFailure(context, checkerConfig, preCheck);
					// Timestamp.toString按当前JVM默认时区渲染,须在worker内(JVM=UTC)取值后再恢复时区断言
					out[1][0] = bound.get() == null ? null : bound.get().toString();
				} catch (Throwable t) {
					error[0] = t;
				}
			});
			worker.start();
			worker.join();
		} finally {
			TimeZone.setDefault(oldTz);
			if (oldZoneProp == null) {
				System.clearProperty("sqltoy.default_zone");
			} else {
				System.setProperty("sqltoy.default_zone", oldZoneProp);
			}
		}
		if (error[0] != null) {
			if (error[0] instanceof Exception) {
				throw (Exception) error[0];
			}
			throw new AssertionError(error[0]);
		}
		assertEquals("2026-12-25 08:00:00.0", out[0][0], "watcher应按框架时区生成墙钟Timestamp");
		assertEquals("2026-12-25 08:00:00.0", out[1][0], "SQL检测时间参数应保持08:00墙钟,不得二次偏移");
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
