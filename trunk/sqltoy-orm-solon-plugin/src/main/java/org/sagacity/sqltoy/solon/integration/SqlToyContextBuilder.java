package org.sagacity.sqltoy.solon.integration;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.noear.solon.core.util.ClassUtil;
import org.noear.solon.core.util.ResourceUtil;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.SqlScriptLoader;
import org.sagacity.sqltoy.config.model.ElasticEndpoint;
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
import org.sagacity.sqltoy.solon.configure.Elastic;
import org.sagacity.sqltoy.solon.configure.ElasticConfig;
import org.sagacity.sqltoy.solon.configure.SqlToyContextProperties;
import org.sagacity.sqltoy.solon.configure.SqlToyContextTaskPoolProperties;
import org.sagacity.sqltoy.translate.DynamicCacheFetch;
import org.sagacity.sqltoy.translate.TranslateManager;
import org.sagacity.sqltoy.translate.cache.DynamicFecthCacheManager;
import org.sagacity.sqltoy.translate.cache.TranslateCacheManager;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * SqlToyContext 构建器（用于拆分 XPluginImp 类）
 *
 * @author 夜の孤城
 * @author noear
 * @since 1.8
 */
public class SqlToyContextBuilder {
	private static final Logger logger = LoggerFactory.getLogger(SqlToyContextBuilder.class);

	SqlToyContextProperties properties;
	AppContext appContext;

