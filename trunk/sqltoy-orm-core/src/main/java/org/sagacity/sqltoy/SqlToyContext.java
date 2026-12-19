package org.sagacity.sqltoy;

import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.sagacity.sqltoy.config.EntityManager;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.SqlScriptLoader;
import org.sagacity.sqltoy.config.model.ElasticEndpoint;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.dialect.QueryExecutorBuilder;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.integration.ConnectionFactory;
import org.sagacity.sqltoy.integration.impl.SimpleConnectionFactory;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.model.OverTimeSql;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.inner.QueryExecutorExtend;
import org.sagacity.sqltoy.plugins.FilterHandler;
import org.sagacity.sqltoy.plugins.FirstBizCodeTrace;
import org.sagacity.sqltoy.plugins.IUnifyFieldsHandler;
import org.sagacity.sqltoy.plugins.OverTimeSqlHandler;
import org.sagacity.sqltoy.plugins.SqlInterceptor;
import org.sagacity.sqltoy.plugins.TypeHandler;
import org.sagacity.sqltoy.plugins.datasource.DataSourceSelector;
import org.sagacity.sqltoy.plugins.datasource.impl.DefaultDataSourceSelector;
import org.sagacity.sqltoy.plugins.ddl.DDLFactory;
import org.sagacity.sqltoy.plugins.ddl.DialectDDLGenerator;
import org.sagacity.sqltoy.plugins.formater.SqlFormater;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.plugins.overtime.DefaultOverTimeHandler;
import org.sagacity.sqltoy.plugins.secure.DesensitizeProvider;
import org.sagacity.sqltoy.plugins.secure.FieldsSecureProvider;
import org.sagacity.sqltoy.plugins.secure.impl.DesensitizeDefaultProvider;
import org.sagacity.sqltoy.plugins.secure.impl.FieldsRSASecureProvider;
import org.sagacity.sqltoy.plugins.sharding.ShardingStrategy;
import org.sagacity.sqltoy.translate.DynamicCacheFetch;
import org.sagacity.sqltoy.translate.TranslateManager;
import org.sagacity.sqltoy.translate.cache.DynamicFecthCacheManager;
import org.sagacity.sqltoy.translate.cache.TranslateCacheManager;
import org.sagacity.sqltoy.translate.cache.impl.FIFODynamicFetchCacheManager;
import org.sagacity.sqltoy.utils.BeanUtil;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.Dialect;
import org.sagacity.sqltoy.utils.NumberUtil;
import org.sagacity.sqltoy.utils.ReservedWordsUtil;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.alibaba.ttl.threadpool.TtlExecutors;

//------------------了解 sqltoy的关键优势: ----------------------------------------------------------------------------------------*/
//1、最简最直观的sql编写方式(不仅仅是查询语句)，采用条件参数前置处理规整法，让sql语句部分跟客户端保持高度一致
//2、sql中支持注释(规避了对hint特性的影响,知道hint吗?搜oracle hint)，和动态更新加载，便于开发和后期维护整个过程的管理
//3、支持缓存翻译和反向缓存条件检索(通过缓存将名称匹配成精确的key)，实现sql简化和性能大幅提升
//4、支持快速分页和分页优化功能，实现分页最高级别的优化，同时还考虑到了cte多个with as情况下的优化支持
//5、支持并行查询
//6、根本杜绝sql注入问题
//7、支持行列转换、分组汇总求平均、同比环比计算，在于用算法解决复杂sql，同时也解决了sql跨数据库问题
//8、支持保留字自动适配
//9、支持跨数据库函数自适配,从而非常有利于一套代码适应多种数据库便于产品化,比如oracle的nvl，当sql在mysql环境执行时自动替换为ifnull
//10、支持分库分表
//11、提供了在新增和修改操作过程中公共字段插入和修改，如:租户、创建人、创建时间、修改时间等
//12、提供了统一数据权限传参和数据越权校验
//13、提供了取top、取random记录、树形表结构构造和递归查询支持、updateSaveFetch/updateFetch单次交互完成修改和查询等实用的功能
//14、sqltoy的update、save、saveAll、load 等对象crud操作并规避了jpa的缺陷,参见update(entity,String...forceUpdateProps)和updateFetch、updateSaveFetch
//15、提供了极为人性化的条件处理:排它性条件、日期条件加减和提取月末月初处理等
//16、提供了查询结果日期、数字格式化、安全脱敏处理，让复杂的事情变得简单，大幅简化sql和结果的二次处理工作
//17、提供了SqlInterceptor，可自行定义sql拦截器，用于类似租户过滤、sql注入的校验等
//--------------------------------------------------------------------------------------------------------------------------------*/
/**
 * @project sagacity-sqltoy
 * @description sqltoy 工具的上下文容器，提供对应的sql获取以及相关参数设置
 * @author zhongxuchen
 * @version v1.0,Date:2009-12-11
 * @modify Date:2018-01-05 增加对redis缓存翻译的支持
 * @modify Date:2019-09-15
 *         将跨数据库函数FunctionConverts统一提取到FunctionUtils中,实现不同数据库函数替换后的语句放入缓存,避免每次执行函数替换
 * @modify Date:2020-05-29 调整mongo的注入方式,剔除之前MongoDbFactory模式,直接使用MongoTemplate
 * @modify Date:2022-06-11 支持多个缓存翻译定义文件
 * @modify Date:2022-10-14 增加humpMapResultTypeLabel设置结果为Map时是否驼峰化处理属性
 */
public class SqlToyContext {
	/**
	 * 定义日志
	 */
	protected final Logger logger = LoggerFactory.getLogger(SqlToyContext.class);

	/**
	 * sqlToy 配置解析插件
	 */
	private SqlScriptLoader scriptLoader = new SqlScriptLoader();

	/**
	 * 实体对象管理器，加载实体bean
	 */
	private EntityManager entityManager = new EntityManager();

	/**
	 * sqltoy的翻译器插件(可以通过其完成对缓存的管理扩展)
	 */
	private TranslateManager translateManager = new TranslateManager();

	/**
	 * 延时检测时长(避免应用一启动即进行检测,包含:缓存变更检测、sql文件变更检测)
	 */
	private int delayCheckSeconds = 30;

	/**
	 * 默认查询数据库端提取记录量
	 */
	private int fetchSize = -1;

	/**
	 * 统一公共字段赋值处理; 如修改时,为修改人和修改时间进行统一赋值; 创建时:为创建人、创建时间、修改人、修改时间进行统一赋值
	 */
	private IUnifyFieldsHandler unifyFieldsHandler;

	/**
	 * 具体缓存实现(默认ehcache,可以根据自己喜好来自行扩展实现,sqltoy习惯将有争议的提供默认实现但用户可自行选择)
	 */
	private TranslateCacheManager translateCacheManager;

	/**
	 * 自定义参数过滤处理器(防范性预留)
	 */
	private FilterHandler customFilterHandler;

	/**
	 * map类型的resultType标题转驼峰模式
	 */
	private boolean humpMapResultTypeLabel = true;

	/**
	 * 跳转超出数据页范围回到第一页
	 */
	private Boolean overPageToFirst;

	/**
	 * 未匹配的数据库类型分页是否是limit ? offset ? 模式还是 limit ?,? 模式
	 */
	private boolean defaultPageOffset = true;

	/**
	 * 执行超时sql自定义处理器
	 */
	private OverTimeSqlHandler overTimeSqlHandler = new DefaultOverTimeHandler();

	/**
	 * @param unifyFieldsHandler the unifyFieldsHandler to set
	 */
	public void setUnifyFieldsHandler(IUnifyFieldsHandler unifyFieldsHandler) {
		this.unifyFieldsHandler = unifyFieldsHandler;
	}

	/**
	 * @return the unifyFieldsHandler
	 */
	public IUnifyFieldsHandler getUnifyFieldsHandler() {
		return unifyFieldsHandler;
	}

	/**
	 * sharding策略
	 */
	private ConcurrentHashMap<String, ShardingStrategy> shardingStrategys = new ConcurrentHashMap<String, ShardingStrategy>();

	/**
	 * es的地址配置
	 */
	private HashMap<String, ElasticEndpoint> elasticEndpoints = new HashMap<String, ElasticEndpoint>();

	/**
	 * eql中自定义url的端点缓存:按url复用端点,避免逐次新建导致rest5客户端无法复用/释放
	 */
	private final Map<String, ElasticEndpoint> customElasticEndpoints = new ConcurrentHashMap<String, ElasticEndpoint>();

	/**
	 * 单记录保存采用identity、sequence主键策略，并返回主键值时，字段名称大小写处理(lower/upper)
	 */
	private IgnoreKeyCaseMap<String, String> dialectReturnPrimaryColumnCase = new IgnoreKeyCaseMap<String, String>();

	/**
	 * 默认为default
	 */
	private String defaultElastic = "default";

	/**
	 * 缓存类型，默认ehcache(可选:caffeine)
	 */
	private String cacheType = "ehcache";

	/**
	 * 默认数据源名称，一般无需设置
	 */
	private String defaultDataSourceName;

	/**
	 * @return the translateManager
	 */
	public TranslateManager getTranslateManager() {
		return translateManager;
	}

	/**
	 * 批处理记录数量,默认为200
	 */
	private int batchSize = 200;

	/**
	 * 分页单次提取数据长度限制(默认为10万条),防止通过pageNo=-1 进行全表数据级提取 pageFetchSizeLimit=-1 表示不做限制
	 */
	private int pageFetchSizeLimit = 100000;

	/**
	 * 是否debug模式
	 */
	private boolean debug = false;

	/**
	 * 超时打印sql(毫秒,默认8秒)
	 */
	private int printSqlTimeoutMillis = 8000;

	/**
	 * 数据修改提示的记录数量阈值，默认2000条
	 */
	private int updateTipCount = 2000;

	/**
	 * 获取MetaData的列标题处理策略：default:不做处理;upper:转大写;lower
	 */
	private String columnLabelUpperOrLower = "default";

