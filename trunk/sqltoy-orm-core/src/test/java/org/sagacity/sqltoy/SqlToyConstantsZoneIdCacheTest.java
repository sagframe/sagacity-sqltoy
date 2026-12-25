package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.TimeZone;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * update 2026-12-25 getZoneId热路径缓存回归:
 * 1)配置稳定时缓存命中(重复调用返回同一实例);
 * 2)运行时System.setProperty改配置立即跟随;
 * 3)未配置时TimeZone.setDefault改JVM默认时区立即跟随;
 * 4)非法时区串响亮报错且不污染缓存。
 * 每个用例前后保存/恢复配置与JVM默认时区,避免影响同JVM其他用例。
 */
public class SqlToyConstantsZoneIdCacheTest {

	private static final String KEY = "sqltoy.default_zone";

	private String oldProp;

	private TimeZone oldZone;

	@BeforeEach
	public void save() {
		oldProp = System.getProperty(KEY);
		oldZone = TimeZone.getDefault();
	}

	@AfterEach
	public void restore() {
		if (oldProp == null) {
			System.clearProperty(KEY);
		} else {
			System.setProperty(KEY, oldProp);
		}
		TimeZone.setDefault(oldZone);
		// 触发一次按恢复后环境的取值,使缓存快照回到环境真实状态
		SqlToyConstants.getZoneId();
	}

	@Test
	public void cacheHitReturnsSameInstance() {
		System.setProperty(KEY, "Asia/Shanghai");
		ZoneId first = SqlToyConstants.getZoneId();
		assertEquals(ZoneId.of("Asia/Shanghai"), first);
		for (int i = 0; i < 100; i++) {
			assertSame(first, SqlToyConstants.getZoneId(), "配置稳定时缓存应命中返回同一实例");
		}
	}

	@Test
	public void propertyChangeFollowedAtRuntime() {
		System.setProperty(KEY, "Asia/Shanghai");
		assertEquals(ZoneId.of("Asia/Shanghai"), SqlToyConstants.getZoneId());
		System.setProperty(KEY, "UTC");
		assertEquals(ZoneId.of("UTC"), SqlToyConstants.getZoneId(), "运行时改配置须立即生效");
		System.setProperty(KEY, "UTC+08:00");
		assertEquals(ZoneId.of("UTC+08:00"), SqlToyConstants.getZoneId(), "前缀偏移形态改配置须立即生效");
	}

	@Test
	public void unsetFollowsJvmDefaultTimeZoneChange() {
		System.clearProperty(KEY);
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
		assertEquals(ZoneId.of("UTC"), SqlToyConstants.getZoneId());
		ZoneId first = SqlToyConstants.getZoneId();
		assertEquals(first, SqlToyConstants.getZoneId(), "未配置且JVM时区稳定时取值应稳定");
		TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
		assertEquals(ZoneId.of("Asia/Shanghai"), SqlToyConstants.getZoneId(), "运行时TimeZone.setDefault须立即跟随");
		assertNotEquals(first, SqlToyConstants.getZoneId());
	}

	@Test
	public void reconfigureAfterUnsetFollowed() {
		System.clearProperty(KEY);
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
		assertEquals(ZoneId.of("UTC"), SqlToyConstants.getZoneId());
		System.setProperty(KEY, "Asia/Shanghai");
		assertEquals(ZoneId.of("Asia/Shanghai"), SqlToyConstants.getZoneId(), "未配置→配置切换须立即生效");
		System.clearProperty(KEY);
		assertEquals(ZoneId.of("UTC"), SqlToyConstants.getZoneId(), "配置→未配置切换须回退JVM默认时区");
	}

	/**
	 * 并发验收:多线程高频读取的同时主线程来回切换配置,任何线程任何时刻读到的时区
	 * 必须是当时已发布的合法值之一(不得出现键值错配的脏快照);切换停止后收敛到最终值。
	 */
	@Test
	public void concurrentReadsDuringConfigSwitchNeverReturnStaleZone() throws Exception {
		System.setProperty(KEY, "Asia/Shanghai");
		SqlToyConstants.getZoneId();
		final ZoneId shanghai = ZoneId.of("Asia/Shanghai");
		final ZoneId utc = ZoneId.of("UTC");
		final java.util.Set<ZoneId> legal = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
		legal.add(shanghai);
		legal.add(utc);
		final java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean(false);
		final java.util.concurrent.atomic.AtomicReference<Throwable> error = new java.util.concurrent.atomic.AtomicReference<>();
		int threads = 4;
		java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
		java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(threads);
		java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(threads);
		for (int t = 0; t < threads; t++) {
			pool.submit(() -> {
				ready.countDown();
				try {
					while (!stop.get()) {
						ZoneId z = SqlToyConstants.getZoneId();
						if (!legal.contains(z)) {
							error.compareAndSet(null, new AssertionError("读到非法/错配时区: " + z));
							return;
						}
					}
				} catch (Throwable e) {
					error.compareAndSet(null, e);
				} finally {
					done.countDown();
				}
			});
		}
		ready.await();
		for (int i = 0; i < 2000; i++) {
			System.setProperty(KEY, (i % 2 == 0) ? "UTC" : "Asia/Shanghai");
		}
		System.setProperty(KEY, "UTC");
		stop.set(true);
		done.await(30, java.util.concurrent.TimeUnit.SECONDS);
		pool.shutdownNow();
		if (error.get() != null) {
			throw new AssertionError("并发读取出现错配", error.get());
		}
		assertEquals(utc, SqlToyConstants.getZoneId(), "切换停止后须收敛到最终配置");
		assertSame(SqlToyConstants.getZoneId(), SqlToyConstants.getZoneId(), "收敛后缓存应命中");
	}

	@Test
	public void invalidZoneThrowsAndDoesNotPoisonCache() {
		System.setProperty(KEY, "Asia/Shanghai");
		ZoneId good = SqlToyConstants.getZoneId();
		System.setProperty(KEY, "Not/AZone");
		assertThrows(DateTimeException.class, SqlToyConstants::getZoneId, "非法时区串须响亮报错");
		System.setProperty(KEY, "Asia/Shanghai");
		assertSame(good, SqlToyConstants.getZoneId(), "报错后恢复合法配置,缓存不应被污染");
	}
}
