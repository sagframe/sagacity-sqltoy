package org.sagacity.sqltoy.config.model;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyThreadDataHolder;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.IgnoreCaseSet;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.Dialect;
import org.sagacity.sqltoy.utils.NumberUtil;
import org.sagacity.sqltoy.utils.ReservedWordsUtil;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 单个sql被解析后的模型
 * @author zhongxuchen
 * @version v1.0,Date:2014-12-09
 * @modify Date:2020-08-02 1、修改secureMasks、formatModels类型为List并实例化空集合
 *         2、translateMap也实例化,便于后续处理 3、resultProcessor 也实例化非空集合
 */
@SuppressWarnings({ "rawtypes" })
public class SqlToyConfig implements Serializable, java.lang.Cloneable {
	private final static Logger logger = LoggerFactory.getLogger(SqlToyConfig.class);

	private static final long serialVersionUID = 3168222164418634488L;

	/**
	 * 数据库方言
	 */
	private String dialect;

	// 方言转换会抹掉原始拼写与参数结构(如to_char→strftime不可逆),保留转换前源码供其他方言重新适配
	private String sourceSql;
	private String sourceCountSql;
	private ConcurrentHashMap<String, SqlToyConfig> parsedDialects;
	private Set<String> overriddenFastParts;

	/**
	 * update 2026-9-23
	 * realDialectFirst变体匹配标记:sql经realDialect变体匹配选中时置位(SqlToyContext.resolveRealDialectVariant
	 * 与SqlScriptLoader.getSqlConfig线程分支),仅带此标记的sql在getDialectSql收口点按真实方言做函数/保留字转换,
	 * 未命中变体回退base的sql保持配置方言行为。变体实例只可能经对应方言的匹配路径到达(直接以变体id查询除外),
	 * 标记为实例固有属性,super.clone自动携带
	 */
	private boolean realDialectMatched = false;

	/**
	 * 查询参数条件过滤器
	 */
	private List<ParamFilterModel> filters = new ArrayList<ParamFilterModel>();

	/**
	 * 翻译器
	 */
	private HashMap<String, FieldTranslate> translateMap = new HashMap<String, FieldTranslate>();

	/**
	 * 安全脱敏配置
	 */
	private List<SecureMask> secureMasks = new ArrayList<SecureMask>();

	/**
	 * 格式化定义
	 */
	private List<FormatModel> formatModels = new ArrayList<FormatModel>();

	/**
	 * sql特定使用的dataSource(一般在项目跨多个数据库且是查询语句时使用)
	 */
	private String dataSource;

	/**
	 * 分库策略
	 */
	private ShardingStrategyConfig dataSourceSharding;

	/**
	 * 分表策略
	 */
	private List<ShardingStrategyConfig> tableShardings = new ArrayList<ShardingStrategyConfig>();

	/**
	 * 分表对应参数合集
	 */
	private String[] tableShardingParams = null;

	/**
	 * 分库对应参数合集
	 */
	private String[] dbShardingParams = null;

	/**
	 * 对列进行拼接方式定义
	 */
	private LinkModel linkModel = null;

	/**
	 * sqlId,对应xml定义的sql唯一标志
	 */
	private String id;

	/**
	 * 默认为查询语句
	 */
	private SqlType sqlType;

	/**
	 * sql内容
	 */
	private String sql;

	/**
	 * 针对多方言存放sql
	 */
	private ConcurrentHashMap<String, String> dialectSqlMap = new ConcurrentHashMap<String, String>();

	/**
	 * 快速分页部分的sql
	 */
	private String fastSql;

	/**
	 * 快速分页用到的with as 部分sql
	 */
	private String fastWithSql;

	/**
	 * 快速分页前部分sql
	 */
	private String fastPreSql;

	/**
	 * 快速分页后部分sql
	 */
	private String fastTailSql;

	/**
	 * 针对极端性能要求的查询，提供独立的取总记录数的sql
	 */
	private String countSql;

