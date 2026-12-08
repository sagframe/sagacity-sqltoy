package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

/**
 * SqlUtil.closeQuietly / rollbackQuietly:关闭失败不向外抛。
 */
public class SqlUtilCloseQuietlyTest {

	@Test
	public void closeQuietlySwallowsCloseFailure() {
		AutoCloseable boom = () -> {
			throw new SQLException("close failed");
		};
		assertDoesNotThrow(() -> SqlUtil.closeQuietly(null, boom, null));
	}

	/** rs.close 失败不能跳过后续 pst.close(本次收口的核心回归点)。 */
	@Test
	public void closeQuietlyContinuesAfterFailure() {
		AtomicBoolean closed = new AtomicBoolean(false);
		AutoCloseable boom = () -> {
			throw new SQLException("rs close failed");
		};
		AutoCloseable ok = () -> closed.set(true);
		assertDoesNotThrow(() -> SqlUtil.closeQuietly(boom, ok));
		assertTrue(closed.get(), "前一个资源关闭失败后仍应继续关闭后续资源");
	}

	@Test
	public void closeQuietlyClosesSuccessfully() {
		AtomicBoolean closed = new AtomicBoolean(false);
		AutoCloseable ok = () -> closed.set(true);
		SqlUtil.closeQuietly(ok);
		assertTrue(closed.get());
	}

	@Test
	public void closeQuietlySwallowsConnectionCloseFailure() {
		Connection boom = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class[] { Connection.class }, (proxy, method, args) -> {
					if ("close".equals(method.getName())) {
						throw new SQLException("connection close failed");
					}
					if (method.getReturnType() == boolean.class) {
						return false;
					}
					if (method.getReturnType() == int.class) {
						return 0;
					}
					return null;
				});
		assertDoesNotThrow(() -> SqlUtil.closeQuietly(boom));
	}

	@Test
	public void rollbackQuietlySwallowsFailure() {
		Connection boom = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class[] { Connection.class }, (proxy, method, args) -> {
					if ("rollback".equals(method.getName())) {
						throw new SQLException("rollback failed");
					}
					if (method.getReturnType() == boolean.class) {
						return false;
					}
					if (method.getReturnType() == int.class) {
						return 0;
					}
					return null;
				});
		assertDoesNotThrow(() -> SqlUtil.rollbackQuietly(boom));
		assertDoesNotThrow(() -> SqlUtil.rollbackQuietly(null));
	}
}
