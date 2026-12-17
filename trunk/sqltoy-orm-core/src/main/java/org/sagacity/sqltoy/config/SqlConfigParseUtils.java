package org.sagacity.sqltoy.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IllegalFormatFlagsException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.SqlExecuteStat;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyThreadDataHolder;
import org.sagacity.sqltoy.config.model.IfLogicModel;
import org.sagacity.sqltoy.config.model.KeyAndIndex;
import org.sagacity.sqltoy.config.model.SqlParamsModel;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.config.model.SqlWithAnalysis;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.plugins.id.macro.AbstractMacro;
import org.sagacity.sqltoy.plugins.id.macro.MacroUtils;
import org.sagacity.sqltoy.plugins.id.macro.impl.JoinFields;
import org.sagacity.sqltoy.plugins.id.macro.impl.SecureSqlLoop;
import org.sagacity.sqltoy.plugins.id.macro.impl.SqlLoop;
import org.sagacity.sqltoy.utils.BeanUtil;
import org.sagacity.sqltoy.utils.CollectionUtil;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.ReservedWordsUtil;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 提供sqlToy 针对sql语句以及查询条件加工处理的通用函数(sqltoy中最关键的sql加工)
 * @author zhongxuchen
 * @version v1.0,Date:2009-12-14
 * @modify Date:2010-06-10 修改replaceNull函数
 * @modify Date:2011-06-04 修改了因sql中存在":"符号导致的错误
 * @modify Date:2011-12-11 优化了StringMatch方式，将Pattern放在外面定义，避免每次重复定义消耗性能
 * @modify Date:2012-07-10 完善了in ()条件查询，提供了数组扩充参数和字符串替换成 in (value)两种模式
 *         解决了可能通过in()模式的sql注入 }
 * @modify Date:2012-08-03
 *         修改了:named匹配正则表达式以及匹配处理，排除to_char(date,'HH:mm:ss')形式出现的错误}
 * @modify Date:2012-08-23 修复了直接用?替代变量名称导致=符合丢失错误
 * @modify Date:2012-09-11 对于xml中配置的sql文件已经通过sql加载时完成了参数名称的替换,避免每次执行时的替换
 * @modify Date:2012-11-15 将in (:named)
 *         named对应的值因使用combineInStr数组长度为1自动添加了'value', 单引号而导致查询错误问题}
 * @modify Date:2015-12-09 修改#[sql],sql中如果没有参数剔除#[sql]
 * @modify Date:2016-05-27 在sql语句中提供#[@blank(:named) sql] 以及 #[@value(:named)
 *         sql] 形式,增强sql组织拼装能力}
 * @modify Date:2016-06-07 增加sql中的全角字符替换功能,增强sql的解析能力
 * @modify Date:2017-12-07 优化where和and 或or的拼接处理
 * @modify Date:2019-02-21 增强:named 参数匹配正则表达式,参数中必须要有字母
 * @modify Date:2019-06-26 修复条件参数中有问号的bug，并放开条件参数名称不能是单个字母的限制
 * @modify Date:2019-10-11 修复@if(:name==null) 不参与逻辑判断bug
 * @modify Date:2020-04-14 修复三个以上 in(?) 查询，在中间的in 参数值为null时 processIn方法处理错误
 * @modify Date:2020-09-23 增加@loop()组织sql功能,完善极端场景下动态组织sql的能力
 * @modify Date:2021-04-29 调整@value(?)处理顺序到末尾，规避参数值中存在?
 * @modify Date:2022-04-23 兼容in (:values) 参数数组长度超过1000的场景
 * @modify Date:2022-05-25 支持(id,type) in (:ids,:types) 多字段in模式,并强化参数超1000的处理
 * @modify Date:2023-03-09 改进t.field=? 参数为null时转化为t.field is (not) null
 * @modify Date:2023-08-25 支持itemList[0].fieldName或itemList[0].item.name 形式传参
 * @modify Date:2024-03-22
 *         优化getSqlParamsName、processNamedParamsQuery方法，优化了参数名称匹配，设置了匹配偏移量 }
 * @modify Date:2024-08-10 修复(t.id,t.type) in (:list.id,:list.type)
 *         参数都为null时自动补全双括号(t.id,t.type) in ((null,null))}
 * @modify Date:2024-10-02 强化@if功能，增加@elseif 和 @else 的支持
 * @modify Date:2024-11-19 对in条件查询参数做去除重复处理
 * @modify Date:2026-10-13 增加虚表宏@virtualTable()(兼容别名@dual/@dummyTable,忽略大小写),
 *         select常量行伪表按方言展开(oracle系→from dual、db2→from sysibm.sysdummy1、
 *         hana→from dummy、其余库剔除),免除手写/删除from dual的两难
 * @modify Date:2026-11-16 虚表宏兼容前置from写法(select 1 from @virtualTable()):伪表族复用
 *         前置from只保留一个from,无from族连from一并剔除,不产生from from dual或悬空from
 */
@SuppressWarnings({ "rawtypes", "unchecked" })
public class SqlConfigParseUtils {

	/**
	 * 定义全局日志
	 */
	protected final static Logger logger = LoggerFactory.getLogger(SqlConfigParseUtils.class);

	/**
	 * sql伪指令开始标记,#[]符号等于 null==?判断
	 */
	public final static String SQL_PSEUDO_START_MARK = "#[";
	// 2021-01-17 改进对称位置寻找策略,兼容sql中存在[] 符号
	public final static String SQL_PSEUDO_SYM_START_MARK = "[";
	public final static int SQL_PSEUDO_START_MARK_LENGTH = SQL_PSEUDO_START_MARK.length();

	/**
	 * sql伪指令收尾标记
	 */
	public final static String SQL_PSEUDO_END_MARK = "]";
	public final static int SQL_PSEUDO_END_MARK_LENGTH = SQL_PSEUDO_END_MARK.length();

	/**
	 * 先通过分页最小化符合条件的数据集,然后再关联查询,建议@fast(xx)模式,@fastPage(xx) 为兼容旧版
	 */
	public final static Pattern FAST_PATTERN = Pattern.compile("(?i)\\@fast(Page)?\\s*\\([\\w\\W]+\\)");

	// 2022-5-24支持(id,type) in ((:idValues,:typeValues))或in(:idValues,:typeValues)模式
	public final static Pattern IN_PATTERN = Pattern.compile(
			"(?i)\\s+in\\s*((\\(\\s*\\?(\\s*\\,\\s*\\?)*\\s*\\))|((\\(\\s*){2}\\?(\\s*\\,\\s*\\?)+(\\s*\\)){2}))");
	// update 2022-11-11 兼容ilike
	public final static Pattern LIKE_PATTERN = Pattern.compile("(?i)\\s+i?like\\s+\\?");

	// add 2016-5-27
	public final static String BLANK_REGEX = "(?i)\\@blank\\s*\\(\\s*\\?\\s*\\)";
	public final static String BLANK_START_REGEX = "(?i)^\\@blank\\s*\\(\\s*\\?\\s*\\)";
	public final static Pattern BLANK_PATTERN = Pattern.compile(BLANK_REGEX);
	public final static Pattern BLANK_START_PATTERN = Pattern.compile(BLANK_START_REGEX);
	/** 命名参数 SQL 中 @blank(:name) 形态,用于判断是否可走结构缓存 */
	private final static Pattern NAMED_BLANK_PATTERN = Pattern.compile("(?i)\\@blank\\s*\\(\\s*\\:");
	/** @if/@elseif/@else 依赖具体值,不可仅按 presence 缓存结构 */
	private final static Pattern IF_LOGIC_EXCLUDE_PATTERN = Pattern.compile("(?i)\\@(if|elseif|else)\\b");
	/** @loop 常把元素内联进 SQL,同 size 异值会错命中;一律不走结构缓存 */
	private final static Pattern LOOP_EXCLUDE_PATTERN = Pattern.compile("(?i)\\@(?:secure-)?loop(?:-full)?\\b");
	/**
	 * {@code #[… is :x]} / {@code is not :x} 的裁剪语义与普通 presence 二分不一致(null 保留、空集合剔除;
	 * Boolean 保留、其它 PRESENT 剔除)。保守策略:一律不走结构缓存,避免同签名错命中。
	 */
	private final static Pattern IS_PREDICATE_EXCLUDE_PATTERN = Pattern.compile("(?i)\\bis\\s+(not\\s+)?:");
	/**
	 * 带下标的命名参数(如 {@code :ids[0]})可能由调用方按基名传值:presence 签名只记录基名参数是否为空,
	 * 但结构裁剪还取决于元素是否为 null/空;保守策略:含此类参数的 SQL 整句不走结构缓存,避免同签名错命中。
	 */
	private final static Pattern INDEXED_NAMED_PARAM_PATTERN = Pattern.compile(
			":[a-zA-Z\\u4e00-\\u9fa5][a-zA-Z0-9_\\u4e00-\\u9fa5]*(\\.[\\w\\u4e00-\\u9fa5]+)*\\s*\\[\\s*\\d+\\s*\\]");
	public final static String VALUE_REGEX = "(?i)\\@value\\s*\\(\\s*(\\?|null)\\s*\\)";
	public final static Pattern VALUE_PATTERN = Pattern.compile(VALUE_REGEX);
	// update 2026-10-15 @joinFields 宏名定位:与@value同位置处理(命名参数已转成?之后),
	// 括号内参数用 MacroUtils.splitMacroArgs 按配对符号切分,故此处只定位宏名与起始括号,
	// 不用正则整体匹配——default 里可能含括号(如 sum(t.amount)),正则会提前截断
	public final static Pattern JOIN_FIELDS_PATTERN = Pattern.compile("(?i)\\@joinFields\\s*\\(");
	// update 2026-10-13 虚表宏:select常量行无from场景按方言展开伪表(oracle系→from dual、db2→from
	// sysibm.sysdummy1、支持无from select的库→剔除宏),实现"select 常量行 union 真实查询"类sql跨库;
	// 正式名@virtualTable(与各Dialect的VIRTUAL_TABLE常量同词),@dual/@dummyTable为兼容别名
	// (Oracle方言直觉/官方dummy table术语直觉),三名共用同一展开逻辑且均忽略大小写
	// update 2026-11-16 兼容前置from写法(select 1 from @virtualTable()):前置from作为可选组与宏
	// 一起匹配、一起替换——伪表族只保留一个from(不再产生from from dual),无from族连from一并剔除
	// (不再残留悬空from);宏前无from的既有写法(group(1)为null)展开结果完全不变
	private final static String VIRTUAL_TABLE_MACRO_REGEX = "\\@(virtualTable|dual|dummyTable)\\s*\\(\\s*\\)";
	public final static String VIRTUAL_TABLE_REGEX = "(?i)" + VIRTUAL_TABLE_MACRO_REGEX;
	public final static Pattern VIRTUAL_TABLE_PATTERN = Pattern.compile(VIRTUAL_TABLE_REGEX);
	// group(1)为"from+空白",仅用于让前置from随宏被同一replaceAll消费,展开内容仍由方言虚表决定
	public final static String VIRTUAL_TABLE_FROM_REGEX = "(?i)(\\bfrom\\b\\s*)?" + VIRTUAL_TABLE_MACRO_REGEX;
	public final static Pattern VIRTUAL_TABLE_FROM_PATTERN = Pattern.compile(VIRTUAL_TABLE_FROM_REGEX);
	public final static Pattern IF_PATTERN = Pattern.compile("(?i)\\@if\\s*\\(");
	public final static Pattern START_IF_PATTERN = Pattern.compile("(?i)^\\s*\\@if\\s*\\(");
	public final static Pattern ELSEIF_PATTERN = Pattern.compile("(?i)\\@elseif\\s*\\(");
	public final static Pattern START_ELSEIF_PATTERN = Pattern.compile("(?i)^\\s*\\@elseif\\s*\\(");
	public final static Pattern ELSE_PATTERN = Pattern.compile("(?i)\\@else(\\s+|\\s*\\(\\s*\\))");
	public final static Pattern START_ELSE_PATTERN = Pattern.compile("(?i)^\\s*\\@else(\\s+|\\s*\\(\\s*\\))");
	public final static Pattern IF_ALL_PATTERN = Pattern
			.compile("(?i)\\@((if|elseif)\\s*\\(|else(\\s+|\\s*\\(\\s*\\)))");
	// field in (@spilt(?,';') 或 @split(?,int,',')) 形式,用于将参数值拆分成数组,增强sql组织能力))
	// 实际编写sql时是:field in (@split(:paramName,';'))或 field in
	// (@split(:paramName,int,',')) 形式
	public final static Pattern SPLIT_PATTERN = Pattern.compile("(?i)\\@split\\(\\s*\\?(?:,([^)]*))?\\s*\\)");

	public final static String BLANK = " ";
	// 匹配时已经转小写
	public final static Pattern IS_END_PATTERN = Pattern.compile("\\s+is\\s+(not)?\\s+$");
	public final static String ARG_NAME = "?";
	public final static String ARG_REGEX = "\\?";
	public final static String ARG_DBL_NAME = "??";
	public final static String ARG_DBL_REGEX = "\\?{2}";
	public final static Pattern ARG_NAME_PATTERN = Pattern.compile(ARG_REGEX);

	// update 2017-12-4 sql 拼接时判断前部分sql是否是where 结尾,增加(?i)忽视大小写
	public final static Pattern WHERE_END_PATTERN = Pattern.compile("(?i)\\Wwhere\\s*$");
	// where 1=1 结尾模式
	public final static Pattern WHERE_ONE_EQUAL_PATTERN = Pattern.compile("(?i)\\Wwhere\\s*1\\s*=\\s*1\\s*$");

	public final static Pattern AND_START_PATTERN = Pattern.compile("(?i)^and\\W");
	public final static Pattern OR_START_PATTERN = Pattern.compile("(?i)^or\\W");

	// update set 语法
	public final static Pattern UPDATE_SET_PATTERN = Pattern.compile("(?i)\\Wset\\s*$");

	// update 2026-11-11 括号组内悬挂and/or清理(预编译复用,原每轮replaceAll隐式编译)
	// update 2026-12-05 词边界显式用Unicode字符类(与isWordChar同口径):Java正则默认\b的词字符口径随JDK变化
	// (JDK17按Unicode判词字符,JDK21起默认ASCII,17/21/25实测;加UNICODE_CHARACTER_CLASS才恒为Unicode),
	// JDK21+下与isWordChar的Unicode判定不一致,清理全局执行时字符串字面量内CJK紧邻的"(and中)"会被误清,
	// 故改用显式Unicode字符类锁定口径,跨JDK稳定
	private final static String WORD_CHAR = "[_\\p{L}\\p{Nd}]";
	private final static Pattern DANGLING_CONNECTOR_LEFT = Pattern
			.compile("(?i)\\(\\s*(and|or)(?!" + WORD_CHAR + ")");
	private final static Pattern DANGLING_CONNECTOR_RIGHT = Pattern
			.compile("(?i)(?<!" + WORD_CHAR + ")(and|or)\\s*\\)");
	// update 2026-11-11 大小写不敏感的起始匹配版本:WHERE_CLOSE_PATTERN需先toLowerCase整串再匹配,
	// 多条件动态sql会对整个尾部反复做小写拷贝
	private final static Pattern WHERE_CLOSE_START_PATTERN = Pattern
			.compile("(?i)^((order|group)\\s+by|(inner|left|right|full)\\s+join|having|union|limit)\\W");
	// 末尾窗口匹配长度:WHERE_END/WHERE_ONE_EQUAL/UPDATE_SET均为$锚定,无需扫描整段前缀;
	// 取256以容纳换行、大段空白等格式化sql,避免窗口过小漏匹配
	private final static int END_WINDOW = 256;

