package org.sagacity.sqltoy.config.model;

import java.io.Serializable;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import org.sagacity.sqltoy.model.SqlInjectionLevel;
import org.sagacity.sqltoy.model.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description sqltoy 查询条件参数值过滤加工配制模型
 * @author zhongxuchen
 * @version v1.0,Date:2013-03-22
 * @modify Date:2019-01-15 增加缓存条件过滤
 */
public class ParamFilterModel implements Serializable {
	private static final long serialVersionUID = 2608369719903008282L;

	private final static Logger logger = LoggerFactory.getLogger(ParamFilterModel.class);

	public ParamFilterModel() {
	}

	/**
	 * 
	 * @param filterType
	 * @param params
	 */
	public ParamFilterModel(String filterType, String[] params) {
		this.filterType = filterType;
		this.params = params;
	}

	/**
	 * 参数名称（exclusive和primary 两个filter使用）
	 */
	private String param;

	/**
	 * 参数名称数组
	 */
	private String[] params;

	/**
	 * 参数值
	 */
	private Object[] values;

	/**
	 * 过滤加工的类型:blank、equals、any、moreThan、moreEquals、lessThan、lessEquals、between、
	 * not-any、to-date、to-number、primary、to-array、replace,exclusive(排斥性参数),cache-arg
	 */
	private String filterType;

	/**
	 * 数据类型
	 */
	private String dataType;

	/**
	 * numberType
	 */
	private String numberType;

	/**
	 * 日期或数字格式
	 */
	private String format;

	/**
	 * replace的表达式
	 */
	private String regex;

	/**
	 * 分割符
	 */
	private String split = ",";

	/**
	 * 是否替换第一个参数
	 */
	private boolean isFirst = false;

	/**
	 * exclusive 排他性参数
	 */
	private String[] updateParams;

	/**
	 * 设置的值(exclusive filter)
	 */
	private String updateValue = null;

	/**
	 * 互斥型filter 对比类型
	 */
	private String compareType = "==";

	/**
	 * 缓存名称
	 */
	private String cacheName;

	/**
	 * 缓存类型
	 */
	private String cacheType;

	/**
	 * cache-arg 中取第几列的值作为key
	 */
	private int cacheKeyIndex = 0;

	/**
	 * 转化成新的笔名
	 */
	private String aliasName;

	/**
	 * 缓存匹配列(默认为第二列)
	 */
	private int[] cacheMappingIndexes = { 1 };

	/**
	 * 互斥型filter 对比的值
	 */
	private String[] compareValues = null;

	/**
	 * 未被缓存转换匹配上赋予的默认值
	 */
	private String cacheNotMatchedValue;

	/**
	 * 排除的参数
	 */
	private Set<String> excludes = new HashSet<String>();

	/**
	 * 增加的时间
	 */
	private String incrementTime = "0";

	/**
	 * 增减时间的单位
	 */
	private TimeUnit timeUnit = TimeUnit.DAYS;

	/**
	 * 最大匹配数量为500
	 */
	private int cacheMappingMax = 500;

	/**
	 * 缓存条件过滤配置
	 */
	private CacheFilterModel[] cacheFilters;

	/**
	 * to-date 的日期类型
	 */
	private String type;

	/**
	 * to-in-arg 是否增加单引号
	 */
	private boolean singleQuote = true;

	/**
	 * to-string 是否需要增加单引号
	 */
	private String addQuote = "none";

	/**
	 * 反向缓存翻译，是否优先判断相等
	 */
	private boolean priorMatchEqual = false;

	/**
	 * 缓存未匹配到key，返回检索词自身
	 */
	private boolean cacheNotMatchedReturnSelf = true;

	/**
	 * cache-arg 处理失败策略:fail-fast(默认,抛异常) / tighten(置为单 null 元素哨兵,in 渲染
	 * in (null) 恒 0 行,收紧查询范围)。
	 * 不覆盖“未匹配到key”的正常路径(仍走 unmatched-return-self /
	 * cache-not-matched-value)。
	 */
	private String cacheFailPolicy = CACHE_FAIL_POLICY_FAIL_FAST;

	/** cache-arg 失败时抛异常,避免条件未过滤扩大查询范围 */
	public static final String CACHE_FAIL_POLICY_FAIL_FAST = "fail-fast";

