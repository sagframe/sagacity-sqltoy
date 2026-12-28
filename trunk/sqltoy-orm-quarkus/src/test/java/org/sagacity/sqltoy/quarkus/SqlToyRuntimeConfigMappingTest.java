package org.sagacity.sqltoy.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

/**
 * @project sagacity-sqltoy
 * @description SqlToyRuntimeConfig(@ConfigMapping)绑定语义单测:直接用 SmallRye Config
 *              构建(不启动 Quarkus),验证"未配置保持空交由 SqlToyContext 兜底"、集合两种形态、Map
 *              键后缀、嵌套组默认值 与含逗号正则的写法,作为 deployment 集成测试之外的第一道防线。
 */
public class SqlToyRuntimeConfigMappingTest {

	private static SqlToyRuntimeConfig mapping(String... keyValues) {
		SmallRyeConfigBuilder builder = new SmallRyeConfigBuilder().withMapping(SqlToyRuntimeConfig.class);
		if (keyValues.length > 0) {
			builder.withSources(ConfigTestSupport.source(keyValues));
		}
		SmallRyeConfig config = builder.build();
		return config.getConfigMapping(SqlToyRuntimeConfig.class);
	}

	private static List<String> list(Optional<List<String>> value) {
		return value.orElseThrow();
	}

	@Test
	public void unsetPropertiesStayEmptyAndFallBackToCoreDefaults() {
		SqlToyRuntimeConfig config = mapping();
		// 标量:未配置为空(由 SqlToyContext 内部默认值兜底,不在此处复制一份默认值)
		assertTrue(config.sqlResourcesDir().isEmpty());
		assertTrue(config.debug().isEmpty());
		assertTrue(config.autoDdl().isEmpty());
		assertTrue(config.ignoreEntitySchema().isEmpty());
		assertTrue(config.distributeIdKeyNamespace().isEmpty());
		assertTrue(config.defaultDataSource().isEmpty());
		assertTrue(config.elastic().isEmpty());
		// 集合:未配置为空(Optional 包装,orEmpty 收敛为空集合)
		assertTrue(SqlToyRuntimeConfig.orEmpty(config.sqlResources()).isEmpty());
		assertTrue(SqlToyRuntimeConfig.orEmpty(config.packagesToScan()).isEmpty());
		assertTrue(SqlToyRuntimeConfig.orEmpty(config.annotatedClasses()).isEmpty());
		assertTrue(SqlToyRuntimeConfig.orEmpty(config.sqlInterceptors()).isEmpty());
		assertTrue(SqlToyRuntimeConfig.orEmpty(config.functionConverts()).isEmpty());
		assertTrue(SqlToyRuntimeConfig.orEmpty(config.sqlInjectionRegexes()).isEmpty());
		assertTrue(config.dialectMap().isEmpty());
		assertTrue(config.dialectConfig().isEmpty());
		assertTrue(config.dialectReturnPrimaryColumnCase().isEmpty());
		// 嵌套组:有默认值的属性始终可读
		assertEquals("sqltoyThreadPool", config.taskExecutor().threadNamePrefix());
		assertEquals(200, config.taskExecutor().queueCapacity());
		// 断言字面量而非引用常量:引用常量会成同义反复,默认值被改掉时本用例不会红
		assertEquals(30, config.taskExecutor().awaitTerminationSeconds());
		assertTrue(config.taskExecutor().corePoolSize().isEmpty());
		assertTrue(config.taskExecutor().targetPoolName().isEmpty());
		assertEquals("redis://127.0.0.1:6379", config.redis().uri());
		assertEquals(60L, config.redis().timeoutSeconds());
	}

	@Test
	public void scalarsAreTypedAndKeysUseKebabCase() {
		SqlToyRuntimeConfig config = mapping("quarkus.sqltoy.debug=true", "quarkus.sqltoy.batch-size=500",
				"quarkus.sqltoy.sql-resources-dir=classpath:sqltoy", "quarkus.sqltoy.ignore-entity-schema=true",
				"quarkus.sqltoy.distribute-id-key-namespace=app1", "quarkus.sqltoy.default-data-source=second",
				"quarkus.sqltoy.auto-ddl=false", "quarkus.sqltoy.default-page-size=20",
				"quarkus.sqltoy.function-converts=close", "quarkus.sqltoy.mongo-query-class=com.acme.AcmeMongoQuery",
				"quarkus.sqltoy.task-executor.core-pool-size=4");
		assertEquals(Optional.of(Boolean.TRUE), config.debug());
		assertEquals(Optional.of(500), config.batchSize());
		assertEquals(Optional.of("classpath:sqltoy"), config.sqlResourcesDir());
		assertEquals(Optional.of(Boolean.TRUE), config.ignoreEntitySchema());
		assertEquals(Optional.of("app1"), config.distributeIdKeyNamespace());
		assertEquals(Optional.of("second"), config.defaultDataSource());
		assertEquals(Optional.of(Boolean.FALSE), config.autoDdl());
		assertEquals(Optional.of(20), config.defaultPageSize());
		assertEquals(List.of("close"), list(config.functionConverts()));
		assertEquals("com.acme.AcmeMongoQuery", config.mongoQueryClass().orElseThrow());
		// 未显式配置的嵌套组属性仍取默认值
		assertEquals(Optional.of(4), config.taskExecutor().corePoolSize());
		assertEquals(60, config.taskExecutor().keepAliveSeconds());
	}