	public SqlToyContextBuilder(SqlToyContextProperties properties, AppContext appContext) {
		this.properties = properties;
		this.appContext = appContext;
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
	private String[] mergeNativeEntityClasses(String[] configured) {
		Set<String> names = new LinkedHashSet<>();
		if (configured != null) {
			names.addAll(Arrays.asList(configured));
		}
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		if (loader == null) {
			loader = SqlToyContextBuilder.class.getClassLoader();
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

	/**
	 * 扫描静态文件
	 * 
	 * @param resList
	 * @param dir
	 * @param suffix
	 * @throws IOException
	 */
	private void scanResources(List<String> resList, String dir, String suffix) throws IOException {
		// 为今后路径直接支持**/*.sql.xml 模式做准备
		// 与 core SqlResourceScanner 同口径:配置成具体文件时原样使用,补目录通配会漏掉该单文件
		// (suffix 是正则形态,取其字面尾缀比对,如 **\.sql\.xml → .sql.xml)
		String literalSuffix = suffix.replace("*", "").replace("\\", "");
		if (!dir.endsWith(suffix) && !dir.toLowerCase(Locale.ROOT).endsWith(literalSuffix)) {
			if (dir.endsWith("/**/")) {
				dir += suffix;
			} else {
				dir += (dir.endsWith("/") ? "**/" : "/**/") + suffix;
			}
		}
		Collection<String> subSqlResourceList = ResourceUtil.scanResources(dir);
		for (String subSqlResource : subSqlResourceList) {
			resList.add(subSqlResource.replaceFirst("resource:/", ""));
		}
	}

	public SqlToyContext build() throws Exception {
		if (StringUtil.isBlank(properties.getSqlResourcesDir())) {
			properties.setSqlResourcesDir("classpath:sqltoy");
		}
		// 当aot模式下需要调整配置文件到具体的每个文件
		if (System.getProperty("org.graalvm.nativeimage.imagecode") != null) {
			// 1、sql文件配置重置
			String sqlResourcesDir = properties.getSqlResourcesDir();
			// 1.1、置空目录设置
			// properties.setSqlResourcesDir(null);
			// 1.2、遍历其具体的文件
			Set<String> sqlDirSet = this.strSplitTrim(sqlResourcesDir);
			List<String> sqlResourceList = new CopyOnWriteArrayList<>();
			for (String dir : sqlDirSet) {
				SqlScriptLoader.checkSqlResourcesDir(dir);
				this.scanResources(sqlResourceList, dir, "**\\.sql\\.xml");
			}
			// 设置resourcesDir转换为了resourceList,不再做路径加载
			SqlScriptLoader.setResourcesDirToList(true);
			// 1.3、合并SqlResources
			if (properties.getSqlResources() != null) {
				for (String sqlResource : properties.getSqlResources()) {
					sqlResourceList.add(sqlResource);
				}
			}
			// 1.4、重设置到sqlResources属性
			properties.setSqlResources(sqlResourceList.toArray(String[]::new));
			// 2、重置翻译文件
			String translateConfig = properties.getTranslateConfig();
			if (translateConfig == null) {
				translateConfig = TranslateManager.defaultTranslateConfig;
			}
			// 2.1、遍历其具体的文件
			Set<String> translateConfigDirSet = this.strSplitTrim(translateConfig);
			List<String> translateConfigResourceList = new CopyOnWriteArrayList<>();
			for (String dir : translateConfigDirSet) {
				if (dir.endsWith(".xml")) {
					translateConfigResourceList.add(dir);
				} else {
					this.scanResources(translateConfigResourceList, dir, "**\\.xml");
				}
			}
			// 2.2、重新设置值
			properties.setTranslateConfig(translateConfigResourceList.stream().collect(Collectors.joining(",")));
		}
		SqlToyContext sqlToyContext = new SqlToyContext();

		// --------5.2 变化的地方----------------------------------
		// 注意appContext注入非常关键

		sqlToyContext.setAppContext(appContext);

		// 设置默认spring的connectFactory
		sqlToyContext.setConnectionFactory(new SolonConnectionFactory());

		// 分布式id产生器实现类
		// sqlToyContext.setDistributeIdGeneratorClass("org.sagacity.sqltoy.integration.impl.SpringRedisIdGenerator");
		sqlToyContext.setDistributeIdGeneratorClass("org.sagacity.sqltoy.solon.integration.SolonRedisIdGenerator");

		// 针对Caffeine缓存指定实现类型
		// sqlToyContext.setTranslateCaffeineManagerClass("org.sagacity.sqltoy.translate.cache.impl.TranslateCaffeineManager");
		// caffeine 缓存转由solon
		// cache代理(核心默认的TranslateCaffeineManager在spring模块中,solon环境不存在)
		sqlToyContext.setTranslateCaffeineManagerClass(
				"org.sagacity.sqltoy.solon.translate.cache.impl.SolonTranslateCacheManager");
		// 注入spring的默认mongoQuery实现类
		// sqlToyContext.setMongoQueryClass("org.sagacity.sqltoy.integration.impl.SpringMongoQuery");
		sqlToyContext.setMongoQueryClass("org.sagacity.sqltoy.solon.integration.SolonMongoQuery");
		// --------end 5.2 -----------------------------------------

		// 当发现有重复sqlId时是否抛出异常，终止程序执行
		sqlToyContext.setBreakWhenSqlRepeat(properties.isBreakWhenSqlRepeat());
		// sqlId方言变体查找优先按连接探测的真实方言(如OB按mysql方言配置而真实库为oceanbase)
		sqlToyContext.setRealDialectFirst(properties.isRealDialectFirst());
		// 设置autoDDL属性
		sqlToyContext.setAutoDDL(properties.getAutoDDL());
		sqlToyContext.setDdlLowerOrUpper(properties.getDdlLowerOrUpper());
		// 是否忽略实体上配置的schema(切库部署统一依赖连接默认schema)
		sqlToyContext.setIgnoreEntitySchema(properties.getIgnoreEntitySchema());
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
		// JSON处理实现类(不配置则按classpath自动探测:fastjson2 -> jackson3 -> jackson2),
		// 对齐spring.sqltoy.jsonProvider,修复solon侧此前无此配置入口的遗漏
		if (properties.getJsonProvider() != null) {
			sqlToyContext.setJsonProvider(properties.getJsonProvider());
		}
		// map 类型结果label是否自动转驼峰处理
		if (properties.getHumpMapResultTypeLabel() != null) {
			sqlToyContext.setHumpMapResultTypeLabel(properties.getHumpMapResultTypeLabel());
		}
		// 2025-5-15 增加sql注入表达式
		sqlToyContext.setSqlInjectionRegexes(properties.getSqlInjectionRegexes());
		// sql 文件资源路径
		sqlToyContext.setSqlResourcesDir(properties.getSqlResourcesDir());
		if (properties.getSqlResources() != null && properties.getSqlResources().length > 0) {
			List<String> resList = new ArrayList<String>();
			for (String prop : properties.getSqlResources()) {
				resList.add(prop);
			}
			sqlToyContext.setSqlResources(resList);
		}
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
		// native 运行期类路径扫描失效:合并 AOT 构建期发现的实体类名(按名 Class.forName 加载,反射已登记)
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
			sqlToyContext.setTranslateConfig(properties.getTranslateConfig());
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
					handler = ClassUtil.newInstance(Class.forName(unifyHandler));
				} // spring bean名称
				else if (appContext.containsBean(unifyHandler)) {
					handler = (IUnifyFieldsHandler) appContext.getBean(unifyHandler);
					if (handler == null) {
						throw new ClassNotFoundException(
								"no bean is defined in the project for unifyFieldsHandler [" + unifyHandler + "]!");
					}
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
				sqlToyContext.setTranslateCacheManager(ClassUtil.tryInstance(translateCacheManager));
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
				sqlToyContext.setTypeHandler(ClassUtil.tryInstance(typeHandler));
			}
		}

		// 自定义数据源选择器
		String dataSourceSelector = properties.getDataSourceSelector();
		if (StringUtil.isNotBlank(dataSourceSelector)) {
			if (appContext.containsBean(dataSourceSelector)) {
				sqlToyContext.setDataSourceSelector((DataSourceSelector) appContext.getBean(dataSourceSelector));
			} // 包名和类名称
			else if (dataSourceSelector.contains(".")) {
				sqlToyContext.setDataSourceSelector(ClassUtil.tryInstance(dataSourceSelector));
			}
		}

		// 自定义数据库连接获取和释放的接口实现
		String connectionFactory = properties.getConnectionFactory();
		if (StringUtil.isNotBlank(connectionFactory)) {
			if (appContext.containsBean(connectionFactory)) {
				sqlToyContext.setConnectionFactory((ConnectionFactory) appContext.getBean(connectionFactory));
			} // 包名和类名称
			else if (connectionFactory.contains(".")) {
				sqlToyContext.setConnectionFactory(ClassUtil.tryInstance(connectionFactory));
			}
		}

		// 自定义字段安全实现器
		String fieldsSecureProvider = properties.getFieldsSecureProvider();
		if (StringUtil.isNotBlank(fieldsSecureProvider)) {
			if (appContext.containsBean(fieldsSecureProvider)) {
				sqlToyContext.setFieldsSecureProvider((FieldsSecureProvider) appContext.getBean(fieldsSecureProvider));
			} // 包名和类名称
			else if (fieldsSecureProvider.contains(".")) {
				sqlToyContext.setFieldsSecureProvider(ClassUtil.tryInstance(fieldsSecureProvider));
			}
		}

		// 自定义字段脱敏处理器
		String desensitizeProvider = properties.getDesensitizeProvider();
		if (StringUtil.isNotBlank(desensitizeProvider)) {
			if (appContext.containsBean(desensitizeProvider)) {
				sqlToyContext.setDesensitizeProvider((DesensitizeProvider) appContext.getBean(desensitizeProvider));
			} // 包名和类名称
			else if (desensitizeProvider.contains(".")) {
				sqlToyContext.setDesensitizeProvider(ClassUtil.tryInstance(desensitizeProvider));
			}
		}

		// 自定义sql中filter处理器
		String customFilterHandler = properties.getCustomFilterHandler();
		if (StringUtil.isNotBlank(customFilterHandler)) {
			if (appContext.containsBean(customFilterHandler)) {
				sqlToyContext.setCustomFilterHandler((FilterHandler) appContext.getBean(customFilterHandler));
			} // 包名和类名称
			else if (customFilterHandler.contains(".")) {
				sqlToyContext.setCustomFilterHandler(ClassUtil.tryInstance(customFilterHandler));
			}
		}

		// 自定义sql执行超时处理器
		String overTimeSqlHandler = properties.getOverTimeSqlHandler();
		if (StringUtil.isNotBlank(overTimeSqlHandler)) {
			if (appContext.containsBean(overTimeSqlHandler)) {
				sqlToyContext.setOverTimeSqlHandler((OverTimeSqlHandler) appContext.getBean(overTimeSqlHandler));
			} // 包名和类名称
			else if (overTimeSqlHandler.contains(".")) {
				sqlToyContext.setOverTimeSqlHandler(ClassUtil.tryInstance(overTimeSqlHandler));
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
		// 自定义sql拦截处理器
		String[] sqlInterceptors = properties.getSqlInterceptors();
		if (null != sqlInterceptors && sqlInterceptors.length > 0) {
			List<SqlInterceptor> sqlInterceptorList = new ArrayList<SqlInterceptor>();
			for (String interceptor : sqlInterceptors) {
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
			sqlToyContext.setSqlHighlight(properties.getSqlHighlight());
		}

		// 自定义线程池:targetPoolName指向容器内已有线程池bean时交由appContext按名称解析(core的getTaskExecutor);
		// 未配置/空时按taskExecutor参数构建默认线程池(对齐spring starter未配置时建池的行为,修复此前仅
		// targetPoolName生效、threadNamePrefix/corePoolSize等其余参数配置无效的缺陷);显式none时不建池、
		// 回落core的commonPool(与spring
		// starter显式none不建池的语义一致);插件stop时经SolonTaskExecutor类型识别统一关闭
		SqlToyContextTaskPoolProperties taskPoolProperties = properties.getTaskExecutor();
		if (taskPoolProperties != null) {
			String taskExecutorName = taskPoolProperties.getTargetPoolName();
			if (StringUtil.isNotBlank(taskExecutorName) && !"none".equalsIgnoreCase(taskExecutorName)) {
				sqlToyContext.setTaskExecutorName(taskExecutorName);
			} else if (StringUtil.isBlank(taskExecutorName)) {
				sqlToyContext.setTaskExecutor(buildTaskExecutor(taskPoolProperties));
			}
		}

		return sqlToyContext;
	}

	/**
	 * 按taskExecutor配置参数构建默认线程池,参数语义与spring starter的ThreadPoolTaskExecutor一一对应;
	 * 各参数做null/非法值防御,异常配置回退属性类默认值
	 *
	 * @param poolProperties 线程池配置参数
	 * @return 插件自建的线程池(经SolonTaskExecutor包装,含TTL上下文传播与关闭语义)
	 */
	private static SolonTaskExecutor buildTaskExecutor(SqlToyContextTaskPoolProperties poolProperties) {
		int cpus = Runtime.getRuntime().availableProcessors();
		int corePoolSize = (poolProperties.getCorePoolSize() != null && poolProperties.getCorePoolSize() > 0)
				? poolProperties.getCorePoolSize()
				: cpus / 2 + 1;
		int maxPoolSize = (poolProperties.getMaxPoolSize() != null && poolProperties.getMaxPoolSize() >= corePoolSize)
				? poolProperties.getMaxPoolSize()
				: cpus * 3;
		int keepAliveSeconds = (poolProperties.getKeepAliveSeconds() != null
				&& poolProperties.getKeepAliveSeconds() >= 0) ? poolProperties.getKeepAliveSeconds() : 60;
		int queueCapacity = (poolProperties.getQueueCapacity() != null && poolProperties.getQueueCapacity() >= 0)
				? poolProperties.getQueueCapacity()
				: 200;
		String threadNamePrefix = StringUtil.isNotBlank(poolProperties.getThreadNamePrefix())
				? poolProperties.getThreadNamePrefix()
				: "sqltoyThreadPool";
		ThreadPoolExecutor delegate = new ThreadPoolExecutor(corePoolSize, maxPoolSize, keepAliveSeconds,
				TimeUnit.SECONDS, new LinkedBlockingQueue<Runnable>(queueCapacity),
				new SolonTaskExecutor.NamedThreadFactory(threadNamePrefix),
				poolProperties.getRejectedExecutionHandler() != null ? poolProperties.getRejectedExecutionHandler()
						: new ThreadPoolExecutor.CallerRunsPolicy());
		boolean waitForTasks = poolProperties.getWaitForTasksToCompleteOnShutdown() != null
				? poolProperties.getWaitForTasksToCompleteOnShutdown()
				: true;
		int awaitTerminationSeconds = poolProperties.getAwaitTerminationSeconds() != null
				? poolProperties.getAwaitTerminationSeconds()
				: -1;
		return new SolonTaskExecutor(delegate, waitForTasks, awaitTerminationSeconds);
	}
}
