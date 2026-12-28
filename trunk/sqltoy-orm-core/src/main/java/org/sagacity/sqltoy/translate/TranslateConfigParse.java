package org.sagacity.sqltoy.translate;

import java.io.File;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.net.JarURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.callback.XMLCallbackHandler;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.SqlResourceScanner;
import org.sagacity.sqltoy.config.SqlXMLConfigParse;
import org.sagacity.sqltoy.config.model.FieldTranslate;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.Translate;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.translate.model.CheckerConfigModel;
import org.sagacity.sqltoy.translate.model.DefaultConfig;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;
import org.sagacity.sqltoy.utils.BeanUtil;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.FileUtil;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;
import org.sagacity.sqltoy.utils.XMLUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * @project sagacity-sqltoy
 * @description 用于解析缓存翻译的配置
 * @author zhongxuchen
 * @version v1.0,Date:2018-03-08
 * @modify Date:2022-06-11 支持多个缓存翻译定义文件
 * @modify Date:2022-10-05 支持i18n多语言翻译，由fightForYou反馈
 */
public class TranslateConfigParse {
	/**
	 * 定义全局日志
	 */
	protected final static Logger logger = LoggerFactory.getLogger(TranslateConfigParse.class);

	private static final String CLASSPATH = "classpath:";
	private static final String JAR = "jar";
	private static final String RESOURCE = "resource";

	private final static String TRANSLATE_SUFFIX = "-translate";
	private final static String CHECKER_SUFFIX = "-checker";
	private final static String[] TRANSLATE_TYPES = new String[] { "sql", "service", "rest", "local" };
	private final static String[] TRANSLATE_CHECKER_TYPES = new String[] { "sql-increment", "sql", "service-increment",
			"service", "rest", "rest-increment" };

	// update 2026-11-15
	// 原静态Map<String(类名),HashMap<String,FieldTranslate>>改为ClassValue:
	// 条目挂Class自身,热部署/多classloader场景下同名类重新加载会按新Class重新解析注解配置,
	// 不会串用旧类的缓存翻译定义;类卸载时条目随Class回收(与BeanUtil.cascadeModels、classFieldTypeCache同一治理口径)
	private final static ClassValue<HashMap<String, FieldTranslate>> classTranslateConfigs = new ClassValue<HashMap<String, FieldTranslate>>() {
		@Override
		protected HashMap<String, FieldTranslate> computeValue(Class<?> classType) {
			return parseClassTranslates(classType);
		}
	};

	// update 2026-11-15 原静态cacheCheckers(用于辨别同一批配置文件内检测器是否重复定义)已移除:
	// JVM级共享+每次解析入口clear的写法在两个SqlToyContext并发解析时,一方clear会抹掉另一方刚登记的
	// 检测器,导致同一份合法配置偶发抛"duplicate update checker"启动失败(反向也会漏检同文件内的真重复);
	// 现改为parseTranslateConfig方法内的会话局部集合,各上下文解析完全隔离

