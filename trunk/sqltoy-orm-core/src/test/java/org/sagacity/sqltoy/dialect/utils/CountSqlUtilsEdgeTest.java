package org.sagacity.sqltoy.dialect.utils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** union-all-count 分支优化的边界判定矩阵。 */
public class CountSqlUtilsEdgeTest {

	private static void assertOptimizable(String sql) {
		assertTrue(CountSqlUtils.isBranchCountOptimizable(sql, false), "应保留from裁剪优化: " + sql);
	}

	private static void assertWrapped(String sql) {
		assertFalse(CountSqlUtils.isBranchCountOptimizable(sql, false), "应整体包裹计数: " + sql);
	}

	@Test
	public void simpleAndWindowExpressionsKeepOptimization() {
		assertOptimizable("select a from t");
		assertOptimizable("\n\tselect a from t where a > ?");
		assertOptimizable("select coalesce(a, 0) as c from t");
		assertOptimizable("select row_number() over (order by a) rn from t");
		assertOptimizable("select extract(year from d) from t");
		assertOptimizable("select trim(BOTH 'x' from name) from t");
		assertOptimizable("select a, (select max(b) from t2) m from t1");
		assertOptimizable("select a from t where exists (select 1 from t2 group by b)");
		assertOptimizable("select a from t where a in (select a from t2 order by a)");
	}

	@Test
	public void nestedSubqueriesAreNotMisclassifiedAsOuterGrouping() {
		assertOptimizable("select x from (select a x from t group by a) s");
		assertOptimizable("select x from (select a x from t2 having count(1) > 1) s");
		assertOptimizable("select x from (select a x from t2 limit 5) s");
		assertOptimizable("select (select count(1) from t2) c from t1");
		assertOptimizable("select (select sum(a) from t2) c from t1");
		assertOptimizable("select coalesce((select sum(a) from t2), 0) c from t1");
		assertOptimizable("select case when a > 0 then (select count(1) from t2) else 0 end c from t1");
		assertWrapped("select (select count(1) from t2) + count(1) c from t1");
	}

	@Test
	public void topLevelRowShapingClausesFallback() {
		assertWrapped("select a from t group by a");
		assertWrapped("select a from t GROUP\nBY a");
		assertWrapped("select a from t having count(1) > 1");
		assertWrapped("select a from t qualify row_number() over (order by a) = 1");
		assertWrapped("select a from t limit 5");
		assertWrapped("select a from t offset 5 rows");
		assertWrapped("select a from t fetch first 5 rows only");
		assertWrapped("select top 5 a from t");
		assertWrapped("select distinct a from t");
		assertWrapped("select DISTINCTROW a from t");
		assertWrapped("SELECT a FROM t GROUP BY a");
	}

	@Test
	public void aggregateFunctionsFallback() {
		assertWrapped("select count(1) c from t");
		assertWrapped("select count(distinct a) c from t");
		assertWrapped("select sum(a), avg(a), min(a), max(a) from t");
		assertWrapped("select coalesce(sum(a), 0) c from t");
		assertWrapped("select pg_catalog.count(*) from t");
		assertWrapped("select count(1) over () c from t");
		assertWrapped("select group_concat(a) from t");
		assertWrapped("select listagg(a) within group (order by a) from t");
		assertWrapped("select json_agg(a) from t");
		assertWrapped("select jsonb_agg(a) from t");
		assertWrapped("select array_agg(a) from t");
		assertWrapped("select string_agg(a, ',') from t");
		assertWrapped("select uniq(a) from t");
		assertWrapped("select approx_count_distinct(a) from t");
		assertWrapped("select bitmap_union(a) from t");
		assertWrapped("select wm_concat(a) from t");
		assertWrapped("select sumIf(a, 1) from t");
		assertWrapped("select first(a) from t");
		assertWrapped("select count\n(1) from t");
	}

	@Test
	public void setReturningFunctionsFallback() {
		assertWrapped("select unnest(arr) from t");
		assertWrapped("select generate_series(1, 3) from t");
		assertWrapped("select explode(arr) from t");
		assertWrapped("select posexplode(arr) from t");
		assertWrapped("select json_table(x, '$[*]' columns(...)) from t");
	}

	@Test
	public void literalsAndBackslashEscapesDoNotTriggerFallback() {
		assertOptimizable("select 'group by' as x from t");
		assertOptimizable("select 'having count(*) limit 1' as x from t");
		assertOptimizable("select 'distinct' as x from t");
		assertOptimizable("select a from t where remark = 'select from where group by'");
		assertOptimizable("select 'it''s group by' as x from t");
		assertTrue(CountSqlUtils.isBranchCountOptimizable(
				"select 'it\\'s group by' as x from t", true),
				"MySQL反斜杠转义口径下的字面量不得触发group by误判");
		assertTrue(CountSqlUtils.isBranchCountOptimizable(
				"select 'it\\' group by' as x from t", true),
				"反斜杠转义的引号仍在字面量内,后续group by文本不属于SQL结构");
		assertFalse(CountSqlUtils.isBranchCountOptimizable(
				"select a from t where b = 'it\\'' group by a", true),
				"按MySQL反斜杠口径字面量已关闭,后续group by属于真实SQL结构");
	}

	@Test
	public void conservativeFallbackForUnsupportedShape() {
		assertWrapped("select 1");
		assertWrapped("(select a from t)");
		assertWrapped("with cte as (select a from t) select a from cte");
		assertWrapped("select a from t group by a order by a");
		assertWrapped("select a from t limit 1 offset 2");
	}
}
