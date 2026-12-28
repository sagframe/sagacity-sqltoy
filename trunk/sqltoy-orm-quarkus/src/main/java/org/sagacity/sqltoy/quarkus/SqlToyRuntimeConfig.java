package org.sagacity.sqltoy.quarkus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.sagacity.sqltoy.SqlToyConstants;

import io.quarkus.runtime.annotations.ConfigDocDefault;
import io.quarkus.runtime.annotations.ConfigDocMapKey;
import io.quarkus.runtime.annotations.ConfigDocSection;
import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * @project sagacity-sqltoy
 * @description quarkus.sqltoy 运行期配置根(MicroProfile Config
 *              绑定,properties/yml/环境变量均可)。 键名与 spring.sqltoy.*
 *              一一对应(小写中划线形态),未配置的项保持空,由 SqlToyContext 内部默认值兜底(与 Spring starter
 *              行为一致);类名型扩展点同时支持写 CDI bean 名称。
 *              标注的默认值仅用于文档展示(@ConfigDocDefault),实际取值以 SqlToyContext 为准。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "quarkus.sqltoy")
public interface SqlToyRuntimeConfig {

	/**
	 * sql.xml resource directories: supports Ant style (<code>**</code>,
	 * <code>*</code>, <code>?</code>) and multiple directories separated by
	 * ASCII/Chinese commas, e.g. <code>classpath:com/company/modules</code> is
	 * equivalent to <code>classpath:com/company/modules/**&#47;*.sql.xml</code>
	 */
	Optional<String> sqlResourcesDir();

	/**
	 * explicit sql.xml file list (comma separated or <code>sql-resources[0]</code>
	 * index form); merged with sql-resources-dir when both are set
	 */
	Optional<List<String>> sqlResources();

	/**
	 * entity package scan paths (optional: entities are auto-discovered by the
	 * build-time Jandex index; use this to add third-party jars without an index)
	 */
	Optional<List<String>> packagesToScan();

	/**
	 * explicitly listed entity class fully-qualified names (optional, merged with
	 * auto-discovery)
	 */
	Optional<List<String>> annotatedClasses();

	/**
	 * encoding for parsing sql.xml and translate cache configuration
	 */
	Optional<String> encoding();

	/**
	 * debug mode (print sql, enable sql file change detection)
	 */
	Optional<Boolean> debug();

	/**
	 * throw an exception and abort startup when duplicate sqlIds are found
	 */
	@ConfigDocDefault("true")
	Optional<Boolean> breakWhenSqlRepeat();

	/**
	 * sql file change detection interval (seconds), -1 disables detection; when
	 * unset, 2 seconds in debug mode and 15 seconds otherwise
	 */
	Optional<Integer> scriptCheckIntervalSeconds();

	/**
	 * delay in seconds before starting cache/sql file detection after
	 * initialization
	 */
	Optional<Integer> delayCheckSeconds();

	/**
	 * rows per batch for batch operations (saveAll/updateAll)
	 */
	@ConfigDocDefault("200")
	Optional<Integer> batchSize();

	/**
	 * default database-side fetchSize, -1 uses the driver default
	 */
	@ConfigDocDefault("-1")
	Optional<Integer> fetchSize();

	/**
	 * max rows fetched per page for pagination (prevents a full-table fetch when
	 * pageNo=-1), -1 means unlimited
	 */
	@ConfigDocDefault("100000")
	Optional<Integer> pageFetchSizeLimit();

	/**
	 * default rows per page
	 */
	@ConfigDocDefault("10")
	Optional<Integer> defaultPageSize();

	/**
	 * whether pagination for unmatched databases uses the limit ? offset ? syntax
	 */
	@ConfigDocDefault("true")
	Optional<Boolean> defaultPageOffset();

	/**
	 * jump back to the first page when the requested page is out of range
	 */
	Optional<Boolean> overPageToFirst();

	/**
	 * print a tip when a single modification affects more than this many rows
	 */
	@ConfigDocDefault("2000")
	Optional<Integer> updateTipCount();