	/**
	 * 数据库类型
	 */
	private String dialect;

	/*----------------snowflake参数,如不设置框架自动以本机IP来获取----  */
	/**
	 * snowflake 集群节点id<31
	 */
	private Integer workerId;

	/**
	 * 数据中心id<31
	 */
	private Integer dataCenterId;
	/*----------------snowflake 参数---- ---------------------------- */

	/**
	 * 服务器id(3位数字)，用于22位和26位主键生成，不设置会自动根据本机IP生成
	 */
	private Integer serverId;

	/**
	 * 默认数据库连接池
	 */
	private DataSource defaultDataSource;

	/**
	 * sql脚本检测间隔时长(debug模式下默认3秒,非debug默认15秒) -1 表示关闭更新检测
	 */
	private Integer scriptCheckIntervalSeconds;

	/**
	 * 提供自定义类型处理器,一般针对json等类型
	 */
	private TypeHandler typeHandler;

	/**
	 * dataSource选择器，提供给开发者扩展窗口
	 */
	private DataSourceSelector dataSourceSelector = new DefaultDataSourceSelector();

	/**
	 * 提供数据源获得connection的扩展(默认spring的实现)
	 */
	private ConnectionFactory connectionFactory;

	/**
	 * 定义TranslateCacheManager 对应实现类
	 */
	private String translateCaffeineManagerClass = "org.sagacity.sqltoy.translate.cache.impl.TranslateCaffeineManager";

	/**
	 * 定义mongo查询的实现类,默认基于spring实现，其他框架修改成对应实现类
	 */
	private String mongoQueryClass = "org.sagacity.sqltoy.integration.impl.SpringMongoQuery";

	/**
	 * 分布式id产生器实现类
	 */
	private String distributeIdGeneratorClass = "org.sagacity.sqltoy.integration.impl.SpringRedisIdGenerator";

	// 自定义 JSON provider 实现类(可选);缺省按 classpath 探测:fastjson2 -> jackson3 -> jackson2
	private String jsonProvider;

	/**
	 * 获取bean的上下文容器
	 */
	private AppContext appContext;

	/**
	 * spring.sqltoy.dialectConfig: sqltoy.table_names.strategy.vastbase: lower_case
	 * 对sqltoy-default.properties 值的修改(一般情况下不会涉及)
	 */
	private Map<String, String> dialectConfig;

	/**
	 * 数据库保留字,用逗号分隔
	 */
	private String reservedWords;

	/**
	 * update 2026-11-15 跨数据库函数转换器配置:仅记录,initialize阶段经claimStaticState首占生效
	 * (原setter即时写FunctionUtils的JVM全局,多上下文时后配置者会静默覆盖先初始化上下文的语义)
	 */
	private Object functionConverts;

	/**
	 * update 2026-11-15 关键字字段的引用符号:仅记录,initialize阶段经claimStaticState首占生效
	 * (原setter即时写SqlToyConstants.keywordSign的JVM全局)
	 */
	private String keywordSign;

	// 如果是文件存储则使用classpath:开头
	/**
	 * 安全私钥
	 */
	private String securePrivateKey;

	/**
	 * 安全公钥
	 */
	private String securePublicKey;

	/**
	 * 字段加解密实现类，sqltoy提供了RSA的默认实现
	 */
	private FieldsSecureProvider fieldsSecureProvider;

	/**
	 * 当发现有重复sqlId时是否抛出异常，终止程序执行
	 */
	private boolean breakWhenSqlRepeat = true;

	/**
	 * 编码格式
	 */
	private String encoding = "UTF-8";

	/**
	 * 脱敏处理器
	 */
	private DesensitizeProvider desensitizeProvider;

	/**
	 * 重新执行查询的数据库
	 */
	private String[] redoDataSources;

	/**
	 * sql执行拦截器，提供对最终执行前的sql进行干预处理
	 */
	private List<SqlInterceptor> sqlInterceptors;

	/**
	 * 方言映射
	 */
	private IgnoreKeyCaseMap<String, String> dialectMap;

	/**
	 * 拆分merge into 为updateAll 和 saveAllIgnoreExist 两步操作(1、seata分布式事务不支持merge)
	 */
	private boolean splitMergeInto = false;

	/**
	 * sql格式化输出器(用于debug sql输出)
	 */
	private SqlFormater sqlFormater;

	/**
	 * debug sql 是否 ANSI 语法高亮(默认关闭,需显式开启)
	 */
	private boolean sqlHighlight = false;

	/**
	 * 变更操作型sql空白默认转为null
	 */
	private boolean executeSqlBlankToNull = true;

	/**
	 * update 2026-9-23
	 * realDialect优先:开启后sqlId方言变体查找优先按连接探测的真实方言(DBProfile.realDialect,典型如OB按mysql方言配置而真实库为oceanbase、代理库场景),真实方言变体不存在时回退原有配置方言查找链;真实方言与配置方言一致时行为不变
	 */
	private boolean realDialectFirst = false;

	/**
	 * update 2026-9-15 sql 日志输出时LocalDateTime类型的输出格式
	 * <p>
	 * 决策记录:默认固定格式(截到秒)为有意的向后兼容,initialize时覆写SqlToyConstants.localDateTimeFormat
	 * (JVM级首个context生效)。固定格式下toSqlLogStr/toSqlString/combineArray对nano>0的LocalDateTime输出恒为
	 * 19字符(dateType=2,小数秒被格式化丢弃),方言的TO_TIMESTAMP FF3/US等小数秒分派不触发;需要日志SQL与
	 * 
	 * @loop/NoSQL拼接值保留小数秒精度(等值条件精确匹配)的场景,应显式配置本属性为"auto"(按值精度自适应 追加.123/.123456/.123456789)或含小数位占位符的格式(如yyyy-MM-dd
	 *                                                            HH:mm:ss.SSS)。java.sql.Timestamp
	 *                                                            路径不受本配置影响(硬编码.SSS格式,恒走小数秒分派)
	 */
	private String localDateTimeFormat = "yyyy-MM-dd HH:mm:ss";

	/**
	 * update 2026-9-15 sql 日志输出时LocalTime类型的输出格式
	 * <p>
	 * 决策记录:同localDateTimeFormat,默认固定格式(截到秒)为有意向后兼容;固定格式下nano>0的LocalTime输出
	 * 恒为8字符(dateType=4),方言的毫秒time分派(TO_TIMESTAMP FF/CONVERT(time(3))/STR_TO_DATE
	 * %f等)不触发, 需显式配置"auto"启用
	 */
	private String localTimeFormat = "HH:mm:ss";

	/**
	 * sqltoy的线程池名称
	 */
	private String taskExecutorName;
	/**
	 * sqltoy的线程池
	 */
	private Executor taskExecutor = TtlExecutors.getTtlExecutor(ForkJoinPool.commonPool());

	/**
	 * 默认一页数据记录条数
	 */
	private int defaultPageSize = 10;

	/**
	 * 自动创建表
	 */
	private Boolean autoDDL = false;

	/**
	 * 忽略实体上配置的schema(含tableName形如"schema.table"的隐含schema),切库部署时统一依赖连接默认schema;
	 * 解析实体时生效,建表存在性检查、外键排序同步自动回退连接当前schema
	 */
	private Boolean ignoreEntitySchema = false;

	/**
	 * 翻译缓存拉取失败策略:fail-fast(默认,抛异常) / warn(记完整堆栈后返回空,兼容旧软失败)。
	 * 作用于 TranslateFactory.getCacheData 与 getServiceData(翻译 service 模式)。
	 */
	private String translateFetchFailPolicy = TRANSLATE_FETCH_FAIL_POLICY_FAIL_FAST;

	/** 翻译缓存拉取失败时抛 IllegalArgumentException */
	public static final String TRANSLATE_FETCH_FAIL_POLICY_FAIL_FAST = "fail-fast";

	/** 翻译缓存拉取失败时记 error 日志并返回空结果(旧行为,但补齐完整堆栈与上下文) */
	public static final String TRANSLATE_FETCH_FAIL_POLICY_WARN = "warn";

	/**
	 * ddl大小写
	 */
	private String ddlLowerOrUpper;

	/**
	 * 自定义通过pojo生成ddl实现类
	 */
	private DialectDDLGenerator dialectDDLGenerator;

	/**
	 * 自定义获取业务代码调用点
	 */
	private FirstBizCodeTrace firstBizCodeTrace;

	/**
	 * 动态缓存获取
	 */
	private DynamicCacheFetch dynamicCacheFetch;

	/**
	 * 动态获取缓存数据的缓存管理器(未定义则使用框架默认的实现)
	 */
	private DynamicFecthCacheManager dynamicFecthCacheManager;

	/**
	 * sql注入正则表达式
	 */
	private String[] sqlInjectionRegexes;

	/**
	 * 一般指基于分布式redis缓存产生唯一有规则的id(如日期+流水),key(一般是日期格式)保留的天数 一般一天一条记录,周期长了之后redis中记录较多
	 */
	private Integer distributeIdCacheExpireDays;

	/**
	 * 分布式id(redis)计数key的统一命名空间(非空时自动补":"分隔),多应用/多数据库实例共用同一redis时隔离同名表的计数器。
	 * 该配置是JVM级静态配置,首个成功初始化的SqlToyContext生效;同一逻辑库/表的所有实例必须配置相同命名空间,
	 * 不同命名空间的计数器独立(返回的ID值可能相同,命名空间不进入ID值)。
	 */
	private String distributeIdKeyNamespace;

	/**
	 * 默认查询超时时长(秒)
	 */
	private Integer defaultStatementTimeout;

	/**
	 * like查询ESCAPE子句是否使用双反斜杠(true=ESCAPE '\\',false=ESCAPE '\',null=按数据库方言自动判断)
	 */
	private Boolean backslashEscaping;

	/**
	 * 默认区域设置(如:zh_CN、en-US),影响日期和数字格式化解析的区域符号,为null则使用JVM默认区域
	 */
	private String defaultLocale;

