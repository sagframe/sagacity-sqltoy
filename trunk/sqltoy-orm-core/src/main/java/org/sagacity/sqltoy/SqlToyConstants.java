package org.sagacity.sqltoy;

import java.io.IOException;
import java.io.InputStream;
import java.time.ZoneId;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.utils.DateUtil;
import org.sagacity.sqltoy.utils.FileUtil;
import org.sagacity.sqltoy.utils.IdUtil;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description sqlToy的基础常量参数定义
 * @author zhongxuchen
 * @version v1.0,Date:2014-12-26
 */
public class SqlToyConstants {

	/**
	 * 定义日志
	 */
	protected final static Logger logger = LoggerFactory.getLogger(SqlToyConstants.class);

	/**
	 * 符号对,用来提取字符串中对称字符的过滤,如:{ name(){} }，第一个{对称的符合}是最后一位
	 */
	public static HashMap<String, String> filters = new HashMap<String, String>() {
		private static final long serialVersionUID = 1636155921862321269L;
		{
			put("(", ")");
			put("'", "'");
			put("\"", "\"");
			put("[", "]");
			put("{", "}");
		}
	};

	// 目前还不支持此功能的提醒
	public static String UN_SUPPORT_MESSAGE = "This feature is currently not supported!";

	public static final String DEFAULT_NULL = "_SQLTOY_NULL_FLAG";

	public static String UN_MATCH_DIALECT_MESSAGE = "Failed to correctly match the corresponding database dialect!";

	/**
	 * update 2026-9-13 sql/sqlId均未指定的统一异常文案(收编4处重复字面量)
	 */
	public static final String NULL_SQL_MESSAGE = "sql or sqlId is null!";

	/**
	 * update 2026-9-4 判断sql中是否存在union all的表达式
	 * (修复\all笔误:\a在正则中为响铃字符,导致默认正则永远无法匹配union all;
	 * 不区分大小写与UNION_PATTERN保持一致;常量化,避免运行期被篡改影响掩码判定)
	 */
	public static final String UNION_ALL_REGEX = "(?i)\\W+union\\s+all\\W+";

	/**
	 * 判断sql中是否存在union的表达式
	 */
	public static final String UNION_REGEX = "\\W+union\\W+";

	/**
	 * 当sql中是参数条件是?时转换后对应的别名模式:sagParamIndexName+index,如sagParamIndexName0、sagParamIndexName1
	 * 统一成别名模式的好处在于解决诸如分页、取随机记录等封装处理的统一性问题
	 */
	public static String DEFAULT_PARAM_NAME = "sagParamIndexName";

	/**
	 * 随机记录数量参数名称
	 */
	public final static String RANDOM_NAMED = "sagRandomSize";

	/**
	 * 分页开始记录参数Named
	 */
	public final static String PAGE_FIRST_PARAM_NAME = "pageFirstParamName";

	/**
	 * 分页截止记录参数Named
	 */
	public final static String PAGE_LAST_PARAM_NAME = "pageLastParamName";

	/**
	 * 临时表占位符号
	 */
	public final static String TEMPLATE_TABLE_HOLDER = "@templateTable";

	/**
	 * 存放sqltoy的系统参数
	 */
	private static Map<String, String> sqlToyProps = new HashMap<String, String>();

	/**
	 * sqltoy 默认的配置文件
	 */
	private final static String DEFAULT_CONFIG = "org/sagacity/sqltoy/sqltoy-default.properties";

	/**
	 * 默认 properties 是否已加载:与 dialectConfig 首占解耦——未自定义 dialectConfig 的 context
	 * 不得认领首占权,但仍需保证默认参数可被读取一次
	 */
	private static volatile boolean defaultPropertiesLoaded = false;

	/**
	 * worker/dataCenter/serverId 是否已初始化(显式配置或懒推算均可置位)
	 */
	private static volatile boolean workerIdsInitialized = false;

	/**
	 * dialectConfig 自定义 overlay 写入前的旧值,destroy 时按此回滚(缺省键用
	 * dialectConfigKeysAbsentBefore 标记删除)
	 */
	private static final Map<String, String> dialectConfigPreviousValues = new ConcurrentHashMap<String, String>();
	private static final java.util.Set<String> dialectConfigKeysAbsentBefore = ConcurrentHashMap.newKeySet();

	public final static String XML_FETURE = "http://apache.org/xml/features/nonvalidating/load-external-dtd";

