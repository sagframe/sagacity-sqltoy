package org.sagacity.sqltoy.quarkus.deployment.support;

import java.util.Date;
import java.util.concurrent.atomic.AtomicLong;

import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.integration.DistributeIdGenerator;

/**
 * @project sagacity-sqltoy
 * @description 测试用分布式 ID 生成器(不依赖 Redis):验证
 *              quarkus.sqltoy.distribute-id-generator-class 显式覆盖时,sqltoy
 *              使用配置指定的实现而非按 classpath 装配的内置 Lettuce 实现
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class SeqDistributeIdGenerator implements DistributeIdGenerator {

	private static final AtomicLong SEQUENCE = new AtomicLong(7000);

	private static volatile boolean initialized;

	@Override
	public void initialize(AppContext appContext) {
		initialized = true;
	}

	@Override
	public long generateId(String key, int increment, Date expireTime) {
		return SEQUENCE.addAndGet(Math.max(increment, 1));
	}

	public static boolean isInitialized() {
		return initialized;
	}
}
