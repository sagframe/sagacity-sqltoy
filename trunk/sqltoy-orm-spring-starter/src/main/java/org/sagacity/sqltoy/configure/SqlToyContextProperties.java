package org.sagacity.sqltoy.configure;

import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @author zhongxuchen
 * @version v1.0,Date:2020-02-20
 */
@ConfigurationProperties(prefix = "spring.sqltoy")
public class SqlToyContextProperties implements Serializable {

	private static final long serialVersionUID = -8313800149129731930L;

	/**
	 * AOT 构建期发现的实体类名清单资源:native 运行期类路径扫描失效,运行期据此按名加载实体 (由
	 * SqltoyBeanFactoryInitializationAotProcessor 生成,SqltoyAutoConfiguration 在
	 * native 下读取)
	 */
	public static final String NATIVE_ENTITY_CLASSES_RESOURCE = "META-INF/sqltoy/native-entity-classes";

	/**
	 * AOT 构建期展开的 sql.xml 具体资源名清单:native 运行期不再依赖 Spring resolver 枚举目录。 GraalVM
	 * 各版本给运行期的 resource: URL 形态不同(CE 25.0.5.1 为 resource:/N!/path 且百分号编码, Oracle
	 * 25.0.4 为 resource:/path),Spring 的 jar 根判定在前者下会漏掉依赖 jar 中的 sql 资源; 构建期在 JVM
	 * 上枚举并烤成清单可绕开该差异(与 Quarkus 扩展的构建期资源展开同思路)
	 */
	public static final String NATIVE_SQL_RESOURCES_RESOURCE = "META-INF/sqltoy/native-sql-resources";

	/**
	 * AOT 构建期展开的缓存翻译配置具体资源名清单,用途同上
	 */
	public static final String NATIVE_TRANSLATE_RESOURCES_RESOURCE = "META-INF/sqltoy/native-translate-resources";

	/**
	 * sql.xml file locations, separated by commas
	 */
	private String sqlResourcesDir;

	/**
	 * translate cache configuration file
	 */
	private String translateConfig;

	/**
	 * database function conversion profiles; optional, use close to disable (bound
	 * as a List since 2026-9-5: yml list syntax and comma-separated strings are
	 * both accepted, compatible with the legacy comma-string form)
	 */
	private List<String> functionConverts;

	/**
	 * database dialect; normally no need to set
	 */
	private String dialect;

	/**
	 * packages containing sqltoy @Entity classes; optional
	 */
	private String[] packagesToScan;

	/**
	 * extra annotated classes; no longer necessary
	 */
	private String[] annotatedClasses;

	/**
	 * fully-qualified classes to register for reflection at GraalVM native build
	 * time (e.g. resultType DTO/VOs, classes referenced by name in SQL); unlike
	 * packagesToScan which only scans @Entity, this registers classes one by one
	 */
	private String[] nativeReflectionClasses;

	/**
	 * packages to bulk-register for reflection at GraalVM native build time (useful
	 * when there are many VO/DTOs); all classes in the packages are registered
	 */
	private String[] nativeReflectionPackages;

	/**
	 * entities for which EntityResultSetProxy subclasses are pre-generated at
	 * GraalVM native build time; only entities used with updateSaveFetch(entity,
	 * EntityUpdateCallback, ...) need this; the proxy class is generated and baked
	 * into the image at build time, loaded directly at runtime
	 */
	private String[] nativeEntityProxies;

	/**
	 * explicit .sql.xml file resources
	 */
	private String[] sqlResources;

	/**
	 * data sources that need query redo for cross-database adaptation
	 */
	private String[] redoDataSources;

	/**
	 * Elasticsearch configuration
	 */
	private Elastic elastic;

	/**
	 * enable debug mode (default false)
	 */
	private Boolean debug;

	/**
	 * batch size for batch operations, default 200
	 */
	private Integer batchSize;

	/**
	 * default JDBC fetch size; normally no need to set
	 */
	private int fetchSize = -1;

	/**
	 * automatically create or update tables from POJOs
	 */
	private Boolean autoDDL = false;

