package org.sagacity.sqltoy.translate;

import java.lang.reflect.Method;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.dialect.DialectFactory;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.plugins.datasource.DataSourceSelector;
import org.sagacity.sqltoy.plugins.json.JsonArray;
import org.sagacity.sqltoy.plugins.json.JsonObject;
import org.sagacity.sqltoy.plugins.json.JsonProviders;
import org.sagacity.sqltoy.plugins.nosql.HttpAuthConfig;
import org.sagacity.sqltoy.plugins.nosql.HttpClientUtils;
import org.sagacity.sqltoy.translate.model.CacheCheckResult;
import org.sagacity.sqltoy.translate.model.CheckerConfigModel;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;
import org.sagacity.sqltoy.utils.BeanUtil;
import org.sagacity.sqltoy.utils.CollectionUtil;
import org.sagacity.sqltoy.utils.DateUtil;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 缓存刷新检测接口定义
 * @author zhongxuchen
 * @version v1.0,Date:2018-03-08
 */
@SuppressWarnings({ "rawtypes", "unchecked" })
public class TranslateFactory {
	/**
	 * 定义全局日志
	 */
	protected final static Logger logger = LoggerFactory.getLogger(TranslateFactory.class);

	/**
	 * 执行检测,返回缓存相关数据最后修改时间,便于比较是否发生变化
	 * 
	 * @param sqlToyContext
	 * @param checkerConfig
	 * @param preCheckTime
	 * @return
	 */
	public static List<CacheCheckResult> doCheck(final SqlToyContext sqlToyContext,
			final CheckerConfigModel checkerConfig, Timestamp preCheckTime) {
		try {
			return doCheckWithFailure(sqlToyContext, checkerConfig, preCheckTime);
		} catch (Exception e) {
			logger.error("error occurred while detecting cache changes, checker type={}, cache={}",
					checkerConfig.getType(), checkerConfig.getCache(), e);
			return null;
		}
	}

	// watcher 需要区分检测失败与成功无变更，失败交由每个检测任务的边界处理。
	static List<CacheCheckResult> doCheckWithFailure(final SqlToyContext sqlToyContext,
			final CheckerConfigModel checkerConfig, Timestamp preCheckTime) throws Exception {
		List result = null;
		// 直接sql查询加载缓存模式
		if ("sql".equals(checkerConfig.getType())) {
			result = doSqlCheck(sqlToyContext, checkerConfig, preCheckTime);
		} // 调用springBean模式
		else if ("service".equals(checkerConfig.getType())) {
			result = doServiceCheck(sqlToyContext, checkerConfig, preCheckTime);
		} // 调用rest请求模式
		else if ("rest".equals(checkerConfig.getType())) {
			result = doRestCheck(sqlToyContext, checkerConfig, preCheckTime);
		}
		// local模式由应用自行管理

		// 增量更新模式
		if (checkerConfig.isIncrement()) {
			return wrapIncrementCheckResult(result, checkerConfig);
		}
		// 清空模式
		return wrapClearCheckResult(result, checkerConfig);
	}

	/**
	 * 执行sql检测
	 * 
	 * @param sqlToyContext
	 * @param checkerConfig
	 * @param preCheckTime
	 * @return
	 * @throws Exception
	 */
	private static List doSqlCheck(final SqlToyContext sqlToyContext, final CheckerConfigModel checkerConfig,
			Timestamp preCheckTime) throws Exception {
		final SqlToyConfig sqlToyConfig = sqlToyContext.getSqlToyConfig(checkerConfig.getSql(), SqlType.search, "",
				null);
		String dataSourceName = checkerConfig.getDataSource();
		if (dataSourceName == null) {
			dataSourceName = sqlToyConfig.getDataSource();
		}
		QueryExecutor query = new QueryExecutor(checkerConfig.getSql(), sqlToyConfig.getParamsName(),
				new Object[] { resolveSqlCheckTime(preCheckTime) });
		DataSourceSelector dataSourceSelector = sqlToyContext.getDataSourceSelector();
		DataSource dataSource = dataSourceSelector.getDataSource(sqlToyContext.getAppContext(), null, dataSourceName,
				null, sqlToyContext.getDefaultDataSource());
		return DialectFactory.getInstance().findByQuery(sqlToyContext, query, sqlToyConfig, null, dataSource).getRows();
	}

