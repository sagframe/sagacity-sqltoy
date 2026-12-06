package org.sagacity.sqltoy.quarkus.deployment;

import java.util.Map;

import com.github.fppt.jedismock.RedisServer;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;

/**
 * @project sagacity-sqltoy
 * @description 测试期嵌入式 Redis(jedis-mock):在应用启动前拉起随机端口的 Redis,并把连接地址作为
 *              quarkus.sqltoy.redis.uri 注入,供内置 Lettuce 分布式 ID 生成器连接;测试结束释放。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class EmbeddedRedisResource implements QuarkusTestResourceLifecycleManager {

	/**
	 * 当前嵌入式 Redis 的端口(应用启动后测试内经 lettuce 直连复核计数器)
	 */
	private static volatile int port = -1;

	private RedisServer redisServer;

	@Override
	public Map<String, String> start() {
		try {
			redisServer = RedisServer.newRedisServer().start();
			port = redisServer.getBindPort();
			return Map.of("quarkus.sqltoy.redis.uri", "redis://127.0.0.1:" + port);
		} catch (Exception e) {
			throw new IllegalStateException("failed to start embedded redis", e);
		}
	}

	@Override
	public void stop() {
		if (redisServer != null) {
			try {
				redisServer.stop();
			} catch (Exception ignored) {
			}
		}
		port = -1;
	}

	/**
	 * @return 嵌入式 Redis 的验证连接地址
	 */
	public static String uri() {
		return "redis://127.0.0.1:" + port;
	}
}
