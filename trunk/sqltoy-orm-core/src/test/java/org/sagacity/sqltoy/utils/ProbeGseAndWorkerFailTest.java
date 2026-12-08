package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.plugins.id.impl.SnowflakeIdGenerator;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.SnowflakeIdWorker;

/**
 * DB2 GSE 探测失败偏 FALSE；workerId 初始化失败抛异常并回滚半初始化。
 */
public class ProbeGseAndWorkerFailTest {

	@AfterEach
	public void restoreWorker() throws Exception {
		SqlToyConstants.restoreDefaultWorkerAndDataCenterId();
		SnowflakeIdGenerator.resetWorker();
		clearSnowflakeWorkerProp();
	}

	@Test
	public void probeDB2GseSchemaFailureReturnsFalse() throws Exception {
		Method probe = DataSourceUtils.class.getDeclaredMethod("probeDB2GseSchema", Connection.class, int.class);
		probe.setAccessible(true);
		Connection boom = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class[] { Connection.class }, (proxy, method, args) -> {
					if ("createStatement".equals(method.getName())) {
						throw new SQLException("syscat unavailable");
					}
					if (method.getReturnType() == boolean.class) {
						return false;
					}
					if (method.getReturnType() == int.class) {
						return 0;
					}
					return null;
				});
		assertEquals(Boolean.FALSE, probe.invoke(null, boom, DBType.DB2));
		assertNull(probe.invoke(null, boom, DBType.MYSQL));
	}

	@Test
	public void probeDB2GseSchemaAbsentReturnsFalse() throws Exception {
		Method probe = DataSourceUtils.class.getDeclaredMethod("probeDB2GseSchema", Connection.class, int.class);
		probe.setAccessible(true);
		Connection empty = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class[] { Connection.class }, (proxy, method, args) -> {
					if ("createStatement".equals(method.getName())) {
						return Proxy.newProxyInstance(getClass().getClassLoader(),
								new Class[] { java.sql.Statement.class }, (stProxy, stMethod, stArgs) -> {
									if ("executeQuery".equals(stMethod.getName())) {
										return Proxy.newProxyInstance(getClass().getClassLoader(),
												new Class[] { java.sql.ResultSet.class },
												(rsProxy, rsMethod, rsArgs) -> {
													if ("next".equals(rsMethod.getName())) {
														return false;
													}
													if ("close".equals(rsMethod.getName())) {
														return null;
													}
													if (rsMethod.getReturnType() == boolean.class) {
														return false;
													}
													if (rsMethod.getReturnType() == int.class) {
														return 0;
													}
													return null;
												});
									}
									if ("close".equals(stMethod.getName())) {
										return null;
									}
									if (stMethod.getReturnType() == boolean.class) {
										return false;
									}
									if (stMethod.getReturnType() == int.class) {
										return 0;
									}
									return null;
								});
					}
					if (method.getReturnType() == boolean.class) {
						return false;
					}
					if (method.getReturnType() == int.class) {
						return 0;
					}
					return null;
				});
		assertEquals(Boolean.FALSE, probe.invoke(null, empty, DBType.DB2));
	}

	@Test
	public void setWorkerInvalidPropertyThrowsAndAllowsRetry() throws Exception {
		putSnowflakeWorkerProp("not-an-int");
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> SqlToyConstants.setWorkerAndDataCenterId(null, null, null));
		assertTrue(ex.getMessage().contains("workerId"));
		assertTrue(ex.getCause() instanceof NumberFormatException);
		assertEquals(0, SqlToyConstants.WORKER_ID);
		assertEquals(0, SqlToyConstants.DATA_CENTER_ID);
		assertNull(SqlToyConstants.SERVER_ID);
		assertFalse(workerIdsInitialized());

		clearSnowflakeWorkerProp();
		SqlToyConstants.setWorkerAndDataCenterId(9, 3, null);
		assertEquals(9, SqlToyConstants.WORKER_ID);
		assertEquals(3, SqlToyConstants.DATA_CENTER_ID);
		assertTrue(workerIdsInitialized());
	}

	@Test
	public void setWorkerFailureResetsCachedSnowflakeIdWorker() throws Exception {
		SqlToyConstants.setWorkerAndDataCenterId(7, 2, null);
		SnowflakeIdGenerator.getInstance().getId("t", null, null, null, null, "Long", 19, 0);
		assertNotNull(currentIdWorker(), "先懒创建缓存 worker,模拟公共 setter 失败前已取号");

		putSnowflakeWorkerProp("not-an-int");
		assertThrows(IllegalArgumentException.class,
				() -> SqlToyConstants.setWorkerAndDataCenterId(null, null, null));
		assertNull(currentIdWorker(), "常量回滚时须同步清缓存 worker,避免仍固化旧 workerId");
		assertFalse(workerIdsInitialized());
	}

	@SuppressWarnings("unchecked")
	private static void putSnowflakeWorkerProp(String value) throws Exception {
		Field propsField = SqlToyConstants.class.getDeclaredField("sqlToyProps");
		propsField.setAccessible(true);
		Map<String, String> props = (Map<String, String>) propsField.get(null);
		props.put("sqltoy.snowflake.workerId", value);
	}

	@SuppressWarnings("unchecked")
	private static void clearSnowflakeWorkerProp() throws Exception {
		Field propsField = SqlToyConstants.class.getDeclaredField("sqlToyProps");
		propsField.setAccessible(true);
		Map<String, String> props = (Map<String, String>) propsField.get(null);
		props.remove("sqltoy.snowflake.workerId");
	}

	private static boolean workerIdsInitialized() throws Exception {
		Field field = SqlToyConstants.class.getDeclaredField("workerIdsInitialized");
		field.setAccessible(true);
		return field.getBoolean(null);
	}

	private static SnowflakeIdWorker currentIdWorker() throws Exception {
		Field field = SnowflakeIdGenerator.class.getDeclaredField("idWorker");
		field.setAccessible(true);
		return (SnowflakeIdWorker) field.get(null);
	}
}
