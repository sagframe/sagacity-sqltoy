package org.sagacity.sqltoy.integration.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.Collections;
import java.util.Date;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.utils.IdUtil;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.data.redis.support.atomic.RedisAtomicLong;

import com.github.fppt.jedismock.RedisServer;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.protocol.ProtocolVersion;

/**
 * 嵌入式Redis(jedis-mock,纯Java实现)集成测试:验证计数key命名空间真实作用于Redis计数key,
 * 且不同命名空间的计数器相互独立;同时锁定"直接调用generateId不自动加命名空间"的边界。
 */
public class SpringRedisIdGeneratorRedisTest {

	private static RedisServer redisServer;

	private static LettuceConnectionFactory connectionFactory;

	private static RedisTemplate<String, Object> redisTemplate;

	private static SpringRedisIdGenerator generator;

	@BeforeAll
	public static void startRedis() throws Exception {
		redisServer = RedisServer.newRedisServer().start();
		// jre8同步适配:jedis-mock不支持RESP3(HELLO回-NOPROTO),Lettuce 6.x不会自动回落,显式钉RESP2
		// (6.0线lettuce7同样默认RESP3,由其版本对mock的支持差异吸收,本线用协议钉死等效达成)
		connectionFactory = new LettuceConnectionFactory(
				new RedisStandaloneConfiguration("127.0.0.1", redisServer.getBindPort()),
				LettuceClientConfiguration.builder()
						.clientOptions(ClientOptions.builder().protocolVersion(ProtocolVersion.RESP2).build())
						.build());
		connectionFactory.afterPropertiesSet();
		redisTemplate = new RedisTemplate<String, Object>();
		redisTemplate.setConnectionFactory(connectionFactory);
		redisTemplate.setKeySerializer(new StringRedisSerializer());
		redisTemplate.setValueSerializer(new StringRedisSerializer());
		redisTemplate.setHashKeySerializer(new StringRedisSerializer());
		redisTemplate.setHashValueSerializer(new StringRedisSerializer());
		redisTemplate.afterPropertiesSet();
		generator = new SpringRedisIdGenerator();
		generator.initialize(new AppContext() {
			@Override
			public boolean containsBean(String beanName) {
				return "redisTemplate".equals(beanName);
			}

			@Override
			public Object getBean(String beanName) {
				return "redisTemplate".equals(beanName) ? redisTemplate : null;
			}

			@Override
			public <T> T getBean(Class<T> requiredType) {
				return null;
			}

			@Override
			public <T> Map<String, T> getBeansOfType(Class<T> type) {
				return Collections.emptyMap();
			}
		});
	}

	@AfterAll
	public static void stopRedis() throws Exception {
		try {
			if (connectionFactory != null) {
				connectionFactory.destroy();
			}
		} finally {
			if (redisServer != null) {
				redisServer.stop();
			}
		}
	}

	@BeforeEach
	@AfterEach
	public void resetNamespace() {
		SqlToyConstants.distributeIdKeyNamespace = null;
	}

	@Test
	public void namespaceIsAppliedToRedisCounterKey() {
		SqlToyConstants.distributeIdKeyNamespace = "app1:";
		String id = IdUtil.getId(generator, "t_order_prefix", "", null, LocalDate.of(2026, 12, 3), 30, 8);
		assertEquals("26120300000001", id);
		assertTrue(redisTemplate.hasKey("SQLTOY_GL_ID:app1:t_order_prefix:261203"));
	}

	@Test
	public void differentNamespacesUseIndependentCounters() {
		SqlToyConstants.distributeIdKeyNamespace = "app1:";
		assertEquals("SEQ_A0001", IdUtil.getId(generator, null, "SEQ_A", null, null, 8, 4));
		assertEquals("SEQ_A0002", IdUtil.getId(generator, null, "SEQ_A", null, null, 8, 4));
		SqlToyConstants.distributeIdKeyNamespace = "app2:";
		// 不同命名空间各自从1开始:ID值可能相同(命名空间不进入返回的ID),但Redis计数器相互独立
		assertEquals("SEQ_A0001", IdUtil.getId(generator, null, "SEQ_A", null, null, 8, 4));
		assertTrue(redisTemplate.hasKey("SQLTOY_GL_ID:app1:SEQ_A"));
		assertTrue(redisTemplate.hasKey("SQLTOY_GL_ID:app2:SEQ_A"));
	}

	@Test
	public void noNamespaceKeepsLegacyKey() {
		String id = IdUtil.getId(generator, "t_order_legacy", "", null, LocalDate.of(2026, 12, 3), 30, 8);
		assertEquals("26120300000001", id);
		assertTrue(redisTemplate.hasKey("SQLTOY_GL_ID:t_order_legacy:261203"));
	}