	/**
	 * ignore schemas configured on entities (including implicit schema in a
	 * tableName like "schema.table") and rely on the connection's default schema
	 */
	private Boolean ignoreEntitySchema = false;

	/**
	 * translate cache fetch failure policy: fail-fast (default) / warn
	 */
	private String translateFetchFailPolicy;

	// ddl转小写还是大写
	private String ddlLowerOrUpper;

	/**
	 * max rows per page for pagination (default 50000)
	 */
	private Integer pageFetchSizeLimit;

	/**
	 * print sql to the log when execution exceeds this duration (ms, default 8000)
	 */
	private Integer printSqlTimeoutMillis;

	/**
	 * interval in seconds for sql file change detection
	 */
	private Integer scriptCheckIntervalSeconds;

	/**
	 * delay in seconds before starting cache/sql script change detection
	 */
	private Integer delayCheckSeconds;

	private String encoding;

	/**
	 * JSON provider implementation class
	 * (org.sagacity.sqltoy.plugins.json.JsonProvider); if unset, auto-detected from
	 * the classpath: fastjson2 -> jackson3 -> jackson2
	 */
	private String jsonProvider;

	/**
	 * unify-fields handler implementation
	 */
	private String unifyFieldsHandler;

	/**
	 * database dialect parameter configuration
	 */
	private Map<String, String> dialectConfig;

	/**
	 * database dialect mapping (e.g. OSCAR-->oracle)
	 */
	private Map<String, String> dialectMap;

	/**
	 * default data source of sqltoy
	 */
	private String defaultDataSource;

	/**
	 * database reserved words, comma separated
	 */
	private String reservedWords;

	/**
	 * translate cache manager implementation
	 */
	private String translateCacheManager;

	/**
	 * field type handler implementation
	 */
	private String typeHandler;

	/**
	 * custom data source selector implementation
	 */
	private String dataSourceSelector;

	/**
	 * cache type: ehcache (default) or caffeine
	 */
	private String cacheType = "ehcache";

	/**
	 * throw an exception and abort startup when duplicate sqlIds are found
	 */
	private boolean breakWhenSqlRepeat = true;

	/**
	 * convert Map resultType column labels to camelCase (default true)
	 */
	private Boolean humpMapResultTypeLabel;

	/**
	 * custom connection factory implementation
	 */
	private String connectionFactory;

	/**
	 * security private key (RSA)
	 */
	private String securePrivateKey;

	/**
	 * security public key (RSA)
	 */
	private String securePublicKey;

	/**
	 * field encryption/decryption provider (sqltoy provides an RSA implementation
	 * by default); interface:
	 * org.sagacity.sqltoy.plugins.secure.FieldsSecureProvider
	 */
	private String fieldsSecureProvider;

	/**
	 * field desensitization (masking) provider for display; sqltoy provides a
	 * default implementation, configure your own when it does not fit; interface:
	 * org.sagacity.sqltoy.plugins.secure.DesensitizeProvider
	 */
	private String desensitizeProvider;

	/**
	 * custom filter handler (reserved)
	 */
	private String customFilterHandler;

	/**
	 * handler invoked when sql execution times out
	 */
	private String overTimeSqlHandler;

	/**
	 * column label strategy from metadata: default (unchanged) / upper / lower
	 */
	private String columnLabelUpperOrLower = "default";

	/**
	 * custom sql interceptors
	 */
	private String[] sqlInterceptors;

	/**
	 * split merge-into into updateAll + saveAllIgnoreExist steps (seata distributed
	 * transactions do not support merge)
	 */
	private boolean splitMergeInto = false;

	/**
	 * row count threshold for update tip logs, default 2000
	 */
	private int updateTipCount = 2000;

	/**
	 * whether blank parameters in executeSql change statements are converted to
	 * null by default
	 */
	private boolean executeSqlBlankToNull = true;

	/**
	 * prefer the connection-detected real dialect when looking up sqlId dialect
	 * variants (e.g. configured as mysql but the real database is oceanbase); falls
	 * back to the configured dialect chain when no real-dialect variant exists; no
	 * behavior change when both dialects match
	 */
	private boolean realDialectFirst = false;

