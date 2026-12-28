package org.sagacity.sqltoy.config;

import static java.lang.System.out;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.math.RoundingMode;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.config.model.CacheFilterModel;
import org.sagacity.sqltoy.config.model.ColsChainRelativeModel;
import org.sagacity.sqltoy.config.model.FieldTranslate;
import org.sagacity.sqltoy.config.model.FormatModel;
import org.sagacity.sqltoy.config.model.LinkModel;
import org.sagacity.sqltoy.config.model.NoSqlConfigModel;
import org.sagacity.sqltoy.config.model.PageOptimize;
import org.sagacity.sqltoy.config.model.ParamFilterModel;
import org.sagacity.sqltoy.config.model.PivotModel;
import org.sagacity.sqltoy.config.model.ReverseModel;
import org.sagacity.sqltoy.config.model.RowsChainRelativeModel;
import org.sagacity.sqltoy.config.model.SecureMask;
import org.sagacity.sqltoy.config.model.ShardingStrategyConfig;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.config.model.SummaryGroupMeta;
import org.sagacity.sqltoy.config.model.SummaryModel;
import org.sagacity.sqltoy.config.model.Translate;
import org.sagacity.sqltoy.config.model.TreeSortModel;
import org.sagacity.sqltoy.config.model.UnpivotModel;
import org.sagacity.sqltoy.dialect.PageOptimizeUtils;
import org.sagacity.sqltoy.model.IgnoreCaseSet;
import org.sagacity.sqltoy.model.SqlInjectionLevel;
import org.sagacity.sqltoy.model.TimeUnit;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.NumberUtil;
import org.sagacity.sqltoy.utils.StringUtil;
import org.sagacity.sqltoy.utils.XMLUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * @project sagacity-sqltoy
 * @description 解析sql配置文件
 * @author zhongxuchen
 * @version v1.0,Date:2009-12-14
 * @modify Date:2011-08-30 增加sql文件设置数据库类别功能，优化解决跨数据库sql文件的配置方式
 * @modify Date:2018-01-01 增加对es和mongo的查询配置解析支持
 * @modify Date:2019-01-15 增加cache-arg 和 to-in-arg 过滤器
 * @modify Date:2020-03-27 增加rows-chain-relative 和 cols-chain-relative
 *         环比计算功能,并优化unpivot解析改用XMLUtil类}
 * @modify Date:2020-07-02 支持外部集成命名空间前缀适配解析,如报表集成定义了前缀s:filters等
 */
@SuppressWarnings({ "rawtypes", "unchecked" })
public class SqlXMLConfigParse {
	/**
	 * 定义全局日志
	 */
	protected final static Logger logger = LoggerFactory.getLogger(SqlXMLConfigParse.class);

	/**
	 * es判断是否有聚合的表达式
	 */
	private final static Pattern ES_AGGS_PATTERN = Pattern
			.compile("(?i)\\W(\"|\')(aggregations|aggs)(\"|\')\\s*\\:\\s*\\{");

	// 判断mongo是否存在聚合
	private final static Pattern MONGO_AGGS_PATTERN = Pattern.compile("(?i)\\$group\\s*\\:");

	private final static Pattern GROUP_BY_PATTERN = Pattern.compile("(?i)\\Wgroup\\s+by\\W");

	// DocumentBuilderFactory与DocumentBuilder均非线程安全:工厂的setFeature/newDocumentBuilder加锁执行,
	// builder经ThreadLocal每线程独立持有并reset复用,消除watcher线程与业务线程的并发解析竞争
	private static final Object DOM_FACTORY_LOCK = new Object();
	private static DocumentBuilderFactory domFactory = DocumentBuilderFactory.newInstance();
	private static volatile boolean domFeatureConfigured = false;
	private static final ThreadLocal<DocumentBuilder> DOM_BUILDERS = new ThreadLocal<DocumentBuilder>() {
		@Override
		protected DocumentBuilder initialValue() {
			try {
				synchronized (DOM_FACTORY_LOCK) {
					return domFactory.newDocumentBuilder();
				}
			} catch (ParserConfigurationException e) {
				throw new IllegalStateException("Failed to create DocumentBuilder!", e);
			}
		}
	};

	/**
	 * 获取当前线程专属的DocumentBuilder(复用前reset清空上次解析状态)
	 * 
	 * @return
	 * @throws ParserConfigurationException
	 */
	private static DocumentBuilder getDomBuilder() throws ParserConfigurationException {
		if (!domFeatureConfigured) {
			synchronized (DOM_FACTORY_LOCK) {
				if (!domFeatureConfigured) {
					domFactory.setFeature(SqlToyConstants.XML_FETURE, false);
					domFeatureConfigured = true;
				}
			}
		}
		DocumentBuilder builder = DOM_BUILDERS.get();
		builder.reset();
		return builder;
	}

	private static String[] WHERE_COMPARE = { "!=", "==", "=", " in ", " out ", " neq ", " eq " };
	private static String[] WHERE_COMPARE_TYPES = { "neq", "eq", "eq", "in", "out", "neq", "eq" };
	// 增加对应compareStr的切割表达式(2020-10-21 修改为正则表达式，修复split错误)
	private static String[] WHERE_SPLIT_REGEX = { "\\!\\=", "\\=\\=", "\\=", "\\s+in\\s+", "\\s+out\\s+", "\\s+neq\\s+",
			"\\s+eq\\s+" };
	public static HashMap<String, String> filters = new HashMap<String, String>() {
		private static final long serialVersionUID = 1636155921862321269L;
		{
			put("[", "]");
			put("{", "}");
		}
	};

	/**
	 * 热更新登记表的键:用绝对路径而非文件名,避免不同目录下的同名.sql.xml互相覆盖时间戳
	 * (parseXML读取与parseSingleFile写入必须都走本函数,保证两侧键一致)
	 * 
	 * @param file sql文件
	 * @return 登记键
	 */
	private static String getFileKey(File file) {
		return file.getAbsolutePath();
	}

	/**
	 * 判断文件 是否被修改，修改了则重新解析文件重置缓存
	 * 
	 * @param xmlFiles
	 * @param filesLastModifyMap
	 * @param cache
	 * @param encoding
	 * @param dialect
	 * @throws Exception
	 */
	public static void parseXML(List xmlFiles, ConcurrentHashMap<String, Long> filesLastModifyMap,
			ConcurrentHashMap<String, SqlToyConfig> cache, String encoding, String dialect) throws Exception {
		if (xmlFiles == null || xmlFiles.isEmpty()) {
			return;
		}
		File sqlFile;
		String fileName;
		Object resource;
		boolean isDebug = logger.isDebugEnabled();
		Long lastModified;
		Long preModified;
		for (int i = 0; i < xmlFiles.size(); i++) {
			resource = xmlFiles.get(i);
			if (resource instanceof File) {
				sqlFile = (File) resource;
				fileName = sqlFile.getName();
				lastModified = Long.valueOf(sqlFile.lastModified());
				// update 2026-9-14 调试模式，判断文件的最后修改时间，决定是否重新加载sql
				// 登记键改用绝对路径(原以文件名basename为键),不同目录同名.sql.xml共用一条时间戳记录互相覆盖比较基准,导致变更漏检或重复解析
				preModified = filesLastModifyMap.get(getFileKey(sqlFile));
				// 最后修改时间比上次修改时间大，重新加载sql文件
				if (preModified == null || lastModified.longValue() > preModified.longValue()) {
					// update 2026-9-14
					// 时间戳改由parseSingleFile解析成功后记录(原先写时间戳再解析,解析抛异常时时间戳已前进,watcher下一轮不再重试,变更被吞直到文件再次被修改)
					if (isDebug) {
						logger.debug("sql file:{} was modified, start reparsing!", fileName);
					} else {
						out.println("sql file:" + fileName + " was modified, start reparsing!");
					}
					parseSingleFile(sqlFile, filesLastModifyMap, cache, encoding, dialect, true, -1);
				}
			}
		}
	}

	/**
	 * 解析单个sql对应的xml文件
	 * 
	 * @param xmlFile
	 * @param filesLastModifyMap
	 * @param cache
	 * @param encoding
	 * @param dialect
	 * @param isReload
	 * @param index
	 * @return
	 * @throws Exception
	 */
	public static List<String> parseSingleFile(Object xmlFile, ConcurrentHashMap<String, Long> filesLastModifyMap,
			ConcurrentHashMap<String, SqlToyConfig> cache, String encoding, String dialect, boolean isReload, int index)
			throws Exception {
		InputStream fileIS = null;
		List<String> repeatSql = new ArrayList<String>();
		// 文件型资源的最后修改时间:解析成功后才写入filesLastModifyMap,键为绝对路径(见getFileKey)
		String parsedFileKey = null;
		Long parsedModified = null;
		// update 2026-9-14
		// 解析结果先落本地map、文件整体成功后统一提交缓存(原逐条cache.put在解析中途失败会留下同文件半新半旧的缓存状态:已解析id生效、其余仍是旧版本)
		HashMap<String, SqlToyConfig> parsedConfigs = new HashMap<String, SqlToyConfig>();
		try {
			String sqlFile;
			if (xmlFile instanceof File) {
				File file = (File) xmlFile;
				sqlFile = file.getName();
				// 登记键与parseXML读取侧必须同一函数(绝对路径),否则同名文件互相覆盖时间戳
				parsedFileKey = getFileKey(file);
				// 先取mtime再开流:解析期间文件若再被改动,本次记录的仍是所解析内容对应的版本,下轮会再次触发
				parsedModified = Long.valueOf(file.lastModified());
				fileIS = new FileInputStream(file);
			} else if (xmlFile instanceof URL) {
				// update 2026-11-11 jar资源按扫描命中的物理URL开流:TCCL.getResourceAsStream只会取首个同名资源,
				// classes与依赖jar同名时会读到classes,导致jar独有的sqlId静默缺失
				URL resourceUrl = (URL) xmlFile;
				sqlFile = resourceUrl.toExternalForm();
				fileIS = openUrlStream(resourceUrl);
			} else {
				sqlFile = (String) xmlFile;
				fileIS = getResourceAsStream(sqlFile);
			}
			logger.debug("start parsing{} sql file:{}", (index != -1) ? " no:[" + index + "]" : "", sqlFile);
			if (fileIS != null) {
				DocumentBuilder domBuilder = getDomBuilder();
				Document doc = domBuilder.parse(fileIS);
				NodeList sqlElts = doc.getDocumentElement().getChildNodes();
				if (sqlElts != null && sqlElts.getLength() > 0) {
					// 解析单个sql
					SqlToyConfig sqlToyConfig;
					Element sqlElt;
					Node obj;
					for (int i = 0; i < sqlElts.getLength(); i++) {
						obj = sqlElts.item(i);
						if (obj.getNodeType() == Node.ELEMENT_NODE) {
							sqlElt = (Element) obj;
							sqlToyConfig = parseSingleSql(sqlElt, dialect, null);
							if (sqlToyConfig != null) {
								// 重复id校验需同时看缓存与本次已解析结果(同文件内的重复id同样提示覆盖)
								if (cache.containsKey(sqlToyConfig.getId())
										|| parsedConfigs.containsKey(sqlToyConfig.getId())) {
									repeatSql.add(StringUtil.fillArgs(
											"sql file:{} contains a duplicate SQL id={} which has been overridden!",
											sqlFile, sqlToyConfig.getId()));
									// 移除分页优化缓存
									if (isReload) {
										PageOptimizeUtils.remove(sqlToyConfig.getId());
									}
								}
								parsedConfigs.put(sqlToyConfig.getId(), sqlToyConfig);
							}
						}
					}
				}
			}
			// update 2026-9-14
			// 解析全部成功后才提交:缓存统一提交,失败时缓存完全不改动;时间戳提交后记录,失败保留旧时间戳,watcher下一轮自动重试
			if (!parsedConfigs.isEmpty()) {
				cache.putAll(parsedConfigs);
			}
			if (parsedFileKey != null) {
				filesLastModifyMap.put(parsedFileKey, parsedModified);
			}
		} catch (Exception e) {
			logger.error(
					"failed to parse the sql in xml, file={}, correct config is <sql|mql|eql id=\"\"><![CDATA[]]></sql|mql|eql> or <sql|mql|eql id=\"\"><desc></desc><value><![CDATA[]]></value></sql|mql|eql>",
					xmlFile, e);
			throw e;
		} finally {
			if (fileIS != null) {
				fileIS.close();
			}
		}
		return repeatSql;
	}