	// sqlId 必须是字母数字和-和_符号组成的字符串
	public final static Pattern SQL_ID_PATTERN = Pattern.compile("^[A-Za-z_0-9\\-]+$");

	public final static Pattern WHERE_CLOSE_PATTERN = Pattern
			.compile("^((order|group)\\s+by|(inner|left|right|full)\\s+join|having|union|limit)\\W");

	public final static String DBL_QUESTMARK = "#sqltoy_dblqsmark_placeholder#";

	/**
	 * 位置参数模式下,sql字面量('...')内的?临时替换占位符(机制与命名模式的问号占位符对称),
	 * 规避字面量内的?被#[...]、in(?)、null替换等阶段误当参数占位符,链路末尾换回保持字面量保真
	 */
	public final static String LITERAL_QSMARK_PLACEHOLDER = "#sqltoy_literal_qsmark#";
	// field=? 判断等于号
	public final static Pattern EQUAL_PATTERN = Pattern.compile("[^\\>\\<\\!\\:]\\=\\s*$");
	// 常规数据库:update table set t.xxx=? ,t.xxx1=?
	// clickhouse:alter table update t.xxx=?
	public final static Pattern UPDATE_EQUAL_PATTERN = Pattern.compile(
			"(?i)\\s*(set\\s+|,\\s*|update\\s+)([a-zA-Z_0-9\u4e00-\u9fa5]+\\.)?('|\"|\\`|\\[)?[a-zA-Z_0-9\u4e00-\u9fa5]+('|\"|\\`|\\])?\\s*=\\s*$");
	// sql不等于
	public final static Pattern NOT_EQUAL_PATTERN = Pattern.compile("(\\!\\=|\\<\\>|\\^\\=)\\s*$");
	public final static Pattern WHERE_PATTERN = Pattern.compile("(?i)\\Wwhere\\W");
	// (t.id,t.type) in (:list.id,:list.type) 提取 t.id,t.type 用途
	public final static String MORE_IN_FIELDS_REGEX = "[\\s\\(\\)\\}\\{\\]\\[]";
	// (t.id,t.type) in (:list.id,:list.type) 语句判断是否是not in
	public final static String NOT_IN_REGEX = "\\s*not$";
	// 利用宏模式来完成@loop循环处理
	private static Map<String, AbstractMacro> macros = new HashMap<String, AbstractMacro>();

	static {
		// 默认跳过blank loopValue[i]==null或为"" 时的忽略当前i行的循环内容
		macros.put("@loop", new SqlLoop(true));
		// 全量循环
		macros.put("@loop-full", new SqlLoop(false));

		// 非注入式循环(25-5-18)
		macros.put("@secure-loop", new SecureSqlLoop(true));
		macros.put("@secure-loop-full", new SecureSqlLoop(false));
	}

	// 避免实例化
	private SqlConfigParseUtils() {

	}

	/**
	 * 判断sql语句中是否存在:named 方式的参数
	 * 
	 * @param sql
	 * @return
	 */
	public static boolean hasNamedParam(String sql) {
		if (sql == null) {
			return false;
		}
		return StringUtil.matches(sql, SqlToyConstants.SQL_NAMED_PATTERN);
	}

	/**
	 * 判定是否存在内部快速子查询
	 * 
	 * @param sql
	 * @return
	 */
	public static boolean hasFast(String sql) {
		return StringUtil.matches(sql, FAST_PATTERN);
	}

	/**
	 * 判断是否存在with形式的查询(转义约定经DBProfile/运行上下文自动解析, 配置解析期等已知方言的场景请用带backslashEscape的重载)
	 * 
	 * @param sql
	 * @return
	 */
	public static boolean hasWith(String sql) {
		return hasWith(sql, isBackslashEscape(null));
	}

	/**
	 * 判断是否存在with形式的查询
	 * 
	 * @param sql
	 * @param backslashEscape true时字面量内\'不终结字面量(mysql系),掩码须与方言一致,
	 *                        否则\'后掩码错位:字面量内容泄漏误判存在with,或真实with被幻影字面量吞没漏判
	 * @return
	 */
	public static boolean hasWith(String sql, boolean backslashEscape) {
		// 字面量内容不参与判定:规避字面量内的with xx as (文本误判为存在with
		return StringUtil.matches(BLANK + maskLiterals(sql, backslashEscape), SqlToyConstants.withPattern);
	}

	/**
	 * 判断查询语句是query命名还是直接就是查询sql
	 * 
	 * @param queryStr
	 * @return
	 */
	public static boolean isNamedQuery(String queryStr) {
		if (StringUtil.isBlank(queryStr)) {
			return false;
		}
		// 强制约定sqlId key必须没有空格、回车、tab和换行符号
		return StringUtil.matches(queryStr.trim(), SQL_ID_PATTERN);
	}

	public static SqlToyResult processSql(String queryStr, Map<String, Object> argMap) {
		return processSql(queryStr, argMap, null);
	}

	public static SqlToyResult processSql(String queryStr, Map<String, Object> argMap, String dialect) {
		// 转成key大小写不敏感map
		IgnoreKeyCaseMap ignoreCaseMap = new IgnoreKeyCaseMap((argMap == null) ? new HashMap() : argMap);
		String[] paramsNamed = getSqlParamsName(queryStr, true, isBackslashEscapeDialect(resolveDbType(dialect)));
		Object[] paramsArg = null;
		if (paramsNamed != null) {
			paramsArg = new Object[paramsNamed.length];
			for (int i = 0; i < paramsNamed.length; i++) {
				paramsArg[i] = ignoreCaseMap.get(paramsNamed[i]);
			}
		}
		return processSql(queryStr, paramsNamed, paramsArg, dialect);
	}

	public static SqlToyResult processSql(String queryStr, String[] paramsNamed, Object[] paramsArg) {
		return processSql(queryStr, paramsNamed, paramsArg, null);
	}

	/**
	 * 判断条件为null,过滤sql的组合查询条件example: queryStr= select t1.* from xx_table t1 where
	 * #[t1.status=?] #[and t1.auditTime=?]
	 * 
	 * @param queryStr
	 * @param paramsNamed
	 * @param paramsArg
	 * @param dialect
	 * @return
	 */
	public static SqlToyResult processSql(String queryStr, String[] paramsNamed, Object[] paramsArg, String dialect) {
		Object[] paramsValue = paramsArg;
		if (paramsNamed != null && paramsNamed.length > 0) {
			// 构造全是null的条件值，将全部条件去除
			if (null == paramsArg || paramsArg.length == 0) {
				paramsValue = new Object[paramsNamed.length];
			}
		} // 无参数别名也无条件值
		else if (null == paramsArg || paramsArg.length == 0) {
			return new SqlToyResult(queryStr, paramsArg);
		}
		SqlToyResult sqlToyResult = new SqlToyResult();
		// 是否:paramName 形式的参数模式
		boolean isNamedArgs = StringUtil.matches(queryStr, SqlToyConstants.SQL_NAMED_PATTERN);
		// 反斜杠转义约定影响字面量掩码与命名参数提取(processNamedParamsQuery),是结构段输入之一。
		// dialect为null/UNDEFINE时该约定取自运行上下文(全局开关/线程档案/线程DBType),必须参与结构键,
		// 否则同一SQL在mysql系与标准SQL上下文切换时会错命中(见ProcessSqlStructureCache)。
		int dbType = resolveDbType(dialect);
		boolean backslashEscape = isBackslashEscapeDialect(dbType);
		SqlParamsModel sqlParam;
		// 将sql中的问号临时先替换成特殊字符
		String questionMark = "#sqltoy_qsmark_placeholder#";
		boolean structureCacheable = isNamedArgs && isStructureCacheable(queryStr);
		String structureCacheKey = null;
		if (structureCacheable && ProcessSqlStructureCache.isEnabled()) {
			structureCacheKey = buildStructureCacheKey(queryStr, paramsNamed, paramsValue, dialect, backslashEscape);
			ProcessSqlStructureCache.Entry cached = ProcessSqlStructureCache.get(structureCacheKey);
			if (cached != null) {
				sqlToyResult = cached.toResult(paramsNamed, paramsValue);
				applyValueSensitivePhases(sqlToyResult, dialect, dbType);
				restoreQuestionMarks(sqlToyResult, isNamedArgs, questionMark);
				return sqlToyResult;
			}
		}
		List<String> structureParamNames = null;
		if (isNamedArgs) {
			// update 2026-9-8 单字符?的字面量替换与正则replaceAll语义等价,免每次编译Pattern
			String sql = queryStr.replace(ARG_NAME, questionMark);
			if (paramsNamed != null && paramsValue.length > 0) {
				// update 2020-09-23 处理sql中的循环(提前处理循环，避免循环中存在其它条件参数)
				Map<String, Object> keyValues = new HashMap<String, Object>();
				for (int i = 0; i < paramsNamed.length; i++) {
					keyValues.put(paramsNamed[i], paramsValue[i]);
				}
				// 优先处理sql中的循环
				sql = processLoop(sql, keyValues);
				if (keyValues.size() > paramsNamed.length) {
					paramsNamed = new String[keyValues.size()];
					paramsValue = new Object[keyValues.size()];
					int meter = 0;
					for (Map.Entry<String, Object> entry : keyValues.entrySet()) {
						paramsNamed[meter] = entry.getKey();
						paramsValue[meter] = entry.getValue();
						meter++;
					}
				}
			}
			sqlParam = processNamedParamsQuery(sql, backslashEscape);
		} else {
			// 将sql中的??符号替换成特殊字符,?? 符号在json场景下有特殊含义
			String sql = queryStr.replace(ARG_DBL_NAME, DBL_QUESTMARK);
			// 字面量内的?替换为占位符(参数位的?保留),规避字面量?干扰#[]/in(?)/null替换等阶段的参数对位
			sql = escapeQuestionMarkInLiterals(sql, backslashEscape);
			int paramCnt = countArgMarks(sql);
			// 只有单个? 参数、传递的参数长度大于1、且是 in (?),则将参数转成长度为1的二维数组new Object[]{Object[]} 模式
			if (paramCnt == 1 && paramsValue.length > 1 && StringUtil.matches(sql, IN_PATTERN)) {
				paramsValue = new Object[] { paramsValue };
			}
			sqlParam = processNamedParamsQuery(sql, backslashEscape);
		}
		sqlToyResult.setSql(sqlParam.getSql());
		// 参数和参数值进行匹配
		sqlToyResult.setParamsValue(matchNamedParam(sqlParam.getParamsName(), paramsNamed, paramsValue));
		if (structureCacheKey != null && sqlParam.getParamsName() != null) {
			structureParamNames = new ArrayList<String>(Arrays.asList(sqlParam.getParamsName()));
		}
		// 剔除查询条件为null的sql语句和对应的参数
		processNullConditions(sqlToyResult, structureParamNames);
		// 替换@blank(?)为空白,增强sql组织能力
		processBlank(sqlToyResult, structureParamNames);
		if (structureCacheKey != null && structureParamNames != null) {
			ProcessSqlStructureCache.put(structureCacheKey, new ProcessSqlStructureCache.Entry(sqlToyResult.getSql(),
					structureParamNames.toArray(new String[structureParamNames.size()])));
		}
		applyValueSensitivePhases(sqlToyResult, dialect, dbType);
		restoreQuestionMarks(sqlToyResult, isNamedArgs, questionMark);
		return sqlToyResult;
	}

	/**
	 * 值敏感段:like / @value / @joinFields / @split / in / null 替换。结构缓存命中后仍须每请求执行。
	 */
	private static void applyValueSensitivePhases(SqlToyResult sqlToyResult, String dialect, int dbType) {
		if (dbType == DBType.POSTGRESQL || dbType == DBType.POSTGRESQL14 || dbType == DBType.KINGBASE
				|| dbType == DBType.OPENGAUSS || dbType == DBType.HIGHGO || dbType == DBType.GAUSSDB
				|| dbType == DBType.MOGDB || dbType == DBType.VASTBASE || dbType == DBType.STARDB
				|| dbType == DBType.OSCAR) {
			FunctionUtils.resolvePgDateArguments(sqlToyResult);
		}
		processLike(sqlToyResult, dialect);
		processValue(sqlToyResult, dialect, true);
		processJoinFields(sqlToyResult, dialect);
		processSplit(sqlToyResult);
		processIn(sqlToyResult);
		replaceNull(sqlToyResult, 0);
		processValue(sqlToyResult, dialect, false);
	}

	private static void restoreQuestionMarks(SqlToyResult sqlToyResult, boolean isNamedArgs, String questionMark) {
		if (isNamedArgs) {
			sqlToyResult.setSql(sqlToyResult.getSql().replace(questionMark, ARG_NAME));
		} else {
			sqlToyResult.setSql(sqlToyResult.getSql().replace(DBL_QUESTMARK, ARG_DBL_NAME));
			sqlToyResult.setSql(sqlToyResult.getSql().replace(LITERAL_QSMARK_PLACEHOLDER, ARG_NAME));
		}
	}

	private static boolean isStructureCacheable(String queryStr) {
		if (StringUtil.isBlank(queryStr)) {
			return false;
		}
		// update 2026-12-9 先做零正则资格判断:无 #[ 时仅 @blank(:name) 形态可进缓存。
		// 静态命名参数SQL(无#[且无@blank)在此直接返回,避免每次白付3条排除正则(613字符实测约7us/次)。
		// 注意:此处硬编码了当前两种可缓存触发形态(#[/@blank(:name)),后续新增触发标记须同步放开本门控
		if (queryStr.indexOf(SQL_PSEUDO_START_MARK) == -1) {
			if (queryStr.indexOf('@') == -1 || !NAMED_BLANK_PATTERN.matcher(queryStr).find()) {
				return false;
			}
		}
		if (queryStr.indexOf('[') != -1 && INDEXED_NAMED_PARAM_PATTERN.matcher(queryStr).find()) {
			return false;
		}
		// @if/@loop 随具体值变结构; is/:param 与 presence 二分语义不一致——一律不缓存
		if (IF_LOGIC_EXCLUDE_PATTERN.matcher(queryStr).find() || LOOP_EXCLUDE_PATTERN.matcher(queryStr).find()
				|| IS_PREDICATE_EXCLUDE_PATTERN.matcher(queryStr).find()) {
			return false;
		}
		return true;
	}

	private static String buildStructureCacheKey(String queryStr, String[] paramsNamed, Object[] paramsValue,
			String dialect, boolean backslashEscape) {
		// 可缓存子集已排除 @loop,无需再附 size;签名仅编码 presence + dialect + 反斜杠转义约定
		String sig = ProcessSqlPresence.signature(paramsNamed, paramsValue, null, dialect);
		return queryStr + '\u0001' + sig + '|' + (backslashEscape ? '1' : '0');
	}

	/**
	 * update 2026-12-09 清理自定义countSql中的注释:自定义countSql不经过配置解析(parseSqlToyConfig),
	 * 直接由prepareCountSql进入processSql;残留的行注释/块注释会干扰#[]、命名参数与占位符识别
	 * (如末尾--吞掉后续内容、注释内?/:被误识别),故在挂载到SqlToyConfig.countSql前按方言清理一次。
	 * 
	 * @param countSql 自定义countSql,可为null/空白(原样返回)
	 * @param dialect  当前查询方言,null/空按标准SQL反斜杠语义
	 * @return 清理注释后的countSql
	 */
	public static String clearCountSql(String countSql, String dialect) {
		if (StringUtil.isBlank(countSql)) {
			return countSql;
		}
		int dbType = resolveDbType(dialect);
		return SqlUtil.clearMark(countSql, isBackslashEscapeDialect(dbType), dbType);
	}

