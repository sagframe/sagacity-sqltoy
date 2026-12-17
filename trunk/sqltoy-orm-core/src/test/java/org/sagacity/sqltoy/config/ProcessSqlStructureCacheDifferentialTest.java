package org.sagacity.sqltoy.config;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.model.SqlToyResult;

/**
 * processSql 结构缓存差异对照(金标准)：同一 SQL + 同一参数组合，在缓存关闭、缓存开启首次(miss)、
 * 缓存开启再次(hit)三种路径下必须得到完全一致的 SQL 与参数数组(含 {@code Object[0]} 与 null 的区分)。
 * <p>
 * 语料覆盖 {@code #[]} 的 null/空集合/空数组/空白串/普通值、括号组、@blank、like、in、@value、
 * @split、裸命名参数、update、字面量问号、dotted 参数；@if/@loop/is 走排除路径，也要求三路径一致。
 * </p>
 */
public class ProcessSqlStructureCacheDifferentialTest {

	private static final Object[] VALUE_POOL = { "X", "Y", "", "   ", null, Collections.emptyList(),
			new Object[0], Arrays.asList("a", "b"), Boolean.TRUE, Boolean.FALSE };

	@AfterEach
	public void reset() {
		ProcessSqlStructureCache.clear();
		ProcessSqlStructureCache.setEnabled(true);
	}

	@Test
	public void curatedCorpusCacheOffMissHitAreIdentical() {
		// 1 参数
		sweep("select * from t where 1=1 #[and a=:a]", "a");
		sweep("select * from t where 1=1 #[and a=:a] and b=:b", "a", "b");
		sweep("select * from t where 1=1 #[and a like :a]", "a");
		sweep("select * from t where 1=1 #[and a in (:a)]", "a");
		sweep("select * from t where 1=1 #[and a=@value(:a)]", "a");
		sweep("select * from t where 1=1 and a in (@split(:a,',')) #[and 1=1]", "a");
		sweep("select * from t where 1=1 #[@blank(:a) and a=:a]", "a");
		sweep("select * from t where 1=1 @blank(:a) and a=:a", "a");
		// 多参数 / 括号 / 悬挂连接符
		sweep("select * from t where 1=1 #[and a=:a] #[and b=:b] #[and c=:c]", "a", "b", "c");
		sweep("select * from t where 1=1 #[and (a=:a or b=:b)] #[and c=:c]", "a", "b", "c");
		sweep("select * from t where 1=1 and ( #[a=:a] or 1=1 )", "a");
		sweep("select * from t where 1=1 #[and a=:a and b=:b]", "a", "b");
		sweep("select * from t where #[and a=:a]", "a");
		// 同参数多次出现
		sweep("select * from t where 1=1 #[and a=:a] #[and a=:a]", "a");
		// update / 字面量问号
		sweep("update t set c1=:a #[ , c2=:b] where id=:id", "a", "b", "id");
		sweep("select * from t where 1=1 and remark='?' #[and a=:a]", "a");
		// dotted 参数名(值按对象属性解析的场景在 processSql 层只按名称透传)
		sweep("select * from t where 1=1 #[and a=:bean.id]", "bean.id");
		// 排除路径:结果仍须三路径一致，只是不入缓存
		sweep("select * from t where 1=1 #[@if(:a==1) and b=:b]", "a", "b");
		sweep("select * from t where 1=1 #[and id in (#[@loop(:ids, ':ids[i]', ',')])]", "ids");
		sweep("select * from t where 1=1 #[and c is :c]", "c");
		sweep("select * from t where 1=1 #[and c is not :c]", "c");
	}