	/**
	 * 是否union all形式的分页查询
	 */
	private boolean isUnionAllCount = false;

	/**
	 * 参数名称,按照参数出现的顺序排列
	 */
	private String[] paramsName;

	/**
	 * 缓存条件参数名称(包含aliasName),解析过程已经增加
	 */
	private List<String> cacheArgNames = new ArrayList<String>();

	/**
	 * 是否有分页优化
	 */
	private boolean hasFast = false;

	/**
	 * 是否存在with查询
	 */
	private boolean hasWith = false;

	/**
	 * 判定sql是否有union 语法
	 */
	private boolean hasUnion = false;

	/**
	 * @fast场景下外围是否已经包含了()
	 */
	private boolean ignoreBracket = false;

	/**
	 * 解密字段
	 */
	private IgnoreCaseSet decryptColumns;

	/**
	 * sql中是否包含@include(sqlId) sql片段嵌入
	 */
	private boolean hasIncludeSql = false;

	/**
	 * xml最后修改时间
	 */
	private LocalDateTime lastUpdateTime;

	/**
	 * 查询超时时长(秒)
	 */
	private Integer queryTimeout;

	/**
	 * @return the hasUnion
	 */
	public boolean isHasUnion() {
		return hasUnion;
	}

	/**
	 * @param hasUnion the hasUnion to set
	 */
	public void setHasUnion(boolean hasUnion) {
		this.hasUnion = hasUnion;
	}

	/**
	 * 快速分页部分的sql引用with as表名的位置，即用到第几个with
	 */
	private int fastWithIndex = -1;
	// <page-optimize alive-max="100" alive-seconds="90"/>

	/**
	 * 分页优化器
	 */
	private PageOptimize pageOptimize;

	/**
	 * 是否打印输出sql，通过sql注释中增加#not_print#或 #not_debug#进行关闭
	 */
	private Boolean showSql;

	/**
	 * 忽视空集合
	 */
	private boolean ignoreEmpty = false;

	/**
	 * @return the ignoreEmpty
	 */
	public boolean isIgnoreEmpty() {
		return ignoreEmpty;
	}

	/**
	 * @param ignoreEmpty the ignoreEmpty to set
	 */
	public void setIgnoreEmpty(boolean ignoreEmpty) {
		this.ignoreEmpty = ignoreEmpty;
	}

	/**
	 * 查询结果处理器
	 */
	private List resultProcessor = new ArrayList();

	private NoSqlConfigModel noSqlConfigModel;

	public SqlToyConfig(String dialect) {
		this.dialect = dialect;
	}

	public SqlToyConfig(String id, String sql) {
		this.id = id;
		this.sql = sql;
	}

	/**
	 * @return the id
	 */
	public String getId() {
		return id;
	}

	/**
	 * @param id the id to set
	 */
	public void setId(String id) {
		this.id = id;
	}

	public String getSql() {
		return getDialectSql("sql", sql, dialect);
	}

	/**
	 * @return the sql
	 */
	public String getSql(String dialect) {
		return getDialectSql("sql", sql, dialect);
	}

	/**
	 * @param sql the sql to set
	 */
	public void setSql(String sql) {
		this.sql = sql;
		setSourceSql(null);
	}

	private void invalidateFastPart(String part) {
		// 显式设置的片段按新内容适配，避免跨方言重新解析时恢复旧片段。
		if (sourceSql != null) {
			if (overriddenFastParts == null) {
				overriddenFastParts = new HashSet<>(4);
			}
			overriddenFastParts.add(part);
		}
		dialectSqlMap.keySet().removeIf(key -> key.endsWith("." + part));
	}

	public String getSourceSql() {
		return sourceSql;
	}

	public void setSourceSql(String sql) {
		this.sourceSql = sql;
		this.parsedDialects = sql == null ? null : new ConcurrentHashMap<>(2);
		this.overriddenFastParts = null;
		dialectSqlMap.clear();
	}

