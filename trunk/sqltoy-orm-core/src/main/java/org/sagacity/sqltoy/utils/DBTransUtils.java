package org.sagacity.sqltoy.utils;

import java.sql.Connection;

import javax.sql.DataSource;

import org.sagacity.sqltoy.callback.TransactionHandler;
import org.sagacity.sqltoy.exception.DataAccessException;

import com.alibaba.ttl.TransmittableThreadLocal;

/**
 * 提供一个简易的事务控制器，供非spring等框架下使用或测试
 * <p>
 * update 2026-12-15 IoTDB 表模型无多语句事务语义,doTrans 会在执行回调前识别并拒绝,
 * 不会产生"回调已写入但回滚无效"的静默结果。
 * </p>
 * 
 * @author zhongxuchen
 *
 */
public class DBTransUtils {
	// 通过ThreadLocal 来保存线程数据
	private static ThreadLocal<Connection> threadLocal = new TransmittableThreadLocal<Connection>();

	/**
	 * 执行事务
	 * 
	 * @param dataSource
	 * @param transactionHandler
	 * @return
	 * @throws DataAccessException
	 */
	public static Object doTrans(DataSource dataSource, TransactionHandler transactionHandler)
			throws DataAccessException {
		Connection conn = null;
		try {
			// 获取连接，设置自动提交为false
			conn = dataSource.getConnection();
			// update 2026-12-15 IoTDB 表模型无多语句事务:在执行业务回调前明确拒绝,
			// 避免回调已写入后回滚无效(驱动 commit/rollback 不提供回滚语义)
			if (DataSourceUtils.getDBType(conn) == DataSourceUtils.DBType.IOTDB) {
				throw new UnsupportedOperationException(
						"IoTDB 表模型不支持多语句事务,DBTransUtils.doTrans 无法提供回滚;外部事务管理器(如 Spring 声明式事务)同样无法让该库的多语句操作具备回滚语义,请改为单条 SQL 或显式编排!");
			}
			conn.setAutoCommit(false);
			// 将连接放入当前线程，供后续业务通过现场获取连接，参见SimpleConnectFactory里面逻辑
			threadLocal.set(conn);
			// 通过反调具体执行开发者的业务逻辑，里面是一个代码块，可以是多次lightDao的操作行为
			Object result = transactionHandler.doTrans();
			// 提交
			conn.commit();
			return result;
		} catch (Exception e) {
			// 发生异常，事务回滚(安静关闭,失败仅 debug)
			SqlUtil.rollbackQuietly(conn);
			throw new DataAccessException(e);
		} finally {
			// 关闭连接(安静关闭,失败仅 debug)
			SqlUtil.closeQuietly(conn);
			// 清除掉当前线程中的连接，这个非常关键
			threadLocal.remove();
		}
	}

	/**
	 * 获取当前线程下的连接
	 * 
	 * @return
	 */
	public static Connection getCurrentConnection() {
		return threadLocal.get();
	}
}