	/**
	 * 服务器节点ID
	 */
	public static int WORKER_ID = 0;

	/**
	 * 数据中心ID
	 */
	public static int DATA_CENTER_ID = 0;

	/**
	 * 为22位或26位主键提供的主机Id
	 */
	public static String SERVER_ID;

	public static String keywordSign = "'";

	/**
	 * sql in 里面参数最大值
	 */
	public static int SQL_IN_MAX = 999;

	/**
	 * 并行默认最大等待时长
	 */
	public static int PARALLEL_MAXWAIT_SECONDS = 1800;

	/**
	 * 任务线程池关闭时默认等待任务结束的秒数(Quarkus/Spring/Solon starter 共用)
	 */
	public static final int DEFAULT_AWAIT_TERMINATION_SECONDS = 30;

	public static int FETCH_SIZE = -1;

	/**
	 * 默认一页数据条数
	 */
	public static int DEFAULT_PAGE_SIZE = 10;

	/**
	 * 变更操作型sql空白默认转为null
	 */
	public static boolean executeSqlBlankToNull = true;

	/**
	 * update 2026-9-23 realDialect优先(SqlToyContext.initialize时写入,JVM级首个context生效):
	 * 开启后sqlId方言变体查找优先按连接探测的真实方言(DBProfile.realDialect), 供无context实例引用的后续环节随时获取
	 */
	public static boolean realDialectFirst = false;

	/**
	 * 分页中间表名称
	 */
	public static String INTERMEDIATE_TABLE = "SAG_INTERMEDIATE_TABLE";
	public static String INTERMEDIATE_TABLE1 = "SAG_INTERMEDIATE_TABLE1";

	/**
	 * 字符串中内嵌参数的匹配模式
	 */
	public final static Pattern paramPattern = Pattern.compile(
			"\\$\\{\\s*[0-9a-zA-Z\u4e00-\u9fa5]+((\\.|\\_)[0-9a-zA-Z\u4e00-\u9fa5]+)*(\\[\\d*(\\,)?\\d*\\])?\\s*\\}");

	// update 2023-12-19 命名参数匹配模式演进:先将\W 替换为[^A-Za-z0-9_:] 增加排除以适应::jsonb 模式场景,
	// 继而支持中文参数名(应对极为不规范的项目场景)与itemSet[0].paramName
	// 级联模式(原仅支持:itemSet[0]),最终替换为[^A-Za-z0-9:],将下划线放开
	public final static Pattern SQL_NAMED_PATTERN = Pattern.compile(
			"[^A-Za-z0-9:\u4e00-\u9fa5]\\:\\s*[a-zA-Z\u4e00-\u9fa5][a-zA-Z0-9_\u4e00-\u9fa5]*(\\.[\\w\u4e00-\u9fa5]+)*(\\[\\d+\\](\\.[a-zA-Z0-9_\u4e00-\u9fa5]+)*)?\\s?");
	public final static Pattern NOSQL_NAMED_PATTERN = Pattern.compile(
			"(?i)\\@(param|blank|value)?\\(\\s*\\:\\s*[a-zA-Z\u4e00-\u9fa5][a-zA-Z0-9_\u4e00-\u9fa5]*(\\.[\\w\u4e00-\u9fa5]+)*(\\[\\d+\\](\\.[a-zA-Z0-9_\u4e00-\u9fa5]+)*)?\\s*\\)");
	// ${paramName}
	public final static Pattern EMBED_NAMED_PATTERN = Pattern.compile(
			"\\$\\{\\s*\\:?[a-zA-Z\u4e00-\u9fa5][a-zA-Z0-9_\u4e00-\u9fa5]*(\\.[\\w\u4e00-\u9fa5]+)*(\\[\\d+\\](\\.[a-zA-Z0-9_\u4e00-\u9fa5]+)*)?\\s*\\}");

	// mysql8 支持 with recursive cte as
	// postgresql12 支持materialized 物化
	// with aliasTable as materialized ()
	// with aliasTable as not materialized ()
	public final static Pattern withPattern = Pattern.compile(
			"(?i)\\Wwith\\s+([a-z]+\\s+)?[a-z|0-9|\\_]+\\s*(\\([a-z|0-9|\\_|\\s|\\,]+\\))?\\s+as\\s*(\\s+[a-z|\\_]+){0,2}\\s*\\(");

