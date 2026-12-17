package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** initialize 失败后必须释放已启动的 watcher 线程。 */
public class SqlToyContextInitWatcherCleanupTest {

	@Test
	public void initializeFailureCleansStartedWatchers() throws Exception {
		Set<Thread> before = watcherThreads();
		SqlToyContext context = new SqlToyContext();
		context.setTranslateConfig("classpath:translate/lambda-cache-translate.xml");
		context.setSecurePrivateKey("bad");
		context.setSecurePublicKey("bad");
		try {
			assertThrows(Exception.class, context::initialize);
			Set<Thread> leaked = waitForLeakedWatchers(before);
			assertTrue(leaked.isEmpty(), "initialize失败后遗留watcher线程: " + leaked);
		} finally {
			context.destroy();
		}
	}

	private static Set<Thread> waitForLeakedWatchers(Set<Thread> before) throws Exception {
		long deadline = System.currentTimeMillis() + 3000L;
		Set<Thread> leaked;
		do {
			leaked = watcherThreads();
			leaked.removeAll(before);
			if (leaked.isEmpty()) {
				return leaked;
			}
			Thread.sleep(50L);
		} while (System.currentTimeMillis() < deadline);
		return leaked;
	}

	private static Set<Thread> watcherThreads() {
		Set<Thread> result = new HashSet<Thread>();
		for (Thread thread : Thread.getAllStackTraces().keySet()) {
			if (thread.isAlive() && (thread.getName().contains("sqltoy-cache-update-watcher")
					|| thread.getName().contains("sqltoy-sql-file-watcher"))) {
				result.add(thread);
			}
		}
		return result;
	}
}
