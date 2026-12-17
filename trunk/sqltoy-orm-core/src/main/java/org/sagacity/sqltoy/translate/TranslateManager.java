package org.sagacity.sqltoy.translate;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.sagacity.sqltoy.SqlExecuteStat;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.SqlToyThreadDataHolder;
import org.sagacity.sqltoy.config.model.FieldTranslate;
import org.sagacity.sqltoy.config.model.SqlExecuteTrace;
import org.sagacity.sqltoy.config.model.Translate;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.model.inner.TranslateExtend;
import org.sagacity.sqltoy.translate.cache.DynamicFecthCacheManager;
import org.sagacity.sqltoy.translate.cache.TranslateCacheManager;
import org.sagacity.sqltoy.translate.cache.impl.TranslateEhcacheManager;
import org.sagacity.sqltoy.translate.model.CheckerConfigModel;
import org.sagacity.sqltoy.translate.model.DefaultConfig;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description sqltoy 缓存翻译器(通过缓存存储常用数据,如:数据字典、机构、员工等,从而在数据库查询时可以避免关联查询)
 * @author zhongxuchen
 * @version v1.0,Date:2013-04-08
 * @modify Date:2018-01-05 增强缓存更新检测机制
 * @modify Date:2022-06-11 支持多个缓存翻译定义文件
 * @modify Date:2025-06-05 获取缓存cacheType支持动态传递当前用户的租户Id
 */
public class TranslateManager {
	/**
	 * 定义全局日志
	 */
	protected final static Logger logger = LoggerFactory.getLogger(TranslateManager.class);

	/**
	 * 翻译缓存管理器，默认提供基于ehcache的实现，用户可以另行定义
	 */
	private TranslateCacheManager translateCacheManager;

	/**
	 * 字符集
	 */
	private String charset = "UTF-8";

	/**
	 * update 2021-11-15 翻译配置解析后的模型(HashMap转为IgnoreKeyCaseMap)
	 */
	private IgnoreKeyCaseMap<String, TranslateConfigModel> translateMap = new IgnoreKeyCaseMap<String, TranslateConfigModel>();

	/**
	 * 更新检测器
	 */
	private CopyOnWriteArrayList<CheckerConfigModel> updateCheckers = new CopyOnWriteArrayList<CheckerConfigModel>();

	/**
	 * 是否初始化过
	 */
	private boolean initialized = false;

	/**
	 * 翻译器配置文件,默认配置文件放于classpath下面，名称为sqltoy-translate.xml
	 */
	private String translateConfig = null;

	/**
	 * 默认配置支持单个文件和具体路径下的多个文件
	 */
	public final static String defaultTranslateConfig = "classpath:sqltoy-translate.xml;classpath:translates";

	/**
	 * 缓存更新检测程序(后台线程)
	 */
	private CacheUpdateWatcher cacheUpdateWatcher;

	private SqlToyContext sqlToyContext;

	/**
	 * cache-arg / cacheMatchKeys 等值倒排索引注册表(与缓存写路径同生命周期失效)
	 */
	private final CacheMatchIndexRegistry matchIndexRegistry = new CacheMatchIndexRegistry();

	/**
	 * @param translateConfig the translateConfig to set
	 */
	public void setTranslateConfig(String translateConfig) {
		this.translateConfig = translateConfig;
	}

	/**
	 * 获取或创建与当前缓存 map 绑定的等值倒排索引。
	 */
	public CacheMatchIndex getOrCreateMatchIndex(String cacheName, String cacheType,
			HashMap<String, Object[]> cacheDataMap) {
		String realCacheType = cacheType;
		if (sqlToyContext != null) {
			realCacheType = TranslateUtils.getRealCacheType(sqlToyContext, cacheType);
		}
		return matchIndexRegistry.getOrCreate(cacheName, realCacheType, cacheDataMap);
	}

	/**
	 * 缓存写/清后丢弃倒排;{@code cacheType == null} 清除该 cache 下全部 type。
	 */
	public void invalidateMatchIndex(String cacheName, String cacheType) {
		if (cacheType == null) {
			matchIndexRegistry.invalidateAll(cacheName);
			return;
		}
		String realCacheType = cacheType;
		if (sqlToyContext != null) {
			realCacheType = TranslateUtils.getRealCacheType(sqlToyContext, cacheType);
		}
		matchIndexRegistry.invalidate(cacheName, realCacheType);
	}