	/**
	 * database dialect (auto-detected from the connection when unset)
	 */
	Optional<String> dialect();

	/**
	 * dialect mapping, e.g. <code>quarkus.sqltoy.dialect-map.OSCAR=gaussdb</code>
	 */
	@ConfigDocMapKey("dialect")
	Map<String, String> dialectMap();

	/**
	 * overrides of sqltoy built-in default parameters, e.g.
	 * <code>quarkus.sqltoy.dialect-config.sqltoy.table_names.strategy.vastbase=lower_case</code>
	 */
	@ConfigDocMapKey("config-key")
	Map<String, String> dialectConfig();

	/**
	 * database reserved words, comma separated
	 */
	Optional<String> reservedWords();

	/**
	 * cross-database function converters: aliases (default/defaults expand the
	 * built-in set, close disables) or a list of implementation class
	 * fully-qualified names
	 */
	Optional<List<String>> functionConverts();

	/**
	 * common-fields unify handler (IUnifyFieldsHandler): CDI bean name or
	 * implementation class fully-qualified name
	 */
	Optional<String> unifyFieldsHandler();

	/**
	 * custom type handler (TypeHandler): CDI bean name or implementation class
	 * fully-qualified name
	 */
	Optional<String> typeHandler();

	/**
	 * sql interceptors (SqlInterceptor): CDI bean names or implementation class
	 * fully-qualified names
	 */
	Optional<List<String>> sqlInterceptors();

	/**
	 * translate cache configuration: xml file or directory (comma/semicolon
	 * separated; directories are expanded to file lists at build time under native)
	 */
	Optional<String> translateConfig();

	/**
	 * translate cache implementation: ehcache or caffeine. Both are optional core
	 * dependencies (provided/optional, not passed on by the extension) and must be
	 * added by the application: ehcache uses org.ehcache:ehcache, caffeine uses
	 * com.github.ben-manes.caffeine:caffeine. Startup throws NoClassDefFoundError
	 * when translate caching is configured without the corresponding dependency;
	 * applications not using translate caching are unaffected
	 */
	@ConfigDocDefault("ehcache")
	Optional<String> cacheType();

	/**
	 * custom cache manager (TranslateCacheManager): CDI bean name or implementation
	 * class fully-qualified name
	 */
	Optional<String> translateCacheManager();

	/**
	 * dynamic cache data fetcher (DynamicCacheFetch): CDI bean name or
	 * implementation class fully-qualified name
	 */
	Optional<String> dynamicCacheFetch();

	/**
	 * dynamic cache manager (DynamicFecthCacheManager): CDI bean name or
	 * implementation class fully-qualified name
	 */
	Optional<String> dynamicFecthCacheManager();

	/**
	 * sql execution timeout handler (OverTimeSqlHandler): CDI bean name or
	 * implementation class fully-qualified name
	 */
	Optional<String> overTimeSqlHandler();

	/**
	 * print a timeout reminder when sql execution exceeds this many milliseconds
	 */
	@ConfigDocDefault("8000")
	Optional<Integer> printSqlTimeoutMillis();

	/**
	 * automatically create/update tables from entities (entities must be registered
	 * at startup)
	 */
	@ConfigDocDefault("false")
	Optional<Boolean> autoDdl();

	/**
	 * table/column name case for auto-generated DDL: lower/upper/unchanged
	 */
	Optional<String> ddlLowerOrUpper();

	/**
	 * field encryption public key: classpath resource path or key content (enabled
	 * only when secure-private-key is also set)
	 */
	Optional<String> securePublicKey();

	/**
	 * field encryption private key: classpath resource path or key content
	 */
	Optional<String> securePrivateKey();

	/**
	 * whether Map result set column names are converted to camelCase
	 */
	@ConfigDocDefault("true")
	Optional<Boolean> humpMapResultTypeLabel();

	/**
	 * ResultSet column label case strategy: default/upper/lower
	 */
	@ConfigDocDefault("default")
	Optional<String> columnLabelUpperOrLower();