	public static SqlToyConfig parseSagment(Object sqlSegment, String encoding, String dialect) throws Exception {
		return parseSagment(sqlSegment, encoding, dialect, null);
	}

	/**
	 * 解析单个sql片段
	 * 
	 * @param sqlSegment
	 * @param encoding
	 * @param dialect
	 * @param sqlId
	 * @return
	 * @throws Exception
	 */
	public static SqlToyConfig parseSagment(Object sqlSegment, String encoding, String dialect, String sqlId)
			throws Exception {
		Element elt = null;
		if (sqlSegment instanceof String) {
			Document doc = getDomBuilder().parse(
					new ByteArrayInputStream(((String) sqlSegment).getBytes(encoding == null ? "UTF-8" : encoding)));
			elt = doc.getDocumentElement();
		} else if (sqlSegment instanceof Element) {
			elt = (Element) sqlSegment;
		}
		if (elt == null) {
			logger.error("sqlSegment type must be String or org.w3c.dom.Element!");
			throw new IllegalArgumentException("sqlSegment type must be String or org.w3c.dom.Element!");
		}
		return parseSingleSql(elt, dialect, sqlId);
	}

	/**
	 * 获取sql xml element的namespace前缀
	 * 
	 * @param sqlElement
	 * @return
	 */
	private static String getElementPrefixName(Element sqlElement) {
		NodeList nodeList = sqlElement.getChildNodes();
		Node node;
		String nodeName = null;
		int index;
		for (int i = 0; i < nodeList.getLength(); i++) {
			node = nodeList.item(i);
			if (node.getNodeType() == Node.ELEMENT_NODE) {
				nodeName = node.getNodeName();
				index = nodeName.indexOf(":");
				if (index > 0) {
					nodeName = nodeName.substring(0, index);
				} else {
					nodeName = null;
				}
				break;
			}
		}
		return nodeName;
	}

	public static SqlToyConfig parseSingleSql(Element sqlElt, String dialect) throws Exception {
		return parseSingleSql(sqlElt, dialect, null);
	}

	/**
	 * update 2020-7-2 解析单个sql element元素,支持外部集成命名空间前缀适配
	 * 
	 * @param sqlElt
	 * @param dialect
	 * @param sqlId
	 * @return
	 * @throws Exception
	 */
	public static SqlToyConfig parseSingleSql(Element sqlElt, String dialect, String sqlId) throws Exception {
		String realDialect = dialect;
		String nodeName = sqlElt.getNodeName().toLowerCase(Locale.ROOT);
		// 剔除前缀
		int prefixIndex = nodeName.indexOf(":");
		if (prefixIndex > 0) {
			nodeName = nodeName.substring(prefixIndex + 1);
		}
		// 目前只支持传统sql、elastic、mongo三种类型的语法
		if (!"sql".equals(nodeName) && !"eql".equals(nodeName) && !"mql".equals(nodeName)) {
			return null;
		}
		String id = sqlElt.getAttribute("id");
		if (StringUtil.isBlank(id)) {
			id = sqlId;
			if (id == null) {
				throw new RuntimeException("sql configuration has no id value, please check the sql xml file!");
			}
		}
		// 获取元素的namespace前缀
		String localName = getElementPrefixName(sqlElt);
		String local = StringUtil.isBlank(localName) ? "" : localName.concat(":");
		// 判断是否xml为精简模式即只有<sql id=""><![CDATA[]]></sql>模式
		NodeList nodeList = sqlElt.getElementsByTagName(local.concat("value"));
		String sqlContent = null;
		if (nodeList.getLength() > 0) {
			sqlContent = StringUtil.trim(nodeList.item(0).getTextContent());
		} else {
			sqlContent = StringUtil.trim(sqlElt.getTextContent());
		}
		if (StringUtil.isBlank(sqlContent)) {
			throw new RuntimeException(
					"the sql content of <sql id='" + id + "'> is empty, please check the sql xml file!");
		}
		nodeList = sqlElt.getElementsByTagName(local.concat("count-sql"));
		String countSql = null;
		if (nodeList.getLength() > 0) {
			countSql = StringUtil.trim(nodeList.item(0).getTextContent());
		}
		// 替换全角空格
		sqlContent = sqlContent.replaceAll("\u3000", " ");
		if (countSql != null) {
			countSql = countSql.replaceAll("\u3000", " ");
		}
		SqlType sqlType = sqlElt.hasAttribute("type") ? SqlType.getSqlType(sqlElt.getAttribute("type"))
				: SqlType.search;
		// 是否nosql模式
		boolean isNoSql = false;
		if ("mql".equals(nodeName) || "eql".equals(nodeName)) {
			if ("mql".equals(nodeName)) {
				realDialect = DataSourceUtils.Dialect.MONGO;
			} else if ("eql".equals(nodeName)) {
				realDialect = DataSourceUtils.Dialect.ES;
			}
			isNoSql = true;
		}
		// update 2026-9-24 <sql dialect="xxx">声明本条sql按指定方言形态解析固化:加载时按该方言做一次函数/保留字转换,
		// config解析标签=该方言,执行期当前库方言与声明一致时getDialectSql按既有早退机制跳过函数替换,
		// 异方言查询走既有惰性转换+dialectSqlMap缓存反向适配;mql/eql上方强制mongo/es不受影响
		else if (sqlElt.hasAttribute("dialect")) {
			String specDialect = sqlElt.getAttribute("dialect").trim().toLowerCase(Locale.ROOT);
			if (StringUtil.isNotBlank(specDialect)) {
				if (DataSourceUtils.getDBType(specDialect) == DataSourceUtils.DBType.UNDEFINE) {
					logger.warn(
							"sql id={} dialect attribute [{}] is not in the sqltoy dialect list; parsing with the global dialect [{}]!",
							id, specDialect, realDialect);
				} else {
					realDialect = specDialect;
				}
			}
		}
		SqlToyConfig sqlToyConfig = SqlConfigParseUtils.parseSqlToyConfig(sqlContent, realDialect, sqlType);
		// 判断是否存在@include(sqlId)
		if (StringUtil.matches(sqlContent, SqlToyConstants.INCLUDE_PATTERN)) {
			sqlToyConfig.setHasIncludeSql(true);
		}
		// debug 控制台输出sql执行日志
		if (sqlElt.hasAttribute("debug")) {
			sqlToyConfig.setShowSql(Boolean.valueOf(sqlElt.getAttribute("debug")));
		}
		// 查询超时时长(秒)
		if (sqlElt.hasAttribute("query-timeout")) {
			sqlToyConfig.setQueryTimeout(Integer.valueOf(sqlElt.getAttribute("query-timeout")));
		}
		sqlToyConfig.setId(id);
		// 为sql提供特定数据库的扩展
		if (sqlElt.hasAttribute("dataSource")) {
			sqlToyConfig.setDataSource(sqlElt.getAttribute("dataSource"));
		} else if (sqlElt.hasAttribute("datasource")) {
			sqlToyConfig.setDataSource(sqlElt.getAttribute("datasource"));
		}
		if (countSql != null) {
			// 统一count解析入口:保留源码供跨方言重新适配(count-sql与主sql同一生效方言)
			SqlConfigParseUtils.configureCountSql(sqlToyConfig, countSql, realDialect);
			if (StringUtil.matches(sqlToyConfig.getCountSql(null), SqlToyConstants.INCLUDE_PATTERN)) {
				sqlToyConfig.setHasIncludeSql(true);
			}
		}
		// 是否是单纯的union all分页(在取count记录数时,将union all 每部分的查询from前面的全部替换成
		// select 1 from,减少不必要的执行运算，提升效率)
		if (sqlElt.hasAttribute("union-all-count")) {
			sqlToyConfig.setUnionAllCount(Boolean.parseBoolean(sqlElt.getAttribute("union-all-count")));
		}
		// 解析sql对应dataSource的sharding配置
		parseShardingDataSource(sqlToyConfig, sqlElt.getElementsByTagName(local.concat("sharding-datasource")));

		// 解析sql对应的table的sharding配置
		parseShardingTables(sqlToyConfig, sqlElt.getElementsByTagName(local.concat("sharding-table")));
		// 解析格式化
		parseFormat(sqlToyConfig, sqlElt.getElementsByTagName(local.concat("date-format")),
				sqlElt.getElementsByTagName(local.concat("number-format")));
		// 参数值为空白是否当中null处理,默认为-1
		int blankToNull = -1;
		if (sqlElt.hasAttribute("blank-to-null")) {
			blankToNull = (Boolean.parseBoolean(sqlElt.getAttribute("blank-to-null"))) ? 1 : 0;
		}
		// 参数加工过滤器
		nodeList = sqlElt.getElementsByTagName(local.concat("filters"));
		// 解析参数过滤器
		if (nodeList.getLength() > 0) {
			parseFilters(sqlToyConfig, nodeList.item(0).getChildNodes(), blankToNull, local);
		} else if (SqlType.search.equals(sqlType) || SqlToyConstants.executeSqlBlankToNull) {
			parseFilters(sqlToyConfig, null, blankToNull, local);
		}

		// 解析分页优化器
		// <page-optimize parallel="true" alive-max="100" alive-seconds="90"
		// parallel-maxwait-seconds="600"/>
		nodeList = sqlElt.getElementsByTagName(local.concat("page-optimize"));
		if (nodeList.getLength() > 0) {
			PageOptimize optimize = new PageOptimize();
			Element pageOptimize = (Element) nodeList.item(0);
			// 保留不同条件的count缓存记录量
			if (pageOptimize.hasAttribute("alive-max")) {
				optimize.aliveMax(Integer.parseInt(pageOptimize.getAttribute("alive-max")));
			}
			// 不同sql条件分页记录数量保存有效时长(默认90秒)
			if (pageOptimize.hasAttribute("alive-seconds")) {
				optimize.aliveSeconds(Integer.parseInt(pageOptimize.getAttribute("alive-seconds")));
			}
			// 是否支持并行查询
			if (pageOptimize.hasAttribute("parallel")) {
				optimize.parallel(Boolean.parseBoolean(pageOptimize.getAttribute("parallel")));
			}
			// 最大并行等待时长(秒)
			if (pageOptimize.hasAttribute("parallel-maxwait-seconds")) {
				optimize.parallelMaxWaitSeconds(Long.parseLong(pageOptimize.getAttribute("parallel-maxwait-seconds")));
			}
			// 是否跳过0条总记录的缓存
			if (pageOptimize.hasAttribute("skip-zero-count")) {
				optimize.skipZeroCount(Boolean.parseBoolean(pageOptimize.getAttribute("skip-zero-count")));
			}
			sqlToyConfig.setPageOptimize(optimize);
		}

		// 解析翻译器
		parseTranslate(sqlToyConfig, sqlElt.getElementsByTagName(local.concat("translate")));
		// 解析link
		parseLink(sqlToyConfig, sqlElt.getElementsByTagName(local.concat("link")), local);
		// 解析对结果的运算
		parseCalculator(sqlToyConfig, sqlElt, local);
		// 解析解密字段
		parseSecureDecrypt(sqlToyConfig, sqlElt.getElementsByTagName(local.concat("secure-decrypt")));
		// 解析安全脱敏配置
		parseSecureMask(sqlToyConfig, sqlElt.getElementsByTagName(local.concat("secure-mask")));
		// mongo/elastic查询语法
		if (isNoSql) {
			parseNoSql(sqlToyConfig, sqlElt, local);
		}
		return sqlToyConfig;
	}