	/**
	 * 初始化缓存管理器
	 * 
	 * @param sqlToyContext
	 * @param cacheManager           自定义的缓存管理器(一般为null)
	 * @param delayCheckCacheSeconds 延时多久进行更新检测
	 * @throws Exception
	 */
	public synchronized void initialize(SqlToyContext sqlToyContext, TranslateCacheManager cacheManager,
			int delayCheckCacheSeconds) throws Exception {
		// 防止被多次调用
		if (initialized) {
			return;
		}
		try {
			this.sqlToyContext = sqlToyContext;
			initialized = true;
			String realTranslateConfig = (translateConfig == null) ? defaultTranslateConfig : translateConfig;
			logger.info("start loading the sqltoy translate cache config file: {}", realTranslateConfig);
			// 加载和解析缓存翻译的配置
			DefaultConfig defaultConfig = TranslateConfigParse.parseTranslateConfig(sqlToyContext, translateMap,
					updateCheckers, realTranslateConfig, (translateConfig == null), charset);
			// 配置了缓存翻译
			if (defaultConfig.isUseCache()) {
				// 可以自定义缓存管理器,默认为ehcache实现
				if (cacheManager == null) {
					translateCacheManager = new TranslateEhcacheManager();
				} else {
					translateCacheManager = cacheManager;
				}
				// 设置默认存储路径
				if (!StringUtil.isBlank(defaultConfig.getDiskStorePath())
						&& translateCacheManager instanceof TranslateEhcacheManager) {
					((TranslateEhcacheManager) translateCacheManager)
							.setDiskStorePath(defaultConfig.getDiskStorePath());
				}
				// 设置装入具体缓存配置
				translateCacheManager.setTranslateMap(translateMap);
				boolean initSuccess = translateCacheManager.init();
				// 每隔1秒执行一次检查(检查各个任务时间间隔是否到达设定的区间,并不意味着一秒执行数据库或调用接口) 正常情况下,
				// 这种检查都是高效率的空转不影响性能
				if (initSuccess) {
					cacheUpdateWatcher = new CacheUpdateWatcher(sqlToyContext, translateCacheManager, translateMap,
							updateCheckers, delayCheckCacheSeconds, defaultConfig.getDeviationSeconds());
					cacheUpdateWatcher.start();
					logger.debug(
							"a total of:{} cache configs of sqltoy translate are loaded, and:{} cache update checkers are started!",
							translateMap.size(), updateCheckers.size());
				} else {
					logger.debug(
							"a total of:{} cache configs of sqltoy translate are loaded, you have not configured the cache update check mechanism or have no cache, cache update check will not be performed!",
							translateMap.size());
				}
			} else {
				logger.warn(
						"translateConfig={} actual definition file is not found, please define it correctly [ending with .trans.xml|-translate.xml|-translates.xml], ignore this message if cache translate is not used!",
						realTranslateConfig);
			}
		} catch (Exception e) {
			logger.error("exception occurred while loading the sqltoy translate cache!{}", e.getMessage(), e);
			throw e;
		}
	}