	// with 下面多个as
	public final static Pattern otherWithPattern = Pattern.compile(
			"(?i)\\s*\\,\\s*([a-z]+\\s+)?[a-z|0-9|\\_]+\\s*(\\([a-z|0-9|\\_|\\s|\\,]+\\))?\\s+as\\s*(\\s+[a-z|\\_]+){0,2}\\s*\\(");

	// 以空白结尾
	public final static Pattern BLANK_END = Pattern.compile("\\s$");

	// 以and 或 or结尾
	public final static Pattern AND_OR_END = Pattern.compile("(?i)\\W(and|or)\\s*$");

	/**
	 * 不输出sql的表达式
	 */
	public final static Pattern NOT_PRINT_REGEX = Pattern.compile("(?i)\\#not\\_(print|debug)\\#");
	public final static Pattern DO_PRINT_REGEX = Pattern.compile("(?i)\\#(print|debug)\\#");

	/**
	 * 忽视空记录
	 */
	public final static Pattern IGNORE_EMPTY_REGEX = Pattern.compile("(?i)\\#ignore_all_null_set\\#");

	/**
	 * 判断sql中是否存在@include(sqlId)的表达式
	 */
	public final static Pattern INCLUDE_PATTERN = Pattern.compile("(?i)\\@include\\([\\w\\W]*\\)");
	// @include(:sqlScriptParamName) 模式(2023-08-19)
	public final static Pattern INCLUDE_PARAM_PATTERN = Pattern
			.compile("(?i)\\@include\\(\\s*\\:\\s*[a-zA-Z\u4e00-\u9fa5][a-zA-Z0-9_\u4e00-\u9fa5]*[\\w\\W]*\\)");
	// 标记分页或取随机记录原始sql的标记，便于sql interceptor加工处理快速定位
	public final static String MARK_ORIGINAL_START = " /*-- sqltoy_original_mark_start --*/ ";
	public final static String MARK_ORIGINAL_END = " /*-- sqltoy_original_mark_end --*/ ";

	public final static String MERGE_ALIAS_ON = ") tv on (";
	public final static String MERGE_ALIAS_ON_REGEX = "\\)\\s+tv\\s+on\\s+\\(";
	public final static String MERGE_UPDATE = " when matched then update set ";
	public final static String MERGE_INSERT = " when not matched then insert ";

	/**
	 * sqltoy的框架包路径
	 */
	public final static String SQLTOY_PACKAGE = "org.sagacity.sqltoy";

	/**
	 * update 2026-9-15
	 * LocalDateTime日志/拼接输出格式,消费方:SqlUtil的toSqlLogStr/toSqlString/combineArray。
	 * 决策记录:声明无默认值(null视同「auto」按值精度自适应追加小数秒)仅为
	 * 未初始化态(单测/工具类直调)语义;生产经SqlToyContext.initialize覆写后恒为配置值 (context默认「yyyy-MM-dd
	 * HH:mm:ss」,有意向后兼容)——固定格式下LocalDateTime输出恒19字符,
	 * toSqlLogStr的dateType=3小数秒方言分派(TO_TIMESTAMP FF3/FF、pg MS/US、mysql %f等)
	 * 仅对java.sql.Timestamp(硬编码.SSS)或显式配置「auto」的用户可达,属预期行为勿「修复」
	 */
	public static String localDateTimeFormat;

	/**
	 * LocalTime日志/拼接输出格式,语义同localDateTimeFormat:context默认"HH:mm:ss"下
	 * 输出恒8字符,dateType=5毫秒time分派仅显式配置"auto"可达(java.sql.Time硬编码
	 * "HH:mm:ss"恒dateType=4,亦不可达5)
	 */
	public static String localTimeFormat;

	// 单记录保存采用identity、sequence主键策略，并返回主键值时，字段名称大小写处理(lower/upper)
	public static IgnoreKeyCaseMap<String, String> dialectReturnPrimaryColumnCase = new IgnoreKeyCaseMap<String, String>();

	/**
	 * 分布式id缓存失效天数
	 */
	public static Integer distributeIdCacheExpireDays;

	/**
	 * 分布式id(redis)计数key的统一命名空间,多应用/多数据库实例共用同一redis时隔离同名表的计数器。
	 * 注意:命名空间只改变redis计数key(最终形态
	 * SQLTOY_GL_ID:&lt;namespace&gt;:tableName[:signature];
	 * SQLTOY_GL_ID为各Redis实现自带的固定框架标签,命名空间是其内的第二段,不被替代),不进入返回的ID值;
	 * 同一逻辑库/表的所有实例必须使用相同命名空间,不同命名空间的计数器独立、可能生成相同ID值。
	 * 存放归一化后的形态("ns:",自动补尾部":"),由initialize阶段经normalizeDistributeIdKeyNamespace加工一次,运行期直读
	 */
	public static String distributeIdKeyNamespace;

