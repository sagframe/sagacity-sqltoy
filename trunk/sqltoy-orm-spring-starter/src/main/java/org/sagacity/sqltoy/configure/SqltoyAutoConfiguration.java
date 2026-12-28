package org.sagacity.sqltoy.configure;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;

import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.SqlScriptLoader;
import org.sagacity.sqltoy.config.model.ElasticEndpoint;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.SqlToyDao;
import org.sagacity.sqltoy.dao.SqlToyLazyDao;
import org.sagacity.sqltoy.dao.impl.LightDaoImpl;
import org.sagacity.sqltoy.dao.impl.SqlToyDaoImpl;
import org.sagacity.sqltoy.dao.impl.SqlToyLazyDaoImpl;
import org.sagacity.sqltoy.integration.ConnectionFactory;
import org.sagacity.sqltoy.integration.impl.SpringAppContext;
import org.sagacity.sqltoy.integration.impl.SpringConnectionFactory;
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
import org.sagacity.sqltoy.service.SqlToyCRUDService;
import org.sagacity.sqltoy.service.impl.SqlToyCRUDServiceImpl;
import org.sagacity.sqltoy.translate.DynamicCacheFetch;
import org.sagacity.sqltoy.translate.cache.DynamicFecthCacheManager;
import org.sagacity.sqltoy.translate.cache.TranslateCacheManager;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.ResourcePatternResolver;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import com.alibaba.ttl.threadpool.TtlExecutors;

/**
 * @author wolf
 * @version v1.0,Date:2018-12-26
 * @description sqltoy 自动配置类
 * @modify Date:2020-02-20 完善配置支持es等,实现完整功能
 * @modify Date:2024-08-10 修复项目文件路径存在空格等特殊符号场景下无法加载sql.xml文件的问题
 */
@AutoConfiguration
@EnableConfigurationProperties(SqlToyContextProperties.class)
public class SqltoyAutoConfiguration {
	private static final Logger logger = LoggerFactory.getLogger(SqltoyAutoConfiguration.class);

	@Autowired
	private ApplicationContext applicationContext;

	@Autowired
	private ResourcePatternResolver resourcePatternResolver;

	// 增加一个辅助校验,避免不少新用户将spring.sqltoy开头写成sqltoy.开头
	@Value("${sqltoy.sqlResourcesDir:}")
	private String sqlResourcesDir;

	/**
	 * 当配置不存在或不为none的时候实例化
	 *
	 * @return
	 */
	@ConditionalOnExpression("#{''.equals(environment.getProperty('spring.sqltoy.taskExecutor.targetPoolName', ''))}")
	@Bean(name = "sqltoyOrmTaskExecutor", destroyMethod = "shutdown", initMethod = "initialize")
	public ThreadPoolTaskExecutor sqltoyOrmTaskExecutor(@Autowired SqlToyContextProperties properties) {
		SqlToyContextTaskPoolProperties taskPoolProperties = properties.getTaskExecutor();
		ThreadPoolTaskExecutor pool = new ThreadPoolTaskExecutor();
		pool.setThreadNamePrefix(taskPoolProperties.getThreadNamePrefix());
		// 线程池维护线程的最少数量
		pool.setCorePoolSize(taskPoolProperties.getCorePoolSize());
		// 线程池维护线程的最大数量
		pool.setMaxPoolSize(taskPoolProperties.getMaxPoolSize());
		// 线程池所使用的缓冲队列
		pool.setQueueCapacity(taskPoolProperties.getQueueCapacity());
		// 线程池维护线程所允许的空闲时间
		pool.setKeepAliveSeconds(taskPoolProperties.getKeepAliveSeconds());
		// 决定使用ThreadPool的shutdown()还是shutdownNow()方法来关闭，默认true(不中断执行中任务)
		pool.setWaitForTasksToCompleteOnShutdown(taskPoolProperties.getWaitForTasksToCompleteOnShutdown());
		// pool.setContinueScheduledExecutionAfterException();
		pool.setAwaitTerminationSeconds(taskPoolProperties.getAwaitTerminationSeconds());
		// 如果添加到线程池失败，那么主线程会自己去执行该任务，不会等待线程池中的线程去执行。
		pool.setRejectedExecutionHandler(taskPoolProperties.getRejectedExecutionHandler());
		return pool;
	}

	@ConditionalOnExpression("#{''.equals(environment.getProperty('spring.sqltoy.taskExecutor.targetPoolName', ''))}")
	@Bean(name = "ttlSqltoyOrmTaskExecutor")
	public Executor ttlSqltoyOrmTaskExecutor(@Qualifier("sqltoyOrmTaskExecutor") ThreadPoolTaskExecutor taskExecutor) {
		return TtlExecutors.getTtlExecutor(taskExecutor);
	}