	/**
	 * 初始化
	 * 
	 * @throws Exception
	 */
	// JVM级静态配置的首个生效标记:多个SqlToyContext(多spring上下文/热部署/测试上下文)共存时,
	// 后初始化context对静态全局状态的覆写会破坏先初始化context的行为,其中注入关键字表
	// 被覆写属安全问题,故采取首个生效策略,后续context的同名配置被忽略并告警;
	// 持有者 destroy 时释放首占权并还原默认,之后新 context 可再次认领
	private static final java.util.Set<String> STATIC_STATE_OWNERS = java.util.concurrent.ConcurrentHashMap.newKeySet();
	private static final Object STATIC_STATE_LOCK = new Object();
	private static final Logger STATIC_LOGGER = LoggerFactory.getLogger(SqlToyContext.class);

	// 本context认领的静态配置key:initialize失败时整体释放,避免首占权被失败的context永久锁死
	private final java.util.Set<String> claimedStaticStateKeys = java.util.concurrent.ConcurrentHashMap.newKeySet();

	// runtimeConstants 包脏标记:仅显式 setter 置位后才认领/投影,避免空配置 context 占坑
	private boolean fetchSizeDirty;
	private boolean executeSqlBlankToNullDirty;
	private boolean realDialectFirstDirty;
	private boolean defaultPageSizeDirty;
	private boolean localDateTimeFormatDirty;
	private boolean localTimeFormatDirty;
	private boolean defaultStatementTimeoutDirty;
	private boolean backslashEscapingDirty;
	private boolean debugDirty;
	private boolean overTimeSqlHandlerDirty;
	private boolean printSqlTimeoutMillisDirty;
	private boolean sqlFormaterDirty;
	private boolean sqlHighlightDirty;

	/**
	 * 认领JVM级静态配置项:首个认领者生效,后来者被忽略并告警
	 * 
	 * @param key         配置项标识
	 * @param hasNewValue 当前context是否实际携带该配置(为false时不产生告警噪音)
	 * @return true表示当前context获得该配置的设置权
	 */
	static boolean claimStaticState(String key, boolean hasNewValue) {
		synchronized (STATIC_STATE_LOCK) {
			if (STATIC_STATE_OWNERS.add(key)) {
				return true;
			}
		}
		if (hasNewValue) {
			STATIC_LOGGER.warn("JVM-level static config [{}] has already been set by an earlier-initialized SqlToyContext; the same config on this SqlToyContext is ignored!", key);
		}
		return false;
	}

	/**
	 * 认领并记录到本context:initialize失败时据此释放首占权
	 */
	private boolean claimStaticStateOwned(String key, boolean hasNewValue) {
		if (claimStaticState(key, hasNewValue)) {
			claimedStaticStateKeys.add(key);
			return true;
		}
		return false;
	}

	/**
	 * update 2026-11-15 应用JVM级静态配置:functionConverts与keywordSign走"首个初始化的context生效",
	 * 后者携带不同配置时告警并忽略。原实现由setter即时写FunctionUtils/SqlToyConstants的全局值,
	 * last-wins且无告警,多上下文(多Spring上下文/测试上下文/热部署)下会静默改变先初始化上下文的语义
	 */
	void applyJvmStaticConfig() {
		if (functionConverts != null && claimStaticStateOwned("functionConverts", true)) {
			applyFunctionConverts();
		}
		if (StringUtil.isNotBlank(keywordSign) && claimStaticStateOwned("keywordSign", true)) {
			SqlToyConstants.keywordSign = keywordSign;
		}
	}

	/**
	 * 解析并应用跨数据库函数转换器配置(List/String[]/String三种入参形态,
	 * default/defaults展开内置默认集,close表示关闭即不注册任何转换器)
	 */
	@SuppressWarnings("unchecked")
	private void applyFunctionConverts() {
		if (functionConverts instanceof List) {
			FunctionUtils.setFunctionConverts((List<String>) functionConverts);
		} else if (functionConverts instanceof String[]) {
			FunctionUtils.setFunctionConverts(Arrays.asList((String[]) functionConverts));
		} else if (functionConverts instanceof String) {
			String converts = (String) functionConverts;
			if (StringUtil.isBlank(converts) || "default".equals(converts) || "defaults".equals(converts)) {
				FunctionUtils.setFunctionConverts(Arrays.asList("default"));
			} // close 标记表示关闭转换,无需注册
			else if (!"close".equalsIgnoreCase(converts)) {
				FunctionUtils.setFunctionConverts(Arrays.asList(converts.split("\\,")));
			}
		}
	}

	public void initialize() throws Exception {
		try {
			doInitialize();
		} catch (Exception e) {
			// 初始化失败:清理已启动的 script/translate watcher、缓存管理器等实例资源,
			// 并释放首占权/还原静态投影;否则失败启动会遗留守护线程和半初始化资源,
			// 且后续空 context 无法纠正脏值(与 destroy 持有者释放同口径)。
			// destroy 内部已按资源隔离异常并在 finally 中释放静态首占,不能让它覆盖原始初始化异常。
			try {
				destroy();
			} catch (Exception cleanupEx) {
				logger.warn("failed to cleanup resources after sqltoy context initialize failure: {}",
						cleanupEx.getMessage(), cleanupEx);
			}
			throw e;
		}
	}

	/**
	 * 持有者 destroy:还原本 context 认领的 JVM 静态投影并释放首占权。
	 * 非持有者未进入 claimedStaticStateKeys,不会误伤他人配置。
	 */
	private void releaseOwnedStaticState() {
		synchronized (STATIC_STATE_LOCK) {
			for (String key : claimedStaticStateKeys) {
				restoreJvmStaticState(key);
				STATIC_STATE_OWNERS.remove(key);
			}
			claimedStaticStateKeys.clear();
		}
	}

	/**
	 * 按 claim key 还原框架默认静态值(与 doInitialize 写入目标对称)
	 */
	private static void restoreJvmStaticState(String key) {
		if ("functionConverts".equals(key)) {
			FunctionUtils.clearFunctionConverts();
		} else if ("keywordSign".equals(key)) {
			SqlToyConstants.keywordSign = "'";
		} else if ("distributeIdCacheExpireDays".equals(key)) {
			SqlToyConstants.distributeIdCacheExpireDays = null;
		} else if ("distributeIdKeyNamespace".equals(key)) {
			SqlToyConstants.distributeIdKeyNamespace = null;
		} else if ("defaultLocale".equals(key)) {
			SqlToyConstants.defaultLocale = null;
		} else if ("reservedWords".equals(key)) {
			ReservedWordsUtil.clear();
		} else if ("firstBizCodeTrace".equals(key)) {
			SqlExecuteStat.firstBizCodeTrace = null;
		} else if ("dialectMap".equals(key)) {
			DataSourceUtils.dialectMap = new IgnoreKeyCaseMap<String, String>();
		} else if ("dialectReturnPrimaryColumnCase".equals(key)) {
			SqlToyConstants.dialectReturnPrimaryColumnCase = new IgnoreKeyCaseMap<String, String>();
		} else if ("sqlInjectionRegexes".equals(key)) {
			SqlUtil.restoreDefaultSqlInjectionKeyWords();
		} else if ("workerAndDataCenterId".equals(key)) {
			SqlToyConstants.restoreDefaultWorkerAndDataCenterId();
			org.sagacity.sqltoy.plugins.id.impl.SnowflakeIdGenerator.resetWorker();
		} else if ("runtimeConstants".equals(key)) {
			SqlToyConstants.FETCH_SIZE = -1;
			SqlToyConstants.executeSqlBlankToNull = true;
			SqlToyConstants.realDialectFirst = false;
			SqlToyConstants.DEFAULT_PAGE_SIZE = 10;
			// 与 SqlToyContext 字段默认及「initialize 后生产向后兼容格式」注释对齐,勿还原成 null/auto
			SqlToyConstants.localDateTimeFormat = "yyyy-MM-dd HH:mm:ss";
			SqlToyConstants.localTimeFormat = "HH:mm:ss";
			SqlToyConstants.defaultStatementTimeout = null;
			SqlToyConstants.backslashEscaping = null;
			SqlExecuteStat.setDebug(false);
			SqlExecuteStat.setOverTimeSqlHandler(null);
			SqlExecuteStat.setPrintSqlTimeoutMillis(8000);
			SqlExecuteStat.setSqlFormater(null);
			SqlExecuteStat.setSqlHighlight(false);
		} else if ("dialectConfig".equals(key)) {
			// 回滚自定义 overlay,默认 sqltoy-default.properties 保留
			SqlToyConstants.restoreDialectConfigOverlay();
		}
	}

	private boolean hasRuntimeConstantsDirty() {
		return fetchSizeDirty || executeSqlBlankToNullDirty || realDialectFirstDirty || defaultPageSizeDirty
				|| localDateTimeFormatDirty || localTimeFormatDirty || defaultStatementTimeoutDirty
				|| backslashEscapingDirty || debugDirty || overTimeSqlHandlerDirty || printSqlTimeoutMillisDirty
				|| sqlFormaterDirty || sqlHighlightDirty;
	}