	/**
	 * jump back to the first page when the requested page is out of range
	 */
	private Boolean overPageToFirst;

	/**
	 * sql formatter (for debug sql output)
	 */
	private String sqlFormater;

	/**
	 * ANSI syntax highlighting for debug sql (default off)
	 */
	private Boolean sqlHighlight;

	/**
	 * pagination syntax for unmatched databases: true = limit ? offset ?, false =
	 * limit ?,?
	 */
	private boolean defaultPageOffset = true;

	/**
	 * task executor (thread pool) configuration
	 */
	private SqlToyContextTaskPoolProperties taskExecutor = new SqlToyContextTaskPoolProperties();

	/**
	 * default rows per page
	 */
	private int defaultPageSize = 10;

	/**
	 * custom database DDL generator
	 */
	private String dialectDDLGenerator;

	// spring.sqltoy.localDateTimeFormat
	/**
	 * default date format for sql output, either:
	 * <p>
	 * <li>1、auto</li>
	 * <li>2、"yyyy-MM-dd HH:mm:ss.SSS"</li>
	 * <li>3、"yyyy-MM-dd HH:mm:ss.SSSSSS"</li>
	 * <li>4、"yyyy-MM-dd HH:mm:ss.SSSSSSSSS"</li>
	 * </p>
	 */
	private String localDateTimeFormat = "yyyy-MM-dd HH:mm:ss";

	// spring.sqltoy.localTimeFormat
	/**
	 * default time format for sql output: 1、auto 2、"HH:mm:ss.SSS"
	 * 3、"HH:mm:ss.SSSSSS" 4、"HH:mm:ss.SSSSSSSSS"
	 */
	private String localTimeFormat = "HH:mm:ss";

	/**
	 * how to locate the first business code call site in traces
	 */
	private String firstBizCodeTrace;

	/**
	 * column name case handling (lower/upper) for returned primary keys when a
	 * single-row save uses the identity/sequence primary key strategy
	 */
	private HashMap<String, String> dialectReturnPrimaryColumnCase;

	/**
	 * dynamic cache fetch implementation (usually redis based)
	 */
	private String dynamicCacheFetch;

	/**
	 * sql injection detection regexes
	 */
	private String sqlInjectionRegexes[];

	/**
	 * expire days for distributed id keys (usually redis based) to avoid unbounded
	 * storage
	 */
	private Integer distributeIdCacheExpireDays;

	/**
	 * unified namespace for distributed id (redis) counter keys (a ":" separator is
	 * appended automatically); isolates counters of same-named tables when multiple
	 * applications/instances share one redis. All instances of the same logical
	 * database/table must use the same namespace; counters in different namespaces
	 * are independent (ids may repeat; the namespace is not part of the id value)
	 */
	private String distributeIdKeyNamespace;

	/**
	 * cache manager for dynamically fetched caches; the framework provides a
	 * default implementation
	 */
	private String dynamicFecthCacheManager;

	/**
	 * default query timeout in seconds
	 */
	private Integer defaultStatementTimeout;

	/**
	 * whether the LIKE ESCAPE clause uses a double backslash (true = ESCAPE '\\\\',
	 * false = ESCAPE '\\', null = auto by database dialect)
	 */
	private Boolean backslashEscaping;

	/**
	 * default locale (e.g. zh_CN, en-US) affecting date/number formatting and
	 * parsing; null uses the JVM default locale
	 */
	private String defaultLocale;

	/**
	 * @return the sqlResourcesDir
	 */
	public String getSqlResourcesDir() {
		return sqlResourcesDir;
	}

	/**
	 * @param sqlResourcesDir the sqlResourcesDir to set
	 */
	public void setSqlResourcesDir(String sqlResourcesDir) {
		this.sqlResourcesDir = sqlResourcesDir;
	}

	/**
	 * @return the translateConfig
	 */
	public String getTranslateConfig() {
		return translateConfig;
	}

	/**
	 * @param translateConfig the translateConfig to set
	 */
	public void setTranslateConfig(String translateConfig) {
		this.translateConfig = translateConfig;
	}

	public Boolean getDebug() {
		return debug;
	}