	/**
	 * LocalDateTime output format in sql logs, auto adapts to precision
	 */
	@ConfigDocDefault("yyyy-MM-dd HH:mm:ss")
	Optional<String> localDateTimeFormat();

	/**
	 * LocalTime output format in sql logs, auto adapts to precision
	 */
	@ConfigDocDefault("HH:mm:ss")
	Optional<String> localTimeFormat();

	/**
	 * default locale (e.g. zh_CN) affecting date/number formatting and parsing, JVM
	 * default locale when unset
	 */
	Optional<String> defaultLocale();

	/**
	 * custom JSON provider implementation class fully-qualified name; auto-detected
	 * from the classpath when unset (fastjson2 -&gt; jackson3 -&gt; jackson2)
	 */
	Optional<String> jsonProvider();

	/**
	 * column name case handling when the primary key strategy is identity/sequence
	 * and the key is returned, e.g.
	 * <code>quarkus.sqltoy.dialect-return-primary-column-case.oracle=upper</code>
	 */
	@ConfigDocMapKey("dialect")
	Map<String, String> dialectReturnPrimaryColumnCase();

	/**
	 * multi-database deployment: ignore schemas configured on entities (including
	 * implicit schema in a tableName like "schema.table")
	 */
	@ConfigDocDefault("false")
	Optional<Boolean> ignoreEntitySchema();

	/**
	 * translate cache fetch failure policy: fail-fast (throws by default) / warn
	 * (logs the full stack and returns empty)
	 */
	@ConfigDocDefault("fail-fast")
	Optional<String> translateFetchFailPolicy();

	/**
	 * retention days for distributed ID counter keys (no expiry when unset, same as
	 * the core default)
	 */
	Optional<Integer> distributeIdCacheExpireDays();

	/**
	 * unified namespace for distributed ID counter keys (isolates counters of
	 * same-named tables when multiple applications/databases share one Redis)
	 */
	Optional<String> distributeIdKeyNamespace();

	/**
	 * distributed ID generator implementation class fully-qualified name; defaults
	 * to the built-in Lettuce implementation of the extension (requires
	 * lettuce-core)
	 */
	Optional<String> distributeIdGeneratorClass();

	/**
	 * default data source name (Quarkus named datasource); normally no need to set,
	 * defaults to the Quarkus default data source
	 */
	Optional<String> defaultDataSource();

	/**
	 * global default statement timeout in seconds
	 */
	Optional<Integer> defaultStatementTimeout();

	/**
	 * whether the LIKE ESCAPE clause uses a double backslash; auto-decided by
	 * dialect when unset
	 */
	Optional<Boolean> backslashEscaping();

	/**
	 * quote sign for keyword fields
	 */
	Optional<String> keywordSign();

	/**
	 * whether sqlId dialect variants are looked up preferring the
	 * connection-detected real dialect
	 */
	@ConfigDocDefault("false")
	Optional<Boolean> realDialectFirst();

	/**
	 * whether merge into is split into updateAll and saveAllIgnoreExist steps
	 * (seata distributed transaction scenario)
	 */
	@ConfigDocDefault("false")
	Optional<Boolean> splitMergeInto();

	/**
	 * whether blank parameters in change-type sql are converted to null by default
	 */
	@ConfigDocDefault("true")
	Optional<Boolean> executeSqlBlankToNull();

	/**
	 * Mongo query implementation class fully-qualified name (MongoQuery); defaults
	 * to the built-in QuarkusMongoQuery when mongodb-driver-sync is present
	 */
	Optional<String> mongoQueryClass();

	/**
	 * database used by the built-in Mongo query; falls back to
	 * quarkus.mongodb.database (the quarkus-mongodb-client extension config) when
	 * unset
	 */
	Optional<String> mongoDatabase();

	/**
	 * connection string used by the built-in Mongo query's self-built client when
	 * no MongoClient/MongoDatabase bean exists in the container; falls back to
	 * quarkus.mongodb.connection-string and then mongodb://127.0.0.1:27017 when
	 * unset
	 */
	@ConfigDocDefault("mongodb://127.0.0.1:27017")
	Optional<String> mongoConnectionString();