	/**
	 * 解析nosql的相关配置
	 * 
	 * @param sqlToyConfig
	 * @param sqlElt
	 * @param local
	 */
	private static void parseNoSql(SqlToyConfig sqlToyConfig, Element sqlElt, String local) {
		NoSqlConfigModel noSqlConfig = new NoSqlConfigModel();
		NodeList nodeList;
		// mongo 的collection
		if (sqlElt.hasAttribute("collection")) {
			noSqlConfig.setCollection(sqlElt.getAttribute("collection"));
		}
		// url应该是一个变量如:${es_url}
		if (sqlElt.hasAttribute("url")) {
			noSqlConfig.setEndpoint(SqlToyConstants.replaceParams(sqlElt.getAttribute("url")));
		} else if (sqlElt.hasAttribute("end-point")) {
			noSqlConfig.setEndpoint(SqlToyConstants.replaceParams(sqlElt.getAttribute("end-point")));
		} else if (sqlElt.hasAttribute("endpoint")) {
			noSqlConfig.setEndpoint(SqlToyConstants.replaceParams(sqlElt.getAttribute("endpoint")));
		}
		// 索引
		if (sqlElt.hasAttribute("index")) {
			noSqlConfig.setIndex(sqlElt.getAttribute("index"));
		}
		// es 索引类型
		if (sqlElt.hasAttribute("type")) {
			noSqlConfig.setType(sqlElt.getAttribute("type"));
		}
		// 请求超时时间(单位毫秒)
		if (sqlElt.hasAttribute("request-timeout")) {
			noSqlConfig.setRequestTimeout(Integer.parseInt(sqlElt.getAttribute("request-timeout")));
		}
		// 连接超时时间(单位毫秒)
		if (sqlElt.hasAttribute("connection-timeout")) {
			noSqlConfig.setConnectTimeout(Integer.parseInt(sqlElt.getAttribute("connection-timeout")));
		}
		// 整个请求超时时长(毫秒)
		if (sqlElt.hasAttribute("socket-timeout")) {
			noSqlConfig.setSocketTimeout(Integer.parseInt(sqlElt.getAttribute("socket-timeout")));
		}
		// url请求字符集类型
		if (sqlElt.hasAttribute("charset")) {
			noSqlConfig.setCharset(sqlElt.getAttribute("charset"));
		}
		// fields
		if (sqlElt.hasAttribute("fields")) {
			if (StringUtil.isNotBlank(sqlElt.getAttribute("fields"))) {
				noSqlConfig.setFields(splitFields(sqlElt.getAttribute("fields")));
			}
		} else {
			nodeList = sqlElt.getElementsByTagName(local.concat("fields"));
			if (nodeList.getLength() > 0) {
				noSqlConfig.setFields(splitFields(nodeList.item(0).getTextContent()));
			}
		}
		// valueRoot
		if (sqlElt.hasAttribute("value-root")) {
			noSqlConfig.setValueRoot(StringUtil.trimArray(sqlElt.getAttribute("value-root").split("\\,")));
		} else if (sqlElt.hasAttribute("value-path")) {
			noSqlConfig.setValueRoot(StringUtil.trimArray(sqlElt.getAttribute("value-path").split("\\,")));
		}
		String nodeName = sqlElt.getNodeName().toLowerCase(Locale.ROOT);
		// 是否有聚合查询
		if ("eql".equals(nodeName)) {
			String sql = sqlToyConfig.getSql(null);
			if (sqlElt.hasAttribute("aggregate")) {
				noSqlConfig.setHasAggs(Boolean.parseBoolean(sqlElt.getAttribute("aggregate")));
			} else if (sqlElt.hasAttribute("is-aggregate")) {
				noSqlConfig.setHasAggs(Boolean.parseBoolean(sqlElt.getAttribute("is-aggregate")));
			} else {
				noSqlConfig.setHasAggs(StringUtil.matches(sql, ES_AGGS_PATTERN));
			}
			// 判断查询语句的模式是否sql模式:select 开头
			if (StringUtil.matches(sql.trim(), "(?i)^select\\W")) {
				noSqlConfig.setSqlMode(true);
				// sql模式下存在group by 则判定为聚合查询
				if (StringUtil.matches(sql, "(?i)\\Wfrom\\W") && StringUtil.matches(sql, GROUP_BY_PATTERN)) {
					noSqlConfig.setHasAggs(true);
				}
			}
		} else if ("mql".equals(nodeName)) {
			if (sqlElt.hasAttribute("aggregate")) {
				noSqlConfig.setHasAggs(Boolean.parseBoolean(sqlElt.getAttribute("aggregate")));
			} else if (sqlElt.hasAttribute("is-aggregate")) {
				noSqlConfig.setHasAggs(Boolean.parseBoolean(sqlElt.getAttribute("is-aggregate")));
			} else {
				noSqlConfig.setHasAggs(StringUtil.matches(sqlToyConfig.getSql(null), MONGO_AGGS_PATTERN));
			}
		}
		sqlToyConfig.setNoSqlConfigModel(noSqlConfig);
		// nosql参数解析模式不同于sql
		if (!noSqlConfig.isSqlMode()) {
			sqlToyConfig.setParamsName(SqlConfigParseUtils.getNoSqlParamsName(sqlToyConfig.getSql(null), true));
		}
	}

	/**
	 * 解析解密字段
	 * 
	 * @param sqlToyConfig
	 * @param decryptElts
	 */
	public static void parseSecureDecrypt(SqlToyConfig sqlToyConfig, NodeList decryptElts) {
		if (decryptElts == null || decryptElts.getLength() == 0) {
			return;
		}
		Element decryptElt = (Element) decryptElts.item(0);
		if (decryptElt.hasAttribute("columns")) {
			String[] columns = StringUtil
					.trimArray(decryptElt.getAttribute("columns").toLowerCase(Locale.ROOT).split("\\,"));
			IgnoreCaseSet decryptColumns = new IgnoreCaseSet();
			for (String col : columns) {
				decryptColumns.add(col);
			}
			sqlToyConfig.setDecryptColumns(decryptColumns);
		}
	}

	/**
	 * 解析安全脱敏配置
	 * 
	 * @param sqlToyConfig
	 * @param maskElts
	 */
	public static void parseSecureMask(SqlToyConfig sqlToyConfig, NodeList maskElts) {
		if (maskElts == null || maskElts.getLength() == 0) {
			return;
		}
		// <secure-mask columns="" type="name" head-size="" tail-size=""
		// mask-code="*****" mask-rate="50%"/>
		List<SecureMask> secureMasks = new ArrayList<SecureMask>();
		String tmp;
		Element elt;
		for (int i = 0; i < maskElts.getLength(); i++) {
			elt = (Element) maskElts.item(i);
			tmp = getAttrValue(elt, "columns");
			// 兼容老版本
			if (tmp == null) {
				tmp = getAttrValue(elt, "column");
			}
			String[] columns = StringUtil.trimArray(tmp.toLowerCase(Locale.ROOT).split("\\,"));
			String type = getAttrValue(elt, "type");
			type = (type == null) ? "" : type.toLowerCase(Locale.ROOT);
			String maskCode = getAttrValue(elt, "mask-code");
			String headSize = getAttrValue(elt, "head-size");
			String tailSize = getAttrValue(elt, "tail-size");
			String maskRate = getAttrValue(elt, "mask-rate");
			if (maskRate == null) {
				maskRate = getAttrValue(elt, "mask-percent");
			}
			// 剔除百分号
			if (maskRate != null) {
				maskRate = maskRate.replace("%", "").trim();
			}
			for (String col : columns) {
				SecureMask secureMask = new SecureMask();
				secureMask.setColumn(col);
				secureMask.setType(type);
				secureMask.setMaskCode(maskCode);
				if (secureMask.getMaskCode() == null) {
					if ("id-card".equals(secureMask.getType()) || "bank-card".equals(secureMask.getType())
							|| "email".equals(secureMask.getType()) || "address".equals(secureMask.getType())) {
						secureMask.setMaskCode("******");
					} else if ("name".equals(secureMask.getType())) {
						secureMask.setMaskCode("**");
					} else {
						secureMask.setMaskCode("****");
					}
				}
				if (StringUtil.isNotBlank(headSize)) {
					secureMask.setHeadSize(Integer.parseInt(headSize));
				}
				if (StringUtil.isNotBlank(tailSize)) {
					secureMask.setTailSize(Integer.parseInt(tailSize));
				}
				if (StringUtil.isNotBlank(maskRate)) {
					// 小数
					if (Double.parseDouble(maskRate) < 1) {
						secureMask.setMaskRate(Double.valueOf(Double.parseDouble(maskRate) * 100).intValue());
					} else {
						secureMask.setMaskRate(Double.valueOf(maskRate).intValue());
					}
				}
				secureMasks.add(secureMask);
			}
		}
		sqlToyConfig.setSecureMasks(secureMasks);
	}

	/**
	 * 获取xml元素的属性值
	 * 
	 * @param elt
	 * @param attrName
	 * @return
	 */
	private static String getAttrValue(Element elt, String attrName) {
		if (elt.hasAttribute(attrName)) {
			return elt.getAttribute(attrName);
		}
		return null;
	}

	/**
	 * 解析dataSource的sharding
	 * 
	 * @param sqlToyConfig
	 * @param shardingDBNode
	 */
	private static void parseShardingDataSource(SqlToyConfig sqlToyConfig, NodeList shardingDBNode) {
		if (shardingDBNode == null || shardingDBNode.getLength() == 0) {
			return;
		}
		Element shardingDataSource = (Element) shardingDBNode.item(0);
		ShardingStrategyConfig shardingConfig = new ShardingStrategyConfig(0);
		// 策略辨别值
		if (shardingDataSource.hasAttribute("strategy-value")) {
			shardingConfig.setDecisionType(shardingDataSource.getAttribute("strategy-value"));
		} else if (shardingDataSource.hasAttribute("strategy-type")) {
			shardingConfig.setDecisionType(shardingDataSource.getAttribute("strategy-type"));
		} else if (shardingDataSource.hasAttribute("decision-type")) {
			shardingConfig.setDecisionType(shardingDataSource.getAttribute("decision-type"));
		}
		// 全部参数
		List<String> params = new ArrayList<String>();
		if (shardingDataSource.hasAttribute("params")) {
			String[] fields = shardingDataSource.getAttribute("params").replace(";", ",").toLowerCase(Locale.ROOT)
					.split("\\,");
			int size = fields.length;
			String[] paramsAlias = new String[size];
			String[] paramName;
			for (int i = 0; i < size; i++) {
				paramName = fields[i].split("\\:");
				fields[i] = paramName[0].trim();
				if (!params.contains(fields[i])) {
					params.add(fields[i]);
				}
				paramsAlias[i] = paramName[paramName.length - 1].trim();
			}
			shardingConfig.setFields(fields);
			shardingConfig.setAliasNames(paramsAlias);
		}
		if (!params.isEmpty()) {
			String[] paramAry = new String[params.size()];
			params.toArray(paramAry);
			sqlToyConfig.setDbShardingParams(paramAry);
		}
		shardingConfig.setStrategy(shardingDataSource.getAttribute("strategy"));
		sqlToyConfig.setDataSourceSharding(shardingConfig);
	}

