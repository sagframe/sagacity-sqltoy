package org.sagacity.sqltoy.config;

import static java.lang.System.out;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyThreadDataHolder;
import org.sagacity.sqltoy.config.model.ParamFilterModel;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.dialect.PageOptimizeUtils;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.plugins.id.macro.AbstractMacro;
import org.sagacity.sqltoy.plugins.id.macro.MacroUtils;
import org.sagacity.sqltoy.plugins.id.macro.impl.Include;
import org.sagacity.sqltoy.utils.CollectionUtil;
import org.sagacity.sqltoy.utils.DataSourceUtils.Dialect;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 解析sql配置文件，并放入缓存
 * @author zhongxuchen
 * @version v1.0,Date:2009-12-13
 * @modify Date:2013-06-14 修改了sql文件搜寻机制，兼容jar目录下面的查询
 * @modify Date:2019-08-25 增加独立的文件变更检测程序用于重新加载sql
 * @modify Date:2019-09-15 增加代码中编写的sql缓存机制,避免每次动态解析从而提升性能
 * @modify Date:2020-04-22 增加System.out
 *         对sql文件加载的打印输出,避免有些开发在开发阶段不知道设置日志级别为debug从而看不到输出
 * @modify Date:2023-08-19 增加了@include(:scriptName) 模式
 * @modify Date:2024-05-13 @include(id="sqlId")
 *         增强兼容sqlId根据dialect方言找sqlId_dialect模式
 * @modify Date:2024-09-19 增加@fast(@include("sqlId")) 场景
 */
@SuppressWarnings({ "rawtypes", "unchecked" })
public class SqlScriptLoader {
	/**
	 * 定义全局日志
	 */
	private final static Logger logger = LoggerFactory.getLogger(SqlScriptLoader.class);

	// 设置默认的缓存
	private ConcurrentHashMap<String, SqlToyConfig> sqlCache = new ConcurrentHashMap<String, SqlToyConfig>(256);

	// 代码中编写的sql语句缓存
	private ConcurrentHashMap<String, SqlToyConfig> codeSqlCache = new ConcurrentHashMap<String, SqlToyConfig>(128);

	/**
	 * sql资源配置路径
	 */
	private String sqlResourcesDir;

	/**
	 * sql资源文件明细
	 */
	private List sqlResources;

	/**
	 * 数据库类型
	 */
	private String dialect;

	/**
	 * update 2026-9-23 realDialect优先(sqltoyContext.realDialectFirst推送):开启后线程上
	 * 存在连接档案且真实方言不同于查询方言时,sqlId变体查找优先真实方言(真实方言变体不存在时回退原有配置方言查找链);主要覆盖连接回调内的嵌套解析场景
	 */
	private boolean realDialectFirst = false;

	/**
	 * xml解析格式
	 */
	private String encoding = "UTF-8";

	/**
	 * 实际sql配置文件集合
	 */
	private List realSqlList;

	/**
	 * File类型的sql,用数组单独存放用于变更检查
	 */
	private List<File> checkModifyFileTypeSqlList = new ArrayList<File>();

	/**
	 * 是否初始化过
	 */
	private volatile boolean initialized = false;

	/**
	 * sql文件变更监测器
	 */
	private SqlFileModifyWatcher watcher;

	/**
	 * 最大检测间隔时长(秒)
	 */
	private int maxWait = 3600 * 24;

	/**
	 * 是否将sqlResourcesDir下的sql文件解析成具体的文件resourceList
	 */
	private static volatile boolean SQLRESOURCESDIRTOLIST = false;

	/**
	 * 文件最后修改时间
	 */
	private ConcurrentHashMap<String, Long> filesLastModifyMap = new ConcurrentHashMap<String, Long>();

	private static Map<String, AbstractMacro> macros = new HashMap<String, AbstractMacro>();

	static {
		macros.put("@include", new Include());
	}

	/**
	 * 增加路径验证提示,最易配错导致无法加载sql文件
	 * 
	 * @param sqlResourcesDir
	 */
	public static void checkSqlResourcesDir(String sqlResourcesDir) {
		if (SQLRESOURCESDIRTOLIST) {
			return;
		}
		if (StringUtil.isBlank(sqlResourcesDir)) {
			logger.warn("your config:spring.sqltoy.sqlResourcesDir={} is invalid, it can not be empty!",
					sqlResourcesDir);
		}
	}

