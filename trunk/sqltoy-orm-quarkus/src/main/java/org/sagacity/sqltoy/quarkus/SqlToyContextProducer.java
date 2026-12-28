package org.sagacity.sqltoy.quarkus;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.sql.DataSource;

import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.SqlScriptLoader;
import org.sagacity.sqltoy.config.model.ElasticEndpoint;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.SqlToyDao;
import org.sagacity.sqltoy.dao.SqlToyLazyDao;
import org.sagacity.sqltoy.dao.impl.DefaultLazyDaoImpl;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.dao.impl.DefaultSqlToyDaoImpl;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.integration.ConnectionFactory;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.plugins.FilterHandler;
import org.sagacity.sqltoy.plugins.FirstBizCodeTrace;
import org.sagacity.sqltoy.plugins.IUnifyFieldsHandler;
import org.sagacity.sqltoy.plugins.OverTimeSqlHandler;
import org.sagacity.sqltoy.plugins.SqlInterceptor;
import org.sagacity.sqltoy.plugins.TypeHandler;
import org.sagacity.sqltoy.plugins.datasource.DataSourceSelector;
import org.sagacity.sqltoy.plugins.ddl.DialectDDLGenerator;
import org.sagacity.sqltoy.plugins.formater.SqlFormater;
import org.sagacity.sqltoy.plugins.secure.DesensitizeProvider;
import org.sagacity.sqltoy.plugins.secure.FieldsSecureProvider;
import org.sagacity.sqltoy.translate.DynamicCacheFetch;
import org.sagacity.sqltoy.translate.cache.DynamicFecthCacheManager;
import org.sagacity.sqltoy.translate.cache.TranslateCacheManager;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.quarkus.arc.DefaultBean;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Disposes;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;

