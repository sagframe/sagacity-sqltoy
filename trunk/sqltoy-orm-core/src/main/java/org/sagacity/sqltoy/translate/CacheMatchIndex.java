package org.sagacity.sqltoy.translate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.ConcurrentModificationException;
import java.util.function.Supplier;

/**
 * 翻译缓存按列倒排索引:小写列值 → mapKey 列表,供 cache-arg / cacheMatchKeys 等值直查。
 * <p>
 * 仅缓存 mapKey,不缓存行内投影;命中后须对 live 行复验列值。按列懒建;
 * 写路径须通过 {@link CacheMatchIndexRegistry#invalidate} 整表丢弃。
 * </p>
 * <p>
 * 并发约束:缓存 map 可能在其它线程被原地写入(如 CacheUpdateWatcher 增量更新、动态翻译回写),
 * 构建期遍历属弱一致操作,可能抛 {@link ConcurrentModificationException};此处重试一次,
 * 仍失败则向上抛出,由 {@link CacheArgExactMatcher} 降级成本次查询直接按 map 序扫描,
 * 避免把并发写放大成业务查询失败。
 * </p>
 */
public final class CacheMatchIndex {

	private final HashMap<String, Object[]> cacheDataMap;
	/** 列 → (小写值 → mapKey 列表);ConcurrentHashMap 允许与 ensure 并发读已发布列 */
	private final ConcurrentHashMap<Integer, Map<String, List<String>>> colIndexes = new ConcurrentHashMap<Integer, Map<String, List<String>>>();
	/** mapKey → 构建时 map 迭代序号;供匹配器按 map 序处理候选行(复刻旧行外层优先级),volatile 安全发布 */
	private volatile Map<String, Integer> keyOrder;

	public CacheMatchIndex(HashMap<String, Object[]> cacheDataMap) {
		this.cacheDataMap = cacheDataMap;
	}

	boolean isFor(HashMap<String, Object[]> data) {
		return this.cacheDataMap == data;
	}

	/**
	 * 确保指定列已建倒排;已存在的列跳过。建成后再 put 进 colIndexes,读者只看到完整映射。
	 *
	 * @throws ConcurrentModificationException 缓存 map 正被并发结构性修改且重试仍失败
	 */
	public void ensureColumns(int... cols) {
		if (cols == null || cols.length == 0 || cacheDataMap == null || cacheDataMap.isEmpty()) {
			return;
		}
		ensureKeyOrder();
		for (int col : cols) {
			if (col < 0 || colIndexes.containsKey(Integer.valueOf(col))) {
				continue;
			}
			synchronized (this) {
				if (colIndexes.containsKey(Integer.valueOf(col))) {
					continue;
				}
				Map<String, List<String>> published = buildWithRetry(() -> buildColumn(col));
				colIndexes.put(Integer.valueOf(col), published);
			}
		}
	}

	/**
	 * 单列倒排构建(可能因缓存被并发修改抛 CME)
	 */
	private Map<String, List<String>> buildColumn(final int col) {
		Map<String, List<String>> valueKeys = new HashMap<String, List<String>>();
		List<Map.Entry<String, Object[]>> entries;
		synchronized (cacheDataMap) {
			entries = new ArrayList<Map.Entry<String, Object[]>>(cacheDataMap.entrySet());
		}
		for (Map.Entry<String, Object[]> entry : entries) {
			Object[] row = entry.getValue();
			if (row == null || col >= row.length || row[col] == null) {
				continue;
			}
			String low = row[col].toString().toLowerCase(Locale.ROOT);
			List<String> keys = valueKeys.get(low);
			if (keys == null) {
				keys = new ArrayList<String>(2);
				valueKeys.put(low, keys);
			}
			keys.add(entry.getKey());
		}
		// 对外只读:包装为不可变视图再发布,避免并发改 List
		Map<String, List<String>> published = new HashMap<String, List<String>>(valueKeys.size());
		for (Map.Entry<String, List<String>> e : valueKeys.entrySet()) {
			published.put(e.getKey(), Collections.unmodifiableList(e.getValue()));
		}
		return Collections.unmodifiableMap(published);
	}