	public void setDebug(Boolean debug) {
		this.debug = debug;
	}

	/**
	 * @return the batchSize
	 */
	public Integer getBatchSize() {
		return batchSize;
	}

	/**
	 * @param batchSize the batchSize to set
	 */
	public void setBatchSize(Integer batchSize) {
		this.batchSize = batchSize;
	}

	public List<String> getFunctionConverts() {
		return functionConverts;
	}

	/**
	 * functionConverts=close disables conversion (the setter takes a List; the
	 * binder binds against the setter parameter type; both yml list and
	 * comma-separated string forms are accepted)
	 *
	 * @param functionConverts
	 */
	public void setFunctionConverts(List<String> functionConverts) {
		this.functionConverts = functionConverts;
	}

	/**
	 * @return the packagesToScan
	 */
	public String[] getPackagesToScan() {
		return packagesToScan;
	}

	/**
	 * @param packagesToScan the packagesToScan to set
	 */
	public void setPackagesToScan(String[] packagesToScan) {
		this.packagesToScan = packagesToScan;
	}

	/**
	 * @return the unifyFieldsHandler
	 */
	public String getUnifyFieldsHandler() {
		return this.unifyFieldsHandler;
	}

	/**
	 * @param unifyFieldsHandler the unifyFieldsHandler to set
	 */
	public void setUnifyFieldsHandler(String unifyFieldsHandler) {
		this.unifyFieldsHandler = unifyFieldsHandler;
	}

	public Elastic getElastic() {
		return elastic;
	}

	public void setElastic(Elastic elastic) {
		this.elastic = elastic;
	}

	public String getDialect() {
		return dialect;
	}

	public void setDialect(String dialect) {
		this.dialect = dialect;
	}

	public Map<String, String> getDialectConfig() {
		return dialectConfig;
	}

	public void setDialectConfig(Map<String, String> dialectConfig) {
		this.dialectConfig = dialectConfig;
	}

	public Integer getPageFetchSizeLimit() {
		return pageFetchSizeLimit;
	}

	public void setPageFetchSizeLimit(Integer pageFetchSizeLimit) {
		this.pageFetchSizeLimit = pageFetchSizeLimit;
	}

	public String[] getAnnotatedClasses() {
		return annotatedClasses;
	}

	public void setAnnotatedClasses(String[] annotatedClasses) {
		this.annotatedClasses = annotatedClasses;
	}

	public String[] getNativeReflectionClasses() {
		return nativeReflectionClasses;
	}

	public void setNativeReflectionClasses(String[] nativeReflectionClasses) {
		this.nativeReflectionClasses = nativeReflectionClasses;
	}

	public String[] getNativeReflectionPackages() {
		return nativeReflectionPackages;
	}

	public void setNativeReflectionPackages(String[] nativeReflectionPackages) {
		this.nativeReflectionPackages = nativeReflectionPackages;
	}

	public String[] getNativeEntityProxies() {
		return nativeEntityProxies;
	}

	public void setNativeEntityProxies(String[] nativeEntityProxies) {
		this.nativeEntityProxies = nativeEntityProxies;
	}

	public String getEncoding() {
		return encoding;
	}

	public void setEncoding(String encoding) {
		this.encoding = encoding;
	}

	public Integer getPrintSqlTimeoutMillis() {
		return printSqlTimeoutMillis;
	}

	public void setPrintSqlTimeoutMillis(Integer printSqlTimeoutMillis) {
		this.printSqlTimeoutMillis = printSqlTimeoutMillis;
	}

	public Integer getScriptCheckIntervalSeconds() {
		return scriptCheckIntervalSeconds;
	}

	public void setScriptCheckIntervalSeconds(Integer scriptCheckIntervalSeconds) {
		this.scriptCheckIntervalSeconds = scriptCheckIntervalSeconds;
	}

	public Integer getDelayCheckSeconds() {
		return delayCheckSeconds;
	}

	public void setDelayCheckSeconds(Integer delayCheckSeconds) {
		this.delayCheckSeconds = delayCheckSeconds;
	}

	public String[] getSqlResources() {
		return sqlResources;
	}