	@Test
	public void randomCorpusCacheOffMissHitAreIdentical() {
		Random random = new Random(20261208L);
		for (int n = 0; n < 200; n++) {
			int fragments = 1 + random.nextInt(4);
			StringBuilder sql = new StringBuilder("select * from t where 1=1");
			List<String> names = new ArrayList<String>();
			List<Object> values = new ArrayList<Object>();
			for (int f = 0; f < fragments; f++) {
				String p = "p" + f;
				int shape = random.nextInt(8);
				String cond;
				if (shape < 4) {
					cond = "#[and t.c" + f + "=:" + p + "]";
				} else if (shape == 4) {
					cond = "#[and t.c" + f + " like :" + p + "]";
				} else if (shape == 5) {
					cond = "#[and t.c" + f + " in (:" + p + ")]";
				} else if (shape == 6) {
					cond = "#[@blank(:" + p + ") and t.c" + f + "=:" + p + "]";
				} else {
					cond = "#[and (t.c" + f + "=:" + p + " or 1=1)]";
				}
				sql.append(' ').append(cond);
				names.add(p);
				values.add(VALUE_POOL[random.nextInt(VALUE_POOL.length)]);
			}
			String dialect = random.nextBoolean() ? "mysql" : "oracle";
			assertEquivalent(sql.toString(), names.toArray(new String[0]), values.toArray(), dialect);
		}
	}

	private void sweep(String sql, String... names) {
		List<Object[]> valueSets = new ArrayList<Object[]>();
		Object[] allNull = new Object[names.length];
		valueSets.add(allNull);
		Object[] allPresent = new Object[names.length];
		Arrays.fill(allPresent, "V");
		valueSets.add(allPresent);
		for (int i = 0; i < names.length; i++) {
			Object[] oneNull = allPresent.clone();
			oneNull[i] = null;
			valueSets.add(oneNull);
			Object[] oneBlank = allPresent.clone();
			oneBlank[i] = "   ";
			valueSets.add(oneBlank);
			Object[] oneEmptyList = allPresent.clone();
			oneEmptyList[i] = Collections.emptyList();
			valueSets.add(oneEmptyList);
			Object[] oneEmptyArray = allPresent.clone();
			oneEmptyArray[i] = new Object[0];
			valueSets.add(oneEmptyArray);
			Object[] oneList = allPresent.clone();
			oneList[i] = Arrays.asList("x", "y");
			valueSets.add(oneList);
		}
		Random random = new Random(sql.hashCode() * 31L + names.length);
		for (int i = 0; i < 12; i++) {
			Object[] values = new Object[names.length];
			for (int k = 0; k < names.length; k++) {
				values[k] = VALUE_POOL[random.nextInt(VALUE_POOL.length)];
			}
			valueSets.add(values);
		}
		for (Object[] values : valueSets) {
			assertEquivalent(sql, names, values, "mysql");
		}
	}

	private void assertEquivalent(String sql, String[] names, Object[] values, String dialect) {
		String caseInfo = "sql=" + sql + " names=" + Arrays.toString(names) + " values=" + show(values) + " dialect="
				+ dialect;

		ProcessSqlStructureCache.setEnabled(false);
		ProcessSqlStructureCache.clear();
		SqlToyResult off = SqlConfigParseUtils.processSql(sql, names, values, dialect);

		ProcessSqlStructureCache.setEnabled(true);
		ProcessSqlStructureCache.clear();
		SqlToyResult miss = SqlConfigParseUtils.processSql(sql, names, values, dialect);
		SqlToyResult hit = SqlConfigParseUtils.processSql(sql, names, values, dialect);

		assertEquals(off.getSql(), miss.getSql(), "cache off/miss sql 不一致:" + caseInfo);
		assertArrayEquals(off.getParamsValue(), miss.getParamsValue(), "cache off/miss params 不一致:" + caseInfo);
		assertEquals(off.getSql(), hit.getSql(), "cache off/hit sql 不一致:" + caseInfo);
		assertArrayEquals(off.getParamsValue(), hit.getParamsValue(), "cache off/hit params 不一致:" + caseInfo);
	}

	private static String show(Object[] values) {
		if (values == null) {
			return "null";
		}
		StringBuilder sb = new StringBuilder("[");
		for (int i = 0; i < values.length; i++) {
			if (i > 0) {
				sb.append(", ");
			}
			Object value = values[i];
			if (value == null) {
				sb.append("null");
			} else if (value instanceof List) {
				sb.append("List").append(((List<?>) value).size());
			} else if (value.getClass().isArray()) {
				sb.append("Array").append(java.lang.reflect.Array.getLength(value));
			} else {
				sb.append("'").append(value).append("'");
			}
		}
		return sb.append("]").toString();
	}
}
