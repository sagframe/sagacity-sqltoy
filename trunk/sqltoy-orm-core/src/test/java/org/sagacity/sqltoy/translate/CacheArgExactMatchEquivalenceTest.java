package org.sagacity.sqltoy.translate;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Collection;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;

/**
 * cache-arg 等值匹配倒排实现与旧"行外层全表扫"的差分回归。
 * <p>
 * 旧实现逐行复制自倒排优化前的 ParamFilterProcessor.filterCache priorMatchEqual 段:
 * 每行只走访一次、命中即剔除一个参数。新实现为候选行按 map 序行外层(倒排缩小候选 + 序号排序)。
 * </p>
 * <p>
 * 匹配器为"候选行按 map 序行外层",与旧实现逐位同构,故两组差分均断言命中集合与剩余参数
 * 完全一致(剩余参数会进入 like 阶段,必须一致)。覆盖同名多行、重复参数、大小写变体、
 * key/名称列交叉命中、重复 key 列值、maxLimit 截断、行级过滤、空缓存/空参数。
 * </p>
 */
public class CacheArgExactMatchEquivalenceTest {

	private static final String[] NAME_POOL = { "Alpha", "beta", "ALPHA", "Gamma", "x", "Twin" };

	/** 真实缓存不变量(mapKey==keyCol):命中集合 + 剩余参数完全等价。 */
	@Test
	public void realisticCachesMatchLegacyFully() {
		Random random = new Random(20261208L);
		for (int round = 0; round < 100_000; round++) {
			Case c = randomCase(random, false);
			runCase(c, "realistic round=" + round);
		}
	}

	/** 重复 key 列值(非常规配置):行外层同构,命中集合 + 剩余参数仍须完全等价。 */
	@Test
	public void duplicateKeyColumnCachesMatchLegacyFully() {
		Random random = new Random(20261209L);
		for (int round = 0; round < 50_000; round++) {
			Case c = randomCase(random, true);
			runCase(c, "dupKey round=" + round);
		}
	}

	/** 降级路径:预算 0 强制"按 map 序直接扫描",结果须与旧实现完全一致。 */
	@Test
	public void forcedScanFallbackMatchesLegacyFully() {
		Random random = new Random(20261210L);
		for (int round = 0; round < 30_000; round++) {
			Case c = randomCase(random, false);
			runCase(c, "forcedScan round=" + round, Integer.valueOf(0));
		}
	}

	/** 极小预算(2):随机数据下并集经常超预算而降级,两条路径都须与旧实现一致。 */
	@Test
	public void tightBudgetFallbackMatchesLegacyFully() {
		Random random = new Random(20261211L);
		for (int round = 0; round < 30_000; round++) {
			Case c = randomCase(random, true);
			runCase(c, "tightBudget round=" + round, Integer.valueOf(2));
		}
	}

	/**
	 * 构建期被并发修改:重试一次成功则照常建索引;两次都失败则本次查询降级扫描(此时并发写已停,
	 * 扫描可完成)。注意本用例的 FlakyMap 只破坏 keySet(构建路径),降级扫描仍可能 CME 的真实边界
	 * 见 {@link #sustainedConcurrentModificationStillFailsLoudly()}。
	 */
	@Test
	public void concurrentModificationDuringIndexBuildIsAbsorbed() {
		// 一次 CME:重试成功,索引建立且结果正确
		FlakyMap cache = new FlakyMap(1);
		cache.put("m1", new Object[] { "k1", "Twin", Integer.valueOf(1) });
		cache.put("m2", new Object[] { "k2", "Twin", Integer.valueOf(1) });
		CacheMatchIndex index = new CacheMatchIndex(cache);
		Set<Object> matched = new HashSet<Object>();
		CacheArgExactMatcher.matchExact(cache, index, null, low("twin", "twin"), 0, new int[] { 1 }, 500, 0, null,
				matched::add);
		assertEquals(keySet("k1", "k2"), matched);
		assertNotNull(index.orderOf("m1"), "重试成功后应已发布 map 序号(未走降级)");

		// 两次 CME:重试仍失败,降级扫描,结果仍正确且不抛出
		FlakyMap flaky = new FlakyMap(2);
		flaky.put("m1", new Object[] { "k1", "Twin", Integer.valueOf(1) });
		flaky.put("m2", new Object[] { "k2", "Twin", Integer.valueOf(1) });
		CacheMatchIndex flakyIndex = new CacheMatchIndex(flaky);
		Set<Object> fallbackMatched = new HashSet<Object>();
		assertDoesNotThrow(() -> CacheArgExactMatcher.matchExact(flaky, flakyIndex, null, low("twin", "twin"), 0,
				new int[] { 1 }, 500, 0, null, fallbackMatched::add));
		assertEquals(keySet("k1", "k2"), fallbackMatched, "降级扫描仍须命中两行");
		assertNull(flakyIndex.orderOf("m1"), "索引未建成时应保持未发布状态");
	}