	/**
	 * 默认查询超时时长(秒)
	 */
	public static Integer defaultStatementTimeout;

	/**
	 * like查询ESCAPE子句是否使用双反斜杠(true=ESCAPE '\\',false=ESCAPE '\',null=按数据库方言自动判断)
	 */
	public static Boolean backslashEscaping;

	/**
	 * 默认区域设置(未配置时为null,日期和数字的格式化解析按JVM默认区域处理)
	 */
	public static Locale defaultLocale;

	/**
	 * 解析模板中的参数
	 * 
	 * @param template
	 * @return
	 */
	private static LinkedHashMap<String, String> parseParams(String template) {
		LinkedHashMap<String, String> paramsMap = new LinkedHashMap<String, String>();
		Matcher m = paramPattern.matcher(template);
		String group;
		while (m.find()) {
			group = m.group();
			// key as ${name} value:name
			paramsMap.put(group, group.substring(2, group.length() - 1).trim());
		}
		return paramsMap;
	}

	/**
	 * 获取常量值
	 * 
	 * @param key
	 * @return
	 */
	public static String getKeyValue(String key) {
		String result = sqlToyProps.get(key);
		if (result == null) {
			result = System.getProperty(key);
		}
		return result;
	}

	/**
	 * 关闭数据库多字段in支持
	 * 
	 * @return
	 */
	public static boolean closeMultiFieldIn() {
		String result = getKeyValue("sqltoy.close.multiFieldIn");
		if (result != null && result.equalsIgnoreCase("true")) {
			return true;
		}
		return false;
	}

	/**
	 * 获得默认时区
	 * <p>
	 * update 2026-12-25 热路径缓存:时区统一后日期转换高频调用本方法,原每次ZoneId.of解析
	 * (前缀偏移形态如UTC+08:00约103ns/次,区域ID形态约61ns/次)。已配置时按volatile不可变快照
	 * (配置串→ZoneId)缓存,键命中直接返回(实测~16-19ns/次),失配重算;运行时System.setProperty
	 * 改配置下一次调用即失配跟随(跨时区回归测试依赖)。键值经同一volatile引用原子发布,并发首查
	 * 重复计算无副作用;非法时区串仍由ZoneId.of响亮抛DateTimeException且不落缓存。
	 * 未配置时不加缓存层:TimeZone.getDefault().toZoneId()与原ZoneId.systemDefault()完全等价
	 * 且JDK内部已缓存,实测额外比对反而略慢,保持原路径(运行时TimeZone.setDefault立即跟随)。
	 * </p>
	 *
	 * @return
	 */
	public static ZoneId getZoneId() {
		String zoneStr = getKeyValue("sqltoy.default_zone");
		if (zoneStr == null) {
			return TimeZone.getDefault().toZoneId();
		}
		ZoneIdSnapshot snapshot = zoneIdSnapshot;
		if (snapshot != null && zoneStr.equals(snapshot.zoneStr)) {
			return snapshot.zoneId;
		}
		ZoneId zoneId = ZoneId.of(zoneStr);
		zoneIdSnapshot = new ZoneIdSnapshot(zoneStr, zoneId);
		return zoneId;
	}

	/** getZoneId缓存快照:键(配置串)与值经同一volatile引用原子发布 */
	private static volatile ZoneIdSnapshot zoneIdSnapshot;

	private static final class ZoneIdSnapshot {
		/** sqltoy.default_zone配置值 */
		final String zoneStr;
		final ZoneId zoneId;

		ZoneIdSnapshot(String zoneStr, ZoneId zoneId) {
			this.zoneStr = zoneStr;
			this.zoneId = zoneId;
		}
	}

	/**
	 * 获取默认区域,未配置defaultLocale时取JVM默认区域(用于日期、数字的格式化解析)
	 * 
	 * @return
	 */
	public static Locale getLocale() {
		return (defaultLocale == null) ? Locale.getDefault() : defaultLocale;
	}