	/** cache-arg 失败时将匹配结果置为单 null 元素哨兵(非空数组,保留 #[...] 条件),收紧查询条件 */
	public static final String CACHE_FAIL_POLICY_TIGHTEN = "tighten";

	/**
	 * sql注入验证等级
	 */
	private SqlInjectionLevel sqlInjectionLevel;

	/**
	 * 针对remove-null 提供是否删除空白选项
	 */
	private boolean removeBlank = true;

	/**
	 * 是否数组
	 */
	private Boolean isArray = false;

	/**
	 * 补充字符
	 */
	private String appendStr;

	/**
	 * update 2026-11-13 新&lt;like&gt;元素的补%方向:both/left/right
	 */
	private String likeMode = "both";

	/**
	 * update 2026-11-13 新&lt;like&gt;元素的转义模式:raw(单遍)/legacy(旧幂等)
	 */
	private String likeEscapeMode = "raw";

	/**
	 * update 2026-11-13 新&lt;like&gt;元素是否将%作为字面量转义
	 */
	private boolean likeEscapePercent = true;

	public String getFilterType() {
		return filterType;
	}

	public void setFilterType(String filterType) {
		this.filterType = filterType;
	}

	public Object[] getValues() {
		return values;
	}

	public void setValues(Object[] values) {
		this.values = values;
	}

	/**
	 * @return the params
	 */
	public String[] getParams() {
		return params;
	}

	/**
	 * @param params the params to set
	 */
	public void setParams(String[] params) {
		this.params = params;
	}

	/**
	 * @return the numberType
	 */
	public String getNumberType() {
		return numberType;
	}

	/**
	 * @param numberType the numberType to set
	 */
	public void setNumberType(String numberType) {
		this.numberType = numberType;
	}

	/**
	 * @return the excludes
	 */
	public Set<String> getExcludes() {
		return excludes;
	}

	/**
	 * @param excludeParam the excludesMap to set
	 */
	public void addExclude(String excludeParam) {
		this.excludes.add(excludeParam.toLowerCase(Locale.ROOT));
	}

	/**
	 * @return the incrementTime
	 */
	public String getIncrementTime() {
		return incrementTime;
	}

	/**
	 * @param incrementTime the incrementTime to set
	 */
	public void setIncrementTime(String incrementTime) {
		this.incrementTime = incrementTime;
	}

	/**
	 * @return the timeUnit
	 */
	public TimeUnit getTimeUnit() {
		return this.timeUnit;
	}

	/**
	 * @param timeUnit the incrementUnit to set
	 */
	public void setTimeUnit(TimeUnit timeUnit) {
		this.timeUnit = timeUnit;
	}

	/**
	 * @return the dataType
	 */
	public String getDataType() {
		return dataType;
	}

	/**
	 * @param dataType the dataType to set
	 */
	public void setDataType(String dataType) {
		this.dataType = dataType;
	}

	/**
	 * @return the format
	 */
	public String getFormat() {
		return format;
	}

	/**
	 * @param format the format to set
	 */
	public void setFormat(String format) {
		this.format = format;
	}

	/**
	 * @return the split
	 */
	public String getSplit() {
		return split;
	}

	/**
	 * @param split the split to set
	 */
	public void setSplit(String split) {
		this.split = split;
	}

	/**
	 * @return the regex
	 */
	public String getRegex() {
		return regex;
	}

	/**
	 * @param regex the regex to set
	 */
	public void setRegex(String regex) {
		this.regex = regex;
	}

	/**
	 * @return the isFirst
	 */
	public boolean isFirst() {
		return isFirst;
	}

	/**
	 * @param isFirst the isFirst to set
	 */
	public void setFirst(boolean isFirst) {
		this.isFirst = isFirst;
	}

	/**
	 * @return the param
	 */
	public String getParam() {
		return param;
	}

	/**
	 * @param param the param to set
	 */
	public void setParam(String param) {
		this.param = param;
	}

	/**
	 * @return the updateParams
	 */
	public String[] getUpdateParams() {
		return updateParams;
	}