	/**
	 * 解析table的sharding
	 * 
	 * @param sqlToyConfig
	 * @param shardingTables
	 */
	private static void parseShardingTables(SqlToyConfig sqlToyConfig, NodeList shardingTables) {
		if (shardingTables == null || shardingTables.getLength() == 0) {
			return;
		}
		List<ShardingStrategyConfig> tablesShardings = new ArrayList();
		String[] paramName;
		String[] paramsAlias;
		int size;
		Element elt;
		// 全部参数
		List<String> params = new ArrayList<String>();
		for (int i = 0; i < shardingTables.getLength(); i++) {
			elt = (Element) shardingTables.item(i);
			if (elt.hasAttribute("tables") && elt.hasAttribute("strategy")) {
				ShardingStrategyConfig shardingModel = new ShardingStrategyConfig(1);
				shardingModel.setTables(StringUtil.trimArray(elt.getAttribute("tables").split("\\,")));
				String[] fields;
				if (elt.hasAttribute("params")) {
					fields = elt.getAttribute("params").replace(";", ",").toLowerCase(Locale.ROOT).split("\\,");
					// params="a:a1,b:b1";params为{a:a1, b:b1}
					size = fields.length;
					paramsAlias = new String[size];
					for (int j = 0; j < size; j++) {
						paramName = fields[j].split("\\:");
						// 重置params数组值
						fields[j] = paramName[0].trim();
						if (!params.contains(fields[j])) {
							params.add(fields[j]);
						}
						paramsAlias[j] = paramName[paramName.length - 1].trim();
					}
					shardingModel.setFields(fields);
					shardingModel.setAliasNames(paramsAlias);
				}
				if (elt.hasAttribute("strategy-value")) {
					shardingModel.setDecisionType(elt.getAttribute("strategy-value"));
				} else if (elt.hasAttribute("strategy-type")) {
					shardingModel.setDecisionType(elt.getAttribute("strategy-type"));
				} else if (elt.hasAttribute("decision-type")) {
					shardingModel.setDecisionType(elt.getAttribute("decision-type"));
				}
				shardingModel.setStrategy(elt.getAttribute("strategy"));
				tablesShardings.add(shardingModel);
			}
		}
		if (!params.isEmpty()) {
			String[] paramAry = new String[params.size()];
			params.toArray(paramAry);
			sqlToyConfig.setTableShardingParams(paramAry);
		}
		sqlToyConfig.setTableShardings(tablesShardings);
	}

	/**
	 * 解析3.0版本 filters xml元素
	 * 
	 * @param sqlToyConfig
	 * @param filterSet
	 * @param blankToNull
	 * @param local        命名空间前缀
	 */
	private static void parseFilters(SqlToyConfig sqlToyConfig, NodeList filterSet, int blankToNull, String local) {
		List<ParamFilterModel> filterModels = new ArrayList<ParamFilterModel>();
		// 1:强制将空白当做null;0:强制对空白不作为null处理;-1:默认值,用户不配置blank过滤器则视同为1,配置了则视同为0
		if (blankToNull == 1) {
			filterModels.add(new ParamFilterModel("blank", new String[] { "*" }));
		}
		boolean hasBlank = false;
		if (filterSet != null && filterSet.getLength() > 0) {
			String filterType;
			boolean blank = false;
			Element filter;
			int prefixIndex;
			for (int i = 0; i < filterSet.getLength(); i++) {
				if (filterSet.item(i).getNodeType() == Node.ELEMENT_NODE) {
					filter = (Element) filterSet.item(i);
					blank = false;
					// 剔除xml命名空间的前缀部分
					filterType = filter.getNodeName();
					prefixIndex = filterType.indexOf(":");
					if (prefixIndex > 0) {
						filterType = filterType.substring(prefixIndex + 1);
					}
					// 当开发者配置了blank过滤器时，则表示关闭默认将全部空白当做null处理的逻辑
					if ("blank".equals(filterType)) {
						hasBlank = true;
						blank = true;
					}
					// [非强制且是blank ] 或者 [ 非blank]
					if ((blank && blankToNull != 1) || !blank) {
						ParamFilterModel filterModel = new ParamFilterModel();
						// 统一过滤的类别,避免不同版本和命名差异
						if ("equals".equals(filterType) || "any".equals(filterType) || "in".equals(filterType)) {
							filterType = "eq";
						} else if ("moreThan".equals(filterType) || "more".equals(filterType)) {
							filterType = "gt";
						} else if ("moreEquals".equals(filterType) || "more-equals".equals(filterType)) {
							filterType = "gte";
						} else if ("lessThan".equals(filterType) || "less".equals(filterType)) {
							filterType = "lt";
						} else if ("lessEquals".equals(filterType) || "less-equals".equals(filterType)) {
							filterType = "lte";
						} else if ("not-any".equals(filterType)) {
							filterType = "neq";
						} else if ("dateFormat".equals(filterType)) {
							filterType = "date-format";
						} else if ("to-str".equals(filterType)) {
							filterType = "to-string";
						} else if ("valid-sqlInjection".equalsIgnoreCase(filterType)) {
							filterType = "sql-injection";
						} else if ("sql-injection".equalsIgnoreCase(filterType)) {
							filterType = "sql-injection";
						} else if ("escapeLike".equalsIgnoreCase(filterType)) {
							filterType = "escapeLike";
						} else if ("date-diff".equalsIgnoreCase(filterType)
								|| "dateDiff".equalsIgnoreCase(filterType)) {
							// update 2026-12-24 两日期参数差值filter:Java侧算差绑定单个int,替代datediff(?,?)双?
							filterType = "date_diff";
						}
						filterModel.setFilterType(filterType);
						parseFilterElt(sqlToyConfig, filterModel, filter, local);
						filterModels.add(filterModel);
					}
				}
			}
		}
		// 当没有特定配置时，默认将所有空白当做null处理
		if (!hasBlank && blankToNull == -1) {
			filterModels.add(0, new ParamFilterModel("blank", new String[] { "*" }));
		}
		if (filterModels.isEmpty()) {
			return;
		}
		sqlToyConfig.addFilters(filterModels);
	}

	private static TimeUnit parseTimeUnit(String timeUnit) {
		if (timeUnit == null) {
			return null;
		}
		switch (timeUnit.trim().toUpperCase(Locale.ROOT)) {
		case "DAYS":
		case "DAY":
			return TimeUnit.DAYS;
		case "HOURS":
		case "HOUR":
			return TimeUnit.HOURS;
		case "MINUTES":
		case "MINUTE":
			return TimeUnit.MINUTES;
		case "SECONDS":
		case "SECOND":
			return TimeUnit.SECONDS;
		case "MILLISECONDS":
		case "MILLISECOND":
			return TimeUnit.MILLISECONDS;
		case "MONTHS":
		case "MONTH":
			return TimeUnit.MONTHS;
		case "YEARS":
		case "YEAR":
			return TimeUnit.YEARS;
		default:
			return null;
		}
	}

