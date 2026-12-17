package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.config.model.SqlToyResult;

/**
 * 结构缓存开/关等价与命中/隔离契约。无缓存时退化为「重复调用确定」;启用后仍须全等。
 */
public class ProcessSqlCacheEquivalenceTest {

	@AfterEach
	public void resetCache() {
		ProcessSqlStructureCache.clear();
		ProcessSqlStructureCache.setEnabled(true);
	}

	@Test
	public void repeatedCallsMatchFirst() {
		String sql = "select * from t where 1=1 #[and a=:a] #[and b=:b]";
		String[] names = { "a", "b" };
		Object[] values = { "A", null };
		SqlToyResult first = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		for (int i = 0; i < 50; i++) {
			SqlToyResult again = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
			assertEquals(first.getSql(), again.getSql());
			assertArrayEquals(first.getParamsValue(), again.getParamsValue());
		}
	}

	@Test
	public void cacheOnOffEquivalentWhenEnabled() {
		String sql = "select * from t where 1=1 #[and a=:a] #[and b=:b] #[and c=:c]";
		String[] names = { "a", "b", "c" };
		Object[] values = { "1", null, "3" };

		ProcessSqlStructureCache.setEnabled(false);
		ProcessSqlStructureCache.clear();
		SqlToyResult off = SqlConfigParseUtils.processSql(sql, names, values, "mysql");

		ProcessSqlStructureCache.setEnabled(true);
		ProcessSqlStructureCache.clear();
		SqlToyResult onFirst = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		int sizeAfterMiss = ProcessSqlStructureCache.size();
		SqlToyResult onHit = SqlConfigParseUtils.processSql(sql, names, values, "mysql");

		assertEquals(off.getSql(), onFirst.getSql());
		assertArrayEquals(off.getParamsValue(), onFirst.getParamsValue());
		assertEquals(off.getSql(), onHit.getSql());
		assertArrayEquals(off.getParamsValue(), onHit.getParamsValue());
		assertTrue(sizeAfterMiss > 0, "可缓存 SQL miss 后应写入结构缓存");
		assertTrue(ProcessSqlStructureCache.size() > 0);
	}

	@Test
	public void ifLogicDoesNotEnterStructureCache() {
		String sql = "select * from t where 1=1 #[@if(:flag==1) and a=:a] #[@else and b=:b]";
		ProcessSqlStructureCache.clear();
		SqlConfigParseUtils.processSql(sql, new String[] { "flag", "a", "b" }, new Object[] { 1, "A", "B" }, "mysql");
		assertEquals(0, ProcessSqlStructureCache.size(), "@if SQL 不得写入结构缓存");
	}

	@Test
	public void loopDoesNotEnterStructureCache() {
		String sql = "select * from t where id in (#[@loop(:ids, ':ids[i]', ',')])";
		ProcessSqlStructureCache.clear();
		SqlConfigParseUtils.processSql(sql, new String[] { "ids" }, new Object[] { Arrays.asList(1, 2) }, "mysql");
		assertEquals(0, ProcessSqlStructureCache.size(), "@loop SQL 不得写入结构缓存");
	}

	@Test
	public void indexedNamedParameterDoesNotEnterStructureCache() {
		String sql = "select * from t where 1=1 #[and a=:ids[0]]";
		String[] names = { "ids" };
		ProcessSqlStructureCache.clear();
		SqlToyResult withValue = SqlConfigParseUtils.processSql(sql, names,
				new Object[] { java.util.Collections.singletonList("x") }, "mysql");
		assertEquals(0, ProcessSqlStructureCache.size(), "带下标命名参数可能按基名取元素值,不得写入结构缓存");
		SqlToyResult withNull = SqlConfigParseUtils.processSql(sql, names,
				new Object[] { java.util.Collections.singletonList(null) }, "mysql");
		assertEquals(0, ProcessSqlStructureCache.size());
		assertNotEquals(withValue.getSql(), withNull.getSql(), "基名元素值不同必须得到不同结构");
	}