	/**
	 * @param updateParams the updateParams to set
	 */
	public void setUpdateParams(String[] updateParams) {
		this.updateParams = updateParams;
	}

	/**
	 * @return the updateValue
	 */
	public String getUpdateValue() {
		return updateValue;
	}

	/**
	 * @param updateValue the updateValue to set
	 */
	public void setUpdateValue(String updateValue) {
		this.updateValue = updateValue;
	}

	/**
	 * @return the compareType
	 */
	public String getCompareType() {
		return compareType;
	}

	/**
	 * @param compareType the compareType to set
	 */
	public void setCompareType(String compareType) {
		this.compareType = compareType;
	}

	/**
	 * @return the compareValues
	 */
	public String[] getCompareValues() {
		return compareValues;
	}

	/**
	 * @param compareValues the compareValues to set
	 */
	public void setCompareValues(String[] compareValues) {
		this.compareValues = compareValues;
	}

	/**
	 * @return the cacheName
	 */
	public String getCacheName() {
		return cacheName;
	}

	/**
	 * @param cacheName the cacheName to set
	 */
	public void setCacheName(String cacheName) {
		this.cacheName = cacheName;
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
	 * @return the aliasName
	 */
	public String getAliasName() {
		return aliasName;
	}

	/**
	 * @param aliasName the aliasName to set
	 */
	public void setAliasName(String aliasName) {
		this.aliasName = aliasName;
	}

	/**
	 * @return the cacheMappingIndexes
	 */
	public int[] getCacheMappingIndexes() {
		return cacheMappingIndexes;
	}

	/**
	 * @param cacheMappingIndexes the cacheMappingIndexes to set
	 */
	public void setCacheMappingIndexes(int[] cacheMappingIndexes) {
		this.cacheMappingIndexes = cacheMappingIndexes;
	}

	/**
	 * @return the cacheMappingMax
	 */
	public int getCacheMappingMax() {
		return cacheMappingMax;
	}

	/**
	 * 设置最大匹配量;<=0 属误配,保持原有上限不覆盖(0 在匹配器里等价于"一个 key 都不匹配",
	 * 旧实现因先处理首行而返回 1 个,语义不一致)。与 CacheMatchFilter#matchSize 的"<=0 忽略"一致。
	 *
	 * @param cacheMappingMax the cacheMappingMax to set
	 */
	public void setCacheMappingMax(int cacheMappingMax) {
		if (cacheMappingMax > 0) {
			this.cacheMappingMax = cacheMappingMax;
		}
	}

	/**
	 * @return the cacheFilters
	 */
	public CacheFilterModel[] getCacheFilters() {
		return cacheFilters;
	}

	/**
	 * @param cacheFilters the cacheFilters to set
	 */
	public void setCacheFilters(CacheFilterModel[] cacheFilters) {
		this.cacheFilters = cacheFilters;
	}

	/**
	 * @return the singleQuote
	 */
	public boolean isSingleQuote() {
		return singleQuote;
	}

	/**
	 * @param singleQuote the singleQuote to set
	 */
	public void setSingleQuote(boolean singleQuote) {
		this.singleQuote = singleQuote;
	}

	/**
	 * @return the cacheNotMatchedValue
	 */
	public String getCacheNotMatchedValue() {
		return cacheNotMatchedValue;
	}

	/**
	 * @param cacheNotMatchedValue the cacheNotMatchedValue to set
	 */
	public void setCacheNotMatchedValue(String cacheNotMatchedValue) {
		this.cacheNotMatchedValue = cacheNotMatchedValue;
	}

	/**
	 * @return the type
	 */
	public String getType() {
		return type;
	}

	/**
	 * @param type the type to set
	 */
	public void setType(String type) {
		this.type = type;
	}

	/**
	 * @return the cacheKeyIndex
	 */
	public int getCacheKeyIndex() {
		return cacheKeyIndex;
	}

	/**
	 * @param cacheKeyIndex the cacheKeyIndex to set
	 */
	public void setCacheKeyIndex(int cacheKeyIndex) {
		this.cacheKeyIndex = cacheKeyIndex;
	}

	public boolean isPriorMatchEqual() {
		return priorMatchEqual;
	}

	public void setPriorMatchEqual(boolean priorMatchEqual) {
		this.priorMatchEqual = priorMatchEqual;
	}

	public boolean isCacheNotMatchedReturnSelf() {
		return cacheNotMatchedReturnSelf;
	}

	public void setCacheNotMatchedReturnSelf(boolean cacheNotMatchedReturnSelf) {
		this.cacheNotMatchedReturnSelf = cacheNotMatchedReturnSelf;
	}

	public String getCacheFailPolicy() {
		return cacheFailPolicy;
	}

	/**
	 * 设置 cache-arg 失败策略。合法值:fail-fast / tighten(及同义 failfast、throw /
	 * safe、empty);空白回落 fail-fast,无法识别的值回落 fail-fast 并告警(避免拼写错误静默变成 fail-fast)。
	 *
	 * @param cacheFailPolicy 失败策略
	 */
	public void setCacheFailPolicy(String cacheFailPolicy) {
		String parsed = parseCacheFailPolicy(cacheFailPolicy);
		if (parsed == null) {
			logger.warn(
					"sqltoy: unrecognized cache-arg fail-policy [{}], fallback to fail-fast; expected fail-fast|tighten (synonyms: failfast/throw, safe/empty)",
					cacheFailPolicy);
			parsed = CACHE_FAIL_POLICY_FAIL_FAST;
		}
		this.cacheFailPolicy = parsed;
	}

	/**
	 * 归一化 cache-arg 失败策略;非法或空白回落 fail-fast。
	 *
	 * @param policy 原始配置
	 * @return fail-fast 或 tighten
	 */
	public static String normalizeCacheFailPolicy(String policy) {
		String parsed = parseCacheFailPolicy(policy);
		return (parsed == null) ? CACHE_FAIL_POLICY_FAIL_FAST : parsed;
	}

	/**
	 * 解析 cache-arg 失败策略。
	 *
	 * @param policy 原始配置
	 * @return fail-fast / tighten;空白按默认 fail-fast;无法识别返回 null(由调用方决定告警/回落)
	 */
	private static String parseCacheFailPolicy(String policy) {
		if (policy == null || policy.trim().isEmpty()) {
			return CACHE_FAIL_POLICY_FAIL_FAST;
		}
		String normalized = policy.trim().toLowerCase(Locale.ROOT);
		if (CACHE_FAIL_POLICY_TIGHTEN.equals(normalized) || "safe".equals(normalized)
				|| "empty".equals(normalized)) {
			return CACHE_FAIL_POLICY_TIGHTEN;
		}
		if (CACHE_FAIL_POLICY_FAIL_FAST.equals(normalized) || "failfast".equals(normalized)
				|| "throw".equals(normalized)) {
			return CACHE_FAIL_POLICY_FAIL_FAST;
		}
		return null;
	}

	public String getAddQuote() {
		return addQuote;
	}

	public void setAddQuote(String addQuote) {
		this.addQuote = addQuote;
	}

	public Boolean getIsArray() {
		return isArray;
	}

	public void setIsArray(Boolean isArray) {
		this.isArray = isArray;
	}

	public SqlInjectionLevel getSqlInjectionLevel() {
		return sqlInjectionLevel;
	}

	public void setSqlInjectionLevel(SqlInjectionLevel sqlInjectionLevel) {
		this.sqlInjectionLevel = sqlInjectionLevel;
	}

	public boolean isRemoveBlank() {
		return removeBlank;
	}

	public void setRemoveBlank(boolean removeBlank) {
		this.removeBlank = removeBlank;
	}

	public String getAppendStr() {
		return appendStr;
	}

	public void setAppendStr(String appendStr) {
		this.appendStr = appendStr;
	}

	public String getLikeMode() {
		return likeMode;
	}

	public void setLikeMode(String likeMode) {
		this.likeMode = likeMode;
	}

	public String getLikeEscapeMode() {
		return likeEscapeMode;
	}

	public void setLikeEscapeMode(String likeEscapeMode) {
		this.likeEscapeMode = likeEscapeMode;
	}

	public boolean isLikeEscapePercent() {
		return likeEscapePercent;
	}

	public void setLikeEscapePercent(boolean likeEscapePercent) {
		this.likeEscapePercent = likeEscapePercent;
	}

}
