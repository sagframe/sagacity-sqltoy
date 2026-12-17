package org.sagacity.sqltoy.configure;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 并行查询线程池的关闭语义默认值与装配:awaitTerminationSeconds 默认 30(原 -1 不等待),
 * 使关闭成为有界等待。Spring 侧超时后由 ThreadPoolTaskExecutor 仅告警、不中断剩余任务,
 * 与 Quarkus/Solon 自建池的强制 shutdownNow 有意不同,此处锁定 Spring 侧的默认值与装配不漂移
 */
public class SqltoyTaskExecutorDefaultsTest {

	private static Object field(Object target, String name) throws Exception {
		Class<?> type = target.getClass();
		while (type != null) {
			try {
				Field f = type.getDeclaredField(name);
				f.setAccessible(true);
				return f.get(target);
			} catch (NoSuchFieldException e) {
				type = type.getSuperclass();
			}
		}
		throw new NoSuchFieldException(name);
	}

	@Test
	public void defaultsAreBoundedWaitAndGracefulBranch() {
		SqlToyContextTaskPoolProperties defaults = new SqlToyContextTaskPoolProperties();
		assertEquals(30, defaults.getAwaitTerminationSeconds(), "默认应为有界等待 30 秒");
		assertEquals(Boolean.TRUE, defaults.getWaitForTasksToCompleteOnShutdown(), "默认走 shutdown() 不中断执行中任务");
	}

	@Test
	public void wiringPassesDefaultsToThreadPoolTaskExecutor() throws Exception {
		SqlToyContextProperties properties = new SqlToyContextProperties();
		ThreadPoolTaskExecutor pool = new SqltoyAutoConfiguration().sqltoyOrmTaskExecutor(properties);
		assertEquals(30_000L, field(pool, "awaitTerminationMillis"), "装配须把 30 秒传给执行器");
		assertEquals(Boolean.TRUE, field(pool, "waitForTasksToCompleteOnShutdown"));
	}

	@Test
	public void explicitNonPositiveDisablesWaiting() throws Exception {
		SqlToyContextProperties properties = new SqlToyContextProperties();
		properties.getTaskExecutor().setAwaitTerminationSeconds(0);
		ThreadPoolTaskExecutor pool = new SqltoyAutoConfiguration().sqltoyOrmTaskExecutor(properties);
		assertEquals(0L, field(pool, "awaitTerminationMillis"), "<=0 表示不等待");
	}
}