	/**
	 * update 2026-12-25 SQL检测时间实参:Timestamp按墙钟容器经convertDateObject转为util.Date,
	 * 避免getTime()后再按util.Date按框架时区换算导致跨时区(default_zone≠JVM时区)双重偏移
	 */
	private static Object resolveSqlCheckTime(final Timestamp preCheckTime) {
		return DateUtil.convertDateObject(preCheckTime);
	}

	/**
	 * 执行基于service调用的检测
	 * 
	 * @param sqlToyContext
	 * @param checkerConfig 缓存更新检测配置
	 * @param preCheckTime  上次检测时间
	 * @return
	 * @throws Exception
	 */
	private static List doServiceCheck(final SqlToyContext sqlToyContext, final CheckerConfigModel checkerConfig,
			Timestamp preCheckTime) throws Exception {
		Object checkTime = resolveServiceCheckTime(sqlToyContext, checkerConfig, preCheckTime);
		return (List) sqlToyContext.getServiceData(checkerConfig.getService(), checkerConfig.getMethod(),
				new Object[] { checkTime });
	}

	/**
	 * 按目标 service 方法形参类型适配检测时间入参。
	 * <p>
	 * 存量实现接收 java.util.Date/Timestamp,直接传 Timestamp;若目标方法声明为
	 * java.time.LocalDateTime/LocalDate(java.time 迁移后的常见写法),反射调用会因
	 * Timestamp 与 java.time 无继承关系抛 argument type mismatch,这里按形参类型转换。
	 * 其它类型或解析失败保持存量 Timestamp 直传,由 getServiceData 统一走原有失败策略。
	 * </p>
	 */
	private static Object resolveServiceCheckTime(final SqlToyContext sqlToyContext,
			final CheckerConfigModel checkerConfig, final Timestamp preCheckTime) {
		if (preCheckTime == null) {
			return null;
		}
		Class<?> paramType = resolveServiceFirstParamType(sqlToyContext, checkerConfig);
		if (LocalDateTime.class.equals(paramType)) {
			return preCheckTime.toLocalDateTime();
		}
		if (LocalDate.class.equals(paramType)) {
			return preCheckTime.toLocalDateTime().toLocalDate();
		}
		return preCheckTime;
	}

	/**
	 * 解析 service 回调方法第一个形参类型(仅解析失败/找不到时返回 null,由调用方保持存量语义)。
	 * <p>
	 * update 2026-12-25 按首个同名同参个数方法取形参类型,与 BeanUtil.invokeMethod 的首个选取口径一致:
	 * 实参经 resolveServiceCheckTime 转换后恰与该方法形参匹配,单一签名服务(绝大多数)正常。
	 * 同名重载属歧义声明,首个签名与实参不符时由 getServiceData 响亮报错(声明即契约,不做运行时重载适配)。
	 * </p>
	 */
	private static Class<?> resolveServiceFirstParamType(final SqlToyContext sqlToyContext,
			final CheckerConfigModel checkerConfig) {
		try {
			AppContext appContext = sqlToyContext.getAppContext();
			String service = checkerConfig.getService();
			if (appContext == null || StringUtil.isBlank(service)) {
				return null;
			}
			Object bean = null;
			if (appContext.containsBean(service)) {
				bean = appContext.getBean(service);
			} else if (service.indexOf(".") > 0) {
				bean = appContext.getBean(BeanUtil.loadClass(service, null));
			}
			if (bean == null) {
				return null;
			}
			for (Method method : bean.getClass().getMethods()) {
				if (method.isBridge() || method.isSynthetic() || method.getParameterCount() != 1
						|| !method.getName().equalsIgnoreCase(checkerConfig.getMethod())) {
					continue;
				}
				return method.getParameterTypes()[0];
			}
			return null;
		} catch (Exception e) {
			return null;
		}
	}