	/**
	 * 持续并发写:构建与降级扫描都抛 CME 时必须"响亮失败",不得静默返回空集合或部分结果。
	 * <p>
	 * 锁定的真实边界:降级只吸收构建期的一次性 CME;扫描直接迭代 {@code HashMap.values()},
	 * 持续结构性修改下仍会抛 CME,交由调用方 fail-policy 处理(fail-fast 报错 / tighten 恒 0 行),
	 * 与倒排优化前全表扫的暴露面一致。
	 * </p>
	 */
	@Test
	public void sustainedConcurrentModificationStillFailsLoudly() {
		ScanFlakyMap cache = new ScanFlakyMap(2);
		cache.put("m1", new Object[] { "k1", "Twin", Integer.valueOf(1) });
		cache.put("m2", new Object[] { "k2", "Twin", Integer.valueOf(1) });
		CacheMatchIndex index = new CacheMatchIndex(cache);
		Set<Object> matched = new HashSet<Object>();
		assertThrows(ConcurrentModificationException.class,
				() -> CacheArgExactMatcher.matchExact(cache, index, null, low("twin", "twin"), 0, new int[] { 1 }, 500,
						0, null, matched::add));
		assertTrue(matched.isEmpty(), "扫描在首行前即失败,不得产出部分结果");
		assertNull(index.orderOf("m1"), "索引未建成,不得发布半成品");
	}

	/** 首次 N 次 keySet 迭代抛 CME,用于稳定复现"构建期被并发结构性修改" */
	static class FlakyMap extends HashMap<String, Object[]> {
		private static final long serialVersionUID = 1L;
		private int remainingFailures;

		FlakyMap(int failures) {
			this.remainingFailures = failures;
		}

		@Override
		public Set<String> keySet() {
			final Set<String> real = super.keySet();
			if (remainingFailures <= 0) {
				return real;
			}
			return new AbstractSet<String>() {
				@Override
				public Iterator<String> iterator() {
					if (remainingFailures > 0) {
						remainingFailures--;
						throw new ConcurrentModificationException("simulated concurrent put");
					}
					return real.iterator();
				}

				@Override
				public int size() {
					return real.size();
				}
			};
		}
	}

	/** 构建期 keySet 与降级扫描 values() 都抛 CME,模拟"并发结构性修改持续存在" */
	static class ScanFlakyMap extends FlakyMap {
		private static final long serialVersionUID = 1L;

		ScanFlakyMap(int failures) {
			super(failures);
		}

		@Override
		public Collection<Object[]> values() {
			throw new ConcurrentModificationException("simulated concurrent put during fallback scan");
		}
	}

	private static List<String> low(String... values) {
		List<String> out = new ArrayList<String>(values.length);
		for (String value : values) {
			out.add(value.toLowerCase(Locale.ROOT));
		}
		return out;
	}

	private static Set<Object> keySet(String... keys) {
		Set<Object> out = new HashSet<Object>();
		for (String key : keys) {
			out.add(key);
		}
		return out;
	}

	private static void runCase(Case c, String label) {
		runCase(c, label, null);
	}

	/** candidateBudget 为 null 走默认预算;非 null 时走显式预算,用于覆盖"并集超预算降级扫描"分支。 */
	private static void runCase(Case c, String label, Integer candidateBudget) {
		List<String> legacyParams = lowercased(c.params);
		Set<Object> legacyMatched = new HashSet<Object>();
		legacyExact(c.cache, legacyParams, 0, c.matchIndexes, c.maxLimit, c.filter, legacyMatched);

		List<String> newParams = lowercased(c.params);
		Set<Object> newMatched = new HashSet<Object>();
		CacheMatchIndex index = new CacheMatchIndex(c.cache);
		if (candidateBudget == null) {
			CacheArgExactMatcher.matchExact(c.cache, index, null, newParams, 0, c.matchIndexes, c.maxLimit, 0,
					c.filter, newMatched::add);
		} else {
			CacheArgExactMatcher.matchExact(c.cache, index, null, newParams, 0, c.matchIndexes, c.maxLimit, 0,
					c.filter, newMatched::add, candidateBudget.intValue());
		}

		String caseDesc = label + " cache=" + dump(c.cache) + " params=" + c.params + " maxLimit=" + c.maxLimit
				+ " filter=" + (c.filter != null) + " matchIndexes=" + java.util.Arrays.toString(c.matchIndexes);
		assertEquals(toStrSet(legacyMatched), toStrSet(newMatched), "命中集合分歧: " + caseDesc);
		assertEquals(legacyParams, newParams, "剩余参数分歧: " + caseDesc);
	}

