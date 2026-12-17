package org.sagacity.sqltoy.translate;

import java.util.HashMap;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按 (cacheName, cacheType) 管理 {@link CacheMatchIndex};写路径整表 invalidate,读路径懒创建。
 */
public final class CacheMatchIndexRegistry {

	private final ConcurrentHashMap<String, CacheMatchIndex> indexes = new ConcurrentHashMap<String, CacheMatchIndex>();

	static String registryKey(String cacheName, String cacheType) {
		String name = cacheName == null ? "" : cacheName.toLowerCase(Locale.ROOT);
		String type = cacheType == null ? "" : cacheType.toLowerCase(Locale.ROOT);
		return name + '\0' + type;
	}

	/**
	 * 获取或创建与当前 cacheDataMap 身份绑定的索引;map 被整体替换后自动换新。
	 */
	public CacheMatchIndex getOrCreate(String cacheName, String cacheType, HashMap<String, Object[]> cacheDataMap) {
		if (cacheDataMap == null) {
			return new CacheMatchIndex(new HashMap<String, Object[]>(0));
		}
		String key = registryKey(cacheName, cacheType);
		CacheMatchIndex existing = indexes.get(key);
		if (existing != null && existing.isFor(cacheDataMap)) {
			return existing;
		}
		return indexes.compute(key, (k, old) -> {
			if (old != null && old.isFor(cacheDataMap)) {
				return old;
			}
			return new CacheMatchIndex(cacheDataMap);
		});
	}

	/**
	 * 丢弃索引。{@code cacheType == null} 时清除该 cacheName 下全部 type。
	 */
	public void invalidate(String cacheName, String cacheType) {
		if (cacheName == null) {
			return;
		}
		if (cacheType == null) {
			invalidateAll(cacheName);
			return;
		}
		indexes.remove(registryKey(cacheName, cacheType));
	}

	public void invalidateAll(String cacheName) {
		if (cacheName == null) {
			return;
		}
		String prefix = cacheName.toLowerCase(Locale.ROOT) + '\0';
		indexes.keySet().removeIf(k -> k.startsWith(prefix));
	}

	public void clear() {
		indexes.clear();
	}
}
