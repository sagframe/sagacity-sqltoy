package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.CacheFilterModel;
import org.sagacity.sqltoy.config.model.ParamFilterModel;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.dialect.QueryExecutorBuilder;
import org.sagacity.sqltoy.model.CacheArg;
import org.sagacity.sqltoy.model.ParamsFilter;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.inner.QueryExecutorExtend;
import org.sagacity.sqltoy.translate.TranslateManager;

/**
 * cache-arg 过滤的匹配语义、“比较列小写值预计算”、以及失败策略(fail-fast / tighten):
 * 大小写不敏感相等、like 兜底、多参数匹配、缓存行不被修改、预计算助手边界;缓存缺失与匹配异常不再保留原参数扩大范围。
 */
public class ParamFilterProcessorCacheArgTest {

	private static final HashMap<String, Object[]> CACHE = new HashMap<String, Object[]>();

	static {
		CACHE.put("u1", new Object[] { "u1", "Alice", "OrgA", 1 });
		CACHE.put("u2", new Object[] { "u2", "Bob", "OrgB", 2 });
		CACHE.put("u3", new Object[] { "u3", "ALICE2", "OrgC", 1 });
		// 同名多行:等值阶段单参数只消费一次→仅命中一行;like 不剔除参数→可命中多行
		CACHE.put("t1", new Object[] { "t1", "Twin", "OrgT", 1 });
		CACHE.put("t2", new Object[] { "t2", "Twin", "OrgT", 1 });
	}