	@Test
	public void isPredicateDoesNotEnterStructureCache() {
		String sql = "select * from t where 1=1 #[and c is :c]";
		ProcessSqlStructureCache.clear();
		SqlConfigParseUtils.processSql(sql, new String[] { "c" }, new Object[] { null }, "mysql");
		assertEquals(0, ProcessSqlStructureCache.size(), "is :param SQL 不得写入结构缓存");
		SqlConfigParseUtils.processSql(sql, new String[] { "c" }, new Object[] { Boolean.TRUE }, "mysql");
		assertEquals(0, ProcessSqlStructureCache.size(), "is :param 再次调用仍不得写入");
	}

	@Test
	public void isNotPredicateDoesNotEnterStructureCache() {
		String sql = "select * from t where 1=1 #[and c is not :c]";
		ProcessSqlStructureCache.clear();
		SqlConfigParseUtils.processSql(sql, new String[] { "c" }, new Object[] { null }, "mysql");
		assertEquals(0, ProcessSqlStructureCache.size(), "is not :param SQL 不得写入结构缓存");
	}

	/**
	 * 回归: presence 二分下 null 与空集合同为 MISSING,但对 {@code is :c} 结构不同(null 保留、空集合剔除)。
	 * 若误入结构缓存会错命中;排除后两次结果必须不同且缓存为空。
	 */
	@Test
	public void isPredicateNullVsEmptyCollectionRemainDistinct() {
		String sql = "select * from t where 1=1 #[and c is :c]";
		String[] names = { "c" };
		ProcessSqlStructureCache.clear();
		SqlToyResult withNull = SqlConfigParseUtils.processSql(sql, names, new Object[] { null }, "mysql");
		SqlToyResult withEmpty = SqlConfigParseUtils.processSql(sql, names, new Object[] { Arrays.asList() }, "mysql");
		assertNotEquals(withNull.getSql(), withEmpty.getSql(), "is 谓词下 null 与空集合结构必须不同");
		assertTrue(withNull.getSql().toLowerCase().contains("is"), "null 应保留 is 片段");
		assertEquals(0, ProcessSqlStructureCache.size());
	}

	/**
	 * 回归: Boolean 与普通 PRESENT(字符串) 对 {@code is :c} 结构不同,但 presence 签名同为 1。
	 */
	@Test
	public void isPredicateBooleanVsNonBooleanRemainDistinct() {
		String sql = "select * from t where 1=1 #[and c is :c]";
		String[] names = { "c" };
		ProcessSqlStructureCache.clear();
		SqlToyResult withBool = SqlConfigParseUtils.processSql(sql, names, new Object[] { Boolean.FALSE }, "mysql");
		SqlToyResult withStr = SqlConfigParseUtils.processSql(sql, names, new Object[] { "x" }, "mysql");
		assertNotEquals(withBool.getSql(), withStr.getSql(), "is 谓词下 Boolean 与非 Boolean 结构必须不同");
		assertEquals(0, ProcessSqlStructureCache.size());
	}

	@Test
	public void likeAndInRemainEquivalentOnCacheHit() {
		String sql = "select * from t where 1=1 #[and name like :name] #[and id in (:ids)]";
		String[] names = { "name", "ids" };
		Object[] values = { "ab", Arrays.asList(1, 2, 3) };
		ProcessSqlStructureCache.setEnabled(false);
		ProcessSqlStructureCache.clear();
		SqlToyResult off = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		ProcessSqlStructureCache.setEnabled(true);
		ProcessSqlStructureCache.clear();
		SqlToyResult on1 = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		SqlToyResult on2 = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		assertTrue(ProcessSqlStructureCache.size() > 0);
		assertEquals(off.getSql(), on1.getSql());
		assertEquals(off.getSql(), on2.getSql());
		assertArrayEquals(off.getParamsValue(), on1.getParamsValue());
		assertArrayEquals(off.getParamsValue(), on2.getParamsValue());
	}

	@Test
	public void samePresenceDifferentValuesRebindOnHit() {
		String sql = "select * from t where 1=1 #[and a=:a] #[and b=:b]";
		String[] names = { "a", "b" };
		SqlToyResult first = SqlConfigParseUtils.processSql(sql, names, new Object[] { "A1", "B" }, "mysql");
		SqlToyResult second = SqlConfigParseUtils.processSql(sql, names, new Object[] { "A2", "B" }, "mysql");
		assertEquals(first.getSql(), second.getSql());
		assertEquals("A1", first.getParamsValue()[0]);
		assertEquals("A2", second.getParamsValue()[0]);
	}

