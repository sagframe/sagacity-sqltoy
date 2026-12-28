package org.sagacity.sqltoy.quarkus;

import java.time.Duration;
import java.util.Date;
import java.util.concurrent.ConcurrentHashMap;

import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.integration.DistributeIdGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.api.StatefulRedisConnection;
import io.lettuce.core.api.sync.RedisCommands;

/**
 * @project sagacity-sqltoy
 * @description 基于 Lettuce 的 Quarkus 分布式 ID 生成器(应用引入 lettuce-core 后即为默认实现,也可经
 *              quarkus.sqltoy.distribute-id-generator-class 显式指定)。
 *              <li>连接地址读自 quarkus.sqltoy.redis.uri(默认
 *              redis://127.0.0.1:6379),超时读自
 *              quarkus.sqltoy.redis.timeout-seconds;经 SqlToyContext 的
 *              AppContext 取 CDI 托管的配置根, 脱离 Quarkus 运行时(如单测)时回退到 MicroProfile
 *              Config 按键读取</li>
 *              <li>本类由 sqltoy core 经 Class.forName 反射实例化(无参构造),不受容器生命周期管理,
 *              故客户端在 initialize 时登记到
 *              {@link SqlToyResourceRegistry},应用关闭时统一释放</li>
 *              <li>update 2026-12-05 core 的 SqlToyDaoSupport 按 DAO 实例持有
 *              DistributeIdGenerator,RedisIdGenerator 也会各自实例化本类;为避免每个
 *              DAO/主键生成器各建一套 Lettuce 客户端,同 URI+超时的实例共享 一个 {@link RedisClient}
 *              与连接,按引用计数释放(最后一个实例关闭时才真正 close/shutdown)</li>
 *              <li>计数 key 统一加固定框架标签前缀,最终形态
 *              SQLTOY_GL_ID:[&lt;namespace&gt;:]&lt;tableName&gt;[:&lt;signature&gt;],
 *              与 Spring/Solon 版实现保持同一口径(便于 SCAN SQLTOY_GL_ID:*
 *              检索);命名空间由框架在调用前拼入 key, distribute-id-key-namespace 配置在 Quarkus
 *              下同样生效;直接调用 generateId 不会自动加命名空间</li>
 *              <li>本类引用 lettuce 类型,未引入 lettuce-core 的应用不会加载本类(部署模块按 classpath
 *              条件登记)</li>
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class QuarkusLettuceRedisIdGenerator implements DistributeIdGenerator, AutoCloseable {

	private static final Logger logger = LoggerFactory.getLogger(QuarkusLettuceRedisIdGenerator.class);

	/**
	 * 全局ID计数key的前缀,避免与redis中其它业务场景的key冲突(各框架实现自带的固定框架标签)
	 */
	private static final String GLOBAL_ID_PREFIX = "SQLTOY_GL_ID:";

	private static final String DEFAULT_URI = "redis://127.0.0.1:6379";

	private static final long DEFAULT_TIMEOUT_SECONDS = 60L;

	/**
	 * 同一 URI+超时共享一份客户端/连接;key 含超时是因为 Lettuce 命令超时属于客户端级配置,不能混用
	 */
	private static final ConcurrentHashMap<String, SharedRedis> SHARED = new ConcurrentHashMap<String, SharedRedis>();

	/**
	 * 按 URI+超时 分段的初始化/关闭锁;避免不同 Redis 实例互相阻塞。锁对象随首次使用保留, 不同 URI 数量有限,换取并发安全与无锁清理竞态。
	 */
	private static final ConcurrentHashMap<String, Object> KEY_LOCKS = new ConcurrentHashMap<String, Object>();

	/**
	 * 共享客户端与连接及其引用计数(guarded by KEY_LOCKS 中对应 key 的锁)
	 */
	private static final class SharedRedis {
		private final RedisClient client;

		private final StatefulRedisConnection<String, String> connection;

		private int references;

		private SharedRedis(RedisClient client, StatefulRedisConnection<String, String> connection) {
			this.client = client;
			this.connection = connection;
		}
	}

	private volatile SharedRedis shared;

	private volatile StatefulRedisConnection<String, String> connection;

	private volatile String sharedKey;

	private volatile boolean closed = true;

	private static Object keyLock(String key) {
		return KEY_LOCKS.computeIfAbsent(key, unused -> new Object());
	}

	@Override
	public void initialize(AppContext appContext) {
		if (connection != null) {
			return;
		}
		synchronized (this) {
			if (connection != null) {
				return;
			}
			String uri = DEFAULT_URI;
			long timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
			// 优先取 CDI 托管的配置根;AppContext 不可用或容器内无该 bean(如脱离 Quarkus 的单测)时按键回退
			SqlToyRuntimeConfig config = QuarkusConfigLookup.config(appContext);
			if (config != null) {
				uri = config.redis().uri();
				timeoutSeconds = config.redis().timeoutSeconds();
			} else {
				uri = QuarkusConfigLookup.value("quarkus.sqltoy.redis.uri", uri);
				timeoutSeconds = QuarkusConfigLookup.longValue("quarkus.sqltoy.redis.timeout-seconds", timeoutSeconds);
			}
			final long effectiveTimeout = timeoutSeconds > 0 ? timeoutSeconds : DEFAULT_TIMEOUT_SECONDS;
			final String key = uri + "|" + effectiveTimeout;
			// 按 URI+超时 分段加锁:不同 Redis 的建连/关闭互不阻塞,同一 key 的创建与引用计数严格串行
			Object keyLock = keyLock(key);
			synchronized (keyLock) {
				SharedRedis target = SHARED.get(key);
				if (target == null) {
					RedisURI redisURI = RedisURI.create(uri);
					redisURI.setTimeout(Duration.ofSeconds(effectiveTimeout));
					RedisClient client = RedisClient.create(redisURI);
					StatefulRedisConnection<String, String> newConnection;
					try {
						newConnection = client.connect();
					} catch (RuntimeException e) {
						// 连接失败时释放刚创建的客户端,避免共享表里留下半初始化资源
						try {
							client.shutdown();
						} catch (RuntimeException ignore) {
							logger.debug("shutdown unconnected lettuce client failed: {}", ignore.getMessage());
						}
						throw e;
					}
					target = new SharedRedis(client, newConnection);
					SHARED.put(key, target);
				}
				target.references++;
				shared = target;
				sharedKey = key;
				connection = target.connection;
				closed = false;
			}
			SqlToyResourceRegistry.register(this);
			// URI 可能含认证信息,只记录连接成功不记录地址
			logger.debug("sqltoy quarkus lettuce redis id generator connected");
		}
	}

	@Override
	public long generateId(String key, int increment, Date expireTime) {
		StatefulRedisConnection<String, String> current = connection;
		if (current == null) {
			throw new IllegalStateException("QuarkusLettuceRedisIdGenerator has not been initialized!");
		}
		RedisCommands<String, String> commands = current.sync();
		String counterKey = GLOBAL_ID_PREFIX.concat(key);
		Long result = (increment > 1) ? commands.incrby(counterKey, increment) : commands.incr(counterKey);
		if (expireTime != null) {
			// EXPIREAT 秒级(与 Spring 版 RedisAtomicLong.expireAt 口径一致)
			commands.expireat(counterKey, Math.floorDiv(expireTime.getTime(), 1000L));
		}
		return result;
	}

	/**
	 * 释放当前实例持有的共享引用(幂等);最后一个引用释放时才关闭连接与客户端。应用关闭时由 SqlToyLifecycleObserver 经登记表调用
	 */
	public void shutdown() {
		SharedRedis current;
		String key;
		synchronized (this) {
			if (closed) {
				return;
			}
			closed = true;
			current = shared;
			key = sharedKey;
			shared = null;
			sharedKey = null;
			connection = null;
		}
		if (current == null) {
			return;
		}
		if (key == null) {
			return;
		}
		boolean lastReference = false;
		// 同一 key 的引用计数在同一把分段锁内递减;归零后从 map 移除,真正的连接关闭在锁外执行
		synchronized (keyLock(key)) {
			if (SHARED.get(key) == current) {
				current.references--;
				if (current.references <= 0) {
					SHARED.remove(key, current);
					lastReference = true;
				}
			}
		}
		if (lastReference) {
			try {
				if (current.connection != null) {
					current.connection.close();
				}
			} catch (Exception e) {
				logger.debug("close lettuce connection failed: {}", e.getMessage());
			}
			try {
				if (current.client != null) {
					current.client.shutdown();
				}
			} catch (Exception e) {
				logger.debug("shutdown lettuce client failed: {}", e.getMessage());
			}
		}
	}

	/**
	 * 仅供同包单测断言共享资源数量
	 */
	static int sharedResourceCount() {
		return SHARED.size();
	}

	/**
	 * AutoCloseable 适配
	 */
	@Override
	public void close() {
		shutdown();
	}
}