	/**
	 * 将locale配置值转化为Locale对象,支持BCP-47格式(如:en-US、zh_CN、fr-FR、en)
	 * 兼容旧版本取自java.util.Locale常量名的US/UK/CHINA/JAPAN写法
	 * 
	 * @param localeStr
	 * @return 无法识别时返回null,格式化时按默认区域处理
	 */
	public static Locale convertLocale(String localeStr) {
		if (StringUtil.isBlank(localeStr)) {
			return null;
		}
		String locale = localeStr.trim();
		// 旧版US/UK/CHINA/JAPAN若直接当语言代码解析会得到错误区域(如UK变成乌克兰语)
		String upperStr = locale.toUpperCase(Locale.ROOT);
		if (upperStr.equals("US")) {
			return Locale.US;
		}
		if (upperStr.equals("UK")) {
			return Locale.UK;
		}
		if (upperStr.equals("CHINA")) {
			return Locale.CHINA;
		}
		if (upperStr.equals("JAPAN")) {
			return Locale.JAPAN;
		}
		Locale result = Locale.forLanguageTag(locale.replace('_', '-'));
		if (result == null || "und".equals(result.getLanguage())) {
			logger.warn(
					"locale:{} is not a valid locale, please use BCP-47 format (e.g. en-US, zh-CN), formatting will fall back to the default locale!",
					localeStr);
			return null;
		}
		return result;
	}

	/**
	 * 获取常量值
	 * 
	 * @param key
	 * @param defaultValue
	 * @return
	 */
	public static String getKeyValue(String key, String defaultValue) {
		String result = sqlToyProps.get(key);
		if (result == null) {
			result = System.getProperty(key);
		}
		if (StringUtil.isNotBlank(result)) {
			return result;
		}
		return defaultValue;
	}

	/**
	 * db2 是否为查询语句自动补充with ur进行脏读
	 * 
	 * @return
	 */
	public static boolean db2WithUR() {
		return Boolean.parseBoolean(getKeyValue("sqltoy.db2.search.with.ur", "true"));
	}

	/**
	 * 获取记录提取的警告阀值
	 * 
	 * @return
	 */
	public static int getWarnThresholds() {
		// 默认值为25000
		return Integer.parseInt(getKeyValue("sqltoy.fetch.result.warn.thresholds", "25000"));
	}

	/**
	 * oracle.sql.TIMESTAMP是否默认要转为java.sql.Timestamp类型
	 * 
	 * @return
	 */
	public static boolean convertOracleTimestamp() {
		return Boolean.parseBoolean(getKeyValue("sqltoy.convert.oracle.timestamp", "true"));
	}

	/**
	 * 获取项目中在代码中编写的sql数量，超过此阈值不纳入缓存
	 * 
	 * @return
	 */
	public static int getMaxCodeSqlCount() {
		// 默认值为2500
		return Integer.parseInt(getKeyValue("sqltoy.max.code.sql.count", "2500"));
	}

	/**
	 * 获取记录提取的最大阀值
	 * 
	 * @return
	 */
	public static Long getMaxThresholds() {
		// 无限大
		return Long.parseLong(getKeyValue("sqltoy.fetch.result.max.thresholds", "999999999999"));
	}

	/**
	 * oracle分页是否忽视排序导致错乱的问题
	 * 
	 * @return
	 */
	public static boolean oraclePageIgnoreOrder() {
		return Boolean.parseBoolean(getKeyValue("sqltoy.oracle.page.ignore.order", "false"));
	}

	/**
	 * 是否显示数据库信息
	 * 
	 * @return
	 */
	public static boolean showDatasourceInfo() {
		return Boolean.parseBoolean(getKeyValue("sqltoy.show.datasource.info", "false"));
	}

	/**
	 * 获取文件中的常量元素
	 * 
	 * @param propertiesFile
	 */
	private static void loadPropertyFile(String propertiesFile) {
		// 加载指定的额外参数，或提供开发者修改默认参数
		if (StringUtil.isBlank(propertiesFile)) {
			return;
		}
		InputStream fis = null;
		try {
			Properties props = new Properties();
			fis = FileUtil.getFileInputStream(propertiesFile);
			if (fis != null) {
				props.load(fis);
				sqlToyProps.putAll((Map) props);
				fis.close();
			}
		} catch (IOException e) {
			logger.error("loadPropertyFile method execution failed", e);
		} finally {
			try {
				if (fis != null) {
					fis.close();
				}
			} catch (Exception e) {
				logger.error("loadPropertyFile method execution failed", e);
			}
		}
	}