	private void doInitialize() throws Exception {
		// JSON provider: attempt initialization at startup (explicit config wins over
		// classpath detection; a missing JSON library only warns, it does not block
		// startup)
		org.sagacity.sqltoy.plugins.json.JsonProviders.initAtStartup(jsonProvider);
		logger.debug("start init sqltoy ..............................");
		// 默认 properties 与 dialectConfig 首占解耦:未自定义时只保证默认加载一次,不占坑
		SqlToyConstants.ensureDefaultPropertiesLoaded();
		// 加载sqltoy的各类参数,如db2是否要增加with
		// ur等,详见org/sagacity/sqltoy/sqltoy-default.properties
		if (dialectConfig != null && !dialectConfig.isEmpty()
				&& claimStaticStateOwned("dialectConfig", true)) {
			SqlToyConstants.applyDialectConfigOverlay(dialectConfig);
		}
		// update 2026-11-15 JVM级静态配置(functionConverts/keywordSign)延迟到initialize阶段首占生效,
		// 与dialectConfig等其它JVM级配置同一口径;原先在setter中即时写全局,后配置的上下文会静默覆盖前者
		applyJvmStaticConfig();
		// 设置分布式id缓存时效天数
		if (distributeIdCacheExpireDays != null && claimStaticStateOwned("distributeIdCacheExpireDays", true)) {
			SqlToyConstants.distributeIdCacheExpireDays = distributeIdCacheExpireDays;
		}
		// 设置分布式id计数key的命名空间(归一化成"ns:"形态后落静态字段,运行期直读)
		// 先归一化再判断:纯冒号/纯空白配置归一化后为空,等价于未配置,不得认领JVM级首占权
		// (否则会挡住同JVM后续真正配置命名空间的上下文)
		String normalizedDistributeIdKeyNamespace = SqlToyConstants
				.normalizeDistributeIdKeyNamespace(distributeIdKeyNamespace);
		if (!normalizedDistributeIdKeyNamespace.isEmpty()
				&& claimStaticStateOwned("distributeIdKeyNamespace", true)) {
			SqlToyConstants.distributeIdKeyNamespace = normalizedDistributeIdKeyNamespace;
		}
		// 设置默认区域(影响日期、数字格式化解析的区域符号)
		if (StringUtil.isNotBlank(defaultLocale) && claimStaticStateOwned("defaultLocale", true)) {
			SqlToyConstants.defaultLocale = SqlToyConstants.convertLocale(defaultLocale);
		}
		// 设置保留字:仅非空才认领,空配置不得占坑挡住后续真配置
		if (StringUtil.isNotBlank(reservedWords) && claimStaticStateOwned("reservedWords", true)) {
			ReservedWordsUtil.put(reservedWords);
		}
		// 初始化方言对应的类别代码，避免线程安全
		DataSourceUtils.initialize();
		if (firstBizCodeTrace != null && claimStaticStateOwned("firstBizCodeTrace", true)) {
			SqlExecuteStat.firstBizCodeTrace = firstBizCodeTrace;
		}
		// 设置方言映射(默认OSCAR==>gaussdb)
		if (dialectMap != null && !dialectMap.isEmpty() && claimStaticStateOwned("dialectMap", true)) {
			DataSourceUtils.dialectMap = dialectMap;
		}
		// 仅非空 map 才认领:字段默认 new IgnoreKeyCaseMap 永非 null,空 map 不得占坑
		if (dialectReturnPrimaryColumnCase != null && !dialectReturnPrimaryColumnCase.isEmpty()
				&& claimStaticStateOwned("dialectReturnPrimaryColumnCase", true)) {
			SqlToyConstants.dialectReturnPrimaryColumnCase = dialectReturnPrimaryColumnCase;
		}
		if (dynamicFecthCacheManager == null) {
			dynamicFecthCacheManager = new FIFODynamicFetchCacheManager();
			dynamicFecthCacheManager.initialize();
		}
		// 设置默认非spring等框架下的连接获取处理
		if (appContext == null && connectionFactory == null) {
			connectionFactory = new SimpleConnectionFactory();
		}
		// 设置sql注入关键词(不可被后初始化的context覆写削弱,安全攸关)
		if (sqlInjectionRegexes != null && sqlInjectionRegexes.length > 0
				&& claimStaticStateOwned("sqlInjectionRegexes", true)) {
			Pattern[] patterns = new Pattern[sqlInjectionRegexes.length];
			int index = 0;
			for (String regex : sqlInjectionRegexes) {
				patterns[index] = Pattern.compile(regex);
				index++;
			}
			SqlUtil.setSqlInjectionKeyWords(patterns);
		}
		// 初始化默认dataSource
		initDefaultDataSource();
		// 仅显式配置 worker/dataCenter/serverId 才认领;未配置不占权,雪花路径懒推算
		if ((workerId != null || dataCenterId != null || serverId != null)
				&& claimStaticStateOwned("workerAndDataCenterId", true)) {
			SqlToyConstants.setWorkerAndDataCenterId(workerId, dataCenterId, serverId);
			// 懒推算可能已缓存旧 idWorker:显式配置写入常量后必须重置,否则撞号
			org.sagacity.sqltoy.plugins.id.impl.SnowflakeIdGenerator.resetWorker();
		}
		// 初始化脚本加载器
		scriptLoader.initialize(this.debug, delayCheckSeconds, scriptCheckIntervalSeconds, breakWhenSqlRepeat);
		// update 2021-1-23 初始化翻译器,增加caffeine缓存支持
		if (translateCacheManager == null && "caffeine".equalsIgnoreCase(this.cacheType)) {
			translateManager.initialize(this, (TranslateCacheManager) BeanUtil
					.loadClass(translateCaffeineManagerClass, null).getDeclaredConstructor().newInstance(),
					delayCheckSeconds);
		} else {
			translateManager.initialize(this, translateCacheManager, delayCheckSeconds);
		}
		// FIFO 动态缓存容量淘汰/clear 时失效 cache-arg 倒排
		if (dynamicFecthCacheManager instanceof FIFODynamicFetchCacheManager) {
			((FIFODynamicFetchCacheManager) dynamicFecthCacheManager).setTranslateManager(translateManager);
		}
		// 动态缓存初始化(预留)
		if (dynamicCacheFetch != null) {
			dynamicCacheFetch.initialize(appContext);
		}
		// 初始化实体对象管理器(此功能已经无实际意义,已经改为即用即加载而非提前加载)
		entityManager.initialize(this);
		// JVM级运行参数:仅显式 setter 脏字段才认领整包,空配置 context 不得占坑
		if (hasRuntimeConstantsDirty() && claimStaticStateOwned("runtimeConstants", true)) {
			// 设置默认fetchSize
			SqlToyConstants.FETCH_SIZE = this.fetchSize;
			SqlToyConstants.executeSqlBlankToNull = this.executeSqlBlankToNull;
			// update 2026-9-23 realDialectFirst同步静态常量,便于后续环节随时获取
			SqlToyConstants.realDialectFirst = this.realDialectFirst;
			SqlToyConstants.DEFAULT_PAGE_SIZE = this.defaultPageSize;
			SqlToyConstants.localDateTimeFormat = this.localDateTimeFormat;
			SqlToyConstants.localTimeFormat = this.localTimeFormat;
			SqlToyConstants.defaultStatementTimeout = this.defaultStatementTimeout;
			SqlToyConstants.backslashEscaping = this.backslashEscaping;
			// 初始化sql执行统计的基本参数
			SqlExecuteStat.setDebug(this.debug);
			SqlExecuteStat.setOverTimeSqlHandler(overTimeSqlHandler);
			SqlExecuteStat.setPrintSqlTimeoutMillis(this.printSqlTimeoutMillis);
			// sql格式化
			SqlExecuteStat.setSqlFormater(this.sqlFormater);
			// debug sql ANSI 高亮
			SqlExecuteStat.setSqlHighlight(this.sqlHighlight);
		}
		// 未认领 runtimeConstants 时仍须填上生产默认日期格式(与字段默认/常量注释一致),
		// 不占首占权,避免裸 initialize 后 localDateTimeFormat 长期停留 null/auto
		if (SqlToyConstants.localDateTimeFormat == null) {
			SqlToyConstants.localDateTimeFormat = this.localDateTimeFormat;
		}
		if (SqlToyConstants.localTimeFormat == null) {
			SqlToyConstants.localTimeFormat = this.localTimeFormat;
		}
		// 字段加解密实现类初始化
		if (null != fieldsSecureProvider) {
			fieldsSecureProvider.initialize(this.encoding, securePrivateKey, securePublicKey);
		} else if (StringUtil.isNotBlank(securePrivateKey) && StringUtil.isNotBlank(securePublicKey)) {
			if (fieldsSecureProvider == null) {
				fieldsSecureProvider = new FieldsRSASecureProvider();
			}
			fieldsSecureProvider.initialize(this.encoding, securePrivateKey, securePublicKey);
		}
		// 默认的脱敏处理器
		if (desensitizeProvider == null) {
			desensitizeProvider = new DesensitizeDefaultProvider();
		}
		// 向数据库创建表结构、或更新表结构
		if (this.autoDDL != null && this.autoDDL == true) {
			DataSource createDDLDB = getDefaultDataSource();
			if (createDDLDB == null && dataSourceSelector != null) {
				createDDLDB = dataSourceSelector.getDataSource(appContext, null, null, null, null);
			}
			if (createDDLDB != null) {
				DDLFactory.createDDL(this, entityManager.getAllEntities(), createDDLDB);
			}
		}
		logger.debug("sqltoy init complete!");
	}

	/**
	 * 获取service并调用其指定方法获取报表数据(翻译缓存 service 模式/缓存变更检测复用)。
	 * <p>
	 * bean 不存在或调用失败时按 {@link #translateFetchFailPolicy} 处理:默认 fail-fast 抛
	 * IllegalArgumentException;warn 记完整堆栈后返回 null。
	 * </p>
	 * <p>
	 * 注意:本方法是公共 API,报表取数等非翻译场景也可能直接调用——这些调用方同样受
	 * translateFetchFailPolicy 控制(默认从"返回 null"变为抛异常),不能只当作翻译内部方法看待;
	 * beanName/method 为空白时视为未配置,直接返回 null,不触发失败策略。
	 * </p>
	 * 
	 * @param beanName
	 * @param method
	 * @param args
	 * @return
	 */
	public Object getServiceData(String beanName, String method, Object[] args) {
		if (StringUtil.isBlank(beanName) || StringUtil.isBlank(method)) {
			return null;
		}
		try {
			Object beanDefine = null;
			if (appContext.containsBean(beanName)) {
				beanDefine = appContext.getBean(beanName);
			} else if (beanName.indexOf(".") > 0) {
				// 经多加载器解析(优先TCCL),适配应用类在子加载器的环境
				beanDefine = appContext.getBean(BeanUtil.loadClass(beanName, null));
			} else {
				handleServiceDataFailure(beanName, method, "bean not found in appContext", null);
				return null;
			}
			return BeanUtil.invokeMethod(beanDefine, method, args);
		} catch (IllegalArgumentException e) {
			// 已由本方法 fail-fast 抛出,避免二次包装
			if (e.getMessage() != null && e.getMessage().startsWith("sqltoy: getServiceData")) {
				throw e;
			}
			handleServiceDataFailure(beanName, method, e.getMessage(), e);
			return null;
		} catch (Exception e) {
			handleServiceDataFailure(beanName, method, e.getMessage(), e);
			return null;
		}
	}

