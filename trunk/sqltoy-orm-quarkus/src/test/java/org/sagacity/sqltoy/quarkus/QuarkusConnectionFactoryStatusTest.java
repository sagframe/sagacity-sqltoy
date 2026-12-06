package org.sagacity.sqltoy.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.util.concurrent.atomic.AtomicInteger;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.exception.DataAccessException;

import jakarta.transaction.Status;
import jakarta.transaction.TransactionManager;

/**
 * 事务完成阶段取连接的拦截口径:PREPARING/PREPARED/COMMITTING/ROLLING_BACK 一律拒绝,
 * 且必须在向 DataSource 取连接之前拒绝(这些状态下 Agroal 无法 enlist,取到的连接是游离连接)
 */
public class QuarkusConnectionFactoryStatusTest {

	private static TransactionManager transactionManagerWithStatus(int status) {
		return (TransactionManager) Proxy.newProxyInstance(TransactionManager.class.getClassLoader(),
				new Class<?>[] { TransactionManager.class }, (proxy, method, args) -> {
					if ("getStatus".equals(method.getName())) {
						return status;
					}
					throw new UnsupportedOperationException(method.getName());
				});
	}

	private static DataSource countingDataSource(AtomicInteger counter) {
		Connection connection = (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(),
				new Class<?>[] { Connection.class }, (proxy, method, args) -> {
					if ("isClosed".equals(method.getName())) {
						return Boolean.FALSE;
					}
					if ("close".equals(method.getName())) {
						return null;
					}
					throw new UnsupportedOperationException(method.getName());
				});
		return (DataSource) Proxy.newProxyInstance(DataSource.class.getClassLoader(),
				new Class<?>[] { DataSource.class }, (proxy, method, args) -> {
					if ("getConnection".equals(method.getName())) {
						counter.incrementAndGet();
						return connection;
					}
					throw new UnsupportedOperationException(method.getName());
				});
	}

	private static QuarkusConnectionFactory factoryWithStatus(int status) {
		QuarkusConnectionFactory factory = new QuarkusConnectionFactory();
		factory.transactionManager = transactionManagerWithStatus(status);
		return factory;
	}

	@Test
	public void completionPhaseStatusesAreRejectedBeforeTakingConnection() {
		int[] statuses = { Status.STATUS_PREPARING, Status.STATUS_PREPARED, Status.STATUS_COMMITTING,
				Status.STATUS_ROLLING_BACK };
		for (int status : statuses) {
			AtomicInteger counter = new AtomicInteger();
			QuarkusConnectionFactory factory = factoryWithStatus(status);
			DataAccessException error = assertThrows(DataAccessException.class,
					() -> factory.getConnection(countingDataSource(counter)), "status=" + status + " 应被拒绝");
			assertTrue(error.getMessage().contains("status=" + status), "异常应带上真实状态: " + error.getMessage());
			assertEquals(0, counter.get(), "status=" + status + " 不得先向 DataSource 取连接再拒绝");
		}
	}

	@Test
	public void noTransactionStatusStillTakesPlainConnection() {
		AtomicInteger counter = new AtomicInteger();
		QuarkusConnectionFactory factory = factoryWithStatus(Status.STATUS_NO_TRANSACTION);
		factory.getConnection(countingDataSource(counter));
		assertEquals(1, counter.get(), "无事务场景应直开连接,不受完成阶段拦截影响");
	}
}