	@Test
	public void differentPresenceDoNotCollide() {
		String sql = "select * from t where 1=1 #[and a=:a] #[and b=:b]";
		String[] names = { "a", "b" };
		SqlToyResult both = SqlConfigParseUtils.processSql(sql, names, new Object[] { "A", "B" }, "mysql");
		SqlToyResult onlyB = SqlConfigParseUtils.processSql(sql, names, new Object[] { null, "B" }, "mysql");
		assertNotEquals(both.getSql(), onlyB.getSql());
	}

	/**
	 * 回归：结构段把所有参数剔除后，未缓存路径得到 {@code Object[0]}；缓存命中后也必须保持
	 * 空数组而不是 {@code null}，否则依赖 paramsValue.length 的下游(拦截器/执行器)会出现
	 * 空指针或“无参数”语义漂移。
	 */
	@Test
	public void allParamsStrippedKeepEmptyArrayOnHit() {
		String sql = "select * from t where 1=1 #[and a=:a] #[and b=:b]";
		String[] names = { "a", "b" };
		Object[] values = { null, null };

		ProcessSqlStructureCache.setEnabled(false);
		ProcessSqlStructureCache.clear();
		SqlToyResult off = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		assertNotNull(off.getParamsValue());
		assertEquals(0, off.getParamsValue().length);

		ProcessSqlStructureCache.setEnabled(true);
		ProcessSqlStructureCache.clear();
		SqlToyResult miss = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		SqlToyResult hit = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		assertNotNull(hit.getParamsValue(), "命中后参数值不得退化为null");
		assertEquals(0, hit.getParamsValue().length);
		assertEquals(0, miss.getParamsValue().length);
		assertTrue(ProcessSqlStructureCache.size() > 0);
		assertArrayEquals(off.getParamsValue(), hit.getParamsValue());
	}

	/**
	 * {@code @blank} 把最后一个参数也消费掉时同样必须保持空数组契约。
	 */
	@Test
	public void blankConsumedAllParamsKeepEmptyArrayOnHit() {
		String sql = "select * from t where 1=1 #[and a=:a] @blank(:flag)";
		String[] names = { "a", "flag" };
		Object[] values = { null, "Y" };

		ProcessSqlStructureCache.setEnabled(false);
		ProcessSqlStructureCache.clear();
		SqlToyResult off = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		assertNotNull(off.getParamsValue());
		assertEquals(0, off.getParamsValue().length);

		ProcessSqlStructureCache.setEnabled(true);
		ProcessSqlStructureCache.clear();
		SqlToyResult first = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		SqlToyResult hit = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		assertNotNull(hit.getParamsValue());
		assertEquals(0, hit.getParamsValue().length);
		assertEquals(0, first.getParamsValue().length);
		assertArrayEquals(off.getParamsValue(), hit.getParamsValue());
	}

	@Test
	public void differentDialectsDoNotShareEntries() {
		String sql = "select * from t where 1=1 #[and a=:a]";
		String[] names = { "a" };
		Object[] values = { "A" };
		ProcessSqlStructureCache.clear();
		SqlToyResult mysql = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		SqlToyResult oracle = SqlConfigParseUtils.processSql(sql, names, values, "oracle");
		assertEquals(mysql.getSql(), oracle.getSql());
		assertArrayEquals(mysql.getParamsValue(), oracle.getParamsValue());
		assertEquals(2, ProcessSqlStructureCache.size(), "dialect 必须参与键隔离");
	}