	/**
	 * 解析translate配置文件
	 * 
	 * @param sqlToyContext
	 * @param translateMap    最终缓存配置，构建一个空map，在解析过程中填充
	 * @param checker         更新检测配置
	 * @param translateConfig 缓存配置文件
	 * @param isDefault       是否使用了默认配置,默认配置可跳过不存在的文件
	 * @param charset
	 * @return
	 * @throws Exception
	 */
	public static DefaultConfig parseTranslateConfig(final SqlToyContext sqlToyContext,
			IgnoreKeyCaseMap<String, TranslateConfigModel> translateMap,
			CopyOnWriteArrayList<CheckerConfigModel> checker, String translateConfig, boolean isDefault, String charset)
			throws Exception {
		// 获取全部缓存翻译定义文件
		List translateFiles = getTranslateFiles(translateConfig);
		// 检测器去重按本次解析会话计算:会话局部集合,避免多上下文并发解析时互相clear/登记
		Set<String> sessionCheckers = new HashSet<String>();
		Object translateFile;
		DefaultConfig result = new DefaultConfig();
		DefaultConfig defaultConfig = null;
		String translateFlieStr;
		boolean fileExist;
		Set<String> fileSet = new HashSet<>();
		int index = 0;
		for (int i = 0, n = translateFiles.size(); i < n; i++) {
			translateFile = translateFiles.get(i);
			if (translateFile instanceof File) {
				translateFlieStr = ((File) translateFile).getPath();
			} else {
				translateFlieStr = translateFile.toString();
			}
			// 避免重复解析
			if (!fileSet.contains(translateFlieStr)) {
				fileExist = true;
				if (!FileUtil.existFile(translateFile)) {
					fileExist = false;
				}
				// 判断缓存翻译的配置文件是否存在
				if (!isDefault && !fileExist) {
					logger.warn(
							"the cache translate config file:{} failed to load, please check the correctness of the path, ignore this message if cache translate is not used!",
							translateFlieStr);
					translateMap.clear();
					return result;
				}
				// 文件存在
				if (fileExist) {
					logger.debug("start parsing the cache config file:{}", translateFlieStr);
					// 解析单个缓存翻译定义文件
					defaultConfig = parseTranslate(sqlToyContext, translateMap, checker, index + 1, translateFile,
							charset, sessionCheckers);
					// 第一个作为默认全局配置
					if (index == 0) {
						result = defaultConfig;
					} else {
						// 集群各个节点检测时间容差,一般在1~60秒内，默认1秒
						if (result.getDeviationSeconds() == -1 && defaultConfig.getDeviationSeconds() != -1) {
							result.setDeviationSeconds(defaultConfig.getDeviationSeconds());
						}
						// 针对ehcache 额外的缓存磁盘存储路径(一般不需要定义)
						if (StringUtil.isBlank(result.getDiskStorePath())
								&& StringUtil.isNotBlank(defaultConfig.getDiskStorePath())) {
							result.setDiskStorePath(defaultConfig.getDiskStorePath());
						}
					}
					index++;
				}
				fileSet.add(translateFlieStr);
			}
		}
		return result;
	}

	/**
	 * 缓存翻译sql加载期采用的字面量反斜杠转义口径,与主sql运行期解析(SqlConfigParseUtils#isBackslashEscapeDialect)
	 * 同分层:JVM级全局开关优先;translateManager.initialize先于运行期常量认领,此时上下文配置尚未落到
	 * SqlToyConstants.backslashEscaping,故其次读上下文自身配置;均未显式配置时按标准SQL口径
	 * 
	 * @param sqlToyContext 上下文
	 * @return true表示翻译sql字面量内的\'为转义(mysql系)
	 */
	private static boolean isBackslashEscape(SqlToyContext sqlToyContext) {
		if (SqlToyConstants.backslashEscaping != null) {
			return SqlToyConstants.backslashEscaping.booleanValue();
		}
		Boolean contextEscaping = sqlToyContext.getBackslashEscaping();
		return contextEscaping != null ? contextEscaping.booleanValue()
				: SqlConfigParseUtils.isBackslashEscapeDialect(DBType.UNDEFINE);
	}