	/**
	 * 执行基于rest请求模式的缓存更新检测
	 * 
	 * @param sqlToyContext
	 * @param checkerConfig 缓存更新检测配置
	 * @param preCheckTime  上次检测时间
	 * @return
	 * @throws Exception
	 */
	private static List doRestCheck(final SqlToyContext sqlToyContext, final CheckerConfigModel checkerConfig,
			Timestamp preCheckTime) throws Exception {
		String[] paramNames = { "lastUpdateTime" };
		String[] paramValues = { DateUtil.formatDate(preCheckTime, "yyyy-MM-dd HH:mm:ss.SSS") };
		String jsonStr = HttpClientUtils.doPost(sqlToyContext, checkerConfig.getUrl(),
				new HttpAuthConfig().authType(checkerConfig.getAuthType()).username(checkerConfig.getUsername())
						.password(checkerConfig.getPassword()).tokenUrl(checkerConfig.getTokenUrl())
						.tokenPath(checkerConfig.getTokenPath()).tokenPrefix(checkerConfig.getTokenPrefix())
						.tokenHeader(checkerConfig.getTokenHeader()).tokenExpire(checkerConfig.getTokenExpire())
						.tokenSecureKey(checkerConfig.getTokenSecureKey())
						.signAlgorithm(checkerConfig.getSignAlgorithm())
						.authorization(checkerConfig.getAuthorization()),
				paramNames, paramValues);
		if (jsonStr == null) {
			return null;
		}
		try {
			List<?> rows = JsonProviders.get().parseArray(jsonStr);
			if (rows == null || rows.isEmpty()) {
				return rows;
			}
			Class<?> itemType = rows.get(0) instanceof List || rows.get(0) instanceof Object[] ? Object[].class
					: CacheCheckResult.class;
			return JsonProviders.get().parseArray(jsonStr, itemType);
		} catch (Exception e) {
			throw new IllegalArgumentException(
					"rest cache update check requires an array of rows or CacheCheckResult objects", e);
		}
	}

	/**
	 * 包装检测结果为统一的对象集合
	 * 
	 * @param result
	 * @param checkerConfig
	 * @return
	 */
	private static List<CacheCheckResult> wrapClearCheckResult(List result, CheckerConfigModel checkerConfig) {
		if (result == null || result.isEmpty()) {
			return null;
		}
		if (result.get(0) instanceof CacheCheckResult) {
			return result;
		}
		List<Object[]> cacheSet = null;
		if (result.get(0) instanceof Object[]) {
			cacheSet = result;
		} else if (result.get(0) instanceof List) {
			cacheSet = CollectionUtil.innerListToArray(result);
		} else if (checkerConfig.getProperties() != null && checkerConfig.getProperties().length > 0) {
			cacheSet = BeanUtil.reflectBeansToInnerAry(result, checkerConfig.getProperties(), null, null);
		}
		if (cacheSet == null) {
			return null;
		}
		List<CacheCheckResult> checkResult = new ArrayList<CacheCheckResult>();
		Object[] row;
		CacheCheckResult item;
		for (int i = 0, n = cacheSet.size(); i < n; i++) {
			row = (Object[]) cacheSet.get(i);
			item = new CacheCheckResult();
			item.setCacheName((String) row[0]);
			if (row.length > 1) {
				item.setCacheType((String) row[1]);
			}
			checkResult.add(item);
		}
		return checkResult;
	}

