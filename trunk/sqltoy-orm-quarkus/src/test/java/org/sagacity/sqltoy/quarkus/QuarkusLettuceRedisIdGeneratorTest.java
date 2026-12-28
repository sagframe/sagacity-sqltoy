package org.sagacity.sqltoy.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.utils.IdUtil;

import com.github.fppt.jedismock.RedisServer;

import io.lettuce.core.RedisClient;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;

/**
 * @project sagacity-sqltoy
 * @description 嵌入式 Redis(jedis-mock)验证 QuarkusLettuceRedisIdGenerator,与 Spring
 *              版 SpringRedisIdGeneratorRedisTest 同口径:固定框架标签前缀真实落到 Redis
 *              key、命名空间隔离计数器、 纯冒号保持历史 key、直接调用 generateId 不加命名空间、批量预留、EXPIREAT
 *              过期、IdUtil 端到端; 另覆盖幂等关闭与登记表统一释放。无 AppContext 时连接配置经 MicroProfile
 *              Config(系统属性)回退读取。
 */
public class QuarkusLettuceRedisIdGeneratorTest {

	private static RedisServer redisServer;

	private static String redisUri;

	private static RedisClient verifyClient;

	private static StatefulRedisConnection<String, String> verifyConnection;

	private static RedisCommands<String, String> verify;

	private static QuarkusLettuceRedisIdGenerator generator;

	@BeforeAll
	public static void startRedis() throws Exception {
		redisServer = RedisServer.newRedisServer().start();
		redisUri = "redis://127.0.0.1:" + redisServer.getBindPort();
		System.setProperty("quarkus.sqltoy.redis.uri", redisUri);
		generator = new QuarkusLettuceRedisIdGenerator();
		generator.initialize(null);
		// 独立连接用于直接复核 Redis 中的真实 key
		verifyClient = RedisClient.create(redisUri);
		verifyConnection = verifyClient.connect();
		verify = verifyConnection.sync();
	}