	/**
	 * getServiceData 失败处理:fail-fast 抛异常;warn 记完整堆栈后由调用方拿到 null。
	 *
	 * @param beanName bean 名或类名
	 * @param method   方法名
	 * @param reason   原因摘要
	 * @param cause    原始异常,可为 null
	 */
	private void handleServiceDataFailure(String beanName, String method, String reason, Throwable cause) {
		String message = "sqltoy: getServiceData failed, bean=" + beanName + ", method=" + method
				+ (reason == null || reason.isEmpty() ? "" : (", reason=" + reason));
		if (isTranslateFetchFailFast()) {
			if (cause == null) {
				throw new IllegalArgumentException(message);
			}
			throw new IllegalArgumentException(message, cause);
		}
		if (cause == null) {
			logger.error(message);
		} else {
			logger.error(message, cause);
		}
	}

	/**
	 * 从 {@link #appContext} 获取 bean。
	 * <p>
	 * 解析失败时记完整堆栈(含 cause)并返回 null——契约保持软失败,便于调用方按需判空;
	 * 框架内关键路径(如实体 {@code @Id(generator="@bean(...)")} )应对 null 响亮失败,避免静默装入空生成器。
	 * </p>
	 *
	 * @param beanName bean 名(String)或类型(Class)
	 * @return bean 实例;找不到或容器抛错时返回 null
	 */
	public Object getBean(Object beanName) {
		try {
			if (beanName instanceof String) {
				return appContext.getBean(beanName.toString());
			}
			return appContext.getBean((Class) beanName);
		} catch (Exception e) {
			// 旧日志两处 {} 却只传 e.getMessage(),bean 名丢失且无堆栈;对齐 getServiceData warn 路径打完整 cause
			logger.error("failed to get bean:{} from appContext!", beanName, e);
		}
		return null;
	}

	/**
	 * 获取数据源
	 * 
	 * @param dataSourceName
	 * @return
	 */
	public DataSource getDataSourceBean(String dataSourceName) {
		if (StringUtil.isBlank(dataSourceName)) {
			return null;
		}
		// 优先使用扩展来实现
		if (dataSourceSelector != null) {
			return dataSourceSelector.getDataSourceBean(appContext, dataSourceName);
		} else if (appContext.containsBean(dataSourceName)) {
			return (DataSource) appContext.getBean(dataSourceName);
		}
		return null;
	}

	/**
	 * 保留一个获取查询的sql(针对报表平台)
	 * 
	 * @param sqlKey
	 * @return
	 */
	public SqlToyConfig getSqlToyConfig(String sqlKey) {
		return getSqlToyConfig(sqlKey, SqlType.search, (getDialect() == null) ? "" : getDialect(), null);
	}

	public SqlToyConfig getSqlToyConfig(String sqlKey, SqlType sqlType, String dialect) {
		if (StringUtil.isBlank(sqlKey)) {
			throw new IllegalArgumentException(SqlToyConstants.NULL_SQL_MESSAGE);
		}
		return scriptLoader.getSqlConfig(sqlKey, sqlType, dialect, null,
				SqlType.search.equals(sqlType) ? true : SqlToyConstants.executeSqlBlankToNull);
	}

	/**
	 * 获取sql对应的配置模型(请阅读scriptLoader,硬code的sql对应模型也利用了内存来存放非每次都动态构造对象)
	 * 
	 * @param sqlKey
	 * @param sqlType
	 * @param dialect
	 * @param paramValues
	 * @return
	 */
	public SqlToyConfig getSqlToyConfig(String sqlKey, SqlType sqlType, String dialect, Object paramValues) {
		if (StringUtil.isBlank(sqlKey)) {
			throw new IllegalArgumentException(SqlToyConstants.NULL_SQL_MESSAGE);
		}
		return scriptLoader.getSqlConfig(sqlKey, sqlType, dialect, paramValues,
				SqlType.search.equals(sqlType) ? true : SqlToyConstants.executeSqlBlankToNull);
	}

	public SqlToyConfig getSqlToyConfig(QueryExecutor queryExecutor, SqlType sqlType, String dialect) {
		QueryExecutorExtend extend = queryExecutor.getInnerModel();
		String sqlKey = extend.sql;
		if (StringUtil.isBlank(sqlKey)) {
			throw new IllegalArgumentException(SqlToyConstants.NULL_SQL_MESSAGE);
		}
		boolean skipCompletion = false;
		// 动态解析xml并绑定id类型的查询
		if (extend.xmlBinding != null && StringUtil.isNotBlank(extend.xmlBinding.getXml())) {
			SqlToyConfig sqlToyConfig = scriptLoader.getSqlToyConfig(sqlKey);
			LocalDateTime lastUpdateTime = extend.xmlBinding.getLastUpdateTime();
			skipCompletion = true;
			if (sqlToyConfig == null
					|| (lastUpdateTime != null && sqlToyConfig.getLastUpdateTime() != null
							&& lastUpdateTime.isAfter(sqlToyConfig.getLastUpdateTime()))
					|| (lastUpdateTime != null && sqlToyConfig.getLastUpdateTime() == null)) {
				try {
					logger.debug("sqlKey={} is first invoked or its last modified time changed, reparse the xml!",
							sqlKey);
					sqlToyConfig = scriptLoader.parseSqlSagment(extend.xmlBinding.getXml(), sqlKey);
					// 覆盖id
					sqlToyConfig.setId(sqlKey);
					sqlToyConfig.setLastUpdateTime(lastUpdateTime);
					// 不可用查询方言覆盖dialect标签:base是按全局方言(解析方言)渲染的形态,
					// getDialectSql靠标签判断是否早退,标签改成查询方言会让错误形态的sql跳过适配直发当前库
					// sqlToyConfig.setDialect(dialect);
					sqlToyConfig.setSqlType(sqlType);
					// 放入缓存
					scriptLoader.putSqlToyConfig(sqlToyConfig);
				} catch (Exception e) {
					logger.error("getSqlToyConfig method execution failed", e);
					throw new IllegalArgumentException(
							"The dynamically passed sql xml content or format is invalid!" + e.getMessage());
				}
			} else {
				logger.debug(
						"sqlKey={} already exists in cache and its last modified time is unchanged, get config from cache directly!",
						sqlKey);
			}
		}
		// 查询语句补全select * from table,避免一些sql直接从from 开始
		if (!skipCompletion && SqlType.search.equals(sqlType)) {
			if (queryExecutor.getInnerModel().resultType != null) {
				sqlKey = SqlUtil.completionSql(this, (Class) queryExecutor.getInnerModel().resultType, sqlKey);
			} // update 2021-12-7 sql 类似 from table where xxxx 形式，补全select *
			else if (!SqlConfigParseUtils.isNamedQuery(sqlKey)
					&& StringUtil.matches(sqlKey.toLowerCase(Locale.ROOT).trim(), "^from\\W")) {
				sqlKey = "select * ".concat(sqlKey);
			}
		}
		SqlToyConfig config = scriptLoader.getSqlConfig(sqlKey, sqlType, dialect,
				QueryExecutorBuilder.getParamValues(queryExecutor), extend.blankToNull);
		if (config != null && StringUtil.isNotBlank(extend.countSql)) {
			QueryExecutorBuilder.checkCountSqlConflict(config, extend.countSql);
			return config.clone();
		}
		return config;
	}

	/**
	 * @return the scriptLoader
	 */
	public SqlScriptLoader getScriptLoader() {
		return scriptLoader;
	}

	/**
	 * update 2026-9-23 realDialectFirst开启时按连接档案的真实方言重解析sqlId变体:顶层查询的变体在连接外按配置方言解析完成
	 * (线程档案未绑定),查询管线统一预处理入口在连接回调内profile在手,由此补齐重解析时机;真实方言与配置方言
	 * 一致、非sqlId形式或真实方言变体不存在时返回原config(配置方言变体不降级为base)
	 *
	 * @param sqlKey       dao层原始传入的sqlId(或sql内容)
	 * @param sqlToyConfig 连接外已解析的sql配置模型
	 * @param profile      当前连接的数据库特征档案(含真实方言)
	 * @return 真实方言变体存在时为变体config,否则为原config
	 */
	public SqlToyConfig resolveRealDialectVariant(String sqlKey, SqlToyConfig sqlToyConfig, DBProfile profile) {
		if (!realDialectFirst || sqlToyConfig == null || profile == null || !SqlConfigParseUtils.isNamedQuery(sqlKey)) {
			return sqlToyConfig;
		}
		String realDialect = profile.getRealDialect();
		if (StringUtil.isBlank(realDialect) || realDialect.equalsIgnoreCase(profile.getDialect())) {
			return sqlToyConfig;
		}
		SqlToyConfig variant = scriptLoader.getDialectVariant(sqlKey, realDialect.toLowerCase(Locale.ROOT));
		if (variant == null) {
			return sqlToyConfig;
		}
		// update 2026-9-23
		// 标记经realDialect变体匹配选中:其函数/保留字替换方言跟随真实方言(未命中变体回退base的sql不打标记,保持配置方言行为)
		variant.markRealDialectMatched();
		return variant;
	}

	/**
	 * @return the realDialectFirst
	 */
	public boolean isRealDialectFirst() {
		return realDialectFirst;
	}