/**
 * @project sagacity-sqltoy
 * @description SqlToyContext 与 DAO/Service 的 CDI 生产者:按 quarkus.sqltoy.* 配置构建
 *              SqlToyContext (生产方法内完成 initialize,任何注入点经 CDI 依赖链拿到的都是已初始化上下文;
 *              {@link SqlToyContextInitializer} 以 @Startup 保证启动期即创建,销毁阶段自动
 *              destroy), 并产出 LightDao/SqlToyDao/SqlToyLazyDao
 *              供注入使用;SqlToyCRUDService 由 service.impl 中的
 * @DefaultBean 实现类提供(写方法带 @Transactional,与 spring starter 一致)。
 *              <li>所有产出均为 @DefaultBean:应用自定义同类型 bean 时默认产出自动退让 (与 spring
 *              starter 的 @ConditionalOnMissingBean 退让口径一致)</li>
 *              <li>配置项与 spring.sqltoy.* 同语义集,未配置项由 SqlToyContext 内部默认值兜底</li>
 *              <li>类名型扩展点(unifyFieldsHandler 等)支持写 CDI bean 名称或实现类全限定名,
 *              类名对应类型存在 CDI bean 时优先复用容器实例</li>
 *              <p>
 *              待迁移项:@DefaultBean 在 Quarkus 4.0
 *              起被标记 @Deprecated(forRemoval),官方替代为
 * @Reserve + @Priority(等价于 @Reserve @Priority(0));但 @Reserve 在 4.0.1 的 arc/CDI
 *          制品中尚未提供, 故暂沿用 @DefaultBean,待基线升级到提供 @Reserve 的版本后迁移(退让语义不变)。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@ApplicationScoped
public class SqlToyContextProducer {

	private static final Logger logger = LoggerFactory.getLogger(SqlToyContextProducer.class);

	/**
	 * 扩展内置的 Lettuce 分布式 ID 生成器与 Caffeine 缓存翻译管理器(对应类在 classpath 上时作为默认实现)
	 */
	static final String LETTUCE_ID_GENERATOR = "org.sagacity.sqltoy.quarkus.QuarkusLettuceRedisIdGenerator";

	static final String CAFFEINE_TRANSLATE_MANAGER = "org.sagacity.sqltoy.quarkus.cache.QuarkusTranslateCaffeineManager";

	static final String MONGO_QUERY = "org.sagacity.sqltoy.quarkus.QuarkusMongoQuery";

	/**
	 * sql 格式化器的简化别名,展开为 sqltoy 内置实现(依赖 druid)
	 */
	private static final String DEFAULT_SQL_FORMATER = "org.sagacity.sqltoy.plugins.formater.impl.DefaultSqlFormater";

	@Inject
	QuarkusAppContext appContext;

	@Inject
	QuarkusConnectionFactory connectionFactory;

	@Inject
	QuarkusDataSourceResolver dataSourceResolver;

	@Inject
	SqlToyBuildTimeInfo buildTimeInfo;

	/**
	 * 扩展自建的并行查询线程池(懒建,应用关闭时统一释放)
	 */
	private volatile SqlToyTaskExecutor taskExecutor;

	private boolean resourcesOpened;

	// producer 与启动观察者属于同一应用，资源登记表在本轮只初始化一次。
	synchronized void openResources() {
		if (!resourcesOpened) {
			SqlToyResourceRegistry.open();
			resourcesOpened = true;
		}
	}

	@Produces
	@Singleton
	@DefaultBean
	public SqlToyContext produceSqlToyContext(SqlToyRuntimeConfig config) throws Exception {
		// 新应用生命周期开始:清理上一轮(测试/热部署/失败启动)残留的登记项并重新开放资源登记
		openResources();
		SqlToyContext sqlToyContext = new SqlToyContext();
		// 注意appContext注入非常关键(必须设置)
		sqlToyContext.setAppContext(appContext);
		// 事务感知的连接工厂(Agroal + Narayana)
		sqlToyContext.setConnectionFactory(connectionFactory);
		apply(sqlToyContext, config);
		// 初始化收进生产方法:CDI 依赖链保证任何注入点(DAO/应用自定义 @Startup bean)拿到的都是已初始化上下文,
		// 不依赖多个 @Startup bean 之间的初始化顺序;初始化失败即 bean 创建失败(fail-fast)
		sqlToyContext.initialize();
		return sqlToyContext;
	}

	/**
	 * 应用关闭时释放 sqltoy 内部资源(缓存/线程/elastic 端点等)
	 */
	public void disposeSqlToyContext(@Disposes SqlToyContext sqlToyContext) {
		try {
			sqlToyContext.destroy();
		} catch (Exception e) {
			logger.error("dispose SqlToyContext failed: {}", e.getMessage(), e);
		}
	}

	@Produces
	@Singleton
	@DefaultBean
	public LightDao produceLightDao(SqlToyContext sqlToyContext) {
		DefaultLightDaoImpl lightDao = new DefaultLightDaoImpl();
		lightDao.setSqlToyContext(sqlToyContext);
		return lightDao;
	}

	@Produces
	@Singleton
	@DefaultBean
	public SqlToyDao produceSqlToyDao(SqlToyContext sqlToyContext) {
		DefaultSqlToyDaoImpl sqlToyDao = new DefaultSqlToyDaoImpl();
		sqlToyDao.setSqlToyContext(sqlToyContext);
		return sqlToyDao;
	}

	@Produces
	@Singleton
	@DefaultBean
	public SqlToyLazyDao produceSqlToyLazyDao(SqlToyContext sqlToyContext) {
		DefaultLazyDaoImpl lazyDao = new DefaultLazyDaoImpl();
		lazyDao.setSqlToyContext(sqlToyContext);
		return lazyDao;
	}

	/**
	 * 关闭扩展自建的线程池(SqlToyContext.destroy 不负责线程池)
	 */
	@PreDestroy
	void shutdownTaskExecutor() {
		if (taskExecutor != null) {
			taskExecutor.shutdown();
		}
	}

	/**
	 * 将配置映射到 SqlToyContext(顺序与 SqltoyAutoConfiguration 对齐);handler 类名参数优先复用容器内 同类型
	 * bean,否则反射实例化
	 */
	private void apply(SqlToyContext ctx, SqlToyRuntimeConfig c) {
		// --------框架实现类:Quarkus 环境下替代 core 默认的 spring 实现--------
		// 分布式id产生器:lettuce 在 classpath 上时默认用扩展内置实现(不设置则 core 默认指向 spring 实现)
		if (isPresent("io.lettuce.core.RedisClient")) {
			ctx.setDistributeIdGeneratorClass(LETTUCE_ID_GENERATOR);
		}
		// 针对Caffeine缓存指定实现类型(core 默认实现位于 spring-starter,Quarkus 环境不存在)
		if (isPresent("com.github.benmanes.caffeine.cache.Caffeine")) {
			ctx.setTranslateCaffeineManagerClass(CAFFEINE_TRANSLATE_MANAGER);
		}
		// Mongo 查询:引入 mongodb-driver-sync 时默认用扩展内置实现(参照 Solon 模式)
		if (isPresent("com.mongodb.client.MongoClient")) {
			ctx.setMongoQueryClass(MONGO_QUERY);
		}
		c.distributeIdGeneratorClass().ifPresent(ctx::setDistributeIdGeneratorClass);
		c.mongoQueryClass().ifPresent(ctx::setMongoQueryClass);
		c.jsonProvider().ifPresent(ctx::setJsonProvider);

		// --------运行参数--------
		c.debug().ifPresent(ctx::setDebug);
		c.breakWhenSqlRepeat().ifPresent(ctx::setBreakWhenSqlRepeat);
		c.realDialectFirst().ifPresent(ctx::setRealDialectFirst);
		c.autoDdl().ifPresent(ctx::setAutoDDL);
		c.ddlLowerOrUpper().ifPresent(ctx::setDdlLowerOrUpper);
		c.ignoreEntitySchema().ifPresent(ctx::setIgnoreEntitySchema);
		c.translateFetchFailPolicy().ifPresent(ctx::setTranslateFetchFailPolicy);
		c.defaultPageSize().ifPresent(ctx::setDefaultPageSize);
		c.defaultPageOffset().ifPresent(ctx::setDefaultPageOffset);
		c.humpMapResultTypeLabel().ifPresent(ctx::setHumpMapResultTypeLabel);
		c.executeSqlBlankToNull().ifPresent(ctx::setExecuteSqlBlankToNull);
		c.splitMergeInto().ifPresent(ctx::setSplitMergeInto);
		c.backslashEscaping().ifPresent(ctx::setBackslashEscaping);
		c.overPageToFirst().ifPresent(ctx::setOverPageToFirst);
		if (!c.dialectMap().isEmpty()) {
			ctx.setDialectMap(c.dialectMap());
		}
		if (!c.dialectConfig().isEmpty()) {
			ctx.setDialectConfig(c.dialectConfig());
		}
		c.localDateTimeFormat().ifPresent(ctx::setLocalDateTimeFormat);
		c.localTimeFormat().ifPresent(ctx::setLocalTimeFormat);
		c.distributeIdCacheExpireDays().ifPresent(ctx::setDistributeIdCacheExpireDays);
		c.distributeIdKeyNamespace().ifPresent(ctx::setDistributeIdKeyNamespace);
		c.defaultLocale().ifPresent(ctx::setDefaultLocale);
		List<String> sqlInjectionRegexes = SqlToyRuntimeConfig.orEmpty(c.sqlInjectionRegexes());
		if (!sqlInjectionRegexes.isEmpty()) {
			ctx.setSqlInjectionRegexes(sqlInjectionRegexes.toArray(new String[0]));
		}
		c.reservedWords().ifPresent(ctx::setReservedWords);
		List<String> redoDataSources = SqlToyRuntimeConfig.orEmpty(c.redoDataSources());
		if (!redoDataSources.isEmpty()) {
			ctx.setRedoDataSources(redoDataSources.toArray(new String[0]));
		}
		c.dialect().ifPresent(ctx::setDialect);
		List<String> functionConverts = SqlToyRuntimeConfig.orEmpty(c.functionConverts());
		if (!functionConverts.isEmpty()) {
			ctx.setFunctionConverts(normalizeFunctionConverts(functionConverts));
		}
		// 与 spring starter 口径一致:大小写不敏感,统一归一为小写(core 按小写精确比较,写 UPPER 会静默失效)
		c.columnLabelUpperOrLower().map(value -> value.trim().toLowerCase(Locale.ROOT))
				.ifPresent(ctx::setColumnLabelUpperOrLower);
		c.securePrivateKey().ifPresent(ctx::setSecurePrivateKey);
		c.securePublicKey().ifPresent(ctx::setSecurePublicKey);
		c.updateTipCount().ifPresent(ctx::setUpdateTipCount);
		if (!c.dialectReturnPrimaryColumnCase().isEmpty()) {
			ctx.setDialectReturnPrimaryColumnCase(new IgnoreKeyCaseMap<>(c.dialectReturnPrimaryColumnCase()));
		}
		c.defaultStatementTimeout().ifPresent(ctx::setDefaultStatementTimeout);
		c.batchSize().ifPresent(ctx::setBatchSize);
		c.fetchSize().filter(size -> size > 0).ifPresent(ctx::setFetchSize);
		c.pageFetchSizeLimit().ifPresent(ctx::setPageFetchSizeLimit);
		c.scriptCheckIntervalSeconds().ifPresent(ctx::setScriptCheckIntervalSeconds);
		c.delayCheckSeconds().ifPresent(ctx::setDelayCheckSeconds);
		c.printSqlTimeoutMillis().ifPresent(ctx::setPrintSqlTimeoutMillis);
		c.encoding().ifPresent(ctx::setEncoding);
		c.cacheType().ifPresent(ctx::setCacheType);
		c.keywordSign().ifPresent(ctx::setKeywordSign);

		// --------sql 文件资源--------
		if (SqlToyBuildTimeInfo.isNativeImage()) {
			// native 镜像内无法枚举目录:以构建期展开的 .sql.xml 清单加载,并告知 core 跳过目录扫描
			List<String> resources = new ArrayList<>(buildTimeInfo.getSqlXmlResources());
			resources.addAll(SqlToyRuntimeConfig.orEmpty(c.sqlResources()));
			ctx.setSqlResources(resources);
			SqlScriptLoader.setResourcesDirToList(true);
		} else {
			c.sqlResourcesDir().ifPresent(ctx::setSqlResourcesDir);
			List<String> sqlResources = SqlToyRuntimeConfig.orEmpty(c.sqlResources());
			if (!sqlResources.isEmpty()) {
				ctx.setSqlResources(sqlResources);
			}
		}

		// --------实体解析(构建期 Jandex 发现 + 显式配置合并)--------
		List<String> packagesToScan = SqlToyRuntimeConfig.orEmpty(c.packagesToScan());
		if (!packagesToScan.isEmpty()) {
			ctx.setPackagesToScan(packagesToScan.toArray(new String[0]));
		}
		List<String> annotatedClasses = new ArrayList<>(buildTimeInfo.getEntityClassNames());
		annotatedClasses.addAll(SqlToyRuntimeConfig.orEmpty(c.annotatedClasses()));
		if (!annotatedClasses.isEmpty()) {
			ctx.setAnnotatedClasses(annotatedClasses.toArray(new String[0]));
		}

		// --------缓存翻译配置--------
		if (SqlToyBuildTimeInfo.isNativeImage()) {
			// native 镜像内无法枚举目录:以构建期展开的清单为主,合并运行期显式配置(与 sql-resources 同口径;
			// 运行期追加的文件须已在镜像内,目录形态在 native 下无法展开)
			Set<String> translateResources = new LinkedHashSet<>(buildTimeInfo.getTranslateConfigResources());
			c.translateConfig().ifPresent(value -> translateResources.addAll(SqlToyRuntimeConfig.paths(value)));
			if (!translateResources.isEmpty()) {
				ctx.setTranslateConfig(String.join(";", translateResources));
			}
		} else {
			c.translateConfig().ifPresent(ctx::setTranslateConfig);
		}

		// --------默认数据源--------
		DataSource defaultDataSource = dataSourceResolver.getDefault();
		if (defaultDataSource != null) {
			ctx.setDefaultDataSource(defaultDataSource);
		}
		c.defaultDataSource().ifPresent(ctx::setDefaultDataSourceName);

		// --------Elasticsearch 连接--------
		if (c.elastic().isPresent() && c.elastic().get().endpoints().isPresent()) {
			SqlToyRuntimeConfig.ElasticConfig elastic = c.elastic().get();
			elastic.defaultId().ifPresent(ctx::setDefaultElastic);
			List<ElasticEndpoint> endpoints = new ArrayList<>();
			for (SqlToyRuntimeConfig.ElasticEndpointConfig endpointConfig : elastic.endpoints().get()) {
				ElasticEndpoint endpoint = new ElasticEndpoint(endpointConfig.url(),
						endpointConfig.sqlPath().orElse(null));
				endpoint.setId(endpointConfig.id());
				endpoint.setAuthCaching(endpointConfig.authCaching());
				endpointConfig.username().ifPresent(endpoint::setUsername);
				endpointConfig.password().ifPresent(endpoint::setPassword);
				endpointConfig.keyStore().ifPresent(endpoint::setKeyStore);
				endpointConfig.keyStorePass().ifPresent(endpoint::setKeyStorePass);
				endpoint.setKeyStoreSelfSign(endpointConfig.keyStoreSelfSign());
				endpointConfig.keyStoreType().ifPresent(endpoint::setKeyStoreType);
				endpointConfig.charset().ifPresent(endpoint::setCharset);
				endpointConfig.requestTimeout().ifPresent(endpoint::setRequestTimeout);
				endpointConfig.connectTimeout().ifPresent(endpoint::setConnectTimeout);
				endpointConfig.socketTimeout().ifPresent(endpoint::setSocketTimeout);
				endpoints.add(endpoint);
			}
			ctx.setElasticEndpoints(endpoints);
		}

		// --------扩展点(bean 名称或类名)--------
		c.unifyFieldsHandler().ifPresent(
				value -> ctx.setUnifyFieldsHandler(resolveExtension(IUnifyFieldsHandler.class, value, appContext)));
		c.typeHandler().ifPresent(value -> ctx.setTypeHandler(resolveExtension(TypeHandler.class, value, appContext)));
		List<String> sqlInterceptors = SqlToyRuntimeConfig.orEmpty(c.sqlInterceptors());
		if (!sqlInterceptors.isEmpty()) {
			List<SqlInterceptor> interceptors = new ArrayList<>();
			for (String interceptor : sqlInterceptors) {
				interceptors.add(resolveExtension(SqlInterceptor.class, interceptor, appContext));
			}
			ctx.setSqlInterceptors(interceptors);
		}
		c.translateCacheManager().ifPresent(value -> ctx
				.setTranslateCacheManager(resolveExtension(TranslateCacheManager.class, value, appContext)));
		c.firstBizCodeTrace().ifPresent(
				value -> ctx.setFirstBizCodeTrace(resolveExtension(FirstBizCodeTrace.class, value, appContext)));
		c.dataSourceSelector().ifPresent(
				value -> ctx.setDataSourceSelector(resolveExtension(DataSourceSelector.class, value, appContext)));
		c.connectionFactory().ifPresent(
				value -> ctx.setConnectionFactory(resolveExtension(ConnectionFactory.class, value, appContext)));
		c.fieldsSecureProvider().ifPresent(
				value -> ctx.setFieldsSecureProvider(resolveExtension(FieldsSecureProvider.class, value, appContext)));
		c.desensitizeProvider().ifPresent(
				value -> ctx.setDesensitizeProvider(resolveExtension(DesensitizeProvider.class, value, appContext)));
		c.customFilterHandler().ifPresent(
				value -> ctx.setCustomFilterHandler(resolveExtension(FilterHandler.class, value, appContext)));
		c.overTimeSqlHandler().ifPresent(
				value -> ctx.setOverTimeSqlHandler(resolveExtension(OverTimeSqlHandler.class, value, appContext)));
		c.dynamicCacheFetch().ifPresent(
				value -> ctx.setDynamicCacheFetch(resolveExtension(DynamicCacheFetch.class, value, appContext)));
		c.dynamicFecthCacheManager().ifPresent(value -> ctx
				.setDynamicFecthCacheManager(resolveExtension(DynamicFecthCacheManager.class, value, appContext)));
		c.dialectDdlGenerator().ifPresent(
				value -> ctx.setDialectDDLGenerator(resolveExtension(DialectDDLGenerator.class, value, appContext)));
		c.sqlFormater().ifPresent(value -> {
			String formater = value;
			if (formater.equalsIgnoreCase("default") || formater.equalsIgnoreCase("defaultFormater")
					|| formater.equalsIgnoreCase("defaultSqlFormater")) {
				formater = DEFAULT_SQL_FORMATER;
			}
			ctx.setSqlFormater(resolveExtension(SqlFormater.class, formater, appContext));
		});
		c.sqlHighlight().ifPresent(ctx::setSqlHighlight);

		// --------并行查询线程池--------
		SqlToyRuntimeConfig.TaskExecutorConfig taskExecutorConfig = c.taskExecutor();
		if (taskExecutorConfig.targetPoolName().filter(StringUtil::isNotBlank).isPresent()) {
			// 指定应用内已有的 Executor CDI bean(按 bean 名称)
			ctx.setTaskExecutorName(taskExecutorConfig.targetPoolName().get().trim());
		} else {
			ctx.setTaskExecutor(getOrCreateTaskExecutor(taskExecutorConfig));
		}
	}

	private SqlToyTaskExecutor getOrCreateTaskExecutor(SqlToyRuntimeConfig.TaskExecutorConfig config) {
		if (taskExecutor == null) {
			synchronized (this) {
				if (taskExecutor == null) {
					taskExecutor = SqlToyTaskExecutor.create(config);
				}
			}
		}
		return taskExecutor;
	}

	/**
	 * functionConverts 归一:core 的 List 分支不做 close 别名处理(仅 String 分支处理), 单值为 close 时按
	 * String 传入以复用别名语义,其余按 List 交由 core 解析 default/defaults/简写
	 */
	private static Object normalizeFunctionConverts(List<String> values) {
		if (values.size() == 1 && "close".equalsIgnoreCase(values.get(0).trim())) {
			return values.get(0).trim();
		}
		return values;
	}

	/**
	 * 扩展实例解析:1、值为 CDI bean 名称且该 bean 实现目标类型时复用容器实例;2、值为类名时优先复用 该类型的容器
	 * bean(无则反射实例化);3、均不满足抛出明确异常(避免运行期才暴露配置错误)
	 */
	private static <T> T resolveExtension(Class<T> type, String value, AppContext appContext) {
		String candidate = value.trim();
		try {
			Object namedBean = appContext.getBean(candidate);
			if (namedBean != null) {
				if (type.isInstance(namedBean)) {
					return type.cast(namedBean);
				}
				throw new IllegalArgumentException(StringUtil.fillArgs(
						"the bean named:{} is not an instance of {}, please check the configuration!", candidate,
						type.getName()));
			}
			Class<?> clazz = loadClass(candidate);
			if (!type.isAssignableFrom(clazz)) {
				throw new IllegalArgumentException(
						StringUtil.fillArgs("configured class:{} is not an instance of {}", candidate, type.getName()));
			}
			@SuppressWarnings("unchecked")
			Class<? extends T> extensionType = (Class<? extends T>) clazz.asSubclass(type);
			T bean = appContext.getBean(extensionType);
			if (bean != null) {
				return bean;
			}
			java.lang.reflect.Constructor<? extends T> constructor = extensionType.getDeclaredConstructor();
			constructor.setAccessible(true);
			return constructor.newInstance();
		} catch (RuntimeException e) {
			throw e;
		} catch (Exception e) {
			throw new IllegalArgumentException(
					"failed to resolve extension instance: " + candidate + " (expected type: " + type.getName() + ")",
					e);
		}
	}

	private static Class<?> loadClass(String className) {
		return loadClass(className, true);
	}

	private static Class<?> loadClass(String className, boolean initialize) {
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		if (loader == null) {
			loader = SqlToyContextProducer.class.getClassLoader();
		}
		try {
			return Class.forName(className, initialize, loader);
		} catch (ClassNotFoundException e) {
			throw new IllegalArgumentException("the configured class:" + className
					+ " does not exist, possible reasons: 1.you copied the configuration from another project "
					+ "without copying the class; 2.please comment out this property if the feature is not needed!", e);
		}
	}

	private static boolean isPresent(String className) {
		try {
			// 仅做类加载判定,不触发静态初始化
			loadClass(className, false);
			return true;
		} catch (RuntimeException e) {
			return false;
		}
	}
}