	/**
	 * 懒建 mapKey → 迭代序号映射(一次)。索引与缓存 map 身份绑定、写路径整表失效,
	 * 故构建时的迭代序即当前 map 序;匹配器据此把候选行排回 map 序,复刻旧行外层优先级。
	 */
	private void ensureKeyOrder() {
		if (keyOrder != null) {
			return;
		}
		synchronized (this) {
			if (keyOrder != null) {
				return;
			}
			keyOrder = buildWithRetry(this::buildKeyOrder);
		}
	}

	private Map<String, Integer> buildKeyOrder() {
		Map<String, Integer> order = new HashMap<String, Integer>(cacheDataMap.size() * 2);
		List<String> keys;
		synchronized (cacheDataMap) {
			keys = new ArrayList<String>(cacheDataMap.keySet());
		}
		int seq = 0;
		for (String mapKey : keys) {
			order.put(mapKey, Integer.valueOf(seq++));
		}
		return Collections.unmodifiableMap(order);
	}

	/**
	 * 构建动作并发 CME 重试一次:原地增量更新的窗口通常极短,重试即可成功;
	 * 持续写入场景重试仍失败,交由调用方降级为单次顺序扫描(不缓存半成品)。
	 */
	private static <T> T buildWithRetry(Supplier<T> builder) {
		try {
			return builder.get();
		} catch (ConcurrentModificationException first) {
			Thread.yield();
			return builder.get();
		}
	}

	/**
	 * mapKey 的构建时迭代序号;未知 key 返回 null。
	 */
	public Integer orderOf(String mapKey) {
		Map<String, Integer> order = keyOrder;
		return (order == null) ? null : order.get(mapKey);
	}

	/**
	 * 按小写值在已建列上查找候选 mapKey(去重,保序)。
	 */
	public List<String> lookupExact(String lowerValue, int... cols) {
		return lookupExactBounded(lowerValue, Integer.MAX_VALUE, cols);
	}

	/**
	 * 该小写值在参与列上的候选数上界(按各列列表长度求和,跨列未去重)。
	 * <p>
	 * 供匹配器在复制候选前用 O(列数) 判出"候选过密":避免为了判断而先枚举上万个 mapKey。
	 * 上界是保守值,重复命中同一行时可能高估并触发一次不必要的降级扫描(结果仍正确)。
	 * </p>
	 */
	public int candidateCountUpperBound(String lowerValue, int... cols) {
		if (lowerValue == null || cols == null || cols.length == 0) {
			return 0;
		}
		int count = 0;
		for (int col : cols) {
			Map<String, List<String>> valueKeys = colIndexes.get(Integer.valueOf(col));
			if (valueKeys == null) {
				continue;
			}
			List<String> keys = valueKeys.get(lowerValue);
			if (keys != null) {
				count += keys.size();
				if (count < 0) {
					return Integer.MAX_VALUE;
				}
			}
		}
		return count;
	}

	/**
	 * 有界查找:最多返回 {@code limit} 个候选,供匹配器在"候选过密"时提前放弃并集收集。
	 * <p>
	 * 命中数达到 limit 即停止继续收集,不保证返回全部候选——调用方必须以"是否达到上限"判断是否放弃。
	 * </p>
	 *
	 * @param lowerValue 小写匹配值
	 * @param limit      候选上限(必须 &gt; 0)
	 * @param cols       参与查找的列
	 */
	public List<String> lookupExactBounded(String lowerValue, int limit, int... cols) {
		if (lowerValue == null || cols == null || cols.length == 0 || limit <= 0) {
			return Collections.emptyList();
		}
		Set<String> out = new LinkedHashSet<String>();
		for (int col : cols) {
			Map<String, List<String>> valueKeys = colIndexes.get(Integer.valueOf(col));
			if (valueKeys == null) {
				continue;
			}
			List<String> keys = valueKeys.get(lowerValue);
			if (keys == null) {
				continue;
			}
			// 逐元素加入并即时判断上限:单值命中上万行时不能先把整列候选都灌进 Set
			for (String key : keys) {
				out.add(key);
				if (out.size() >= limit) {
					return new ArrayList<String>(out);
				}
			}
		}
		if (out.isEmpty()) {
			return Collections.emptyList();
		}
		return new ArrayList<String>(out);
	}
}