	// 构建sqltoy上下文,并指定初始化方法和销毁方法
	@Bean(name = "sqlToyContext", initMethod = "initialize", destroyMethod = "destroy")
	@ConditionalOnMissingBean
	public SqlToyContext sqlToyContext(
			@Value("${spring.sqltoy.taskExecutor.targetPoolName:ttlSqltoyOrmTaskExecutor}") String taskExecutorName,
			@Autowired SqlToyContextProperties properties) throws Exception {
		// 用辅助配置来校验是否配置错误
		if (StringUtil.isBlank(properties.getSqlResourcesDir()) && StringUtil.isNotBlank(sqlResourcesDir)) {
			throw new IllegalArgumentException(
					"please check the sqltoy config, the prefix must be spring.sqltoy instead of sqltoy!\ncorrect example: spring.sqltoy.sqlResourcesDir=classpath:com/sagframe/modules");
		}
		SqlToyContext sqlToyContext = new SqlToyContext();

		// --------5.2 变化的地方----------------------------------
		// 注意appContext注入非常关键(必须设置)
		SpringAppContext appContext = new SpringAppContext(applicationContext);
		sqlToyContext.setAppContext(appContext);

		// 设置默认spring的connectFactory
		sqlToyContext.setConnectionFactory(new SpringConnectionFactory());

		// 分布式id产生器实现类(不设置也会自动默认)
		sqlToyContext.setDistributeIdGeneratorClass("org.sagacity.sqltoy.integration.impl.SpringRedisIdGenerator");
		if (properties.getJsonProvider() != null) {
			sqlToyContext.setJsonProvider(properties.getJsonProvider());
		}

		// 针对Caffeine缓存指定实现类型(不设置也会自动默认)
		sqlToyContext
				.setTranslateCaffeineManagerClass("org.sagacity.sqltoy.translate.cache.impl.TranslateCaffeineManager");
		// 注入spring的默认mongoQuery实现类(不设置也会自动默认)
		sqlToyContext.setMongoQueryClass("org.sagacity.sqltoy.integration.impl.SpringMongoQuery");
		// --------end 5.2 -----------------------------------------

		// 当发现有重复sqlId时是否抛出异常，终止程序执行
		sqlToyContext.setBreakWhenSqlRepeat(properties.isBreakWhenSqlRepeat());
		// sqlId方言变体查找优先按连接探测的真实方言(如OB按mysql方言配置而真实库为oceanbase)
		sqlToyContext.setRealDialectFirst(properties.isRealDialectFirst());
		// 是否自动创建或更新表
		sqlToyContext.setAutoDDL(properties.getAutoDDL());
		sqlToyContext.setDdlLowerOrUpper(properties.getDdlLowerOrUpper());
		// 是否忽略实体上配置的schema(切库部署统一依赖连接默认schema)
		sqlToyContext.setIgnoreEntitySchema(properties.getIgnoreEntitySchema());
		// 翻译缓存拉取失败策略(fail-fast默认/warn)
		if (StringUtil.isNotBlank(properties.getTranslateFetchFailPolicy())) {
			sqlToyContext.setTranslateFetchFailPolicy(properties.getTranslateFetchFailPolicy());
		}
		// 开放设置默认单页记录数量
		sqlToyContext.setDefaultPageSize(properties.getDefaultPageSize());
		sqlToyContext.setDefaultPageOffset(properties.isDefaultPageOffset());
		// 设置方言映射，如OSCAR==>oracle
		sqlToyContext.setDialectMap(properties.getDialectMap());
		sqlToyContext.setLocalDateTimeFormat(properties.getLocalDateTimeFormat());
		sqlToyContext.setLocalTimeFormat(properties.getLocalTimeFormat());
		sqlToyContext.setDistributeIdCacheExpireDays(properties.getDistributeIdCacheExpireDays());
		// 分布式id计数key的统一命名空间(多应用/多库共用redis时隔离同名表计数器)
		sqlToyContext.setDistributeIdKeyNamespace(properties.getDistributeIdKeyNamespace());
		sqlToyContext.setBackslashEscaping(properties.getBackslashEscaping());
		// 默认区域设置,影响日期、数字格式化解析(为null则使用JVM默认区域)
		sqlToyContext.setDefaultLocale(properties.getDefaultLocale());
		// map 类型结果label是否自动转驼峰处理
		if (properties.getHumpMapResultTypeLabel() != null) {
			sqlToyContext.setHumpMapResultTypeLabel(properties.getHumpMapResultTypeLabel());
		}
		// 2025-5-15 增加sql注入表达式
		sqlToyContext.setSqlInjectionRegexes(properties.getSqlInjectionRegexes());
		// sql 文件资源路径
		List<String> resList = new ArrayList<String>();
		String sqlResourcesDir = properties.getSqlResourcesDir();
		String charset = StringUtil.ifBlank(properties.getEncoding(), "UTF-8");
		if (sqlResourcesDir != null && sqlResourcesDir.length() > 0) {
			sqlToyContext.setSqlResourcesDir(sqlResourcesDir);
			// update 2025-1-22 只在原生场景下生效sql文件以Resource形式加载(原因:非原生场景下支持文件更新检测重新加载)
			// 当aot模式下需要调整配置文件到具体的每个文件
			if (System.getProperty("org.graalvm.nativeimage.imagecode") != null) {
				// 优先用 AOT 构建期烤好的具体资源清单:native 运行期 Spring resolver 对 GraalVM 的
				// resource: URL 形态敏感(CE 25.0.5.1 的 resource:/N!/path 会漏掉依赖 jar 中的资源),
				// 构建期在 JVM 上枚举不受影响。清单缺失时回落运行期扫描
				List<String> baked = readNativeResourceList(SqlToyContextProperties.NATIVE_SQL_RESOURCES_RESOURCE);
				if (!baked.isEmpty()) {
					resList.addAll(baked);
				} else {
					Set<String> sqlDirSet = this.strSplitTrim(sqlResourcesDir);
					for (String dir : sqlDirSet) {
						SqlScriptLoader.checkSqlResourcesDir(dir);
						this.scanResources(resList, dir, "*.sql.xml", charset);
					}
				}
				// 设置dir已经转为resourceList标记
				SqlScriptLoader.setResourcesDirToList(true);
			}
		}
		if (properties.getSqlResources() != null && properties.getSqlResources().length > 0) {
			for (String prop : properties.getSqlResources()) {
				resList.add(prop);
			}
		}
		sqlToyContext.setSqlResources(resList);
		// sql文件解析的编码格式,默认utf-8
		if (properties.getEncoding() != null) {
			sqlToyContext.setEncoding(properties.getEncoding());
		}

		// sqltoy 已经无需指定扫描pojo类,已经改为用的时候动态加载
		// pojo 扫描路径,意义不存在
		if (properties.getPackagesToScan() != null) {
			sqlToyContext.setPackagesToScan(properties.getPackagesToScan());
		}

		// 特定pojo类加载
		String[] annotatedClasses = properties.getAnnotatedClasses();
		// native 运行期类路径扫描失效:合并 AOT 构建期发现的实体类名(按名 Class.forName 加载,反射已登记),
		// 与 Quarkus 扩展构建期实体清单桥接同口径
		if (System.getProperty("org.graalvm.nativeimage.imagecode") != null) {
			annotatedClasses = mergeNativeEntityClasses(annotatedClasses);
		}
		if (annotatedClasses != null && annotatedClasses.length > 0) {
			sqlToyContext.setAnnotatedClasses(annotatedClasses);
		}

		// 批量操作时(saveAll、updateAll)，每批次数量,默认200
		if (properties.getBatchSize() != null) {
			sqlToyContext.setBatchSize(properties.getBatchSize());
		}
		// 默认数据库fetchSize
		if (properties.getFetchSize() > 0) {
			sqlToyContext.setFetchSize(properties.getFetchSize());
		}
		// 分页查询单页最大记录数量(默认50000)
		if (properties.getPageFetchSizeLimit() != null) {
			sqlToyContext.setPageFetchSizeLimit(properties.getPageFetchSizeLimit());
		}

		// sql 检测间隔时长(单位秒)
		if (properties.getScriptCheckIntervalSeconds() != null) {
			sqlToyContext.setScriptCheckIntervalSeconds(properties.getScriptCheckIntervalSeconds());
		}

		// 缓存、sql文件在初始化后延时多少秒开始检测
		if (properties.getDelayCheckSeconds() != null) {
			sqlToyContext.setDelayCheckSeconds(properties.getDelayCheckSeconds());
		}

		// 是否debug模式
		if (properties.getDebug() != null) {
			sqlToyContext.setDebug(properties.getDebug());
		}

		// sql执行超过多长时间则打印提醒(默认30秒)
		if (properties.getPrintSqlTimeoutMillis() != null) {
			sqlToyContext.setPrintSqlTimeoutMillis(properties.getPrintSqlTimeoutMillis());
		}

		// sql函数转换器
		if (properties.getFunctionConverts() != null) {
			sqlToyContext.setFunctionConverts(properties.getFunctionConverts());
		}

		// 缓存翻译配置
		if (properties.getTranslateConfig() != null) {
			List<String> translateConfigResourceList = new CopyOnWriteArrayList<>();
			// native 下同样优先用构建期清单,理由与 sql 资源一致
			List<String> bakedTranslate = System.getProperty("org.graalvm.nativeimage.imagecode") != null
					? readNativeResourceList(SqlToyContextProperties.NATIVE_TRANSLATE_RESOURCES_RESOURCE)
					: List.of();
			if (!bakedTranslate.isEmpty()) {
				translateConfigResourceList.addAll(bakedTranslate);
			} else {
				Set<String> translateConfigDirSet = this.strSplitTrim(properties.getTranslateConfig());
				for (String dir : translateConfigDirSet) {
					if (dir.endsWith(".xml")) {
						translateConfigResourceList.add(dir);
					} else {
						this.scanResources(translateConfigResourceList, dir, "*.xml", charset);
					}
				}
			}
			sqlToyContext.setTranslateConfig(translateConfigResourceList.stream().collect(Collectors.joining(",")));
		}

		// 数据库保留字
		if (properties.getReservedWords() != null) {
			sqlToyContext.setReservedWords(properties.getReservedWords());
		}

		// 指定需要进行产品化跨数据库查询验证的数据库
		if (properties.getRedoDataSources() != null) {
			sqlToyContext.setRedoDataSources(properties.getRedoDataSources());
		}
		// 数据库方言
		sqlToyContext.setDialect(properties.getDialect());
		// sqltoy内置参数默认值修改
		sqlToyContext.setDialectConfig(properties.getDialectConfig());

		// update 2021-01-18 设置缓存类别,默认ehcache
		sqlToyContext.setCacheType(properties.getCacheType());
		sqlToyContext.setExecuteSqlBlankToNull(properties.isExecuteSqlBlankToNull());
		// 是否拆分merge into 为updateAll 和 saveAllIgnoreExist 两步操作(1、seata分布式事务不支持merge)
		sqlToyContext.setSplitMergeInto(properties.isSplitMergeInto());
		// getMetaData().getColumnLabel(i) 结果做大小写处理策略
		if (null != properties.getColumnLabelUpperOrLower()) {
			sqlToyContext.setColumnLabelUpperOrLower(properties.getColumnLabelUpperOrLower().toLowerCase(Locale.ROOT));
		}
		sqlToyContext.setSecurePrivateKey(properties.getSecurePrivateKey());
		sqlToyContext.setSecurePublicKey(properties.getSecurePublicKey());
		// 修改多少条记录做特别提示
		sqlToyContext.setUpdateTipCount(properties.getUpdateTipCount());
		if (properties.getOverPageToFirst() != null) {
			sqlToyContext.setOverPageToFirst(properties.getOverPageToFirst());
		}
		// 单记录保存采用identity、sequence主键策略，并返回主键值时，字段名称大小写处理(lower/upper)
		if (properties.getDialectReturnPrimaryColumnCase() != null) {
			sqlToyContext.setDialectReturnPrimaryColumnCase(
					new IgnoreKeyCaseMap<>(properties.getDialectReturnPrimaryColumnCase()));
		}
		// 设置全局默认的statementTimeout
		if (properties.getDefaultStatementTimeout() != null) {
			sqlToyContext.setDefaultStatementTimeout(properties.getDefaultStatementTimeout());
		}
		// 设置公共统一属性的处理器
		String unifyHandler = properties.getUnifyFieldsHandler();
		if (StringUtil.isNotBlank(unifyHandler)) {
			try {
				IUnifyFieldsHandler handler = null;
				// 类
				if (unifyHandler.contains(".")) {
					handler = (IUnifyFieldsHandler) Class.forName(unifyHandler).getDeclaredConstructor().newInstance();
				} // spring bean名称(getBean不会返回null,bean不存在会直接抛异常)
				else if (appContext.containsBean(unifyHandler)) {
					handler = (IUnifyFieldsHandler) appContext.getBean(unifyHandler);
				}
				if (handler != null) {
					sqlToyContext.setUnifyFieldsHandler(handler);
				}
			} catch (ClassNotFoundException cne) {
				logger.error(
						"the class of spring.sqltoy.unifyFieldsHandler={} does not exist, possible reasons: "
								+ "1.you copied the configuration from another project without copying the class; "
								+ "2.please comment out this property if the feature is not needed!",
						unifyHandler, cne);
				throw cne;
			}
		}

		// 设置elastic连接
		Elastic es = properties.getElastic();
		if (es != null && es.getEndpoints() != null && !es.getEndpoints().isEmpty()) {
			sqlToyContext.setDefaultElastic(es.getDefaultId());
			List<ElasticEndpoint> endpoints = new ArrayList<ElasticEndpoint>();
			for (ElasticConfig esconfig : es.getEndpoints()) {
				ElasticEndpoint ep = new ElasticEndpoint(esconfig.getUrl(), esconfig.getSqlPath());
				ep.setId(esconfig.getId());
				if (esconfig.getCharset() != null) {
					ep.setCharset(esconfig.getCharset());
				}
				if (esconfig.getRequestTimeout() != null) {
					ep.setRequestTimeout(esconfig.getRequestTimeout());
				}
				if (esconfig.getConnectTimeout() != null) {
					ep.setConnectTimeout(esconfig.getConnectTimeout());
				}
				if (esconfig.getSocketTimeout() != null) {
					ep.setSocketTimeout(esconfig.getSocketTimeout());
				}
				ep.setAuthCaching(esconfig.isAuthCaching());
				ep.setUsername(esconfig.getUsername());
				ep.setPassword(esconfig.getPassword());
				ep.setKeyStore(esconfig.getKeyStore());
				ep.setKeyStorePass(esconfig.getKeyStorePass());
				ep.setKeyStoreSelfSign(esconfig.isKeyStoreSelfSign());
				ep.setKeyStoreType(esconfig.getKeyStoreType());
				endpoints.add(ep);
			}
			// 这里已经完成了当没有设置默认节点时将第一个节点作为默认节点
			sqlToyContext.setElasticEndpoints(endpoints);
		}
		// 设置默认数据库
		if (properties.getDefaultDataSource() != null) {
			sqlToyContext.setDefaultDataSourceName(properties.getDefaultDataSource());
		}

		// 自定义缓存实现管理器
		String translateCacheManager = properties.getTranslateCacheManager();
		if (StringUtil.isNotBlank(translateCacheManager)) {
			// 缓存管理器的bean名称
			if (appContext.containsBean(translateCacheManager)) {
				sqlToyContext
						.setTranslateCacheManager((TranslateCacheManager) appContext.getBean(translateCacheManager));
			} // 包名和类名称
			else if (translateCacheManager.contains(".")) {
				sqlToyContext.setTranslateCacheManager((TranslateCacheManager) Class.forName(translateCacheManager)
						.getDeclaredConstructor().newInstance());
			}
		}

		// 自定义业务代码调用点
		String firstBizCodeTrace = properties.getFirstBizCodeTrace();
		if (StringUtil.isNotBlank(firstBizCodeTrace)) {
			if (appContext.containsBean(firstBizCodeTrace)) {
				sqlToyContext.setFirstBizCodeTrace((FirstBizCodeTrace) appContext.getBean(firstBizCodeTrace));
			} // 包名和类名称
			else if (firstBizCodeTrace.contains(".")) {
				sqlToyContext.setFirstBizCodeTrace(
						(FirstBizCodeTrace) Class.forName(firstBizCodeTrace).getDeclaredConstructor().newInstance());
			}
		}

		// 自定义typeHandler
		String typeHandler = properties.getTypeHandler();
		if (StringUtil.isNotBlank(typeHandler)) {
			if (appContext.containsBean(typeHandler)) {
				sqlToyContext.setTypeHandler((TypeHandler) appContext.getBean(typeHandler));
			} // 包名和类名称
			else if (typeHandler.contains(".")) {
				sqlToyContext.setTypeHandler(
						(TypeHandler) Class.forName(typeHandler).getDeclaredConstructor().newInstance());
			}
		}

		// 自定义数据源选择器
		String dataSourceSelector = properties.getDataSourceSelector();
		if (StringUtil.isNotBlank(dataSourceSelector)) {
			if (appContext.containsBean(dataSourceSelector)) {
				sqlToyContext.setDataSourceSelector((DataSourceSelector) appContext.getBean(dataSourceSelector));
			} // 包名和类名称
			else if (dataSourceSelector.contains(".")) {
				sqlToyContext.setDataSourceSelector(
						(DataSourceSelector) Class.forName(dataSourceSelector).getDeclaredConstructor().newInstance());
			}
		}

		// 自定义数据库连接获取和释放的接口实现
		String connectionFactory = properties.getConnectionFactory();
		if (StringUtil.isNotBlank(connectionFactory)) {
			if (appContext.containsBean(connectionFactory)) {
				sqlToyContext.setConnectionFactory((ConnectionFactory) appContext.getBean(connectionFactory));
			} // 包名和类名称
			else if (connectionFactory.contains(".")) {
				sqlToyContext.setConnectionFactory(
						(ConnectionFactory) Class.forName(connectionFactory).getDeclaredConstructor().newInstance());
			}
		}

		// 自定义字段安全实现器
		String fieldsSecureProvider = properties.getFieldsSecureProvider();
		if (StringUtil.isNotBlank(fieldsSecureProvider)) {
			if (appContext.containsBean(fieldsSecureProvider)) {
				sqlToyContext.setFieldsSecureProvider((FieldsSecureProvider) appContext.getBean(fieldsSecureProvider));
			} // 包名和类名称
			else if (fieldsSecureProvider.contains(".")) {
				sqlToyContext.setFieldsSecureProvider((FieldsSecureProvider) Class.forName(fieldsSecureProvider)
						.getDeclaredConstructor().newInstance());
			}
		}

		// 自定义字段脱敏处理器
		String desensitizeProvider = properties.getDesensitizeProvider();
		if (StringUtil.isNotBlank(desensitizeProvider)) {
			if (appContext.containsBean(desensitizeProvider)) {
				sqlToyContext.setDesensitizeProvider((DesensitizeProvider) appContext.getBean(desensitizeProvider));
			} // 包名和类名称
			else if (desensitizeProvider.contains(".")) {
				sqlToyContext.setDesensitizeProvider((DesensitizeProvider) Class.forName(desensitizeProvider)
						.getDeclaredConstructor().newInstance());
			}
		}

		// 自定义sql中filter处理器
		String customFilterHandler = properties.getCustomFilterHandler();
		if (StringUtil.isNotBlank(customFilterHandler)) {
			if (appContext.containsBean(customFilterHandler)) {
				sqlToyContext.setCustomFilterHandler((FilterHandler) appContext.getBean(customFilterHandler));
			} // 包名和类名称
			else if (customFilterHandler.contains(".")) {
				sqlToyContext.setCustomFilterHandler(
						(FilterHandler) Class.forName(customFilterHandler).getDeclaredConstructor().newInstance());
			}
		}

		// 自定义sql执行超时处理器
		String overTimeSqlHandler = properties.getOverTimeSqlHandler();
		if (StringUtil.isNotBlank(overTimeSqlHandler)) {
			if (appContext.containsBean(overTimeSqlHandler)) {
				sqlToyContext.setOverTimeSqlHandler((OverTimeSqlHandler) appContext.getBean(overTimeSqlHandler));
			} // 包名和类名称
			else if (overTimeSqlHandler.contains(".")) {
				sqlToyContext.setOverTimeSqlHandler(
						(OverTimeSqlHandler) Class.forName(overTimeSqlHandler).getDeclaredConstructor().newInstance());
			}
		}

		// 自定义pojo创建表结构产生器
		String dialectDDLGenerator = properties.getDialectDDLGenerator();
		if (StringUtil.isNotBlank(dialectDDLGenerator)) {
			if (appContext.containsBean(dialectDDLGenerator)) {
				sqlToyContext.setDialectDDLGenerator((DialectDDLGenerator) appContext.getBean(dialectDDLGenerator));
			} // 包名和类名称
			else if (dialectDDLGenerator.contains(".")) {
				sqlToyContext.setDialectDDLGenerator((DialectDDLGenerator) Class.forName(dialectDDLGenerator)
						.getDeclaredConstructor().newInstance());
			}
		}

		// add 2024-12-29 动态缓存数据获取
		String dynamicCacheFetch = properties.getDynamicCacheFetch();
		if (StringUtil.isNotBlank(dynamicCacheFetch)) {
			if (appContext.containsBean(dynamicCacheFetch)) {
				sqlToyContext.setDynamicCacheFetch((DynamicCacheFetch) appContext.getBean(dynamicCacheFetch));
			} // 包名和类名称
			else if (dynamicCacheFetch.contains(".")) {
				sqlToyContext.setDynamicCacheFetch(
						(DynamicCacheFetch) Class.forName(dynamicCacheFetch).getDeclaredConstructor().newInstance());
			}
		}

		// 动态捕获缓存的缓存管理器
		String dynamicFecthCacheManager = properties.getDynamicFecthCacheManager();
		if (StringUtil.isNotBlank(dynamicFecthCacheManager)) {
			if (appContext.containsBean(dynamicFecthCacheManager)) {
				sqlToyContext.setDynamicFecthCacheManager(
						(DynamicFecthCacheManager) appContext.getBean(dynamicFecthCacheManager));
			} // 包名和类名称
			else if (dynamicFecthCacheManager.contains(".")) {
				sqlToyContext.setDynamicFecthCacheManager((DynamicFecthCacheManager) Class
						.forName(dynamicFecthCacheManager).getDeclaredConstructor().newInstance());
			}
		}
		// ---- sqltoy默认的规则，即:先判断是否包含beanName，然后判断是否是包路径再new 构造
		// 自定义sql拦截处理器
		String[] sqlInterceptors = properties.getSqlInterceptors();
		if (null != sqlInterceptors && sqlInterceptors.length > 0) {
			List<SqlInterceptor> sqlInterceptorList = new ArrayList<SqlInterceptor>();
			for (String interceptor : sqlInterceptors) {
				// 优先检查beanName
				if (appContext.containsBean(interceptor)) {
					sqlInterceptorList.add((SqlInterceptor) appContext.getBean(interceptor));
				} // 包名和类名称
				else if (interceptor.contains(".")) {
					sqlInterceptorList
							.add(((SqlInterceptor) Class.forName(interceptor).getDeclaredConstructor().newInstance()));
				}
			}
			sqlToyContext.setSqlInterceptors(sqlInterceptorList);
		}

		// 自定义sql格式化器
		String sqlFormater = properties.getSqlFormater();
		if (StringUtil.isNotBlank(sqlFormater)) {
			// 提供简化配置
			if (sqlFormater.equalsIgnoreCase("default") || sqlFormater.equalsIgnoreCase("defaultFormater")
					|| sqlFormater.equalsIgnoreCase("defaultSqlFormater")) {
				sqlFormater = "org.sagacity.sqltoy.plugins.formater.impl.DefaultSqlFormater";
			}
			if (appContext.containsBean(sqlFormater)) {
				sqlToyContext.setSqlFormater((SqlFormater) appContext.getBean(sqlFormater));
			} // 包名和类名称
			else if (sqlFormater.contains(".")) {
				sqlToyContext.setSqlFormater(
						(SqlFormater) Class.forName(sqlFormater).getDeclaredConstructor().newInstance());
			}
		}
		// debug sql ANSI 语法高亮
		if (properties.getSqlHighlight() != null) {
			sqlToyContext.setSqlHighlight(properties.getSqlHighlight().booleanValue());
		}
		// 自定义线程池
		if (StringUtil.isNotBlank(taskExecutorName)) {
			sqlToyContext.setTaskExecutorName(taskExecutorName);
		}
		return sqlToyContext;
	}