	/**
	 * 用特殊字符替换掉sql中的??特殊转义符号，避免对?传参的干扰(最后再替换回来)
	 * 
	 * @param sql
	 * @return
	 */
	public static String clearDblQuestMark(String sql) {
		if (StringUtil.isBlank(sql)) {
			return sql;
		}
		return sql.replace(ARG_DBL_NAME, DBL_QUESTMARK);
	}

	/**
	 * 恢复??特殊转义符号
	 * 
	 * @param sql
	 * @return
	 */
	public static String recoverDblQuestMark(String sql) {
		if (StringUtil.isBlank(sql)) {
			return sql;
		}
		return sql.replace(DBL_QUESTMARK, ARG_DBL_NAME);
	}

	/**
	 * 判断sql中是否有?条件参数
	 * 
	 * @param sql
	 * @return
	 */
	public static boolean hasQuestMarkArgs(String sql) {
		if (StringUtil.isBlank(sql)) {
			return false;
		}
		String lastSql = clearDblQuestMark(sql);
		return lastSql.indexOf(ARG_NAME) != -1;
	}

	/**
	 * 通过xml文件中的sql named参数跟给定的参数名称和数值进行匹配，构造sql参数 对应的数据值数组
	 * 
	 * @param sqlParamsName
	 * @param paramsNameOrder
	 * @param paramsValue
	 * @return
	 */
	public static Object[] matchNamedParam(String[] sqlParamsName, String[] paramsNameOrder, Object[] paramsValue) {
		if (null == sqlParamsName || sqlParamsName.length == 0) {
			if (null == paramsNameOrder || paramsNameOrder.length == 0) {
				return paramsValue;
			}
			return null;
		}
		Object[] result = new Object[sqlParamsName.length];
		if (null != paramsNameOrder && paramsNameOrder.length > 0) {
			HashMap<String, Object> nameValueMap = new HashMap<String, Object>();
			int i = 0;
			for (String name : paramsNameOrder) {
				nameValueMap.put(name.toLowerCase(Locale.ROOT), paramsValue[i]);
				i++;
			}
			i = 0;
			// 不区分大小写匹配
			KeyAndIndex keyAndIndex;
			String nameLow;
			for (String name : sqlParamsName) {
				nameLow = name.toLowerCase(Locale.ROOT);
				result[i] = nameValueMap.get(nameLow);
				// 数组
				if (result[i] == null) {
					keyAndIndex = BeanUtil.getKeyAndIndex(nameLow);
					if (keyAndIndex != null) {
						result[i] = BeanUtil.getArrayIndexValue(nameValueMap.get(keyAndIndex.getKey()),
								keyAndIndex.getIndex());
					}
				}
				i++;
			}
		}
		return result;
	}

	/**
	 * 处理named 条件参数，将所有:paramName 替换成? 并重构参数值数组
	 * 
	 * @param queryStr
	 * @return
	 */
	public static SqlParamsModel processNamedParamsQuery(String queryStr) {
		return processNamedParamsQuery(queryStr, false);
	}

	/**
	 * 提取sql语句中的命名参数并将:paramName转换为?占位符
	 * 
	 * @param queryStr        原始sql
	 * @param backslashEscape true时'...'字面量内支持\'转义(mysql系),字面量内容不参与参数识别,
	 *                        规避字面量内的:xxx被误识别为参数(值缺失时还会被内联为null文本破坏字面量)
	 * @return
	 */
	public static SqlParamsModel processNamedParamsQuery(String queryStr, boolean backslashEscape) {
		// 提取sql语句中的命名参数
		SqlParamsModel sqlParam = new SqlParamsModel();
		sqlParam.setSql(queryStr);
		// 字面量掩码串与原串等长,匹配位置可直接用于原串截取
		String maskedSql = maskLiterals(queryStr, backslashEscape);
		Matcher m = SqlToyConstants.SQL_NAMED_PATTERN.matcher(maskedSql);
		// 用来替换:paramName
		List<String> paramsName = new ArrayList<String>();
		StringBuilder lastSql = new StringBuilder();
		// update 2024-03-22 增加了偏移量
		int start = 0;
		String group;
		while (m.find(start)) {
			group = m.group();
			// 剔除\\W\\: 两位字符
			paramsName.add(group.substring(2).trim());
			lastSql.append(queryStr.substring(start, m.start() + 1)).append(ARG_NAME);
			// 参数通过\\W\\:name\s?模式匹配，判断是否空白结尾
			if (StringUtil.matches(group, SqlToyConstants.BLANK_END)) {
				start = m.end() - 1;
			} else {
				start = m.end();
			}
		}
		// 没有别名参数
		if (start == 0) {
			return sqlParam;
		}
		// 添加尾部sql
		lastSql.append(queryStr.substring(start));
		sqlParam.setSql(lastSql.toString());
		sqlParam.setParamsName(paramsName.toArray(new String[0]));
		return sqlParam;
	}

	/**
	 * 提取sql中参数(:paramName)名称组成数组返回(去除重复)
	 * 
	 * @param queryStr
	 * @param distinct 是否去除重复
	 * @return
	 */
	public static String[] getSqlParamsName(String queryStr, boolean distinct) {
		return getSqlParamsName(queryStr, distinct, false);
	}

	/**
	 * 提取sql中参数(:paramName)名称组成数组返回(去除重复)
	 * 
	 * @param queryStr        原始sql
	 * @param distinct        是否去除重复
	 * @param backslashEscape true时'...'字面量内支持\'转义(mysql系),掩码须与方言一致,
	 *                        否则\'后的真参数会被掩掉(标准SQL库传false)
	 * @return
	 */
	public static String[] getSqlParamsName(String queryStr, boolean distinct, boolean backslashEscape) {
		// 字面量内容不参与参数识别:规避字面量内的'标点:名称'文本产生幻影参数名
		Matcher matcher = SqlToyConstants.SQL_NAMED_PATTERN.matcher(maskLiterals(queryStr, backslashEscape));
		// 用来替换:paramName
		List<String> paramsNameList = new ArrayList<String>();
		HashSet<String> distinctSet = new HashSet<String>();
		String paramName;
		// update 2024-03-22 增加了偏移量
		int start = 0;
		while (matcher.find(start)) {
			// 剔除\\W\\:两位字符
			paramName = matcher.group().substring(2).trim();
			// 去除重复
			if (distinct) {
				if (!distinctSet.contains(paramName.toLowerCase(Locale.ROOT))) {
					paramsNameList.add(paramName);
					distinctSet.add(paramName.toLowerCase(Locale.ROOT));
				}
			} else {
				paramsNameList.add(paramName);
			}
			// 设置偏移量1
			start = matcher.end() - 1;
		}
		// 没有别名参数
		if (paramsNameList.isEmpty()) {
			return null;
		}
		return paramsNameList.toArray(new String[0]);
	}

	/**
	 * 提取nosql语句中参数(:paramName)名称组成数组返回
	 * 
	 * @param queryStr
	 * @param distinct
	 * @return
	 */
	public static String[] getNoSqlParamsName(String queryStr, boolean distinct) {
		Matcher m = SqlToyConstants.NOSQL_NAMED_PATTERN.matcher(queryStr);
		// 用来替换:paramName
		List<String> paramsNameList = new ArrayList<String>();
		HashSet<String> distinctSet = new HashSet<String>();
		String paramName;
		String groupStr;
		while (m.find()) {
			groupStr = m.group();
			paramName = groupStr.substring(groupStr.indexOf(":") + 1, groupStr.indexOf(")")).trim();
			// 去除重复
			if (distinct) {
				if (!distinctSet.contains(paramName.toLowerCase(Locale.ROOT))) {
					paramsNameList.add(paramName);
					distinctSet.add(paramName.toLowerCase(Locale.ROOT));
				}
			} else {
				paramsNameList.add(paramName);
			}
		}
		// 没有别名参数
		if (paramsNameList.isEmpty()) {
			return null;
		}
		return paramsNameList.toArray(new String[0]);
	}

	/**
	 * 对^锚定模式做起始匹配:与find()等价(^只可能命中位置0),但避免对大字符串做全串扫描
	 * 
	 * @param text
	 * @param startPattern 以^开头的模式
	 * @return
	 */
	private static boolean matchesAtStart(String text, Pattern startPattern) {
		if (StringUtil.isBlank(text)) {
			return false;
		}
		return startPattern.matcher(text).lookingAt();
	}

	/**
	 * 仅对字符串末尾窗口做$锚定正则匹配(WHERE_END/WHERE_1=1/UPDATE_SET等), 避免多条件动态sql每轮对整段前缀重复扫描
	 * 
	 * @param sql
	 * @param endPattern 以$结尾的模式
	 * @param lastChar   模式最后一个单词的末字符(如where→e、1=1→1、set→t),不匹配直接返回
	 * @return 匹配起始下标(绝对位置),未匹配返回-1
	 */
	private static int matchIndexAtEnd(String sql, Pattern endPattern, char lastChar) {
		if (sql == null || sql.isEmpty()) {
			return -1;
		}
		int lastIndex = sql.length() - 1;
		while (lastIndex >= 0 && isSqlSpace(sql.charAt(lastIndex))) {
			lastIndex--;
		}
		// 末字符先做一次廉价判断,绝大多数sql可直接判否
		if (lastIndex < 0 || Character.toLowerCase(sql.charAt(lastIndex)) != lastChar) {
			return -1;
		}
		Matcher matcher = endPattern.matcher(sql);
		int from = Math.max(0, lastIndex + 1 - END_WINDOW);
		matcher.region(from, sql.length());
		if (matcher.find()) {
			return matcher.start();
		}
		// 窗口未命中且起点>0:可能是超长空白/换行跨出窗口,退回全串再找一次,
		// 保证与"整串find"严格等价(仅在末字符命中提示时会走到这里,代价可控)
		if (from > 0) {
			matcher.region(0, sql.length());
			return matcher.find() ? matcher.start() : -1;
		}
		return -1;
	}

	/**
	 * 统计sql中"?"占位符个数(ARG_NAME_PATTERN即"\\?"):逐字符计数与正则计数结果完全等价,
	 * 避免多条件动态sql对前缀反复执行正则扫描
	 * 
	 * @param sql
	 * @return
	 */
	private static int countArgMarks(String sql) {
		if (sql == null) {
			return 0;
		}
		int count = 0;
		for (int i = 0, len = sql.length(); i < len; i++) {
			if (sql.charAt(i) == '?') {
				count++;
			}
		}
		return count;
	}

	/**
	 * 统计sql指定区间[0,endIndex)内的"?"个数
	 * 
	 * @param sql
	 * @param endIndex
	 * @return
	 */
	private static int countArgMarks(String sql, int endIndex) {
		if (sql == null || endIndex <= 0) {
			return 0;
		}
		int count = 0;
		int end = Math.min(endIndex, sql.length());
		for (int i = 0; i < end; i++) {
			if (sql.charAt(i) == '?') {
				count++;
			}
		}
		return count;
	}

	/**
	 * 判断条件是否为null,过滤sql的组合查询条件 example:
	 * <p>
	 * select t1.* from xx_table t1 where #[t1.status=?] #[and t1.auditTime=?]
	 * </p>
	 * 边界说明:#["标记的定位为字面量盲区,sql字面量'...'内部出现#[会误当动态片段处理
	 * (内容被剔除或因缺失]抛格式异常),属已知设计边界,维持现状不做字面量感知
	 * 
	 * @param sqlToyResult
	 */
	private static void processNullConditions(SqlToyResult sqlToyResult) {
		processNullConditions(sqlToyResult, null);
	}

	private static void processNullConditions(SqlToyResult sqlToyResult, List<String> paramNamesList) {
		String queryStr = sqlToyResult.getSql();
		int pseudoMarkStart = queryStr.indexOf(SQL_PSEUDO_START_MARK);
		if (pseudoMarkStart == -1) {
			return;
		}
		int paramCnt, preParamCnt, beginMarkIndex, endMarkIndex;
		String preSql, markContentSql, tailSql;
		List paramValuesList = CollectionUtil.arrayToList(sqlToyResult.getParamsValue());
		int ifStart;
		int ifLogicSignStart;
		// sql内容体是否以and 或 or 结尾
		boolean isEndWithAndOr = false;
		// 0:无if、else等;1:单个if; >1:if+else等
		int ifLogicCnt = 0;
		boolean isDynamicSql;
		while (pseudoMarkStart != -1) {
			ifLogicCnt = 0;
			isEndWithAndOr = false;
			// 始终从最后一个#[]进行处理
			beginMarkIndex = queryStr.lastIndexOf(SQL_PSEUDO_START_MARK);
			// update 2021-01-17 按照"["和"]" 找对称位置，兼容sql中存在[]场景
			endMarkIndex = StringUtil.getSymMarkIndex(SQL_PSEUDO_SYM_START_MARK, SQL_PSEUDO_END_MARK, queryStr,
					beginMarkIndex);
			if (endMarkIndex == -1) {
				throw new IllegalFormatFlagsException(
						"the sql misses the \"]\" symbol matched with \"#[\", please check the sql format!");
			}
			// 最后一个#[前的sql
			preSql = queryStr.substring(0, beginMarkIndex).concat(BLANK);
			// 最后#[]中的查询语句,加空白减少substr(index+1)可能引起的错误
			markContentSql = BLANK
					.concat(queryStr.substring(beginMarkIndex + SQL_PSEUDO_START_MARK_LENGTH, endMarkIndex))
					.concat(BLANK);
			ifLogicSignStart = StringUtil.matchIndex(markContentSql, IF_ALL_PATTERN);
			ifStart = StringUtil.matchIndex(markContentSql, IF_PATTERN);
			// 单一的@if 逻辑
			if (ifStart == ifLogicSignStart && ifStart > 0) {
				ifLogicCnt = 1;
			}
			// 属于@elseif 或@else()
			else if (ifStart == -1 && ifLogicSignStart > 0) {
				// 逆向找到@else 或@elseif 对称的@if位置
				int symIfIndex = getStartIfIndex(preSql, SQL_PSEUDO_SYM_START_MARK, SQL_PSEUDO_END_MARK);
				if (symIfIndex == -1) {
					throw new IllegalFormatFlagsException(
							"invalid sql writing pattern: @elseif(?==xx) @else condition must have a corresponding @if() to form a symmetric format!");
				}
				beginMarkIndex = queryStr.substring(0, symIfIndex).lastIndexOf(SQL_PSEUDO_START_MARK);
				preSql = queryStr.substring(0, beginMarkIndex).concat(BLANK);
				markContentSql = BLANK
						.concat(queryStr.substring(beginMarkIndex + SQL_PSEUDO_START_MARK_LENGTH, endMarkIndex))
						.concat(BLANK);
				ifLogicCnt = StringUtil.matchCnt(markContentSql, IF_ALL_PATTERN);
			}
			tailSql = queryStr.substring(endMarkIndex + SQL_PSEUDO_END_MARK_LENGTH);
			// 在#[前的参数个数
			preParamCnt = countArgMarks(preSql);
			markContentSql = processIfLogic(markContentSql, SQL_PSEUDO_START_MARK, SQL_PSEUDO_END_MARK,
					ARG_NAME_PATTERN, paramValuesList, preSql, preParamCnt, ifLogicCnt, 0, 0);
			// 没有if逻辑,#[sqlPart] 中间的sqlPart中无参数,整体剔除，有参数则判断参数是否有为null的决定是否剔除sqlPart
			if (ifLogicCnt == 0) {
				isEndWithAndOr = StringUtil.matches(markContentSql, SqlToyConstants.AND_OR_END);
				paramCnt = countArgMarks(markContentSql);
				markContentSql = (paramCnt == 0) ? BLANK
						: processMarkContent(markContentSql, ARG_NAME_PATTERN, paramValuesList, paramNamesList,
								preParamCnt, paramCnt, true);
			} else {
				isDynamicSql = isDynamicSql(markContentSql, SQL_PSEUDO_START_MARK, SQL_PSEUDO_END_MARK);
				// #[sqlPart] 中sqlPart里面没有#[]
				if (!isDynamicSql) {
					isEndWithAndOr = StringUtil.matches(markContentSql, SqlToyConstants.AND_OR_END);
					paramCnt = countArgMarks(markContentSql);
					// 判断sqlPart中参数是否为null，决定是否剔除sqlPart
					markContentSql = processMarkContent(markContentSql, ARG_NAME_PATTERN, paramValuesList,
							paramNamesList, preParamCnt, paramCnt, true);
				} else {
					// sqlPart中存在#[],剔除掉所有#[],再判断剩余sql中是否有动态参数
					String clearSymMarkStr = StringUtil.clearSymMarkContent(markContentSql, SQL_PSEUDO_START_MARK,
							SQL_PSEUDO_END_MARK);
					// 剩余sql中的动态参数个数
					int clearAfterArgCnt = countArgMarks(clearSymMarkStr);
					// 动态参数大于0,类似 and status=:status #[xxx] 有:status参数，则变成#[and status=:status
					// #[xxx]]继续利用sqltoy的判空剔除规则
					if (clearAfterArgCnt > 0) {
						markContentSql = SQL_PSEUDO_START_MARK.concat(markContentSql).concat(SQL_PSEUDO_END_MARK);
					} else {
						isEndWithAndOr = StringUtil.matches(markContentSql, SqlToyConstants.AND_OR_END);
					}
				}
			}
			queryStr = processWhereLinkAnd(preSql, markContentSql, isEndWithAndOr, tailSql);
			pseudoMarkStart = queryStr.indexOf(SQL_PSEUDO_START_MARK);
		}
		sqlToyResult.setSql(queryStr);
		sqlToyResult.setParamsValue(paramValuesList.toArray());
	}