	/**
	 * 包装检测结果为统一的对象集合
	 * 
	 * @param result
	 * @param checkerConfig
	 * @return
	 */
	private static List<CacheCheckResult> wrapIncrementCheckResult(List result, CheckerConfigModel checkerConfig) {
		if (result == null || result.isEmpty()) {
			return null;
		}
		if (result.get(0) instanceof CacheCheckResult) {
			return result;
		}
		List<Object[]> cacheSet = null;
		if (result.get(0) instanceof List) {
			cacheSet = CollectionUtil.innerListToArray(result);
		} else if (result.get(0) instanceof Object[]) {
			cacheSet = result;
		} else if (checkerConfig.getProperties() != null && checkerConfig.getProperties().length > 0) {
			cacheSet = BeanUtil.reflectBeansToInnerAry(result, checkerConfig.getProperties(), null, null);
		}
		if (cacheSet == null) {
			return null;
		}
		String cacheName = checkerConfig.getCache();
		boolean hasInsideGroup = checkerConfig.isHasInsideGroup();
		List<CacheCheckResult> checkResult = new ArrayList<CacheCheckResult>();
		Object[] row;
		CacheCheckResult item;
		Object[] cacheValue;
		for (int i = 0, n = cacheSet.size(); i < n; i++) {
			row = (Object[]) cacheSet.get(i);
			item = new CacheCheckResult();
			item.setCacheName(cacheName);
			// 缓存内部存在分组(参考数据字典表中的字典分类)
			if (hasInsideGroup) {
				item.setCacheType((String) row[0]);
				cacheValue = new Object[row.length - 1];
				// 跳过第一列缓存类别
				System.arraycopy(row, 1, cacheValue, 0, row.length - 1);
				item.setItem(cacheValue);
			} else {
				item.setItem(row);
			}
			checkResult.add(item);
		}
		return checkResult;
	}

	/**
	 * 重新查询获取缓存数据。
	 * <p>
	 * 拉取异常按 {@link SqlToyContext#getTranslateFetchFailPolicy()} 处理:默认 fail-fast 抛
	 * IllegalArgumentException;warn 记完整堆栈后返回 null(与"成功拉取但数据集为空"的返回值一致,
	 * 本方法不返回空 map)。成功拉取但数据集为空仍仅 warn(与拉取失败区分)。
	 * </p>
	 * 
	 * @param sqlToyContext
	 * @param cacheModel
	 * @param cacheType
	 * @return 缓存数据;拉取失败(warn 策略)或无数据时返回 null
	 */
	public static HashMap<String, Object[]> getCacheData(final SqlToyContext sqlToyContext,
			TranslateConfigModel cacheModel, String cacheType) {
		Object result = null;
		boolean fetchFailed = false;
		try {
			if ("sql".equals(cacheModel.getType())) {
				result = getSqlCacheData(sqlToyContext, cacheModel, cacheType);
			} else if ("service".equals(cacheModel.getType())) {
				result = getServiceCacheData(sqlToyContext, cacheModel, cacheType);
			} else if ("rest".equals(cacheModel.getType())) {
				result = getRestCacheData(sqlToyContext, cacheModel, cacheType);
			}
		} catch (Exception e) {
			fetchFailed = true;
			handleTranslateFetchFailure(sqlToyContext, cacheModel, e);
		}
		HashMap<String, Object[]> cacheData = wrapCacheResult(result, cacheModel);
		// 拉取已失败时上方已记 error;此处仅提示“成功拉取但结果为空”,避免与失败混淆
		if (!fetchFailed && (cacheData == null || cacheData.isEmpty())) {
			logger.warn(
					"cache cacheName={} dataset is empty, please check whether the corresponding configuration and query logic are correct!",
					cacheModel.getCache());
		}
		return cacheData;
	}

	/**
	 * 翻译缓存拉取失败处理:fail-fast 抛异常;warn 记完整堆栈后返回(调用方得到 null)。
	 *
	 * @param sqlToyContext 上下文(读取 fail-policy)
	 * @param cacheModel    缓存配置
	 * @param cause         原始异常
	 */
	private static void handleTranslateFetchFailure(SqlToyContext sqlToyContext, TranslateConfigModel cacheModel,
			Throwable cause) {
		String message = "sqltoy: failed to fetch translate cache [" + cacheModel.getCache() + "], type="
				+ cacheModel.getType()
				+ " (result should be List<List> / List<Object[]> / Map<String,Object[]>)";
		if (sqlToyContext != null && sqlToyContext.isTranslateFetchFailFast()) {
			if (cause instanceof IllegalArgumentException && cause.getMessage() != null
					&& cause.getMessage().startsWith("sqltoy:")) {
				throw (IllegalArgumentException) cause;
			}
			throw new IllegalArgumentException(message, cause);
		}
		logger.error(message, cause);
	}