	/**
	 * 扫描静态文件
	 * 
	 * @param resList
	 * @param dir
	 * @param suffix
	 * @param charset
	 * @throws IOException
	 */
	private void scanResources(List<String> resList, String dir, String suffix, String charset) throws IOException {
		// update 2024-11-9 为后续路径支持匹配模式做铺垫
		// 与 core SqlResourceScanner 同口径:配置成具体文件时原样使用,补目录通配会漏掉该单文件
		// (suffix 带 glob 元字符,取其字面尾缀比对,如 *.sql.xml → .sql.xml)
		String literalSuffix = suffix.replace("*", "").replace("\\", "");
		boolean concreteFile = dir.endsWith(suffix) || dir.toLowerCase(Locale.ROOT).endsWith(literalSuffix);
		if (!concreteFile) {
			if (dir.endsWith("/**/")) {
				dir += suffix;
			} else {
				dir += (dir.endsWith("/") ? "**/" : "/**/") + suffix;
			}
		}
		Resource[] resources = resourcePatternResolver
				.getResources(dir.replaceFirst("classpath:", ResourcePatternResolver.CLASSPATH_ALL_URL_PREFIX));
		// 具体文件且不含通配符时直接用配置名(core SqlResourceScanner 同口径):直取资源的 URL 由
		// URLClassPath 按 URI 规则转义(非 ASCII 为小写 %xx、代理对按 CESU-8 逐码元编码),从 URL 反解
		// 得不到真实 entry 名,而配置名本身就是真实名
		if (concreteFile && dir.indexOf('*') < 0 && dir.indexOf('?') < 0) {
			String name = stripClasspathPrefix(dir);
			for (int i = 0; i < resources.length; i++) {
				resList.add(name);
			}
			return;
		}
		ClassLoader classLoader = resourcePatternResolver.getClassLoader();
		boolean nativeImage = System.getProperty("org.graalvm.nativeimage.imagecode") != null;
		for (Resource resource : resources) {
			// native 下 Spring 返回 FileSystemResource 包 GraalVM 的 NativeImageResourcePath,其
			// toUri()
			// 不对 [ ] { } 等字符转义,getURL()/getURI() 直接抛 URISyntaxException 致上下文创建失败;
			// 改取路径字符串(去前导 '/'),不经 URI。JVM 下仍走 URL 口径,保持既有路径形态
			if (nativeImage && resource instanceof FileSystemResource fileResource) {
				String path = fileResource.getPath();
				while (path.startsWith("/")) {
					path = path.substring(1);
				}
				resList.add(path);
				continue;
			}
			URL url = resource.getURL();
			if ("jar".equals(url.getProtocol())) {
				resList.add(jarEntryName(url.getFile(), classLoader));
			} else {
				resList.add(decodeUriPath(url.getPath()));
			}
		}
	}

