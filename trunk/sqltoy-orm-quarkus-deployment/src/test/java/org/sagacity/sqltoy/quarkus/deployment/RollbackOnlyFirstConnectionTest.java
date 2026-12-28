package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.exception.DataAccessException;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.TransactionManager;
import jakarta.transaction.Transactional;

/**
 * @project sagacity-sqltoy
 * @description rollback-only 事务内取连接的行为回归:内层 @Transactional(REQUIRED) 失败把外层事务标记为
 *              rollback-only 后,外层 catch 住继续执行。QuarkusConnectionFactory
 *              按事务状态分流——
 *              <li>本事务内尚无 sqltoy 登记连接时,不再向 rollback-only 事务征用新连接,抛明确的
 *              DataAccessException(消息含 marked rollback-only),而非 Agroal/Narayana
 *              的泛化异常</li>
 *              <li>失败前已有 sqltoy 调用(连接已登记)时,复用该连接继续执行,最终随事务一并回滚</li>
 *              <li>需要在内层失败后继续独立执行时,使用 REQUIRES_NEW</li>
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
@QuarkusTest
public class RollbackOnlyFirstConnectionTest implements RealDbBackedTest {

	private static final String COUNT_SQL = "select count(1) from sqltoy_staff_info";

	@Inject
	OuterService outer;

	@Test
	public void firstSqltoyCallInsideRollbackOnlyTransactionFailsFast() {
		runInRollbackOnlyTx(false);
		Throwable thrown = outer.getThrown();
		System.out.println("[P2-1] first sqltoy call in rollback-only tx -> "
				+ (thrown == null ? "no exception" : thrown.getClass().getName() + ": " + thrown.getMessage()));
		assertNotNull(thrown, "rollback-only 且本事务内尚无已登记连接时,首次取连接应明确失败");
		assertTrue(thrown instanceof DataAccessException, "应抛 DataAccessException,实际: " + thrown);
		assertTrue(messageContains(thrown, "marked rollback-only"), "异常消息应说明事务已标记回滚,便于定位: " + thrown);
	}

	@Test
	public void laterSqltoyCallInsideRollbackOnlyTransactionReusesConnection() {
		runInRollbackOnlyTx(true);
		Throwable thrown = outer.getThrown();
		System.out.println("[P2-1] later sqltoy call in rollback-only tx -> "
				+ (thrown == null ? "no exception" : thrown.getClass().getName() + ": " + thrown.getMessage()));
		assertNull(thrown, "事务内已登记连接时应复用,不应抛异常: " + thrown);
	}

	@Test
	public void requiresNewTransactionCanContinueAfterMarkedRollback() {
		try {
			outer.callInnerFailingThenNewTx();
		} catch (Exception expectedOnTxEnd) {
			// rollback-only 外层事务在方法返回时由拦截器抛 RollbackException,属预期
		}
		assertNull(outer.getThrown(), "REQUIRES_NEW 场景外层不应记录异常: " + outer.getThrown());
		assertNotNull(outer.getNewTxCount(), "REQUIRES_NEW 内应能独立取得连接并完成查询");
	}

	/**
	 * 外层事务已被标记 rollback-only,事务方法返回时容器按规范抛 RollbackException,属预期
	 */
	private void runInRollbackOnlyTx(boolean queryBeforeInnerFailure) {
		try {
			outer.callInnerFailingThenQuery(queryBeforeInnerFailure);
		} catch (Exception expectedOnTxEnd) {
			// 预期:rollback-only 事务不能提交(受检异常由事务拦截器运行期抛出,代理方法未声明,故按 Exception 捕获)
		}
	}

	/**
	 * 沿 cause 链匹配异常消息
	 */
	private static boolean messageContains(Throwable throwable, String text) {
		Throwable current = throwable;
		while (current != null) {
			if (current.getMessage() != null && current.getMessage().contains(text)) {
				return true;
			}
			if (current.getCause() == current) {
				break;
			}
			current = current.getCause();
		}
		return false;
	}

	@ApplicationScoped
	public static class InnerService {
		/**
		 * 只抛异常、不触碰 sqltoy:保证失败后外层那次调用是本事务内首次经 sqltoy 取连接
		 */
		@Transactional
		public void failInRequiredTx() {
			throw new IllegalArgumentException("inner failure without touching sqltoy");
		}
	}

	/**
	 * 内层失败后需要独立执行(不被外层 rollback-only 拖死)时的推荐用法
	 */
	@ApplicationScoped
	public static class NewTxService {
		@Inject
		LightDao lightDao;

		@Transactional(Transactional.TxType.REQUIRES_NEW)
		public Long count() {
			return lightDao.getCount(COUNT_SQL, null);
		}
	}

	@ApplicationScoped
	public static class OuterService {
		@Inject
		LightDao lightDao;

		@Inject
		InnerService inner;

		@Inject
		NewTxService newTxService;

		@Inject
		TransactionManager transactionManager;

		/**
		 * rollback-only 之后那次 sqltoy 调用的结果(事务方法返回时必抛 RollbackException,故经字段带出)
		 */
		volatile Throwable thrown;

		/**
		 * REQUIRES_NEW 内查询结果(证明独立事务可继续执行)
		 */
		volatile Long newTxCount;

		public Throwable getThrown() {
			return thrown;
		}

		public Long getNewTxCount() {
			return newTxCount;
		}

		/**
		 * @param queryBeforeInnerFailure 是否在内层失败前先做一次 sqltoy 调用(即连接是否已登记)
		 */
		@Transactional
		public void callInnerFailingThenQuery(boolean queryBeforeInnerFailure) {
			thrown = null;
			if (queryBeforeInnerFailure) {
				lightDao.getCount(COUNT_SQL, null);
			}
			try {
				inner.failInRequiredTx();
			} catch (IllegalArgumentException expected) {
				// 吞掉内层失败继续执行
			}
			try {
				lightDao.getCount(COUNT_SQL, null);
			} catch (Throwable t) {
				thrown = t;
			}
		}

		@Transactional
		public void callInnerFailingThenNewTx() {
			thrown = null;
			newTxCount = null;
			try {
				inner.failInRequiredTx();
			} catch (IllegalArgumentException expected) {
				// 吞掉内层失败,外层事务已被标记 rollback-only
			}
			try {
				newTxCount = newTxService.count();
			} catch (Throwable t) {
				thrown = t;
			}
		}
	}
}