	public static void setResourcesDirToList(boolean sqlResourcesDirToList) {
		SQLRESOURCESDIRTOLIST = sqlResourcesDirToList;
	}

	/**
	 * 初始化加载sql文件
	 * 
	 * @param debug
	 * @param delayCheckSeconds
	 * @param scriptCheckIntervalSeconds 属性:spring.sqltoy.scriptCheckIntervalSeconds
	 *                                   sql文件更新检测时间间隔
	 * @param breakWhenSqlRepeat
	 * @throws Exception
	 */
	public synchronized void initialize(boolean debug, int delayCheckSeconds, Integer scriptCheckIntervalSeconds,
			boolean breakWhenSqlRepeat) throws Exception {
		// 增加路径验证提示,最易配错导致无法加载sql文件
		checkSqlResourcesDir(sqlResourcesDir);
		if (initialized) {
			return;
		}
		boolean enabledDebug = logger.isDebugEnabled();
		try {
			// 检索所有匹配的sql.xml文件
			realSqlList = SqlResourceScanner.getSqlResources(SQLRESOURCESDIRTOLIST ? null : sqlResourcesDir,
					sqlResources);
			if (realSqlList != null && !realSqlList.isEmpty()) {
				// 此处提供大量提示信息,避免开发者配置错误或未将资源文件编译到bin或classes下
				if (enabledDebug) {
					logger.debug("total number of .sql.xml files to be loaded:{}", realSqlList.size());
					logger.debug(
							"if a .sql.xml file is not in the following list, it is probably not in the compile path (bin, classes, etc.), please check carefully!");
				} else {
					out.println("总计将加载.sql.xml文件数量为:" + realSqlList.size());
					out.println("如果.sql.xml文件不在下列清单中,很可能是文件没有在编译路径下(bin、classes等),请仔细检查!");
				}
				List<String> repeatSql = new ArrayList<String>();
				Object sqlFile;
				for (int i = 0; i < realSqlList.size(); i++) {
					sqlFile = realSqlList.get(i);
					if (sqlFile != null && sqlFile instanceof File) {
						checkModifyFileTypeSqlList.add((File) sqlFile);
					}
					repeatSql.addAll(SqlXMLConfigParse.parseSingleFile(sqlFile, filesLastModifyMap, sqlCache, encoding,
							dialect, false, i));
				}
				int repeatSqlSize = repeatSql.size();
				if (repeatSqlSize > 0) {
					StringBuilder repeatSqlIds = new StringBuilder();
					repeatSqlIds.append("\n/*----------- 总计发现:");
					repeatSqlIds.append(repeatSqlSize);
					repeatSqlIds.append(" 个重复的sqlId,请检查处理---------------\n");
					if (breakWhenSqlRepeat) {
						repeatSqlIds.append("/*--提示:设置 spring.sqltoy.breakWhenSqlRepeat=false 可允许sqlId重复并覆盖!-------\n");
					}
					for (String repeat : repeatSql) {
						repeatSqlIds.append("/*--").append(repeat).append("\n");
					}
					if (breakWhenSqlRepeat) {
						logger.error(repeatSqlIds.toString());
						throw new Exception(repeatSqlIds.toString());
					} else {
						logger.warn(repeatSqlIds.toString());
					}
				}
			} else {
				// 部分开发者经常会因为环境问题,未能将.sql.xml 文件编译到classes路径下，导致无法使用
				if (enabledDebug) {
					logger.debug("total number of loaded *.sql.xml files is:0 !");
					logger.debug(
							"please check whether the config item sqlResourcesDir={} is correct (such as spelling), or the files are not in the compile path (bin, classes, etc.)!",
							sqlResourcesDir);
				} else {
					out.println("总计加载*.sql.xml文件数量为:0 !");
					out.println(
							"请检查配置项sqlResourcesDir=[" + sqlResourcesDir + "]是否正确(如:字母拼写),或文件没有在编译路径下(bin、classes等)!");
				}
			}
		} catch (Exception e) {
			logger.error("exception occurred while loading and parsing *.sql.xml files!{}", e.getMessage(), e);
			throw e;
		}
		// 针对开发环境存在File类型的sql文件，启动文件变更检测便于重新加载sql
		if (!checkModifyFileTypeSqlList.isEmpty()) {
			int sleepSeconds = 0;
			if (scriptCheckIntervalSeconds == null) {
				// debug模式下,sql文件每隔2秒检测
				if (debug) {
					sleepSeconds = 2;
				} else {
					sleepSeconds = 15;
				}
			} else {
				sleepSeconds = scriptCheckIntervalSeconds.intValue();
			}
			// update 2019-08-25 独立的文件变更检测程序用于重新加载sql
			if (sleepSeconds > 0 && sleepSeconds <= maxWait) {
				if (enabledDebug) {
					logger.debug(
							"sql file modify check is enabled, checks every:{} seconds automatically, changed files will be reloaded automatically (set spring.sqltoy.scriptCheckIntervalSeconds=-1 to disable it)!",
							sleepSeconds);
				} else {
					out.println("已经开启sql文件变更检测，会自动间隔:" + sleepSeconds
							+ "秒检测一次,发生变更会自动重新载入(spring.sqltoy.scriptCheckIntervalSeconds=-1可关闭自动检测)!");
				}
				watcher = new SqlFileModifyWatcher(sqlCache, filesLastModifyMap, checkModifyFileTypeSqlList, dialect,
						encoding, delayCheckSeconds, sleepSeconds);
				watcher.start();
			} else {
				logger.warn(
						"sql file modify check:sleepSeconds={} is less than 1 second or greater than 24 hours, which means the sql file modify check is disabled!",
						sleepSeconds);
			}
		}
		// 全部sql文件解析成功后才置位:失败时initialized保持false,下次initialize可以重试
		// (原实现在try之前置位,解析异常后重试被静默跳过,sql永远加载不上)
		initialized = true;
	}