	/**
	 * 根据sqltoy sql.xml中的翻译设置获取对应的缓存(多个translate对应的多个缓存结果)
	 * 
	 * @param translates
	 * @return
	 */
	public HashMap<String, FieldTranslateCacheHolder> getTranslates(HashMap<String, FieldTranslate> translates) {
		// 获得当前线程中的sql执行日志，后续缓存获取会覆盖掉日志
		SqlExecuteTrace sqlTrace = SqlExecuteStat.get();
		HashMap<String, FieldTranslateCacheHolder> result = new HashMap<String, FieldTranslateCacheHolder>();
		HashMap<String, Object[]> cache;
		TranslateConfigModel cacheModel;
		TranslateExtend extend;
		int cacheEltLength;
		FieldTranslate fieldTranslate;
		// 需要翻译的列名称
		String colName;
		int translateSize;
		Translate translate;
		HashMap<String, FieldTranslate> realTranslates = wrapI18nIndex(translates);
		DynamicFecthCacheManager dynamicFecthCacheManager = sqlToyContext.getDynamicFecthCacheManager();
		boolean hasDynamicFetchImpl = sqlToyContext.getDynamicCacheFetch() != null;
		String realCacheType;
		for (Map.Entry<String, FieldTranslate> entry : realTranslates.entrySet()) {
			fieldTranslate = entry.getValue();
			colName = entry.getKey();
			FieldTranslateCacheHolder fieldTranslateHandler = new FieldTranslateCacheHolder();
			fieldTranslateHandler.setTranslateManager(this);
			translateSize = fieldTranslate.translates.length;
			fieldTranslateHandler.setTranslates(fieldTranslate.translates);
			fieldTranslateHandler.setKeyField(fieldTranslate.keyField);
			HashMap<String, Object[]>[] cacheAry = new HashMap[translateSize];
			for (int i = 0; i < translateSize; i++) {
				translate = fieldTranslate.translates[i];
				extend = translate.getExtend();
				if (translateMap.containsKey(extend.cache)) {
					cacheModel = translateMap.get(extend.cache);
					// 是否动态缓存(预留)
					extend.dynamicCache = (cacheModel.isDynamicCache() && hasDynamicFetchImpl);
					extend.cacheSid = cacheModel.getSid();
					extend.cacheProperties = cacheModel.getProperties();
					realCacheType = TranslateUtils.getRealCacheType(sqlToyContext, extend.cacheType);
					// 动态缓存，采用动态缓存管理器获取缓存数据
					if (cacheModel.isDynamicCache()) {
						cache = dynamicFecthCacheManager.getDynamicCache(cacheModel, realCacheType);
					} else {
						cache = getCacheData(cacheModel, realCacheType);
					}
					if (cache != null) {
						// update 2022-1-4 增加缓存使用时cache-index 合法性校验
						synchronized (cache) {
							cacheEltLength = cache.isEmpty() ? -1 : cache.values().iterator().next().length;
						}
						if (cacheEltLength >= 0) {
							if (extend.index >= cacheEltLength) {
								throw new IllegalArgumentException("cache value array index out of bounds:cacheName:"
										+ extend.cache + ", column:" + extend.column + ",cache-indexs:(" + extend.index
										+ ">=" + cacheEltLength
										+ ")[cache data array length], please check the cache-indexs value to keep it consistent with the cache data columns!");
							}
						}
						cacheAry[i] = cache;
					} else {
						cacheAry[i] = new HashMap<String, Object[]>();
						logger.warn(
								"sqltoy translate:cacheName={},cache-type={},column={} is invalid, failed to get the corresponding cache data!",
								cacheModel.getCache(), realCacheType, extend.column);
					}
				} else {
					cacheAry[i] = new HashMap<String, Object[]>();
					logger.error("cacheName:{} is not configured, please check the cache config file!", extend.cache);
				}
			}
			fieldTranslateHandler.setCacheArray(cacheAry);
			result.put(colName, fieldTranslateHandler);
		}
		// 将调用获取缓存之前的日志放回线程中
		if (sqlTrace != null) {
			SqlExecuteStat.set(sqlTrace);
		}
		return result;
	}

	/**
	 * 根据是否存在国际化，重新组织缓存对应实际翻译名称列
	 * 
	 * @param translateManager
	 * @param translateConfig
	 * @return
	 */
	private HashMap<String, FieldTranslate> wrapI18nIndex(HashMap<String, FieldTranslate> translateConfig) {
		// 获取当前线程中存放的locale，如:US、CN 等
		String locale = SqlToyThreadDataHolder.getLanguage();
		if (locale == null) {
			return translateConfig;
		}
		HashMap<String, FieldTranslate> result = new HashMap<String, FieldTranslate>();
		// 存在国际化配置
		String colName;
		TranslateExtend transExt;
		TranslateConfigModel translateConfigModel;
		Integer realIndex;
		FieldTranslate fieldTranslate;
		for (Map.Entry<String, FieldTranslate> entry : translateConfig.entrySet()) {
			colName = entry.getKey();
			fieldTranslate = entry.getValue();
			if (hasI18n(fieldTranslate)) {
				FieldTranslate newFieldTranslate = new FieldTranslate();
				Translate[] translatesAry = new Translate[fieldTranslate.translates.length];
				int i = 0;
				for (Translate translate : fieldTranslate.translates) {
					translatesAry[i] = translate;
					transExt = translate.getExtend();
					translateConfigModel = getCacheConfig(transExt.cache);
					if (translateConfigModel.hasI18n(transExt.index)) {
						// zh:1,us:2 获取方言对应的列
						realIndex = translateConfigModel.getI18nIndex(locale);
						// 存在方言列，且跟当前默认配置列不同，重新clone复制一份
						if (realIndex != null && realIndex.intValue() != transExt.index) {
							Translate cloneTrans = translate.clone();
							cloneTrans.setIndex(realIndex);
							translatesAry[i] = cloneTrans;
						}
					}
					i++;
				}
				newFieldTranslate.colName = colName;
				newFieldTranslate.keyField = fieldTranslate.keyField;
				newFieldTranslate.translates = translatesAry;
				result.put(colName, newFieldTranslate);
			} else {
				result.put(colName, fieldTranslate);
			}
		}
		return result;
	}

