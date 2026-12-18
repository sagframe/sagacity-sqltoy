package org.sagacity.sqltoy.translate;

import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * cache-arg / cacheMatchKeys 等值匹配:借助 {@link CacheMatchIndex} Hash 直查候选行,避免全表扫。
 * <p>
 * 金标准语义(与历史行外层全表扫完全一致):按缓存 map 迭代序逐行处理,每行命中即剔除
 * 第一个匹配的剩余参数,每行至多消费一个参数、每个参数至多命中一行;命中数按唯一 key 列值
 * 计,达到 maxLimit 即停止。倒排只用于把"可能命中的行"从全表缩小到候选并集,再按索引构建时
 * 记录的 map 序号({@link CacheMatchIndex#orderOf})排回 map 序行外层处理——因此截断边界、
 * 重复参数、大小写变体、key/名称列交叉命中的结果与旧实现逐位一致,且无需全表扫描。
 * </p>
 * <p>
 * 两种降级路径(均退化为等效的"按 map 序行外层扫描",结果不变,只损失性能):
 * <ol>
 * 1) 候选并集超过预算(如单个值命中上万行):继续枚举候选毫无收益,直接扫描到 maxLimit 即停;</li>
 * 2) 索引构建期间缓存被其它线程结构性修改(CME)且重试仍失败:本查询改为直接扫描。</li>
 * </ol>
 * </p>
 * <p>
 * <b>降级只吸收"构建期"的一次性 CME,不是并发安全的保证</b>:降级扫描同样直接迭代调用方的
 * {@code HashMap.values()},若并发结构性修改持续存在(watcher 大批量增量、高频动态回写),
 * 扫描仍会抛 {@link ConcurrentModificationException} 并向上传播——这与倒排优化前的全表扫
 * 暴露面相同,不是本实现新增的失败面。失败方向是安全的:调用方 fail-fast 会响亮报错,
 * tighten 会收紧为单 null 哨兵(恒 0 行),不会错误放宽查询。根治需缓存 map 线程安全化
 * 或把写路径串行化(见 docs/performance-analysis.md §3.1)。
 * </p>
 * <p>
 * 命中前对 live 行复验 key/比较列小写值,避免倒排陈旧导致假阳性并错误剔除参数。
 * </p>
 */
public final class CacheArgExactMatcher {

	private static final Logger logger = LoggerFactory.getLogger(CacheArgExactMatcher.class);

	/** 候选并集预算下限:小 maxLimit 时也允许一定规模的并集,避免频繁降级 */
	private static final int MIN_CANDIDATE_BUDGET = 1024;

	private CacheArgExactMatcher() {
	}

	/**
	 * @param cacheDataMap       当前缓存
	 * @param index              倒排索引(会 ensure 所需列与 map 序号)
	 * @param paramValueAry      原始参数(与 matchLowAry 同步剔除)
	 * @param matchLowAry        小写匹配串
	 * @param cacheKeyIndex      结果 key 列
	 * @param matchIndexes       名称等比较列
	 * @param maxLimit           最大命中数(按唯一 key 列值计)
	 * @param alreadyMatchedSize 已有命中数(通常 0)
	 * @param include            行级过滤,true 表示可匹配
	 * @param onHit              命中回调(写入 matchedKeys)
	 */
	public static void matchExact(HashMap<String, Object[]> cacheDataMap, CacheMatchIndex index,
			List<String> paramValueAry, List<String> matchLowAry, int cacheKeyIndex, int[] matchIndexes, int maxLimit,
			int alreadyMatchedSize, Predicate<Object[]> include, Consumer<Object> onHit) {
		matchExact(cacheDataMap, index, paramValueAry, matchLowAry, cacheKeyIndex, matchIndexes, maxLimit,
				alreadyMatchedSize, include, onHit, candidateBudget(maxLimit));
	}

	/**
	 * 候选并集预算:超过则该次查询降级为直接扫描。取 maxLimit 的 4 倍(下限 1024),
	 * 既覆盖"少量大 IN 列表"的常规形态,又让"单值命中上万行"提前止损。
	 */
	static int candidateBudget(int maxLimit) {
		return Math.max(maxLimit * 4, MIN_CANDIDATE_BUDGET);
	}

	/**
	 * 带显式候选预算的重载(包内可见,便于用例覆盖降级路径)。
	 */
	static void matchExact(HashMap<String, Object[]> cacheDataMap, CacheMatchIndex index,
			List<String> paramValueAry, List<String> matchLowAry, int cacheKeyIndex, int[] matchIndexes, int maxLimit,
			int alreadyMatchedSize, Predicate<Object[]> include, Consumer<Object> onHit, int candidateBudget) {
		if (cacheDataMap == null || cacheDataMap.isEmpty() || matchLowAry == null || matchLowAry.isEmpty()
				|| alreadyMatchedSize >= maxLimit) {
			return;
		}
		int[] cols = mergeCols(cacheKeyIndex, matchIndexes);
		Map<Integer, String> orderedCandidates = null;
		if (ensureIndex(index, cols)) {
			orderedCandidates = collectCandidates(index, matchLowAry, cols, candidateBudget);
		}
		Set<Object> hitKeys = new HashSet<Object>();
		int matched = alreadyMatchedSize;
		if (orderedCandidates != null) {
			// 候选行按 map 迭代序号排序(TreeMap 以序号为键天然去重),复刻旧行外层优先级;
			// 非候选行在旧实现中不产生命中,跳过不影响结果
			for (String mapKey : orderedCandidates.values()) {
				if (matched >= maxLimit || matchLowAry.isEmpty()) {
					break;
				}
				if (applyRow(cacheDataMap.get(mapKey), cols, paramValueAry, matchLowAry, cacheKeyIndex, include, onHit,
						hitKeys)) {
					matched = alreadyMatchedSize + hitKeys.size();
				}
			}
			return;
		}
		// 降级:按 map 迭代序直接扫描(候选过密/索引构建被并发修改打断),与旧实现同一算法。
		// 注意:此处直接迭代调用方 HashMap,持续并发结构性修改仍会抛 CME(与旧实现一致),
		// 不吞掉——失败方向安全(调用方 fail-fast 报错/tighten 收紧),吞掉才会静默产出错值
		List<Object[]> rows;
		synchronized (cacheDataMap) {
			rows = new ArrayList<Object[]>(cacheDataMap.values());
		}
		for (Object[] row : rows) {
			if (matched >= maxLimit || matchLowAry.isEmpty()) {
				break;
			}
			if (applyRow(row, cols, paramValueAry, matchLowAry, cacheKeyIndex, include, onHit, hitKeys)) {
				matched = alreadyMatchedSize + hitKeys.size();
			}
		}
	}