	/**
	 * 确保默认 sqltoy-default.properties 已加载一次(不占用 dialectConfig 首占权)
	 */
	public static synchronized void ensureDefaultPropertiesLoaded() {
		if (!defaultPropertiesLoaded) {
			loadPropertyFile(DEFAULT_CONFIG);
			defaultPropertiesLoaded = true;
		}
	}

	/**
	 * 加载数据库方言的参数
	 * 
	 * @param keyValues
	 */
	public static void loadProperties(Map<String, String> keyValues) {
		// 加载默认参数
		ensureDefaultPropertiesLoaded();
		if (keyValues != null && !keyValues.isEmpty()) {
			sqlToyProps.putAll(keyValues);
		}
	}

	/**
	 * 应用 dialectConfig 自定义 overlay(可回滚):写入前备份旧值,destroy 时
	 * {@link #restoreDialectConfigOverlay()} 还原,避免自定义键永久污染 sqlToyProps
	 */
	public static synchronized void applyDialectConfigOverlay(Map<String, String> overlays) {
		ensureDefaultPropertiesLoaded();
		if (overlays == null || overlays.isEmpty()) {
			return;
		}
		restoreDialectConfigOverlay();
		for (Map.Entry<String, String> entry : overlays.entrySet()) {
			String key = entry.getKey();
			if (sqlToyProps.containsKey(key)) {
				dialectConfigPreviousValues.put(key, sqlToyProps.get(key));
			} else {
				dialectConfigKeysAbsentBefore.add(key);
			}
			sqlToyProps.put(key, entry.getValue());
		}
	}

	/**
	 * 回滚最近一次 dialectConfig overlay,默认 properties 保留
	 */
	public static synchronized void restoreDialectConfigOverlay() {
		for (Map.Entry<String, String> entry : dialectConfigPreviousValues.entrySet()) {
			sqlToyProps.put(entry.getKey(), entry.getValue());
		}
		for (String key : dialectConfigKeysAbsentBefore) {
			sqlToyProps.remove(key);
		}
		dialectConfigPreviousValues.clear();
		dialectConfigKeysAbsentBefore.clear();
	}

	/**
	 * 懒推算 worker/dataCenter/serverId:未显式配置时由雪花等路径首次按需调用, 不经过 SqlToyContext 的
	 * workerAndDataCenterId 首占锁
	 */
	public static void ensureWorkerAndDataCenterId() {
		if (workerIdsInitialized) {
			return;
		}
		try {
			synchronized (SqlToyConstants.class) {
				if (workerIdsInitialized) {
					return;
				}
				// 锁内失败只回滚常量,不在此处清 Snowflake worker:
				// getWorker 的锁序是 SnowflakeIdGenerator -> SqlToyConstants,
				// 若锁内再反向获取 SnowflakeIdGenerator 锁会形成 ABBA 死锁
				setWorkerAndDataCenterId(null, null, null, false);
			}
		} catch (RuntimeException e) {
			// 已释放 SqlToyConstants 锁,再同步清理懒创建的 worker
			org.sagacity.sqltoy.plugins.id.impl.SnowflakeIdGenerator.resetWorker();
			throw e;
		}
	}

	/**
	 * 持有者 destroy 时还原 worker 静态为框架默认,并允许再次懒推算/显式配置
	 */
	public static void restoreDefaultWorkerAndDataCenterId() {
		synchronized (SqlToyConstants.class) {
			WORKER_ID = 0;
			DATA_CENTER_ID = 0;
			SERVER_ID = null;
			workerIdsInitialized = false;
		}
	}

	/**
	 * 用户可以根据实际数据库方言，通过常量参数转换默认值(如db2 当前时间戳，可以是current
	 * timestamp,而在oracle中必须是current_timestamp)
	 * 
	 * @param dbType
	 * @param defaultValue
	 * @return
	 */
	public static String getDefaultValue(Integer dbType, String defaultValue) {
		String realDefault = getKeyValue(defaultValue);
		if (realDefault == null) {
			if ("CURRENT TIMESTAMP".equals(defaultValue.toUpperCase(Locale.ROOT))) {
				return "CURRENT_TIMESTAMP";
			}
			return defaultValue;
		}
		return realDefault;
	}