	/**
	 * sql injection validation regexes; regexes containing commas (e.g. the
	 * quantifier <code>{0,5}</code>) must use the index form
	 * <code>quarkus.sqltoy.sql-injection-regexes[0]=...</code>, the comma-separated
	 * form treats commas as list separators
	 */
	Optional<List<String>> sqlInjectionRegexes();

	/**
	 * named data sources that re-execute queries for cross-database verification
	 */
	Optional<List<String>> redoDataSources();

	/**
	 * custom data source selector (DataSourceSelector): CDI bean name or
	 * implementation class fully-qualified name
	 */
	Optional<String> dataSourceSelector();

	/**
	 * custom connection acquire/release implementation (ConnectionFactory): CDI
	 * bean name or implementation class fully-qualified name
	 */
	Optional<String> connectionFactory();

	/**
	 * custom business code call-site locator (FirstBizCodeTrace): CDI bean name or
	 * implementation class fully-qualified name
	 */
	Optional<String> firstBizCodeTrace();

	/**
	 * custom field encryption/decryption (FieldsSecureProvider): CDI bean name or
	 * implementation class fully-qualified name
	 */
	Optional<String> fieldsSecureProvider();

	/**
	 * custom field desensitization handler (DesensitizeProvider): CDI bean name or
	 * implementation class fully-qualified name
	 */
	Optional<String> desensitizeProvider();

	/**
	 * custom sql filter handler (FilterHandler): CDI bean name or implementation
	 * class fully-qualified name
	 */
	Optional<String> customFilterHandler();

	/**
	 * sql formatter (SqlFormater): default (built-in, requires druid), CDI bean
	 * name or implementation class fully-qualified name
	 */
	Optional<String> sqlFormater();

	/**
	 * ANSI syntax highlighting for debug sql (default off)
	 */
	Optional<Boolean> sqlHighlight();

	/**
	 * custom pojo-to-DDL generator class (DialectDDLGenerator): CDI bean name or
	 * implementation class fully-qualified name
	 */
	Optional<String> dialectDdlGenerator();

	/**
	 * Elasticsearch connection configuration (used by sqltoy eql queries)
	 */
	@ConfigDocSection
	Optional<ElasticConfig> elastic();

	/**
	 * parallel query thread pool configuration
	 */
	@ConfigDocSection
	TaskExecutorConfig taskExecutor();

	/**
	 * connection configuration of the built-in Redis distributed ID generator (the
	 * default implementation when distribute-id-generator-class is not set)
	 */
	@ConfigDocSection
	RedisConfig redis();

	/**
	 * 列表属性统一读取:未配置返回空列表(SmallRye 把未配置的裸 List 属性视为必填项,故列表属性一律以 Optional 包装)。元素做 trim
	 * 并剔除空白项:逗号分隔形态的分隔符两侧允许书写空格
	 */
	static List<String> orEmpty(Optional<List<String>> value) {
		if (value.isEmpty()) {
			return List.of();
		}
		List<String> result = new ArrayList<>();
		for (String item : value.get()) {
			String trimmed = (item == null) ? "" : item.trim();
			if (!trimmed.isEmpty()) {
				result.add(trimmed);
			}
		}
		return result;
	}

	/**
	 * 含中英文逗号/分号的路径串拆分(与 core/spring starter 的 strSplitTrim 口径一致),
	 * 供运行期与构建期(deployment)共用同一拆分语义
	 */
	public static List<String> paths(String value) {
		List<String> result = new ArrayList<>();
		for (String item : value.replaceAll("\\；", ",").replaceAll("\\，", ",").replaceAll("\\;", ",").split("\\,")) {
			if (!item.trim().isEmpty()) {
				result.add(item.trim());
			}
		}
		return result;
	}