	@Test
	public void exactMatchIsCaseInsensitive() throws Exception {
		Object[] values = new Object[] { "alice" };
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" }, values,
				Collections.singletonList(cacheArgModel()));
		assertMatchedKeys(result[0], "u1");
	}

	@Test
	public void likeMatchFallsBackWhenNoExactMatch() throws Exception {
		Object[] values = new Object[] { "bo" };
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" }, values,
				Collections.singletonList(cacheArgModel()));
		assertMatchedKeys(result[0], "u2");
	}

	@Test
	public void multipleParamValuesMatchTheirOwnKeys() throws Exception {
		Object[] values = new Object[] { new Object[] { "ALICE", "bob" } };
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" }, values,
				Collections.singletonList(cacheArgModel()));
		assertMatchedKeys(result[0], "u1", "u2");
	}

	@Test
	public void cacheRowsAreNotModified() throws Exception {
		Object[] before1 = CACHE.get("u1").clone();
		Object[] before2 = CACHE.get("u2").clone();
		ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { "alice" }, Collections.singletonList(cacheArgModel()));
		assertArrayEquals(before1, CACHE.get("u1"), "缓存行不能被过滤过程原地修改");
		assertArrayEquals(before2, CACHE.get("u2"), "缓存行不能被过滤过程原地修改");
	}

	@Test
	public void lowMatchValuesPrecomputeHandlesNullAndNonString() {
		String[] lowValues = ParamFilterProcessor.toLowMatchValues(new Object[] { "AbC", null, 12, "İstanbul" },
				new int[] { 0, 1, 2, 3 });
		assertArrayEquals(new String[] { "abc", null, "12", "i̇stanbul" }, lowValues);
		assertEquals(0, ParamFilterProcessor.toLowMatchValues(new Object[] { "x" }, new int[0]).length);
		// matchIndexes为null属非法配置:直接调用助手仍按NPE暴露;经filterCache时由fail-policy处理
		assertThrows(NullPointerException.class,
				() -> ParamFilterProcessor.toLowMatchValues(new Object[] { "x" }, null));
	}

	@Test
	public void missingCacheFailFastByDefault() throws Exception {
		Object[] values = new Object[] { "alice" };
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> ParamFilterProcessor.filterValue(contextWithEmptyCache(), new String[] { "userName" }, values,
						Collections.singletonList(cacheArgModel())));
		assertTrue(ex.getMessage().contains("fail-fast"));
		assertTrue(ex.getMessage().contains("user_cache"));
	}

	@Test
	public void missingCacheTightenSetsEmptyMatch() throws Exception {
		Object[] values = new Object[] { "alice" };
		ParamFilterModel model = cacheArgModel();
		model.setCacheFailPolicy(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN);
		Object[] result = ParamFilterProcessor.filterValue(contextWithEmptyCache(), new String[] { "userName" }, values,
				Collections.singletonList(model));
		assertArrayEquals(new Object[] { null }, (Object[]) result[0], "tighten应将匹配结果置空以收紧条件");
	}

	@Test
	public void matchExceptionFailFastWrapsCause() throws Exception {
		Object[] values = new Object[] { "alice" };
		ParamFilterModel model = cacheArgModel();
		model.setCacheMappingIndexes(null); // 触发匹配阶段NPE
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" }, values,
						Collections.singletonList(model)));
		assertTrue(ex.getMessage().contains("fail-fast"));
		assertTrue(ex.getCause() instanceof NullPointerException);
	}

	@Test
	public void matchExceptionTightenSetsEmptyMatch() throws Exception {
		Object[] values = new Object[] { "alice" };
		ParamFilterModel model = cacheArgModel();
		model.setCacheFailPolicy("safe"); // 同义 tighten
		model.setCacheMappingIndexes(null);
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" }, values,
				Collections.singletonList(model));
		assertArrayEquals(new Object[] { null }, (Object[]) result[0]);
	}

	@Test
	public void missingAliasThrowsConfigError() throws Exception {
		Object[] values = new Object[] { "alice", null };
		ParamFilterModel model = cacheArgModel();
		model.setAliasName("staffIds"); // 不在参数名列表中
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName", "orgId" }, values,
						Collections.singletonList(model)));
		assertTrue(ex.getMessage().contains("alias"));
		assertTrue(ex.getMessage().contains("staffIds"));
	}

	@Test
	public void missingAliasWithNullValueAndTightenStillFailsLoudly() throws Exception {
		Object[] values = new Object[] { Arrays.asList("alice", null), "keep" };
		ParamFilterModel model = cacheArgModel();
		model.setAliasName("staffIds"); // 不在参数名列表中
		model.setCacheFailPolicy(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN);
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName", "orgId" },
						values, Collections.singletonList(model)));
		assertTrue(ex.getMessage().contains("alias"));
		assertTrue(ex.getMessage().contains("staffIds"));
	}

	@Test
	public void aliasTightenWritesEmptyToAliasSlot() throws Exception {
		Object[] values = new Object[] { "alice", "keep" };
		ParamFilterModel model = cacheArgModel();
		model.setAliasName("staffIds");
		model.setCacheFailPolicy(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN);
		Object[] result = ParamFilterProcessor.filterValue(contextWithEmptyCache(),
				new String[] { "userName", "staffIds" }, values, Collections.singletonList(model));
		assertEquals("alice", result[0], "源参数在使用别名时不应被改写");
		assertArrayEquals(new Object[] { null }, (Object[]) result[1], "tighten应写入别名参数");
	}

	/** 别名已并入全参名、但 sql 自身并未声明该参数:以 sql 自身参数为基准判定为配置错误,响亮失败。 */
	@Test
	public void mergedAliasNotDeclaredBySqlThrows() throws Exception {
		ParamFilterModel model = cacheArgModel();
		model.setAliasName("staffIds");
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> ParamFilterProcessor.filterValue(contextWithCache(),
						new String[] { "userName", "orgId", "staffIds" }, new Object[] { "alice", "o1", null },
						Collections.singletonList(model), new String[] { "userName", "orgId" }));
		assertTrue(ex.getMessage().contains("alias"), ex.getMessage());
		assertTrue(ex.getMessage().contains("staffIds"), ex.getMessage());
	}

	/** 同上 + tighten + 含 null 元素的检索值:配置错误不得被 tighten 吞成"收紧到空结果"。 */
	@Test
	public void mergedAliasNotDeclaredBySqlWithTightenAndNullElementStillThrows() throws Exception {
		Object[] values = new Object[] { Arrays.asList("alice", null), "o1", null };
		ParamFilterModel model = cacheArgModel();
		model.setAliasName("staffIds");
		model.setCacheFailPolicy(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN);
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> ParamFilterProcessor.filterValue(contextWithCache(),
						new String[] { "userName", "orgId", "staffIds" }, values, Collections.singletonList(model),
						new String[] { "userName", "orgId" }));
		assertTrue(ex.getMessage().contains("staffIds"), ex.getMessage());
	}

	/** 别名为 sql 自身声明的参数(大小写不敏感):正常匹配并写入别名位,源参数不被改写。 */
	@Test
	public void declaredAliasMatchesAndWritesAliasSlot() throws Exception {
		Object[] values = new Object[] { "alice", null };
		ParamFilterModel model = cacheArgModel();
		model.setAliasName("staffIds");
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(),
				new String[] { "userName", "staffIds" }, values, Collections.singletonList(model),
				new String[] { "StaffIds", "orgId" });
		assertEquals("alice", result[0], "源参数在使用别名时不应被改写");
		assertMatchedKeys(result[1], "u1");
	}

	/** 无别名:匹配结果写回源参数,源参数允许不出现在 sql 中(只出现在 cache-arg),不按 sql 自身参数校验。 */
	@Test
	public void noAliasSourceParamAbsentFromSqlStillMatches() throws Exception {
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { "alice" }, Collections.singletonList(cacheArgModel()), new String[] { "orgId" });
		assertMatchedKeys(result[0], "u1");
	}

	/** 未提供 sql 自身参数(4参重载/外部调用):别名退回按全参名校验,保持历史行为。 */
	@Test
	public void nullSqlParamsFallsBackToFullParamsAliasCheck() throws Exception {
		Object[] values = new Object[] { "alice", null };
		ParamFilterModel model = cacheArgModel();
		model.setAliasName("staffIds");
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(),
				new String[] { "userName", "staffIds" }, values, Collections.singletonList(model), null);
		assertMatchedKeys(result[1], "u1");
	}

	@Test
	public void normalizeCacheFailPolicyAcceptsSynonyms() {
		assertEquals(ParamFilterModel.CACHE_FAIL_POLICY_FAIL_FAST,
				ParamFilterModel.normalizeCacheFailPolicy(null));
		assertEquals(ParamFilterModel.CACHE_FAIL_POLICY_FAIL_FAST,
				ParamFilterModel.normalizeCacheFailPolicy(" throw "));
		assertEquals(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN,
				ParamFilterModel.normalizeCacheFailPolicy("EMPTY"));
		assertEquals(ParamFilterModel.CACHE_FAIL_POLICY_FAIL_FAST,
				ParamFilterModel.normalizeCacheFailPolicy("unknown"));
	}

	/**
	 * 回归(xml 真实路径):解析期 SqlXMLConfigParse 把别名并入 cacheArgNames,getFullParamNames() 因此含别名。
	 * 修复前 filterCache 以全参名 containsKey 判断别名是否有效恒为真——拼写错误的别名(sql 里是 :depts,配成
	 * noSuchParam)不报错,匹配结果写进别名位、sql 中真实参数仍为 null,#[...] 条件段被整段剔除,查询放宽为全表。
	 */
	@Test
	public void xmlMergedAliasNotDeclaredBySqlFailsLoud() throws Exception {
		assertXmlPathAliasNotDeclaredThrows(ParamFilterModel.CACHE_FAIL_POLICY_FAIL_FAST);
	}

	/** 同上,tighten 也不得吞掉别名配置错误。 */
	@Test
	public void xmlMergedAliasNotDeclaredBySqlFailsLoudEvenWithTighten() throws Exception {
		assertXmlPathAliasNotDeclaredThrows(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN);
	}

	private void assertXmlPathAliasNotDeclaredThrows(String failPolicy) throws Exception {
		SqlToyContext context = contextWithCache();
		ParamFilterModel model = cacheArgModel();
		model.setParam("roles");
		model.setAliasName("nosuchparam");
		model.setCacheFailPolicy(failPolicy);
		// 与 SqlXMLConfigParse 解析产物同构:sql 自身参数只有 depts,cache-arg 的源参数与别名被并入全参名
		SqlToyConfig sqlToyConfig = new SqlToyConfig("mysql");
		sqlToyConfig.setParamsName(new String[] { "depts" });
		sqlToyConfig.addCacheArgParam("roles");
		sqlToyConfig.addCacheArgParam("nosuchparam");
		sqlToyConfig.addFilter(model);
		QueryExecutor queryExecutor = new QueryExecutor(
				"select id from sqltoy_recent_ca_data where 1=1 #[and dept_id in (:depts)] order by id")
				.names("roles").values("admin");
		QueryExecutorExtend extend = queryExecutor.getInnerModel();
		QueryExecutorBuilder.initQueryExecutor(context, extend, sqlToyConfig, false, false);
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> extend.getParamsValue(context, sqlToyConfig));
		assertTrue(ex.getMessage().contains("alias"), ex.getMessage());
		assertTrue(ex.getMessage().contains("nosuchparam"), ex.getMessage());
	}

	/**
	 * 胶水路径:QueryExecutor 侧 `new CacheArg(...).failPolicy(...)` 经 combineFilters 转成
	 * ParamFilterModel 时必须带上策略,否则程序化配置的 tighten 会静默回落 fail-fast。
	 */
	@Test
	public void programmaticCacheArgFailPolicyIsMapped() {
		ParamsFilter filter = new ParamsFilter("userName")
				.cacheArg(new CacheArg("user_cache").failPolicy("safe"));
		java.util.List<ParamFilterModel> merged = ParamFilterProcessor.combineFilters(null,
				Collections.singletonList(filter));
		assertEquals(1, merged.size());
		assertEquals(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN, merged.get(0).getCacheFailPolicy(),
				"CacheArg.failPolicy(\"safe\") 应归一为 tighten 并映射到 ParamFilterModel");
	}

	/**
	 * 回归:翻译缓存拉取失败(translateFetchFailPolicy=fail-fast 默认抛 IAE)时,cache-arg 的 tighten
	 * 仍须生效——修复前 filterCache 的 catch(IllegalArgumentException) 无差别重抛,使 tighten 被绕过。
	 */
	@Test
	public void translateFetchFailFastTightenStillSetsEmptyMatch() throws Exception {
		Object[] values = new Object[] { "alice" };
		ParamFilterModel model = cacheArgModel();
		model.setCacheFailPolicy(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN);
		Object[] result = ParamFilterProcessor.filterValue(contextWithFetchFailure(translateFetchIae()),
				new String[] { "userName" }, values, Collections.singletonList(model));
		assertArrayEquals(new Object[] { null }, (Object[]) result[0],
				"翻译拉取失败抛 IAE 时 tighten 仍应置空匹配,不应被绕过");
	}

	/** 对照:翻译拉取失败 + cache-arg 默认 fail-fast → 抛出且保留翻译异常为 cause。 */
	@Test
	public void translateFetchFailFastDefaultWrapsCause() throws Exception {
		Object[] values = new Object[] { "alice" };
		IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
				() -> ParamFilterProcessor.filterValue(contextWithFetchFailure(translateFetchIae()),
						new String[] { "userName" }, values, Collections.singletonList(cacheArgModel())));
		assertTrue(ex.getMessage().contains("cache-arg"), "应由 cache-arg fail-fast 包装:" + ex.getMessage());
		assertTrue(ex.getMessage().contains("fail-fast"));
		assertTrue(causeChainContains(ex, "db down"), "cause 链应保留翻译拉取的根因");
	}

	/** 对照:translateFetchFailPolicy=warn 时拉取失败返回 null,tighten 生效(修复前后均成立,锁定)。 */
	@Test
	public void translateFetchWarnNullTightenSetsEmptyMatch() throws Exception {
		Object[] values = new Object[] { "alice" };
		ParamFilterModel model = cacheArgModel();
		model.setCacheFailPolicy(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN);
		Object[] result = ParamFilterProcessor.filterValue(contextWith(null), new String[] { "userName" }, values,
				Collections.singletonList(model));
		assertArrayEquals(new Object[] { null }, (Object[]) result[0]);
	}

	/** 链路中其它非 cache-arg 前缀的 IAE(如匹配/工具类抛出)同样按 fail-policy 处理,tighten 生效。 */
	@Test
	public void nonCacheArgIaeFromChainTightenSetsEmptyMatch() throws Exception {
		Object[] values = new Object[] { "alice" };
		ParamFilterModel model = cacheArgModel();
		model.setCacheFailPolicy(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN);
		IllegalArgumentException other = new IllegalArgumentException("sqltoy: hashList failed, keyProp=id",
				new IllegalStateException("boom"));
		Object[] result = ParamFilterProcessor.filterValue(contextWithFetchFailure(other), new String[] { "userName" },
				values, Collections.singletonList(model));
		assertArrayEquals(new Object[] { null }, (Object[]) result[0]);
	}

	/** 翻译层内部嵌套 cache-arg 抛出的同前缀 IAE 仍属拉取失败,外层 tighten 不得被消息前缀误绕过。 */
	@Test
	public void nestedCacheArgIaeFromTranslateTightenStillSetsEmptyMatch() throws Exception {
		Object[] values = new Object[] { "alice" };
		ParamFilterModel model = cacheArgModel();
		model.setCacheFailPolicy(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN);
		IllegalArgumentException nested = new IllegalArgumentException(
				"sqltoy: cache-arg failed (fail-policy=fail-fast), nested translate cache",
				new IllegalStateException("nested down"));
		Object[] result = ParamFilterProcessor.filterValue(contextWithFetchFailure(nested), new String[] { "userName" },
				values, Collections.singletonList(model));
		assertArrayEquals(new Object[] { null }, (Object[]) result[0],
				"翻译层抛出的 cache-arg 前缀 IAE 仍应按外层 tighten 置空匹配");
	}

	/**
	 * 回归(安全):tighten/未匹配的空匹配哨兵在 #[...] 动态块写法下必须保留条件并渲染 in (null)(恒0行),
	 * 不得像空数组那样被 processMarkContent 整块剔除条件,导致权限过滤消失、查询放宽。
	 */
	@Test
	public void emptyMatchSentinelKeepsConditionInDynamicBlock() throws Exception {
		Object[] values = new Object[] { "alice" };
		ParamFilterModel model = cacheArgModel();
		model.setCacheFailPolicy(ParamFilterModel.CACHE_FAIL_POLICY_TIGHTEN);
		Object[] result = ParamFilterProcessor.filterValue(contextWithEmptyCache(), new String[] { "userName" }, values,
				Collections.singletonList(model));
		Object[] matched = (Object[]) result[0];
		assertArrayEquals(new Object[] { null }, matched, "空匹配哨兵应为单 null 元素数组(非空数组)");
		// #[...] 写法:条件保留并渲染 in (null),而非整块剔除
		SqlToyResult dynamic = SqlConfigParseUtils.processSql("select * from staff #[where org_id in (:orgIds)]",
				new String[] { "orgIds" }, new Object[] { matched });
		assertTrue(dynamic.getSql().contains("in (null)"),
				"#[...] 写法应保留条件渲染 in (null),实际:" + dynamic.getSql());
		// 普通 in 写法同样 in (null)
		SqlToyResult plain = SqlConfigParseUtils.processSql("select * from staff where org_id in (:orgIds)",
				new String[] { "orgIds" }, new Object[] { matched });
		assertTrue(plain.getSql().contains("in (null)"), "普通 in 写法应渲染 in (null),实际:" + plain.getSql());
	}

	/**
	 * 边界:同一个 #[...] 段内其它参数非空时,哨兵正常渲染 in (null),业务条件保留。
	 */
	@Test
	public void multiParamBlockKeepsConditionWhenOtherParamsNonNull() {
		Object[] matched = new Object[] { null };
		SqlToyResult result = SqlConfigParseUtils.processSql(
				"select * from staff #[where org_id in (:orgIds) and status=:status]",
				new String[] { "orgIds", "status" }, new Object[] { matched, "1" });
		assertTrue(result.getSql().contains("in (null)"), "同段其它参数非空时应保留权限条件,实际:" + result.getSql());
		assertTrue(result.getSql().contains("status=?"), "业务条件应保留,实际:" + result.getSql());
	}

	/**
	 * 边界(已知限制,见 release-6.0.17「已知限制」):单 null 哨兵只保证该参数本身非空;
	 * 同一个 #[...] 段内还有其它为 null 的参数时,processMarkContent 仍会整段剔除,权限条件随段消失。
	 * 数据权限类 cache-arg 必须让权限条件单独成段;若将来在框架层兜底,需同步更新本用例与文档。
	 */
	@Test
	public void multiParamBlockDropsConditionWhenOtherParamNull() {
		Object[] matched = new Object[] { null };
		SqlToyResult result = SqlConfigParseUtils.processSql(
				"select * from staff #[where org_id in (:orgIds) and status=:status]",
				new String[] { "orgIds", "status" }, new Object[] { matched, null });
		assertFalse(result.getSql().contains("org_id"),
				"已知限制:同段其它参数为 null 时整段被剔除,实际:" + result.getSql());
	}

	/** 入参直接等于 cacheKeyIndex 列时等值命中(不仅名称列)。 */
	@Test
	public void exactMatchOnCacheKeyColumn() throws Exception {
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { "u2" }, Collections.singletonList(cacheArgModel()));
		assertMatchedKeys(result[0], "u2");
	}

	/**
	 * 金标准(现行为):priorMatchEqual 等值阶段每个参数最多命中一行——同名多行时参数被剔除,
	 * 其余同名行不再匹配;具体命中哪一行取决于 HashMap 遍历序,仅断言数量与候选集合。
	 */
	@Test
	public void exactMatchDuplicateNameConsumesParamOnce() throws Exception {
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { "twin" }, Collections.singletonList(cacheArgModel()));
		Object[] keys = (Object[]) result[0];
		assertEquals(1, keys.length, "等值阶段单参数对同名多行只命中一行");
		assertTrue(keys[0].equals("t1") || keys[0].equals("t2"), "应命中 t1 或 t2,实际:" + keys[0]);
	}

	/**
	 * 金标准(旧行外层全表扫):每行至多被一个参数消费。重复参数值不得重复消费同一行,
	 * 应依次命中同名多行(倒排参数外层实现须以已消费行集合对齐,否则丢行)。
	 */
	@Test
	public void exactMatchDuplicateParamsConsumeDistinctRows() throws Exception {
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { new Object[] { "twin", "twin" } }, Collections.singletonList(cacheArgModel()));
		assertMatchedKeys(result[0], "t1", "t2");
	}

	/** 大小写变体参数转小写后相同,同样不得重复消费同一行。 */
	@Test
	public void exactMatchCaseVariantParamsConsumeDistinctRows() throws Exception {
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { new Object[] { "Twin", "twin" } }, Collections.singletonList(cacheArgModel()));
		assertMatchedKeys(result[0], "t1", "t2");
	}

	/**
	 * 非重复参数交叉命中:参数 t1 经 key 列命中 t1 行,参数 twin 经名称列可命中 t1/t2 两行;
	 * t1 行已被消费,twin 须命中 t2(旧行外层语义),不得重复消费 t1 而丢失 t2。
	 */
	@Test
	public void exactMatchKeyAndNameCrossParamsConsumeDistinctRows() throws Exception {
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { new Object[] { "t1", "twin" } }, Collections.singletonList(cacheArgModel()));
		assertMatchedKeys(result[0], "t1", "t2");
	}

	/**
	 * 金标准(现行为):priorMatchEqual=false 走 like,参数不被剔除,同名多行可全部命中。
	 */
	@Test
	public void likeMatchDuplicateNameHitsAllRows() throws Exception {
		ParamFilterModel model = cacheArgModel();
		model.setPriorMatchEqual(false);
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { "twin" }, Collections.singletonList(model));
		assertMatchedKeys(result[0], "t1", "t2");
	}

	/** maxLimit 截断:多精确参数时匹配结果数不超过 cache-mapping-max。 */
	@Test
	public void maxLimitTruncatesExactMatches() throws Exception {
		ParamFilterModel model = cacheArgModel();
		model.setCacheMappingMax(2);
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { new Object[] { "alice", "bob", "u3", "twin" } }, Collections.singletonList(model));
		Object[] keys = (Object[]) result[0];
		assertEquals(2, keys.length, "不得超过 maxLimit");
		Set<String> allowed = new HashSet<String>(Arrays.asList("u1", "u2", "u3", "t1", "t2"));
		for (Object key : keys) {
			assertTrue(allowed.contains(key.toString()), "截断结果须落在可匹配集合内:" + key);
		}
	}

	/** 二级 filter eq:只保留缓存行指定列落在对比集合中的行。 */
	@Test
	public void cacheFilterEqExcludesNonMatchingRows() throws Exception {
		ParamFilterModel model = cacheArgModel();
		CacheFilterModel filter = new CacheFilterModel();
		filter.setCacheIndex(3);
		filter.setCompareType("eq");
		filter.setCompareValues(new Object[] { "1" });
		model.setCacheFilters(new CacheFilterModel[] { filter });
		// Bob 状态=2 应被过滤;Alice 状态=1 保留
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { new Object[] { "alice", "bob" } }, Collections.singletonList(model));
		assertMatchedKeys(result[0], "u1");
	}

	/** 二级 filter neq:排除对比集合中的行。 */
	@Test
	public void cacheFilterNeqExcludesMatchingRows() throws Exception {
		ParamFilterModel model = cacheArgModel();
		CacheFilterModel filter = new CacheFilterModel();
		filter.setCacheIndex(3);
		filter.setCompareType("neq");
		filter.setCompareValues(new Object[] { "1" });
		model.setCacheFilters(new CacheFilterModel[] { filter });
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { new Object[] { "alice", "bob" } }, Collections.singletonList(model));
		assertMatchedKeys(result[0], "u2");
	}

	/** 未匹配且默认 cacheNotMatchedReturnSelf=true:回写原参数。 */
	@Test
	public void unmatchedReturnsSelfByDefault() throws Exception {
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { "nobody" }, Collections.singletonList(cacheArgModel()));
		assertArrayEquals(new Object[] { "nobody" }, (Object[]) result[0]);
	}

	/** 未匹配且配置了 cacheNotMatchedValue:优先用默认值(覆盖 return-self)。 */
	@Test
	public void unmatchedUsesConfiguredDefaultValue() throws Exception {
		ParamFilterModel model = cacheArgModel();
		model.setCacheNotMatchedValue("-1");
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { "nobody" }, Collections.singletonList(model));
		assertArrayEquals(new Object[] { "-1" }, (Object[]) result[0]);
	}

	/** 未匹配且关闭 return-self、无默认值:收紧到单 null 哨兵。 */
	@Test
	public void unmatchedWithoutReturnSelfUsesEmptySentinel() throws Exception {
		ParamFilterModel model = cacheArgModel();
		model.setCacheNotMatchedReturnSelf(false);
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { "nobody" }, Collections.singletonList(model));
		assertArrayEquals(new Object[] { null }, (Object[]) result[0]);
	}

	/** 源参数为 null:早退,不改写参数槽。 */
	@Test
	public void nullParamValueLeavesSlotUnchanged() throws Exception {
		Object[] values = new Object[] { null };
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" }, values,
				Collections.singletonList(cacheArgModel()));
		assertNull(result[0]);
	}

	/** cache-mapping-max 显式写 <=0 属误配:保持默认上限,不得覆盖成"不匹配任何 key"。 */
	@Test
	public void nonPositiveCacheMappingMaxFallsBackToDefault() {
		ParamFilterModel model = cacheArgModel();
		assertEquals(10, model.getCacheMappingMax());
		model.setCacheMappingMax(0);
		assertEquals(10, model.getCacheMappingMax(), "0 不得覆盖已有上限");
		model.setCacheMappingMax(-5);
		assertEquals(10, model.getCacheMappingMax(), "负数不得覆盖已有上限");
		model.setCacheMappingMax(100);
		assertEquals(100, model.getCacheMappingMax(), "正数正常生效");
	}

	/** 端到端:model 上误设 0 后仍应按默认上限命中(倒排实现下 0 会直接返回 0 个 key)。 */
	@Test
	public void zeroCacheMappingMaxDoesNotSilentlyDropAllMatches() throws Exception {
		ParamFilterModel model = new ParamFilterModel("cache-arg", new String[] { "userName" });
		model.setParam("userName");
		model.setCacheName("user_cache");
		model.setCacheKeyIndex(0);
		model.setCacheMappingIndexes(new int[] { 1 });
		model.setCacheMappingMax(0);
		assertEquals(500, model.getCacheMappingMax(), "误配 0 应保持默认 500");
		model.setPriorMatchEqual(true);
		Object[] result = ParamFilterProcessor.filterValue(contextWithCache(), new String[] { "userName" },
				new Object[] { "alice" }, Collections.singletonList(model));
		assertMatchedKeys(result[0], "u1");
	}

	// ============ 辅助 ============

	private static boolean causeChainContains(Throwable ex, String fragment) {
		Throwable cur = ex;
		while (cur != null) {
			if (cur.getMessage() != null && cur.getMessage().contains(fragment)) {
				return true;
			}
			cur = cur.getCause();
		}
		return false;
	}

	/** 模拟 TranslateFactory.getCacheData 在 translateFetchFailPolicy=fail-fast(默认)下拉取失败抛出的 IAE。 */
	private static IllegalArgumentException translateFetchIae() {
		return new IllegalArgumentException(
				"sqltoy: failed to fetch translate cache [user_cache], type=service "
						+ "(result should be List<List> / List<Object[]> / Map<String,Object[]>)",
				new IllegalStateException("db down"));
	}

	private static SqlToyContext contextWithFetchFailure(RuntimeException toThrow) throws Exception {
		SqlToyContext context = new SqlToyContext();
		TranslateManager fake = new TranslateManager() {
			@Override
			public HashMap<String, Object[]> getCacheData(String cacheName, String cacheType) {
				throw toThrow;
			}
		};
		Field field = SqlToyContext.class.getDeclaredField("translateManager");
		field.setAccessible(true);
		field.set(context, fake);
		return context;
	}

	private static void assertMatchedKeys(Object matched, String... expected) {
		Object[] keys = (Object[]) matched;
		assertEquals(expected.length, keys.length, "匹配key数量不符");
		for (String key : expected) {
			boolean found = false;
			for (Object item : keys) {
				if (key.equals(item)) {
					found = true;
					break;
				}
			}
			assertTrue(found, "应匹配到key:" + key + ",实际:" + java.util.Arrays.toString(keys));
		}
	}

	private static SqlToyContext contextWithCache() throws Exception {
		return contextWith(CACHE);
	}

	private static SqlToyContext contextWithEmptyCache() throws Exception {
		return contextWith(new HashMap<String, Object[]>());
	}

	private static SqlToyContext contextWith(HashMap<String, Object[]> cacheData) throws Exception {
		SqlToyContext context = new SqlToyContext();
		TranslateManager fake = new TranslateManager() {
			@Override
			public HashMap<String, Object[]> getCacheData(String cacheName, String cacheType) {
				return cacheData;
			}
		};
		Field field = SqlToyContext.class.getDeclaredField("translateManager");
		field.setAccessible(true);
		field.set(context, fake);
		return context;
	}

	private static ParamFilterModel cacheArgModel() {
		ParamFilterModel model = new ParamFilterModel("cache-arg", new String[] { "userName" });
		model.setParam("userName");
		model.setCacheName("user_cache");
		model.setCacheKeyIndex(0);
		model.setCacheMappingIndexes(new int[] { 1, 2 });
		model.setCacheMappingMax(10);
		model.setPriorMatchEqual(true);
		return model;
	}
}