	/**
	 * 替换模板中${paramName}变量参数,目前仅用于nosql部分的解析
	 * 
	 * @param template
	 * @return
	 */
	public static String replaceParams(String template) {
		if (StringUtil.isBlank(template)) {
			return template;
		}
		LinkedHashMap<String, String> paramsMap = parseParams(template);
		String result = template;
		if (paramsMap.size() > 0) {
			Map.Entry<String, String> entry;
			String value;
			for (Iterator<Map.Entry<String, String>> iter = paramsMap.entrySet().iterator(); iter.hasNext();) {
				entry = iter.next();
				value = getKeyValue(entry.getValue());
				if (value != null) {
					result = StringUtil.replaceAllStr(result, entry.getKey(), value);
				}
			}
		}
		return result;
	}

	/**
	 * 获取loadAll单个批次最大的记录数量,主要是防止sql in ()参数超过1000导致错误
	 * 
	 * @return
	 */
	public static int getLoadAllBatchSize() {
		// 默认值为1000
		return Integer.parseInt(getKeyValue("sqltoy.loadAll.batchsize", "1000"));
	}

	/**
	 * 是否打开sql签名
	 * 
	 * @return
	 */
	public static boolean openSqlSign() {
		return Boolean.parseBoolean(getKeyValue("sqltoy.open.sqlsign", "true"));
	}

	/**
	 * 针对主键策略提前设置或计算雪花算法的worker_id,dataCenterId以及22位和26位主键对应的应用id。
	 * <p>
	 * 失败时还原为框架默认(WORKER_ID/DATA_CENTER_ID=0、SERVER_ID=null)、保持
	 * {@code workerIdsInitialized=false} 以便重试,并清空已懒创建的 {@code SnowflakeIdGenerator}
	 * 缓存 worker(避免常量已回滚而 idWorker 仍固化旧 workerId),再抛
	 * {@link IllegalArgumentException} (带完整 cause)——旧行为仅打 message
	 * 且可能留下半初始化常量,雪花路径易静默撞号。
	 * </p>
	 * 
	 * @param workerId
	 * @param dataCenterId
	 * @param serverId
	 */
	public static void setWorkerAndDataCenterId(Integer workerId, Integer dataCenterId, Integer serverId) {
		setWorkerAndDataCenterId(workerId, dataCenterId, serverId, true);
	}

	/**
	 * @param resetCachedWorkerOnFailure true 时在当前调用线程清理 Snowflake worker;
	 *                                   ensureWorkerAndDataCenterId 在
	 *                                   SqlToyConstants 锁内调用时传 false, 由调用方出锁后清理,避免与
	 *                                   getWorker 的锁序形成 ABBA 死锁
	 */
	private static void setWorkerAndDataCenterId(Integer workerId, Integer dataCenterId, Integer serverId,
			boolean resetCachedWorkerOnFailure) {
		try {
			ensureDefaultPropertiesLoaded();
			String serverIdentity = IdUtil.getLastIp(2);
			int id = Integer.parseInt(serverIdentity == null ? "0" : serverIdentity);
			String keyValue;
			if (workerId == null) {
				keyValue = getKeyValue("sqltoy.snowflake.workerId");
				if (keyValue != null) {
					workerId = Integer.parseInt(keyValue);
				}
			}
			if (dataCenterId == null) {
				keyValue = getKeyValue("sqltoy.snowflake.dataCenterId");
				if (keyValue != null) {
					dataCenterId = Integer.parseInt(keyValue);
				}
			}
			if (workerId != null && (workerId.intValue() > 0 && workerId.intValue() < 32)) {
				WORKER_ID = workerId.intValue();
			} else {
				if (id > 31) {
					// 个位作为workerId
					WORKER_ID = id % 10;
				} else {
					WORKER_ID = id;
				}
			}
			if (dataCenterId != null && dataCenterId.intValue() > 0 && dataCenterId.intValue() < 32) {
				DATA_CENTER_ID = dataCenterId.intValue();
			} else {
				if (id > 31) {
					// 十位数作为dataCenterId
					DATA_CENTER_ID = id / 10;
				} else {
					DATA_CENTER_ID = id;
				}
			}
			// 22位或26位主键对应的serverId
			String serverNode = (serverId == null) ? getKeyValue("sqltoy.server.id") : ("" + serverId);
			if (serverNode != null) {
				serverNode = StringUtil.addLeftZero2Len(serverNode, 3);
				if (serverNode.length() > 3) {
					serverNode = serverNode.substring(serverNode.length() - 3);
				}
				SERVER_ID = serverNode;
			}
			workerIdsInitialized = true;
		} catch (Exception e) {
			// 回滚半写入并保持未初始化,避免雪花以脏 worker 静默撞号;打完整堆栈后响亮失败
			WORKER_ID = 0;
			DATA_CENTER_ID = 0;
			SERVER_ID = null;
			workerIdsInitialized = false;
			// 公共 setter 失败时 Context 未必走 releaseOwnedStaticState:须同步清缓存 worker;
			// ensure 路径在锁内传 false,由 ensure 出锁后清理
			if (resetCachedWorkerOnFailure) {
				org.sagacity.sqltoy.plugins.id.impl.SnowflakeIdGenerator.resetWorker();
			}
			logger.error("failed to set workerId and dataCenterId", e);
			throw new IllegalArgumentException("sqltoy: failed to set workerId and dataCenterId", e);
		}
	}