	/** XML 分页可从原文绑定参数。显式覆盖的快分页片段以调用方提供的内容为准。 */
	public String getPagingSourceSql() {
		return id != null && overriddenFastParts == null ? sourceSql : null;
	}

	/**
	 * @return the hasFast
	 */
	public boolean isHasFast() {
		return hasFast;
	}

	/**
	 * @param hasFast the hasFastPage to set
	 */
	public void setHasFast(boolean hasFast) {
		this.hasFast = hasFast;
	}

	/**
	 * @return the isUnionAllCount
	 */
	public boolean isUnionAllCount() {
		return isUnionAllCount;
	}

	/**
	 * @param isUnionAllCount the isUnionAllCount to set
	 */
	public void setUnionAllCount(boolean isUnionAllCount) {
		this.isUnionAllCount = isUnionAllCount;
	}

	/**
	 * @return the paramsName
	 */
	public String[] getParamsName() {
		return paramsName;
	}

	/**
	 * @param paramsName the paramsName to set
	 */
	public void setParamsName(String[] paramsName) {
		this.paramsName = paramsName;
	}

	/**
	 * @param paramFilters the filterMap to set
	 */
	public void addFilters(List<ParamFilterModel> paramFilters) {
		if (paramFilters != null && !paramFilters.isEmpty()) {
			this.filters.addAll(paramFilters);
		}
	}

	public void addFilter(ParamFilterModel paramFilter) {
		if (paramFilter != null) {
			this.filters.add(paramFilter);
		}
	}

	public List<ParamFilterModel> getFilters() {
		return this.filters;
	}

	/**
	 * @return the translateMap
	 */
	public HashMap<String, FieldTranslate> getTranslateMap() {
		return translateMap;
	}

	/**
	 * @param translateMap the translateMap to set
	 */
	public void setTranslateMap(HashMap<String, FieldTranslate> translateMap) {
		this.translateMap = translateMap;
	}

	/**
	 * @return the linkModel
	 */
	public LinkModel getLinkModel() {
		return linkModel;
	}

	/**
	 * @param linkModel the linkModel to set
	 */
	public void setLinkModel(LinkModel linkModel) {
		this.linkModel = linkModel;
	}

	/**
	 * @return the resultProcessor
	 */
	public List getResultProcessor() {
		return resultProcessor;
	}

	/**
	 * @param resultProcessor the resultProcessor to set
	 */
	public void setResultProcessor(List resultProcessor) {
		this.resultProcessor = resultProcessor;
	}

	/**
	 * @return the hasWith
	 */
	public boolean isHasWith() {
		return hasWith;
	}

	/**
	 * @param hasWith the hasWith to set
	 */
	public void setHasWith(boolean hasWith) {
		this.hasWith = hasWith;
	}

	/**
	 * @return the fastSql
	 */
	public String getFastSql(String dialect) {
		return getDialectSql("fastSql", fastSql, dialect);
	}

	/**
	 * @param fastSql the fastSql to set
	 */
	public void setFastSql(String fastSql) {
		this.fastSql = fastSql;
		invalidateFastPart("fastSql");
	}

	/**
	 * @return the fastWithSql
	 */
	public String getFastWithSql(String dialect) {
		return getDialectSql("fastWithSql", fastWithSql, dialect);
	}

	/**
	 * @param fastWithSql the fastWithSql to set
	 */
	public void setFastWithSql(String fastWithSql) {
		this.fastWithSql = fastWithSql;
		invalidateFastPart("fastWithSql");
	}

	/**
	 * @return the fastPreSql
	 */
	public String getFastPreSql(String dialect) {
		return getDialectSql("fastPreSql", fastPreSql, dialect);
	}

	/**
	 * @param fastPreSql the fastPreSql to set
	 */
	public void setFastPreSql(String fastPreSql) {
		this.fastPreSql = fastPreSql;
		invalidateFastPart("fastPreSql");
	}