	/**
	 * 解析单个缓存配置文件
	 * 
	 * @param sqlToyContext
	 * @param translateMap
	 * @param checker
	 * @param fileIndex       第几个缓存翻译配置文件,避免sqlId重复
	 * @param translateConfig
	 * @param charset
	 * @param sessionCheckers 本次解析会话的检测器去重集合(会话局部,跨上下文并发解析互不干扰)
	 * @return
	 * @throws Exception
	 */
	private static DefaultConfig parseTranslate(final SqlToyContext sqlToyContext,
			IgnoreKeyCaseMap<String, TranslateConfigModel> translateMap,
			CopyOnWriteArrayList<CheckerConfigModel> checker, final int fileIndex, Object translateConfig,
			String charset, final Set<String> sessionCheckers) throws Exception {
		return (DefaultConfig) XMLUtil.readXML(translateConfig, charset, false, new XMLCallbackHandler() {
			@Override
			public Object process(Document doc, Element root) throws Exception {
				// 缓存翻译配置文件
				String translateFileStr = ((translateConfig instanceof File) ? ((File) translateConfig).getName()
						: translateConfig.toString());
				DefaultConfig defaultConfig = new DefaultConfig();
				// 存在缓存翻译的配置文件，后续以此作为使用缓存的依据
				defaultConfig.setUseCache(true);
				// 字面量反斜杠转义口径:清注释与压缩空白须同口径,否则mysql系下两者的引号配对不一致
				boolean backslashEscape = isBackslashEscape(sqlToyContext);
				NodeList nodeList = root.getElementsByTagName("cache-translates");
				if (nodeList.getLength() == 0) {
					return defaultConfig;
				}
				// 解析缓存翻译配置
				Element node = (Element) nodeList.item(0);
				XMLUtil.setAttributes(node, defaultConfig);
				NodeList elts;
				Element elt;
				NodeList sqlNode;
				String sql;
				String sqlId;
				// 执行sql时是否显示debug信息
				boolean isShowSql;
				int index = 1;
				for (String translateType : TRANSLATE_TYPES) {
					elts = node.getElementsByTagName(translateType.concat(TRANSLATE_SUFFIX));
					if (elts.getLength() > 0) {
						for (int i = 0; i < elts.getLength(); i++) {
							elt = (Element) elts.item(i);
							TranslateConfigModel translateCacheModel = new TranslateConfigModel();
							// 设置默认值
							translateCacheModel.setHeap(defaultConfig.getDefaultHeap());
							translateCacheModel.setOffHeap(defaultConfig.getDefaultOffHeap());
							translateCacheModel.setDiskSize(defaultConfig.getDefaultDiskSize());
							translateCacheModel.setKeepAlive(defaultConfig.getDefaultKeepAlive());
							XMLUtil.setAttributes(elt, translateCacheModel);
							translateCacheModel.setType(translateType);
							// 非sqlId模式定义
							if ("sql".equals(translateType)) {
								if (StringUtil.isBlank(translateCacheModel.getSql())) {
									sqlNode = elt.getElementsByTagName("sql");
									if (sqlNode.getLength() > 0) {
										sql = StringUtil.trim(sqlNode.item(0).getTextContent());
									} else {
										sql = StringUtil.trim(elt.getTextContent());
									}
									sqlId = "s_trans_cache_" + fileIndex + "_0" + index;
									isShowSql = StringUtil.matches(sql, SqlToyConstants.NOT_PRINT_REGEX);
									// 翻译sql与主sql解析同口径:清注释与压缩空白用同一反斜杠转义口径(随backslashEscaping开关,未配置时按标准SQL)
									SqlToyConfig sqlToyConfig = new SqlToyConfig(sqlId, SqlUtil.clearMistyChars(
											SqlUtil.clearMark(sql, backslashEscape), " ", backslashEscape));
									sqlToyConfig.setShowSql(!isShowSql);
									sqlToyConfig.setParamsName(
											SqlConfigParseUtils.getSqlParamsName(sqlToyConfig.getSql(null), true));
									sqlToyContext.putSqlToyConfig(sqlToyConfig);
									translateCacheModel.setSql(sqlId);
									index++;
								}
							}
							// 解析i18n国际化配置
							if (elt.hasAttribute("i18n")) {
								String[] i18nAry = elt.getAttribute("i18n").replace(";", ",").split("\\,");
								String[] localIndex;
								for (String i18n : i18nAry) {
									localIndex = i18n.split("\\:");
									translateCacheModel.putI18n(localIndex[0].trim(),
											Integer.parseInt(localIndex[1].trim()));
								}
							}
							// local模式缓存 默认缓存不失效，表示缓存由开发者在应用程序中自行控制，sqltoy只做初始化构建(如ehcache创建一个缓存实例，但不加载数据)
							// local模式是避免一些额外争议的产物，有部分开发者坚持缓存要应用自己管理
							if ("local".equals(translateType) && !elt.hasAttribute("keep-alive")) {
								translateCacheModel.setKeepAlive(-1);
							}
							if ("local".equals(translateType)) {
								if (elt.hasAttribute("dynamic-cache")) {
									translateCacheModel
											.setDynamicCache(Boolean.parseBoolean(elt.getAttribute("dynamic-cache")));
									if (elt.hasAttribute("sid")) {
										translateCacheModel.setSid(elt.getAttribute("sid"));
									}
								}
							}
							if (translateMap.containsKey(translateCacheModel.getCache())) {
								throw new RuntimeException("duplicate cache:[" + translateCacheModel.getCache()
										+ "] definition in cache translate configuration, please check the configuration file:"
										+ translateFileStr);
							}
							translateMap.put(translateCacheModel.getCache(), translateCacheModel);
							logger.debug("loaded the cache translate:cache={},type={}",
									(translateCacheModel.getCache() == null) ? "[non-incremental]"
											: translateCacheModel.getCache(),
									translateType);
						}
					}
				}
				nodeList = root.getElementsByTagName("cache-update-checkers");
				// 解析更新检测器
				if (nodeList.getLength() == 0) {
					return defaultConfig;
				}
				node = (Element) nodeList.item(0);
				// 集群节点时间偏差(秒)
				if (node.hasAttribute("cluster-time-deviation")) {
					defaultConfig.setDeviationSeconds(Integer.parseInt(node.getAttribute("cluster-time-deviation")));
					if (Math.abs(defaultConfig.getDeviationSeconds()) > 60) {
						logger.debug(
								"the cluster node time deviation param cluster-time-deviation={} seconds you set is greater than 60 seconds, will be set to 60 seconds!",
								defaultConfig.getDeviationSeconds());
						defaultConfig.setDeviationSeconds(-60);
					} else {
						defaultConfig.setDeviationSeconds(0 - Math.abs(defaultConfig.getDeviationSeconds()));
					}
				}
				String nodeType;
				index = 1;
				// 缓存更新检测
				for (String translateType : TRANSLATE_CHECKER_TYPES) {
					nodeType = translateType.concat(CHECKER_SUFFIX);
					elts = node.getElementsByTagName(nodeType);
					if (elts.getLength() > 0) {
						for (int i = 0; i < elts.getLength(); i++) {
							elt = (Element) elts.item(i);
							CheckerConfigModel checherConfigModel = new CheckerConfigModel();
							XMLUtil.setAttributes(elt, checherConfigModel);
							// 数据交互类型
							checherConfigModel.setType(translateType.replace("-increment", ""));
							// 增量方式更新
							if (translateType.endsWith("-increment")) {
								checherConfigModel.setIncrement(true);
								// 增量方式必须要指定缓存名称
								if (StringUtil.isBlank(checherConfigModel.getCache())) {
									logger.error("translate update checker:{}  must config with cache=\"xxx\"!",
											nodeType);
									throw new IllegalArgumentException(nodeType + " must config with cache=\"xxx\"");
								}
							} else {
								checherConfigModel.setIncrement(false);
							}
							// sql模式且非sqlId模式定义
							if ("sql".equals(checherConfigModel.getType())) {
								if (StringUtil.isBlank(checherConfigModel.getSql())) {
									sqlId = (checherConfigModel.isIncrement() ? "s_trans_merge_chk_" : "s_trans_chk_")
											+ fileIndex + "_0" + index;
									sqlNode = elt.getElementsByTagName("sql");
									if (sqlNode.getLength() > 0) {
										sql = StringUtil.trim(sqlNode.item(0).getTextContent());
									} else {
										sql = StringUtil.trim(elt.getTextContent());
									}
									isShowSql = StringUtil.matches(sql, SqlToyConstants.NOT_PRINT_REGEX);
									// 翻译sql与主sql解析同口径:清注释与压缩空白用同一反斜杠转义口径(随backslashEscaping开关,未配置时按标准SQL)
									SqlToyConfig sqlToyConfig = new SqlToyConfig(sqlId, SqlUtil.clearMistyChars(
											SqlUtil.clearMark(sql, backslashEscape), " ", backslashEscape));
									sqlToyConfig.setShowSql(!isShowSql);
									sqlToyConfig.setParamsName(
											SqlConfigParseUtils.getSqlParamsName(sqlToyConfig.getSql(null), true));
									// 增加条件参数检查,避免开发者手误然后找不到原因!有出现:lastUpdateTime 和 lastUpdateTimee 的找半天发现不了问题的!
									if (sqlToyConfig.getParamsName() != null
											&& sqlToyConfig.getParamsName().length > 1) {
										throw new IllegalArgumentException(
												"invalid parameter names in the cache update detection sql, all parameter names must be lastUpdateTime! currently there are:"
														+ sqlToyConfig.getParamsName().length
														+ " different parameter names! please check the configuration file:"
														+ translateFileStr);
									}
									sqlToyContext.putSqlToyConfig(sqlToyConfig);
									checherConfigModel.setSql(sqlId);
									index++;
								}
							}
							checker.add(checherConfigModel);
							if (StringUtil.isNotBlank(checherConfigModel.getCache())) {
								// 同一解析会话内重复定义检测(集合为会话局部,不同上下文解析互不影响)
								if (!sessionCheckers.add(checherConfigModel.getCache())) {
									throw new RuntimeException(
											"duplicate update checker for cache:[" + checherConfigModel.getCache()
													+ "] in cache translate configuration, please check the file:"
													+ translateFileStr);
								}
							}
							logger.debug("loaded the update checker for cache:{}, type={}",
									checherConfigModel.getCache(), translateType);
						}
					}
				}
				return defaultConfig;
			}
		});
	}

