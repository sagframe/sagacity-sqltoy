package org.sagacity.sqltoy.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.model.CacheMatchFilter;
import org.sagacity.sqltoy.translate.TranslateManager;

/**
 * SqlToyDaoSupport#cacheMatchKeys 与 filterCache 平行的全表扫匹配金标准。
 * 优化等值路径时必须与这些断言保持一致。
 */
public class CacheMatchKeysTest {

	private static final HashMap<String, Object[]> CACHE = new HashMap<String, Object[]>();

	static {
		CACHE.put("u1", new Object[] { "u1", "Alice", "OrgA", 1 });
		CACHE.put("u2", new Object[] { "u2", "Bob", "OrgB", 2 });
		CACHE.put("t1", new Object[] { "t1", "Twin", "OrgT", 1 });
		CACHE.put("t2", new Object[] { "t2", "Twin", "OrgT", 1 });
	}

	private static class Dao extends SqlToyDaoSupport {
		String[] match(CacheMatchFilter filter, String... regexes) {
			return cacheMatchKeys(filter, regexes);
		}
	}

	@Test
	public void exactMatchCaseInsensitiveWithPriorEqual() throws Exception {
		String[] keys = dao().match(baseFilter().priorMatchEqual(true), "alice");
		assertEquals(new HashSet<>(Arrays.asList("u1")), toSet(keys));
	}

	@Test
	public void exactMatchOnKeyColumn() throws Exception {
		String[] keys = dao().match(baseFilter().priorMatchEqual(true), "u2");
		assertEquals(new HashSet<>(Arrays.asList("u2")), toSet(keys));
	}

	@Test
	public void exactDuplicateNameConsumesOnce() throws Exception {
		String[] keys = dao().match(baseFilter().priorMatchEqual(true), "twin");
		assertEquals(1, keys.length);
		assertTrue(keys[0].equals("t1") || keys[0].equals("t2"));
	}

	/** 金标准(旧行外层全表扫):重复参数不得重复消费同一行,应依次命中同名多行。 */
	@Test
	public void exactDuplicateParamsConsumeDistinctRows() throws Exception {
		String[] keys = dao().match(baseFilter().priorMatchEqual(true), "twin", "twin");
		assertEquals(new HashSet<>(Arrays.asList("t1", "t2")), toSet(keys));
	}

	/** 大小写变体参数转小写后相同,同样不得重复消费同一行。 */
	@Test
	public void exactCaseVariantParamsConsumeDistinctRows() throws Exception {
		String[] keys = dao().match(baseFilter().priorMatchEqual(true), "Twin", "twin");
		assertEquals(new HashSet<>(Arrays.asList("t1", "t2")), toSet(keys));
	}

	/** 非重复参数交叉命中:key 列命中的行被消费后,名称列参数须命中其余同名行。 */
	@Test
	public void exactKeyAndNameCrossParamsConsumeDistinctRows() throws Exception {
		String[] keys = dao().match(baseFilter().priorMatchEqual(true), "t1", "twin");
		assertEquals(new HashSet<>(Arrays.asList("t1", "t2")), toSet(keys));
	}

	@Test
	public void likeDuplicateNameHitsAll() throws Exception {
		String[] keys = dao().match(baseFilter().priorMatchEqual(false), "twin");
		assertEquals(new HashSet<>(Arrays.asList("t1", "t2")), toSet(keys));
	}

	@Test
	public void maxLimitTruncates() throws Exception {
		String[] keys = dao().match(baseFilter().priorMatchEqual(true).matchSize(1), "alice", "bob");
		assertEquals(1, keys.length);
		assertTrue(keys[0].equals("u1") || keys[0].equals("u2"));
	}

	@Test
	public void filterExcludesRows() throws Exception {
		String[] keys = dao().match(
				baseFilter().priorMatchEqual(true).filter(row -> Integer.valueOf(1).equals(row[3])), "alice", "bob");
		assertEquals(new HashSet<>(Arrays.asList("u1")), toSet(keys));
	}

	@Test
	public void unmatchedReturnSelf() throws Exception {
		String[] keys = dao().match(baseFilter().priorMatchEqual(true).unMatchedReturnSelf(), "nobody");
		assertEquals(new HashSet<>(Arrays.asList("nobody")), toSet(keys));
	}

	@Test
	public void unmatchedWithoutReturnSelfYieldsEmpty() throws Exception {
		String[] keys = dao().match(baseFilter().priorMatchEqual(true), "nobody");
		assertEquals(0, keys.length);
	}

	private static CacheMatchFilter baseFilter() {
		return CacheMatchFilter.create().cacheName("user_cache").matchIndexs(1, 2).cacheKeyIndex(0);
	}

	private static Dao dao() throws Exception {
		SqlToyContext context = new SqlToyContext();
		Field field = SqlToyContext.class.getDeclaredField("translateManager");
		field.setAccessible(true);
		field.set(context, new TranslateManager() {
			@Override
			public HashMap<String, Object[]> getCacheData(String cacheName, String cacheType) {
				return CACHE;
			}
		});
		Dao dao = new Dao();
		dao.setSqlToyContext(context);
		return dao;
	}

	private static Set<String> toSet(String[] keys) {
		return new HashSet<String>(Arrays.asList(keys));
	}
}