	/**
	 * 解析filter
	 * 
	 * @param sqlToyConfig
	 * @param filterModel
	 * @param filter
	 * @param local
	 */
	private static void parseFilterElt(SqlToyConfig sqlToyConfig, ParamFilterModel filterModel, Element filter,
			String local) {
		boolean isLike = "like".equals(filterModel.getFilterType());
		// 没有设置参数名称，则表示全部参数用*表示
		if (isLike) {
			// update 2026-11-13 新<like>元素必须显式指定参数,避免params="*"对所有条件补%
			if (filter.hasAttribute("params") && filter.hasAttribute("param")) {
				throw new IllegalArgumentException(
						"the <like> filter can not configure both [params] and [param] attributes!");
			}
			if (filter.hasAttribute("params")) {
				String[] likeParams = StringUtil
						.trimArray(filter.getAttribute("params").toLowerCase(Locale.ROOT).split("\\,"));
				if (likeParams.length == 0 || isLikeWildcardParams(likeParams) || hasBlankLikeParam(likeParams)) {
					throw new IllegalArgumentException(
							"the <like> filter requires explicit parameter names, [params=\"*\"] is not supported!");
				}
				filterModel.setParams(likeParams);
			} else if (filter.hasAttribute("param")) {
				String likeParam = filter.getAttribute("param").trim().toLowerCase(Locale.ROOT);
				if (likeParam.length() == 0 || "*".equals(likeParam)) {
					throw new IllegalArgumentException(
							"the <like> filter requires an explicit [param] value, [*] is not supported!");
				}
				filterModel.setParams(new String[] { likeParam });
			} else {
				throw new IllegalArgumentException(
						"the <like> filter requires either a [params] or [param] attribute!");
			}
			parseLikeAttributes(filterModel, filter);
		} else if (!filter.hasAttribute("params")) {
			filterModel.setParams(new String[] { "*" });
		} else {
			filterModel.setParams(
					StringUtil.trimArray(filter.getAttribute("params").toLowerCase(Locale.ROOT).split("\\,")));
		}
		// equals\any\not-any等类型
		if (filter.hasAttribute("value")) {
			filterModel.setValues(
					StringUtil.splitExcludeSymMark(filter.getAttribute("value"), ",", SqlToyConstants.filters));
		} else if (filter.hasAttribute("start-value") && filter.hasAttribute("end-value")) {
			filterModel
					.setValues(new String[] { filter.getAttribute("start-value"), filter.getAttribute("end-value") });
		}
		// 解析to-date 的加减操作
		if (filter.hasAttribute("increment-time")) {
			filterModel.setIncrementTime(clearParamSign(filter.getAttribute("increment-time")));
		} // 兼容老版本
		else if (filter.hasAttribute("increment-days")) {
			filterModel.setIncrementTime(clearParamSign(filter.getAttribute("increment-days")));
		}
		boolean timeUnitMatched = !filter.hasAttribute("increment-unit");
		if (filter.hasAttribute("increment-unit")) {
			TimeUnit parsedTimeUnit = parseTimeUnit(filter.getAttribute("increment-unit"));
			if (parsedTimeUnit != null) {
				filterModel.setTimeUnit(parsedTimeUnit);
				timeUnitMatched = true;
			}
		}
		// to-date filter
		if (filter.hasAttribute("format")) {
			String fmt = filter.getAttribute("format");
			// 规整toDate的格式
			if ("first_day".equalsIgnoreCase(fmt) || "first_month_day".equalsIgnoreCase(fmt)) {
				filterModel.setFormat("FIRST_OF_MONTH");
			} else if ("last_day".equalsIgnoreCase(fmt) || "last_month_day".equalsIgnoreCase(fmt)) {
				filterModel.setFormat("LAST_OF_MONTH");
			} else if ("first_year_day".equalsIgnoreCase(fmt)) {
				filterModel.setFormat("FIRST_OF_YEAR");
			} else if ("last_year_day".equalsIgnoreCase(fmt)) {
				filterModel.setFormat("LAST_OF_YEAR");
			} else if ("first_quarter_day".equalsIgnoreCase(fmt) || "first_day_of_quarter".equalsIgnoreCase(fmt)) {
				filterModel.setFormat("FIRST_OF_QUARTER");
			} else if ("last_quarter_day".equalsIgnoreCase(fmt) || "last_day_of_quarter".equalsIgnoreCase(fmt)) {
				filterModel.setFormat("LAST_OF_QUARTER");
			} else if ("first_week_day".equalsIgnoreCase(fmt)) {
				filterModel.setFormat("FIRST_OF_WEEK");
			} else if ("last_week_day".equalsIgnoreCase(fmt)) {
				filterModel.setFormat("LAST_OF_WEEK");
			} else {
				filterModel.setFormat(fmt);
			}
		}
		// to-date 中设置type类型
		if (filter.hasAttribute("type")) {
			filterModel.setType(filter.getAttribute("type").toLowerCase(Locale.ROOT));
		}
		// remove-null 中设置remove-blank
		if (filter.hasAttribute("remove-blank")) {
			filterModel.setRemoveBlank(Boolean.parseBoolean(filter.getAttribute("remove-blank")));
		}
		// regex(replace filter)
		if (filter.hasAttribute("regex")) {
			filterModel.setRegex(filter.getAttribute("regex"));
		}
		// 用于replace 转换器,设置是否是替换首个匹配的字符
		if (filter.hasAttribute("is-first")) {
			filterModel.setFirst(Boolean.parseBoolean(filter.getAttribute("is-first")));
		}
		// 用于to-in-arg
		if (filter.hasAttribute("single-quote")) {
			filterModel.setSingleQuote(Boolean.parseBoolean(filter.getAttribute("single-quote")));
		}
		// 用于to-string
		if (filter.hasAttribute("add-quote")) {
			filterModel.setAddQuote(filter.getAttribute("add-quote").toLowerCase(Locale.ROOT));
		}
		// 分割符号
		if (filter.hasAttribute("split-sign")) {
			filterModel.setSplit(filter.getAttribute("split-sign"));
		} else if (filter.hasAttribute("split")) {
			filterModel.setSplit(filter.getAttribute("split"));
		}
		// 互斥型和决定性(primary)filter的参数
		if (filter.hasAttribute("excludes")) {
			String[] excludeParams = filter.getAttribute("excludes").toLowerCase(Locale.ROOT).split("\\,");
			for (String excludeParam : excludeParams) {
				filterModel.addExclude(excludeParam.trim());
			}
		}
		// exclusive 和primary filter、cache-arg 专用参数
		if (filter.hasAttribute("param")) {
			filterModel.setParam(filter.getAttribute("param").toLowerCase(Locale.ROOT));
		}
		// update 2026-12-24 date_diff 必须恰两个源日期参数(params)+一个目标参数(param),解析期响亮校验
		if ("date_diff".equals(filterModel.getFilterType())) {
			if (filterModel.getParams() == null || filterModel.getParams().length != 2
					|| StringUtil.isBlank(filterModel.getParam())) {
				throw new IllegalArgumentException(
						"the <date-diff> filter requires [params=\"dateParam1,dateParam2\"] (exactly two) and [param=\"targetParam\"]!");
			}
			// update 2026-12-25 目标不得为源之一:否则差值覆盖源值,污染后续filter与装配
			for (String src : filterModel.getParams()) {
				if (filterModel.getParam().equalsIgnoreCase(src)) {
					throw new IllegalArgumentException("the <date-diff> filter target param [" + filterModel.getParam()
							+ "] must not be one of its source params [" + String.join(",", filterModel.getParams())
							+ "]!");
				}
			}
			// update 2026-12-25 显式increment-unit拼写错误不得静默回退DAYS
			if (!timeUnitMatched) {
				throw new IllegalArgumentException("the <date-diff> filter has unsupported [increment-unit=\""
						+ filter.getAttribute("increment-unit")
						+ "\"], supported values: days/hours/minutes/seconds/milliseconds/months/years (singular or plural, case-insensitive)!");
			}
		}

		// 给r-like/l-like 在拼接%号时补充额外的字符(2026-09-09)
		if (filter.hasAttribute("append-str")) {
			filterModel.setAppendStr(filter.getAttribute("append-str"));
		}
		if (isLike && "both".equals(filterModel.getLikeMode()) && StringUtil.isNotBlank(filterModel.getAppendStr())) {
			throw new IllegalArgumentException("the <like> filter does not support [append-str] when mode is [both]!");
		}
		// <cache-arg param="" cache-name="" cache-type="" alias-name="">
		// <filter compare-param="" cache-index=""/>
		// </cache-arg>
		if (filter.hasAttribute("cache-name")) {
			sqlToyConfig.addCacheArgParam(filterModel.getParam());
			filterModel.setCacheName(filter.getAttribute("cache-name"));
			if (filter.hasAttribute("cache-type")) {
				filterModel.setCacheType(filter.getAttribute("cache-type"));
			}
			// 是否优先判断相等
			if (filter.hasAttribute("prior-match-equal")) {
				filterModel.setPriorMatchEqual(Boolean.parseBoolean(filter.getAttribute("prior-match-equal")));
			}
			if (filter.hasAttribute("cache-key-index")) {
				filterModel.setCacheKeyIndex(Integer.parseInt(filter.getAttribute("cache-key-index")));
			}
			if (filter.hasAttribute("cache-mapping-max")) {
				filterModel.setCacheMappingMax(Integer.parseInt(filter.getAttribute("cache-mapping-max")));
				// sql in a参数量不能超过1000
				if (filterModel.getCacheMappingMax() > SqlToyConstants.SQL_IN_MAX) {
					filterModel.setCacheMappingMax(SqlToyConstants.SQL_IN_MAX);
				}
			}
			if (filter.hasAttribute("cache-mapping-indexes")) {
				String[] cacheIndexes = StringUtil.trimArray(filter.getAttribute("cache-mapping-indexes").split("\\,"));
				int[] mappingIndexes = new int[cacheIndexes.length];
				for (int i = 0; i < cacheIndexes.length; i++) {
					mappingIndexes[i] = Integer.parseInt(cacheIndexes[i]);
				}
				filterModel.setCacheMappingIndexes(mappingIndexes);
			}
			if (filter.hasAttribute("alias-name")) {
				filterModel.setAliasName(filter.getAttribute("alias-name").toLowerCase(Locale.ROOT));
				// 并入全参名只为给匹配结果留出参数位;别名是否为 sql 自身声明的参数在执行期由
				// ParamFilterProcessor.filterCache 按 sqlToyConfig.getParamsName()
				// 校验(2026-12-17)
				sqlToyConfig.addCacheArgParam(filterModel.getAliasName());
			}
			// 缓存过滤未匹配上赋予的默认值
			if (filter.hasAttribute("cache-not-matched-value")) {
				filterModel.setCacheNotMatchedValue(filter.getAttribute("cache-not-matched-value"));
			}
			// 缓存过滤未匹配上，返回检索词自身
			if (filter.hasAttribute("unmatched-return-self")) {
				filterModel.setCacheNotMatchedReturnSelf(
						Boolean.parseBoolean(filter.getAttribute("unmatched-return-self")));
			}
			// 缓存缺失/匹配异常策略:fail-fast(默认抛异常)/tighten(置空匹配收紧条件)
			if (filter.hasAttribute("fail-policy")) {
				filterModel.setCacheFailPolicy(filter.getAttribute("fail-policy"));
			} else if (filter.hasAttribute("cache-fail-policy")) {
				// 兼容旧草案属性名
				filterModel.setCacheFailPolicy(filter.getAttribute("cache-fail-policy"));
			}
			// 针对缓存的二级过滤,比如员工信息的缓存,过滤机构是当前人授权的
			NodeList nodeList = filter.getElementsByTagName(local.concat("filter"));
			if (nodeList.getLength() > 0) {
				CacheFilterModel[] cacheFilterModels = new CacheFilterModel[nodeList.getLength()];
				Element cacheFilter;
				String compareParam;
				String split;
				for (int i = 0; i < nodeList.getLength(); i++) {
					cacheFilter = (Element) nodeList.item(i);
					CacheFilterModel cacheFilterModel = new CacheFilterModel();
					// 对比列
					cacheFilterModel.setCacheIndex(Integer.parseInt(cacheFilter.getAttribute("cache-index")));
					// 对比条件参数(有可能本身就是一个值)
					compareParam = cacheFilter.getAttribute("compare-param").toLowerCase(Locale.ROOT);
					// 纯粹的一个数值集合
					if (cacheFilter.hasAttribute("split-sign")) {
						split = cacheFilter.getAttribute("split-sign");
						cacheFilterModel.setCompareValues(StringUtil.splitRegex(compareParam, split, true));
					} else if (cacheFilter.hasAttribute("split")) {
						split = cacheFilter.getAttribute("split");
						cacheFilterModel.setCompareValues(StringUtil.splitRegex(compareParam, split, true));
					} else {
						cacheFilterModel.setCompareParam(compareParam);
						// 非数字，如是参数名称，加入到arg中，便于统一提取参数属性对应的值
						if (!NumberUtil.isNumber(compareParam) && !"true".equals(compareParam)
								&& !"false".equals(compareParam)) {
							sqlToyConfig.addCacheArgParam(compareParam);
						}
					}
					if (cacheFilter.hasAttribute("compare-type")) {
						cacheFilterModel
								.setCompareType(cacheFilter.getAttribute("compare-type").toLowerCase(Locale.ROOT));
					}
					cacheFilterModels[i] = cacheFilterModel;
				}
				filterModel.setCacheFilters(cacheFilterModels);
			}
		}
		// exclusive 排他性filter 当条件成立时需要修改的参数(即排斥的参数)
		if (filter.hasAttribute("set-params")) {
			filterModel.setUpdateParams(
					StringUtil.trimArray(filter.getAttribute("set-params").toLowerCase(Locale.ROOT).split("\\,")));
		} else if (filter.hasAttribute("exclusive-params")) {
			filterModel.setUpdateParams(StringUtil
					.trimArray(filter.getAttribute("exclusive-params").toLowerCase(Locale.ROOT).split("\\,")));
		}
		// exclusive 排他性filter 对排斥的参数设置的值(默认置为null)
		if (filter.hasAttribute("set-value")) {
			filterModel.setUpdateValue(filter.getAttribute("set-value"));
		}
		// add 2022-2-10 for clone filter
		if (filter.hasAttribute("as-param")) {
			filterModel.setUpdateParams(new String[] { filter.getAttribute("as-param") });
		}
		// exclusive 排他性filter 条件成立的对比方式
		if (filter.hasAttribute("compare-type")) {
			String compareType = filter.getAttribute("compare-type");
			if ("eq".equals(compareType) || "==".equals(compareType) || "equals".equals(compareType)
					|| "=".equals(compareType)) {
				filterModel.setCompareType("==");
			} else if ("neq".equals(compareType) || "<>".equals(compareType) || "!=".equals(compareType)
					|| "ne".equals(compareType)) {
				filterModel.setCompareType("<>");
			} else if (">".equals(compareType) || "gt".equals(compareType) || "more".equals(compareType)) {
				filterModel.setCompareType(">");
			} else if (">=".equals(compareType) || "gte".equals(compareType) || "ge".equals(compareType)) {
				filterModel.setCompareType(">=");
			} else if ("<".equals(compareType) || "lt".equals(compareType) || "less".equals(compareType)) {
				filterModel.setCompareType("<");
			} else if ("<=".equals(compareType) || "lte".equals(compareType) || "le".equals(compareType)) {
				filterModel.setCompareType("<=");
			} else if ("between".equals(compareType)) {
				filterModel.setCompareType("between");
			} else if ("any".equals(compareType) || "in".equals(compareType)) {
				filterModel.setCompareType("any");
			}
		}
		// exclusive 排他性filter 条件成立的对比值
		if (filter.hasAttribute("compare-values")) {
			String compareValue = filter.getAttribute("compare-values");
			if (compareValue.indexOf(";") != -1) {
				filterModel.setCompareValues(StringUtil.trimArray(compareValue.split("\\;")));
			} else {
				filterModel.setCompareValues(StringUtil.trimArray(compareValue.split("\\,")));
			}
		}
		// 数据类型
		if (filter.hasAttribute("data-type")) {
			filterModel.setDataType(filter.getAttribute("data-type").toLowerCase(Locale.ROOT));
		}
		// default 功能中设置数组
		if (filter.hasAttribute("is-array")) {
			filterModel.setIsArray(Boolean.parseBoolean(filter.getAttribute("is-array")));
		}
		// sql注入验证等级
		if (filter.hasAttribute("level")) {
			if (filterModel.getFilterType().equals("sql-injection")) {
				filterModel.setSqlInjectionLevel(
						SqlInjectionLevel.valueOf(filter.getAttribute("level").toUpperCase(Locale.ROOT)));
			}
		}
	}