	/**
	 * 部分数据库表名和字段名取小写或大写，有些数据库大小写不敏感
	 * 
	 * @param tableOrColumnName
	 * @param dialect
	 * @return
	 */
	public static String getDialectLowcaseStrategyName(String tableOrColumnName, String dialect) {
		if (tableOrColumnName == null) {
			return null;
		}
		// 规避版本影响
		String realDialect = dialect.toLowerCase(Locale.ROOT);
		if (realDialect.startsWith("postgresql")) {
			realDialect = "postgresql";
		} else if (realDialect.startsWith("oracle")) {
			realDialect = "oracle";
		} else if (realDialect.startsWith("mysql")) {
			realDialect = "mysql";
		}
		String result = getKeyValue("sqltoy.table_names.strategy.".concat(realDialect));
		if (result == null) {
			// update 2026-9-11 未显式配置时的内建默认:oracle/dm/db2/h2的元数据按大写存储标识符,
			// 且ojdbc的getTables不像getColumns那样内部将pattern转大写,小写pattern原样传递
			// 返回空清单(oracle 23ai实测TableApi.getTables空结果,getTableColumns却正常;
			// h2 2.x实测getTables/getColumns小写pattern均返回空);
			// hana同为未加引号标识符统一大写存储(与oracle同规);
			// 默认按大写对齐存储形态,显式配置sqltoy.table_names.strategy.xxx可覆盖
			if ("oracle".equals(realDialect) || "dm".equals(realDialect) || "db2".equals(realDialect)
					|| "h2".equals(realDialect) || "hana".equals(realDialect)) {
				return tableOrColumnName.toUpperCase(Locale.ROOT);
			}
			return tableOrColumnName;
		}
		String lowResult = result.toLowerCase(Locale.ROOT);
		if (lowResult.startsWith("lower")) {
			return tableOrColumnName.toLowerCase(Locale.ROOT);
		} else if (lowResult.startsWith("upper")) {
			return tableOrColumnName.toUpperCase(Locale.ROOT);
		}
		return tableOrColumnName;
	}

	public static Date getDistributeIdCacheExpireDate() {
		if (distributeIdCacheExpireDays == null) {
			return null;
		} else {
			return DateUtil.addDay(DateUtil.getNowTime(), distributeIdCacheExpireDays);
		}
	}

	/**
	 * 归一化分布式id计数key的命名空间:剔除所有空白字符,去掉用户误带的尾部":"后统一补一个。
	 * 空白、纯冒号等归一化后为空的配置视为未配置(返回"",不认领JVM级首占权)。
	 * 仅在配置生效时(doInitialize,同defaultLocale的convertLocale口径)调用一次,运行期getDistributeIdKeyNamespace零加工直读
	 *
	 * @param keyNamespace 用户配置的原始命名空间
	 * @return 形如"ns:"的命名空间,空白/纯冒号输入返回""
	 */
	public static String normalizeDistributeIdKeyNamespace(String keyNamespace) {
		if (keyNamespace == null) {
			return "";
		}
		String namespace = keyNamespace.replaceAll("\\s", "");
		while (namespace.endsWith(":")) {
			namespace = namespace.substring(0, namespace.length() - 1);
		}
		return namespace.isEmpty() ? "" : namespace.concat(":");
	}

	/**
	 * 获取分布式id计数key的命名空间(归一化后的形态,未配置返回"")
	 *
	 * @return 形如"ns:"的命名空间,未配置返回""
	 */
	public static String getDistributeIdKeyNamespace() {
		return (distributeIdKeyNamespace == null) ? "" : distributeIdKeyNamespace;
	}
}