	/**
	 * @return the fastTailSql
	 */
	public String getFastTailSql(String dialect) {
		return getDialectSql("fastTailSql", fastTailSql, dialect);
	}

	/**
	 * @param fastTailSql the fastTailSql to set
	 */
	public void setFastTailSql(String fastTailSql) {
		this.fastTailSql = fastTailSql;
		invalidateFastPart("fastTailSql");
	}

	/**
	 * 判定sql是否以:name形式传递参数还是直接=?模式
	 * 
	 * @return
	 */
	public boolean isNamedParam() {
		if (this.paramsName != null && this.paramsName.length > 0) {
			return true;
		}
		return false;
	}

	/**
	 * @return the fastWithIndex
	 */
	public int getFastWithIndex() {
		return fastWithIndex;
	}

	/**
	 * @param fastWithIndex the fastWithIndex to set
	 */
	public void setFastWithIndex(int fastWithIndex) {
		this.fastWithIndex = fastWithIndex;
	}

	/**
	 * @return the countSql
	 */
	public String getCountSql(String dialect) {
		return getDialectSql("countSql", countSql, dialect);
	}

	/**
	 * @param countSql the countSql to set
	 */
	public void setCountSql(String countSql) {
		this.countSql = countSql;
		setSourceCountSql(null);
	}

	public String getSourceCountSql() {
		return sourceCountSql;
	}

	public void setSourceCountSql(String countSql) {
		this.sourceCountSql = countSql;
		if (dialectSqlMap != null) {
			dialectSqlMap.keySet().removeIf(key -> key.endsWith(".countSql"));
		}
	}

	/**
	 * @return the sqlType
	 */
	public SqlType getSqlType() {
		return sqlType;
	}

	/**
	 * @param sqlType the sqlType to set
	 */
	public void setSqlType(SqlType sqlType) {
		this.sqlType = sqlType;
	}

	/**
	 * @return the dataSource
	 */
	public String getDataSource() {
		return dataSource;
	}

	/**
	 * @param dataSource the dataSource to set
	 */
	public void setDataSource(String dataSource) {
		this.dataSource = dataSource;
	}

	/**
	 * @return the secureMasks
	 */
	public List<SecureMask> getSecureMasks() {
		return secureMasks;
	}

	/**
	 * @param secureMasks the secureMasks to set
	 */
	public void setSecureMasks(List<SecureMask> secureMasks) {
		this.secureMasks = secureMasks;
	}

	/**
	 * @return the noSqlConfigModel
	 */
	public NoSqlConfigModel getNoSqlConfigModel() {
		return noSqlConfigModel;
	}

	/**
	 * @param noSqlConfigModel the noSqlConfigModel to set
	 */
	public void setNoSqlConfigModel(NoSqlConfigModel noSqlConfigModel) {
		this.noSqlConfigModel = noSqlConfigModel;
	}

	/**
	 * @return the showSql
	 */
	public Boolean isShowSql() {
		return showSql;
	}

	/**
	 * @param showSql the showSql to set
	 */
	public void setShowSql(Boolean showSql) {
		this.showSql = showSql;
	}

	/**
	 * @return the formatModels
	 */
	public List<FormatModel> getFormatModels() {
		return formatModels;
	}

	/**
	 * @param formatModels the formatModels to set
	 */
	public void setFormatModels(List<FormatModel> formatModels) {
		this.formatModels = formatModels;
	}