	/**
	 * 回归：dialect=null/UNDEFINE 时反斜杠转义约定取自运行上下文，会改变字面量掩码与命名参数提取；
	 * 该约定必须进入结构键，否则 mysql 上下文先写入后，标准 SQL 上下文会错命中。
	 */
	@Test
	public void backslashEscapeConventionParticipatesInKey() {
		Boolean old = SqlToyConstants.backslashEscaping;
		String sql = "select * from t where 1=1 and c='x\\' :a' #[and a=:a]";
		String[] names = { "a" };
		Object[] values = { "V" };
		try {
			SqlToyConstants.backslashEscaping = Boolean.TRUE;
			ProcessSqlStructureCache.setEnabled(false);
			ProcessSqlStructureCache.clear();
			SqlToyResult mysqlOff = SqlConfigParseUtils.processSql(sql, names, values, null);

			SqlToyConstants.backslashEscaping = Boolean.FALSE;
			ProcessSqlStructureCache.setEnabled(false);
			ProcessSqlStructureCache.clear();
			SqlToyResult standardOff = SqlConfigParseUtils.processSql(sql, names, values, null);
			assertNotEquals(mysqlOff.getSql(), standardOff.getSql(), "两种转义约定应产生不同SQL");

			SqlToyConstants.backslashEscaping = Boolean.TRUE;
			ProcessSqlStructureCache.setEnabled(true);
			ProcessSqlStructureCache.clear();
			SqlToyResult mysqlOn = SqlConfigParseUtils.processSql(sql, names, values, null);

			SqlToyConstants.backslashEscaping = Boolean.FALSE;
			SqlToyResult standardOn = SqlConfigParseUtils.processSql(sql, names, values, null);

			assertEquals(mysqlOff.getSql(), mysqlOn.getSql());
			assertArrayEquals(mysqlOff.getParamsValue(), mysqlOn.getParamsValue());
			assertEquals(standardOff.getSql(), standardOn.getSql(), "标准SQL上下文不得命中mysql上下文的条目");
			assertArrayEquals(standardOff.getParamsValue(), standardOn.getParamsValue());
			assertEquals(2, ProcessSqlStructureCache.size(), "转义约定应参与键隔离");
		} finally {
			SqlToyConstants.backslashEscaping = old;
			ProcessSqlStructureCache.clear();
			ProcessSqlStructureCache.setEnabled(true);
		}
	}

	/**
	 * 回归：无 {@code #[} 的 SQL 只有 {@code @blank(:name)} 形态可进缓存。
	 * 缓存资格判断改为先做零正则门控(indexOf)后，该分支不得被误杀。
	 */
	@Test
	public void blankOnlySqlStillCacheable() {
		String sql = "select * from t where 1=1 and @blank(:flag) flag=:flag";
		String[] names = { "flag" };
		Object[] values = { "Y" };
		ProcessSqlStructureCache.clear();
		SqlToyResult first = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		SqlToyResult hit = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		assertTrue(ProcessSqlStructureCache.size() > 0, "@blank(:name) SQL 应写入结构缓存");
		assertEquals(first.getSql(), hit.getSql());
		assertArrayEquals(first.getParamsValue(), hit.getParamsValue());
		assertEquals(1, hit.getParamsValue().length);
	}

	/**
	 * 无 {@code #[} / {@code @blank} 的静态命名参数 SQL 不进入结构缓存。
	 * 该分支由零正则门控提前返回，避免无效键与排除正则扫描；含 {@code @} 但无 {@code @blank}
	 * 的 SQL 走同一分支(仅多一次 {@code @blank} 探测)，同样不得入缓存。
	 */
	@Test
	public void staticNamedSqlNotCached() {
		String sql = "select * from t where a=:a and b=:b";
		ProcessSqlStructureCache.clear();
		SqlConfigParseUtils.processSql(sql, new String[] { "a", "b" }, new Object[] { "A", "B" }, "mysql");
		assertEquals(0, ProcessSqlStructureCache.size(), "静态命名参数 SQL 不应进入结构缓存");

		String atInLiteralSql = "select * from t where c='a@b' and a=:a";
		ProcessSqlStructureCache.clear();
		SqlConfigParseUtils.processSql(atInLiteralSql, new String[] { "a" }, new Object[] { "A" }, "mysql");
		assertEquals(0, ProcessSqlStructureCache.size(), "含 @ 但无 @blank 的静态 SQL 不应进入结构缓存");
	}