	/**
	 * update 2026-11-13 解析新&lt;like&gt;元素的mode/escape-mode/escape-percent
	 */
	private static void parseLikeAttributes(ParamFilterModel filterModel, Element filter) {
		if (filter.hasAttribute("mode")) {
			String mode = filter.getAttribute("mode").trim().toLowerCase(Locale.ROOT);
			if ("contains".equals(mode)) {
				mode = "both";
			} else if ("suffix".equals(mode)) {
				mode = "left";
			} else if ("prefix".equals(mode)) {
				mode = "right";
			}
			if (!"both".equals(mode) && !"left".equals(mode) && !"right".equals(mode)) {
				throw new IllegalArgumentException(
						"the <like> filter mode must be one of [both,left,right,contains,prefix,suffix], but was ["
								+ filter.getAttribute("mode") + "]!");
			}
			filterModel.setLikeMode(mode);
		}
		if (filter.hasAttribute("escape-mode")) {
			String escapeMode = filter.getAttribute("escape-mode").trim().toLowerCase(Locale.ROOT);
			if (!"raw".equals(escapeMode) && !"legacy".equals(escapeMode)) {
				throw new IllegalArgumentException(
						"the <like> filter escape-mode must be one of [raw,legacy], but was ["
								+ filter.getAttribute("escape-mode") + "]!");
			}
			filterModel.setLikeEscapeMode(escapeMode);
		}
		if (filter.hasAttribute("escape-percent")) {
			String escapePercent = filter.getAttribute("escape-percent").trim().toLowerCase(Locale.ROOT);
			if (!"true".equals(escapePercent) && !"false".equals(escapePercent)) {
				throw new IllegalArgumentException(
						"the <like> filter escape-percent must be [true] or [false], but was ["
								+ filter.getAttribute("escape-percent") + "]!");
			}
			filterModel.setLikeEscapePercent(Boolean.parseBoolean(escapePercent));
		}
	}