	/**
	 * 提供根据sql或sqlId获取sql配置模型
	 * 
	 * @param sqlKey
	 * @param sqlType
	 * @param dialect
	 * @param paramValues
	 * @param blankToNull
	 * @return
	 */
	public SqlToyConfig getSqlConfig(String sqlKey, SqlType sqlType, String dialect, Object paramValues,
			boolean blankToNull) {
		if (StringUtil.isBlank(sqlKey)) {
			throw new IllegalArgumentException(SqlToyConstants.NULL_SQL_MESSAGE);
		}
		SqlToyConfig result = null;
		String realDialect = (dialect == null) ? "" : dialect.toLowerCase(Locale.ROOT);
		// UNDEFINE表示未识别数据库方言,等同于未指定,归一化成空串避免sqlId_undefine形式的无效变体查找
		// (忽略大小写兼容历史大写"UNDEFINE"值以及调用方传入的任意大小写形式)
		if (Dialect.UNDEFINE.equalsIgnoreCase(realDialect)) {
			realDialect = "";
		}
		// sqlId形式
		if (SqlConfigParseUtils.isNamedQuery(sqlKey)) {
			// update 2026-9-23 realDialectFirst:线程上存在连接档案且真实方言不同于查询方言时,
			// 优先按真实方言取sqlId变体(取不到回退原有配置方言查找链);此机制覆盖连接回调内
			// 的嵌套解析,顶层查询在连接外解析、线程档案未绑定,由DialectUtils查询管线统一
			// 预处理入口经resolveRealDialectVariant按profile显式重解析补齐
			if (realDialectFirst) {
				DBProfile profile = SqlToyThreadDataHolder.getDBProfile();
				String profileDialect = (profile == null) ? null : profile.getRealDialect();
				if (StringUtil.isNotBlank(profileDialect) && !profileDialect.equalsIgnoreCase(dialect)
						&& !Dialect.UNDEFINE.equalsIgnoreCase(profileDialect)) {
					profileDialect = profileDialect.toLowerCase(Locale.ROOT);
					result = getDialectVariant(sqlKey, profileDialect);
					// 命中真实方言变体后同步切换后续include展开命中key计算的查找方言
					if (result != null) {
						// update 2026-9-23 标记经realDialect变体匹配选中:其函数/保留字替换方言跟随真实方言
						result.markRealDialectMatched();
						realDialect = profileDialect;
					}
				}
			}
			if (result == null && !"".equals(realDialect)) {
				result = getDialectVariant(sqlKey, realDialect);
			}
			if (result == null) {
				result = sqlCache.get(sqlKey);
				if (result == null) {
					throw new DataAccessException("Error: no sql configuration found for sqlId=[" + sqlKey
							+ "], please check whether the corresponding sql.xml file is loaded correctly!\n"
							+ "/*----------------------possible reasons are as follows---------------------*/\n"
							+ "/* 1. check the spring.sqltoy.sqlResourcesDir=[" + sqlResourcesDir
							+ "] configuration (such as spelling mistakes), which may cause the sql files not to be loaded;\n"
							+ "/* 2. the sql.xml files are not compiled into the classes directory; please check the maven compile configuration\n"
							+ "/* 3. internal error in the file containing the sqlId! version merging or writing errors may cause a single file to fail to parse\n"
							+ "/* ------------------------------------------------------------*/");
				}
			}
			// 存在@include("sqlId") 重新组织sql
				if (result != null && result.isHasIncludeSql()) {
					boolean kingbaseMysqlCache = isKingbaseAsMysqlCache(realDialect);
				// 替换include的实际sql:取转换前源码(转换产物不可逆,二次适配会错)
				String sql = result.getSourceSql() == null ? result.getSql() : result.getSourceSql();
				boolean isParamInclude = StringUtil.matches(sql, SqlToyConstants.INCLUDE_PARAM_PATTERN);
				// 复制一份，避免直接修改sql缓存中的模型
				// @include(:param)模式sql随参数变化必须每次clone;@include(sqlId)仅当被include的sqlId
				// 不存在方言变体时展开结果才固定,可按命中key原子回写(否则保留原始配置,按查询方言重展开)
				String hitKey = getHitCacheKey(result, sqlKey, realDialect);
				String originalDialect = result.getDialect();
				result = result.clone();
				result.clearDialectSql();
				String countSqlSource = result.getSourceCountSql() == null ? result.getCountSql(null)
						: result.getSourceCountSql();
				String countSql = SqlConfigParseUtils.clearCountSql(countSqlSource, originalDialect);
				boolean hasCountInclude = countSql != null && StringUtil.matches(countSql, SqlToyConstants.INCLUDE_PATTERN);
				// update 2024-09-19 @fast(@include(「sqlId」)) 场景:result.getSql()
				// 已经剔除了@fast,导致再次解析时无法判断是@fast语句,需拼接上@fast还原原本的sql
				// (SqlToyConfig.setSql(fastPreSql.concat(「(」).concat(fastSql).concat(「)」).concat(fastTailSql))已剔除@fast)
				// 有源码时直接用源码(含@fast与@include原貌),无需拼接还原
				if (result.isHasFast() && result.getSourceSql() == null) {
					sql = result.getFastPreSql(null).concat(" @fast(").concat(result.getFastSql(null)).concat(") ")
							.concat(result.getFastTailSql(null));
				}
				// include 片段若存在方言变体,展开结果不能回写单一父 key(否则首个查询方言冻结后续方言)
				boolean includeDialectSensitive = false;
				Include.beginDialectSensitiveTracking();
				try {
					sql = MacroUtils.replaceMacros(sql, (Map) sqlCache, paramValues, false, macros, dialect);
				} finally {
					includeDialectSensitive = Include.endDialectSensitiveTracking();
				}
				// 重新解析sql内容:用原始dialect解析,保持base sql与启动解析一致的通用形态,
				// 避免首次查询方言的函数转换结果被固化进缓存(其他方言查询时产生错误SQL)
				SqlToyConfig tmpConfig = SqlConfigParseUtils.parseSqlToyConfig(sql, originalDialect, sqlType);
				result.setHasUnion(tmpConfig.isHasUnion());
				result.setHasWith(tmpConfig.isHasWith());
				result.setHasFast(tmpConfig.isHasFast());
				result.setFastSql(tmpConfig.getFastSql(null));
				result.setFastPreSql(tmpConfig.getFastPreSql(null));
				result.setFastTailSql(tmpConfig.getFastTailSql(null));
				result.setFastWithSql(tmpConfig.getFastWithSql(null));
				result.setSql(tmpConfig.getSql());
				result.setSourceSql(tmpConfig.getSourceSql());
				result.setParamsName(tmpConfig.getParamsName());
				if (hasCountInclude) {
					isParamInclude |= StringUtil.matches(countSql, SqlToyConstants.INCLUDE_PARAM_PATTERN);
					Include.beginDialectSensitiveTracking();
					try {
						countSql = MacroUtils.replaceMacros(countSql, (Map) sqlCache, paramValues, false, macros,
								dialect);
					} finally {
						includeDialectSensitive |= Include.endDialectSensitiveTracking();
					}
					SqlConfigParseUtils.configureCountSql(result, countSql, originalDialect);
				}
				// 2023-8-19 增加了@include(:scriptName) 模式，每次都是动态的
				// 完全是@include(sqlId)模式且 include 不存在方言变体时，下次无需再进行sql拼装，提升性能
				if (!isParamInclude && !includeDialectSensitive && !kingbaseMysqlCache) {
					result.setHasIncludeSql(false);
					// 按实际命中的缓存key(sqlId或其方言变体)原子替换,保持只解析一次的语义
					sqlCache.put(hitKey, result);
				}
			}
		} else {
			// 解析结果包含目标方言、快分页结构和空白参数过滤器,三者均参与缓存key
			// (原key缺方言:同一代码SQL先按sqlite解析后,postgresql请求命中sqlite产物,跨方言复用错配)
				// update 2026-12-24 KingbaseES MySQL兼容模式(dialect=mysql)代码SQL缓存与普通MySQL隔离,
				// 防止同context多数据源共用缓存时Kingbase兼容产物与MySQL原生产物互相串用
				String codeSqlDialect = isKingbaseAsMysqlCache(realDialect) ? realDialect.concat("@kingbase") : realDialect;
				String codeSqlKey = codeSqlDialect + (char) 0 + sqlType + (char) 0 + (blankToNull ? "1" : "0") + sqlKey;
			result = codeSqlCache.get(codeSqlKey);
			if (result == null) {
				boolean hasInclude = StringUtil.matches(sqlKey, SqlToyConstants.INCLUDE_PATTERN);
				boolean isParamInclude = false;
				boolean includeDialectSensitive = false;
				// 替换include的实际sql
				if (hasInclude) {
					isParamInclude = StringUtil.matches(sqlKey, SqlToyConstants.INCLUDE_PARAM_PATTERN);
					Include.beginDialectSensitiveTracking();
					try {
						String sql = MacroUtils.replaceMacros(sqlKey, (Map) sqlCache, paramValues, false, macros,
								dialect);
						result = SqlConfigParseUtils.parseSqlToyConfig(sql, realDialect, sqlType);
					} finally {
						includeDialectSensitive = Include.endDialectSensitiveTracking();
					}
				} else {
					result = SqlConfigParseUtils.parseSqlToyConfig(sqlKey, realDialect, sqlType);
				}
				// 设置默认空白查询条件过滤filter,便于直接传递sql语句情况下查询条件的处理
				if (blankToNull) {
					result.addFilter(new ParamFilterModel("blank", new String[] { "*" }));
				}
				// 限制数量的原因是存在部分代码中的sql会拼接条件参数值，导致不同的sql无限增加
				// 非@include(:paramName)模式且 include 不存在方言变体时才可以缓存
				// update 2026-11-10 超限改putBounded回收约1/4后继续写入:原size()<max守卫在写满后
				// 永久停缓存,动态拼接SQL每次全量重新parseSqlToyConfig(性能断崖,第三处同款);
				// 配置<=0保留旧语义(关闭缓存),避免putBounded"<=0不限制"造成无界增长
				if (!isParamInclude && !includeDialectSensitive && SqlToyConstants.getMaxCodeSqlCount() > 0) {
					CollectionUtil.putBounded(codeSqlCache, codeSqlKey, result, SqlToyConstants.getMaxCodeSqlCount());
				}
			}
		}
		return result;
	}

