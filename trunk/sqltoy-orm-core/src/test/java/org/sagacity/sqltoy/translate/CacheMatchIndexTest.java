package org.sagacity.sqltoy.translate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

/**
 * 倒排索引懒建、lookup 去重、invalidate 后重建、命中复验。
 */
public class CacheMatchIndexTest {

	@Test
	public void ensureColumnsAndLookupExact() {
		HashMap<String, Object[]> data = new HashMap<String, Object[]>();
		data.put("k1", new Object[] { "k1", "Alice" });
		data.put("k2", new Object[] { "k2", "alice" });
		data.put("k3", new Object[] { "k3", "Bob" });
		CacheMatchIndex index = new CacheMatchIndex(data);
		index.ensureColumns(0, 1);
		List<String> keys = index.lookupExact("alice", 0, 1);
		assertEquals(2, keys.size());
		assertTrue(keys.contains("k1"));
		assertTrue(keys.contains("k2"));
		assertTrue(index.lookupExact("k3", 0, 1).contains("k3"));
	}

	/** 有界查找:达到 limit 即停止收集,供匹配器在候选过密时提前放弃并集。 */
	@Test
	public void lookupExactBoundedStopsAtLimit() {
		HashMap<String, Object[]> data = new HashMap<String, Object[]>();
		data.put("k1", new Object[] { "k1", "Twin" });
		data.put("k2", new Object[] { "k2", "twin" });
		data.put("k3", new Object[] { "k3", "TWIN" });
		CacheMatchIndex index = new CacheMatchIndex(data);
		index.ensureColumns(0, 1);
		assertEquals(3, index.lookupExact("twin", 0, 1).size());
		assertEquals(1, index.lookupExactBounded("twin", 1, 0, 1).size());
		assertEquals(2, index.lookupExactBounded("twin", 2, 0, 1).size());
		assertTrue(index.lookupExactBounded("twin", 0, 0, 1).isEmpty());
		assertTrue(index.lookupExactBounded("nobody", 5, 0, 1).isEmpty());
	}

	@Test
	public void registryReusesUntilInvalidateOrMapReplace() {
		CacheMatchIndexRegistry registry = new CacheMatchIndexRegistry();
		HashMap<String, Object[]> data = new HashMap<String, Object[]>();
		data.put("k1", new Object[] { "k1", "Alice" });
		CacheMatchIndex first = registry.getOrCreate("user", null, data);
		CacheMatchIndex second = registry.getOrCreate("user", null, data);
		assertSame(first, second);
		registry.invalidate("user", null);
		CacheMatchIndex third = registry.getOrCreate("user", null, data);
		assertNotSame(first, third);
		HashMap<String, Object[]> replaced = new HashMap<String, Object[]>(data);
		CacheMatchIndex fourth = registry.getOrCreate("user", null, replaced);
		assertNotSame(third, fourth);
	}

	/**
	 * 倒排陈旧时不得假阳性命中:行名已改仍留在旧倒排中,复验应拒绝并保留参数。
	 */
	@Test
	public void exactMatchRevalidatesLiveRowAgainstStaleIndex() {
		HashMap<String, Object[]> data = new HashMap<String, Object[]>();
		data.put("k1", new Object[] { "k1", "Alice" });
		CacheMatchIndex index = new CacheMatchIndex(data);
		index.ensureColumns(0, 1);
		// 原地改名,索引仍指向 alice→k1
		data.put("k1", new Object[] { "k1", "Bob" });
		List<String> matchLow = new ArrayList<String>(Collections.singletonList("alice"));
		List<String> params = new ArrayList<String>(Collections.singletonList("alice"));
		Set<Object> matched = new HashSet<Object>();
		CacheArgExactMatcher.matchExact(data, index, params, matchLow, 0, new int[] { 1 }, 10, 0, null,
				(Consumer<Object>) matched::add);
		assertTrue(matched.isEmpty(), "陈旧倒排不得假阳性命中");
		assertEquals(Collections.singletonList("alice"), matchLow, "复验失败应保留参数供 like");
		assertFalse(CacheArgExactMatcher.rowMatchesExact(data.get("k1"), new int[] { 0, 1 }, "alice"));
		assertTrue(CacheArgExactMatcher.rowMatchesExact(data.get("k1"), new int[] { 0, 1 }, "bob"));
	}
}
