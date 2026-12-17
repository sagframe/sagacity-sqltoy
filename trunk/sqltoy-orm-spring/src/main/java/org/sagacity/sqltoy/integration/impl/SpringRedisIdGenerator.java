package org.sagacity.sqltoy.integration.impl;

import java.util.Date;

import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.integration.DistributeIdGenerator;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericToStringSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;

/**
 * @project sagacity-sqltoy
 * @description 基于spring的redis模式的分布式id生成器
 * @author zhongxuchen
 * @version v1.0, Date:2022年6月14日
 * @modify 2022年6月14日,修改说明;2026-12-15,复用计数器模板,避免每次生成id都new RedisAtomicLong/RedisTemplate
 */
public class SpringRedisIdGenerator implements DistributeIdGenerator {
	/**
	 * 全局ID的前缀符号,用于避免在redis中跟其它业务场景发生冲突
	 */
	private final static String GLOBAL_ID_PREFIX = "SQLTOY_GL_ID:";
	/**
	 * 复用同一个计数器模板:key/value序列化口径与RedisAtomicLong保持一致,
	 * 保证兼容已有的SQLTOY_GL_ID计数key。
	 */
	private volatile RedisTemplate<String, Long> counterTemplate;

	@Override
	public long generateId(String key, int increment, Date expireTime) {
		String realKey = GLOBAL_ID_PREFIX.concat(key);
		// 默认每次加1，否则一次提取指定数量
		long delta = increment > 1 ? increment : 1L;
		Long value = counterTemplate.opsForValue().increment(realKey, delta);
		// 设置过期时间:先完成计数再加过期，保证首次创建key时TTL也生效
		if (expireTime != null) {
			counterTemplate.expireAt(realKey, expireTime);
		}
		return value == null ? 0L : value.longValue();
	}

	/**
	 * 初始化
	 */
	@Override
	public void initialize(AppContext appContext) {
		if (counterTemplate == null) {
			// 这里比较特殊，不能根据类型获取(会获取到redisTemplate和stringRedisTemplate 两个)
			RedisTemplate<?, ?> redisTemplate = (RedisTemplate<?, ?>) appContext.getBean("redisTemplate");
			RedisTemplate<String, Long> template = new RedisTemplate<String, Long>();
			template.setConnectionFactory(redisTemplate.getConnectionFactory());
			// 与RedisAtomicLong保持一致的key/value序列化方式
			template.setKeySerializer(RedisSerializer.string());
			template.setValueSerializer(new GenericToStringSerializer<Long>(Long.class));
			template.afterPropertiesSet();
			counterTemplate = template;
		}
	}

}