	public void setSqlResources(String[] sqlResources) {
		this.sqlResources = sqlResources;
	}

	public String getDefaultDataSource() {
		return defaultDataSource;
	}

	public void setDefaultDataSource(String defaultDataSource) {
		this.defaultDataSource = defaultDataSource;
	}

	/**
	 * @return the reservedWords
	 */
	public String getReservedWords() {
		return reservedWords;
	}

	/**
	 * @param reservedWords the reservedWords to set
	 */
	public void setReservedWords(String reservedWords) {
		this.reservedWords = reservedWords;
	}

	/**
	 * @return the translateCacheManager
	 */
	public String getTranslateCacheManager() {
		return translateCacheManager;
	}

	/**
	 * @param translateCacheManager the translateCacheManager to set
	 */
	public void setTranslateCacheManager(String translateCacheManager) {
		this.translateCacheManager = translateCacheManager;
	}

	/**
	 * @return the typeHandler
	 */
	public String getTypeHandler() {
		return typeHandler;
	}

	/**
	 * @param typeHandler the typeHandler to set
	 */
	public void setTypeHandler(String typeHandler) {
		this.typeHandler = typeHandler;
	}

	/**
	 * @return the cacheType
	 */
	public String getCacheType() {
		return cacheType;
	}

	/**
	 * @param cacheType the cacheType to set
	 */
	public void setCacheType(String cacheType) {
		this.cacheType = cacheType;
	}

	/**
	 * @return the dataSourceSelector
	 */
	public String getDataSourceSelector() {
		return dataSourceSelector;
	}

	/**
	 * @param dataSourceSelector the dataSourceSelector to set
	 */
	public void setDataSourceSelector(String dataSourceSelector) {
		this.dataSourceSelector = dataSourceSelector;
	}

	/**
	 * @return the fetchSize
	 */
	public int getFetchSize() {
		return fetchSize;
	}

	/**
	 * @param fetchSize the fetchSize to set
	 */
	public void setFetchSize(int fetchSize) {
		this.fetchSize = fetchSize;
	}

	public void setConnectionFactory(String connectionFactory) {
		this.connectionFactory = connectionFactory;
	}

	public String getConnectionFactory() {
		return connectionFactory;
	}

	/**
	 * @return the breakWhenSqlRepeat
	 */
	public boolean isBreakWhenSqlRepeat() {
		return breakWhenSqlRepeat;
	}

	/**
	 * @param breakWhenSqlRepeat the breakWhenSqlRepeat to set
	 */
	public void setBreakWhenSqlRepeat(boolean breakWhenSqlRepeat) {
		this.breakWhenSqlRepeat = breakWhenSqlRepeat;
	}

	public String getSecurePrivateKey() {
		return securePrivateKey;
	}

	public void setSecurePrivateKey(String securePrivateKey) {
		this.securePrivateKey = securePrivateKey;
	}

	public String getSecurePublicKey() {
		return securePublicKey;
	}

	public void setSecurePublicKey(String securePublicKey) {
		this.securePublicKey = securePublicKey;
	}

	public String getFieldsSecureProvider() {
		return fieldsSecureProvider;
	}

	public void setFieldsSecureProvider(String fieldsSecureProvider) {
		this.fieldsSecureProvider = fieldsSecureProvider;
	}

	public String getDesensitizeProvider() {
		return desensitizeProvider;
	}

	public void setDesensitizeProvider(String desensitizeProvider) {
		this.desensitizeProvider = desensitizeProvider;
	}

	public String getCustomFilterHandler() {
		return customFilterHandler;
	}

	public void setCustomFilterHandler(String customFilterHandler) {
		this.customFilterHandler = customFilterHandler;
	}

	public String getOverTimeSqlHandler() {
		return overTimeSqlHandler;
	}

	public void setOverTimeSqlHandler(String overTimeSqlHandler) {
		this.overTimeSqlHandler = overTimeSqlHandler;
	}

	public String getColumnLabelUpperOrLower() {
		return columnLabelUpperOrLower;
	}

	public void setColumnLabelUpperOrLower(String columnLabelUpperOrLower) {
		this.columnLabelUpperOrLower = columnLabelUpperOrLower;
	}

