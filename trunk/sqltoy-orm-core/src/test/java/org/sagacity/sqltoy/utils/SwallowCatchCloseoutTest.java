package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dialect.executor.ParallelQueryExecutor;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.integration.ConnectionFactory;
import org.sagacity.sqltoy.model.ParallelQuery;
import org.sagacity.sqltoy.model.ParallelQueryResult;
import org.sagacity.sqltoy.plugins.sharding.IdleConnectionMonitor;

/**
 * 吞异常收口回归：ParallelQueryExecutor 保留 cause；IdleConnectionMonitor 延时中断恢复
 * interrupt 标志。
 */
public class SwallowCatchCloseoutTest {

	@Test
	public void parallelQueryExecutorKeepsCause() {
		ParallelQuery query = ParallelQuery.create().sql("select 1");
		// dialectFactory=null:调用链在 findByQuery 处抛 NPE,用于验证 catch 分支保留原始异常(而非只留 message)
		ParallelQueryExecutor executor = new ParallelQueryExecutor(null, null, null, query, null, null, null);
		ParallelQueryResult result = executor.call();
		assertFalse(result.isSuccess());
		assertNotNull(result.getCause(), "应对齐 DialectExecutor 保留原始异常");
		assertTrue(result.getCause() instanceof NullPointerException,
				"应保留真实异常类型而非包装/丢失,实际:" + result.getCause().getClass().getName());
		// jre8同步适配:NPE的helpful消息为JDK14+特性(JDK8下getMessage()为null),按运行JDK分派断言
		if ("1.8".equals(System.getProperty("java.specification.version"))) {
			org.junit.jupiter.api.Assertions.assertNull(result.getMessage());
		} else {
			assertNotNull(result.getMessage());
		}
	}

	@Test
	public void idleMonitorDelayInterruptedRestoresFlag() {
		AppContext appContext = (AppContext) Proxy.newProxyInstance(getClass().getClassLoader(),
				new Class[] { AppContext.class }, (proxy, method, args) -> {
					throw new IllegalStateException("should not reach datasource check after delay interrupt");
				});
		ConnectionFactory connFactory = new ConnectionFactory() {
			@Override
			public Connection getConnection(DataSource dataSource) {
				return null;
			}

			@Override
			public void releaseConnection(Connection conn, DataSource dataSource) {
			}
		};
		IdleConnectionMonitor monitor = new IdleConnectionMonitor(appContext, connFactory,
				new Object[][] { { "ds1", 1 } }, new int[1], 1, 3600);
		try {
			Thread.currentThread().interrupt();
			monitor.run();
			assertTrue(Thread.currentThread().isInterrupted(), "延时 InterruptedException 后应恢复中断标志");
		} finally {
			// 断言失败也不能把中断标志留给同线程后续用例
			Thread.interrupted();
		}
	}

	@Test
	public void classpathGetFileStillResolves() {
		// 正常 classpath→File 路径不受 URI 回退改动影响;假日志空 catch 仅在 URISyntaxException 时 warn+回退
		assertNotNull(FileUtil.getFile("classpath:translate/lambda-cache-translate.xml"));
	}
}