	@Override
	public SqlToyConfig clone() {
		try {
			SqlToyConfig cloned = (SqlToyConfig) super.clone();
			// dialectSqlMap必须要深度clone，避免还是对象引用关系(在一些场景下会改变dialectSqlMap)
			// 其他属性则无需进行深度clone，因为不会去改变(noSqlConfigModel除外)
			if (this.dialectSqlMap != null) {
				cloned.dialectSqlMap = new ConcurrentHashMap<>(this.dialectSqlMap);
			}
			if (this.parsedDialects != null) {
				cloned.parsedDialects = new ConcurrentHashMap<>(this.parsedDialects);
			}
			if (this.overriddenFastParts != null) {
				cloned.overriddenFastParts = new HashSet<>(this.overriddenFastParts);
			}
			// noSqlConfigModel需clone:Elastic.endPoint()会改写endpoint,共享引用会污染缓存中的配置
			if (this.noSqlConfigModel != null) {
				cloned.noSqlConfigModel = this.noSqlConfigModel.clone();
			}
			// 克隆paramsName(冗余性，本质此参数不会被修改)
			if (this.paramsName != null) {
				cloned.paramsName = this.paramsName.clone();
			}
			// update 2026-9-14
			// translateMap必须深度clone:DialectUtils.getUnifyParamsNamedConfig会对clone后的translateMap就地put动态
			// translate并改写FieldTranslate的translates数组,浅共享会把本次查询的动态翻译永久写入sqlCache中的配置实例
			// (后续同sqlId查询被污染)且并发下写非线程安全HashMap;此处按"实际会被改写的字段"同步补齐深拷贝(translates
			// 数组复制,Translate保留共享引用);注意:原配置无xml翻译声明(空map)时同样必须换成新实例——动态translate查询正是往这个空map里put
			if (this.translateMap != null) {
				HashMap<String, FieldTranslate> clonedTranslateMap = new HashMap<String, FieldTranslate>(
						this.translateMap.size() * 2);
				FieldTranslate clonedFieldTranslate;
				for (Map.Entry<String, FieldTranslate> entry : this.translateMap.entrySet()) {
					clonedFieldTranslate = new FieldTranslate();
					clonedFieldTranslate.colName = entry.getValue().colName;
					clonedFieldTranslate.keyField = entry.getValue().keyField;
					clonedFieldTranslate.aliasName = entry.getValue().aliasName;
					if (entry.getValue().translates != null) {
						clonedFieldTranslate.translates = entry.getValue().translates.clone();
					}
					clonedTranslateMap.put(entry.getKey(), clonedFieldTranslate);
				}
				cloned.translateMap = clonedTranslateMap;
			}
			return cloned;
		} catch (CloneNotSupportedException e) {
			logger.error("clone method execution failed", e);
		}
		return null;
	}

	/**
	 * 已经包含aliasName,解析过程已经增加
	 * 
	 * @param name
	 */
	public void addCacheArgParam(String name) {
		String nameLow = name.toLowerCase(Locale.ROOT);
		boolean exists = false;
		for (String argName : cacheArgNames) {
			if (argName.toLowerCase(Locale.ROOT).equals(nameLow)) {
				exists = true;
				break;
			}
		}
		if (!exists) {
			this.cacheArgNames.add(name);
		}
	}

	public List<String> getCacheArgNames() {
		return this.cacheArgNames;
	}