	/**
	 * 门控放行 {@code @blank(:name)} 后，@if 等排除规则仍须生效(该分支不经过 #[ 的资格入口)。
	 */
	@Test
	public void blankWithIfLogicStillExcluded() {
		String sql = "select * from t where 1=1 and @blank(:flag) flag=:flag and @if(:x==1)";
		ProcessSqlStructureCache.clear();
		SqlConfigParseUtils.processSql(sql, new String[] { "flag", "x" }, new Object[] { "Y", 1 }, "mysql");
		assertEquals(0, ProcessSqlStructureCache.size(), "带 @blank 的 @if SQL 不得写入结构缓存");
	}

	/**
	 * 门控放行 {@code @blank(:name)} 后，is 谓词排除仍须生效(该分支不经过 #[ 的资格入口)。
	 */
	@Test
	public void blankWithIsPredicateStillExcluded() {
		String sql = "select * from t where 1=1 and @blank(:flag) flag=:flag and c is :c";
		ProcessSqlStructureCache.clear();
		SqlConfigParseUtils.processSql(sql, new String[] { "flag", "c" }, new Object[] { "Y", null }, "mysql");
		assertEquals(0, ProcessSqlStructureCache.size(), "带 @blank 的 is 谓词 SQL 不得写入结构缓存");
	}

	/**
	 * 门控放行 {@code @blank(:name)} 后，@loop 等排除规则仍须生效(该分支不经过 #[ 的资格入口)。
	 */
	@Test
	public void blankWithLoopStillExcluded() {
		String sql = "select * from t where 1=1 and @blank(:flag) flag=:flag and id in (@loop(:ids, ':ids[i]', ','))";
		ProcessSqlStructureCache.clear();
		SqlConfigParseUtils.processSql(sql, new String[] { "flag", "ids" },
				new Object[] { "Y", Arrays.asList(1, 2) }, "mysql");
		assertEquals(0, ProcessSqlStructureCache.size(), "带 @blank 的 @loop SQL 不得写入结构缓存");
	}

	@Test
	public void inputArgsNotMutated() {
		String sql = "select * from t where 1=1 #[and a=:a]";
		String[] names = { "a" };
		Object[] values = { "X" };
		SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		assertEquals(1, values.length);
		assertEquals("X", values[0]);
	}

	@Test
	public void concurrentSameSignatureConsistent() throws Exception {
		String sql = "select * from t where 1=1 #[and a=:a] #[and b=:b]";
		String[] names = { "a", "b" };
		Object[] values = { "A", null };
		SqlToyResult expect = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		int threads = 8;
		CountDownLatch start = new CountDownLatch(1);
		CountDownLatch done = new CountDownLatch(threads);
		AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
		for (int t = 0; t < threads; t++) {
			new Thread(() -> {
				try {
					start.await();
					for (int i = 0; i < 200; i++) {
						SqlToyResult r = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
						assertEquals(expect.getSql(), r.getSql());
						assertArrayEquals(expect.getParamsValue(), r.getParamsValue());
					}
				} catch (Throwable e) {
					failure.compareAndSet(null, e);
				} finally {
					done.countDown();
				}
			}).start();
		}
		start.countDown();
		done.await();
		if (failure.get() != null) {
			throw new AssertionError("并发失败", failure.get());
		}
	}

	@Test
	public void clearInvalidatesEntries() {
		String sql = "select * from t where 1=1 #[and a=:a]";
		String[] names = { "a" };
		Object[] values = { "V" };
		SqlToyResult a = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		ProcessSqlStructureCache.clear();
		SqlToyResult b = SqlConfigParseUtils.processSql(sql, names, values, "mysql");
		assertEquals(a.getSql(), b.getSql());
		assertArrayEquals(a.getParamsValue(), b.getParamsValue());
	}

	@Test
	public void loopSizeMissesAcrossSignatures() {
		String sql = "select * from t where id in (#[@loop(:ids, ':ids[i]', ',')])";
		String[] names = { "ids" };
		SqlToyResult s2 = SqlConfigParseUtils.processSql(sql, names, new Object[] { Arrays.asList(1, 2) }, "mysql");
		SqlToyResult s3 = SqlConfigParseUtils.processSql(sql, names, new Object[] { Arrays.asList(1, 2, 3) }, "mysql");
		assertNotEquals(s2.getSql(), s3.getSql());
	}
}