	/**
	 * @param realDialectFirst the realDialectFirst to set
	 */
	public void setRealDialectFirst(boolean realDialectFirst) {
		if (this.realDialectFirst != realDialectFirst) {
			this.realDialectFirstDirty = true;
		}
		this.realDialectFirst = realDialectFirst;
		scriptLoader.setRealDialectFirst(realDialectFirst);
	}

	/**
	 * @param workerId the workerId to set
	 */
	public void setWorkerId(Integer workerId) {
		this.workerId = workerId;
	}

	/**
	 * @param dataCenterId the dataCenterId to set
	 */
	public void setDataCenterId(Integer dataCenterId) {
		this.dataCenterId = dataCenterId;
	}

	/**
	 * @param serverId the serverId to set
	 */
	public void setServerId(Integer serverId) {
		this.serverId = serverId;
	}

	/**
	 * @return the batchSize
	 */
	public int getBatchSize() {
		return batchSize;
	}

	/**
	 * @param batchSize the batchSize to set
	 */
	public void setBatchSize(int batchSize) {
		// 必须要大于零
		if (batchSize > 0) {
			this.batchSize = batchSize;
		}
	}

	/**
	 * 返回sharding策略实例
	 * 
	 * @param strategyName
	 * @return
	 */
	public ShardingStrategy getShardingStrategy(String strategyName) {
		return shardingStrategys.computeIfAbsent(strategyName, key -> {
			ShardingStrategy strategy = (ShardingStrategy) appContext.getBean(key);
			return strategy != null ? strategy : null;
		});
	}

	/**
	 * @param shardingStrategys the shardingStrategys to set
	 */
	public void setShardingStrategys(Map<String, ShardingStrategy> shardingStrategys) {
		this.shardingStrategys = new ConcurrentHashMap<>(shardingStrategys);
	}

	/**
	 * @return the entityManager
	 */
	public EntityManager getEntityManager() {
		return entityManager;
	}

	public EntityMeta getEntityMeta(Class<?> entityClass) {
		return entityManager.getEntityMeta(this, entityClass);
	}

	/**
	 * 根据表名获取实体对象的信息(需要配置:spring.sqltoy.packagesToScan 提前加载pojo,sqltoy 默认是无需配置即用即载)
	 * 
	 * @param tableName
	 * @return
	 */
	public EntityMeta getEntityMeta(String tableName) {
		return entityManager.getEntityMeta(tableName);
	}

	/**
	 * 判断是否是实体bean
	 * 
	 * @param entityClass
	 * @return
	 */
	public boolean isEntity(Class<?> entityClass) {
		return entityManager.isEntity(this, entityClass);
	}

	/**
	 * <p>
	 * <li>1、第一步调用解析，注意是单个sqlId的片段</li>
	 * <li>2、根据业务情况，调整id,sqlToyConfig.setId(),注意:这步并非必要,当报表平台时,报表里面多个sql,每个id在本报表范围内唯一，当很多个报表时会冲突，所以需要整合rptId+sqlId</li>
	 * <li>3、putSqlToyConfig(SqlToyConfig sqlToyConfig) 放入交由sqltoy统一管理</li>
	 * </p>
	 * 
	 * 提供可以动态增加解析sql片段配置的接口,完成SqltoyConfig模型的构造(用于第三方平台集成，如报表平台等)，
	 * 
	 * @param sqlSegment
	 * @return
	 * @throws Exception
	 */
	public synchronized SqlToyConfig parseSqlSegment(Object sqlSegment) throws Exception {
		return scriptLoader.parseSqlSagment(sqlSegment);
	}

	/**
	 * 将构造好的SqlToyConfig放入交给sqltoy统一托管(在托管前可以对id进行重新组合确保id的唯一性,比如报表平台，将rptId+sqlId组合成一个全局唯一的id)
	 * 
	 * @param sqlToyConfig
	 * @throws Exception
	 */
	public synchronized void putSqlToyConfig(SqlToyConfig sqlToyConfig) throws Exception {
		scriptLoader.putSqlToyConfig(sqlToyConfig);
	}

	public void removeSql(String sqlId) {
		scriptLoader.removeSql(sqlId);
	}

	/**
	 * 开放sql文件动态交由开发者挂载
	 * 
	 * @param sqlFile
	 * @throws Exception
	 */
	public synchronized void parseSqlFile(Object sqlFile) throws Exception {
		scriptLoader.parseSqlFile(sqlFile);
	}

	/**
	 * @return the dialect
	 */
	public String getDialect() {
		return dialect;
	}

	/**
	 * 规整方言定义，避免设置的名称跟系统定义不一致(一般无需设置)
	 * 
	 * @param dialect the dialect to set
	 */
	public void setDialect(String dialect) {
		if (StringUtil.isBlank(dialect)) {
			return;
		}
		// 规范数据库方言命名(避免方言和版本一起定义)
		String tmp = dialect.toLowerCase(Locale.ROOT);
		if (tmp.startsWith(Dialect.MYSQL)) {
			this.dialect = Dialect.MYSQL;
		} else if (tmp.startsWith(Dialect.ORACLE11)) {
			this.dialect = Dialect.ORACLE11;
		} else if (tmp.startsWith(Dialect.ORACLE)) {
			this.dialect = Dialect.ORACLE;
		} else if (tmp.startsWith(Dialect.POSTGRESQL)) {
			this.dialect = Dialect.POSTGRESQL;
			String version = tmp.replace(Dialect.POSTGRESQL, "");
			if (NumberUtil.isInteger(version) && Integer.parseInt(version) < 15) {
				this.dialect = Dialect.POSTGRESQL14;
			}
		} else if (tmp.startsWith(Dialect.GREENPLUM)) {
			this.dialect = Dialect.POSTGRESQL;
		} else if (tmp.startsWith(Dialect.DB2)) {
			this.dialect = Dialect.DB2;
		} else if (tmp.startsWith(Dialect.SQLSERVER) || tmp.startsWith(Dialect.MSSQL)) {
			this.dialect = Dialect.SQLSERVER;
		} else if (tmp.startsWith(Dialect.SQLITE)) {
			this.dialect = Dialect.SQLITE;
		} else if (tmp.startsWith(Dialect.GAUSSDB)) {
			this.dialect = Dialect.GAUSSDB;
		} else if (tmp.startsWith(Dialect.MOGDB)) {
			this.dialect = Dialect.MOGDB;
		} else if (tmp.startsWith(Dialect.MARIADB)) {
			this.dialect = Dialect.MARIADB;
		} else if (tmp.startsWith(Dialect.CLICKHOUSE)) {
			this.dialect = Dialect.CLICKHOUSE;
		} else if (tmp.startsWith(Dialect.OCEANBASE)) {
			this.dialect = Dialect.OCEANBASE;
		} else if (tmp.startsWith(Dialect.DM)) {
			this.dialect = Dialect.DM;
		} else if (tmp.startsWith(Dialect.TIDB)) {
			this.dialect = Dialect.TIDB;
		} else if (tmp.startsWith(Dialect.KINGBASE)) {
			this.dialect = Dialect.KINGBASE;
		} else if (tmp.startsWith(Dialect.HIGHGO)) {
			this.dialect = Dialect.HIGHGO;
		} else if (tmp.startsWith(Dialect.IMPALA) || tmp.contains("kudu")) {
			this.dialect = Dialect.IMPALA;
		} else if (tmp.startsWith(Dialect.TDENGINE)) {
			this.dialect = Dialect.TDENGINE;
		} else if (tmp.startsWith(Dialect.IOTDB)) {
			this.dialect = Dialect.IOTDB;
		} else if (tmp.startsWith(Dialect.ES)) {
			this.dialect = Dialect.ES;
		} else if (tmp.startsWith(Dialect.H2)) {
			this.dialect = Dialect.H2;
		} else if (tmp.startsWith(Dialect.OSCAR)) {
			this.dialect = Dialect.OSCAR;
		} else if (tmp.startsWith(Dialect.VASTBASE)) {
			this.dialect = Dialect.VASTBASE;
		} else if (tmp.startsWith(Dialect.OPENGAUSS)) {
			this.dialect = Dialect.OPENGAUSS;
		} else if (tmp.startsWith(Dialect.STARDB)) {
			this.dialect = Dialect.STARDB;
		} else if (tmp.startsWith(Dialect.DORIS)) {
			this.dialect = Dialect.DORIS;
		} else if (tmp.startsWith(Dialect.STARROCKS)) {
			this.dialect = Dialect.STARROCKS;
		} else if (tmp.startsWith(Dialect.HANA)) {
			this.dialect = Dialect.HANA;
		} else {
			this.dialect = dialect;
		}
		scriptLoader.setDialect(this.dialect);
	}

	/**
	 * @return the debug
	 */
	public boolean isDebug() {
		return SqlExecuteStat.getShowSql() == null ? debug : SqlExecuteStat.getShowSql();
	}

	/**
	 * @param debug the debug to set
	 */
	public void setDebug(boolean debug) {
		if (this.debug != debug) {
			this.debugDirty = true;
		}
		this.debug = debug;
	}

	/**
	 * @param packagesToScan the packagesToScan to set
	 */
	public void setPackagesToScan(String[] packagesToScan) {
		entityManager.setPackagesToScan(packagesToScan);
	}

	/**
	 * @return the pageFetchSizeLimit
	 */
	public int getPageFetchSizeLimit() {
		return pageFetchSizeLimit;
	}

	/**
	 * @param pageFetchSizeLimit the pageFetchSizeLimit to set
	 */
	public void setPageFetchSizeLimit(int pageFetchSizeLimit) {
		this.pageFetchSizeLimit = pageFetchSizeLimit;
	}

	/**
	 * @param recursive the recursive to set
	 */
	public void setRecursive(boolean recursive) {
		entityManager.setRecursive(recursive);
	}

	/**
	 * @param annotatedClasses the annotatedClasses to set
	 */
	public void setAnnotatedClasses(String[] annotatedClasses) {
		entityManager.setAnnotatedClasses(annotatedClasses);
	}