	/**
	 * 包含 sqltoyConfig中paramsName、cacheArgNames、filters中所有参数名称的合集
	 * 
	 * @return
	 */
	public String[] getFullParamNames() {
		// filters中存在动态增量参数(increment-time="${paramName}")时,被引用的参数必须参与合并,
		// 否则参数值会在QueryExecutorBuilder按参数名装配时被丢弃,导致增量静默失效
		boolean hasDynIncrementParam = false;
		// clone型filter的param是取值来源,允许不出现在sql中,必须参与参数名合并
		boolean hasCloneSourceParam = false;
		// update 2026-12-24 date_diff的params源参数由调用方传入、可不出现在sql中(sql只写:days),
		// 不合并则装配阶段源值被丢弃,filterDateDiff找不到源参数响亮报错,与clone同类坑
		boolean hasDateDiffParam = false;
		if (filters != null && !filters.isEmpty()) {
			for (ParamFilterModel filter : filters) {
				if (filter.getIncrementTime() != null && !NumberUtil.isNumber(filter.getIncrementTime())) {
					hasDynIncrementParam = true;
				}
				if ("clone".equals(filter.getFilterType()) && StringUtil.isNotBlank(filter.getParam())) {
					hasCloneSourceParam = true;
				}
				if ("date_diff".equals(filter.getFilterType())) {
					hasDateDiffParam = true;
				}
				if (hasDynIncrementParam && hasCloneSourceParam && hasDateDiffParam) {
					break;
				}
			}
		}
		if ((cacheArgNames == null || cacheArgNames.isEmpty()) && !hasDynIncrementParam && !hasCloneSourceParam
				&& !hasDateDiffParam) {
			return this.paramsName;
		}
		Set<String> keys = new HashSet<String>();
		List<String> params = new ArrayList<String>();
		String key;
		if (this.paramsName != null && this.paramsName.length > 0) {
			for (String item : this.paramsName) {
				key = item.toLowerCase(Locale.ROOT);
				if (!keys.contains(key)) {
					keys.add(key);
					params.add(item);
				}
			}
		}
		// 增加cacheArgs中存在的参数名称
		if (cacheArgNames != null) {
			for (String item : cacheArgNames) {
				key = item.toLowerCase(Locale.ROOT);
				if (!keys.contains(key)) {
					keys.add(key);
					params.add(item);
				}
			}
		}
		// 增加filters中存在的参数名称
		if (filters != null && !filters.isEmpty()) {
			String incrementTime;
			String paramName;
			for (ParamFilterModel filter : filters) {
				incrementTime = filter.getIncrementTime();
				// to-date 增加时间为动态参数${incrementDays},解析时已经去除${};
				// -incrementDays为负数引用,剥离前导负号取真实参数名
				if (StringUtil.isNotBlank(incrementTime) && !NumberUtil.isNumber(incrementTime)) {
					paramName = incrementTime.startsWith("-") ? incrementTime.substring(1) : incrementTime;
					key = paramName.toLowerCase(Locale.ROOT);
					if (!keys.contains(key)) {
						keys.add(key);
						params.add(paramName);
					}
				}
				// clone型filter的param是取值来源,允许不出现在sql中(如前端传单日期克隆给as-param的区间参数)
				// 不合并则传值被装配丢弃,导致clone静默失效
				if ("clone".equals(filter.getFilterType()) && StringUtil.isNotBlank(filter.getParam())) {
					key = filter.getParam().toLowerCase(Locale.ROOT);
					if (!"*".equals(key) && !keys.contains(key)) {
						keys.add(key);
						params.add(filter.getParam());
					}
				}
				// update 2026-12-24 date_diff:源参数(params)由调用方传入、目标参数(param)接收差值,
				// 二者均须并入完整参数名,否则装配丢弃源值致filterDateDiff报错
				if ("date_diff".equals(filter.getFilterType())) {
					if (filter.getParams() != null) {
						for (String src : filter.getParams()) {
							key = src.toLowerCase(Locale.ROOT);
							if (!"*".equals(key) && !keys.contains(key)) {
								keys.add(key);
								params.add(src);
							}
						}
					}
					if (StringUtil.isNotBlank(filter.getParam())) {
						key = filter.getParam().toLowerCase(Locale.ROOT);
						if (!"*".equals(key) && !keys.contains(key)) {
							keys.add(key);
							params.add(filter.getParam());
						}
					}
				}
			}
		}
		return params.toArray(new String[0]);
	}