	/**
	 * update 2026-9-23 自getSqlConfig抽取:按指定方言查找sqlId方言变体,含版本化方言的
	 * 家族命名回退链(oracle11→oracle、sqlserver→mssql、postgresql→postgres、
	 * postgresql14→postgresql、mysql57→mysql),无变体返回null
	 *
	 * @param sqlKey  sqlId
	 * @param dialect 已小写规整的方言识别名
	 * @return 命中的方言变体配置,不存在返回null
	 */
	private boolean isKingbaseAsMysqlCache(String dialect) {
		if (!Dialect.MYSQL.equalsIgnoreCase(dialect) && !Dialect.MYSQL57.equalsIgnoreCase(dialect)) {
			return false;
		}
		DBProfile profile = SqlToyThreadDataHolder.getDBProfile();
		return profile != null && profile.isKingbase();
	}

	public SqlToyConfig getDialectVariant(String sqlKey, String dialect) {
		if (StringUtil.isBlank(dialect)) {
			return null;
		}
		// sqlId_dialect
		SqlToyConfig result = sqlCache.get(sqlKey.concat("_").concat(dialect));
		// dialect_sqlId
		if (result == null) {
			result = sqlCache.get(dialect.concat("_").concat(sqlKey));
		}
		// 兼容oracle11 sql获取不到，用oracle再次获取
		if (result == null && dialect.equals(Dialect.ORACLE11)) {
			result = sqlCache.get(sqlKey.concat("_oracle"));
			if (result == null) {
				result = sqlCache.get("oracle_".concat(sqlKey));
			}
		}
		// 兼容一下sqlserver的命名
		if (result == null && dialect.equals(Dialect.SQLSERVER)) {
			result = sqlCache.get(sqlKey.concat("_mssql"));
			if (result == null) {
				result = sqlCache.get("mssql_".concat(sqlKey));
			}
		} // 兼容一下postgres的命名
		if (result == null && dialect.equals(Dialect.POSTGRESQL)) {
			result = sqlCache.get(sqlKey.concat("_postgres"));
			if (result == null) {
				result = sqlCache.get("postgres_".concat(sqlKey));
			}
		} // 兼容postgresql14版本方言,获取不到用postgresql命名的sql再次获取
		if (result == null && dialect.equals(Dialect.POSTGRESQL14)) {
			result = sqlCache.get(sqlKey.concat("_").concat(Dialect.POSTGRESQL));
			if (result == null) {
				result = sqlCache.get(Dialect.POSTGRESQL.concat("_").concat(sqlKey));
			}
		} // 兼容mysql57版本方言,获取不到用mysql命名的sql再次获取
		if (result == null && dialect.equals(Dialect.MYSQL57)) {
			result = sqlCache.get(sqlKey.concat("_").concat(Dialect.MYSQL));
			if (result == null) {
				result = sqlCache.get(Dialect.MYSQL.concat("_").concat(sqlKey));
			}
		}
		return result;
	}

