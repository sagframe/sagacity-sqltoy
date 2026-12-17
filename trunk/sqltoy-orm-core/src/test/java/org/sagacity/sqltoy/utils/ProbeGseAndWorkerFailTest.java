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
import org.sagacity.sqltoy.SqlToyThreadDataHolder;
import org.sagacity.sqltoy.dialect.utils.DialectExtUtils;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.plugins.id.impl.SnowflakeIdGenerator;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.SnowflakeIdWorker;

/**
 * DB2 GSE 探测失败按版本回落(11.5及以下偏TRUE保GSE形态、12.1起偏FALSE保内置形态)；
 * 下游 db2GeomFromTextWrap 分派回归；workerId 初始化失败抛异常并回滚半初始化。
 */
public class ProbeGseAndWorkerFailTest {

	@AfterEach
	public void restoreWorker() throws Exception {
		SqlToyConstants.restoreDefaultWorkerAndDataCenterId();
		SnowflakeIdGenerator.resetWorker();
		clearSnowflakeWorkerProp();
		SqlToyThreadDataHolder.setDBProfile(null);
	}

	/**
	 * 探测瞬时失败:回落方向随版本。11.5(仅GSE)→TRUE 保 db2gse 形态(修复永久缓存FALSE致11.5空间写入持续-440);
	 * 12.1(内置可用)→FALSE;版本未知(-1)→TRUE 保历史GSE默认;非db2→null。
	 */
	@Test
	public void probeDB2GseSchemaFailureFallsBackByVersion() throws Exception {
		Method probe = DataSourceUtils.class.getDeclaredMethod("probeDB2GseSchema", Connection.class, int.class,
				int.class);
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
		// 11.5 及以下:仅 GSE,异常回落 TRUE(关键回归修复点)
		assertEquals(Boolean.TRUE, probe.invoke(null, boom, DBType.DB2, 11));
		// 版本未知:回落 GSE 默认 TRUE
		assertEquals(Boolean.TRUE, probe.invoke(null, boom, DBType.DB2, -1));
		// 12.1 起:内置可用,异常回落 FALSE(保留原修复意图,避免无GSE误用db2gse致-408)
		assertEquals(Boolean.FALSE, probe.invoke(null, boom, DBType.DB2, 12));
		// 非 db2:与版本无关,恒 null
		assertNull(probe.invoke(null, boom, DBType.MYSQL, 12));
	}

	/** 探测成功但 GSE 确不存在(rs.next()=false):与版本无关,恒 FALSE(区别于"探测失败")。 */
	@Test
	public void probeDB2GseSchemaAbsentReturnsFalse() throws Exception {
		Method probe = DataSourceUtils.class.getDeclaredMethod("probeDB2GseSchema", Connection.class, int.class,
				int.class);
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
		assertEquals(Boolean.FALSE, probe.invoke(null, empty, DBType.DB2, 12));
		assertEquals(Boolean.FALSE, probe.invoke(null, empty, DBType.DB2, 11));
	}

	/**
	 * 下游分派回归:11.5 GSE存在(探测成功或异常回落TRUE)→db2gse形态;11.5 探测FALSE→非限定(11.5不存在该函数,
	 * 故修复后异常不再落FALSE);12 内置可用→非限定cast形态。锁定 P1-C 修复的端到端分派方向。
	 */
	@Test
	public void db2GeomFromTextWrapDispatchesGseFormFor115() {
		assertEquals("db2gse.ST_GeomFromText(?,0)", wrapFor(11, Boolean.TRUE));
		assertEquals("db2gse.ST_GeomFromText(?,0)", wrapFor(11, null));
		assertEquals("ST_GeomFromText(?,0)", wrapFor(11, Boolean.FALSE));
		assertEquals("ST_GeomFromText(cast(? as CLOB),0)", wrapFor(12, Boolean.FALSE));
		assertEquals("db2gse.ST_GeomFromText(cast(? as CLOB),0)", wrapFor(12, Boolean.TRUE));
	}

	private static String wrapFor(int majorVersion, Boolean hasGse) {
		DBProfile profile = new DBProfile("jdbc:db2://localhost:50000/testdb", "db2", DBType.DB2, "DB2", majorVersion,
				null, hasGse, false);
		SqlToyThreadDataHolder.setDBProfile(profile);
		return DialectExtUtils.db2GeomFromTextWrap(null);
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