	/**
	 * update 2026-10-17 清理括号组内悬挂的 and/or 连接符:#[...] 片段剔除后,括号组内可能残留 悬挂的 and/or(如 and
	 * ( or t.b=:b ) 或 and ( t.a=:a or ))。规则:
	 * <li>左括号( 之后为 trim 空白后的 and/or 时剔除该连接符;右括号 ) 之前同理</li>
	 * <li>and|or 之后的 \\s+ 保证 ( order by ... ) 这类以 or 开头的合法关键字不会被误清 (order 中 r 后是
	 * d,无词边界,or 无法命中)</li>
	 * <li>每轮只做删减、长度单调递减,循环必然收敛;未配对括号不处理</li>
	 * 
	 * @param sql
	 * @return 清理后的 sql
	 */
	private static String cleanDanglingConnectorInParens(String sql) {
		if (StringUtil.isBlank(sql)) {
			return sql;
		}
		String result = sql;
		while (true) {
			// update 2026-11-11 先探测再替换:绝大多数sql不含悬挂连接符。
			// 用逐字符扫描替代正则探测,避免多条件动态sql每轮对整串执行大小写不敏感的正则搜索
			if (!hasDanglingConnector(result)) {
				break;
			}
			String cleaned = DANGLING_CONNECTOR_RIGHT.matcher(DANGLING_CONNECTOR_LEFT.matcher(result).replaceAll("("))
					.replaceAll(")");
			if (cleaned.equals(result)) {
				break;
			}
			result = cleaned;
		}
		return result;
	}