	private static boolean isLikeWildcardParams(String[] params) {
		for (String param : params) {
			if ("*".equals(param)) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasBlankLikeParam(String[] params) {
		for (String param : params) {
			if (StringUtil.isBlank(param)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * 解析翻译器
	 * 
	 * @param sqlToyConfig
	 * @param translates
	 */
	public static void parseTranslate(SqlToyConfig sqlToyConfig, NodeList translates) {
		if (translates == null || translates.getLength() == 0) {
			return;
		}
		// 翻译器
		HashMap<String, FieldTranslate> translateMap = new HashMap<String, FieldTranslate>();
		String cacheType;
		String cacheName;
		String[] columns;
		Integer[] cacheIndexs;
		String[] cacheIndexStr;
		String uncachedTemplate;
		// 为mongo和elastic模式提供备用
		String[] aliasNames;
		// 分隔表达式
		String splitRegex = null;
		// 对应split重新连接的字符
		String linkSign = ",";
		boolean hasLink = false;
		Element translate;
		String where = null;
		String splitSign = null;
		for (int k = 0; k < translates.getLength(); k++) {
			translate = (Element) translates.item(k);
			hasLink = false;
			where = null;
			cacheName = translate.getAttribute("cache");
			// 具体的缓存子分类，如数据字典类别
			if (translate.hasAttribute("cache-type")) {
				cacheType = translate.getAttribute("cache-type").trim();
			} else {
				cacheType = null;
			}
			// 已经小写
			columns = StringUtil.trimArray(translate.getAttribute("columns").toLowerCase(Locale.ROOT).split("\\,"));
			aliasNames = null;
			uncachedTemplate = null;
			if (translate.hasAttribute("undefine-template")) {
				uncachedTemplate = translate.getAttribute("undefine-template");
			} else if (translate.hasAttribute("uncached-template")) {
				uncachedTemplate = translate.getAttribute("uncached-template");
			} else if (translate.hasAttribute("uncached")) {
				uncachedTemplate = translate.getAttribute("uncached");
			}
			// add 2024-12-28 增加条件判断
			if (translate.hasAttribute("where")) {
				where = translate.getAttribute("where");
			}
			splitSign = null;
			// 每个translate元素独立判定split配置:不重置会继承上一个元素的残留,
			// 导致后续无split配置的translate被错误地按分隔符拆分翻译
			splitRegex = null;
			linkSign = ",";
			if (translate.hasAttribute("split-sign")) {
				splitSign = "split-sign";
			} else if (translate.hasAttribute("split-regex")) {
				splitSign = "split-regex";
			} else if (translate.hasAttribute("split")) {
				splitSign = "split";
			}
			if (null != splitSign) {
				splitRegex = translate.getAttribute(splitSign);
				if (translate.hasAttribute("link-sign")) {
					linkSign = translate.getAttribute("link-sign");
					hasLink = true;
				}
				// 正则转化
				if (",".equals(splitRegex) || "，".equals(splitRegex)) {
					splitRegex = "\\,";
				} else if (";".equals(splitRegex) || "；".equals(splitRegex)) {
					splitRegex = "\\;";
					if (!hasLink) {
						linkSign = ";";
					}
				} else if ("、".equals(splitRegex)) {
					splitRegex = "\\、";
				} else if ("->".equals(splitRegex)) {
					splitRegex = "\\-\\>";
					if (!hasLink) {
						linkSign = "->";
					}
				}
			}
			// 使用alias时只能针对单列处理
			if (translate.hasAttribute("alias-name")) {
				aliasNames = StringUtil
						.trimArray(translate.getAttribute("alias-name").toLowerCase(Locale.ROOT).split("\\,"));
			} else if (translate.hasAttribute("original-columns")) {
				aliasNames = StringUtil
						.trimArray(translate.getAttribute("original-columns").toLowerCase(Locale.ROOT).split("\\,"));
			}
			// 翻译key对应value的在缓存数组中对应的列
			cacheIndexs = null;
			if (translate.hasAttribute("cache-indexs")) {
				cacheIndexStr = StringUtil.trimArray(translate.getAttribute("cache-indexs").split("\\,"));
				cacheIndexs = new Integer[cacheIndexStr.length];
				for (int i = 0; i < cacheIndexStr.length; i++) {
					cacheIndexs[i] = Integer.parseInt(cacheIndexStr[i]);
				}
			} // 兼容参数命名
			else if (translate.hasAttribute("cache-indexes")) {
				cacheIndexStr = StringUtil.trimArray(translate.getAttribute("cache-indexes").split("\\,"));
				cacheIndexs = new Integer[cacheIndexStr.length];
				for (int i = 0; i < cacheIndexStr.length; i++) {
					cacheIndexs[i] = Integer.parseInt(cacheIndexStr[i]);
				}
			}
			// cache-indexs配置为1等同于未配置(TranslateExtend默认index=1,即默认取缓存第2列),归一为null
			if (cacheIndexs != null && cacheIndexs.length == 1 && cacheIndexs[0] == 1) {
				cacheIndexs = null;
			}
			if (cacheIndexs == null || cacheIndexs.length == columns.length) {
				for (int i = 0; i < columns.length; i++) {
					Translate translateModel = new Translate(cacheName);
					// 小写
					translateModel.setColumn(columns[i]);
					translateModel
							.setAlias((aliasNames == null || aliasNames.length <= i) ? columns[i] : aliasNames[i]);
					translateModel.setCacheType(cacheType);
					translateModel.setSplitRegex(splitRegex);
					translateModel.setLinkSign(linkSign);
					// 解析where逻辑表达式
					parseTranslateWhere(translateModel, where);
					if (uncachedTemplate != null) {
						// 统一未匹配中的通配符号为${value}
						translateModel.setUncached(
								uncachedTemplate.replaceAll("(?i)\\$?\\{\\s*key\\s*\\}", "\\$\\{value\\}"));
					}
					if (cacheIndexs != null) {
						if (i < cacheIndexs.length - 1) {
							translateModel.setIndex(cacheIndexs[i]);
						} else {
							translateModel.setIndex(cacheIndexs[cacheIndexs.length - 1]);
						}
					}
					// column 已经小写
					if (translateMap.containsKey(translateModel.getExtend().column)) {
						FieldTranslate translateAry = translateMap.get(translateModel.getExtend().column);
						translateAry.put(translateModel);
					} else {
						FieldTranslate fieldTranslate = new FieldTranslate();
						fieldTranslate.colName = translateModel.getExtend().column;
						fieldTranslate.put(translateModel);
						translateMap.put(translateModel.getExtend().column, fieldTranslate);
					}
				}
			} else if (cacheIndexs != null && cacheIndexs.length != columns.length) {
				logger.warn(
						"translate config exception for sqlId:{} cache:{}: the count of columns({}) does not match the count of cache-indexs({}), they must be the same!",
						sqlToyConfig.getId(), cacheName, columns.length, cacheIndexs.length);
			}
		}
		sqlToyConfig.setTranslateMap(translateMap);
	}

	/**
	 * 解析translate中的where表达式(field==xx 或 field in (A,B) 形式)
	 * 
	 * @param translate
	 * @param whereStr
	 */
	public static void parseTranslateWhere(Translate translate, String whereStr) {
		if (StringUtil.isBlank(whereStr)) {
			return;
		}
		String where = whereStr.trim().toLowerCase(Locale.ROOT);
		// 规范一下in 和 out的格式，统一分割方式
		where = where.replace(" in(", " in (").replace(" out(", " out (");
		// 对比列
		String compareColumn = null;
		// 对比类型(eq\neq\in\out 四种)
		String compareType = "eq";
		// 对比的值
		String[] compareValues = null;
		for (int i = 0; i < WHERE_COMPARE.length; i++) {
			if (where.indexOf(WHERE_COMPARE[i]) != -1) {
				compareType = WHERE_COMPARE_TYPES[i];
				String[] params = where.split(WHERE_SPLIT_REGEX[i]);
				compareColumn = params[0].replace("${", "").replace("{", "").replace("}", "").trim();
				// 去除括号、单引号
				compareValues = StringUtil.trimArray(
						params[1].replace("(", "").replace(")", "").replace("'", "").replace("\"", "").split("\\,"));
				break;
			}
		}
		// 列必须有值
		if (StringUtil.isNotBlank(compareColumn) && compareValues != null && compareValues.length > 0) {
			translate.setCompareColumn(compareColumn);
			translate.setCompareType(compareType);
			translate.setCompareValues(compareValues);
		}
	}

	/**
	 * 解析Link 查询
	 * 
	 * @param sqlToyConfig
	 * @param linkNode
	 * @param local
	 */
	private static void parseLink(SqlToyConfig sqlToyConfig, NodeList linkNode, String local) {
		if (linkNode == null || linkNode.getLength() == 0) {
			return;
		}
		Element link = (Element) linkNode.item(0);
		LinkModel linkModel = new LinkModel();
		// update 2020-09-07 增加支持多列场景(兼容旧的模式)
		if (link.hasAttribute("column")) {
			linkModel.setColumns(StringUtil.trimArray(link.getAttribute("column").split("\\,")));
		} else if (link.hasAttribute("columns")) {
			linkModel.setColumns(StringUtil.trimArray(link.getAttribute("columns").split("\\,")));
		}
		// update 2021-10-15 支持多列(id-columns/group-columns/id-column)
		if (link.hasAttribute("id-columns")) {
			linkModel.setGroupColumns(StringUtil.trimArray(link.getAttribute("id-columns").split("\\,")));
		} else if (link.hasAttribute("group-columns")) {
			linkModel.setGroupColumns(StringUtil.trimArray(link.getAttribute("group-columns").split("\\,")));
		} else if (link.hasAttribute("id-column")) {
			linkModel.setGroupColumns(StringUtil.trimArray(link.getAttribute("id-column").split("\\,")));
		}
		if (link.hasAttribute("sign")) {
			linkModel.setSign(link.getAttribute("sign"));
		} else if (link.hasAttribute("result-type")
				&& (linkModel.getColumns() != null && linkModel.getColumns().length == 1)) {
			String resultType = link.getAttribute("result-type");
			if (resultType.equalsIgnoreCase("LIST")) {
				linkModel.setResultType(1);
			} else if (resultType.equalsIgnoreCase("ARRAY")) {
				linkModel.setResultType(2);
			} else if (resultType.equalsIgnoreCase("SET") || resultType.equalsIgnoreCase("HASHSET")) {
				linkModel.setResultType(3);
			}
		}
		if (link.hasAttribute("distinct")) {
			linkModel.setDistinct(Boolean.parseBoolean(link.getAttribute("distinct")));
		}
		NodeList nodeList = link.getElementsByTagName(local.concat("decorate"));
		if (nodeList.getLength() > 0) {
			Element decorateElt = (Element) nodeList.item(0);
			if (decorateElt.hasAttribute("align")) {
				linkModel.setDecorateAlign(decorateElt.getAttribute("align").toLowerCase(Locale.ROOT));
			}
			linkModel.setDecorateAppendChar(decorateElt.getAttribute("char"));
			linkModel.setDecorateSize(Integer.parseInt(decorateElt.getAttribute("size")));
		}
		sqlToyConfig.setLinkModel(linkModel);
	}

	/**
	 * 解析对结果字段类型为日期、数字格式化处理配置
	 * 
	 * @param sqlToyConfig
	 * @param dfElts
	 * @param nfElts
	 */
	private static void parseFormat(SqlToyConfig sqlToyConfig, NodeList dfElts, NodeList nfElts) {
		List<FormatModel> formatModels = new ArrayList<FormatModel>();
		if (dfElts != null && dfElts.getLength() > 0) {
			Element df;
			for (int i = 0; i < dfElts.getLength(); i++) {
				df = (Element) dfElts.item(i);
				String[] columns = StringUtil
						.trimArray(df.getAttribute("columns").toLowerCase(Locale.ROOT).split("\\,"));
				String format = df.hasAttribute("format") ? df.getAttribute("format") : "yyyy-MM-dd";
				String locale = df.hasAttribute("locale") ? df.getAttribute("locale") : null;
				// 含英文月份/星期符号(MMM、EEE系列)的格式在locale缺失时默认英文区域,
				// 避免默认区域(如中文)将"MMM d, yyyy"输出成"8月 18, 2026"
				if (locale == null && (format.toUpperCase(Locale.ROOT).contains("MMM")
						|| format.toUpperCase(Locale.ROOT).contains("EEE"))) {
					locale = "en";
				}
				for (String col : columns) {
					FormatModel formatModel = new FormatModel();
					formatModel.setColumn(col);
					formatModel.setType(1);
					formatModel.setFormat(format);
					formatModel.setLocale(SqlToyConstants.convertLocale(locale));
					formatModels.add(formatModel);
				}
			}
		}
		if (nfElts != null && nfElts.getLength() > 0) {
			Element nf;
			for (int i = 0; i < nfElts.getLength(); i++) {
				nf = (Element) nfElts.item(i);
				String[] columns = StringUtil
						.trimArray(nf.getAttribute("columns").toLowerCase(Locale.ROOT).split("\\,"));
				String format = nf.hasAttribute("format") ? nf.getAttribute("format") : "capital";
				String roundStr = nf.hasAttribute("roundingMode")
						? nf.getAttribute("roundingMode").toUpperCase(Locale.ROOT)
						: null;
				// update 2026-4-30 兼容新的参数名称(rounding-mode)
				if (nf.hasAttribute("rounding-mode")) {
					roundStr = nf.getAttribute("rounding-mode").toUpperCase(Locale.ROOT);
				}
				String locale = nf.hasAttribute("locale") ? nf.getAttribute("locale") : null;
				// 币种单位,仅对capital-en等英文金额格式生效,输出票据标准格式(如:SAY US DOLLARS ONE THOUSAND ONLY)
				String currency = nf.hasAttribute("currency") ? nf.getAttribute("currency") : null;
				RoundingMode roundMode = convertRoundingMode(roundStr);
				for (String col : columns) {
					FormatModel formatModel = new FormatModel();
					formatModel.setColumn(col);
					formatModel.setRoundingMode(roundMode);
					formatModel.setType(2);
					formatModel.setFormat(format);
					formatModel.setLocale(SqlToyConstants.convertLocale(locale));
					formatModel.setCurrency(currency);
					formatModels.add(formatModel);
				}
			}
		}
		sqlToyConfig.setFormatModels(formatModels);
	}

	/**
	 * 解析对sqltoy查询结果的计算处理逻辑定义(包含:旋转、汇总等)
	 * 
	 * @param sqlToyConfig
	 * @param sqlElt
	 * @param local
	 * @throws Exception
	 */
	private static void parseCalculator(SqlToyConfig sqlToyConfig, Element sqlElt, String local) throws Exception {
		NodeList elements = sqlElt.getChildNodes();
		Element elt;
		String eltName;
		List resultProcessor = new ArrayList();
		for (int i = 0; i < elements.getLength(); i++) {
			if (elements.item(i).getNodeType() == Node.ELEMENT_NODE) {
				elt = (Element) elements.item(i);
				eltName = elt.getNodeName();
				// 旋转(只能进行一次旋转)
				if (eltName.equals(local.concat("pivot"))) {
					PivotModel pivotModel = new PivotModel();
					if (elt.hasAttribute("group-columns")) {
						pivotModel.setGroupCols(StringUtil
								.trimArray(elt.getAttribute("group-columns").toLowerCase(Locale.ROOT).split("\\,")));
					}
					if (elt.hasAttribute("category-columns")) {
						pivotModel.setCategoryCols(StringUtil
								.trimArray(elt.getAttribute("category-columns").toLowerCase(Locale.ROOT).split("\\,")));
					}
					if (elt.hasAttribute("category-sql")) {
						pivotModel.setCategorySql(elt.getAttribute("category-sql"));
					}
					String[] startEndCols = new String[2];
					startEndCols[0] = elt.getAttribute("start-column").toLowerCase(Locale.ROOT);
					if (elt.hasAttribute("end-column")) {
						startEndCols[1] = elt.getAttribute("end-column").toLowerCase(Locale.ROOT);
					} else {
						startEndCols[1] = startEndCols[0];
					}
					if (elt.hasAttribute("default-value")) {
						String defaultValue = elt.getAttribute("default-value");
						if (elt.hasAttribute("default-type")) {
							String defaultType = elt.getAttribute("default-type").toLowerCase(Locale.ROOT);
							pivotModel.setDefaultValue(XMLUtil.convertType(defaultValue, defaultType));
						} else {
							pivotModel.setDefaultValue(defaultValue);
						}
					}
					pivotModel.setStartEndCols(startEndCols);
					resultProcessor.add(pivotModel);
				} // 列转行
				else if (eltName.equals(local.concat("unpivot"))) {
					UnpivotModel unpivotModel = new UnpivotModel();
					XMLUtil.setAttributes(elt, unpivotModel);
					if (unpivotModel.getColumnsToRows().length > 1) {
						// 2022-5-9 支持多组旋转(统一分组符号)
						String cols = elt.getAttribute("columns-to-rows").trim().replace("[", "{").replace("]", "}");
						unpivotModel.setColumnsToRows(StringUtil.splitExcludeSymMark(cols, ",", filters));
						if (cols.startsWith("{") && cols.endsWith("}")) {
							unpivotModel.setGroupSize(unpivotModel.getColumnsToRows().length);
							// 替换掉分组符号
							String[] colsToRows = unpivotModel.getColumnsToRows();
							for (int t = 0; t < unpivotModel.getGroupSize(); t++) {
								colsToRows[t] = colsToRows[t].replace("{", "").replace("}", "").trim();
							}
							unpivotModel.setColumnsToRows(colsToRows);
						}
						resultProcessor.add(unpivotModel);
					}
				}
				// 汇总合计
				else if (eltName.equals(local.concat("summary"))) {
					SummaryModel summaryModel = new SummaryModel();
					// 是否逆向汇总
					if (elt.hasAttribute("reverse")) {
						summaryModel.setReverse(Boolean.parseBoolean(elt.getAttribute("reverse")));
					}
					// 是否已经完成数据分组组织(默认为true)
					if (elt.hasAttribute("has-grouped")) {
						summaryModel.setHasGrouped(Boolean.parseBoolean(elt.getAttribute("has-grouped")));
					}
					// 汇总合计涉及的列
					if (elt.hasAttribute("sum-columns")) {
						summaryModel.setSumColumns(elt.getAttribute("sum-columns").toLowerCase(Locale.ROOT));
					} else if (elt.hasAttribute("columns")) {
						summaryModel.setSumColumns(elt.getAttribute("columns").toLowerCase(Locale.ROOT));
					}
					// 计算平均值的列
					if (elt.hasAttribute("average-columns")) {
						summaryModel.setAveColumns(elt.getAttribute("average-columns").toLowerCase(Locale.ROOT));
					}
					// 保留小数点位数(2022-2-23 扩展成数组，便于给不同平均值列设置不同的小数位)
					if (elt.hasAttribute("average-radix-sizes")) {
						summaryModel
								.setRadixSize(trimParamsToInt(elt.getAttribute("average-radix-sizes").split("\\,")));
					} else if (elt.hasAttribute("radix-size")) {
						summaryModel.setRadixSize(trimParamsToInt(elt.getAttribute("radix-size").split("\\,")));
					}
					if (elt.hasAttribute("average-rounding-modes")) {
						String[] roundingModeAry = StringUtil.trimArray(
								elt.getAttribute("average-rounding-modes").toUpperCase(Locale.ROOT).split("\\,"));
						RoundingMode[] roudingModes = new RoundingMode[roundingModeAry.length];
						for (int k = 0; k < roundingModeAry.length; k++) {
							roudingModes[k] = convertRoundingMode(roundingModeAry[k]);
						}
						summaryModel.setRoundingModes(roudingModes);
					}
					// 汇总所在位置
					if (elt.hasAttribute("sum-site")) {
						summaryModel.setSumSite(elt.getAttribute("sum-site"));
					}
					// sum和average值左右拼接时的连接字符串
					if (elt.hasAttribute("link-sign")) {
						summaryModel.setLinkSign(elt.getAttribute("link-sign"));
					}
					// 求平均时是否过滤掉null的记录
					if (elt.hasAttribute("average-skip-null")) {
						summaryModel.setAveSkipNull(Boolean.parseBoolean(elt.getAttribute("average-skip-null")));
					}
					// 单行数据是否需要进行分组汇总计算
					if (elt.hasAttribute("skip-single-row")) {
						summaryModel.setSkipSingleRow(Boolean.parseBoolean(elt.getAttribute("skip-single-row")));
					}
					NodeList nodeList = elt.getElementsByTagName(local.concat("global"));
					List<SummaryGroupMeta> groupMetaList = new ArrayList<SummaryGroupMeta>();
					// 全局汇总
					if (nodeList.getLength() > 0) {
						SummaryGroupMeta globalMeta = new SummaryGroupMeta();
						Element globalSummary = (Element) nodeList.item(0);
						if (globalSummary.hasAttribute("label-column")) {
							globalMeta.setLabelColumn(
									globalSummary.getAttribute("label-column").toLowerCase(Locale.ROOT));
						}
						if (globalSummary.hasAttribute("average-label")) {
							globalMeta.setAverageTitle(globalSummary.getAttribute("average-label"));
						}
						// 汇总分组列
						if (globalSummary.hasAttribute("group-column")) {
							globalMeta.setGroupColumn(
									globalSummary.getAttribute("group-column").toLowerCase(Locale.ROOT));
						}
						if (globalSummary.hasAttribute("sum-label")) {
							globalMeta.setSumTitle(globalSummary.getAttribute("sum-label"));
						}
						if (globalSummary.hasAttribute("reverse")) {
							globalMeta.setGlobalReverse(Boolean.parseBoolean(globalSummary.getAttribute("reverse")));
						}
						if (summaryModel.isReverse()) {
							globalMeta.setGlobalReverse(false);
						}
						groupMetaList.add(globalMeta);
					}
					// 分组汇总
					nodeList = elt.getElementsByTagName(local.concat("group"));
					if (nodeList.getLength() > 0) {
						Element groupElt;
						for (int j = 0; j < nodeList.getLength(); j++) {
							groupElt = (Element) nodeList.item(j);
							SummaryGroupMeta groupMeta = new SummaryGroupMeta();
							groupMeta.setGroupColumn(groupElt.getAttribute("group-column").toLowerCase(Locale.ROOT));
							if (groupElt.hasAttribute("average-label")) {
								groupMeta.setAverageTitle(groupElt.getAttribute("average-label"));
							}
							if (groupElt.hasAttribute("sum-label")) {
								groupMeta.setSumTitle(groupElt.getAttribute("sum-label"));
							}
							if (groupElt.hasAttribute("label-column")) {
								groupMeta.setLabelColumn(groupElt.getAttribute("label-column"));
							}
							// 分组排序
							// order-column="" order-way="desc|asc" order-with-sum="true"
							if (groupElt.hasAttribute("order-column")) {
								groupMeta.setOrderColumn(groupElt.getAttribute("order-column"));
								if (groupElt.hasAttribute("order-way")) {
									groupMeta.setOrderWay(groupElt.getAttribute("order-way"));
								}
								if (groupElt.hasAttribute("order-with-sum")) {
									groupMeta.setOrderWithSum(
											Boolean.parseBoolean(groupElt.getAttribute("order-with-sum")));
								}
							}
							groupMetaList.add(groupMeta);
						}
					}
					if (!groupMetaList.isEmpty()) {
						SummaryGroupMeta[] groupMetas = new SummaryGroupMeta[groupMetaList.size()];
						groupMetaList.toArray(groupMetas);
						summaryModel.setGroupMeta(groupMetas);
					}
					resultProcessor.add(summaryModel);
				} // 列与列进行比较
				else if (eltName.equals(local.concat("cols-chain-relative"))) {
					ColsChainRelativeModel colsRelativeModel = new ColsChainRelativeModel();
					XMLUtil.setAttributes(elt, colsRelativeModel);
					if (elt.hasAttribute("rounding-mode")) {
						colsRelativeModel.setRoundingMode(convertRoundingMode(elt.getAttribute("rounding-mode")));
					}
					resultProcessor.add(colsRelativeModel);
				} // 行与行进行比较
				else if (eltName.equals(local.concat("rows-chain-relative"))) {
					RowsChainRelativeModel rowsRelativeModel = new RowsChainRelativeModel();
					XMLUtil.setAttributes(elt, rowsRelativeModel);
					if (elt.hasAttribute("rounding-mode")) {
						rowsRelativeModel.setRoundingMode(convertRoundingMode(elt.getAttribute("rounding-mode")));
					}
					resultProcessor.add(rowsRelativeModel);
				} // 集合数据顺序颠倒
				else if (eltName.equals(local.concat("reverse"))) {
					ReverseModel reverseModel = new ReverseModel();
					XMLUtil.setAttributes(elt, reverseModel);
					resultProcessor.add(reverseModel);
				} // 树型结构编排
				else if (eltName.equals(local.concat("tree-sort"))) {
					TreeSortModel treeSortModel = new TreeSortModel();
					XMLUtil.setAttributes(elt, treeSortModel);
					NodeList nodeList = elt.getElementsByTagName(local.concat("sum-filter"));
					if (nodeList.getLength() > 0) {
						Element sumFilter = (Element) nodeList.item(0);
						if (sumFilter.hasAttribute("column")) {
							treeSortModel.setFilterColumn(sumFilter.getAttribute("column"));
						}
						if (sumFilter.hasAttribute("compare-type")) {
							treeSortModel.setCompareType(sumFilter.getAttribute("compare-type"));
							// 统一对比类型
							if ("eq".equals(treeSortModel.getCompareType())) {
								treeSortModel.setCompareType("==");
							} else if ("neq".equals(treeSortModel.getCompareType())) {
								treeSortModel.setCompareType("!=");
							} else if ("gt".equals(treeSortModel.getCompareType())) {
								treeSortModel.setCompareType(">");
							} else if ("gte".equals(treeSortModel.getCompareType())) {
								treeSortModel.setCompareType(">=");
							} else if ("lt".equals(treeSortModel.getCompareType())) {
								treeSortModel.setCompareType("<");
							} else if ("lte".equals(treeSortModel.getCompareType())) {
								treeSortModel.setCompareType("<=");
							}
						}
						// 可以逗号分割
						if (sumFilter.hasAttribute("compare-values")) {
							treeSortModel.setCompareValues(sumFilter.getAttribute("compare-values"));
						}
					}
					resultProcessor.add(treeSortModel);
				}
			}
		}
		// 加入sqlToyConfig
		sqlToyConfig.setResultProcessor(resultProcessor);
	}

	/**
	 * 获取Resource
	 * 
	 * @param resource
	 * @return
	 */
	private static InputStream getResourceAsStream(String resource) {
		return Thread.currentThread().getContextClassLoader().getResourceAsStream(
				(!resource.isEmpty() && resource.startsWith("/")) ? resource.substring(1) : resource);
	}

	/**
	 * 按物理URL打开流:关闭缓存,避免JarFile被JarURLConnection全局缓存占用 (Windows下会锁定jar,影响热部署/临时目录清理)
	 * 
	 * @param resourceUrl
	 * @return
	 * @throws Exception
	 */
	private static InputStream openUrlStream(URL resourceUrl) throws Exception {
		java.net.URLConnection connection = resourceUrl.openConnection();
		// update 2026-11-12 与扫描侧(SqlResourceScanner)策略对齐:嵌套jar(Spring Boot)的JarFile由
		// 加载器缓存共享,禁用缓存会让流关闭时连带关闭共享JarFile,后续读取报"zip file closed";
		// 普通jar禁用缓存安全释放句柄(Windows热部署不锁定jar)
		if (!SqlResourceScanner.isNestedJarUrl(resourceUrl)) {
			connection.setUseCaches(false);
		}
		return connection.getInputStream();
	}

	private static Integer[] trimParamsToInt(String[] paramNames) {
		if (paramNames == null || paramNames.length == 0) {
			return null;
		}
		Integer[] realParamNames = new Integer[paramNames.length];
		for (int i = 0; i < paramNames.length; i++) {
			realParamNames[i] = (paramNames[i] == null || "".equals(paramNames[i].trim())) ? null
					: Integer.parseInt(paramNames[i].trim());
		}
		return realParamNames;
	}

	/**
	 * 切割nosql 定义的fields,让其符合预期格式,格式为id[col1,col2:aliasName],col3,col4 将其按逗号分隔成
	 * id.col1,id.cols2:aliasName,col3,col4
	 * 
	 * @param fields
	 * @return
	 */
	private static String[] splitFields(String fields) {
		if (StringUtil.isBlank(fields)) {
			return null;
		}
		List<String> fieldSet = new ArrayList<String>();
		String[] strs = StringUtil.splitExcludeSymMark(fields, ",", filters);
		String pre;
		String[] params;
		for (String str : strs) {
			if (str.contains("[") && str.contains("]")) {
				pre = str.substring(0, str.indexOf("[")).trim();
				params = str.substring(str.indexOf("[") + 1, str.indexOf("]")).split("\\,");
				for (String param : params) {
					fieldSet.add(pre.concat(".").concat(param.trim()));
				}
			} else {
				fieldSet.add(str.trim());
			}
		}
		String[] result = new String[fieldSet.size()];
		fieldSet.toArray(result);
		return result;
	}

	private static RoundingMode convertRoundingMode(String roundingModeStr) {
		// 收敛到NumberUtil统一实现:null表示未配置,空串或无法识别的值统一返回HALF_UP
		return NumberUtil.parseRoundingMode(roundingModeStr);
	}

	/**
	 * check是否是参数占位符,如果是则去掉${}符号,否则原样返回;支持-${paramName}负数引用,
	 * 统一成-paramName形式(负数字面量如-7保持原样)
	 *
	 * @param incrementTime
	 * @return
	 */
	private static String clearParamSign(String incrementTime) {
		if (StringUtil.isBlank(incrementTime)) {
			return incrementTime;
		}
		String trimIncrementTime = incrementTime.trim();
		boolean negate = trimIncrementTime.startsWith("-");
		String value = negate ? trimIncrementTime.substring(1).trim() : trimIncrementTime;
		if (value.startsWith("${") && value.endsWith("}")) {
			value = value.substring(2, value.length() - 1).trim();
		}
		return negate ? "-".concat(value) : value;
	}
}