	public void setDialectConfig(Map<String, String> dialectConfig) {
		this.dialectConfig = dialectConfig;
	}

	public void setSqlResourcesDir(String sqlResourcesDir) {
		scriptLoader.setSqlResourcesDir(sqlResourcesDir);
	}

	public void setSqlResources(List<String> sqlResources) {
		scriptLoader.setSqlResources(sqlResources);
	}

	public void setEncoding(String encoding) {
		this.encoding = encoding;
		scriptLoader.setEncoding(encoding);
	}

	/**
	 * functionConverts=close表示关闭
	 * <p>
	 * update 2026-11-15
	 * 仅记录配置,由initialize阶段经claimStaticState首占生效(见applyJvmStaticConfig),
	 * 避免setter即时写JVM全局导致后配置者覆盖先初始化上下文的语义
	 * </p>
	 * 
	 * @param functionConverts the functionConverts to set
	 */
	public void setFunctionConverts(Object functionConverts) {
		this.functionConverts = functionConverts;
	}

	/**
	 * @param translateConfig the translateConfig to set
	 */
	public void setTranslateConfig(String translateConfig) {
		translateManager.setTranslateConfig(translateConfig);
	}

	public AppContext getAppContext() {
		return appContext;
	}

	public void setAppContext(AppContext appContext) {
		this.appContext = appContext;
	}

	public void initDefaultDataSource() {
		if (StringUtil.isNotBlank(defaultDataSourceName)) {
			this.defaultDataSource = getDataSourceBean(defaultDataSourceName);
		}
	}

	public DataSource getDefaultDataSource() {
		return defaultDataSource;
	}

	/**
	 * @param elasticEndpointList the elasticConfigs to set
	 */
	public void setElasticEndpoints(List<ElasticEndpoint> elasticEndpointList) {
		if (elasticEndpointList == null || elasticEndpointList.isEmpty()) {
			return;
		}
		// 第一个作为默认值(defaultElastic初始值为"default"哨兵,未显式配置时用第一个endpoint)
		if (StringUtil.isBlank(defaultElastic) || "default".equals(defaultElastic)) {
			defaultElastic = elasticEndpointList.get(0).getId();
		}
		for (ElasticEndpoint config : elasticEndpointList) {
			// 初始化restClient
			config.initRestClient();
			elasticEndpoints.put(config.getId().toLowerCase(Locale.ROOT), config);
		}
	}

	public ElasticEndpoint getElasticEndpoint(String id) {
		ElasticEndpoint result = elasticEndpoints
				.get(StringUtil.isBlank(id) ? defaultElastic : id.toLowerCase(Locale.ROOT));
		// 取不到,则可能sql中自定义url地址,自行构建模型，按指定的url进行查询
		if (result == null) {
			// 自定义url端点按url缓存:连接池随端点复用,destroy时统一关闭
			final String customKey = (id == null) ? "" : id.toLowerCase(Locale.ROOT);
			result = customElasticEndpoints.computeIfAbsent(customKey, key -> new ElasticEndpoint(id));
		}
		return result;
	}

	/**
	 * @return the printSqlTimeoutMillis
	 */
	public int getPrintSqlTimeoutMillis() {
		return printSqlTimeoutMillis;
	}

	/**
	 * @param printSqlTimeoutMillis the printSqlTimeoutMillis to set
	 */
	public void setPrintSqlTimeoutMillis(int printSqlTimeoutMillis) {
		if (this.printSqlTimeoutMillis != printSqlTimeoutMillis) {
			this.printSqlTimeoutMillisDirty = true;
		}
		this.printSqlTimeoutMillis = printSqlTimeoutMillis;
	}

	/**
	 * update 2026-11-15
	 * 仅记录配置,由initialize阶段经claimStaticState首占生效(见applyJvmStaticConfig)
	 * 
	 * @param keywordSign the keywordSign to set
	 */
	public void setKeywordSign(String keywordSign) {
		this.keywordSign = keywordSign;
	}

	/**
	 * @param scriptCheckIntervalSeconds the scriptCheckIntervalSeconds to set
	 */
	public void setScriptCheckIntervalSeconds(int scriptCheckIntervalSeconds) {
		this.scriptCheckIntervalSeconds = scriptCheckIntervalSeconds;
	}

	public void setDelayCheckSeconds(int delayCheckSeconds) {
		this.delayCheckSeconds = delayCheckSeconds;
	}

	public void setTranslateCacheManager(TranslateCacheManager translateCacheManager) {
		this.translateCacheManager = translateCacheManager;
	}

	public String getDefaultElastic() {
		return defaultElastic;
	}

	public void setDefaultElastic(String defaultElastic) {
		this.defaultElastic = defaultElastic;
	}

	/**
	 * @param reservedWords the reservedWords to set
	 */
	public void setReservedWords(String reservedWords) {
		this.reservedWords = reservedWords;
	}

	/**
	 * @return the typeHandler
	 */
	public TypeHandler getTypeHandler() {
		return typeHandler;
	}

	/**
	 * @param typeHandler the typeHandler to set
	 */
	public void setTypeHandler(TypeHandler typeHandler) {
		this.typeHandler = typeHandler;
	}

	/**
	 * @param cacheType the cacheType to set
	 */
	public void setCacheType(String cacheType) {
		this.cacheType = cacheType;
	}

	/**
	 * 销毁context持有的资源;JVM级静态配置(dialectMap、注入关键词、workerId等)按首个生效策略,
	 * 持有者销毁时释放首占权并还原框架默认,之后新context可再次认领。
	 * 注意:若同JVM仍有其它存活context依赖这些全局静态,销毁持有者会导致其读到默认值。
	 */
	public void destroy() {
		try {
			scriptLoader.destroy();
			if (translateManager != null) {
				translateManager.destroy();
			}
			if (dynamicFecthCacheManager != null) {
				dynamicFecthCacheManager.destroy();
			}
			// 关闭ElasticSearch rest5客户端(含语句级超时的客户端组合)
			if (elasticEndpoints != null) {
				for (ElasticEndpoint endpoint : elasticEndpoints.values()) {
					endpoint.close();
				}
			}
			// 自定义url端点同样持有rest5客户端资源
			for (ElasticEndpoint endpoint : customElasticEndpoints.values()) {
				endpoint.close();
			}
			customElasticEndpoints.clear();
		} catch (Exception e) {
			// 清理失败仅记录,不能中断其余资源的销毁
			logger.error("exception occurred during sqltoy context resource destroy!", e);
		} finally {
			// processSql 结构缓存为带容量上限的JVM级静态表,键含完整SQL/方言/转义口径,与context实例无关;
			// 不能因单个context销毁清空其它context仍可复用的缓存条目,由全局容量策略自然淘汰
			// 无论实例资源清理是否异常,持有者都必须释放 JVM 静态首占,避免锁死后续上下文
			releaseOwnedStaticState();
		}
	}

	/**
	 * @return the dataSourceSelector
	 */
	public DataSourceSelector getDataSourceSelector() {
		return dataSourceSelector;
	}

	/**
	 * @param dataSourceSelector the dataSourceSelector to set
	 */
	public void setDataSourceSelector(DataSourceSelector dataSourceSelector) {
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
		if (this.fetchSize != fetchSize) {
			this.fetchSizeDirty = true;
		}
		this.fetchSize = fetchSize;
	}

	public void setDefaultDataSource(DataSource defaultDataSource) {
		this.defaultDataSource = defaultDataSource;
	}

	public void setDefaultDataSourceName(String defaultDataSourceName) {
		this.defaultDataSourceName = defaultDataSourceName;
	}

	public void setConnectionFactory(ConnectionFactory connectionFactory) {
		this.connectionFactory = connectionFactory;
	}

	public Connection getConnection(DataSource datasource) {
		return connectionFactory.getConnection(datasource);
	}

	public void releaseConnection(Connection conn, DataSource dataSource) {
		connectionFactory.releaseConnection(conn, dataSource);
	}

	public void setBreakWhenSqlRepeat(boolean breakWhenSqlRepeat) {
		this.breakWhenSqlRepeat = breakWhenSqlRepeat;
	}

	public void setSecurePrivateKey(String securePrivateKey) {
		this.securePrivateKey = securePrivateKey;
	}

	public void setSecurePublicKey(String securePublicKey) {
		this.securePublicKey = securePublicKey;
	}

	public void setFieldsSecureProvider(FieldsSecureProvider fieldsSecureProvider) {
		this.fieldsSecureProvider = fieldsSecureProvider;
	}

	public FieldsSecureProvider getFieldsSecureProvider() {
		return fieldsSecureProvider;
	}

	public DesensitizeProvider getDesensitizeProvider() {
		return desensitizeProvider;
	}

	public void setDesensitizeProvider(DesensitizeProvider desensitizeProvider) {
		this.desensitizeProvider = desensitizeProvider;
	}

	public FilterHandler getCustomFilterHandler() {
		return customFilterHandler;
	}

	public void setCustomFilterHandler(FilterHandler customFilterHandler) {
		this.customFilterHandler = customFilterHandler;
	}

	public void setTranslateCaffeineManagerClass(String translateCaffeineManagerClass) {
		this.translateCaffeineManagerClass = translateCaffeineManagerClass;
	}

	public String getDistributeIdGeneratorClass() {
		return distributeIdGeneratorClass;
	}

	public void setDistributeIdGeneratorClass(String distributeIdGeneratorClass) {
		this.distributeIdGeneratorClass = distributeIdGeneratorClass;
	}

	public String getMongoQueryClass() {
		return mongoQueryClass;
	}

	public String getJsonProvider() {
		return jsonProvider;
	}

	public void setJsonProvider(String jsonProvider) {
		this.jsonProvider = jsonProvider;
	}

	public void setMongoQueryClass(String mongoQueryClass) {
		this.mongoQueryClass = mongoQueryClass;
	}

	public OverTimeSqlHandler getOverTimeSqlHandler() {
		return overTimeSqlHandler;
	}