	/**
	 * 判断sql配置实际命中的缓存key(sqlId本身或其方言变体),供@include展开后按原key替换缓存,
	 * 与getSqlConfig中的查找顺序保持一致
	 *
	 * @param config
	 * @param sqlKey
	 * @param realDialect
	 * @return
	 */
	private String getHitCacheKey(SqlToyConfig config, String sqlKey, String realDialect) {
		String hitKey = sqlKey;
		if (!"".equals(realDialect)) {
			String[] variantKeys;
			if (realDialect.equals(Dialect.ORACLE11)) {
				variantKeys = new String[] { sqlKey.concat("_").concat(realDialect),
						realDialect.concat("_").concat(sqlKey), sqlKey.concat("_").concat(Dialect.ORACLE),
						Dialect.ORACLE.concat("_").concat(sqlKey) };
			} else if (realDialect.equals(Dialect.SQLSERVER)) {
				variantKeys = new String[] { sqlKey.concat("_").concat(realDialect),
						realDialect.concat("_").concat(sqlKey), sqlKey.concat("_").concat("mssql"),
						"mssql_".concat(sqlKey) };
			} else if (realDialect.equals(Dialect.POSTGRESQL)) {
				variantKeys = new String[] { sqlKey.concat("_").concat(realDialect),
						realDialect.concat("_").concat(sqlKey), sqlKey.concat("_").concat("postgres"),
						"postgres_".concat(sqlKey) };
			} else if (realDialect.equals(Dialect.POSTGRESQL14)) {
				variantKeys = new String[] { sqlKey.concat("_").concat(realDialect),
						realDialect.concat("_").concat(sqlKey), sqlKey.concat("_").concat(Dialect.POSTGRESQL),
						Dialect.POSTGRESQL.concat("_").concat(sqlKey) };
			} else if (realDialect.equals(Dialect.MYSQL57)) {
				variantKeys = new String[] { sqlKey.concat("_").concat(realDialect),
						realDialect.concat("_").concat(sqlKey), sqlKey.concat("_").concat(Dialect.MYSQL),
						Dialect.MYSQL.concat("_").concat(sqlKey) };
			} else {
				variantKeys = new String[] { sqlKey.concat("_").concat(realDialect),
						realDialect.concat("_").concat(sqlKey) };
			}
			// 按引用比对确定实际命中的key,确保替换的就是本次查找返回的缓存条目
			for (String key : variantKeys) {
				if (sqlCache.get(key) == config) {
					return key;
				}
			}
		}
		return hitKey;
	}

