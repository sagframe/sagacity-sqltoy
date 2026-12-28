package org.sagacity.sqltoy.quarkus.cache;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.sagacity.sqltoy.translate.cache.TranslateCacheManager;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;

/**
 * @project sagacity-sqltoy
 * @description 基于原生 Caffeine 的缓存翻译管理器(Quarkus 环境无 Spring 的
 *              CaffeineCacheManager,故不依赖 Spring Cache 抽象直接管理 Cache 对象):应用引入
 *              caffeine 依赖并配置 quarkus.sqltoy.cache-type=caffeine 时启用(扩展按
 *              classpath 条件装配为本管理器)。
 *              <li>规格语义与 Spring 版 TranslateCaffeineManager 对齐:heap 为缓存最大条数(<100
 *              时统一按 1000), keepAlive 为写入后过期秒数;caffeine 仅 heap
 *              层,offHeap/diskSize 配置被忽略</li>
 *              <li>缓存对象按 cacheName 隔离、随本管理器实例销毁而释放;put(null) 表示清空</li>
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class QuarkusTranslateCaffeineManager extends TranslateCacheManager {

	private static final Logger logger = LoggerFactory.getLogger(QuarkusTranslateCaffeineManager.class);

	/**
	 * cacheName -&gt; 缓存对象(按 cacheName 懒建,并发安全)
	 */
	private final Map<String, Cache<String, HashMap<String, Object[]>>> caches = new ConcurrentHashMap<>();

	/**
	 * 已完成初始化标记(init 之后才可读写)
	 */
	private volatile boolean initialized;

	@Override
	public HashMap<String, Object[]> getCache(String cacheName, String cacheType) {
		Cache<String, HashMap<String, Object[]>> cache = (cacheName == null) ? null : caches.get(cacheName);
		if (cache == null) {
			return null;
		}
		return cache.getIfPresent(StringUtil.isNotBlank(cacheType) ? cacheType : cacheName);
	}

	@Override
	public boolean hasCache(String cacheName) {
		return cacheName != null && caches.containsKey(cacheName);
	}

	@Override
	public void put(TranslateConfigModel cacheConfig, String cacheName, String cacheType,
			HashMap<String, Object[]> cacheValue) {
		if (!initialized || cacheName == null) {
			return;
		}
		Cache<String, HashMap<String, Object[]>> cache = caches.computeIfAbsent(cacheName,
				name -> buildCache(cacheConfig));
		String key = StringUtil.isBlank(cacheType) ? cacheName : cacheType;
		// 缓存值设置为null表示清除缓存
		if (cacheValue == null) {
			if (StringUtil.isBlank(cacheType)) {
				cache.invalidateAll();
			} else {
				cache.invalidate(key);
			}
			return;
		}
		cache.put(key, cacheValue);
	}

	@Override
	public void clear(String cacheName, String cacheType) {
		Cache<String, HashMap<String, Object[]>> cache = (cacheName == null) ? null : caches.get(cacheName);
		if (cache == null) {
			return;
		}
		if (StringUtil.isBlank(cacheType)) {
			cache.invalidateAll();
		} else {
			cache.invalidate(cacheType);
		}
	}

	@Override
	public boolean isStoreByValue(TranslateConfigModel cacheConfig) {
		// caffeine仅支持heap层(put忽略offHeap/diskSize配置),存储始终为by-reference
		return false;
	}

	@Override
	public boolean init() {
		initialized = true;
		logger.debug("started sqltoy quarkus caffeine translate cache manager");
		return true;
	}

	@Override
	public void destroy() {
		for (Cache<String, HashMap<String, Object[]>> cache : caches.values()) {
			cache.invalidateAll();
		}
		caches.clear();
		initialized = false;
	}

	/**
	 * 驱动全部缓存执行挂起的维护动作(条数驱逐/过期清理)。caffeine 的驱逐是摊销异步进行的, 写入高峰后缓存规模可能短暂超过 heap
	 * 上限,需要即时收敛(如加载完初始缓存)时可显式调用
	 */
	public void cleanUp() {
		for (Cache<String, HashMap<String, Object[]>> cache : caches.values()) {
			cache.cleanUp();
		}
	}

	/**
	 * 按翻译配置的缓存规格构造 Cache
	 */
	private Cache<String, HashMap<String, Object[]>> buildCache(TranslateConfigModel cacheConfig) {
		Caffeine<Object, Object> builder = Caffeine.newBuilder();
		if (cacheConfig != null) {
			// 如heap设置为负数表示不限制大小,当>=1 && <100时统一设置为1000
			if (cacheConfig.getHeap() > 0) {
				builder.maximumSize(cacheConfig.getHeap() < 100 ? 1000 : cacheConfig.getHeap());
			}
			if (cacheConfig.getKeepAlive() > 0) {
				builder.expireAfterWrite(Duration.ofSeconds(cacheConfig.getKeepAlive()));
			}
		}
		@SuppressWarnings("unchecked")
		Cache<String, HashMap<String, Object[]>> cache = (Cache<String, HashMap<String, Object[]>>) (Cache<?, ?>) builder
				.build();
		return cache;
	}
}