	/**
	 * 获取DTO或POJO中的@translate注解
	 * 
	 * @param classType
	 * @return
	 */
	public static HashMap<String, FieldTranslate> getClassTranslates(Class classType) {
		if (classType == null || classType.equals(Map.class) || classType.equals(HashMap.class)
				|| classType.equals(List.class) || classType.equals(ArrayList.class) || classType.equals(Array.class)
				|| BeanUtil.isBaseDataType(classType)) {
			return null;
		}
		// 按Class生命周期缓存:同一Class重复获取命中缓存,同名类重新加载(热部署/多classloader)重新解析
		return classTranslateConfigs.get(classType);
	}

	/**
	 * 解析类(含父类)字段上的@Translate注解配置;由ClassValue在首次访问该Class时调用
	 * 
	 * @param classType
	 * @return
	 */
	private static HashMap<String, FieldTranslate> parseClassTranslates(Class classType) {
		HashMap<String, FieldTranslate> translateConfig = new HashMap<String, FieldTranslate>();
		Class classVar = classType;
		org.sagacity.sqltoy.config.annotation.Translate[] annotaTranslateAry;
		org.sagacity.sqltoy.config.annotation.Translate annotaTranslate;
		org.sagacity.sqltoy.config.annotation.Translates anotaTranslates;
		while (classVar != null && !classVar.equals(Object.class)) {
			for (Field field : classVar.getDeclaredFields()) {
				anotaTranslates = field.getAnnotation(org.sagacity.sqltoy.config.annotation.Translates.class);
				if (anotaTranslates != null && anotaTranslates.value().length > 0) {
					annotaTranslateAry = anotaTranslates.value();
				} else {
					annotaTranslateAry = field
							.getAnnotationsByType(org.sagacity.sqltoy.config.annotation.Translate.class);
				}
				if (annotaTranslateAry != null && annotaTranslateAry.length > 0) {
					FieldTranslate fieldTranslate = new FieldTranslate();
					String fieldLow = field.getName().toLowerCase(Locale.ROOT);
					fieldTranslate.colName = fieldLow;
					Translate[] translates = new Translate[annotaTranslateAry.length];
					for (int i = 0; i < annotaTranslateAry.length; i++) {
						annotaTranslate = annotaTranslateAry[i];
						fieldTranslate.keyField = annotaTranslate.keyField();
						translates[i] = parseAnnotaTrans(fieldLow, annotaTranslate);
					}
					fieldTranslate.translates = translates;
					translateConfig.put(fieldLow, fieldTranslate);
				}
			}
			// 向父类递归
			classVar = classVar.getSuperclass();
		}
		return translateConfig;
	}