	public void setOverTimeSqlHandler(OverTimeSqlHandler overTimeSqlHandler) {
		if (!java.util.Objects.equals(this.overTimeSqlHandler, overTimeSqlHandler)) {
			this.overTimeSqlHandlerDirty = true;
		}
		this.overTimeSqlHandler = overTimeSqlHandler;
	}

	/**
	 * 获取执行最慢的sql
	 * 
	 * @param size     提取记录数量
	 * @param hasSqlId 是否是xml中定义含id的sql(另外一种就是代码中直接写的sql)
	 * @return
	 */
	public List<OverTimeSql> getSlowestSql(int size, boolean hasSqlId) {
		return overTimeSqlHandler.getSlowest(size, hasSqlId);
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

	public List<SqlInterceptor> getSqlInterceptors() {
		return sqlInterceptors;
	}

	public boolean hasSqlInterceptors() {
		if (sqlInterceptors == null || sqlInterceptors.isEmpty()) {
			return false;
		}
		return true;
	}

	public void setSqlInterceptors(List<SqlInterceptor> sqlInterceptors) {
		this.sqlInterceptors = sqlInterceptors;
	}

	public boolean isSplitMergeInto() {
		return splitMergeInto;
	}

	public void setSplitMergeInto(boolean splitMergeInto) {
		this.splitMergeInto = splitMergeInto;
	}

	public boolean isHumpMapResultTypeLabel() {
		return humpMapResultTypeLabel;
	}

	public void setHumpMapResultTypeLabel(boolean humpMapResultTypeLabel) {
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
		if (this.executeSqlBlankToNull != executeSqlBlankToNull) {
			this.executeSqlBlankToNullDirty = true;
		}
		this.executeSqlBlankToNull = executeSqlBlankToNull;
	}

	public Boolean getOverPageToFirst() {
		return overPageToFirst;
	}

	public void setOverPageToFirst(Boolean overPageToFirst) {
		this.overPageToFirst = overPageToFirst;
	}

	public void setTaskExecutorName(String taskExecutorName) {
		this.taskExecutorName = taskExecutorName;
	}

	public Executor getTaskExecutor() {
		if (StringUtil.isBlank(taskExecutorName) || !appContext.containsBean(taskExecutorName)) {
			return taskExecutor;
		} else {
			return (Executor) appContext.getBean(taskExecutorName);
		}
	}

	public void setTaskExecutor(Executor taskExecutor) {
		this.taskExecutor = taskExecutor;
	}

	/**
	 * @param sqlFormater the sqlFormater to set
	 */
	public void setSqlFormater(SqlFormater sqlFormater) {
		if (!java.util.Objects.equals(this.sqlFormater, sqlFormater)) {
			this.sqlFormaterDirty = true;
		}
		this.sqlFormater = sqlFormater;
	}

	public boolean isSqlHighlight() {
		return sqlHighlight;
	}

	public void setSqlHighlight(boolean sqlHighlight) {
		if (this.sqlHighlight != sqlHighlight) {
			this.sqlHighlightDirty = true;
		}
		this.sqlHighlight = sqlHighlight;
	}

	public void setDefaultPageSize(int defaultPageSize) {
		if (this.defaultPageSize != defaultPageSize) {
			this.defaultPageSizeDirty = true;
		}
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

	/**
	 * 设置翻译缓存拉取失败策略。合法值:fail-fast / warn(及同义 failfast、throw /
	 * soft、legacy);空白回落 fail-fast,无法识别的值回落 fail-fast 并告警(避免拼写错误静默变成 fail-fast)。
	 *
	 * @param translateFetchFailPolicy 失败策略
	 */
	public void setTranslateFetchFailPolicy(String translateFetchFailPolicy) {
		String parsed = parseTranslateFetchFailPolicy(translateFetchFailPolicy);
		if (parsed == null) {
			logger.warn(
					"sqltoy: unrecognized translateFetchFailPolicy [{}], fallback to fail-fast; expected fail-fast|warn (synonyms: failfast/throw, soft/legacy)",
					translateFetchFailPolicy);
			parsed = TRANSLATE_FETCH_FAIL_POLICY_FAIL_FAST;
		}
		this.translateFetchFailPolicy = parsed;
	}

	/**
	 * 当前是否为翻译缓存拉取 fail-fast。
	 *
	 * @return true 表示失败应抛异常
	 */
	public boolean isTranslateFetchFailFast() {
		// 策略已在 setTranslateFetchFailPolicy 归一化,直接比较,不在每次读取时重复归一
		return TRANSLATE_FETCH_FAIL_POLICY_FAIL_FAST.equals(translateFetchFailPolicy);
	}

	/**
	 * 归一化翻译缓存拉取失败策略。
	 *
	 * @param policy 原始配置
	 * @return fail-fast 或 warn
	 */
	public static String normalizeTranslateFetchFailPolicy(String policy) {
		String parsed = parseTranslateFetchFailPolicy(policy);
		return (parsed == null) ? TRANSLATE_FETCH_FAIL_POLICY_FAIL_FAST : parsed;
	}

	/**
	 * 解析翻译缓存拉取失败策略。
	 *
	 * @param policy 原始配置
	 * @return fail-fast / warn;空白按默认 fail-fast;无法识别返回 null(由调用方决定告警/回落)
	 */
	private static String parseTranslateFetchFailPolicy(String policy) {
		if (policy == null || policy.trim().isEmpty()) {
			return TRANSLATE_FETCH_FAIL_POLICY_FAIL_FAST;
		}
		String normalized = policy.trim().toLowerCase(java.util.Locale.ROOT);
		if (TRANSLATE_FETCH_FAIL_POLICY_WARN.equals(normalized) || "soft".equals(normalized)
				|| "legacy".equals(normalized)) {
			return TRANSLATE_FETCH_FAIL_POLICY_WARN;
		}
		if (TRANSLATE_FETCH_FAIL_POLICY_FAIL_FAST.equals(normalized) || "failfast".equals(normalized)
				|| "throw".equals(normalized)) {
			return TRANSLATE_FETCH_FAIL_POLICY_FAIL_FAST;
		}
		return null;
	}

	/**
	 * @param dialectMap the dialectMap to set
	 */
	public void setDialectMap(Map<String, String> dialectMap) {
		if (dialectMap != null && !dialectMap.isEmpty()) {
			this.dialectMap = new IgnoreKeyCaseMap<String, String>(dialectMap);
		}
	}

	/**
	 * @param localDateTimeFormat the localDateTimeFormat to set
	 */
	public void setLocalDateTimeFormat(String localDateTimeFormat) {
		if (!java.util.Objects.equals(this.localDateTimeFormat, localDateTimeFormat)) {
			this.localDateTimeFormatDirty = true;
		}
		this.localDateTimeFormat = localDateTimeFormat;
	}

	/**
	 * @param localTimeFormat the localTimeFormat to set
	 */
	public void setLocalTimeFormat(String localTimeFormat) {
		if (!java.util.Objects.equals(this.localTimeFormat, localTimeFormat)) {
			this.localTimeFormatDirty = true;
		}
		this.localTimeFormat = localTimeFormat;
	}

	/**
	 * @return the dialectDDLGenerator
	 */
	public DialectDDLGenerator getDialectDDLGenerator() {
		return dialectDDLGenerator;
	}

	/**
	 * @param dialectDDLGenerator the dialectDDLGenerator to set
	 */
	public void setDialectDDLGenerator(DialectDDLGenerator dialectDDLGenerator) {
		this.dialectDDLGenerator = dialectDDLGenerator;
	}

	public void setFirstBizCodeTrace(FirstBizCodeTrace firstBizCodeTrace) {
		this.firstBizCodeTrace = firstBizCodeTrace;
	}

	/**
	 * @return the dialectReturnPrimaryColumnCase
	 */
	public IgnoreKeyCaseMap<String, String> getDialectReturnPrimaryColumnCase() {
		return dialectReturnPrimaryColumnCase;
	}

	/**
	 * @param dialectReturnPrimaryColumnCase the dialectReturnPrimaryColumnCase to
	 *                                       set
	 */
	public void setDialectReturnPrimaryColumnCase(IgnoreKeyCaseMap<String, String> dialectReturnPrimaryColumnCase) {
		this.dialectReturnPrimaryColumnCase = dialectReturnPrimaryColumnCase;
	}

	/**
	 * @return the dynamicCacheFetch
	 */
	public DynamicCacheFetch getDynamicCacheFetch() {
		return dynamicCacheFetch;
	}

	/**
	 * @param dynamicCacheFetch the dynamicCacheFetch to set
	 */
	public void setDynamicCacheFetch(DynamicCacheFetch dynamicCacheFetch) {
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

	public DynamicFecthCacheManager getDynamicFecthCacheManager() {
		return dynamicFecthCacheManager;
	}

	public void setDynamicFecthCacheManager(DynamicFecthCacheManager dynamicFecthCacheManager) {
		this.dynamicFecthCacheManager = dynamicFecthCacheManager;
	}

	public void setDefaultStatementTimeout(Integer defaultStatementTimeout) {
		if (!java.util.Objects.equals(this.defaultStatementTimeout, defaultStatementTimeout)) {
			this.defaultStatementTimeoutDirty = true;
		}
		this.defaultStatementTimeout = defaultStatementTimeout;
	}

	public Boolean getBackslashEscaping() {
		return backslashEscaping;
	}

	public void setBackslashEscaping(Boolean backslashEscaping) {
		if (!java.util.Objects.equals(this.backslashEscaping, backslashEscaping)) {
			this.backslashEscapingDirty = true;
		}
		this.backslashEscaping = backslashEscaping;
	}

	/**
	 * @return the defaultLocale
	 */
	public String getDefaultLocale() {
		return defaultLocale;
	}

	/**
	 * @param defaultLocale the defaultLocale to set,如:zh_CN、en-US,为空保持默认null
	 */
	public void setDefaultLocale(String defaultLocale) {
		if (StringUtil.isBlank(defaultLocale)) {
			return;
		}
		this.defaultLocale = defaultLocale.trim();
	}
}