	/**
	 * update 2026-9-23
	 * realDialectFirst补齐函数替换遗漏:6个片段getter(sql/countSql/fastSql/fastPreSql/fastTailSql/fastWithSql)
	 * 全部汇聚本私有方法,惰性转换的目标方言在此换算为连接探测的真实方言(线程档案由processDataSource按连接绑定)。
	 * 仅限经realDialectFirst变体匹配选中的sql(realDialectMatched标记,未命中变体回退base的sql保持配置方言行为),
	 * 且仅作用于sql形态转换层(函数与保留字),分页等执行策略的dbType分派不受影响;真实方言与查询方言一致、线程无
	 * 档案(连接外解析)或开关关闭时行为零变化;换算后与解析方言标签不相等从而走转换路径,dialectSqlMap按真实方言 缓存仍只转换一次
	 *
	 * @param type       如:sql、fastPage等
	 * @param sqlContent
	 * @param dialect
	 * @return
	 */
	private String getDialectSql(String type, String sqlContent, String dialect) {
		if (StringUtil.isBlank(sqlContent)) {
			return sqlContent;
		}
		String convertDialect = resolveSqlDialect(dialect);
		if (convertDialect == null || convertDialect.equals("") || convertDialect.equals(Dialect.UNDEFINE)) {
			return sqlContent;
		}
		// update 2026-10-18 CTE物化hint按目标dbType保留/剔除:AS [NOT]
		// MATERIALIZED仅PG12+及同内核衍生库(openGauss/金仓/
		// Vastbase/瀚高,真库实测)支持,其余库混入即报语法错误,对不支持库剔除(仅失物化优化、不改查询语义)。
		int convertDbType = DataSourceUtils.getDBType(convertDialect);
		// update 2026-12-24 连接真实库为KingbaseES MySQL兼容模式但配置方言为mysql时:启动期解析无连接档案,
		// 固化的MySQL函数产物(如DATE(x)/timestampdiff裸单位)在该模式部分构建不可执行;运行期线程档案已绑定,
		// 按sourceSql重新适配一次(缓存key带@kingbase隔离),函数转换内按DBProfile.isKingbase()选兼容形态
		DBProfile profile = SqlToyThreadDataHolder.getDBProfile();
		boolean kingbaseAsMysql = (Dialect.MYSQL.equalsIgnoreCase(convertDialect)
				|| Dialect.MYSQL57.equalsIgnoreCase(convertDialect)) && profile != null && profile.isKingbase()
				&& (sourceSql != null || sourceCountSql != null);
		if (convertDialect.equals(this.dialect) && !kingbaseAsMysql) {
			return SqlWithAnalysis.adaptCteMaterialized(sqlContent, convertDbType);
		}
		String suffix = kingbaseAsMysql ? "@kingbase" : "";
		String key = convertDialect.concat(suffix).concat(".").concat(type);
		// update 2026-9-8 containsKey+get+put三次查找合并为computeIfAbsent(并发首查免重复计算)
		return dialectSqlMap.computeIfAbsent(key, k -> {
			String dialectSql;
			if ("countSql".equals(type) && sourceCountSql != null) {
				// count源码按目标方言重新解析(清注释/函数/保留字/embed),不在已转换产物上二次适配
				dialectSql = SqlConfigParseUtils.parseCountSql(sourceCountSql, convertDialect);
			} else if (!"countSql".equals(type) && sourceSql != null
					&& (overriddenFastParts == null || !overriddenFastParts.contains(type))) {
				SqlToyConfig variant = parsedDialects.computeIfAbsent(convertDialect.concat(suffix),
						d -> SqlConfigParseUtils.parseSqlToyConfig(sourceSql, convertDialect, sqlType));
				// jre8同步适配:switch表达式(JDK14)改if-else链
				if ("fastSql".equals(type)) {
					dialectSql = variant.fastSql;
				} else if ("fastPreSql".equals(type)) {
					dialectSql = variant.fastPreSql;
				} else if ("fastTailSql".equals(type)) {
					dialectSql = variant.fastTailSql;
				} else if ("fastWithSql".equals(type)) {
					dialectSql = variant.fastWithSql;
				} else {
					dialectSql = variant.sql;
				}
			} else {
				dialectSql = ReservedWordsUtil.convertSql(FunctionUtils.getDialectSql(sqlContent, convertDialect),
						convertDbType);
			}
			return dialectSql == null ? null : SqlWithAnalysis.adaptCteMaterialized(dialectSql, convertDbType);
		});
	}