	/**
	 * 确保索引可用;缓存正被并发结构性修改导致"构建期"CME 时降级(返回 false),不在此处抛出。
	 * 仅覆盖构建期:随后的降级扫描仍可能因同样的并发修改抛 CME,见类注释。
	 */
	private static boolean ensureIndex(CacheMatchIndex index, int[] cols) {
		try {
			index.ensureColumns(cols);
			return true;
		} catch (ConcurrentModificationException e) {
			logger.debug("translate cache is being modified concurrently, cache-arg exact match falls back to scan");
			return false;
		}
	}

	/**
	 * 收集候选并集;超过预算返回 null 表示放弃并集、由调用方降级扫描。
	 */
	private static Map<Integer, String> collectCandidates(CacheMatchIndex index, List<String> matchLowAry, int[] cols,
			int budget) {
		Map<Integer, String> orderedCandidates = new TreeMap<Integer, String>();
		for (String matchStr : matchLowAry) {
			int remaining = budget - orderedCandidates.size();
			if (remaining <= 0) {
				return null;
			}
			// 多取 1 个:一旦取满 limit 说明该值可能还有更多候选,并集不再完整,必须降级扫描
			int limit = remaining + 1;
			// 先用列表长度(上界,O(列数))判"候选过密",避免为判断而先复制上万个 mapKey
			if (index.candidateCountUpperBound(matchStr, cols) >= limit) {
				return null;
			}
			List<String> keys = index.lookupExactBounded(matchStr, limit, cols);
			if (keys.size() >= limit) {
				return null;
			}
			for (String mapKey : keys) {
				Integer order = index.orderOf(mapKey);
				if (order == null) {
					// key 在 keyOrder 快照之后才写入(写路径失效索引前的竞态):
					// 放弃候选集合并按 live map 扫描,避免新 key 在当前查询中漏配。
					return null;
				}
				orderedCandidates.put(order, mapKey);
			}
		}
		return orderedCandidates;
	}

	/**
	 * 行外层:过滤、复验、命中后剔除第一个匹配的剩余参数。
	 *
	 * @return true 表示本行产生了一次命中
	 */
	private static boolean applyRow(Object[] row, int[] cols, List<String> paramValueAry, List<String> matchLowAry,
			int cacheKeyIndex, Predicate<Object[]> include, Consumer<Object> onHit, Set<Object> hitKeys) {
		if (row == null) {
			return false;
		}
		if (include != null && !include.test(row)) {
			return false;
		}
		if (cacheKeyIndex < 0 || cacheKeyIndex >= row.length || row[cacheKeyIndex] == null) {
			return false;
		}
		for (int i = 0; i < matchLowAry.size(); i++) {
			// 复验 live 行:倒排可能因同身份原地更新而陈旧
			if (!rowMatchesExact(row, cols, matchLowAry.get(i))) {
				continue;
			}
			Object keyValue = row[cacheKeyIndex];
			onHit.accept(keyValue);
			hitKeys.add(keyValue);
			matchLowAry.remove(i);
			if (paramValueAry != null && i < paramValueAry.size()) {
				paramValueAry.remove(i);
			}
			return true;
		}
		return false;
	}

	/**
	 * 任一参与列(含 key 列)的小写值等于 matchStr 即视为等值命中(对齐旧全表扫语义)。
	 */
	static boolean rowMatchesExact(Object[] row, int[] cols, String matchStr) {
		if (row == null || cols == null || matchStr == null) {
			return false;
		}
		for (int col : cols) {
			if (col < 0 || col >= row.length || row[col] == null) {
				continue;
			}
			if (matchStr.equals(row[col].toString().toLowerCase(Locale.ROOT))) {
				return true;
			}
		}
		return false;
	}

	static int[] mergeCols(int cacheKeyIndex, int[] matchIndexes) {
		Set<Integer> set = new LinkedHashSet<Integer>();
		if (cacheKeyIndex >= 0) {
			set.add(Integer.valueOf(cacheKeyIndex));
		}
		if (matchIndexes != null) {
			for (int col : matchIndexes) {
				if (col >= 0) {
					set.add(Integer.valueOf(col));
				}
			}
		}
		int[] cols = new int[set.size()];
		int i = 0;
		for (Integer col : set) {
			cols[i++] = col.intValue();
		}
		return cols;
	}
}