	public String[] getRedoDataSources() {
		return redoDataSources;
	}

	public void setRedoDataSources(String[] redoDataSources) {
		this.redoDataSources = redoDataSources;
	}

	public String[] getSqlInterceptors() {
		return sqlInterceptors;
	}

	public void setSqlInterceptors(String[] sqlInterceptors) {
		this.sqlInterceptors = sqlInterceptors;
	}

	public boolean isSplitMergeInto() {
		return splitMergeInto;
	}

	public void setSplitMergeInto(boolean splitMergeInto) {
		this.splitMergeInto = splitMergeInto;
	}

	public Boolean getHumpMapResultTypeLabel() {
		return humpMapResultTypeLabel;
	}

	public void setHumpMapResultTypeLabel(Boolean humpMapResultTypeLabel) {
		this.humpMapResultTypeLabel = humpMapResultTypeLabel;
	}

	public int getUpdateTipCount() {
		return updateTipCount;
	}

	public void setUpdateTipCount(int updateTipCount) {
		this.updateTipCount = updateTipCount;
	}

	public boolean isExecuteSqlBlankToNull() {
		return executeSqlBlankToNull;
	}

	public void setExecuteSqlBlankToNull(boolean executeSqlBlankToNull) {
		this.executeSqlBlankToNull = executeSqlBlankToNull;
	}

	public boolean isRealDialectFirst() {
		return realDialectFirst;
	}

	public void setRealDialectFirst(boolean realDialectFirst) {
		this.realDialectFirst = realDialectFirst;
	}

	public Boolean getOverPageToFirst() {
		return overPageToFirst;
	}

	public void setOverPageToFirst(Boolean overPageToFirst) {
		this.overPageToFirst = overPageToFirst;
	}

	public SqlToyContextTaskPoolProperties getTaskExecutor() {
		return taskExecutor;
	}

	public void setTaskExecutor(SqlToyContextTaskPoolProperties taskExecutor) {
		this.taskExecutor = taskExecutor;
	}

	public String getSqlFormater() {
		return sqlFormater;
	}

	public void setSqlFormater(String sqlFormater) {
		this.sqlFormater = sqlFormater;
	}

	public Boolean getSqlHighlight() {
		return sqlHighlight;
	}

	public void setSqlHighlight(Boolean sqlHighlight) {
		this.sqlHighlight = sqlHighlight;
	}

	public int getDefaultPageSize() {
		return defaultPageSize;
	}

	public void setDefaultPageSize(int defaultPageSize) {
		this.defaultPageSize = defaultPageSize;
	}

	public boolean isDefaultPageOffset() {
		return defaultPageOffset;
	}

	public void setDefaultPageOffset(boolean defaultPageOffset) {
		this.defaultPageOffset = defaultPageOffset;
	}

	public Boolean getAutoDDL() {
		return autoDDL;
	}

	public void setAutoDDL(Boolean autoDDL) {
		this.autoDDL = autoDDL;
	}

	public Boolean getIgnoreEntitySchema() {
		return ignoreEntitySchema;
	}

	public void setIgnoreEntitySchema(Boolean ignoreEntitySchema) {
		this.ignoreEntitySchema = ignoreEntitySchema;
	}

	public String getTranslateFetchFailPolicy() {
		return translateFetchFailPolicy;
	}

	public void setTranslateFetchFailPolicy(String translateFetchFailPolicy) {
		this.translateFetchFailPolicy = translateFetchFailPolicy;
	}

	public void setDialectMap(Map<String, String> dialectMap) {
		this.dialectMap = dialectMap;
	}

	public Map<String, String> getDialectMap() {
		return dialectMap;
	}

	/**
	 * @return the localDateTimeFormat
	 */
	public String getLocalDateTimeFormat() {
		return localDateTimeFormat;
	}

	/**
	 * @param localDateTimeFormat the localDateTimeFormat to set
	 */
	public void setLocalDateTimeFormat(String localDateTimeFormat) {
		this.localDateTimeFormat = localDateTimeFormat;
	}