	/**
	 * 解析注解Translate配置
	 * 
	 * @param fieldName
	 * @param annotTranslate
	 * @return
	 */
	private static Translate parseAnnotaTrans(String fieldName,
			org.sagacity.sqltoy.config.annotation.Translate annotTranslate) {
		Translate translate = new Translate(annotTranslate.cacheName());
		translate.setIndex(annotTranslate.cacheIndex());
		if (StringUtil.isNotBlank(annotTranslate.cacheType())) {
			translate.setCacheType(annotTranslate.cacheType().trim());
		}
		translate.setKeyColumn(annotTranslate.keyField());
		// 内部转了小写
		translate.setColumn(fieldName);
		translate.setAlias(fieldName);
		if (StringUtil.isNotBlank(annotTranslate.split())) {
			translate.setSplitRegex(annotTranslate.split());
		}
		// 默认是,逗号
		if (StringUtil.isNotBlank(annotTranslate.join())) {
			translate.setLinkSign(annotTranslate.join());
		}
		if (annotTranslate.uncached() != null) {
			// 重置默认值为null
			if ("".equals(annotTranslate.uncached().trim())) {
				translate.setUncached(null);
			} else {
				translate.setUncached(annotTranslate.uncached().trim());
			}
		}
		// 解析where逻辑表达式
		SqlXMLConfigParse.parseTranslateWhere(translate, annotTranslate.where());
		return translate;
	}