	private static Case randomCase(Random random, boolean allowDupKeyCol) {
		Case c = new Case();
		int rows = random.nextInt(13);
		c.cache = new HashMap<String, Object[]>();
		List<String> keyPool = new ArrayList<String>();
		for (int i = 0; i < rows; i++) {
			String keyCol = (allowDupKeyCol && !keyPool.isEmpty() && random.nextInt(5) == 0)
					? keyPool.get(random.nextInt(keyPool.size()))
					: "k" + i;
			keyPool.add(keyCol);
			String name = NAME_POOL[random.nextInt(NAME_POOL.length)];
			Object nameCol = (random.nextInt(10) == 0) ? null : name;
			// 真实缓存 mapKey==keyCol;对抗场景 mapKey 独立而 keyCol 可重复
			String mapKey = allowDupKeyCol ? "k" + i : keyCol;
			c.cache.put(mapKey, new Object[] { keyCol, nameCol, random.nextInt(3) });
		}
		c.params = new ArrayList<String>();
		int paramCnt = random.nextInt(7);
		for (int i = 0; i < paramCnt; i++) {
			int src = random.nextInt(10);
			String p;
			if (src < 4 && !keyPool.isEmpty()) {
				p = keyPool.get(random.nextInt(keyPool.size()));
			} else if (src < 8) {
				p = NAME_POOL[random.nextInt(NAME_POOL.length)];
			} else {
				p = "noise" + random.nextInt(3);
			}
			if (random.nextInt(3) == 0) {
				p = p.toUpperCase(Locale.ROOT);
			}
			c.params.add(p);
		}
		c.maxLimit = 1 + random.nextInt(8);
		c.filter = (random.nextInt(3) == 0) ? (row -> Integer.valueOf(1).equals(row[2])) : null;
		c.matchIndexes = (random.nextInt(4) == 0) ? new int[] { 1, 2 } : new int[] { 1 };
		return c;
	}

	private static final class Case {
		HashMap<String, Object[]> cache;
		List<String> params;
		int maxLimit;
		Predicate<Object[]> filter;
		int[] matchIndexes;
	}

	private static List<String> lowercased(List<String> in) {
		List<String> out = new ArrayList<String>(in.size());
		for (String p : in) {
			out.add(p.toLowerCase(Locale.ROOT));
		}
		return out;
	}

	/** 旧行外层全表扫等值阶段(逐行复制自倒排优化前),like 阶段不在本差分范围。 */
	private static void legacyExact(HashMap<String, Object[]> cache, List<String> paramValueAry, int cacheKeyIndex,
			int[] matchIndexes, int maxLimit, Predicate<Object[]> include, Set<Object> matchedKeys) {
		if (cache.isEmpty() || paramValueAry.isEmpty()) {
			return;
		}
		List<String> matchLowAry = new ArrayList<String>();
		for (String p : paramValueAry) {
			matchLowAry.add(p.toLowerCase(Locale.ROOT));
		}
		for (Object[] cacheRow : cache.values()) {
			Object keyCode = cacheRow[cacheKeyIndex];
			if (keyCode == null) {
				continue;
			}
			boolean ok = true;
			if (include != null) {
				ok = include.test(cacheRow);
			}
			if (ok) {
				String keyLow = keyCode.toString().toLowerCase(Locale.ROOT);
				String[] lowMatchValues = new String[matchIndexes.length];
				for (int j = 0; j < matchIndexes.length; j++) {
					int col = matchIndexes[j];
					lowMatchValues[j] = (col < cacheRow.length && cacheRow[col] != null)
							? cacheRow[col].toString().toLowerCase(Locale.ROOT)
							: null;
				}
				skipLoop: for (int i = 0; i < paramValueAry.size(); i++) {
					String matchStr = matchLowAry.get(i);
					if (matchStr.equals(keyLow)) {
						matchedKeys.add(keyCode);
						matchLowAry.remove(i);
						paramValueAry.remove(i);
						break;
					}
					for (int m = 0; m < lowMatchValues.length; m++) {
						if (lowMatchValues[m] != null && matchStr.equals(lowMatchValues[m])) {
							matchedKeys.add(keyCode);
							matchLowAry.remove(i);
							paramValueAry.remove(i);
							break skipLoop;
						}
					}
				}
				if (paramValueAry.isEmpty() || matchedKeys.size() >= maxLimit) {
					break;
				}
			}
		}
	}

	private static Set<String> toStrSet(Set<Object> in) {
		Set<String> out = new HashSet<String>();
		for (Object o : in) {
			out.add(String.valueOf(o));
		}
		return out;
	}

	private static String dump(HashMap<String, Object[]> cache) {
		StringBuilder sb = new StringBuilder("{");
		for (java.util.Map.Entry<String, Object[]> e : cache.entrySet()) {
			sb.append(e.getKey()).append('=').append(java.util.Arrays.toString(e.getValue())).append(',');
		}
		return sb.append('}').toString();
	}
}
