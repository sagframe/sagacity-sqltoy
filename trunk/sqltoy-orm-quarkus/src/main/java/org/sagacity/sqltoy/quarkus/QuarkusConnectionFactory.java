package org.sagacity.sqltoy.quarkus;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;

import javax.sql.DataSource;

import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.integration.ConnectionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Status;
import jakarta.transaction.Synchronization;
import jakarta.transaction.TransactionManager;
import jakarta.transaction.TransactionSynchronizationRegistry;

/**
 * @project sagacity-sqltoy
 * @description 事务感知的连接工厂(对齐 Spring 的 DataSourceUtils / Solon 的 TranUtils 角色):
 *              事务激活时,同一数据源在同一事务内复用同一连接并随事务提交/回滚统一回收; 非事务场景直开直关。连接的物理获取与事务
 *              enlistment 由 Agroal 完成。
 *              <li>事务内连接以 DataSource 实例身份为 key 存入
 *              TransactionSynchronizationRegistry, 并注册 interposed 同步:提交路径在
 *              beforeCompletion 归还(先于两阶段提交, 消除 agroal "Closing open
 *              connection(s) prior to commit" 告警);回滚路径仅触发
 *              afterCompletion,在此兜底归还(连接关闭幂等)</li>
 *              <li>update 2026-12-05
 *              按事务状态分流:事务已标记回滚(rollback-only)时只复用本事务已登记的连接, 否则抛出明确的
 *              DataAccessException —— rollback-only 事务不允许再征用新连接(Agroal 在
 *              getConnection 处即拒绝 enlist,Narayana 的 TSR 也会拒绝
 *              registerInterposedSynchronization),
 *              原先统一走"取新连接+注册同步"会抛出与真实原因无关的泛化异常;需要继续执行请使用 REQUIRES_NEW</li>
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@ApplicationScoped
public class QuarkusConnectionFactory implements ConnectionFactory {

	private static final Logger logger = LoggerFactory.getLogger(QuarkusConnectionFactory.class);

	@Inject
	TransactionSynchronizationRegistry synchronizationRegistry;

	@Inject
	TransactionManager transactionManager;

	@Override
	public Connection getConnection(DataSource dataSource) {
		Objects.requireNonNull(dataSource, "dataSource must not be null");
		final int status = transactionStatus();
		final DataSourceKey key = new DataSourceKey(dataSource);
		try {
			if (status == Status.STATUS_ACTIVE) {
				Connection existing = null;
				try {
					existing = (Connection) synchronizationRegistry.getResource(key);
				} catch (RuntimeException e) {
					// 状态刚变为完成阶段(事务已结束):按无事务处理
					existing = null;
				}
				// 已在事务完成阶段被归还的连接不再复用(其余同步回调在 beforeCompletion 之后再次取连接的场景)
				if (existing != null && !existing.isClosed()) {
					return existing;
				}
				Connection connection = dataSource.getConnection();
				try {
					// 先注册清理再登记资源:注册失败时不会在 TSR 留下"有连接、无清理回调"的半登记状态
					synchronizationRegistry.registerInterposedSynchronization(new ConnectionCleanup(connection));
					synchronizationRegistry.putResource(key, connection);
				} catch (RuntimeException e) {
					closeQuietly(connection);
					throw new DataAccessException(
							"failed to enlist the jdbc connection into the current JTA transaction", e);
				}
				return connection;
			}
			if (status == Status.STATUS_MARKED_ROLLBACK) {
				// rollback-only 事务不能再征用新连接(Agroal 在 getConnection 处拒绝 enlist,Narayana 的 TSR
				// 也会拒绝注册同步);本事务已登记的连接仍可复用,读写最终随事务回滚(失败后的补偿/审计场景)
				Connection existing;
				try {
					existing = (Connection) synchronizationRegistry.getResource(key);
				} catch (RuntimeException e) {
					// 状态刚被完成(事务已结束):按无事务处理
					return dataSource.getConnection();
				}
				if (existing != null && !existing.isClosed()) {
					return existing;
				}
				throw new DataAccessException("cannot obtain a new JDBC connection for the current JTA transaction: "
						+ "the transaction is marked rollback-only; sqltoy can only reuse a connection already "
						+ "enlisted in it. Execute the operation in an independent transaction (REQUIRES_NEW) "
						+ "or before the rollback-only mark");
			}
			if (status == Status.STATUS_PREPARING || status == Status.STATUS_PREPARED
					|| status == Status.STATUS_COMMITTING || status == Status.STATUS_ROLLING_BACK) {
				// 事务完成阶段(两阶段提交进行中/回滚进行中):既不能 enlist 新连接,也不应在已 prepared 的连接上继续执行 SQL
				throw new DataAccessException("cannot execute SQL for the current JTA transaction: it is already "
						+ "preparing/committing/rolling-back (status=" + status + ")");
			}
			return dataSource.getConnection();
		} catch (SQLException e) {
			throw new IllegalStateException("failed to obtain jdbc connection from " + dataSource, e);
		}
	}

	@Override
	public void releaseConnection(Connection connection, DataSource dataSource) {
		if (connection == null) {
			return;
		}
		// 仅当前事务托管(登记在 TSR 中)的连接交由 ConnectionCleanup 统一回收;其余直接关闭——
		// 按连接身份而非当前事务状态判定,避免获取/释放之间事务状态变化导致漏关泄漏
		if (isManagedByCurrentTransaction(connection, dataSource)) {
			return;
		}
		closeQuietly(connection);
	}

	private boolean isManagedByCurrentTransaction(Connection connection, DataSource dataSource) {
		if (dataSource == null) {
			return false;
		}
		// update 2026-12-06 状态短路:TSR 仅在 ACTIVE/MARKED_ROLLBACK 下可查询,其余状态下查询会抛
		// IllegalStateException;先按状态判断,避免无事务(释放连接占绝大多数)场景每次都构造并捕获异常
		final int status = transactionStatus();
		if (status != Status.STATUS_ACTIVE && status != Status.STATUS_MARKED_ROLLBACK) {
			return false;
		}
		try {
			return synchronizationRegistry.getResource(new DataSourceKey(dataSource)) == connection;
		} catch (Exception e) {
			// 事务恰在完成阶段等场景按非托管处理:agroal 对已 enlist 连接的物理归还延迟到事务完成后,提前 close 安全
			return false;
		}
	}

	/**
	 * @return 当前线程 JTA 事务状态;事务管理器不可用/查询失败时返回 {@link Status#STATUS_UNKNOWN}
	 */
	private int transactionStatus() {
		try {
			return transactionManager.getStatus();
		} catch (Exception e) {
			return Status.STATUS_UNKNOWN;
		}
	}

	private void closeQuietly(Connection connection) {
		try {
			connection.close();
		} catch (SQLException e) {
			logger.debug("close connection failed: {}", e.getMessage());
		}
	}

	/**
	 * 以 DataSource 实例身份作为事务资源 key:同一数据源在同一事务内复用同一连接
	 */
	private static final class DataSourceKey {

		private final DataSource dataSource;

		DataSourceKey(DataSource dataSource) {
			this.dataSource = dataSource;
		}

		@Override
		public boolean equals(Object obj) {
			return obj instanceof DataSourceKey other && other.dataSource == dataSource;
		}

		@Override
		public int hashCode() {
			return System.identityHashCode(dataSource);
		}
	}

	/**
	 * 事务完成前(beforeCompletion)归还连接池——agroal 在事务完成阶段自行处理提交/回滚, 先归还可消除 "Closing open
	 * connection(s) prior to commit" 关闭时序告警
	 */
	private static final class ConnectionCleanup implements Synchronization {

		private final Connection connection;

		ConnectionCleanup(Connection connection) {
			this.connection = connection;
		}

		@Override
		public void beforeCompletion() {
			close();
		}

		@Override
		public void afterCompletion(int status) {
			// 防御性兜底(正常路径已在 beforeCompletion 归还;连接关闭幂等)
			close();
		}

		private void close() {
			try {
				connection.close();
			} catch (Exception e) {
				logger.debug("close transactional connection failed: {}", e.getMessage());
			}
		}
	}
}