	/**
	 * 获取缓存配置文件集合
	 * 
	 * @param translateConfig
	 * @return
	 * @throws Exception
	 */
	public static List getTranslateFiles(String translateConfig) throws Exception {
		List result = new ArrayList();
		if (StringUtil.isBlank(translateConfig)) {
			return result;
		}
		// 多个配置，支持classpath:sqltoy-translate.xml;translates 具体文件和路径两种方式
		String[] translateCfgs = translateConfig.replaceAll("\\,", ";").replaceAll("\\，", ";").replaceAll("\\；", ";")
				.split("\\;");
		String realRes;
		boolean startClasspath;
		Enumeration<URL> urls;
		URL url;
		Enumeration<JarEntry> entries;
		JarEntry entry;
		String transConfigFile;
		File transFile;
		ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
		for (String translate : translateCfgs) {
			realRes = translate.trim();
			startClasspath = false;
			if (realRes.toLowerCase(Locale.ROOT).startsWith(CLASSPATH)) {
				realRes = realRes.substring(10).trim();
				startClasspath = true;
			}
			urls = startClasspath ? SqlResourceScanner.getClasspathResourceUrls(realRes, classLoader)
					: SqlResourceScanner.getResourceUrls(realRes, classLoader);
			if (urls != null) {
				while (urls.hasMoreElements()) {
					url = urls.nextElement();
					if (url.getProtocol().equals(JAR)) {
						if (!realRes.isEmpty() && realRes.startsWith("/")) {
							realRes = realRes.substring(1);
						}
						// try-with-resources关闭JarFile,避免文件句柄泄漏(Windows下会锁定jar阻碍热部署)
						try (JarFile jar = ((JarURLConnection) url.openConnection()).getJarFile()) {
							entries = jar.entries();
							while (entries.hasMoreElements()) {
								// 获取jar里的一个实体 可以是目录 和一些jar包里的其他文件 如META-INF等文件
								entry = entries.nextElement();
								transConfigFile = entry.getName();
								if (transConfigFile.startsWith(realRes) && isTranslateConfig(transConfigFile)
										&& !entry.isDirectory()) {
									result.add(transConfigFile);
								}
							}
						}
					} else if (url.getProtocol().equals(RESOURCE)) {
						if (isTranslateConfig(realRes)) {
							result.add(realRes);
						}
					} else {
						transFile = new File(url.toURI());
						String fileName = transFile.getName();
						// 取路径下的文件
						if (transFile.isDirectory()) {
							File[] files = transFile.listFiles();
							File file;
							for (int loop = 0; loop < files.length; loop++) {
								file = files[loop];
								fileName = file.getName();
								if (!file.isDirectory() && isTranslateConfig(fileName)) {
									result.add(file);
								}
							}
						} else if (isTranslateConfig(fileName)) {
							result.add(transFile);
						}
					}
				}
			}
		}
		return result;
	}

	/**
	 * 判断文件是否是缓存配置的xml文件，原则上建议.trans.xml格式命名
	 * 
	 * @param fileName
	 * @return
	 */
	private static boolean isTranslateConfig(String fileName) {
		String lowFile = fileName.toLowerCase(Locale.ROOT);
		if (lowFile.endsWith("-translate.xml") || lowFile.endsWith("-translates.xml") || lowFile.endsWith(".trans.xml")
				|| lowFile.endsWith(".translate.xml") || lowFile.endsWith(".translates.xml")) {
			return true;
		}
		return false;
	}
}