	/**
	 * 探测括号组内悬挂的and/or连接符(如"( and"、"or )"),语义等价于DANGLING_CONNECTOR_EXISTS正则
	 * 
	 * @param sql
	 * @return
	 */
	private static boolean hasDanglingConnector(String sql) {
		int len = sql.length();
		for (int i = 0; i < len; i++) {
			char c = sql.charAt(i);
			if (c == '(') {
				int begin = i + 1;
				while (begin < len && isSqlSpace(sql.charAt(begin))) {
					begin++;
				}
				if (matchWordAt(sql, begin, "and") || matchWordAt(sql, begin, "or")) {
					return true;
				}
			} else if (c == ')') {
				int end = i - 1;
				while (end >= 0 && isSqlSpace(sql.charAt(end))) {
					end--;
				}
				if (matchWordEndingAt(sql, end, "and") || matchWordEndingAt(sql, end, "or")) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean matchWordAt(String sql, int index, String word) {
		int end = index + word.length();
		if (end > sql.length() || !sql.regionMatches(true, index, word, 0, word.length())) {
			return false;
		}
		// 对应正则中的\b:单词后必须是边界
		return end >= sql.length() || !isWordChar(sql.charAt(end));
	}

	private static boolean matchWordEndingAt(String sql, int endIndex, String word) {
		int start = endIndex - word.length() + 1;
		if (start < 0 || !sql.regionMatches(true, start, word, 0, word.length())) {
			return false;
		}
		return start == 0 || !isWordChar(sql.charAt(start - 1));
	}

	// 与Java正则\s保持一致的空白判断
	private static boolean isSqlSpace(char c) {
		return c == ' ' || c == '\t' || c == '\n' || c == '\u000B' || c == '\f' || c == '\r';
	}

	// 词字符按Unicode判定(_/字母/数字),清理正则用显式Unicode字符类与之同口径:
	// Java正则默认\b在JDK21+按ASCII判词字符(JDK17为Unicode),直接用\b会在部分JDK下与探测口径不一致而误清CJK紧邻连接符
	private static boolean isWordChar(char c) {
		return Character.isLetterOrDigit(c) || c == '_';
	}

	/**
	 * 判断sql中是否存在#[] 表示sql是动态语句
	 * 
	 * @param sql
	 * @param startMark
	 * @param endMark
	 * @return
	 */
	public static boolean isDynamicSql(String sql, String startMark, String endMark) {
		int startMarkIndex = sql.indexOf(startMark);
		if (startMarkIndex >= 0 && sql.indexOf(endMark, startMarkIndex) > 0) {
			return true;
		}
		return false;
	}

	/**
	 * 找到@elseif 或@else 对应的@if位置
	 * 
	 * @param preSql
	 * @param startMark
	 * @param endMark
	 * @return
	 */
	public static int getStartIfIndex(String preSql, String startMark, String endMark) {
		String sql = preSql;
		int endIndex;
		int startIndex = -1;
		int ifIndex = -1;
		while (true) {
			endIndex = sql.lastIndexOf(endMark);
			if (endIndex == -1) {
				break;
			}
			// 通过] 逆向找#[对应位置
			startIndex = StringUtil.getSymMarkReverseIndex(startMark, endMark, sql, endIndex + endMark.length());
			if (startIndex == -1) {
				break;
			}
			// 判断是否是@if
			ifIndex = StringUtil.matchIndex(sql.substring(startIndex + startMark.length()), START_IF_PATTERN);
			if (ifIndex != -1) {
				return ifIndex + startIndex + startMark.length();
			} else {
				sql = sql.substring(0, startIndex);
			}
		}
		if (ifIndex == -1) {
			throw new IllegalFormatFlagsException("@elseif or @else in sql misses the corresponding @if");
		}
		return ifIndex;
	}

	/**
	 * 处理#[@if() sqlPart] if成立后sqlPart部分判断参数是否为null
	 * 
	 * @param markContentSql
	 * @param namedPattern
	 * @param paramValuesList
	 * @param preParamCnt
	 * @param paramCnt
	 * @param sqlMode
	 * @return
	 */
	public static String processMarkContent(String markContentSql, Pattern namedPattern, List paramValuesList,
			int preParamCnt, int paramCnt, boolean sqlMode) {
		return processMarkContent(markContentSql, namedPattern, paramValuesList, null, preParamCnt, paramCnt, sqlMode);
	}

	public static String processMarkContent(String markContentSql, Pattern namedPattern, List paramValuesList,
			List paramNamesList, int preParamCnt, int paramCnt, boolean sqlMode) {
		String resultStr = markContentSql;
		int beginIndex = 0;
		int endIndex = 0;
		Object paramValue;
		// sql中是否存在is
		boolean sqlhasIs;
		String sqlPart;
		int offset = sqlMode ? 1 : 2;
		// 按顺序处理#[]中sql的参数
		for (int i = preParamCnt; i < preParamCnt + paramCnt; i++) {
			paramValue = paramValuesList.get(i);
			beginIndex = endIndex;
			// fromIndex 往后移动一位，避免where id=? 始终找到同一个位置
			endIndex = StringUtil.matchIndex(markContentSql, namedPattern, beginIndex + offset)[0];
			sqlhasIs = false;
			if (sqlMode) {
				// 截取and t.field=? 中and t.field= 不含?的sql部分
				sqlPart = markContentSql.substring(beginIndex + offset, endIndex);
				sqlhasIs = StringUtil.matches(BLANK + sqlPart.toLowerCase(Locale.ROOT) + BLANK, IS_END_PATTERN);
			}
			// 1、参数值为null且非is 条件sql语句
			// 2、is 条件sql语句值非null、true、false 剔除#[]部分内容，同时将参数从数组中剔除
			if ((null == paramValue && !sqlhasIs)
					|| (null != paramValue && paramValue.getClass().isArray()
							&& CollectionUtil.convertArray(paramValue).length == 0)
					|| (null != paramValue && (paramValue instanceof Collection) && ((Collection) paramValue).isEmpty())
					|| (sqlhasIs && null != paramValue && !(paramValue instanceof java.lang.Boolean))) {
				// sql中剔除最后部分的#[]内容
				resultStr = BLANK;
				for (int k = paramCnt; k > 0; k--) {
					int removeIndex = k + preParamCnt - 1;
					paramValuesList.remove(removeIndex);
					if (paramNamesList != null && removeIndex < paramNamesList.size()) {
						paramNamesList.remove(removeIndex);
					}
				}
				break;
			}
		}
		return resultStr;
	}

	/**
	 * 将@blank(:paramName) 设置为" "空白输出,同时在条件数组中剔除:paramName对应位置的条件值
	 * 
	 * @param sqlToyResult
	 */
	private static void processBlank(SqlToyResult sqlToyResult) {
		processBlank(sqlToyResult, null);
	}

	private static void processBlank(SqlToyResult sqlToyResult, List<String> paramNamesList) {
		if (null == sqlToyResult.getParamsValue() || sqlToyResult.getParamsValue().length == 0) {
			return;
		}
		String queryStr = sqlToyResult.getSql();
		Matcher m = BLANK_PATTERN.matcher(queryStr);
		int index = 0;
		int paramCnt = 0;
		int blankCnt = 0;
		List paramValueList = null;
		while (m.find()) {
			if (blankCnt == 0) {
				paramValueList = CollectionUtil.arrayToList(sqlToyResult.getParamsValue());
			}
			index = m.start();
			paramCnt = countArgMarks(queryStr, index);
			// 剔除参数@blank(?) 对应的参数值
			int removeIndex = paramCnt - blankCnt;
			paramValueList.remove(removeIndex);
			if (paramNamesList != null && removeIndex < paramNamesList.size()) {
				paramNamesList.remove(removeIndex);
			}
			blankCnt++;
		}
		if (blankCnt > 0) {
			sqlToyResult.setSql(BLANK_PATTERN.matcher(sqlToyResult.getSql()).replaceAll(BLANK));
			sqlToyResult.setParamsValue(paramValueList.toArray());
		}
	}

	/**
	 * 处理sql中有@split(?) 或 @spilt(?,';') 或@split(?,int,',') 等函数的场景
	 *
	 * @param sqlToyResult
	 */
	private static void processSplit(SqlToyResult sqlToyResult) {
		if (null == sqlToyResult.getParamsValue() || sqlToyResult.getParamsValue().length == 0) {
			return;
		}
		String queryStr = sqlToyResult.getSql();
		// @split(?) 或@split(?,',');
		Matcher m = SPLIT_PATTERN.matcher(queryStr);
		int index = 0;
		int paramCnt = 0;
		List paramValueList = CollectionUtil.arrayToList(sqlToyResult.getParamsValue());
		Object paramValue = null;
		String groupStr;
		String splitRegex;
		// 转数字
		boolean toInt = false;
		while (m.find()) {
			toInt = false;
			// update 2026-9-10 修复多个@split时splitRegex未逐轮重置,前一个的自定义分隔符会泄漏给后续默认分隔符的@split(?)
			splitRegex = "\\s*\\,\\s*";
			index = m.start();
			groupStr = m.group();
			// 表示指定了切割符号
			if (groupStr.contains(",")) {
				// 提取逗号后的内容
				splitRegex = groupStr.substring(groupStr.indexOf(",") + 1, groupStr.length() - 1).trim();
				// int或integer @split(?) 或 @spilt(?,';') 或@split(?,int,',') 等函数的场景
				if (splitRegex.toLowerCase(Locale.ROOT).startsWith("int") && splitRegex.contains(",")) {
					splitRegex = splitRegex.substring(splitRegex.indexOf(",") + 1).trim();
					toInt = true;
				}
				if (splitRegex.trim().equals("")) {
					splitRegex = "\\s";
				} else if ((splitRegex.startsWith("'") && splitRegex.endsWith("'"))
						|| (splitRegex.startsWith("\"") && splitRegex.endsWith("\""))) {
					splitRegex = splitRegex.substring(1, splitRegex.length() - 1);
				}
			}
			paramCnt = countArgMarks(queryStr, index);
			paramValue = paramValueList.get(paramCnt);
			// 切割成数组重新放入参数集合中
			if (paramValue != null && paramValue instanceof String) {
				String paramStr = paramValue.toString();
				// 存在头尾单引号或双引号
				boolean hasDot = (paramStr.startsWith("'") && paramStr.endsWith("'"))
						|| (paramStr.startsWith("\"") && paramStr.endsWith("\""));
				boolean clearHeadAndTail = false;
				String tmpStr;
				// 字符串本身开头包含逗号或双引号
				if (hasDot) {
					tmpStr = paramStr.substring(1, paramStr.length() - 1);
					if (tmpStr.contains("'") || tmpStr.contains("\"")) {
						clearHeadAndTail = true;
					} else {
						paramStr = tmpStr;
					}
				}
				// 分割字符，并trim处理
				String[] realParamValue = StringUtil.splitRegex(paramStr, splitRegex, true);
				// 去除首尾的单引号或双引号
				if (clearHeadAndTail) {
					for (int i = 0; i < realParamValue.length; i++) {
						tmpStr = realParamValue[i];
						realParamValue[i] = tmpStr.substring(1, tmpStr.length() - 1);
					}
				}
				// 转数字
				if (toInt) {
					List<Integer> intList = new ArrayList<>();
					for (int i = 0; i < realParamValue.length; i++) {
						tmpStr = realParamValue[i].trim();
						// 去除空白
						if (!tmpStr.equals("")) {
							intList.add(Integer.parseInt(tmpStr));
						}
					}
					paramValueList.set(paramCnt, intList.toArray(new Integer[0]));
				} else {
					paramValueList.set(paramCnt, realParamValue);
				}
			}
			sqlToyResult.setParamsValue(paramValueList.toArray());
			// 替换sql中的@split(?)为?
			sqlToyResult.setSql(StringUtil.replaceRegex(sqlToyResult.getSql(), SPLIT_PATTERN, "?", 1, 0));
		}
	}

	/**
	 * update 2021-04-29 @value放在最后处理，同时兼容replaceNull 造成@value(?) 变成@value(null)的情况
	 * 处理直接显示参数值:#[@value(:paramNamed) sql]
	 * 
	 * @param sqlToyResult
	 * @param dialect
	 * @param hasNotArgRun
	 */
	private static void processValue(SqlToyResult sqlToyResult, String dialect, boolean hasNotArgRun) {
		if (null == sqlToyResult.getParamsValue() || sqlToyResult.getParamsValue().length == 0) {
			return;
		}
		String queryStr = sqlToyResult.getSql();
		// @value(?) 或@value(null)
		Matcher m = VALUE_PATTERN.matcher(queryStr);
		int index = 0;
		int paramCnt = 0;
		int atValueCnt = 0;
		List paramValueList = null;
		Object paramValue = null;
		String valueStr;
		boolean hasArg;
		// 跳过的@value(?) 数量
		int skipAtValueCnt = 0;
		while (m.find()) {
			if (atValueCnt == 0) {
				paramValueList = CollectionUtil.arrayToList(sqlToyResult.getParamsValue());
			}
			index = m.start();
			// @value(?)
			if (m.group().contains(ARG_NAME)) {
				paramCnt = countArgMarks(queryStr, index);
				// 用参数的值直接覆盖@value(:name)
				paramValue = paramValueList.get(paramCnt - atValueCnt);
				// update 2024-03-03 强化对数组、枚举、日期等类型的输出
				valueStr = SqlUtil.toSqlString(paramValue, false);
				// 判断值中是否有问号，有问号放最后处理(有?提前处理会影响后续的参数查询和定位)
				hasArg = valueStr.contains(ARG_NAME);
				if (!hasArg || !hasNotArgRun) {
					// update 2021-11-13 加强@value对应值中存在函数，进行跨数据库适配
					if (dialect != null && valueStr.contains("(") && valueStr.contains(")")) {
						valueStr = FunctionUtils.getDialectSql(valueStr, dialect);
					}
					// 将sql中第skipAtValueCnt + 1位置的@value替换成具体值,@value偏移量为6
					sqlToyResult.setSql(StringUtil.replaceRegex(sqlToyResult.getSql(), VALUE_PATTERN,
							Matcher.quoteReplacement(valueStr), skipAtValueCnt + 1, 6));
					// 剔除参数@value(?) 对应的参数值
					paramValueList.remove(paramCnt - atValueCnt);
					atValueCnt++;
				} else {
					skipAtValueCnt++;
				}
			} // @value(null)
			else {
				sqlToyResult.setSql(
						StringUtil.replaceRegex(sqlToyResult.getSql(), VALUE_PATTERN, "null", skipAtValueCnt + 1, 6));
			}
		}
		if (atValueCnt > 0) {
			sqlToyResult.setParamsValue(paramValueList.toArray());
		}
	}

	/**
	 * update 2026-10-15 处理 @joinFields(?,default)
	 * / @joinFields(null,default):把运行期传入的字段名 列表拼成 SQL 标识符串,用于页面配置化的报表与接口服务(由配置决定
	 * select、group by、order by 的列)。
	 * <li>与 @value 处于同一处理位置、同一套记账方式:命名参数已转成 ?,故按宏之前出现的 ? 个数定位参数值, 以已消费宏数
	 * atJoinFieldsCnt 作偏移,消费后从参数集合中剔除,使剩余的 ? 与参数值保持一一对应。 sql
	 * 里写 @joinFields(:fields,default) 经命名参数转换后即为 @joinFields(?,default),
	 * 与直接书写位置参数形态完全等价</li>
	 * <li>default 可能含括号(如 sum(t.amount)),故不用正则整体匹配宏,而是用 getSymMarkIndex 定位配对右括号;
	 * 替换区间收集完毕后自后向前一次性拼接,避免边扫边改导致下标失效</li>
	 * <li>字段名的白名单校验与按方言加引用符见 JoinFields;default 取自 sql 文本(可信)原样输出</li>
	 * 
	 * @param sqlToyResult
	 * @param dialect
	 */
	private static void processJoinFields(SqlToyResult sqlToyResult, String dialect) {
		String queryStr = sqlToyResult.getSql();
		if (StringUtil.isBlank(queryStr)) {
			return;
		}
		Matcher m = JOIN_FIELDS_PATTERN.matcher(queryStr);
		// 绝大多数sql不含该宏,提前退出
		if (!m.find()) {
			return;
		}
		int dbType = resolveDbType(dialect);
		Object[] paramsValue = sqlToyResult.getParamsValue();
		List paramValueList = (paramsValue == null) ? new ArrayList() : CollectionUtil.arrayToList(paramsValue);
		// 已消费的宏数量,作为位置索引的偏移(与 processValue 的 atValueCnt 同一套记账)
		int atJoinFieldsCnt = 0;
		int index = 0;
		int paramCnt = 0;
		int parenEnd = 0;
		Object paramValue = null;
		String firstArg;
		String defaultExpr;
		String joined;
		// 替换区间与替换内容,循环结束后自后向前一次性拼接
		List<int[]> spans = new ArrayList<int[]>();
		List<String> replacements = new ArrayList<String>();
		m.reset();
		while (m.find()) {
			index = m.start();
			// 定位与宏名后那个左括号配对的右括号:default 可能含括号,正则整体匹配会提前截断
			parenEnd = StringUtil.getSymMarkIndex("(", ")", queryStr, index);
			if (parenEnd < 0) {
				throw new IllegalArgumentException("@joinFields missing the matched ')',the sql:" + queryStr);
			}
			String[] args = MacroUtils
					.splitMacroArgs(queryStr.substring(queryStr.indexOf("(", m.end() - 1) + 1, parenEnd));
			if (args == null || args.length == 0 || StringUtil.isBlank(args[0])) {
				throw new IllegalArgumentException("@joinFields requires a field-list parameter,the sql:" + queryStr);
			}
			firstArg = MacroUtils.unwrapMacroArg(args[0]);
			defaultExpr = (args.length > 1) ? MacroUtils.unwrapMacroArg(args[1]) : "";
			// 是否消费了一个位置参数(null 字面量与字面量字段列表都不消费)
			boolean consumeParam = ARG_NAME.equals(firstArg);
			if (consumeParam) {
				// 位置参数形态:按宏之前出现的 ? 个数定位,减去已消费的宏数
				paramCnt = countArgMarks(queryStr, index);
				if (paramCnt - atJoinFieldsCnt >= paramValueList.size()) {
					throw new IllegalArgumentException(
							"@joinFields can not find the parameter at index:" + (paramCnt - atJoinFieldsCnt)
									+ ",please check the sql and the parameter count,the sql:" + queryStr);
				}
				paramValue = paramValueList.get(paramCnt - atJoinFieldsCnt);
			} else if ("null".equalsIgnoreCase(firstArg)) {
				// 参数为null时已被replaceNull替换成null字面量,不再有对应的?需要剔除
				paramValue = null;
			} else {
				// 字面量字段列表形态:@joinFields({a,b,c})
				paramValue = firstArg;
			}
			joined = JoinFields.join(paramValue, defaultExpr, dbType);
			// 输出里若含?会破坏剩余参数与占位符的对齐,直接拒绝而不是静默错位
			if (joined.indexOf('?') >= 0) {
				throw new IllegalArgumentException("@joinFields result can not contain '?',it would break the"
						+ " parameter alignment,the default:[" + defaultExpr + "],the sql:" + queryStr);
			}
			spans.add(new int[] { index, parenEnd + 1 });
			replacements.add(joined);
			if (consumeParam) {
				paramValueList.remove(paramCnt - atJoinFieldsCnt);
				atJoinFieldsCnt++;
			}
		}
		// 自后向前拼接,前面的下标不受影响;不经正则替换,避免替换串中的 $ 与 \ 被当作分组引用处理
		StringBuilder result = new StringBuilder(queryStr);
		for (int i = spans.size() - 1; i >= 0; i--) {
			result.replace(spans.get(i)[0], spans.get(i)[1], replacements.get(i));
		}
		sqlToyResult.setSql(result.toString());
		if (atJoinFieldsCnt > 0) {
			sqlToyResult.setParamsValue(paramValueList.toArray());
		}
	}

	/**
	 * update 2020-09-22 增加sql中的循环功能 处理sql中@loop() 循环,动态组织sql进行替换，具体格式
	 * <li>loop(:loopAry,loopContent)</li>
	 * <li>loop(:loopArgs,loopContent,linkSign)</li>
	 * <li>范例:#[or @loop(:beginDates,'(startTime between :beginDates[i] and
	 * endDates[i])',or)]</li>
	 * 
	 * @param queryStr
	 * @param paramsNamed
	 * @param paramsValue
	 * @return
	 */
	private static String processLoop(String queryStr, Map<String, Object> keyValues) {
		// update 2026-9-14 计数器由"清空"改为"保存-恢复":本方法对每个带命名参数的sql都会执行,
		// 若在展开期间发生嵌套解析(内层同样走本方法),原实现的finally clear会清掉外层的计数器,
		// 外层后续@secure-loop读取到null直接NPE(无法确定参数名序号)
		Integer previousCounter = SqlToyThreadDataHolder.getCounter();
		try {
			// 2025-5-17 增加threadLocal计数器，记录存在多少个@loop调用
			SqlToyThreadDataHolder.setCounter(0);
			// 这里是借用业务主键生成里面的宏处理模式来解决
			return MacroUtils.replaceMacros(queryStr, keyValues, null, false, macros, null);
		} finally {
			if (previousCounter == null) {
				SqlToyThreadDataHolder.clearCounter();
			} else {
				SqlToyThreadDataHolder.setCounter(previousCounter);
			}
		}
	}

	/**
	 * 解析数据库类型,dialect无法识别时尝试从运行时上下文获取
	 * 
	 * @param dialect
	 * @return
	 */
	private static int resolveDbType(String dialect) {
		int dbType = DataSourceUtils.getDBType(dialect);
		// dialect为null时,尝试从运行时上下文获取数据库类型
		if (dbType == DBType.UNDEFINE && SqlExecuteStat.get() != null) {
			dbType = SqlExecuteStat.get().getDbType();
		}
		return dbType;
	}

	/**
	 * update 2026-9-10 判断当前数据库是否将反斜杠视为转义字符(mysql系),
	 * 决定'...'字面量内\'是否终结字面量以及like的ESCAPE子句形态; 用户可通过SqlToyContext.backslashEscaping
	 * 强制定义:true=ESCAPE '\\'; false=ESCAPE '\' 解析次序:全局开关 >
	 * 真实连接档案(DBProfile,经DataSourceUtils统一获取) > 传入dbType;
	 * 真实连接dbType比配置方言更可信,kingbase即使mysql兼容sql_mode依旧单斜杠(原actuallyDBType==KINGBASE
	 * 单点判断被档案判定涵盖),同时覆盖真实连接为mysql系而传入dbType缺失(UNDEFINE)的场景
	 * 
	 * @param dbType
	 * @return
	 */
	public static boolean isBackslashEscapeDialect(int dbType) {
		if (SqlToyConstants.backslashEscaping != null) {
			return SqlToyConstants.backslashEscaping;
		}
		// 存在真实连接档案时统一以DBProfile为准
		DBProfile profile = DataSourceUtils.getCurrentDBProfile();
		if (profile != null) {
			return profile.isBackslashEscape();
		}
		return DataSourceUtils.isBackslashEscapeDbType(dbType);
	}

	/**
	 * update 2026-9-10 统一解析字面量反斜杠转义约定:全局开关优先,其次真实连接档案(DBProfile),
	 * 最后按配置方言回退;dialect为null时自动回退运行上下文(SqlExecuteStat/DBProfile),
	 * 供hasWith/hasUnion等手头无dbType的调用点使用
	 * 
	 * @param dialect 数据库方言,可为null
	 * @return true表示字面量内反斜杠为转义字符(mysql系)
	 */
	public static boolean isBackslashEscape(String dialect) {
		return isBackslashEscapeDialect(resolveDbType(dialect));
	}

	/**
	 * 将sql中'...'字符串字面量的内容替换为等长空格(字面量的引号保留),生成参数扫描用的掩码串,
	 * 规避字面量内的?和:xxx被误识别为参数(与JDBC驱动只识别字面量外占位符的语义对齐);
	 * 掩码串与原串长度、偏移完全一致,掩码串上的匹配位置可直接用于原串截取。
	 * 注意:@loop的循环内容以带引号字符串承载且其中的:param为合法语法,因此掩码只允许用于
	 * processLoop之后的阶段(processNamedParamsQuery、processLike),不可用于@loop解析自身。
	 * (getSqlParamsName 方法则必须在loop之前执行)
	 * 
	 * @param sql             原始sql
	 * @param backslashEscape true时\'不终结字面量(mysql系);false时仅''成对转义(标准SQL)
	 * @return 掩码串;sql不含单引号时原样返回(快速通道,常规sql零开销)
	 */
	public static String maskLiterals(String sql, boolean backslashEscape) {
		return SqlUtil.maskSqlLiterals(sql, backslashEscape);
	}

	/**
	 * 判断chars[index]处的引号是否被连续反斜杠转义(奇数为转义引号,偶数含0为真实终结引号),
	 * 仅backslashEscape=true时调用;基于原字符数组判断,不受掩码置空影响
	 * 
	 * @param chars
	 * @param index
	 * @return
	 */
	private static boolean isEscapedQuote(char[] chars, int index) {
		int backslashCnt = 0;
		int i = index - 1;
		while (i >= 0 && chars[i] == '\\') {
			backslashCnt++;
			i--;
		}
		return backslashCnt % 2 == 1;
	}

	/**
	 * 将sql中'...'字符串字面量内部的?替换为字面量?占位符(字面量外的参数占位?保留),
	 * 规避字面量内的?被#[...]、in(?)、null替换等阶段误当参数占位符导致计数错位或越界
	 * (与JDBC驱动只识别字面量外占位符的语义对齐);与maskLiterals共用扫描骨架。
	 * 
	 * @param sql             原始sql
	 * @param backslashEscape true时\'不终结字面量(mysql系);false时仅''成对转义(标准SQL)
	 * @return 处理后的sql;字面量内不含?时原样返回(快速通道)
	 */
	private static String escapeQuestionMarkInLiterals(String sql, boolean backslashEscape) {
		int quoteIndex = sql.indexOf('\'');
		if (quoteIndex == -1) {
			return sql;
		}
		char[] chars = sql.toCharArray();
		StringBuilder out = new StringBuilder(chars.length + 16);
		boolean inString = false;
		boolean replaced = false;
		int i = quoteIndex;
		out.append(chars, 0, quoteIndex);
		while (i < chars.length) {
			char c = chars[i];
			if (!inString) {
				if (c == '\'') {
					inString = true;
				}
				out.append(c);
				i++;
				continue;
			}
			if (c == '\'') {
				// \'转义引号(backslashEscape=true时),字面量未终结
				if (backslashEscape && isEscapedQuote(chars, i)) {
					out.append(c);
					i++;
					continue;
				}
				// ''成对转义:两个引号均为字面量内容
				if (i + 1 < chars.length && chars[i + 1] == '\'') {
					out.append(c);
					out.append(c);
					i += 2;
					continue;
				}
				// 终结引号
				inString = false;
				out.append(c);
				i++;
				continue;
			}
			if (c == '?') {
				out.append(LITERAL_QSMARK_PLACEHOLDER);
				replaced = true;
			} else {
				out.append(c);
			}
			i++;
		}
		if (!replaced) {
			return sql;
		}
		return out.toString();
	}

	/**
	 * 加工处理like 部分，给参数值增加%符号，同时转义用户输入中的_和%等LIKE通配符
	 * 
	 * @param sqlToyResult
	 * @param dialect      数据库方言
	 */
	private static void processLike(SqlToyResult sqlToyResult, String dialect) {
		if (null == sqlToyResult.getParamsValue() || sqlToyResult.getParamsValue().length == 0) {
			return;
		}
		int dbType = resolveDbType(dialect);
		// update 2026-9-15 like转义行为判定优先取realDBType:配置dialect覆盖场景
		// (如kingbase配postgresql)时,like转义按连接探测的真实库能力判定而非配置方言;
		// 无运行时上下文或未配置dialect时realDBType=dbType,行为不变
		DBProfile threadProfile = SqlToyThreadDataHolder.getDBProfile();
		if (threadProfile != null) {
			dbType = threadProfile.getRealDBType();
		}
		String queryStr = sqlToyResult.getSql();
		boolean isBackslashEscape = isBackslashEscapeDialect(dbType);
		// like ?的匹配与参数计数在字面量掩码串上执行(与原串等长,偏移可直接用于原串截取),
		// 规避字面量内的?被计入参数个数导致对位错乱(与JDBC驱动只识别字面量外占位符的语义对齐)
		String maskedSql = maskLiterals(queryStr, isBackslashEscape);
		Matcher m = LIKE_PATTERN.matcher(maskedSql);
		int paramCnt = 0;
		String likeValStr;
		StringBuilder sqlBuilder = null;
		int lastEnd = 0;
		String escapeClause = isBackslashEscape ? " ESCAPE '\\\\'" : " ESCAPE '\\'";
		// update 2026-9-10
		// clickhouse/impala/tdengine/starrocks/doris的LIKE默认转义符就是\,且不支持ESCAPE子句,
		// 追加任何ESCAPE都会语法错误(实测starrocks 4.1.4 where子句like后接ESCAPE报
		// "Unexpected input 'ESCAPE'",其like默认即按\转义,与clickhouse行为一致;
		// 实测doris 2.1.0同样报ParseException,与starrocks同源引擎一并排除)
		boolean supportEscapeClause = dbType != DBType.CLICKHOUSE && dbType != DBType.IMPALA
				&& dbType != DBType.TDENGINE && dbType != DBType.STARROCKS && dbType != DBType.DORIS;
		while (m.find()) {
			paramCnt = countArgMarks(maskedSql, m.start());
			likeValStr = (sqlToyResult.getParamsValue()[paramCnt] == null) ? null
					: sqlToyResult.getParamsValue()[paramCnt].toString();
			if (null == likeValStr) {
				continue;
			}
			// 已被escapeLike过滤器转义的%(\%)排除，避免干扰后续判断;按反斜杠奇偶判定:
			// \\%中的%是未转义通配符(前导\\为字面反斜杠),简单replace("\%","")会误剥离,
			// 导致like过滤器right模式补的%被当作字面量转义、前缀匹配退化为全模糊
			boolean hasUnescapedPercent = false;
			int backslashRun = 0;
			for (int i = 0; i < likeValStr.length() && !hasUnescapedPercent; i++) {
				char ch = likeValStr.charAt(i);
				if (ch == '\\') {
					backslashRun++;
				} else {
					if (ch == '%' && backslashRun % 2 == 0) {
						hasUnescapedPercent = true;
					}
					backslashRun = 0;
				}
			}
			// 判断转义后的值是否包含反斜杠,决定是否需要追加ESCAPE子句
			boolean needEscape = false;
			// 只要参数中已经有%符号，这种情况就不需要再加%符号了,否则会影响用户的查询意图
			if (hasUnescapedPercent) {
				// 仅转义_等特殊字符,避免用户输入的_被当作通配符
				String escaped = SqlUtil.escapeLikeValue(likeValStr, dbType, false);
				sqlToyResult.getParamsValue()[paramCnt] = escaped;
				needEscape = escaped.contains("\\");
			} else {
				// 值首尾不存在未转义的%符号,前后增加%作为通配符,并转义_和%等特殊字符
				String escaped = SqlUtil.escapeLikeValue(likeValStr, dbType, true);
				sqlToyResult.getParamsValue()[paramCnt] = "%".concat(escaped).concat("%");
				needEscape = escaped.contains("\\");
			}
			String tailAfterMatch = queryStr.substring(m.end()).trim().toLowerCase(Locale.ROOT);
			// 仅当值中有被转义的特殊字符且sql中尚无ESCAPE子句时才追加
			if (needEscape && supportEscapeClause && !tailAfterMatch.startsWith("escape")) {
				if (sqlBuilder == null) {
					sqlBuilder = new StringBuilder();
				}
				sqlBuilder.append(queryStr.substring(lastEnd, m.end()));
				sqlBuilder.append(escapeClause);
				lastEnd = m.end();
			}
		}
		if (sqlBuilder != null) {
			sqlBuilder.append(queryStr.substring(lastEnd));
			sqlToyResult.setSql(sqlBuilder.toString());
		}
	}

	/**
	 * update 2020-4-14 修复参数为null时,忽视了匹配的in(?) 处理sql 语句中的in 条件，功能有2类:
	 * <li>1、将字符串类型且条件值为逗号分隔的，将对应的sql 中的 in(?) 替换成in(具体的值)</li>
	 * <li>2、如果对应in (?)位置上的参数数据时Object[] 数组类型，则将in (?)替换成 in (?,?),具体问号个数由
	 * 数组长度决定</li>
	 * 
	 * @param sqlToyResult
	 */
	private static void processIn(SqlToyResult sqlToyResult) {
		if (null == sqlToyResult.getParamsValue() || sqlToyResult.getParamsValue().length == 0) {
			return;
		}
		int end = 0;
		String queryStr = sqlToyResult.getSql();
		Matcher m = IN_PATTERN.matcher(queryStr);
		boolean matched = m.find(end);
		if (!matched) {
			return;
		}
		int start = 0;
		Object[] paramsValue = sqlToyResult.getParamsValue();
		List paramValueList = CollectionUtil.arrayToList(paramsValue);
		// ?符合出现的次数累计
		int parameterMarkCnt = 0;
		// 通过 in (?) 扩展成 in (?,?,,,)多出来的参数量
		int incrementIndex = 0;
		StringBuilder lastSql = new StringBuilder();
		String partSql = null;
		Object[] inParamArray = null;
		String argValue;
		boolean overSize = false;
		int paramCnt = 0;
		Object loopAsValue;
		while (matched) {
			end = m.end();
			partSql = ARG_NAME;
			parameterMarkCnt = StringUtil.matchCnt(queryStr, ARG_REGEX, 0, end);
			// (t.field1,t.feild2) in (:param1,:param2) 或 (t.field1,t.feild2) in
			// ((:param1,:param2))模式
			paramCnt = StringUtil.matchCnt(m.group(), ARG_REGEX);
			overSize = false;
			if (paramCnt > 1) {
				int startIndex = parameterMarkCnt - paramCnt;
				// 普通非数组类型数量
				int commTypeCnt = 0;
				int arrayTypeCnt = 0;
				for (int i = 0; i < paramCnt; i++) {
					loopAsValue = paramsValue[startIndex + i];
					if (loopAsValue == null) {
						commTypeCnt++;
					} else {
						if (loopAsValue.getClass().isArray() || loopAsValue instanceof Collection) {
							arrayTypeCnt++;
						} else {
							commTypeCnt++;
						}
					}
				}
				// 直接组织好的(?,?,?) 语句
				if (commTypeCnt == paramCnt) {
					partSql = StringUtil.loopAppendWithSign(ARG_NAME, ",", paramCnt);
					// 参数非数组(全部为null也是一种特例场景) in 后面是(()) 形式，要额外增加()，后面in ("+partSql+") 重新构成双括号
					// 是(t1.a,t1.b) in (?,?) 形式,也需要补充一层括号()
					if (StringUtil.matches(m.group().trim(), "(\\(\\s*){2}")
							|| isMoreFieldIn(queryStr.substring(start, m.start()))) {
						partSql = "(".concat(partSql).concat(")");
					}
				} else {
					// update 2025-02-26 (a,b) in (:list.item,:staffId) 只需要其中一个值为数组即可
					if (arrayTypeCnt == 0) {
						throw new IllegalArgumentException(
								"invalid parameter values for multi-field in:(field1,field2) in (:field1Set,:field2Set), at least one parameter must be an array and none can be null, please check!");
					}
					String loopArgs = "(".concat(StringUtil.loopAppendWithSign(ARG_NAME, ",", paramCnt)).concat(")");
					List<Object[]> inParamsList = new ArrayList<Object[]>();
					// 取in中的数组长度
					int inParamSize = 1;
					for (int i = 0; i < paramCnt; i++) {
						loopAsValue = paramsValue[startIndex + i];
						if (loopAsValue != null) {
							if (loopAsValue instanceof Collection) {
								inParamSize = ((Collection) loopAsValue).size();
								break;
							} else if (loopAsValue instanceof Object[]) {
								inParamSize = ((Object[]) loopAsValue).length;
								break;
							}
						}
					}
					for (int i = 0; i < paramCnt; i++) {
						loopAsValue = paramsValue[startIndex + i];
						if (loopAsValue instanceof Collection) {
							inParamArray = ((Collection) loopAsValue).toArray();
						} else if (loopAsValue instanceof Object[]) {
							inParamArray = CollectionUtil.convertArray(loopAsValue);
						} else {
							// 非数组，构造成等长数组
							inParamArray = new Object[inParamSize];
							for (int k = 0; k < inParamSize; k++) {
								inParamArray[k] = loopAsValue;
							}
						}
						inParamsList.add(inParamArray);
						if (i > 0 && (inParamArray.length != inParamsList.get(i - 1).length)) {
							throw new IllegalArgumentException(
									"array parameter lengths of multi-field in:(field1,field2) in (:field1Set,:field2Set) are inconsistent, expect ["
											+ inParamArray.length + "] but found [" + inParamsList.get(i - 1).length
											+ "]");
						}
					}
					// 去除重复
					inParamsList = CollectionUtil.clearRepeat(inParamsList);
					int inArgLength = inParamsList.get(0).length;
					// 超过1000长度，进行(name in (?,?) or name in (?,?)) 分割
					if (inArgLength > 1000) {
						overSize = true;
						partSql = wrapOverSizeInSql(queryStr.substring(start, m.start()), loopArgs, inArgLength);
						lastSql.append(" ").append(partSql).append(" ");
					} else if (inArgLength == 0) {
						partSql = "(".concat(StringUtil.loopAppendWithSign("null", ",", paramCnt)).concat(")");
					} else {
						// 循环组合成in(?,?*)
						partSql = StringUtil.loopAppendWithSign(loopArgs, ",", inArgLength);
					}
					for (int i = 0; i < paramCnt; i++) {
						paramValueList.remove(startIndex + incrementIndex);
					}
					int addIndex = startIndex + incrementIndex;
					for (int i = 0; i < inArgLength; i++) {
						for (int j = 0; j < paramCnt; j++) {
							paramValueList.add(addIndex, inParamsList.get(j)[i]);
							addIndex++;
						}
					}
					incrementIndex += inArgLength * paramCnt - paramCnt;
				}
			} // 单个?，且值为null不在processIn中处理，最终replaceNull统一处理
			else if (null != paramsValue[parameterMarkCnt - 1]) {
				Object inValueObject = paramsValue[parameterMarkCnt - 1];
				// 数组或集合数据类型
				if (inValueObject.getClass().isArray() || inValueObject instanceof Collection) {
					// update 2024-11-19 增加了对Collection数据类型的处理
					// 增加去除重复功能
					if (inValueObject instanceof HashSet) {
						inParamArray = ((HashSet) inValueObject).toArray();
					} else if (inValueObject instanceof Collection) {
						inParamArray = new HashSet((Collection) inValueObject).toArray();
					} else {
						inParamArray = new HashSet(Arrays.asList(CollectionUtil.convertArray(inValueObject))).toArray();
					}
					int inArgLength = inParamArray.length;
					// 超过1000长度，进行(name in (?,?) or name in (?,?)) 分割
					if (inArgLength > 1000) {
						overSize = true;
						partSql = wrapOverSizeInSql(queryStr.substring(start, m.start()), ARG_NAME, inArgLength);
						lastSql.append(BLANK).append(partSql).append(BLANK);
					} else if (inArgLength == 0) {
						partSql = "null";
					} else {
						// 循环组合成in(?,?*)
						partSql = StringUtil.loopAppendWithSign(ARG_NAME, ",", inArgLength);
					}
					paramValueList.remove(parameterMarkCnt - 1 + incrementIndex);
					paramValueList.addAll(parameterMarkCnt - 1 + incrementIndex,
							CollectionUtil.arrayToList(inParamArray));
					incrementIndex += inArgLength - 1;
				}
				// 逗号分隔的条件参数
				else if (paramsValue[parameterMarkCnt - 1] instanceof String) {
					argValue = (String) paramsValue[parameterMarkCnt - 1];
					// update 2023-11-21 增强field in (?) 参数值是单个字符串的处理(针对组装参数拼接场景)，避免sql注入
					// 1、用逗号进行切割，校验是'xxx','xxxx1'或"a","b" 或 122,233 三种形式
					// 2、无逗号分割：'abc'或"abc"或123 三种形式
					if (SqlUtil.validateInArg(argValue)) {
						partSql = argValue;
						paramValueList.remove(parameterMarkCnt - 1 + incrementIndex);
						incrementIndex--;
					}
				}
			}

			// 用新的?,?,,, 代替原本单? 号
			if (!overSize) {
				lastSql.append(queryStr.substring(start, m.start())).append(" in (").append(partSql).append(") ");
			}
			start = end;
			matched = m.find(end);
		}
		// 添加尾部sql
		if (end != 0 && null != partSql) {
			lastSql.append(queryStr.substring(end));
			sqlToyResult.setSql(lastSql.toString());
			sqlToyResult.setParamsValue(paramValueList.toArray());
		}
	}

	/**
	 * 构造条件参数数组长度超过1000情况下的in 语句
	 * 
	 * @param sqlPart
	 * @param loopArgs
	 * @param paramsSize
	 * @return
	 */
	private static String wrapOverSizeInSql(String sqlPart, String loopArgs, int paramsSize) {
		String sql = sqlPart.trim();
		// 判断是否 t.field not in (?) 模式
		int notIndex = StringUtil.matchIndex(sql.toLowerCase(Locale.ROOT), NOT_IN_REGEX);
		boolean isNotIn = false;
		if (notIndex > 0) {
			isNotIn = true;
			// 剔除掉not和not前面的空白
			sql = sql.substring(0, notIndex);
		}
		sql = " ".concat(sql);
		int paramIndex;
		String paramName;
		// MORE_IN_FIELDS_REGEX = "[\\s\\(\\)\\}\\{\\]\\[]";
		// in 前面的参数可能是(t.field||'') 或concat(t.field1,t.field2),确保精准的切取到参数
		if (sql.trim().endsWith(")")) {
			String reverseSql = new StringBuilder(sql).reverse().toString();
			// "concat(a,b)" 反转后 ")b,a(tacnoc" 找到对称的(符号位置
			int symIndex = StringUtil.getSymMarkIndex(")", "(", reverseSql, 0);
			int start = sql.length() - symIndex - 1;
			paramIndex = StringUtil.matchLastIndex(sql.substring(0, start), MORE_IN_FIELDS_REGEX) + 1;
			paramName = sql.substring(paramIndex);
		} else {
			// 提取出sql in 前面的实际字段名称(空白、括号等),如: and t.order_id 结果:t.order_id
			paramIndex = StringUtil.matchLastIndex(sql, MORE_IN_FIELDS_REGEX) + 1;
			paramName = sql.substring(paramIndex);
		}
		sql = sql.substring(0, paramIndex);
		StringBuilder result = new StringBuilder(sql);
		result.append(" (");
		int index = 0;
		// 组织条件，not in 为 t.field not in () and t.field not in ()
		// in 为t.field in () or t.field in ()
		while (paramsSize > 0) {
			result.append(BLANK);
			if (index > 0) {
				if (isNotIn) {
					result.append(" and ");
				} else {
					result.append(" or ");
				}
			}
			result.append(paramName);
			if (isNotIn) {
				result.append(" not in (");
			} else {
				result.append(" in (");
			}
			result.append(StringUtil.loopAppendWithSign(loopArgs, ",", (paramsSize > 1000) ? 1000 : paramsSize));
			result.append(") ");
			paramsSize = paramsSize - 1000;
			index++;
		}
		result.append(") ");
		return result.toString();
	}

	/**
	 * add 2024-08-10
	 *
	 * 判断sql是否是 (t.id,t.name) in (?,?) 多字段in场景
	 * 
	 * @param sqlPart
	 * @return
	 */
	private static boolean isMoreFieldIn(String sqlPart) {
		String sql = sqlPart.trim();
		// 判断是否 t.field not in (?) 模式
		int notIndex = StringUtil.matchIndex(sql.toLowerCase(Locale.ROOT), NOT_IN_REGEX);
		if (notIndex > 0) {
			// 剔除掉not和not前面的空白
			sql = sql.substring(0, notIndex);
		}
		sql = " ".concat(sql);
		int paramIndex;
		String paramName;
		// MORE_IN_FIELDS_REGEX = "[\\s\\(\\)\\}\\{\\]\\[]";
		// in 前面的参数可能是(t.field||'') 或concat(t.field1,t.field2),确保精准的切取到参数
		if (sql.trim().endsWith(")")) {
			String reverseSql = new StringBuilder(sql).reverse().toString();
			// "concat(a,b)" 反转后 ")b,a(tacnoc" 找到对称的(符号位置
			int symIndex = StringUtil.getSymMarkIndex(")", "(", reverseSql, 0);
			int start = sql.length() - symIndex - 1;
			paramIndex = StringUtil.matchLastIndex(sql.substring(0, start), MORE_IN_FIELDS_REGEX) + 1;
			paramName = sql.substring(paramIndex);
		} else {
			// 提取出sql in 前面的实际字段名称(空白、括号等),如: and t.order_id 结果:t.order_id
			paramIndex = StringUtil.matchLastIndex(sql, MORE_IN_FIELDS_REGEX) + 1;
			paramName = sql.substring(paramIndex);
		}
		if (paramName.contains(",")) {
			return true;
		}
		return false;
	}

	/**
	 * 处理因字符串截取后where后面出现and 或 or 的情况,通过此功能where 后面就无需写1=1,sqltoy自动补充或去除1=1(where
	 * 后面有and 或 or则会自动去除1=1)
	 * 
	 * @param preSql
	 * @param markContentSql
	 * @param isEndWithAndOr
	 * @param tailSql
	 * @return
	 */
	/**
	 * update 2026-10-17 拼接完成后追加括号组内悬挂 and/or 连接符清理: #[...] 片段剔除后,括号组内可能残留悬挂的
	 * and/or(如 and ( or t.b=:b )),统一在此收口。
	 */
	public static String processWhereLinkAnd(String preSql, String markContentSql, boolean isEndWithAndOr,
			String tailSql) {
		return cleanDanglingConnectorInParens(
				processWhereLinkAndInternal(preSql, markContentSql, isEndWithAndOr, tailSql));
	}

	private static String processWhereLinkAndInternal(String preSql, String markContentSql, boolean isEndWithAndOr,
			String tailSql) {
		String subStr = markContentSql.concat(tailSql);
		String tmp = subStr.trim();
		int index = matchIndexAtEnd(preSql, WHERE_END_PATTERN, 'e');
		// 前部分sql以where 结尾，后部分sql以and 或 or 开头的拼接,剔除or 和and
		if (index >= 0) {
			// where 后面拼接的条件语句是空白,剔除where
			if ("".equals(tmp)) {
				return preSql.substring(0, index + 1).concat(" ");
			}
			// and 概率更高优先判断，剔除and 或 or
			if (matchesAtStart(tmp, AND_START_PATTERN)) {
				return preSql.concat(" ").concat(subStr.trim().substring(3)).concat(" ");
			} else if (matchesAtStart(tmp, OR_START_PATTERN)) {
				return preSql.concat(" ").concat(subStr.trim().substring(2)).concat(" ");
			} else if ("".equals(markContentSql.trim())) {
				String tailTrim = tailSql.trim();
				// 排除部分场景直接剔除where 语句
				// 以where拼接")" 开头字符串,剔除where
				if (tailTrim.startsWith(")")) {
					return preSql.substring(0, index + 1).concat(" ").concat(tailSql).concat(" ");
				} // where 后面跟order by、group by、left join、right join、full join、having、union、limit
				else if (matchesAtStart(tailTrim, WHERE_CLOSE_START_PATTERN)) {
					// 删除掉where
					return preSql.substring(0, index + 1).concat(" ").concat(tailSql).concat(" ");
				} // where 后面非关键词增加1=1
				else {
					// 注意这里1=1 要保留，where #[被剔除内容] limit 10，就会出现where limit
					// where #[field1=:val1 and] field2=:val2, and在前面#[]中形式，去除#[field1=:val1 and]
					if (isEndWithAndOr) {
						return preSql.concat(" ").concat(tailSql).concat(" ");
					} else {
						return preSql.concat(" 1=1 ").concat(tailSql).concat(" ");
					}
				}
			}
		}
		// update 2017-12-4 where 1=1 结尾
		index = matchIndexAtEnd(preSql, WHERE_ONE_EQUAL_PATTERN, '1');
		if (index >= 0) {
			// 剔除1=1 进行sql拼接
			if (matchesAtStart(tmp, AND_START_PATTERN)) {
				// index+1 因为正则表达式是\\Wwhere,保留where前的非字母字
				return preSql.substring(0, index + 1).concat(" where ").concat(subStr.trim().substring(3)).concat(" ");
			} else if (matchesAtStart(tmp, OR_START_PATTERN)) {
				return preSql.substring(0, index + 1).concat(" where ").concat(subStr.trim().substring(2)).concat(" ");
			} else if (tmp.startsWith(")")) {
				return preSql.substring(0, index + 1).concat(subStr).concat(" ");
			} else if (matchesAtStart(tmp, WHERE_CLOSE_START_PATTERN)) {
				return preSql.substring(0, index + 1).concat(subStr).concat(" ");
			} else if (!"".equals(markContentSql.trim())) {
				// @blank开头，保持1=1
				if (matchesAtStart(tmp, BLANK_START_PATTERN)) {
					return preSql.concat(" ").concat(subStr).concat(" ");
				} else {
					return preSql.substring(0, index + 1).concat(" where ").concat(subStr).concat(" ");
				}
			}
		}
		// update 语句 set 后面连接逗号"," 情况下去除逗号
		// modify 2019-7-16
		if (matchIndexAtEnd(preSql, UPDATE_SET_PATTERN, 't') >= 0 && tmp.startsWith(",")) {
			return preSql.concat(" ").concat(subStr.trim().substring(1)).concat(" ");
		}
		return preSql.concat(" ").concat(subStr);
	}

	/**
	 * 当sql语句中对应?号的值为null时，将该?号用字符串null替换 其意义在于jdbc 对null参数必须要指定NULL
	 * TYPE,为了保证通用性，将null部分数据参数 直接改为 t.field is (not) null
	 * 
	 * @param sqlToyResult
	 * @param afterParamIndex
	 */
	public static void replaceNull(SqlToyResult sqlToyResult, int afterParamIndex) {
		if (null == sqlToyResult.getParamsValue()) {
			return;
		}
		String sql = sqlToyResult.getSql().concat(BLANK);
		int index = StringUtil.indexOrder(sql, ARG_NAME, afterParamIndex);
		if (index == -1) {
			return;
		}
		List paramList = CollectionUtil.arrayToList(sqlToyResult.getParamsValue());
		String preSql;
		String tailSql;
		String sqlPart;
		int compareIndex;
		// 将条件值为null的替换到sql中，同时剔除该参数
		for (int i = 0; i < paramList.size(); i++) {
			if (null == paramList.get(i)) {
				preSql = sql.substring(0, index);
				tailSql = sql.substring(index + 1);
				// 先判断不等于
				compareIndex = StringUtil.matchIndex(preSql, NOT_EQUAL_PATTERN);
				sqlPart = " is not ";
				// 判断等于
				if (compareIndex == -1) {
					compareIndex = StringUtil.matchIndex(preSql, EQUAL_PATTERN);
					if (compareIndex != -1) {
						// update field=?或sql中没有where
						if (StringUtil.matches(preSql, UPDATE_EQUAL_PATTERN)
								|| !StringUtil.matches(preSql.concat(BLANK), WHERE_PATTERN)) {
							compareIndex = -1;
						}
					}
					// [^><!]= 非某个字符开头，要往后移动一位
					if (compareIndex != -1) {
						compareIndex = compareIndex + 1;
					}
					sqlPart = " is ";
				}
				// 存在where条件参数为=或<> 改成is (not) null
				if (compareIndex != -1) {
					preSql = preSql.substring(0, compareIndex).concat(sqlPart);
				}
				sql = preSql.concat("null").concat(tailSql);
				paramList.remove(i);
				i--;
				index = sql.indexOf(ARG_NAME, index);
			} else {
				index = sql.indexOf(ARG_NAME, index + 1);
			}
		}
		sqlToyResult.setSql(sql);
		sqlToyResult.setParamsValue(paramList.toArray());
	}

	/**
	 * 将动态的sql解析组合成一个SqlToyConfig模型，以便统一处理
	 * 
	 * @param querySql
	 * @param dialect  当前的数据库类型,默认为null不指定
	 * @param sqlType
	 * @return
	 */
	public static SqlToyConfig parseSqlToyConfig(String querySql, String dialect, SqlType sqlType) {
		SqlToyConfig sqlToyConfig = new SqlToyConfig(dialect);
		// debug模式下面关闭sql打印
		if (StringUtil.matches(querySql, SqlToyConstants.NOT_PRINT_REGEX)) {
			sqlToyConfig.setShowSql(false);
		} else if (StringUtil.matches(querySql, SqlToyConstants.DO_PRINT_REGEX)) {
			sqlToyConfig.setShowSql(true);
		}
		// 是否忽视空记录
		sqlToyConfig.setIgnoreEmpty(StringUtil.matches(querySql, SqlToyConstants.IGNORE_EMPTY_REGEX));
		// 2025-2-3 增加SqlUtil.uniformFastMarks逻辑,通过/*@fast_start*/注释方式代替@fast便于sql调试
		// 清理sql中的一些注释、以及特殊的符号;字面量转义约定须在clearMark/clearMistyChars前解析,
		// 避免mysql系\'字面量内的注释标记/换行被误处理
		int dbType = resolveDbType(dialect);
		boolean backslashEscape = isBackslashEscapeDialect(dbType);
		String originalSql = SqlUtil
				.clearMistyChars(SqlUtil.clearMark(SqlUtil.uniformFastMarks(querySql), backslashEscape, dbType), BLANK,
						backslashEscape)
				.concat(BLANK);
		// update 2026-10-13 虚表宏@virtualTable()按方言展开为伪表或剔除(须在函数/保留字转换前,
		// 展开后的from dual参与后续统一处理;解析期随SqlToyConfig固化,realDialectFirst惰性层
		// 只做函数/保留字形态转换不还原宏,宏形态仅在解析方言下生效)
		// 保留展开宏前的转换输入,供其他方言从同一语句重新适配:
		// @virtualTable 的展开结果依赖目标方言(伪表族from dual/空from),若先按源方言展开再缓存
		// sourceSql,后续切到其它方言会残留向源方言的dual或缺少from;转换产物不可逆,如to_char→strftime
		String sourceSql = originalSql;
		originalSql = expandVirtualTable(originalSql, dialect);
		// 对sql中的函数进行特定数据库方言转换
		originalSql = FunctionUtils.getDialectSql(originalSql, dialect);
		// 对关键词根据数据库类型进行转换,比如mysql的 ``变成mssql时变为[]
		originalSql = ReservedWordsUtil.convertSql(originalSql, DataSourceUtils.getDBType(dialect));
		// 将${paramName}或${:paramName}替换为@value(:paramName)
		originalSql = SqlUtil.replaceEmbedSqlParams(originalSql);
		// update 2026-9-10 字面量转义约定按方言解析一次,hasWith/hasUnion/参数提取共用
		// (掩码须与方言一致,否则mysql系\'字面量掩码错位后with/union判定与参数提取互相矛盾)
		// 判定是否有with查询模式
		sqlToyConfig.setHasWith(hasWith(originalSql, backslashEscape));
		// 判定是否有union语句(先验证有union 然后再精确判断union 是否有效,在括号内的局部union 不起作用)
		sqlToyConfig.setHasUnion(SqlUtil.hasUnion(originalSql, false, backslashEscape));
		FastSqlParts fast = SqlType.search.equals(sqlType) ? splitFastSql(originalSql) : null;
		if (fast == null) {
			sqlToyConfig.setSql(originalSql);
		} else {
			sqlToyConfig.setSql(fast.unwrap());
			sqlToyConfig.setIgnoreBracket(fast.hasOuterBrackets());
			sqlToyConfig.setFastSql(fast.innerSql());
			sqlToyConfig.setFastPreSql(fast.preSql());
			sqlToyConfig.setFastTailSql(fast.tailSql());
			sqlToyConfig.setHasFast(true);
		}
		sqlToyConfig.setSqlType(sqlType);
		// 提取with fast查询语句
		processFastWith(sqlToyConfig, dialect);
		// 提取sql中的参数名称(按方言转义规则掩码,mysql系\'字面量后的真参数不被掩掉)
		sqlToyConfig.setParamsName(getSqlParamsName(sqlToyConfig.getSql(dialect), true, backslashEscape));
		sqlToyConfig.setSourceSql(sourceSql);
		return sqlToyConfig;
	}

	private static FastSqlParts splitFastSql(String sql) {
		Matcher matcher = FAST_PATTERN.matcher(sql);
		if (!matcher.find()) {
			return null;
		}
		String matched = matcher.group();
		int closing = StringUtil.getSymMarkIndexSkipQuoted("(", ")", matched, 0);
		String preSql = sql.substring(0, matcher.start());
		String innerSql = matched.substring(matched.indexOf('(') + 1, closing);
		String tailSql = sql.substring(matcher.start() + closing + 1);
		boolean hasOuterBrackets = preSql.trim().endsWith("(") && tailSql.trim().startsWith(")");
		return new FastSqlParts(preSql, innerSql, tailSql, hasOuterBrackets);
	}

	// jre8同步适配:6.0为record,改写为普通不可变类,保留组件方法名以兼容既有调用
	private static final class FastSqlParts {
		private final String preSql;
		private final String innerSql;
		private final String tailSql;
		private final boolean hasOuterBrackets;

		FastSqlParts(String preSql, String innerSql, String tailSql, boolean hasOuterBrackets) {
			this.preSql = preSql;
			this.innerSql = innerSql;
			this.tailSql = tailSql;
			this.hasOuterBrackets = hasOuterBrackets;
		}

		String preSql() {
			return preSql;
		}

		String innerSql() {
			return innerSql;
		}

		String tailSql() {
			return tailSql;
		}

		boolean hasOuterBrackets() {
			return hasOuterBrackets;
		}

		String unwrap() {
			return hasOuterBrackets ? preSql.concat(innerSql).concat(tailSql)
					: preSql.concat(" (").concat(innerSql).concat(") ").concat(tailSql);
		}
	}

	/** 将快分页片段还原为可引用的 SQL，保留已有的外围括号。 */
	public static String unwrapFastSql(String sql) {
		FastSqlParts fast = splitFastSql(sql);
		return fast == null ? sql : fast.unwrap();
	}

	/**
	 * count sql统一解析入口:保留源码供跨方言重新适配,产物按当前方言清注释/函数/保留字/embed转换
	 */
	public static void configureCountSql(SqlToyConfig config, String sql, String dialect) {
		if (StringUtil.isBlank(sql)) {
			config.setCountSql(sql);
			return;
		}
		config.setCountSql(parseCountSql(sql, dialect));
		config.setSourceCountSql(sql);
	}

	public static String parseCountSql(String sql, String dialect) {
		int dbType = resolveDbType(dialect);
		boolean backslashEscape = isBackslashEscapeDialect(dbType);
		String cleaned = SqlUtil.clearMistyChars(SqlUtil.clearMark(sql, backslashEscape, dbType), BLANK, backslashEscape)
				.concat(BLANK);
		// count-sql与主sql保持同一虚表宏展开口径(按目标方言生成from dual或剔除from)
		cleaned = expandVirtualTable(cleaned, dialect);
		cleaned = ReservedWordsUtil.convertSql(FunctionUtils.getDialectSql(cleaned, dialect),
				DataSourceUtils.getDBType(dialect));
		return SqlUtil.replaceEmbedSqlParams(cleaned);
	}

	/**
	 * update 2026-10-13 虚表宏@virtualTable()按方言展开(兼容别名@dual()/@dummyTable(),三名共用
	 * 同一展开逻辑,均忽略大小写)
	 * <p>
	 * 场景:"select 常量行 union 真实查询"的sql(如字典缓存兜底行 select '0' id,'全局' name union select
	 * id,name from t)在oracle/db2/hana必须挂伪表,而pg/mysql/sqlserver等支持无from的
	 * select。统一写法:select '0' id,'全局' name @virtualTable() union select id,name from
	 * t, 由本方法按解析方言展开,不再需要手写from dual(在pg/sqlserver上报语法错)或删掉dual
	 * (在oracle上报ORA-00923)二选一。
	 * <p>
	 * update 2026-11-16 兼容前置from写法(更贴近标准sql直觉):select 1 v from @virtualTable()
	 * 也按同一规则展开——伪表族复用前置from(如select 1 v from dual,不会出现from from
	 * dual),无from族将from与宏一并剔除(如select 1 v,不会残留悬空from);from与宏之间允许
	 * 空白/换行且不区分大小写,前置from仅在"from+空白+宏"直接相邻时被消费。from必须是完整
	 * 关键字(词边界匹配),address_from/from_x/transform等标识符内的from不触发前缀;匹配前
	 * 按方言转义规则将单引号字面量内容掩为等长空白,字面量内的from/@virtualTable()不参与
	 * 展开,字面量内容原样保留。宏前不写from的既有写法(@virtualTable()自动补from)行为
	 * 不变。入参应为已剔除注释的sql(parseSqlToyConfig在clearMark/clearMistyChars后调用),
	 * 别名@dual()/@dummyTable()与正式名等价。
	 * <p>
	 * 伪表映射对齐各Dialect实现自身生成merge语句所用伪表(OracleDialect/DB2Dialect/HanaDialect
	 * 的VIRTUAL_TABLE常量):oracle系(oracle/oracle11/dm/oceanbase)→dual;db2→sysibm.sysdummy1;
	 * hana→dummy。其余方言(mysql/mysql57/tidb/doris/starrocks、postgresql/postgresql14/gaussdb/
	 * mogdb/opengauss/stardb/vastbase/oscar/kingbase/highgo、sqlserver、sqlite、h2、clickhouse、
	 * impala、tdengine)的merge生成sql本身即无伪表——原生支持无from select,剔除宏输出空白;
	 * mongo/es非sql方言、undefine未识别,同样剔除。展开发生在解析期随SqlToyConfig固化(同函数/
	 * 保留字转换时机),realDialectFirst运行期惰性层不感知宏(仅做函数/保留字形态转换),跨方言多
	 * 数据源场景以解析方言的展开结果执行;新增DBType若未纳入下方分支,default剔除并经由
	 * VirtualTableMacroTest.allDbTypesCovered反射穷举断言暴露
	 * 
	 * @param sql
	 * @param dialect
	 * @return
	 */
	public static String expandVirtualTable(String sql, String dialect) {
		if (StringUtil.isBlank(sql) || !sql.contains("@")) {
			return sql;
		}
		// update 2026-11-16 from判定基于真实sql结构:有单引号字面量时先按方言转义规则掩为
		// 等长空白再定位,字面量内的from/@virtualTable()不参与展开;无单引号时直接用原串;
		// 掩码串等长,匹配下标可直接回写原串,字面量内容保持原样
		String matchSql = sql.indexOf('\'') == -1 ? sql : maskLiterals(sql, isBackslashEscape(dialect));
		// 匹配范围含可选的前置from(+空白),from与宏作为整体一次替换:
		// 剔除型不会留下悬空from,伪表族也不会叠加出from from dual
		Matcher matcher = VIRTUAL_TABLE_FROM_PATTERN.matcher(matchSql);
		if (!matcher.find()) {
			return sql;
		}
		// update 2026-10-13 虚表判定收敛到DataSourceUtils.getVirtualTable单一事实源,
		// DBProfile.getVirtualTable为本方法的档案持有者快速通道(零重复映射)
		String virtualTable = DataSourceUtils.getVirtualTable(DataSourceUtils.getDBType(dialect));
		// 无虚表的方言返回空串,展开为空白(宏连同可能的前置from一并剔除);
		// 有虚表的展开为" from xxx "(前置from已被匹配范围消费,只保留一个from)
		String replacement = StringUtil.isBlank(virtualTable) ? BLANK : " from " + virtualTable + " ";
		StringBuilder result = new StringBuilder(sql.length() + 16);
		int lastEnd = 0;
		do {
			result.append(sql, lastEnd, matcher.start());
			result.append(replacement);
			lastEnd = matcher.end();
		} while (matcher.find());
		result.append(sql, lastEnd, sql.length());
		return result.toString();
	}

	/**
	 * 提取fastWith(@fast 涉及到的cte 查询,这里是很别致的地方，假如sql中存在with as t1 (),t2 (),t3 ()
	 * select * from @fast(t1,t2) 做count查询时将执行: with as t1(),t2 () select count(1)
	 * from xxx,而不会额外的多执行t3)
	 * 
	 * @param sqlToyConfig
	 * @param dialect
	 */
	public static void processFastWith(SqlToyConfig sqlToyConfig, String dialect) {
		// 不存在fast 和with 不做处理
		if (!sqlToyConfig.isHasFast() || !sqlToyConfig.isHasWith()) {
			return;
		}
		// 提取with as 和fast部分的sql，用于分页或取随机记录查询记录数量提供最简sql
		SqlWithAnalysis sqlWith = new SqlWithAnalysis(sqlToyConfig.getSql(dialect), DataSourceUtils.getDBType(dialect));
		// 存在with xxx as () 形式的查询
		if (null != sqlWith.getWithSqlSet()) {
			String[] aliasTableAs;
			int endIndex = -1;
			int withSqlSize = sqlWith.getWithSqlSet().size();
			// 判定fast查询引用到第几个位置的with
			for (int i = withSqlSize - 1; i >= 0; i--) {
				aliasTableAs = sqlWith.getWithSqlSet().get(i);
				if (StringUtil.matches(sqlToyConfig.getFastSql(dialect).concat(BLANK),
						"\\W".concat(aliasTableAs[0]).concat("\\W"))) {
					endIndex = i;
					sqlToyConfig.setFastWithIndex(endIndex);
					break;
				}
			}
			// 组装with xx as () +fastsql
			if (endIndex != -1) {
				if (endIndex == withSqlSize - 1) {
					sqlToyConfig.setFastWithSql(sqlWith.getWithSql());
				} else {
					StringBuilder buffer = new StringBuilder();
					for (int i = 0; i < endIndex + 1; i++) {
						aliasTableAs = sqlWith.getWithSqlSet().get(i);
						if (i == 0) {
							buffer.append(" with ").append(aliasTableAs[3]);
						}
						if (i > 0) {
							// update 2022-12-09 前后增加空格，避免mysql新驱动的缺陷
							buffer.append(" , ").append(aliasTableAs[3]);
						}
						buffer.append(" ");
						// aliasTableAs 结构{aliasName,as和括号之间的字符串,as内容,with 和aliasTable之间的参数}
						buffer.append(aliasTableAs[0]).append(aliasTableAs[4]).append(" as ").append(aliasTableAs[1])
								.append(" ( ").append(aliasTableAs[2]).append(" ) ");
					}
					sqlToyConfig.setFastWithSql(buffer.toString());
				}
			}
		}
	}

	/**
	 * 处理 "@if() ] #[@elseif() ] #[@else() "中间内容体
	 * 
	 * @param contentSql
	 * @param startMark
	 * @param endMark
	 * @param namedPattern
	 * @param paramsList
	 * @param preSql
	 * @param preParamsCnt
	 * @param ifLogicCnt
	 * @param offset
	 * @param sqlParamType 0:?常规sql;1:elastich sql;2:mongodb
	 * @return
	 */
	public static String processIfLogic(String contentSql, String startMark, String endMark, Pattern namedPattern,
			List paramsList, String preSql, int preParamsCnt, int ifLogicCnt, int offset, int sqlParamType) {
		if (ifLogicCnt == 0) {
			return contentSql;
		}
		List<IfLogicModel> ifLogicModelAry = new ArrayList<>();
		// @if() ] #[@elseif() ] #[@else()构造#[@if() ] #[@elseif() ] #[@else()
		// ],统一格式再处理
		String fullIfSql = startMark.concat(contentSql).concat(endMark);
		int start;
		int end;
		int ifEnd;
		int ifStart;
		// #[@if() and xxx] 剔除@if() 之外的and xxx部分sql
		String sqlPart;
		int preParamsAccount = preParamsCnt;
		boolean logicResult = false;
		int startMarkLenght = startMark.length();
		int endMarkLength = endMark.length();
		// 1:@if();2:@elseif();3:@else
		int logicType = 0;
		String realStartMark = startMark.equals(SQL_PSEUDO_START_MARK) ? SQL_PSEUDO_SYM_START_MARK : startMark;
		for (int i = 0; i < ifLogicCnt; i++) {
			logicType = 0;
			IfLogicModel ifLogicModel = new IfLogicModel();
			start = fullIfSql.indexOf(startMark);
			end = StringUtil.getSymMarkIndex(realStartMark, endMark, fullIfSql, 0);
			if (start == -1 || end == -1) {
				break;
			}
			sqlPart = fullIfSql.substring(start + startMarkLenght, end);
			ifLogicModel.setPreParamsCnt(preParamsAccount);
			ifLogicModel.setParamsCnt(StringUtil.matchCnt(sqlPart, namedPattern, offset));
			// 下一组if中的前面的参数数量
			preParamsAccount = preParamsAccount + ifLogicModel.getParamsCnt();
			if ((ifStart = StringUtil.matchIndex(sqlPart, START_IF_PATTERN)) >= 0) {
				logicType = 1;
			} else if ((ifStart = StringUtil.matchIndex(sqlPart, START_ELSEIF_PATTERN)) >= 0) {
				logicType = 2;
			} else if ((ifStart = StringUtil.matchIndex(sqlPart, START_ELSE_PATTERN)) >= 0) {
				logicType = 3;
			} else if ((ifStart = StringUtil.matchIndex(sqlPart, IF_PATTERN)) >= 0 && ifLogicCnt == 1) {
				logicType = 1;
			}
			ifLogicModel.setType(logicType);
			// @if() 和@elseif()
			if (logicType == 1 || logicType == 2) {
				ifEnd = StringUtil.getSymMarkIndex("(", ")", sqlPart, ifStart);
				ifLogicModel.setLogicExpression(sqlPart.substring(sqlPart.indexOf("(", ifStart) + 1, ifEnd));
				// 兼容老版本只有@if的逻辑
				if (ifLogicCnt == 1 && logicType == 1) {
					sqlPart = sqlPart.substring(0, ifStart).concat(sqlPart.substring(ifEnd + 1));
				} else {
					sqlPart = sqlPart.substring(ifEnd + 1);
				}
				ifLogicModel.setLogicParamsCnt(
						StringUtil.matchCnt(ifLogicModel.getLogicExpression(), namedPattern, offset));
			} else if (logicType == 3) {
				// 返回{m.start+offset,m.end()+offset}
				int[] indexes = StringUtil.matchIndex(sqlPart, ELSE_PATTERN, 0);
				sqlPart = sqlPart.substring(indexes[1]);
				ifLogicModel.setLogicExpression("");
				ifLogicModel.setLogicParamsCnt(0);
			}
			// 最终#[@if(?==xxx) sqlPart]剔除if逻辑字符后的sql部分
			ifLogicModel.setSqlPart(sqlPart);
			if (!logicResult) {
				// 前面的都不成立，else则成立
				if (logicType == 3) {
					logicResult = true;
					ifLogicModel.setLogicResult(true);
				} else if (logicType == 1 || logicType == 2) {
					// @if 或 @elseif计算表达式
					boolean evalValue = MacroIfLogic.evalLogic(ifLogicModel.getLogicExpression(), paramsList,
							ifLogicModel.getPreParamsCnt(), ifLogicModel.getLogicParamsCnt(), sqlParamType);
					if (evalValue) {
						ifLogicModel.setLogicResult(true);
						logicResult = true;
					}
				}
			}
			if (logicType > 0) {
				ifLogicModelAry.add(ifLogicModel);
			} else {
				break;
			}
			// 下一个#[@elseif(?==x) and xxx] 或 #[@else and xxx]
			fullIfSql = fullIfSql.substring(end + endMarkLength);
		}
		IfLogicModel ifLogicModel;
		// 如果if条件全部不成立则返回空白
		String resultSql = BLANK;
		// 从后往前删除参数
		for (int j = ifLogicModelAry.size(); j > 0; j--) {
			ifLogicModel = ifLogicModelAry.get(j - 1);
			// 逻辑不成立,其sql不作为结果并剔除sql中所有参数参数
			if (!ifLogicModel.isLogicResult()) {
				for (int k = ifLogicModel.getParamsCnt(); k > 0; k--) {
					paramsList.remove(k + ifLogicModel.getPreParamsCnt() - 1);
				}
			} else {
				// 逻辑成立，该逻辑sql作为结果sql
				resultSql = ifLogicModel.getSqlPart();
				// 剔除逻辑部分的参数
				for (int k = 0; k < ifLogicModel.getLogicParamsCnt(); k++) {
					paramsList.remove(ifLogicModel.getPreParamsCnt());
				}
			}
		}
		return resultSql;
	}
}