	private boolean hasI18n(FieldTranslate fieldTranslate) {
		TranslateExtend transExt;
		for (Translate translate : fieldTranslate.translates) {
			transExt = translate.getExtend();
			if (getCacheConfig(transExt.cache).hasI18n(transExt.index)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * 根据sqltoy sql.xml中的翻译设置获取对应的缓存
	 * 
	 * @param cacheModel
	 * @param cacheType  一般为null,不为空时一般用于数据字典等同于dictType
	 * @return
	 */
	private HashMap<String, Object[]> getCacheData(TranslateConfigModel cacheModel, String cacheType) {
		String realCacheType = TranslateUtils.getRealCacheType(sqlToyContext, cacheType);
		// 从缓存中提取数据
		HashMap<String, Object[]> result = translateCacheManager.getCache(cacheModel.getCache(), realCacheType);
		// 数据为空则执行调用逻辑提取数据放入缓存，否则直接返回
		if (result == null || result.isEmpty()) {
			result = TranslateFactory.getCacheData(sqlToyContext, cacheModel, realCacheType);
			// 放入缓存
			if (result != null && !result.isEmpty()) {
				translateCacheManager.put(cacheModel, cacheModel.getCache(), realCacheType, result);
			}
		}
		return result;
	}

	/**
	 * 提供对外的只读访问(如页面下拉框、checkbox、suggest 组件等取数)。
	 * <p>
	 * <b>返回的是缓存 live map,严禁调用方原地修改(put/remove/clear/改值)</b>:原地修改不会触发
	 * cache-arg 倒排索引({@link CacheMatchIndex})失效,会导致索引永久陈旧、等值匹配漏配,
	 * 残留参数经 like 兜底甚至放宽查询范围(数据权限风险)。
	 * 更新缓存请改用 {@link #putCacheData(String, String, HashMap)}(静态缓存整体替换,动态缓存按key合并,
	 * 均同步失效索引),或 {@link #clear(String, String)} 后重新拉取。
	 * </p>
	 * 
	 * @param cacheName
	 * @param cacheType (一般为null,不为空时一般用于数据字典等同于dictType)
	 * @return 缓存数据 live map,仅供只读使用,不得原地修改
	 */
	public HashMap<String, Object[]> getCacheData(String cacheName, String cacheType) {
		TranslateConfigModel cacheModel = translateMap.get(cacheName);
		if (cacheModel == null) {
			logger.error("cacheName:{} is not configured, please check the cache config file!", cacheName);
			return null;
		}
		if (cacheModel.isDynamicCache()) {
			return sqlToyContext.getDynamicFecthCacheManager().getDynamicCache(cacheModel,
					TranslateUtils.getRealCacheType(sqlToyContext, cacheType));
		}
		// 获得当前线程中的sql执行日志，后续缓存获取会覆盖掉日志
		SqlExecuteTrace sqlTrace = SqlExecuteStat.get();
		HashMap<String, Object[]> result = getCacheData(cacheModel, cacheType);
		// 将调用获取缓存之前的日志放回线程中
		if (sqlTrace != null) {
			SqlExecuteStat.set(sqlTrace);
		}
		return result;
	}

	/**
	 * 更新单个缓存数据并同步失效 cache-arg 倒排索引。
	 * <p>
	 * 静态缓存({@code dynamicCache=false})按整份 cacheValue 替换原有数据;动态缓存
	 * ({@code dynamicCache=true})按 key 执行 {@code putAll} 增量合并,未出现在 cacheValue 中的旧 key
	 * 会保留。需要清空动态缓存请使用 {@link #clear(String, String)}。
	 * </p>
	 * 
	 * @param cacheName
	 * @param cacheType  (默认为null，针对诸如数据字典类型的，对应字典类型)
	 * @param cacheValue
	 */
	public void putCacheData(String cacheName, String cacheType, HashMap<String, Object[]> cacheValue) {
		if (translateCacheManager != null) {
			TranslateConfigModel cacheModel = translateMap.get(cacheName);
			if (cacheModel == null) {
				logger.error("cacheName:{} is not configured, please check the cache config file!", cacheName);
				return;
			}
			String realCacheType = TranslateUtils.getRealCacheType(sqlToyContext, cacheType);
			if (cacheModel.isDynamicCache()) {
				sqlToyContext.getDynamicFecthCacheManager().getDynamicCache(cacheModel, realCacheType)
						.putAll(cacheValue);
			} else {
				translateCacheManager.put(cacheModel, cacheModel.getCache(), realCacheType, cacheValue);
			}
			invalidateMatchIndex(cacheName, realCacheType);
		} else {
			logger.error(
					"cache translate is not enabled because the cache translate config file is not defined (defining concrete caches is optional), can not put cache data!");
		}
	}

	/**
	 * 清空缓存
	 * 
	 * @param cacheName
	 * @param cacheType (默认为null，针对诸如数据字典类型的，对应字典类型)
	 */
	public void clear(String cacheName, String cacheType) {
		if (translateCacheManager != null) {
			TranslateConfigModel cacheModel = translateMap.get(cacheName);
			if (cacheModel != null) {
				String realCacheType = TranslateUtils.getRealCacheType(sqlToyContext, cacheType);
				if (cacheModel.isDynamicCache()) {
					// 动态缓存与静态缓存同口径:cacheType 为 null 时清理该 cache 下全部类型,
					// 否则 grouped 动态缓存只清掉 null 类型,其余分组数据残留。
					sqlToyContext.getDynamicFecthCacheManager().clear(cacheModel.getCache(), realCacheType);
				} else {
					translateCacheManager.clear(cacheModel.getCache(), realCacheType);
				}
				// cacheType 入参为 null 时底层常清整包,索引按 cacheName 全量丢弃
				invalidateMatchIndex(cacheName, cacheType == null ? null : realCacheType);
			}
		}
	}

	/**
	 * 判断cache是否存在
	 * 
	 * @param cacheName
	 * @return
	 */
	public boolean existCache(String cacheName) {
		return translateMap.containsKey(cacheName);
	}

	public TranslateConfigModel getCacheConfig(String cacheName) {
		return translateMap.get(cacheName);
	}

	/**
	 * 动态增加缓存配置(只允许增加和覆盖,不允许删除)
	 * 
	 * @param translateConfigModel
	 */
	public void putCache(TranslateConfigModel translateConfigModel) {
		if (translateConfigModel == null) {
			return;
		}
		if (translateCacheManager == null) {
			logger.error(
					"cache translate is not enabled because the cache translate config file is not defined (defining concrete caches is optional), can not dynamically add cache!");
		} else {
			translateMap.put(translateConfigModel.getCache(), translateConfigModel);
		}
	}

	/**
	 * 移除某个缓存翻译配置
	 * 
	 * @param cacheName
	 */
	public void removeCache(String cacheName) {
		TranslateConfigModel cacheModel = translateMap.get(cacheName);
		if (cacheModel == null) {
			logger.error("cacheName:{} is not configured, please check the cache config file!", cacheName);
			return;
		}
		translateMap.remove(cacheName);
		if (cacheModel.isDynamicCache()) {
			if (sqlToyContext != null && sqlToyContext.getDynamicFecthCacheManager() != null) {
				sqlToyContext.getDynamicFecthCacheManager().clear(cacheModel.getCache(), null);
			}
		} else if (translateCacheManager != null) {
			// 清除缓存数据
			translateCacheManager.clear(cacheModel.getCache(), null);
		}
		invalidateMatchIndex(cacheName, null);
		// 移除对应缓存更新检测
		CheckerConfigModel checker;
		for (int i = 0; i < updateCheckers.size(); i++) {
			checker = updateCheckers.get(i);
			if (checker.getCache() != null && checker.getCache().equalsIgnoreCase(cacheName)) {
				updateCheckers.remove(i);
				break;
			}
		}
	}

	/**
	 * 移除某个缓存更新检测器
	 * 
	 * @param checkerConfigModel
	 */
	public void removeCacheUpdater(CheckerConfigModel checkerConfigModel) {
		if (checkerConfigModel == null) {
			return;
		}
		if (StringUtil.isNotBlank(checkerConfigModel.getCache())) {
			if (!translateMap.containsKey(checkerConfigModel.getCache())) {
				logger.error("cacheName:{} does not exist, no need to remove, please check the cache config file!",
						checkerConfigModel.getCache());
				return;
			}
		}
		CheckerConfigModel checker;
		for (int i = 0; i < updateCheckers.size(); i++) {
			checker = updateCheckers.get(i);
			if (checker.getId().equalsIgnoreCase(checkerConfigModel.getId())) {
				updateCheckers.remove(i);
				break;
			}
		}
	}

	/**
	 * 动态增加或者更新缓存变更检测器
	 * 
	 * @param checkerConfigModel
	 */
	public void putCacheUpdater(CheckerConfigModel checkerConfigModel) {
		if (checkerConfigModel == null) {
			return;
		}
		// 具体缓存的更新，验证缓存是否存在
		if (StringUtil.isNotBlank(checkerConfigModel.getCache())) {
			if (!translateMap.containsKey(checkerConfigModel.getCache())) {
				logger.error("cacheName:{} is not configured, please check the cache config file!",
						checkerConfigModel.getCache());
				return;
			}
		} // 增量模式，必须针对具体的cacheName
		else if (checkerConfigModel.isIncrement()) {
			logger.error(
					"incremental cache update check must specify a concrete cache name:checkerConfigModel.setCache(cacheName)!");
			return;
		}
		// 验证sql\service\rest三种形态必须有一种
		if (StringUtil.isBlank(checkerConfigModel.getSql())
				&& (StringUtil.isBlank(checkerConfigModel.getService())
						|| StringUtil.isBlank(checkerConfigModel.getMethod()))
				&& StringUtil.isBlank(checkerConfigModel.getUrl())) {
			logger.error("cache update check must set one of the three types:sql, [service|method], url(rest)!");
			return;
		}
		// 先移除之前同名的
		CheckerConfigModel checker;
		for (int i = 0; i < updateCheckers.size(); i++) {
			checker = updateCheckers.get(i);
			if (checker.getId().equalsIgnoreCase(checkerConfigModel.getId())) {
				updateCheckers.remove(i);
				break;
			}
		}
		updateCheckers.add(checkerConfigModel);
	}

	/**
	 * 获取所有缓存的名称
	 * 
	 * @return
	 */
	public Set<String> getCacheNames() {
		Set<String> cacheNames = new HashSet<String>();
		if (!translateMap.isEmpty()) {
			Iterator<TranslateConfigModel> iter = translateMap.values().iterator();
			while (iter.hasNext()) {
				cacheNames.add(iter.next().getCache());
			}
		}
		return cacheNames;
	}

	/**
	 * 获取全部的缓存翻译配置信息
	 * 
	 * @return
	 */
	public Collection<TranslateConfigModel> getAllTranslates() {
		return translateMap.values();
	}

	/**
	 * @param charset the charset to set
	 */
	public void setCharset(String charset) {
		this.charset = charset;
	}

	/**
	 * @return the translateCacheManager
	 */
	public TranslateCacheManager getTranslateCacheManager() {
		return translateCacheManager;
	}

	public void destroy() {
		// 各资源独立清理:ehcache关闭抛异常不能跳过watcher的中断(watcher为后台线程,不中断则持续运行)
		try {
			if (translateCacheManager != null) {
				translateCacheManager.destroy();
			}
		} catch (Exception e) {
			// 清理失败仅记录(如ehcache磁盘缓存close异常)
			logger.error("exception occurred during the destroy of the translate cache manager!", e);
		}
		try {
			if (cacheUpdateWatcher != null && !cacheUpdateWatcher.isInterrupted()) {
				cacheUpdateWatcher.interrupt();
			}
		} catch (Exception e) {
			logger.error("exception occurred while interrupting the translate update checker thread!", e);
		}
		matchIndexRegistry.clear();
	}
}