	/**
	 * @return the localTimeFormat
	 */
	public String getLocalTimeFormat() {
		return localTimeFormat;
	}

	/**
	 * @param localTimeFormat the localTimeFormat to set
	 */
	public void setLocalTimeFormat(String localTimeFormat) {
		this.localTimeFormat = localTimeFormat;
	}

	/**
	 * @return the dialectDDLGenerator
	 */
	public String getDialectDDLGenerator() {
		return dialectDDLGenerator;
	}

	/**
	 * @param dialectDDLGenerator the dialectDDLGenerator to set
	 */
	public void setDialectDDLGenerator(String dialectDDLGenerator) {
		this.dialectDDLGenerator = dialectDDLGenerator;
	}

	public String getFirstBizCodeTrace() {
		return firstBizCodeTrace;
	}

	public void setFirstBizCodeTrace(String firstBizCodeTrace) {
		this.firstBizCodeTrace = firstBizCodeTrace;
	}

	/**
	 * @return the dialectReturnPrimaryColumnCase
	 */
	public HashMap<String, String> getDialectReturnPrimaryColumnCase() {
		return dialectReturnPrimaryColumnCase;
	}

	/**
	 * @param dialectReturnPrimaryColumnCase the dialectReturnPrimaryColumnCase to
	 *                                       set
	 */
	public void setDialectReturnPrimaryColumnCase(HashMap<String, String> dialectReturnPrimaryColumnCase) {
		this.dialectReturnPrimaryColumnCase = dialectReturnPrimaryColumnCase;
	}

	/**
	 * @return the dynamicCacheFetch
	 */
	public String getDynamicCacheFetch() {
		return dynamicCacheFetch;
	}

	/**
	 * @param dynamicCacheFetch the dynamicCacheFetch to set
	 */
	public void setDynamicCacheFetch(String dynamicCacheFetch) {
		this.dynamicCacheFetch = dynamicCacheFetch;
	}

	public String[] getSqlInjectionRegexes() {
		return sqlInjectionRegexes;
	}

	public void setSqlInjectionRegexes(String[] sqlInjectionRegexes) {
		this.sqlInjectionRegexes = sqlInjectionRegexes;
	}

	public String getDdlLowerOrUpper() {
		return ddlLowerOrUpper;
	}

	public void setDdlLowerOrUpper(String ddlLowerOrUpper) {
		this.ddlLowerOrUpper = ddlLowerOrUpper;
	}

	public Integer getDistributeIdCacheExpireDays() {
		return distributeIdCacheExpireDays;
	}

	public void setDistributeIdCacheExpireDays(Integer distributeIdCacheExpireDays) {
		this.distributeIdCacheExpireDays = distributeIdCacheExpireDays;
	}

	public String getDistributeIdKeyNamespace() {
		return distributeIdKeyNamespace;
	}

	public void setDistributeIdKeyNamespace(String distributeIdKeyNamespace) {
		this.distributeIdKeyNamespace = distributeIdKeyNamespace;
	}

	public String getDynamicFecthCacheManager() {
		return dynamicFecthCacheManager;
	}

	public void setDynamicFecthCacheManager(String dynamicFecthCacheManager) {
		this.dynamicFecthCacheManager = dynamicFecthCacheManager;
	}

	public Integer getDefaultStatementTimeout() {
		return defaultStatementTimeout;
	}

	public void setDefaultStatementTimeout(Integer defaultStatementTimeout) {
		this.defaultStatementTimeout = defaultStatementTimeout;
	}

	public Boolean getBackslashEscaping() {
		return backslashEscaping;
	}

	public void setBackslashEscaping(Boolean backslashEscaping) {
		this.backslashEscaping = backslashEscaping;
	}

	/**
	 * @return the defaultLocale
	 */
	public String getDefaultLocale() {
		return defaultLocale;
	}

	/**
	 * @param defaultLocale the defaultLocale to set
	 */
	public void setDefaultLocale(String defaultLocale) {
		this.defaultLocale = defaultLocale;
	}

	public String getJsonProvider() {
		return jsonProvider;
	}

	public void setJsonProvider(String jsonProvider) {
		this.jsonProvider = jsonProvider;
	}
}
