package org.sagacity.sqltoy.quarkus.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;

/**
 * @project sagacity-sqltoy
 * @description QuarkusTranslateCaffeineManager(原生 Caffeine 实现)行为单测: 增量
 *              put/整体清空/按类型清除/by-reference 语义/init 与 destroy 生命周期/heap 与
 *              keepAlive 规格。
 */
public class QuarkusTranslateCaffeineManagerTest {

	private static TranslateConfigModel config(int heap, int keepAlive) {
		TranslateConfigModel model = new TranslateConfigModel();
		model.setCache("dictCache");
		model.setHeap(heap);
		model.setKeepAlive(keepAlive);
		return model;
	}

	private static HashMap<String, Object[]> data(String key, Object... values) {
		HashMap<String, Object[]> cache = new HashMap<>();
		cache.put(key, values);
		return cache;
	}

	private static int countPresent(QuarkusTranslateCaffeineManager manager, String cacheName, int types) {
		int present = 0;
		for (int i = 0; i < types; i++) {
			if (manager.getCache(cacheName, "TYPE_" + i) != null) {
				present++;
			}
		}
		return present;
	}

	@Test
	public void putGetClearFollowTranslateCacheManagerContract() {
		QuarkusTranslateCaffeineManager manager = new QuarkusTranslateCaffeineManager();
		assertTrue(manager.init());
		// init 之前/未定义的缓存返回 null 与 false
		assertFalse(manager.hasCache("dictCache"));
		assertNull(manager.getCache("dictCache", "STATUS"));

		HashMap<String, Object[]> statusData = data("1", "启用");
		manager.put(config(1000, 60), "dictCache", "STATUS", statusData);
		HashMap<String, Object[]> typeData = data("MENU", "菜单");
		manager.put(config(1000, 60), "dictCache", "TYPE", typeData);
		assertTrue(manager.hasCache("dictCache"));
		// by-reference 语义:取回的是同一引用(原地修改即生效)
		assertSame(statusData, manager.getCache("dictCache", "STATUS"));
		assertSame(typeData, manager.getCache("dictCache", "TYPE"));

		// 未指定 cacheType 时以 cacheName 为 key 存取
		HashMap<String, Object[]> whole = data("all", "全部");
		manager.put(config(1000, 60), "dictCache", null, whole);
		assertSame(whole, manager.getCache("dictCache", null));

		// 按类型清除
		manager.put(config(1000, 60), "dictCache", "STATUS", null);
		assertNull(manager.getCache("dictCache", "STATUS"));
		assertSame(typeData, manager.getCache("dictCache", "TYPE"));
		// cacheType 为空表示清空整个缓存
		manager.clear("dictCache", null);
		assertNull(manager.getCache("dictCache", "TYPE"));
		assertNull(manager.getCache("dictCache", null));
		// clear 不存在的缓存不报错
		manager.clear("notExists", "STATUS");

		// 重新装入后 destroy 释放全部
		manager.put(config(1000, 60), "dictCache", "STATUS", statusData);
		manager.destroy();
		assertFalse(manager.hasCache("dictCache"));
		assertNull(manager.getCache("dictCache", "STATUS"));
	}

	@Test
	public void byValueIsAlwaysFalseRegardlessOfOffHeapConfig() {
		QuarkusTranslateCaffeineManager manager = new QuarkusTranslateCaffeineManager();
		TranslateConfigModel model = config(1000, 60);
		model.setOffHeap(10);
		model.setDiskSize(20);
		// caffeine 仅 heap 层,offHeap/diskSize 配置不触发整体复制路径
		assertFalse(manager.isStoreByValue(model));
		assertFalse(manager.isStoreByValue(null));
	}

	@Test
	public void heapAndKeepAliveSpecAreApplied() throws Exception {
		QuarkusTranslateCaffeineManager manager = new QuarkusTranslateCaffeineManager();
		assertTrue(manager.init());
		// heap=5(<100 统一按 1000):写入 1100 个类型后收敛到 1000 条以内(caffeine 为 TinyLFU 摊销驱逐,
		// 驱动挂起的维护动作后规模收敛到上限之内;不保证淘汰最早写入者,仅断言总量)
		manager.put(config(5, 60), "bounded", "TYPE_0", data("k", "v"));
		for (int i = 1; i < 1100; i++) {
			manager.put(config(5, 60), "bounded", "TYPE_" + i, data("k", "v"));
		}
		manager.cleanUp();
		int present = countPresent(manager, "bounded", 1100);
		assertTrue(present <= 1000, "超出最大条数后总量应收敛到 1000 以内,实际: " + present);
		assertTrue(present >= 950, "淘汰不应过度,实际保留: " + present);

		// heap>=100 时按配置值生效:heap=200,写入 500 个类型后收敛到 200 条以内
		manager.put(config(200, 60), "bounded200", "TYPE_0", data("k", "v"));
		for (int i = 1; i < 500; i++) {
			manager.put(config(200, 60), "bounded200", "TYPE_" + i, data("k", "v"));
		}
		manager.cleanUp();
		int present200 = countPresent(manager, "bounded200", 500);
		assertTrue(present200 <= 200, "heap=200 时总量应收敛到 200 以内,实际: " + present200);
		assertTrue(present200 >= 150, "heap=200 时淘汰不应过度,实际保留: " + present200);

		// keepAlive=1 秒:写入后过期
		manager.put(config(1000, 1), "expiring", "STATUS", data("1", "启用"));
		assertEquals(1, manager.getCache("expiring", "STATUS").size());
		Thread.sleep(1500L);
		assertNull(manager.getCache("expiring", "STATUS"), "超过 keepAlive 后缓存应过期");
		manager.destroy();
	}
}