	/**
	 * 取出 sqlId 对应的配置(原始配置,不保证 include 已展开)。
	 */
	public SqlToyConfig getSqlToyConfig(String sqlId) {
		if (sqlId == null) {
			return null;
		}
		return sqlCache.get(sqlId);
	}

	/**
	 * 加入sql 片段解析产生对应的sqlToyConfig 放入缓存
	 * 
	 * @param sqlSegment
	 * @return
	 * @throws Exception
	 */
	public SqlToyConfig parseSqlSagment(Object sqlSegment) throws Exception {
		return SqlXMLConfigParse.parseSagment(sqlSegment, this.encoding, this.dialect, null);
	}

	public SqlToyConfig parseSqlSagment(Object sqlSegment, String id) throws Exception {
		return SqlXMLConfigParse.parseSagment(sqlSegment, this.encoding, this.dialect, id);
	}

	/**
	 * 开放sql文件由开发者放入sqltoy统一解析管理
	 * 
	 * @param sqlFile
	 * @throws Exception
	 */
	public void parseSqlFile(Object sqlFile) throws Exception {
		SqlXMLConfigParse.parseSingleFile(sqlFile, filesLastModifyMap, sqlCache, encoding, dialect, true, -1);
	}

	/**
	 * 直接构造SqlToyConfig 放入sqltoy 缓存
	 * 
	 * @param sqlToyConfig
	 * @throws Exception
	 */
	public void putSqlToyConfig(SqlToyConfig sqlToyConfig) throws Exception {
		if (sqlToyConfig == null || StringUtil.isBlank(sqlToyConfig.getId())) {
			logger.warn("sqlToyConfig is null or its id is null!");
			return;
		}
		// 判断是否已经存在，存在则清理一下分页优化的缓存
		if (sqlCache.containsKey(sqlToyConfig.getId())) {
			logger.warn("duplicate sql found:id={} will be overwritten!", sqlToyConfig.getId());
			// 移除分页优化缓存
			PageOptimizeUtils.remove(sqlToyConfig.getId());
		}
		sqlCache.put(sqlToyConfig.getId(), sqlToyConfig);
	}