	/**
	 * 前缀剥离与 core/AOT 登记同口径:classpath:/classpath*: 大小写不敏感,去前导 '/'
	 */
	public static String stripClasspathPrefix(String dir) {
		String name = dir.trim();
		String lower = name.toLowerCase(Locale.ROOT);
		if (lower.startsWith("classpath*:")) {
			name = name.substring("classpath*:".length());
		} else if (lower.startsWith("classpath:")) {
			name = name.substring("classpath:".length());
		}
		while (name.startsWith("/")) {
			name = name.substring(1);
		}
		return name;
	}

	/**
	 * jar entry 名还原。入参是 URL 的 getFile()(含 query):'?' 被 java.net.URL 当分隔符, getPath()
	 * 会截断 entry 名;按第一个 "!/" 切分(Spring 解析 root 同口径)——entry 名自身可能含 "!/", 而 Boot 胖 jar
	 * 的 nested 形态外层分隔符是 "/!"、内层才是 "!/",取第一个恰好命中内层 entry 边界。
	 * <li>目录匹配走 Spring createRelative,只把 '#' 编成 %23、其余原样;单文件直取走 URLClassPath, 按 URI
	 * 规则转义。两种来源与"文件名本身含字面 %23"会同形,URL 层已丢失该信息,以资源是否存在为准</li>
	 */
	public static String jarEntryName(String file, ClassLoader classLoader) {
		int mark = file.indexOf("!/");
		String entry = (mark > -1) ? file.substring(mark + 2) : file;
		String hashDecoded = entry.replace("%23", "#");
		if (classLoader == null) {
			return hashDecoded;
		}
		if (classLoader.getResource(entry) != null) {
			return entry;
		}
		if (classLoader.getResource(hashDecoded) != null) {
			return hashDecoded;
		}
		int query = entry.indexOf('?');
		String uriDecoded = query < 0 ? decodeUriPath(entry)
				: decodeUriPath(entry.substring(0, query)) + entry.substring(query);
		if (classLoader.getResource(uriDecoded) != null) {
			return uriDecoded;
		}
		return hashDecoded;
	}