	@AfterAll
	public static void stopRedis() throws Exception {
		System.clearProperty("quarkus.sqltoy.redis.uri");
		try {
			generator.shutdown();
			if (verifyConnection != null) {
				verifyConnection.close();
			}
			if (verifyClient != null) {
				verifyClient.shutdown();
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

	@BeforeEach
	public void ensureGeneratorReady() {
		// registryClosesGeneratorOnCloseAll 会 closeAll 关闭共享实例;initialize 幂等,已连接时不重建
		generator.initialize(null);
	}

	@Test
	public void globalIdPrefixIsAppliedToRedisCounterKey() {
		// 实现自带固定框架标签前缀,调用方传入的 key 不含 SQLTOY_GL_ID
		assertEquals(1L, generator.generateId("t_order_direct:261203", 1, null));
		assertEquals("1", verify.get("SQLTOY_GL_ID:t_order_direct:261203"));
		assertNull(verify.get("t_order_direct:261203"), "不带框架标签的同名 key 不应出现");
	}

	@Test
	public void namespaceIsAppliedToRedisCounterKey() {
		SqlToyConstants.distributeIdKeyNamespace = "app1:";
		String id = IdUtil.getId(generator, "t_order_prefix", "", null, LocalDate.of(2026, 12, 3), 30, 8);
		assertEquals("26120300000001", id);
		assertEquals("1", verify.get("SQLTOY_GL_ID:app1:t_order_prefix:261203"));
	}

	@Test
	public void differentNamespacesUseIndependentCounters() {
		SqlToyConstants.distributeIdKeyNamespace = "app1:";
		assertEquals("SEQ_A0001", IdUtil.getId(generator, null, "SEQ_A", null, null, 8, 4));
		assertEquals("SEQ_A0002", IdUtil.getId(generator, null, "SEQ_A", null, null, 8, 4));
		SqlToyConstants.distributeIdKeyNamespace = "app2:";
		// 不同命名空间各自从1开始:ID值可能相同(命名空间不进入返回的ID),但Redis计数器相互独立
		assertEquals("SEQ_A0001", IdUtil.getId(generator, null, "SEQ_A", null, null, 8, 4));
		assertTrue(verify.exists("SQLTOY_GL_ID:app1:SEQ_A") > 0);
		assertTrue(verify.exists("SQLTOY_GL_ID:app2:SEQ_A") > 0);
		assertEquals("2", verify.get("SQLTOY_GL_ID:app1:SEQ_A"));
		assertEquals("1", verify.get("SQLTOY_GL_ID:app2:SEQ_A"));
	}

	@Test
	public void noNamespaceKeepsLegacyKey() {
		String id = IdUtil.getId(generator, "t_order_legacy", "", null, LocalDate.of(2026, 12, 3), 30, 8);
		assertEquals("26120300000001", id);
		assertTrue(verify.exists("SQLTOY_GL_ID:t_order_legacy:261203") > 0);
	}

	@Test
	public void colonOnlyNamespaceKeepsLegacyKey() {
		// 纯冒号归一化为空,等价于未配置:仍使用历史key
		SqlToyConstants.distributeIdKeyNamespace = SqlToyConstants.normalizeDistributeIdKeyNamespace(":");
		String id = IdUtil.getId(generator, "t_order_colon", "", null, LocalDate.of(2026, 12, 3), 30, 8);
		assertEquals("26120300000001", id);
		assertTrue(verify.exists("SQLTOY_GL_ID:t_order_colon:261203") > 0);
	}

	@Test
	public void directGenerateIdDoesNotApplyNamespace() {
		// 命名空间只在框架的IdUtil.getId/generateBizId路径拼接,直接调用generateId需自行拼key
		SqlToyConstants.distributeIdKeyNamespace = "app1:";
		assertEquals(1L, generator.generateId("t_order_nons:261203", 1, null));
		assertTrue(verify.exists("SQLTOY_GL_ID:t_order_nons:261203") > 0);
		assertFalse(verify.exists("SQLTOY_GL_ID:app1:t_order_nons:261203") > 0);
	}

	@Test
	public void incrementSemanticsMatchSpringImplementation() {
		// increment > 1 批量预留;increment <= 1 均按步长 1
		assertEquals(5L, generator.generateId("t_order_batch:261203", 5, null));
		assertEquals(7L, generator.generateId("t_order_batch:261203", 2, null));
		assertEquals(8L, generator.generateId("t_order_batch:261203", 1, null));
		assertEquals(9L, generator.generateId("t_order_batch:261203", 0, null));
		assertEquals(10L, generator.generateId("t_order_batch:261203", -3, null));
		assertEquals("10", verify.get("SQLTOY_GL_ID:t_order_batch:261203"));
	}

	@Test
	public void expireAtIsAppliedToNamespacedKey() {
		Date expireAt = new Date(System.currentTimeMillis() + 60_000L);
		assertEquals(1L, generator.generateId("app1:t_order_expire:261203", 1, expireAt));
		Long ttl = verify.ttl("SQLTOY_GL_ID:app1:t_order_expire:261203");
		assertTrue(ttl != null && ttl > 0 && ttl <= 60, "预置的过期时间应作用在带命名空间的key上, ttl=" + ttl);
	}

	@Test
	public void shutdownIsIdempotentAndBlocksFurtherUse() {
		QuarkusLettuceRedisIdGenerator local = new QuarkusLettuceRedisIdGenerator();
		local.initialize(null);
		assertEquals(1L, local.generateId("t_order_close:261203", 1, null));
		local.shutdown();
		// 关闭幂等
		local.shutdown();
		local.close();
		// 关闭后未重新 initialize 不能继续使用
		assertThrows(IllegalStateException.class, () -> local.generateId("t_order_close:261203", 1, null));
		// 关闭后可重新 initialize(与 core 首次调用失败后重新实例化的语义衔接)
		local.initialize(null);
		assertEquals(2L, local.generateId("t_order_close:261203", 1, null));
		local.shutdown();
	}

	@Test
	public void initializeIsIdempotentWhileConnected() {
		QuarkusLettuceRedisIdGenerator local = new QuarkusLettuceRedisIdGenerator();
		local.initialize(null);
		// 已连接时重复 initialize 不重建连接
		assertEquals(1L, local.generateId("t_order_reinit:261203", 1, null));
		local.initialize(null);
		assertEquals(2L, local.generateId("t_order_reinit:261203", 1, null));
		local.shutdown();
	}

	@Test
	public void instancesShareSinglePhysicalResourceAndPartialShutdownIsSafe() {
		QuarkusLettuceRedisIdGenerator first = new QuarkusLettuceRedisIdGenerator();
		QuarkusLettuceRedisIdGenerator second = new QuarkusLettuceRedisIdGenerator();
		first.initialize(null);
		second.initialize(null);
		try {
			// 主 generator、first、second 同 URI:物理客户端/连接只应有一份
			assertEquals(1, QuarkusLettuceRedisIdGenerator.sharedResourceCount(),
					"同 URI 的多个 generator 应共享一个 Lettuce 客户端/连接");
			assertEquals(1L, first.generateId("shared_resource:261203", 1, null));
			// 关闭其中一个实例只释放引用,不能关闭另一个实例仍在使用的连接
			first.shutdown();
			assertEquals(2L, second.generateId("shared_resource:261203", 1, null));
			assertThrows(IllegalStateException.class, () -> first.generateId("shared_resource:261203", 1, null));
		} finally {
			second.shutdown();
		}
	}

	@Test
	public void concurrentInitializeSameUriSharesOnePhysicalResource() throws Exception {
		int workers = 16;
		ExecutorService pool = Executors.newFixedThreadPool(workers);
		CountDownLatch start = new CountDownLatch(1);
		List<QuarkusLettuceRedisIdGenerator> generators = new ArrayList<>();
		try {
			List<Future<QuarkusLettuceRedisIdGenerator>> futures = new ArrayList<>();
			for (int i = 0; i < workers; i++) {
				futures.add(pool.submit(() -> {
					start.await();
					QuarkusLettuceRedisIdGenerator local = new QuarkusLettuceRedisIdGenerator();
					local.initialize(null);
					return local;
				}));
			}
			start.countDown();
			for (Future<QuarkusLettuceRedisIdGenerator> future : futures) {
				generators.add(future.get(10, TimeUnit.SECONDS));
			}
			// 主 generator + 16 个并发生成器同 URI:只能有一份物理客户端/连接
			assertEquals(1, QuarkusLettuceRedisIdGenerator.sharedResourceCount());
			for (QuarkusLettuceRedisIdGenerator local : generators) {
				local.shutdown();
			}
			generators.clear();
			assertEquals(1, QuarkusLettuceRedisIdGenerator.sharedResourceCount(), "局部实例全部关闭后主 generator 的共享资源应仍存活");
		} finally {
			for (QuarkusLettuceRedisIdGenerator local : generators) {
				local.shutdown();
			}
			pool.shutdownNow();
		}
	}

	@Test
	public void concurrentInitializeShutdownStressDoesNotLeak() throws Exception {
		int rounds = 20;
		int workers = 16;
		ExecutorService pool = Executors.newFixedThreadPool(workers);
		try {
			for (int round = 0; round < rounds; round++) {
				CountDownLatch start = new CountDownLatch(1);
				List<Future<?>> futures = new ArrayList<>();
				for (int i = 0; i < workers; i++) {
					final int idx = i;
					final int currentRound = round;
					futures.add(pool.submit(() -> {
						start.await();
						QuarkusLettuceRedisIdGenerator local = new QuarkusLettuceRedisIdGenerator();
						local.initialize(null);
						assertTrue(local.generateId("stress_" + currentRound + "_" + idx, 1, null) > 0);
						local.shutdown();
						return null;
					}));
				}
				start.countDown();
				for (Future<?> future : futures) {
					future.get(10, TimeUnit.SECONDS);
				}
				assertEquals(1, QuarkusLettuceRedisIdGenerator.sharedResourceCount(),
						"压力轮次 " + round + " 后只应保留主 generator 的共享资源");
			}
		} finally {
			pool.shutdownNow();
		}
	}

	@Test
	public void differentUriUsesSeparateSharedResource() throws Exception {
		String originalUri = System.getProperty("quarkus.sqltoy.redis.uri");
		RedisServer secondServer = RedisServer.newRedisServer().start();
		QuarkusLettuceRedisIdGenerator local = null;
		try {
			System.setProperty("quarkus.sqltoy.redis.uri", "redis://127.0.0.1:" + secondServer.getBindPort());
			local = new QuarkusLettuceRedisIdGenerator();
			local.initialize(null);
			assertEquals(2, QuarkusLettuceRedisIdGenerator.sharedResourceCount(), "不同 URI 应各自持有一份共享资源");
		} finally {
			if (local != null) {
				local.shutdown();
			}
			if (originalUri == null) {
				System.clearProperty("quarkus.sqltoy.redis.uri");
			} else {
				System.setProperty("quarkus.sqltoy.redis.uri", originalUri);
			}
			secondServer.stop();
		}
		assertEquals(1, QuarkusLettuceRedisIdGenerator.sharedResourceCount());
	}

	@Test
	public void failedConnectionDoesNotLeaveSharedResource() throws Exception {
		String originalUri = System.getProperty("quarkus.sqltoy.redis.uri");
		String originalTimeout = System.getProperty("quarkus.sqltoy.redis.timeout-seconds");
		int before = QuarkusLettuceRedisIdGenerator.sharedResourceCount();
		try {
			System.setProperty("quarkus.sqltoy.redis.uri", "redis://127.0.0.1:1");
			System.setProperty("quarkus.sqltoy.redis.timeout-seconds", "1");
			QuarkusLettuceRedisIdGenerator local = new QuarkusLettuceRedisIdGenerator();
			assertThrows(RuntimeException.class, () -> local.initialize(null));
			assertEquals(before, QuarkusLettuceRedisIdGenerator.sharedResourceCount(), "建连失败不能留下共享表项");
			assertThrows(IllegalStateException.class, () -> local.generateId("failed_conn", 1, null));
		} finally {
			if (originalUri == null) {
				System.clearProperty("quarkus.sqltoy.redis.uri");
			} else {
				System.setProperty("quarkus.sqltoy.redis.uri", originalUri);
			}
			if (originalTimeout == null) {
				System.clearProperty("quarkus.sqltoy.redis.timeout-seconds");
			} else {
				System.setProperty("quarkus.sqltoy.redis.timeout-seconds", originalTimeout);
			}
		}
	}

	@Test
	public void registryClosesGeneratorOnCloseAll() {
		QuarkusLettuceRedisIdGenerator local = new QuarkusLettuceRedisIdGenerator();
		local.initialize(null);
		assertEquals(1L, local.generateId("registry:t_order", 1, null));
		assertEquals("1", verify.get("SQLTOY_GL_ID:registry:t_order"));

		// 应用关闭:登记表统一释放,生成器连接随之关闭
		SqlToyResourceRegistry.closeAll();
		assertThrows(IllegalStateException.class, () -> local.generateId("registry:t_order", 1, null));
		assertEquals(0, QuarkusLettuceRedisIdGenerator.sharedResourceCount(), "全部实例关闭后应释放共享 Lettuce 资源");
		// 重复 closeAll 无副作用
		SqlToyResourceRegistry.closeAll();
	}
}