	/**
	 * 判断sqlId是否存在
	 * 
	 * @param sqlId
	 * @return
	 */
	public boolean existSqlId(String sqlId) {
		return sqlCache.containsKey(sqlId);
	}

	public void removeSql(String sqlId) {
		sqlCache.remove(sqlId);
	}

	/**
	 * @param sqlResourcesDir the resourcesDir to set
	 */
	public void setSqlResourcesDir(String sqlResourcesDir) {
		this.sqlResourcesDir = sqlResourcesDir;
	}

	/**
	 * @param sqlResources the mappingResources to set
	 */
	public void setSqlResources(List sqlResources) {
		this.sqlResources = sqlResources;
	}

	/**
	 * @param encoding the encoding to set
	 */
	public void setEncoding(String encoding) {
		this.encoding = encoding;
	}

	/**
	 * @param dialect the dialect to set
	 */
	public void setDialect(String dialect) {
		this.dialect = dialect;
	}

	/**
	 * @return the dialect
	 */
	public String getDialect() {
		return dialect;
	}

	/**
	 * update 2026-9-23 realDialect优先(sqltoyContext.realDialectFirst推送)
	 *
	 * @param realDialectFirst true表示线程档案的真实方言优先参与sqlId变体查找
	 */
	public void setRealDialectFirst(boolean realDialectFirst) {
		this.realDialectFirst = realDialectFirst;
	}

	/**
	 * @return the realDialectFirst
	 */
	public boolean isRealDialectFirst() {
		return realDialectFirst;
	}

	/**
	 * 进程销毁
	 */
	public synchronized void destroy() {
		try {
			if (watcher != null && !watcher.isInterrupted()) {
				watcher.interrupt();
			}
		} catch (Exception e) {
			logger.warn("exception occurred while destroying the sql file modify watcher thread!{}", e.getMessage());
		}
	}
}