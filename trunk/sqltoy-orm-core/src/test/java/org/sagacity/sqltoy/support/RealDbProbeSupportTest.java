package org.sagacity.sqltoy.support;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.opentest4j.TestAbortedException;

/**
 * 回归测试:真库探针支撑的判定逻辑(不依赖任何容器)
 *
 * <p>
 * 目标:无容器环境下真库用例"跳过而非报错";同时不得把真实SQL失败误判为环境不可达而掩盖问题。
 */
public class RealDbProbeSupportTest {

	@Test
	public void missingProbeReturnsNull() {
		assertNull(RealDbProbeSupport.load("no-such-db-prefix"));
	}

	@Test
	public void unreachableUrlDetected() {
		// 未监听端口,快速判定不可达(避免无容器时长时间等待连接超时)
		// Port must stay below the Windows ephemeral range (49152-65535): a high port like 59999
		// can be picked as the SOURCE port of an outgoing connect, causing a TCP self-connect that
		// makes isReachable() wrongly return true (flaky). 15999 is unlistened and outside that range.
		assertFalse(RealDbProbeSupport.isReachable("jdbc:postgresql://localhost:15999/postgres"));
		// oracle thin 形态同样要能解析 host:port
		assertFalse(RealDbProbeSupport.isReachable("jdbc:oracle:thin:@//localhost:15999/FREEPDB1"));
		assertFalse(RealDbProbeSupport.isReachable("jdbc:db2://localhost:15999/DB"));
		assertFalse(RealDbProbeSupport.isReachable(null));
	}

	@Test
	public void assumeFullMatrixSkipsByDefaultAndFailsInStrictMode() {
		String[][] probes = { { "pg", "org.postgresql.Driver", "jdbc:postgresql://localhost:15998/x" } };
		// 整套用例可能以 -Dsqltoy.realdb.strict=true 运行(docker/README.md 推荐的CI用法),
		// 默认态断言前必须先摘掉该属性,否则第一句抛的是AssertionError而非TestAbortedException
		String preset = System.getProperty("sqltoy.realdb.strict");
		System.clearProperty("sqltoy.realdb.strict");
		try {
			assertThrows(TestAbortedException.class, () -> RealDbProbeSupport.assumeFullMatrix(probes));
			// strict 模式下缺库必须失败,便于CI强制完整矩阵
			System.setProperty("sqltoy.realdb.strict", "true");
			try {
				assertThrows(AssertionError.class, () -> RealDbProbeSupport.assumeFullMatrix(probes));
			} finally {
				System.clearProperty("sqltoy.realdb.strict");
			}
		} finally {
			if (preset != null) {
				System.setProperty("sqltoy.realdb.strict", preset);
			}
		}
	}

}