	/**
	 * 通过sql查询获取缓存数据
	 * 
	 * @param sqlToyContext
	 * @param cacheModel
	 * @param cacheType
	 * @return
	 * @throws Exception
	 */
	private static List getSqlCacheData(final SqlToyContext sqlToyContext, TranslateConfigModel cacheModel,
			String cacheType) throws Exception {
		final SqlToyConfig sqlToyConfig = sqlToyContext.getSqlToyConfig(cacheModel.getSql(), SqlType.search, "", null);
		QueryExecutor queryExecutor = null;
		if (StringUtil.isBlank(cacheType)) {
			queryExecutor = new QueryExecutor(cacheModel.getSql());
		} else {
			queryExecutor = new QueryExecutor(cacheModel.getSql(), sqlToyConfig.getParamsName(),
					new Object[] { cacheType.trim() });
		}
		String dataSourceName = cacheModel.getDataSource();
		if (dataSourceName == null) {
			dataSourceName = sqlToyConfig.getDataSource();
		}
		DataSourceSelector dataSourceSelector = sqlToyContext.getDataSourceSelector();
		DataSource dataSource = dataSourceSelector.getDataSource(sqlToyContext.getAppContext(), null, dataSourceName,
				null, sqlToyContext.getDefaultDataSource());
		QueryResult result = DialectFactory.getInstance().findByQuery(sqlToyContext, queryExecutor, sqlToyConfig, null,
				dataSource);
		cacheModel.setProperties(result.getLabelNames());
		return result.getRows();
	}

	/**
	 * 基于service bean 调用方式获取缓存数据
	 * 
	 * @param sqlToyContext
	 * @param cacheModel
	 * @param cacheType
	 * @return
	 * @throws Exception
	 */
	private static Object getServiceCacheData(final SqlToyContext sqlToyContext, TranslateConfigModel cacheModel,
			String cacheType) throws Exception {
		// getDictCache(String cacheType)返回List<List> 或List<Object[]> 参照sql模式
		return sqlToyContext.getServiceData(cacheModel.getService(), cacheModel.getMethod(),
				StringUtil.isBlank(cacheType) ? new Object[] {} : new Object[] { cacheType.trim() });
	}

	/**
	 * 基于rest http 请求获取缓存数据
	 * 
	 * @param sqlToyContext
	 * @param cacheModel
	 * @param cacheType
	 * @return
	 * @throws Exception
	 */
	private static List<Object[]> getRestCacheData(final SqlToyContext sqlToyContext, TranslateConfigModel cacheModel,
			String cacheType) throws Exception {
		// 冗余一个参数名称
		String[] paramNames = { "cacheType", "type" };
		String[] paramValues = null;
		if (StringUtil.isNotBlank(cacheType)) {
			paramValues = new String[] { cacheType.trim(), cacheType.trim() };
		}
		String jsonStr = HttpClientUtils.doPost(sqlToyContext, cacheModel.getUrl(),
				new HttpAuthConfig().authType(cacheModel.getAuthType()).username(cacheModel.getUsername())
						.password(cacheModel.getPassword()).tokenUrl(cacheModel.getTokenUrl())
						.tokenPath(cacheModel.getTokenPath()).tokenPrefix(cacheModel.getTokenPrefix())
						.tokenHeader(cacheModel.getTokenHeader()).tokenExpire(cacheModel.getTokenExpire())
						.tokenSecureKey(cacheModel.getTokenSecureKey()).signAlgorithm(cacheModel.getSignAlgorithm())
						.authorization(cacheModel.getAuthorization()),
				paramNames, paramValues);
		if (jsonStr == null) {
			return null;
		}
		if (cacheModel.getProperties() == null || cacheModel.getProperties().length == 0) {
			return JsonProviders.get().parseArray(jsonStr, Object[].class);
		}
		JsonArray jsonSet = JsonProviders.get().array(jsonStr);
		if (jsonSet.isEmpty()) {
			return null;
		}
		List<Object[]> result = new ArrayList<Object[]>();
		int size = cacheModel.getProperties().length;
		JsonObject jsonObj;
		Object[] row;
		for (Object obj : jsonSet) {
			jsonObj = JsonObject.of(obj);
			row = new Object[size];
			for (int i = 0; i < size; i++) {
				row[i] = jsonObj.get(cacheModel.getProperties()[i]);
			}
			result.add(row);
		}
		return result;
	}