	/**
	 * file: 等 URL 的路径由 File.toURI().toURL() 按 URI 规则转义(空格/[]{}^% 等),须整体解码一次; 按固定
	 * %xx 清单替换会漏掉未列出的转义,并把字面 %2520 二次解码成空格。 非法 URI(如 jar 侧原样保留的 '{')按原样返回,此时原文即真实名
	 */
	private static String decodeUriPath(String path) {
		try {
			return new URI(path).getPath();
		} catch (URISyntaxException e) {
			return path;
		}
	}

	/**
	 * 路径切分且去空格去重
	 *
	 * @param str
	 * @return
	 */
	private Set<String> strSplitTrim(String str) {
		String[] strs = str.replaceAll("\\；", ",").replaceAll("\\，", ",").replaceAll("\\;", ",").split("\\,");
		Set<String> set = new TreeSet<>();
		for (String subStr : strs) {
			set.add(subStr.trim());
		}
		return set;
	}

	/**
	 * native 运行期合并 AOT 构建期发现的实体类名:类路径扫描在 native 镜像内失效,改按清单 Class.forName 加载(反射已由
	 * AOT 登记)。与用户显式配置的 annotatedClasses 合并去重
	 */
	/**
	 * 读取 AOT 构建期烤下的资源名清单(每行一个);资源不存在或读取失败返回空清单,由调用方回落运行期扫描
	 */
	private static List<String> readNativeResourceList(String resource) {
		List<String> names = new ArrayList<>();
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		if (loader == null) {
			loader = SqltoyAutoConfiguration.class.getClassLoader();
		}
		try (InputStream in = loader.getResourceAsStream(resource)) {
			if (in != null) {
				for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
					if (!line.trim().isEmpty()) {
						names.add(line.trim());
					}
				}
			}
		} catch (Exception e) {
			logger.warn("sqltoy: read native resource list [{}] failed, fallback to runtime scanning", resource, e);
		}
		return names;
	}

	private String[] mergeNativeEntityClasses(String[] configured) {
		Set<String> names = new LinkedHashSet<>();
		if (configured != null) {
			names.addAll(Arrays.asList(configured));
		}
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		if (loader == null) {
			loader = SqltoyAutoConfiguration.class.getClassLoader();
		}
		try (InputStream in = loader.getResourceAsStream(SqlToyContextProperties.NATIVE_ENTITY_CLASSES_RESOURCE)) {
			if (in != null) {
				String content = new String(in.readAllBytes(), StandardCharsets.UTF_8);
				for (String line : content.split("\\R")) {
					if (!line.trim().isEmpty()) {
						names.add(line.trim());
					}
				}
			}
		} catch (Exception e) {
			logger.warn("sqltoy: read native entity classes resource failed, entities may be incomplete!", e);
		}
		return names.toArray(new String[0]);
	}

	// update 2026-10-18 (6.0.8) dao/service bean 返回类型改为具体实现类:Spring AOT 按声明类型预判
	// bean 类型,
	// 声明为接口时事务 CGLIB 代理不会在构建期预生成,native 运行期报"CGLIB runtime enhancement not
	// supported";
	// @ConditionalOnMissingBean 显式指定接口类型,保持原有"存在任意该接口实现即退让"的语义不变
	@Bean(name = "sqlToyLazyDao")
	@ConditionalOnMissingBean(SqlToyLazyDao.class)
	public SqlToyLazyDaoImpl sqlToyLazyDao(SqlToyContext sqlToyContext) {
		SqlToyLazyDaoImpl lazyDao = new SqlToyLazyDaoImpl();
		lazyDao.setSqlToyContext(sqlToyContext);
		return lazyDao;
	}

	@Bean(name = "sqlToyDao")
	@ConditionalOnMissingBean(SqlToyDao.class)
	public SqlToyDaoImpl sqlToyDao(SqlToyContext sqlToyContext) {
		SqlToyDaoImpl sqlToyDao = new SqlToyDaoImpl();
		sqlToyDao.setSqlToyContext(sqlToyContext);
		return sqlToyDao;
	}

	@Bean(name = "lightDao")
	@ConditionalOnMissingBean(LightDao.class)
	public LightDaoImpl lightDao(SqlToyContext sqlToyContext) {
		LightDaoImpl lightDao = new LightDaoImpl();
		lightDao.setSqlToyContext(sqlToyContext);
		return lightDao;
	}

	/**
	 * 5.2 版本要注入sqlToyLazyDao
	 *
	 * @return 返回预定义的通用CRUD service实例
	 */
	@Bean(name = "sqlToyCRUDService")
	@ConditionalOnMissingBean(SqlToyCRUDService.class)
	public SqlToyCRUDServiceImpl sqlToyCRUDService(LightDao lightDao) {
		SqlToyCRUDServiceImpl sqlToyCRUDService = new SqlToyCRUDServiceImpl();
		sqlToyCRUDService.setLightDao(lightDao);
		return sqlToyCRUDService;
	}
}