	/**
	 * @project sagacity-sqltoy
	 * @description Elasticsearch 连接配置(与 spring.sqltoy.elastic 同语义)
	 */
	interface ElasticConfig {
		/**
		 * default endpoint id; the first endpoint is the default when unset
		 */
		Optional<String> defaultId();

		/**
		 * endpoint list, e.g.
		 * <code>quarkus.sqltoy.elastic.endpoints[0].url=http://127.0.0.1:9200</code>
		 */
		Optional<List<ElasticEndpointConfig>> endpoints();
	}

	/**
	 * @project sagacity-sqltoy
	 * @description 单个 Elasticsearch 节点配置
	 */
	interface ElasticEndpointConfig {
		/**
		 * endpoint id
		 */
		String id();

		/**
		 * endpoint address
		 */
		String url();

		/**
		 * username
		 */
		Optional<String> username();

		/**
		 * password
		 */
		Optional<String> password();

		/**
		 * sql resource path
		 */
		Optional<String> sqlPath();

		/**
		 * whether authentication info is cached
		 */
		@WithDefault("true")
		boolean authCaching();

		/**
		 * keystore type
		 */
		Optional<String> keyStoreType();

		/**
		 * keystore path
		 */
		Optional<String> keyStore();

		/**
		 * keystore password
		 */
		Optional<String> keyStorePass();

		/**
		 * whether the certificate is self-signed
		 */
		@WithDefault("true")
		boolean keyStoreSelfSign();

		/**
		 * request timeout (ms)
		 */
		Optional<Integer> requestTimeout();

		/**
		 * connection timeout (ms)
		 */
		Optional<Integer> connectTimeout();

		/**
		 * socket timeout (ms)
		 */
		Optional<Integer> socketTimeout();

		/**
		 * charset
		 */
		Optional<String> charset();
	}

	/**
	 * @project sagacity-sqltoy
	 * @description 并行查询线程池配置(与 spring.sqltoy.taskExecutor 同语义)
	 */
	interface TaskExecutorConfig {
		/**
		 * use an existing Executor CDI bean in the application (by bean name) instead
		 * of the pool built by the extension; when unset a pool is built from the
		 * parameters below
		 */
		Optional<String> targetPoolName();

		/**
		 * thread name prefix
		 */
		@WithDefault("sqltoyThreadPool")
		String threadNamePrefix();

		/**
		 * core threads; defaults to CPU cores/2+1 when unset
		 */
		@ConfigDocDefault("cpu/2+1")
		Optional<Integer> corePoolSize();

		/**
		 * max threads; defaults to CPU cores*3 when unset
		 */
		@ConfigDocDefault("cpu*3")
		Optional<Integer> maxPoolSize();

		/**
		 * queue capacity; &lt;=0 means no queueing (SynchronousQueue hands off
		 * directly, scaling straight from core to max)
		 */
		@WithDefault("200")
		int queueCapacity();

		/**
		 * thread idle keep-alive time (seconds)
		 */
		@WithDefault("60")
		int keepAliveSeconds();

		/**
		 * whether to wait for submitted tasks on shutdown (false interrupts
		 * immediately)
		 */
		@WithDefault("true")
		boolean waitForTasksToCompleteOnShutdown();

		/**
		 * seconds to await task termination on shutdown, default 30; &lt;=0 means no
		 * waiting; forces shutdownNow after timeout/interruption. Deliberately
		 * different from Spring: Spring's ThreadPoolTaskExecutor only warns on timeout
		 * and leaves remaining tasks running
		 */
		@WithDefault("" + SqlToyConstants.DEFAULT_AWAIT_TERMINATION_SECONDS)
		int awaitTerminationSeconds();
	}

	/**
	 * @project sagacity-sqltoy
	 * @description 内置 Lettuce Redis 分布式 ID 生成器的连接配置
	 */
	interface RedisConfig {
		/**
		 * Redis address (redis://user:password@host:port/database form)
		 */
		@WithDefault("redis://127.0.0.1:6379")
		String uri();

		/**
		 * command timeout
		 */
		@WithDefault("60")
		long timeoutSeconds();
	}
}