	/**
	 * 包装结果，转化为统一的格式
	 * 
	 * @param target
	 * @param cacheModel
	 * @return
	 */
	private static HashMap<String, Object[]> wrapCacheResult(Object target, TranslateConfigModel cacheModel) {
		if (target == null) {
			return null;
		}
		if (target instanceof HashMap) {
			HashMap cacheMap = (HashMap) target;
			if (cacheMap.isEmpty()) {
				return null;
			}
			Object firstValue = cacheMap.values().iterator().next();
			if (firstValue != null && firstValue.getClass().isArray()) {
				return (HashMap<String, Object[]>) target;
			}
		}
		LinkedHashMap<String, Object[]> result = new LinkedHashMap<String, Object[]>();
		if (target instanceof HashMap) {
			if (!((HashMap) target).isEmpty()) {
				if (((HashMap) target).values().iterator().next() instanceof List) {
					Iterator<Map.Entry<String, List>> iter = ((HashMap<String, List>) target).entrySet().iterator();
					Map.Entry<String, List> entry;
					Object[] row;
					while (iter.hasNext()) {
						entry = iter.next();
						if (entry.getValue() == null) {
							row = new Object[] { entry.getKey(), null };
						} else {
							row = new Object[entry.getValue().size()];
							entry.getValue().toArray(row);
						}
						result.put(entry.getKey(), row);
					}
				} else {
					Iterator<Map.Entry<String, Object>> iter = ((HashMap<String, Object>) target).entrySet().iterator();
					Map.Entry<String, Object> entry;
					while (iter.hasNext()) {
						entry = iter.next();
						result.put(entry.getKey(), new Object[] { entry.getKey(), entry.getValue() });
					}
				}
			}
		} else if (target instanceof List) {
			List tempList = (List) target;
			if (!tempList.isEmpty()) {
				int cacheIndex = cacheModel.getKeyIndex();
				if (tempList.get(0) instanceof List) {
					List row;
					Object[] rowAry;
					for (int i = 0, n = tempList.size(); i < n; i++) {
						row = (List) tempList.get(i);
						rowAry = new Object[row.size()];
						row.toArray(rowAry);
						// key列(null)脏数据跳过并告警,不再NPE穿透查询链路
						if (rowAry[cacheIndex] == null) {
							logger.warn(
									"cache:{} has null value in key column (column index:{}), the row data is skipped!",
									cacheModel.getCache(), cacheIndex);
							continue;
						}
						result.put(rowAry[cacheIndex].toString(), rowAry);
					}
				} else if (tempList.get(0) instanceof Object[]) {
					Object[] row;
					for (int i = 0, n = tempList.size(); i < n; i++) {
						row = (Object[]) tempList.get(i);
						if (row[cacheIndex] == null) {
							logger.warn(
									"cache:{} has null value in key column (column index:{}), the row data is skipped!",
									cacheModel.getCache(), cacheIndex);
							continue;
						}
						result.put(row[cacheIndex].toString(), row);
					}
				} // 对象数组，利用反射提取属性值
				else if (cacheModel.getProperties() != null && cacheModel.getProperties().length > 1) {
					List<Object[]> dataSet = BeanUtil.reflectBeansToInnerAry(tempList, cacheModel.getProperties(), null,
							null);
					for (Object[] row : dataSet) {
						if (row[cacheIndex] == null) {
							logger.warn(
									"cache:{} has null value in key column (column index:{}), the row data is skipped!",
									cacheModel.getCache(), cacheIndex);
							continue;
						}
						result.put(row[cacheIndex].toString(), row);
					}
				}
			}
		}
		return result;
	}
}