	/**
	 * 获取sqlId或sql内容
	 * 
	 * @return
	 */
	public String getIdOrSql() {
		if (StringUtil.isBlank(this.id)) {
			return this.sql;
		}
		return this.id;
	}

	/** 返回函数及保留字转换使用的方言。 */
	public String resolveSqlDialect(String dialect) {
		if (SqlToyConstants.realDialectFirst && realDialectMatched) {
			DBProfile profile = SqlToyThreadDataHolder.getDBProfile();
			String realDialect = (profile == null) ? null : profile.getRealDialect();
			if (StringUtil.isNotBlank(realDialect) && !realDialect.equalsIgnoreCase(dialect)) {
				return realDialect.toLowerCase(Locale.ROOT);
			}
		}
		return dialect;
	}

	public String getDialect() {
		return dialect;
	}

	public void setDialect(String dialect) {
		this.dialect = dialect;
	}

	public void clearDialectSql() {
		this.dialectSqlMap.clear();
		if (parsedDialects != null) {
			parsedDialects.clear();
		}
	}

	/**
	 * update 2026-9-23 标记本sql经realDialectFirst变体匹配选中(函数替换方言跟随真实方言的前提)
	 */
	public void markRealDialectMatched() {
		this.realDialectMatched = true;
	}

	/**
	 * @return 是否经realDialectFirst变体匹配选中
	 */
	public boolean isRealDialectMatched() {
		return realDialectMatched;
	}

	/**
	 * @return the pageOptimize
	 */
	public PageOptimize getPageOptimize() {
		return pageOptimize;
	}

	/**
	 * @param pageOptimize the pageOptimize to set
	 */
	public void setPageOptimize(PageOptimize pageOptimize) {
		this.pageOptimize = pageOptimize;
	}

	public ShardingStrategyConfig getDataSourceSharding() {
		return dataSourceSharding;
	}

	public void setDataSourceSharding(ShardingStrategyConfig dataSourceSharding) {
		this.dataSourceSharding = dataSourceSharding;
	}

	public List<ShardingStrategyConfig> getTableShardings() {
		return tableShardings;
	}

	public void setTableShardings(List<ShardingStrategyConfig> tableShardings) {
		this.tableShardings = tableShardings;
	}

	public String[] getTableShardingParams() {
		return tableShardingParams;
	}

	public void setTableShardingParams(String[] tableShardingParams) {
		this.tableShardingParams = tableShardingParams;
	}

	public String[] getDbShardingParams() {
		return dbShardingParams;
	}

	public void setDbShardingParams(String[] dbShardingParams) {
		this.dbShardingParams = dbShardingParams;
	}

	/**
	 * @return the ignoreBracket
	 */
	public boolean isIgnoreBracket() {
		return ignoreBracket;
	}

	/**
	 * @param ignoreBracket the ignoreBracket to set
	 */
	public void setIgnoreBracket(boolean ignoreBracket) {
		this.ignoreBracket = ignoreBracket;
	}

	public IgnoreCaseSet getDecryptColumns() {
		return decryptColumns;
	}

	public void setDecryptColumns(IgnoreCaseSet decryptColumns) {
		this.decryptColumns = decryptColumns;
	}

	public boolean isHasIncludeSql() {
		return hasIncludeSql;
	}

	public void setHasIncludeSql(boolean hasIncludeSql) {
		this.hasIncludeSql = hasIncludeSql;
	}

	public LocalDateTime getLastUpdateTime() {
		return lastUpdateTime;
	}

	public void setLastUpdateTime(LocalDateTime lastUpdateTime) {
		this.lastUpdateTime = lastUpdateTime;
	}

	public Integer getQueryTimeout() {
		return queryTimeout;
	}

	public void setQueryTimeout(Integer queryTimeout) {
		this.queryTimeout = queryTimeout;
	}
}