	@Test
	public void colonOnlyNamespaceKeepsLegacyKey() {
		// 纯冒号归一化为空,等价于未配置:仍使用历史key
		SqlToyConstants.distributeIdKeyNamespace = SqlToyConstants.normalizeDistributeIdKeyNamespace(":");
		String id = IdUtil.getId(generator, "t_order_colon", "", null, LocalDate.of(2026, 12, 3), 30, 8);
		assertEquals("26120300000001", id);
		assertTrue(redisTemplate.hasKey("SQLTOY_GL_ID:t_order_colon:261203"));
	}

	@Test
	public void directGenerateIdDoesNotApplyNamespace() {
		// 命名空间只在框架的IdUtil.getId/generateBizId路径拼接,直接调用generateId需自行拼key
		SqlToyConstants.distributeIdKeyNamespace = "app1:";
		assertEquals(1L, generator.generateId("t_order_direct:261203", 1, null));
		assertTrue(redisTemplate.hasKey("SQLTOY_GL_ID:t_order_direct:261203"));
		assertFalse(redisTemplate.hasKey("SQLTOY_GL_ID:app1:t_order_direct:261203"));
	}

	@Test
	public void incrementGreaterThanOneReservesRange() {
		assertEquals(5L, generator.generateId("app1:t_order_batch:261203", 5, null));
		assertEquals(7L, generator.generateId("app1:t_order_batch:261203", 2, null));
	}

	@Test
	public void existingCounterStringValueCanContinueIncrementing() {
		redisTemplate.opsForValue().set("SQLTOY_GL_ID:legacy_existing", "41");
		assertEquals(42L, generator.generateId("legacy_existing", 1, null));
	}

	@Test
	public void legacyRedisAtomicLongKeyContinuesIncrementing() {
		RedisAtomicLong legacy = new RedisAtomicLong("SQLTOY_GL_ID:legacy_atomic_counter", connectionFactory);
		assertEquals(1L, legacy.incrementAndGet());
		assertEquals(2L, generator.generateId("legacy_atomic_counter", 1, null));
	}

	@Test
	public void expireTimeNullDoesNotCreateTtl() {
		assertEquals(1L, generator.generateId("app1:no_ttl", 1, null));
		Long ttl = redisTemplate.getExpire("SQLTOY_GL_ID:app1:no_ttl");
		assertTrue(ttl == null || ttl < 0, "未配置expireTime时不应创建TTL, ttl=" + ttl);
	}

	@Test
	public void batchIncrementAndExpireWorkTogether() {
		Date expireAt = new Date(System.currentTimeMillis() + 60_000L);
		assertEquals(5L, generator.generateId("app1:batch_ttl", 5, expireAt));
		Long ttl = redisTemplate.getExpire("SQLTOY_GL_ID:app1:batch_ttl");
		assertNotNull(ttl);
		assertTrue(ttl > 0, "批量增量首次创建key时TTL也应生效, ttl=" + ttl);
	}

	@Test
	public void concurrentGenerationsAreUniqueAndContinuous() throws Exception {
		int threads = 4;
		int perThread = 25;
		ExecutorService pool = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		CountDownLatch done = new CountDownLatch(threads);
		Set<Long> ids = ConcurrentHashMap.newKeySet();
		AtomicInteger errors = new AtomicInteger();
		for (int i = 0; i < threads; i++) {
			pool.submit(() -> {
				try {
					start.await();
					for (int j = 0; j < perThread; j++) {
						ids.add(generator.generateId("app1:concurrent_id", 1, null));
					}
				} catch (Exception e) {
					errors.incrementAndGet();
				} finally {
					done.countDown();
				}
			});
		}
		try {
			start.countDown();
			assertTrue(done.await(30, TimeUnit.SECONDS), "并发生成ID超时");
			assertEquals(0, errors.get(), "并发生成ID不应抛异常");
			assertEquals(threads * perThread, ids.size(), "并发生成的ID必须无重复");
			for (long i = 1; i <= threads * perThread; i++) {
				assertTrue(ids.contains(i), "并发计数不应跳号, 缺少 " + i);
			}
		} finally {
			pool.shutdownNow();
		}
	}

	@Test
	public void expireAtIsAppliedToNamespacedKey() {
		Date expireAt = new Date(System.currentTimeMillis() + 60_000L);
		assertEquals(1L, generator.generateId("app1:t_order_expire:261203", 1, expireAt));
		Long ttl = redisTemplate.getExpire("SQLTOY_GL_ID:app1:t_order_expire:261203");
		assertNotNull(ttl);
		assertTrue(ttl > 0, "预置的过期时间应作用在带命名空间的key上, ttl=" + ttl);
	}
}