	@Test
	public void collectionsSupportCommaSeparatedAndIndexedForms() {
		SqlToyRuntimeConfig comma = mapping("quarkus.sqltoy.packages-to-scan=com.a.entity, com.b.entity",
				"quarkus.sqltoy.sql-interceptors=com.x.AInterceptor;com.x.BInterceptor");
		// 分隔符两侧的空格经 orEmpty 归一化剔除
		assertEquals(List.of("com.a.entity", "com.b.entity"), SqlToyRuntimeConfig.orEmpty(comma.packagesToScan()));
		// 仅逗号是列表分隔符,分号不是(与 SmallRye 语义一致,避免误以为支持分号)
		assertEquals(List.of("com.x.AInterceptor;com.x.BInterceptor"),
				SqlToyRuntimeConfig.orEmpty(comma.sqlInterceptors()));

		SqlToyRuntimeConfig indexed = mapping("quarkus.sqltoy.packages-to-scan[0]=com.a.entity",
				"quarkus.sqltoy.packages-to-scan[1]=com.b.entity",
				"quarkus.sqltoy.sql-resources[0]=classpath:sqltoy/a.sql.xml",
				"quarkus.sqltoy.sql-resources[1]=classpath:sqltoy/b.sql.xml");
		assertEquals(List.of("com.a.entity", "com.b.entity"), SqlToyRuntimeConfig.orEmpty(indexed.packagesToScan()));
		assertEquals("classpath:sqltoy/b.sql.xml", list(indexed.sqlResources()).get(1));
	}

	@Test
	public void mapsBindByKeySuffixIncludingDottedKeys() {
		SqlToyRuntimeConfig config = mapping("quarkus.sqltoy.dialect-map.OSCAR=gaussdb",
				"quarkus.sqltoy.dialect-map.mysql=postgresql",
				"quarkus.sqltoy.dialect-config.sqltoy.table_names.strategy.vastbase=lower_case",
				"quarkus.sqltoy.dialect-return-primary-column-case.oracle=upper");
		assertEquals("gaussdb", config.dialectMap().get("OSCAR"));
		assertEquals("postgresql", config.dialectMap().get("mysql"));
		assertEquals("lower_case", config.dialectConfig().get("sqltoy.table_names.strategy.vastbase"));
		assertEquals("upper", config.dialectReturnPrimaryColumnCase().get("oracle"));
	}

	@Test
	public void elasticEndpointsBindByIndex() {
		SqlToyRuntimeConfig config = mapping("quarkus.sqltoy.elastic.default-id=es1",
				"quarkus.sqltoy.elastic.endpoints[0].id=es1",
				"quarkus.sqltoy.elastic.endpoints[0].url=http://127.0.0.1:9200",
				"quarkus.sqltoy.elastic.endpoints[0].request-timeout=5000",
				"quarkus.sqltoy.elastic.endpoints[1].id=es2",
				"quarkus.sqltoy.elastic.endpoints[1].url=http://127.0.0.1:9201",
				"quarkus.sqltoy.elastic.endpoints[1].auth-caching=false");
		assertTrue(config.elastic().isPresent());
		SqlToyRuntimeConfig.ElasticConfig elastic = config.elastic().orElseThrow();
		assertEquals(Optional.of("es1"), elastic.defaultId());
		List<SqlToyRuntimeConfig.ElasticEndpointConfig> endpoints = elastic.endpoints().orElseThrow();
		assertEquals(2, endpoints.size());
		assertEquals("http://127.0.0.1:9200", endpoints.get(0).url());
		assertEquals(Optional.of(5000), endpoints.get(0).requestTimeout());
		assertTrue(endpoints.get(0).authCaching());
		assertTrue(endpoints.get(0).keyStoreSelfSign());
		assertFalse(endpoints.get(1).authCaching());
		assertTrue(endpoints.get(1).connectTimeout().isEmpty());
	}

	@Test
	public void regexesWithCommaStayIntactInIndexedForm() {
		// 含逗号的正则用索引形态书写:逗号分隔形态会被 SmallRye 拆成两个元素,索引形态下单个元素保持完整
		SqlToyRuntimeConfig indexed = mapping("quarkus.sqltoy.sql-injection-regexes[0]=(?i)select.{0,5}union",
				"quarkus.sqltoy.sql-injection-regexes[1]=(?i)\\bdrop\\b");
		List<String> regexes = SqlToyRuntimeConfig.orEmpty(indexed.sqlInjectionRegexes());
		assertEquals(List.of("(?i)select.{0,5}union", "(?i)\\bdrop\\b"), regexes);

		// 逗号分隔形态:元素内部的逗号被当作分隔符拆开(正则中含逗号时必须用索引形态)
		SqlToyRuntimeConfig comma = mapping("quarkus.sqltoy.sql-injection-regexes=(?i)select.{0,5}union");
		assertEquals(2, SqlToyRuntimeConfig.orEmpty(comma.sqlInjectionRegexes()).size());
	}
}
