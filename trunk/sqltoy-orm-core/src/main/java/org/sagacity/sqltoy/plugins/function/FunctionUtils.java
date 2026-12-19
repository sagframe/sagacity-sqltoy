package org.sagacity.sqltoy.plugins.function;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.plugins.function.impl.AddMonths;
import org.sagacity.sqltoy.plugins.function.impl.DateTrunc;
import org.sagacity.sqltoy.plugins.function.impl.Extract;
import org.sagacity.sqltoy.plugins.function.impl.LastDay;
import org.sagacity.sqltoy.utils.BeanUtil;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 实现sql不同数据库方言的函数替换
 * @author zhongxuchen
 * @version v1.0,Date:2019-09-15
 * @modify Date:2019-09-15,修改说明
 */
public class FunctionUtils {
	private final static Logger logger = LoggerFactory.getLogger(FunctionUtils.class);

	// jre8同步适配:new HashSet<>(Arrays.asList(JDK9))改HashSet
	private static final Set<String> SQLSERVER_AGGREGATES = new HashSet<>(Arrays.asList("avg", "checksum_agg", "count",
			"count_big", "grouping", "grouping_id", "max", "min", "stdev", "stdevp", "string_agg", "sum", "var", "varp",
			"approx_count_distinct", "approx_percentile_cont", "approx_percentile_disc"));

	private final static String funPackage = "org.sagacity.sqltoy.plugins.function.impl.";
	// update 2026-9-6 提供默认函数配置
	// DateDiff(口径统一:两参=d1-d2天差,三参=年月分量差/自然天/完整单位截断)与 Decode(转case
	// when)经14库真实执行验证后默认注册
	public final static String[] functions = { funPackage.concat("SubStr"), funPackage.concat("Trim"),
			funPackage.concat("Instr"), funPackage.concat("Concat"), funPackage.concat("ConcatWs"),
			funPackage.concat("Nvl"), funPackage.concat("DateFormat"), funPackage.concat("Now"),
			// update 2026-10-4 CurrentDate(当前日期不带时间,curdate/CURRENT_DATE双形态)
			funPackage.concat("CurrentDate"), funPackage.concat("Length"), funPackage.concat("ToChar"),
			funPackage.concat("If"), funPackage.concat("GroupConcat"), funPackage.concat("ToNumber"),
			funPackage.concat("ToDate"), funPackage.concat("DateDiff"), funPackage.concat("Decode"),
			// update 2026-10-11 FindInSet(MySQL系原生,其余库以"补逗号+精确子串定位"改写)
			funPackage.concat("FindInSet"),
			// update 2026-10-11 常用函数补齐:uuid/year-month-day分量提取/last_day/add_months
			funPackage.concat("Uuid"), funPackage.concat("YearMonthDay"), funPackage.concat("LastDay"),
			funPackage.concat("AddMonths"),
			// update 2026-10-11 日期区间加减族:date_add/date_sub/dateadd/adddate/subdate
			funPackage.concat("DateAdd"),
			// update 2026-10-11 left/right、lpad/rpad、EXTRACT/date_part源、日期截断族(A方案)
			funPackage.concat("LeftRight"), funPackage.concat("Pad"), funPackage.concat("Extract"),
			funPackage.concat("DateTrunc"),
			// update 2026-11-10
			// 常用MySQL函数补齐:substring_index(分段截取)/unix_timestamp(epoch秒)/truncate(数值截断)
			funPackage.concat("SubstringIndex"), funPackage.concat("UnixTimestamp"), funPackage.concat("Truncate"),
			// update 2026-11-10 第二批:from_unixtime(epoch逆)/week族(week/weekday/dayofweek);
			// locate撤回——Instr.java六源合一(instr|charindex|position|strpos|locate|posstr)已覆盖
			// (2026-10-11实现并真库验证,hana反序/db2 posstr/CH position分支齐全),重复注册致行为不确定
			funPackage.concat("FromUnixTime"), funPackage.concat("Week"),
			// update 2026-10-11 mod取模(18环境仅sqlserver无mod函数,转%运算符)
			funPackage.concat("Mod") };

	/**
	 * 内置函数实现类的简单类名(小写):旧包路径归一仅对内置函数生效,应用自定义函数类原样保留
	 */
	private final static Set<String> BUILT_IN_FUNCTION_NAMES = new HashSet<String>();

	static {
		for (String function : functions) {
			BUILT_IN_FUNCTION_NAMES.add(function.substring(function.lastIndexOf(".") + 1).toLowerCase(Locale.ROOT));
		}
	}

	private final static Map<String, String> functionNames = new HashMap<String, String>() {
		{
			put("substr", "SubStr");
			put("trim", "Trim");
			put("instr", "Instr");
			put("concat", "Concat");
			put("concatws", "ConcatWs");
			put("nvl", "Nvl");
			put("dateformat", "DateFormat");
			put("now", "Now");
			put("currentdate", "CurrentDate");
			put("length", "Length");
			put("tochar", "ToChar");
			put("if", "If");
			put("groupconcat", "GroupConcat");
			put("tonumber", "ToNumber");
			put("todate", "ToDate");
			// update 2026-9-9 补齐默认注册列表中缺失的简写映射(datediff/decode简写原不生效)
			put("datediff", "DateDiff");
			put("decode", "Decode");
			// update 2026-10-11 常用函数补齐的简写映射
			put("uuid", "Uuid");
			put("year", "YearMonthDay");
			put("month", "YearMonthDay");
			put("day", "YearMonthDay");
			put("lastday", "LastDay");
			put("addmonths", "AddMonths");
			put("dateadd", "DateAdd");
			put("left", "LeftRight");
			put("right", "LeftRight");
			put("lpad", "Pad");
			put("rpad", "Pad");
			put("extract", "Extract");
			put("datepart", "Extract");
			put("trunc", "DateTrunc");
			put("datetrunc", "DateTrunc");
			put("mod", "Mod");
			put("findinset", "FindInSet");
		}
	};
	private static volatile List<IFunction> functionConverts = new ArrayList<IFunction>();

	public static String getDialectSql(String sql, String dialect) {
		if (functionConverts.isEmpty() || StringUtil.isBlank(dialect) || StringUtil.isBlank(sql)) {
			return sql;
		}
		return convertFunctions(dialect, sql);
	}

	/**
	 * 执行不同数据库函数的转换
	 * 
	 * @param dialect
	 * @param sqlContent
	 * @return
	 */
	private static String convertFunctions(String dialect, String sqlContent) {
		int dbType = DataSourceUtils.getDBType(dialect);
		IFunction function;
		String dialectLow = dialect.toLowerCase(Locale.ROOT);
		// update 2026-10-19 入口与串尾各补一个空格哨兵:整条sql即函数表达式(如sql片段include的碎片形态)时函数名前
		// 无任何字符,适配正则\W(函数名)\(恒不命中,串首哨兵使串首函数获得\W前缀参与探测与转换;
		// sysdate/current_date等裸关键字位于整条SQL末尾时正则的\W后缀无字符可匹配会漏转换(PG等目标库
		// 报函数不存在),串尾哨兵同理补\W后缀;内部绝对偏移随哨兵统一平移,返回前精确剥离,常规SQL以select/insert等关键字开头,行为不变
		String dialectSql = " ".concat(sqlContent).concat(" ");
		// update 2026-9-14 预检加速(检测不改写,无耦合):常态SQL不含任何可转换函数时,原循环对每个适配函数各做一次
		// 全SQL maskLiterals拷贝(注册函数最多16次);预检在原串的单次掩码上做只读正则探测,无命中直接返回
		// 原串(仅1次拷贝),有命中才进入改写循环(结构与原形态一致;改写变更串长,循环内掩码仍按原逻辑每函数各自重算)
		String preCheckMask = null;
		boolean hasMatch = false;
		for (int i = 0, n = functionConverts.size(); i < n && !hasMatch; i++) {
			function = functionConverts.get(i);
			if (matchDialect(function.dialects(), dialectLow)) {
				if (preCheckMask == null) {
					boolean backslashEscape = SqlConfigParseUtils.isBackslashEscapeDialect(dbType);
					preCheckMask = SqlUtil.maskSqlQuotes(
							SqlUtil.maskSqlComments(dialectSql, backslashEscape, dbType), backslashEscape, dbType);
				}
				hasMatch = function.regex().matcher(preCheckMask).find();
			}
		}
		if (!hasMatch) {
			return sqlContent;
		}
		for (int i = 0, n = functionConverts.size(); i < n; i++) {
			function = functionConverts.get(i);
			// 方言为null或空白表示适配所有数据库,适配的方言包含当前方言也执行替换
			if (matchDialect(function.dialects(), dialectLow)) {
				dialectSql = replaceFunction(dialectSql, dbType, function);
			}
		}
		// 剥离首尾哨兵(replaceFunction的result恒自串首0位构造,首字符必为前导哨兵;
		// 尾部哨兵用于让串尾裸关键字获得\W后缀,无改写时原样保留)
		String converted = dialectSql.substring(1);
		converted = converted.endsWith(" ") ? converted.substring(0, converted.length() - 1) : converted;
		// 嵌套函数由内层转换器后产出: 外层先给原始函数文本套了 TIMESTAMP CAST,内层随后又产出
		// CAST(... AS TIMESTAMP),单次转换结果便出现相邻同型 CAST。全部转换结束后收敛一次。
		return dbType == DBType.IOTDB ? collapseRepeatedTimestampCasts(converted, dbType) : converted;
	}

	private static final Pattern CAST_CALL = Pattern.compile("(?i)(?<![A-Za-z0-9_])CAST\\s*\\(");
	private static final Pattern TIMESTAMP_CAST = Pattern
			.compile("(?is)^CAST\\s*\\((.*)\\s+AS\\s+TIMESTAMP\\s*\\)$");

	/**
	 * 折叠函数适配产出的相邻同型 CAST: CAST(CAST(expr AS TIMESTAMP) AS TIMESTAMP) → CAST(expr AS TIMESTAMP)。
	 * 只扫描掩码后的 CAST 调用,不触碰字面量/注释中的文本;仅做 expr 本身也是顶层 TIMESTAMP CAST 的情形。
	 */
	private static String collapseRepeatedTimestampCasts(String sql, int dbType) {
		boolean backslashEscape = SqlConfigParseUtils.isBackslashEscapeDialect(dbType);
		while (true) {
			String mask = SqlUtil.maskSqlQuotes(SqlUtil.maskSqlComments(sql, backslashEscape, dbType), backslashEscape,
					dbType);
			Matcher matcher = CAST_CALL.matcher(mask);
			StringBuilder result = null;
			int appendFrom = 0;
			int searchFrom = 0;
			while (matcher.find(searchFrom)) {
				int open = matcher.end() - 1;
				int close = StringUtil.getSymMarkIndex("(", ")", mask, open);
				if (close <= open) {
					searchFrom = matcher.end();
					continue;
				}
				String outer = sql.substring(matcher.start(), close + 1);
				Matcher timestamp = TIMESTAMP_CAST.matcher(outer);
				if (!timestamp.matches()) {
					searchFrom = matcher.end();
					continue;
				}
				String inner = timestamp.group(1).trim();
				if (!isTopLevelCastTo(inner, "TIMESTAMP")) {
					searchFrom = matcher.end();
					continue;
				}
				if (result == null) {
					result = new StringBuilder(sql.length());
				}
				result.append(sql, appendFrom, matcher.start()).append(inner);
				appendFrom = close + 1;
				searchFrom = close + 1;
			}
			if (result == null) {
				return sql;
			}
			sql = result.append(sql, appendFrom, sql.length()).toString();
		}
	}

	/**
	 * update 2026-9-9 方言匹配按逗号/分号切分后逐项精确比对(原contains子串匹配存在双向偏差:dialects="oracle11"会被
	 * 当前方言"oracle"误命中;dialects="oracle"又匹配不上方言"oracle11"),自定义函数须显式枚举适配的方言名
	 * 
	 * @param dialects   函数声明的适配方言串,null/空白表示适配所有数据库
	 * @param dialectLow 当前方言(小写)
	 * @return 是否适配当前方言
	 */
	private static boolean matchDialect(String dialects, String dialectLow) {
		if (StringUtil.isBlank(dialects)) {
			return true;
		}
		for (String item : dialects.toLowerCase(Locale.ROOT).split("\\,|\\;")) {
			if (item.trim().equals(dialectLow)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * @description 判断函数是否处于投影/值上下文(select列表、then/else、order/group by、
	 *              逗号或运算符之后),用于find_in_set等需要区分"返回位置"与"返回布尔"的适配器;
	 *              条件上下文(where/having/when/on/and/or/not)返回false。基于字面量掩码串向前
	 *              扫描最近的顶层token,列名/函数名等未知token继续向前找上下文关键字。
	 * @param maskedSql    字面量掩码后的SQL(与原串等长)
	 * @param start        本次扫描的起点
	 * @param endExclusive 函数名起始位置(不含)
	 * @return true=投影/值上下文,false=条件上下文
	 */
	private static boolean isProjectionContext(String maskedSql, int start, int endExclusive) {
		int i = endExclusive - 1;
		while (i >= start) {
			char c = maskedSql.charAt(i);
			if (Character.isWhitespace(c) || c == '(' || c == ')') {
				i--;
				continue;
			}
			if (Character.isLetterOrDigit(c) || c == '_' || c == '$') {
				int end = i + 1;
				while (i >= start) {
					char w = maskedSql.charAt(i);
					if (Character.isLetterOrDigit(w) || w == '_' || w == '$') {
						i--;
					} else {
						break;
					}
				}
				String word = maskedSql.substring(i + 1, end).toLowerCase(Locale.ROOT);
				if ("select".equals(word) || "then".equals(word) || "else".equals(word) || "returning".equals(word)
						|| "values".equals(word) || "by".equals(word) || "distinct".equals(word) || "as".equals(word)) {
					return true;
				}
				if ("where".equals(word) || "having".equals(word) || "when".equals(word) || "on".equals(word)
						|| "and".equals(word) || "or".equals(word) || "not".equals(word) || "case".equals(word)) {
					return false;
				}
				// 列名/函数名/表名等未知token:继续向前找上下文关键字
				continue;
			}
			if (c == ',' || c == '=' || c == '>' || c == '<' || c == '+' || c == '-' || c == '*' || c == '/' || c == '%'
					|| c == '|') {
				return true;
			}
			i--;
		}
		// 无法判定时按条件上下文(保持既有boolean产物)
		return false;
	}

	/**
	 * 单个sql函数转换处理
	 *
	 * @param sqlContent
	 * @param dbType
	 * @param function
	 * @return
	 */
	private static String replaceFunction(String sqlContent, int dbType, IFunction function) {
		boolean backslashEscape = SqlConfigParseUtils.isBackslashEscapeDialect(dbType);
		// update 2026-9-5
		// 函数匹配在字面量掩码串上进行(掩码串与原串等长、位置一致),内容截取仍基于原串:规避字面量内的函数文本(如'nvl(a,b)')被误转换破坏字面量
		// @value 等运行时 SQL 仍可能含注释。扫描时忽略注释，透传时从原文输出。
		String codeSql = SqlUtil.maskSqlComments(sqlContent, backslashEscape, dbType);
		String maskSql = SqlUtil.maskSqlQuotes(codeSql, backslashEscape, dbType);
		Matcher matcher = function.regex().matcher(maskSql);
		StringBuilder result = new StringBuilder(sqlContent.length());
		// 保留完整的语句掩码，守卫回看时仍能识别前面的 WITH 等关键字。
		int appendFrom = 0;
		int searchFrom = 0;
		while (matcher.find(searchFrom)) {
			int matchedIndex = matcher.start() + 1;
			int lastMatched = matcher.end() - 1;
			boolean hasArgs = maskSql.charAt(lastMatched) == '(';
			// 限定名守卫:schema.func(为显式限定调用,改写会产生悬空前缀(pg_catalog.((a)||(b)))非法SQL,整体跳过。
			// 续搜从end()-1的分隔符起:正则把开括号/尾部\W吃进匹配,直接continue会漏掉同一适配器紧邻嵌套
			// (pg_catalog.concat(concat(..)))与裸关键字紧邻(as sysdate,current_timestamp)
			if (isQualifiedCall(maskSql, matchedIndex)) {
				searchFrom = lastMatched;
				continue;
			}
			// 表名/CTE/别名结构守卫:insert into X(、create table X(、WITH [RECURSIVE] X(col)、AS 裸别名、
			// IF NOT EXISTS X(、REFERENCES X(、CREATE FUNCTION X(、CREATE [MATERIALIZED] VIEW X(col) 是标识符
			// 定义而非函数调用,改写产生非法SQL。START WITH year(...)为Oracle层次查询真函数,须放行
			String precedingWord = wordBefore(maskSql, matchedIndex);
			if ("into".equalsIgnoreCase(precedingWord) || "table".equalsIgnoreCase(precedingWord)
					|| "recursive".equalsIgnoreCase(precedingWord) || "as".equalsIgnoreCase(precedingWord)
					|| "exists".equalsIgnoreCase(precedingWord) || "references".equalsIgnoreCase(precedingWord)
					|| "function".equalsIgnoreCase(precedingWord) || "procedure".equalsIgnoreCase(precedingWord)
					|| "view".equalsIgnoreCase(precedingWord)) {
				searchFrom = lastMatched;
				continue;
			}
			// CREATE [UNIQUE] INDEX ... ON [ONLY] 目标表(cols):ON/ONLY后是表名定义;JOIN ... ON后的函数
			// 仍须转换(判定限定在当前语句内,不跨分号)
			if (("on".equalsIgnoreCase(precedingWord) || "only".equalsIgnoreCase(precedingWord))
					&& isCreateIndexOn(maskSql, matchedIndex)) {
				searchFrom = lastMatched;
				continue;
			}
			if ("with".equalsIgnoreCase(precedingWord)) {
				int p = matchedIndex - 1;
				while (p >= 0 && Character.isWhitespace(maskSql.charAt(p))) {
					p--;
				}
				p -= precedingWord.length();
				if (!"start".equalsIgnoreCase(wordBefore(maskSql, p))) {
					searchFrom = lastMatched;
					continue;
				}
			}
			String functionName = sqlContent.substring(matchedIndex, lastMatched);
			String[] args = null;
			int endMarkIndex = lastMatched;
			if (hasArgs) {
				// 引号感知配对，跳过函数参数中字面量内的括号。
				int closeArgs = StringUtil.getSymMarkIndex("(", ")", maskSql, lastMatched);
				if (closeArgs <= lastMatched) {
					searchFrom = lastMatched;
					continue;
				}
				endMarkIndex = closeArgs;
				// CTE 名守卫:name(cols) AS (...) / AS [NOT] MATERIALIZED (...) 且必须处于 WITH 子句
				// (逗号并列CTE的前词为空,首个/递归CTE已由with/recursive前词覆盖);仅凭") AS ("会误伤
				// FROM 表函数带列定义清单(如 from audit_json_row(...) as (id integer)),故叠加WITH子句结构判定
				if (isCteDefinition(maskSql, endMarkIndex) && isInWithClause(maskSql, matchedIndex)) {
					searchFrom = lastMatched;
					continue;
				}
				String functionParams = codeSql.substring(lastMatched + 1, closeArgs);
				// update 2026-10-9
				// 参数中包含同样的函数，通过递归替换;参数串首位的嵌套函数(如nvl(nvl(a,b),c)、nvl(ifnull(a,b),c)
				// 的内层)无前导\W字符正则无法命中而漏转换,加空格哨兵参与探测与递归后精确剥离(replaceFunction保持串首字符,substring(1)恰好去除哨兵)
				String recursionParams = " ".concat(functionParams);
				if (StringUtil.matches(recursionParams, function.regex())) {
					functionParams = replaceFunction(recursionParams, dbType, function).substring(1);
				}
				if (!functionParams.trim().isEmpty()) {
					args = splitFunctionArgs(functionParams, backslashEscape, dbType);
				}
			}
			// update 2026-10-4 尾部子句钩子:在字面量掩码串上探测(掩码与原串等长同位,防字面量内within group等文本误伤),
			// 命中后在原串按平衡括号消费整个子句(防order by f(x)内嵌括号截断),suffix原文交由wrapWithSuffix
			// 处理;endMarkIndex延伸后,IGNORE/替换均会消费整个 suffix
			String suffix = null;
			if (hasArgs && function.suffixPattern() != null) {
				Matcher suffixMatcher = function.suffixPattern().matcher(maskSql);
				suffixMatcher.region(endMarkIndex + 1, maskSql.length());
				if (suffixMatcher.lookingAt()) {
					if (function.suffixNeedsParen()) {
						// pattern以\(结尾,region为绝对偏移,开括号位置即end()-1
						int openIdx = suffixMatcher.end() - 1;
						int closeIdx = StringUtil.getSymMarkIndex("(", ")", maskSql, openIdx);
						if (closeIdx > openIdx) {
							suffix = codeSql.substring(endMarkIndex + 1, closeIdx + 1);
							endMarkIndex = closeIdx;
						}
					} else {
						// update 2026-10-11 裸操作符子句(如find_in_set后的">0"):无括号外壳,按pattern命中长度消费;matcher以
						// region起点(endMarkIndex+1)为基准,end()为绝对终点,消费至end()-1与括号形态的closeIdx口径对齐
						suffix = codeSql.substring(endMarkIndex + 1, suffixMatcher.end());
						endMarkIndex = suffixMatcher.end() - 1;
					}
				}
			}
			boolean projection = isProjectionContext(maskSql, appendFrom, matchedIndex);
			String wrapResult = (suffix == null) ? function.wrap(dbType, functionName, hasArgs, projection, args)
					: function.wrapWithSuffix(dbType, functionName, suffix, args);
			if (dbType == DBType.SQLSERVER && wrapResult != null
					&& wrapResult.contains(") " + IFunction.ARGUMENT_VALUES_ALIAS + "(")
					&& isSqlServerSubqueryRestricted(maskSql, matchedIndex)) {
				wrapResult = suffix == null ? function.wrapWithoutSubquery(dbType, functionName, hasArgs, args) : null;
			}
			int next = hasArgs ? endMarkIndex + 1 : endMarkIndex;
			if (wrapResult != null) {
				result.append(sqlContent, appendFrom, matchedIndex).append(wrapResult);
			} else {
				result.append(sqlContent, appendFrom, next);
			}
			appendFrom = next;
			searchFrom = next;
		}
		result.append(sqlContent, appendFrom, sqlContent.length());
		return result.toString();
	}

	/**
	 * update 2026-11-13
	 * 函数参数切分专用(仅FunctionUtils使用,不改变StringUtil.splitExcludeSymMark的全局语义):
	 * 按逗号切分参数,跳过括号/方括号/花括号嵌套,跳过单双引号字面量。
	 * 反斜杠语义按方言区分:backslashEscape=true(mysql系)时仅奇数个连续反斜杠转义后续引号;
	 * false(标准SQL)时反斜杠不转义,支持SQL Server/PostgreSQL的'C:\'这类合法字面量。
	 *
	 * @param source          函数括号内的参数字符串
	 * @param backslashEscape true表示mysql系\'转义语义
	 * @return 按顶层逗号切分后的参数数组,null入参返回null
	 */
	static String[] splitFunctionArgs(String source, boolean backslashEscape) {
		return splitFunctionArgs(source, backslashEscape, DBType.UNDEFINE);
	}

	private static String[] splitFunctionArgs(String source, boolean backslashEscape, int dbType) {
		if (source == null) {
			return null;
		}
		List<String> result = new ArrayList<String>();
		String masked = SqlUtil.maskSqlQuotes(source, backslashEscape, dbType);
		int start = 0;
		int depth = 0;
		for (int i = 0, n = source.length(); i < n; i++) {
			char c = masked.charAt(i);
			if (c == '(' || c == '[' || c == '{') {
				depth++;
				continue;
			}
			if (c == ')' || c == ']' || c == '}') {
				if (depth > 0) {
					depth--;
				}
				continue;
			}
			if (c == ',' && depth == 0) {
				result.add(source.substring(start, i));
				start = i + 1;
			}
		}
		result.add(source.substring(start));
		return result.toArray(new String[0]);
	}

	/** SQL Server 禁止在聚合实参、GROUP BY 和 OUTPUT 中使用标量子查询。 */
	private static boolean isSqlServerSubqueryRestricted(String sql, int index) {
		int depth = 0;
		for (int i = index - 1; i >= 0; i--) {
			char c = sql.charAt(i);
			if (c == ')') {
				depth++;
			} else if (c == '(') {
				if (depth > 0) {
					depth--;
				} else if (SQLSERVER_AGGREGATES.contains(wordBefore(sql, i).toLowerCase(Locale.ROOT))) {
					return true;
				}
			} else if (depth == 0 && c == ';') {
				return false;
			} else if (depth == 0 && isIdentifierPart(c)) {
				String word = wordBefore(sql, i + 1).toLowerCase(Locale.ROOT);
				i -= word.length() - 1;
				// :name、@variable 和限定列名不作为子句关键字。
				if (i > 0 && ":@.".indexOf(sql.charAt(i - 1)) >= 0) {
					continue;
				}
				if ("by".equals(word)) {
					String clause = wordBefore(sql, i);
					if ("group".equalsIgnoreCase(clause) || "order".equalsIgnoreCase(clause)) {
						return "group".equalsIgnoreCase(clause);
					}
				}
				if ("output".equals(word)) {
					return true;
				}
				if ("select".equals(word) || "where".equals(word) || "having".equals(word)) {
					return false;
				}
			}
		}
		return false;
	}

	/** 取 index 前最近的词，用于结构判断。 */
	private static String wordBefore(String sql, int index) {
		int end = index;
		while (end > 0 && Character.isWhitespace(sql.charAt(end - 1))) {
			end--;
		}
		int start = end;
		while (start > 0 && isIdentifierPart(sql.charAt(start - 1))) {
			start--;
		}
		return sql.substring(start, end);
	}

	/**
	 * CTE/视图列清单守卫:name(cols) AS (...) 或 AS [NOT] MATERIALIZED (...) 是标识符定义而非函数调用。
	 * 只接受闭括号后紧跟 AS [(NOT )MATERIALIZED] ( 的严格后缀(函数别名只能是标识符,真实调用不会命中)。
	 *
	 * @param maskedSql  字面量掩码串
	 * @param closeIndex 函数参数闭括号下标
	 * @return true表示属于CTE/视图列清单定义
	 */
	private static boolean isCteDefinition(String maskedSql, int closeIndex) {
		if (closeIndex < 0) {
			return false;
		}
		int i = skipWhitespace(maskedSql, closeIndex + 1);
		if (!wordAt(maskedSql, i, "as")) {
			return false;
		}
		i = skipWhitespace(maskedSql, i + 2);
		if (wordAt(maskedSql, i, "not")) {
			i = skipWhitespace(maskedSql, i + 3);
		}
		if (wordAt(maskedSql, i, "materialized")) {
			i = skipWhitespace(maskedSql, i + 12);
		}
		return i < maskedSql.length() && maskedSql.charAt(i) == '(';
	}

	/**
	 * CREATE [UNIQUE|BITMAP|FULLTEXT|SPATIAL|CLUSTERED|NONCLUSTERED|...] INDEX ... ON [ONLY] 判定:
	 * 用于区分DDL目标表名与JOIN ... ON后的真实函数调用。自匹配点反向按词校验,只有最近一个ON(或ON ONLY)
	 * 就是某条CREATE INDEX的目标表、且函数名位置恰好是该表名时才认定。反向扫描遇到分号或其他语句关键字
	 * 即结束,因此分号分隔与仅换行分隔的批处理均逐句独立,JOIN ... ON后的函数不会被误伤。
	 */
	private static boolean isCreateIndexOn(String maskedSql, int functionNameIndex) {
		int depth = 0;
		boolean seenOn = false;
		boolean seenIndex = false;
		int i = functionNameIndex - 1;
		while (i >= 0) {
			char c = maskedSql.charAt(i);
			if (c == '"' || c == '`' || c == ']') {
				int open = quotedStartBefore(maskedSql, i);
				if (open < 0) {
					return false;
				}
				i = open - 1;
				continue;
			}
			if (c == ')') {
				depth++;
				i--;
				continue;
			}
			if (c == '(') {
				if (depth == 0) {
					return false;
				}
				depth--;
				i--;
				continue;
			}
			if (depth != 0) {
				i--;
				continue;
			}
			if (c == ';') {
				return false;
			}
			if (isIdentifierPart(c)) {
				int end = i + 1;
				while (i >= 0 && isIdentifierPart(maskedSql.charAt(i))) {
					i--;
				}
				String word = maskedSql.substring(i + 1, end);
				if (!seenOn) {
					if ("only".equalsIgnoreCase(word)) {
						continue;
					}
					if ("on".equalsIgnoreCase(word)) {
						seenOn = true;
						continue;
					}
					return false;
				}
				if (!seenIndex) {
					if ("index".equalsIgnoreCase(word)) {
						seenIndex = true;
						continue;
					}
					// IF NOT EXISTS 等索引修饰词(位于INDEX与ON之间)
					if ("if".equalsIgnoreCase(word) || "not".equalsIgnoreCase(word)
							|| "exists".equalsIgnoreCase(word)) {
						continue;
					}
					if (isStatementKeyword(word)) {
						return false;
					}
					// 索引名/USING BTREE等其余词均跳过
					continue;
				}
				if ("create".equalsIgnoreCase(word)) {
					return true;
				}
				if (isIndexModifier(word)) {
					continue;
				}
				return false;
			}
			i--;
		}
		return false;
	}

	/**
	 * 语句起始关键字:反向判定时用于识别已跨入其它语句(分号可省略的SQL Server批处理)
	 */
	private static boolean isStatementKeyword(String word) {
		return "select".equalsIgnoreCase(word) || "insert".equalsIgnoreCase(word) || "update".equalsIgnoreCase(word)
				|| "delete".equalsIgnoreCase(word) || "merge".equalsIgnoreCase(word) || "create".equalsIgnoreCase(word)
				|| "alter".equalsIgnoreCase(word) || "drop".equalsIgnoreCase(word) || "truncate".equalsIgnoreCase(word)
				|| "declare".equalsIgnoreCase(word) || "set".equalsIgnoreCase(word) || "begin".equalsIgnoreCase(word)
				|| "if".equalsIgnoreCase(word) || "with".equalsIgnoreCase(word) || "return".equalsIgnoreCase(word)
				|| "exec".equalsIgnoreCase(word) || "execute".equalsIgnoreCase(word) || "use".equalsIgnoreCase(word)
				|| "grant".equalsIgnoreCase(word) || "revoke".equalsIgnoreCase(word)
				|| "commit".equalsIgnoreCase(word) || "rollback".equalsIgnoreCase(word)
				|| "print".equalsIgnoreCase(word);
	}

	/**
	 * CREATE与INDEX之间的索引类型修饰词
	 */
	private static boolean isIndexModifier(String word) {
		return "unique".equalsIgnoreCase(word) || "bitmap".equalsIgnoreCase(word)
				|| "fulltext".equalsIgnoreCase(word) || "spatial".equalsIgnoreCase(word)
				|| "clustered".equalsIgnoreCase(word) || "nonclustered".equalsIgnoreCase(word)
				|| "columnstore".equalsIgnoreCase(word) || "or".equalsIgnoreCase(word)
				|| "replace".equalsIgnoreCase(word);
	}

	/**
	 * 判定匹配点是否处于WITH子句的CTE名位:同一括号层级内向前最近的顶层语句关键字为WITH/RECURSIVE。
	 * CTE体被括号包裹,反向扫描时按其层级整体跳过,故CTE体内函数不会被误判;遇到当前子句起始"("或
	 * SELECT/INSERT/UPDATE/DELETE/MERGE即结束判定。仅用于已通过") AS ("形态判定的候选,
	 * 避免把FROM表函数带列定义清单(如 from audit_json_row(...) as (id integer))误判为CTE。
	 */
	private static boolean isInWithClause(String maskedSql, int nameIndex) {
		int depth = 0;
		int i = nameIndex - 1;
		while (i >= 0) {
			char c = maskedSql.charAt(i);
			// 引号/方括号标识符整体跳过(内容可能含括号/关键字),避免破坏层级与关键字判定
			if (c == '"' || c == '`' || c == ']') {
				int open = quotedStartBefore(maskedSql, i);
				if (open < 0) {
					return false;
				}
				i = open - 1;
				continue;
			}
			if (c == ')') {
				depth++;
				i--;
				continue;
			}
			if (c == '(') {
				if (depth == 0) {
					return false;
				}
				depth--;
				i--;
				continue;
			}
			if (depth != 0) {
				i--;
				continue;
			}
			if (c == ';') {
				return false;
			}
			if (isIdentifierPart(c)) {
				int end = i + 1;
				while (i >= 0 && isIdentifierPart(maskedSql.charAt(i))) {
					i--;
				}
				String word = maskedSql.substring(i + 1, end);
				if ("with".equalsIgnoreCase(word)) {
					// Oracle层次查询的START WITH不是CTE
					return !"start".equalsIgnoreCase(wordBefore(maskedSql, i + 1));
				}
				if ("recursive".equalsIgnoreCase(word)) {
					return true;
				}
				if ("select".equalsIgnoreCase(word) || "insert".equalsIgnoreCase(word)
						|| "update".equalsIgnoreCase(word) || "delete".equalsIgnoreCase(word)
						|| "merge".equalsIgnoreCase(word)) {
					return false;
				}
				continue;
			}
			i--;
		}
		return false;
	}

	/**
	 * 反向定位引号/方括号标识符的开标记下标(未闭合返回-1);""/``/]]成对转义整体跳过
	 */
	private static int quotedStartBefore(String sql, int closeIndex) {
		char close = sql.charAt(closeIndex);
		char open = (close == ']') ? '[' : close;
		int i = closeIndex - 1;
		while (i >= 0) {
			char c = sql.charAt(i);
			if (c == close && i > 0 && sql.charAt(i - 1) == close) {
				i -= 2;
				continue;
			}
			if (c == open) {
				return i;
			}
			i--;
		}
		return -1;
	}

	private static int skipWhitespace(String sql, int index) {
		int i = (index < 0) ? 0 : index;
		while (i < sql.length() && Character.isWhitespace(sql.charAt(i))) {
			i++;
		}
		return i;
	}

	private static boolean isQualifiedCall(String sql, int nameIndex) {
		int index = nameIndex - 1;
		while (index >= 0 && Character.isWhitespace(sql.charAt(index))) {
			index--;
		}
		return index >= 0 && sql.charAt(index) == '.';
	}

	private static boolean isIdentifierPart(char c) {
		return Character.isLetterOrDigit(c) || c == '_' || c == '$';
	}

	private static boolean wordAt(String sql, int index, String lowerWord) {
		int end = index + lowerWord.length();
		if (index < 0 || end > sql.length() || !sql.regionMatches(true, index, lowerWord, 0, lowerWord.length())) {
			return false;
		}
		if (end < sql.length()) {
			char c = sql.charAt(end);
			return !isIdentifierPart(c);
		}
		return true;
	}

	/**
	 * 清空函数转换器列表(SqlToyContext 持有者 destroy 还原 JVM 静态投影时调用)
	 */
	public static void clearFunctionConverts() {
		functionConverts = new ArrayList<IFunction>();
	}

	/**
	 * @param functionAry the functionConverts to set
	 */
	public static void setFunctionConverts(List<String> functionAry) {
		if (functionAry == null || functionAry.isEmpty()) {
			return;
		}
		List<IFunction> converts = new ArrayList<IFunction>();
		try {
			for (String functionName : resolveFunctionClassNames(functionAry)) {
				// 经多加载器解析(优先TCCL),适配应用类在子加载器的环境
				converts.add((IFunction) (BeanUtil.loadClass(functionName, null).getDeclaredConstructor().newInstance()));
			}
		} catch (Exception e) {
			logger.error("setFunctionConverts method execution failed", e);
			// 某函数类加载失败时保留原有完整转换器列表,不用部分列表覆盖全局,
			// 避免部分函数的方言转换静默失效
			return;
		}
		functionConverts = converts;
	}

	/**
	 * update 2026-10-18 自 setFunctionConverts 抽出的函数类名解析逻辑并公开:default/defaults
	 * 关键字展开为内置默认集、 org.sagacity.sqltoy 旧包路径修正、trim/nvl 等简写展开、按小写类名去重(让自定义同名函数生效),
	 * 与运行期实例化语义逐字一致;AOT 处理器在构建期经此取得将被 Class.forName 实例化的类名清单注册反射 (native 下未注册类无法
	 * Class.forName,配置了 functionConverts 的应用会启动即失败)
	 *
	 * @param functionAry 原始配置值(可含 default/defaults 关键字、简写、逗号/分号分隔条目)
	 * @return 解析后的函数实现类全限定名清单(实例化顺序)
	 */
	public static List<String> resolveFunctionClassNames(List<String> functionAry) {
		List<String> resolved = new ArrayList<String>();
		if (functionAry == null || functionAry.isEmpty()) {
			return resolved;
		}
		List<String> realConverts = new ArrayList<String>();
		boolean hasDefault = false;
		for (String convert : functionAry) {
			String[] ary = convert.split("\\,|\\;");
			for (String tmp : ary) {
				if (StringUtil.isNotBlank(tmp)) {
					if ("default".equals(tmp) || "defaults".equals(tmp)) {
						hasDefault = true;
					} else if (!realConverts.contains(tmp)) {
						realConverts.add(tmp);
					}
				}
			}
		}
		// 包含默认的函数,将默认的在后面加载
		if (hasDefault) {
			for (String convert : functions) {
				if (!realConverts.contains(convert)) {
					realConverts.add(convert);
				}
			}
		}
		// 排除重复,让自定义同名函数生效
		Set<String> nameSet = new HashSet<String>();
		String className;
		for (int i = 0, n = realConverts.size(); i < n; i++) {
			String functionName = realConverts.get(i).trim();
			// 旧包路径归一仅对内置函数类名生效:自定义函数类(即使位于 org.sagacity.sqltoy 命名空间下)原样保留,否则整份配置会静默失效
			String simpleName = functionName.substring(functionName.lastIndexOf(".") + 1);
			if (functionName.startsWith("org.sagacity.sqltoy") && !functionName.startsWith(funPackage)
					&& BUILT_IN_FUNCTION_NAMES.contains(simpleName.toLowerCase(Locale.ROOT))) {
				functionName = funPackage.concat(simpleName);
			} // trim、nvl等简写模式
			else if (!functionName.contains(".") && functionNames.containsKey(functionName.toLowerCase(Locale.ROOT))) {
				functionName = funPackage.concat(functionNames.get(functionName.toLowerCase(Locale.ROOT)));
			}
			className = functionName.substring(functionName.lastIndexOf(".") + 1).toLowerCase(Locale.ROOT);
			// 名字已经存在的排除
			if (!nameSet.contains(className)) {
				nameSet.add(className);
				resolved.add(functionName);
			}
		}
		return resolved;
	}

	/**
	 * update 2026-9-10
	 * sqlite日期参数归一为日期文本:JDBC绑定的日期列/参数为毫秒Long(strftime/date等日期函数直接作用于
	 * 毫秒返回null或垃圾值),须datetime(x/1000,'unixepoch','localtime')转本地墙钟文本——不带'localtime'
	 * 为UTC墙钟,东八区本地午夜毫秒值被推到前一日16:00,自然天差/日期格式化偏1天(sqlite实测);裸字符串字面量
	 * ('YYYY-MM-DD[...]')与函数调用表达式(含'(',如to_date/date/strftime等转换产物——sqlite日期函数均返回
	 * 文本,且嵌套转换时外层函数先于内层被改写,前缀白名单不可枚举)已是日期文本,原样保留;仅裸列名/占位符 (JDBC绑定为毫秒Long)做归一
	 *
	 * @param arg 日期参数SQL片段(字面量/列/占位符/表达式)
	 * @return sqlite日期函数可消费的日期文本表达式
	 */
	/**
	 * @description 判断是否为单引号包裹的完整SQL字符串字面量(不含内嵌引号,内嵌情形保守不处理)
	 * @param value 原始参数
	 * @return true表示可安全做格式模型改写
	 */
	public static boolean isQuotedLiteral(String value) {
		if (value == null) {
			return false;
		}
		String tmp = value.trim();
		return tmp.length() > 1 && tmp.startsWith("'") && tmp.endsWith("'") && tmp.indexOf('\'', 1) == tmp.length() - 1;
	}

	/** 日期函数存在重载时，仅对独立参数定型，保留列、表达式和已有的显式类型。 */
	public static String castTimestampParam(String value) {
		if (value == null) {
			return null;
		}
		String trimmed = value.trim();
		if ("?".equals(trimmed) || (trimmed.startsWith(":") && IFunction.isNamedParameter(trimmed))) {
			return "cast(" + trimmed + " as timestamp)";
		}
		return value;
	}

	/** 日期运算同时要求字符串字面量和参数具备明确的日期类型。 */
	public static String castTimestampArg(String value) {
		return isQuotedLiteral(value) ? "cast(" + value.trim() + " as timestamp)" : castTimestampParam(value);
	}

	/**
	 * 判断 value 是否整个 SQL 片段就是一个顶层 CAST(... AS type) 表达式。
	 * 用于避免日期函数转换器对已经显式定型的实参再次套同类型 CAST(如
	 * datediff(day, CAST(ts AS TIMESTAMP), ...) → CAST(CAST(ts AS TIMESTAMP) AS TIMESTAMP)),
	 * 以及 getDialectSql 二次处理时反复堆叠 CAST。括号/引号不配对或 CAST 只是
	 * 复合表达式的一部分时保守返回 false。
	 */
	public static boolean isTopLevelCastTo(String value, String type) {
		if (value == null || type == null) {
			return false;
		}
		String expr = value.trim();
		if (expr.length() < 7 || !expr.regionMatches(true, 0, "cast(", 0, 5) || expr.charAt(expr.length() - 1) != ')') {
			return false;
		}
		int depth = 0;
		boolean inQuote = false;
		for (int i = 4; i < expr.length(); i++) {
			char c = expr.charAt(i);
			if (c == '\'') {
				if (inQuote && i + 1 < expr.length() && expr.charAt(i + 1) == '\'') {
					i++;
					continue;
				}
				inQuote = !inQuote;
			} else if (!inQuote) {
				if (c == '(') {
					depth++;
				} else if (c == ')' && --depth == 0) {
					if (i != expr.length() - 1) {
						return false;
					}
					String inner = expr.substring(5, expr.length() - 1).replaceAll("\\s+", " ").trim()
							.toUpperCase(Locale.ROOT);
					return inner.endsWith(" AS " + type.trim().toUpperCase(Locale.ROOT));
				}
			}
		}
		return false;
	}

	private static final Pattern PG_DATE_ARGUMENT = Pattern.compile("(?i)(?:"
			+ "(extract)\\(\\s*\\w+\\s+from\\s+"
			+ "|date_trunc\\(\\s*'\\w+'\\s*,\\s*)(\\?)\\s*\\)");
	private static final Pattern ISO_DATE_TIME = Pattern.compile("\\d{4}-\\d{2}-\\d{2}(?:[ T]\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?)?");
	/**
	 * openGauss 系(含 Vastbase 等)的原生 add_months/last_day 只声明 timestamp without time zone
	 * 重载,OffsetDateTime/ZonedDateTime 绑定为 timestamptz 时报 function does not exist
	 * (Vastbase G100 真库实测); HighGo 上 ISO String 参数也没有隐式 varchar→timestamp 转换
	 * (真库实测 function add_months(character varying, integer) does not exist)。
	 * 只在实参确为带时区对象或 ISO 日期字符串时补 cast, LocalDate/Timestamp 保持原生调用不变。
	 */
	private static final Pattern PG_TIMESTAMP_ONLY_ARGUMENT = Pattern.compile(
			"(?i)(?:add_months|last_day)\\(\\s*(\\?)\\s*(?=[,)])");

	private static boolean isDateArgument(Object value) {
		return value instanceof LocalDate || value instanceof LocalDateTime
				|| (value instanceof java.util.Date && !(value instanceof java.sql.Time))
				|| (value instanceof String && ISO_DATE_TIME.matcher((String) value).matches());
	}

	/**
	 * PG 的 EXTRACT 和 date_trunc 还支持 interval 和带时区的时间戳。结构缓存之后依据本次实参定型，
	 * 此时字面量中的问号尚处于转义状态，SQL 中的问号与参数一一对应。
	 */
	public static void resolvePgDateArguments(SqlToyResult result) {
		Object[] values = result.getParamsValue();
		String sql = result.getSql();
		List<IFunction> converters = functionConverts;
		if (values == null || values.length == 0 || converters.isEmpty() || sql.indexOf('(') < 0) {
			return;
		}
		Matcher matcher = PG_DATE_ARGUMENT.matcher(sql);
		StringBuilder typed = null;
		int start = 0;
		int index = 0;
		int offset = 0;
		while (matcher.find()) {
			int nameIndex = matcher.start();
			if ((nameIndex > 0 && isIdentifierPart(sql.charAt(nameIndex - 1))) || isQualifiedCall(sql, nameIndex)) {
				continue;
			}
			int position = matcher.start(2);
			while (offset < position) {
				if (sql.charAt(offset++) == '?') {
					index++;
				}
			}
			if (index >= values.length) {
				return;
			}
			Class<?> adapter = matcher.group(1) == null ? DateTrunc.class : Extract.class;
			if (isDateArgument(values[index]) && converters.stream().anyMatch(f -> f.getClass() == adapter)) {
				if (typed == null) {
					typed = new StringBuilder(sql.length());
				}
				typed.append(sql, start, position).append("cast(? as timestamp)");
				start = position + 1;
			}
		}
		if (typed != null) {
			result.setSql(typed.append(sql, start, sql.length()).toString());
		}
		resolvePgTimestampOnlyArguments(result);
	}

	/**
	 * 仅 PG/openGauss 系原生 add_months/last_day 的带时区实参或 ISO 日期字符串需要降为 timestamp
	 * (无时区重载/无隐式 varchar 转换)。已显式 cast 的形态不匹配, 因而重复解析幂等;
	 * LocalDate/Timestamp 保持原生调用不变(与既有断言一致)。
	 */
	private static void resolvePgTimestampOnlyArguments(SqlToyResult result) {
		Object[] values = result.getParamsValue();
		String sql = result.getSql();
		List<IFunction> converters = functionConverts;
		if (values == null || values.length == 0 || converters.isEmpty() || sql.indexOf('(') < 0) {
			return;
		}
		if (converters.stream().noneMatch(f -> f.getClass() == AddMonths.class || f.getClass() == LastDay.class)) {
			return;
		}
		Matcher matcher = PG_TIMESTAMP_ONLY_ARGUMENT.matcher(sql);
		StringBuilder typed = null;
		int start = 0;
		int index = 0;
		int offset = 0;
		while (matcher.find()) {
			int nameIndex = matcher.start();
			if ((nameIndex > 0 && isIdentifierPart(sql.charAt(nameIndex - 1))) || isQualifiedCall(sql, nameIndex)) {
				continue;
			}
			int position = matcher.start(1);
			while (offset < position) {
				if (sql.charAt(offset++) == '?') {
					index++;
				}
			}
			if (index >= values.length) {
				return;
			}
			Object value = values[index];
			if (value instanceof OffsetDateTime || value instanceof ZonedDateTime || (value instanceof String
					&& ISO_DATE_TIME.matcher((String) value).matches())) {
				if (typed == null) {
					typed = new StringBuilder(sql.length());
				}
				typed.append(sql, start, position).append("cast(? as timestamp)");
				start = position + 1;
			}
		}
		if (typed != null) {
			result.setSql(typed.append(sql, start, sql.length()).toString());
		}
	}

	/**
	 * @description 判断格式模型是否含时间部分(token:HH/HH24/MI/SS或%H/%i/%s)。
	 *              供to_date在PG/HANA/CH/SQLite等"date-only解析函数"上决定改用
	 *              to_timestamp/toDateTime/datetime,避免时间被静默截断
	 * @param format SQL格式参数(可含引号)
	 * @return true表示含时间token
	 */
	public static boolean hasTimeToken(String format) {
		if (format == null || format.isEmpty()) {
			return false;
		}
		return java.util.regex.Pattern.compile("(?i)(hh24|hh|mi|ss|%[his])").matcher(format).find();
	}

	/**
	 * 日期模型标记(与ToChar的DATE_MODEL_PATTERN同口径):格式含任一标记即日期格式化,
	 * 即使含0/9也按日期处理(如'yyyy-MM-dd 00:00:00')
	 */
	private static final java.util.regex.Pattern DATE_MODEL_PATTERN = java.util.regex.Pattern
			.compile("(?i)(yyyy|yy|mm|dd|hh|ss|mon|month|day|year|am|pm)|:|%[ymdhis]");

	/**
	 * @description 判断to_char格式是否数值模型:含9/0且无任何日期模型标记才是数值;
	 *              日期格式中的字面数字(00:00:00)不得误判为数值模型
	 * @param format 格式参数
	 * @return true表示数值格式模型
	 */
	public static boolean isNumericFormat(String format) {
		if (format == null || (format.indexOf('9') < 0 && format.indexOf('0') < 0)) {
			return false;
		}
		return !DATE_MODEL_PATTERN.matcher(format).find();
	}

	/**
	 * @description Java风格时间token归一为Oracle模型:java的HH=24小时/mm=分钟,而Oracle的HH=12小时/mm=月。
	 *              只归一冒号邻接的"HH:mm"/"HH:mm:ss"与"hh:mm"/"hh:mm:ss"形态,其余Oracle
	 *              token原样保留; 归一后各SQL函数适配器可统一按Oracle模型分派,避免mm被误当分钟
	 * @param formatArg SQL格式参数(含引号的字面量)
	 * @return 归一后的格式参数
	 */
	public static String normalizeJavaTimePattern(String formatArg) {
		if (!isQuotedLiteral(formatArg)) {
			return formatArg;
		}
		String tmp = formatArg.trim();
		String content = tmp.substring(1, tmp.length() - 1);
		// 含双引号字面量片段时保守跳过,避免改写Oracle/MySQL格式串中的字面文本
		if (content.indexOf('"') >= 0) {
			return formatArg;
		}
		String normalized = content.replace("HH:mm:ss", "hh24:mi:ss").replace("HH:mm", "hh24:mi")
				.replace("hh:mm:ss", "hh:mi:ss").replace("hh:mm", "hh:mi");
		return normalized.equals(content) ? formatArg : "'" + normalized + "'";
	}

	/**
	 * @description SQLServer的FORMAT(2012+)要求首参为date/time/numeric,字符串字面量直接
	 *              传入报"Argument data type varchar is invalid for argument 1 of
	 *              format function" (2025真库实测);日期格式化场景对单引号字面量显式CAST AS datetime定型,
	 *              列/表达式保持原类型(避免datetime2/datetimeoffset精度或时区信息被降级)
	 * @param arg 日期参数SQL片段
	 * @return 可被FORMAT消费的日期参数
	 */
	public static String wrapSqlServerDateFormatArg(String arg) {
		if (isQuotedLiteral(arg)) {
			return "CAST(" + arg.trim() + " AS datetime)";
		}
		return arg;
	}

	/**
	 * @description H2的to_char/formatdatetime首参须为日期时间类型,字符串字面量直接传入报 "Invalid value
	 *              for parameter dateTime"(H2 2.4真库实测);字面量CAST定型, 列/表达式保持原类型
	 * @param arg 日期参数SQL片段
	 * @return 可被H2日期格式化函数消费的参数
	 */
	public static String h2DateFormatArg(String arg) {
		if (isQuotedLiteral(arg)) {
			return "CAST(" + arg.trim() + " AS TIMESTAMP)";
		}
		return arg;
	}

	/**
	 * @description 将Oracle/Java风格格式模型转换为MySQL % 风格token,供DateFormat(源为mysql
	 *              date_format)
	 *              在非%写法时统一走既有%分派。Oracle的mm=月/mi=分钟;java的HH:mm=24小时/分钟;
	 *              裸HH按Java习惯作24小时,裸hh作12小时;双引号字面量片段原样保留
	 * @param formatArg SQL格式参数(含引号的字面量)
	 * @return MySQL % 风格格式参数;已是%风格或非字面量时原样返回
	 */
	public static String toMySqlFormat(String formatArg) {
		if (!isQuotedLiteral(formatArg)) {
			return formatArg;
		}
		String tmp = formatArg.trim();
		String content = tmp.substring(1, tmp.length() - 1);
		// 已是MySQL % 风格,保持原有分派
		if (content.indexOf('%') >= 0) {
			return formatArg;
		}
		String mapped = toMySqlFormatTokens(content);
		return mapped.equals(content) ? formatArg : "'" + mapped + "'";
	}

	/**
	 * @description update 2026-11-10
	 *              格式串token归一(入参即格式串内容,不含引号判定):Oracle/Java风格token转MySQL
	 *              %token,供带引号字面量({@link #toMySqlFormat(String)})与DateFormat的mysql/clickhouse分支
	 *              (裸格式:占位符/表达式形态)共用
	 *
	 *              <p>
	 *              抽出的原因:两处规则曾分裂——裸"HHmmss"经DateFormat分支replace链映成%H%m%s,而带引号经本类归一层是%H%i%s。
	 *              现统一由本方法承载token映射,口径单一;已是%风格的内容原样保留(幂等)。
	 *
	 * @param format 格式串(不含外层引号)
	 * @return 归一后的MySQL % 风格格式串
	 */
	public static String toMySqlFormatTokens(String format) {
		if (format == null || format.isEmpty()) {
			return format;
		}
		StringBuilder out = new StringBuilder(format.length() + 8);
		// 最近一个格式directive(如%H/%h/%Y/%d),字面分隔符不更新它;供小写mm判定是否仍处24小时上下文
		String lastDirective = null;
		for (int i = 0; i < format.length();) {
			char c = format.charAt(i);
			// Oracle/MySQL格式串中的双引号字面量片段原样保留
			if (c == '"') {
				int end = format.indexOf('"', i + 1);
				if (end < 0) {
					out.append(format.substring(i));
					break;
				}
				out.append(format, i, end + 1);
				i = end + 1;
				continue;
			}
			String rest = format.substring(i);
			String lower = rest.toLowerCase(Locale.ROOT);
			if (lower.startsWith("hh24")) {
				out.append("%H");
				lastDirective = "%H";
				i += 4;
				continue;
			}
			// java风格时间:HH=24小时、hh=12小时、mm=分钟
			if (rest.startsWith("HH:mm:ss")) {
				out.append("%H:%i:%s");
				lastDirective = "%s";
				i += 9;
				continue;
			}
			if (rest.startsWith("HH:mm")) {
				out.append("%H:%i");
				lastDirective = "%i";
				i += 5;
				continue;
			}
			if (rest.startsWith("hh:mm:ss")) {
				out.append("%h:%i:%s");
				lastDirective = "%s";
				i += 9;
				continue;
			}
			if (rest.startsWith("hh:mm")) {
				out.append("%h:%i");
				lastDirective = "%i";
				i += 5;
				continue;
			}
			if (lower.startsWith("yyyy")) {
				out.append("%Y");
				lastDirective = "%Y";
				i += 4;
				continue;
			}
			if (lower.startsWith("yy")) {
				out.append("%y");
				lastDirective = "%y";
				i += 2;
				continue;
			}
			// update 2026-11-11 mm语义按大小写分治(先大小写不敏感命中,再按原串大小写决定%m/%i):
			// - 大写MM恒为月份(java的月份也是MM,殊途同归)
			// - 小写mm仅最近一个directive为%H(HH/HH24/hh24,java 24小时上下文)时为分钟,字面分隔符不切断该上下文
			// (HHmmss/HHmm/HH时mm分/HH-mm/HH mm);其余(小写hh后/串首/日期后)为Oracle月份
			// (Oracle格式token大小写不敏感,hhmm=小时+月份)
			// - 混合大小写(Mm/mM)与两种纯大小写同义归月,不能落到逐字符输出(否则MySQL把"M"/"m"当字面量输出)
			// 分钟的Oracle正写仍为mi/MI,java 12小时+分钟的hhmm形态按Oracle解释(取舍声明见方法注释)
			if (lower.startsWith("mm")) {
				boolean upper = rest.startsWith("MM");
				boolean after24Hour = !upper && "%H".equals(lastDirective);
				String directive = after24Hour ? "%i" : "%m";
				out.append(directive);
				lastDirective = directive;
				i += 2;
				continue;
			}
			if (lower.startsWith("mi")) {
				out.append("%i");
				lastDirective = "%i";
				i += 2;
				continue;
			}
			if (lower.startsWith("dd")) {
				out.append("%d");
				lastDirective = "%d";
				i += 2;
				continue;
			}
			if (lower.startsWith("ss")) {
				out.append("%s");
				lastDirective = "%s";
				i += 2;
				continue;
			}
			// 裸HH按Java习惯24小时,裸hh按12小时
			if (rest.startsWith("HH")) {
				out.append("%H");
				lastDirective = "%H";
				i += 2;
				continue;
			}
			if (rest.startsWith("hh")) {
				out.append("%h");
				lastDirective = "%h";
				i += 2;
				continue;
			}
			out.append(c);
			i++;
		}
		return out.toString();
	}

	/**
	 * update 2026-10-11 oracle系日期函数的字面量参数包裹:裸字符串字面量按长度启发式包to_date(规避oracle默认NLS格式不认
	 * ISO串,真库实测ORA-01861);列/表达式原样返回
	 *
	 * @param arg 日期参数SQL片段
	 * @return oracle系可直接消费的日期表达式
	 */
	public static String oracleDateLiteralExpr(String arg) {
		if (arg == null) {
			return arg;
		}
		String tmp = arg.trim();
		if (tmp.length() > 2 && tmp.startsWith("'") && tmp.endsWith("'")
				&& tmp.indexOf((char) 39, 1) == tmp.length() - 1) {
			if (tmp.length() > 12) {
				return "to_date(" + tmp + ",'yyyy-MM-dd hh24:mi:ss')";
			}
			return "to_date(" + tmp + ",'yyyy-MM-dd')";
		}
		return arg;
	}

	/**
	 * update 2026-10-11
	 * pg系日期运算的字面量参数定型:裸字符串字面量包::timestamp(og7/vastbase真库实测,unknown字面量
	 * +interval会按interval解析报错);列/表达式原样返回
	 *
	 * @param arg 日期参数SQL片段
	 * @return pg系可直接参与interval运算的表达式
	 */
	/**
	 * 日期函数字面量参数的cast定型(瀚高形态):裸字符串字面量包 cast(x as date)(瀚高真库实测:
	 * last_day/add_months对裸串报类型推断歧义,cast可用;瀚高to_date未验证故不用oracle包裹形态);列/表达式原样返回
	 *
	 * @param arg 日期参数SQL片段
	 * @return 可直接参与日期函数的表达式
	 */
	public static String castLiteralDate(String arg) {
		if (arg == null) {
			return arg;
		}
		String tmp = arg.trim();
		if (tmp.length() > 2 && tmp.startsWith("'") && tmp.endsWith("'")
				&& tmp.indexOf((char) 39, 1) == tmp.length() - 1) {
			return "cast(" + tmp + " as date)";
		}
		return arg;
	}

	public static String castLiteralTimestamp(String arg) {
		if (arg == null) {
			return arg;
		}
		String tmp = arg.trim();
		if (tmp.length() > 2 && tmp.startsWith("'") && tmp.endsWith("'")
				&& tmp.indexOf((char) 39, 1) == tmp.length() - 1) {
			return "(" + tmp + ")::timestamp";
		}
		return arg;
	}

	public static String sqliteDateTextExpr(String arg) {
		if (arg == null) {
			return arg;
		}
		String tmp = arg.trim();
		if (tmp.length() > 2 && tmp.startsWith("'") && tmp.endsWith("'") && tmp.indexOf('\'', 1) == tmp.length() - 1) {
			return tmp;
		}
		// 函数调用/表达式形态:sqlite日期与文本函数返回值均为文本,直接透传
		// (数值表达式传入日期函数本属误用,不做防御)
		if (tmp.indexOf('(') >= 0) {
			return tmp;
		}
		// update 2026-11-10 裸标识符(列名)维持/1000包裹:sqlite列的日期形态存在真歧义——JDBC
		// setTimestamp绑定(sqltoy ORM主流链路)存毫秒Long,/1000正确;SQL字面量insert存TEXT,
		// /1000会算出1970。无法静态消解,跟随JDBC绑定主流;字面量/函数/TEXT列场景请以表达式形态
		// (如date('...'))传入即走透传分支
		// update 2026-11-11 TEXT/INTEGER 双形态运行时判别:毫秒INTEGER(ORM setTimestamp写入,真库实证
		// typeof=integer)走/1000归一;TEXT列(外部工具写入或DDL声明TEXT)按本地墙钟文本原样解析。
		// 原实现对TEXT列把 '2026-11-11 10:00:00'/1000 数值化成2,导致week/weekday/dayofweek/
		// unix_timestamp 全部静默错值(真库实测:week=0/weekday=3/dow=5/unix=2,正确45/2/4/1794391200)
		return "case when typeof(" + tmp + ") in ('integer','real') then datetime(" + tmp
				+ "/1000,'unixepoch','localtime') else datetime(" + tmp + ") end";
	}

	/**
	 * update 2026-9-10 PG语法系to_char首参为参数占位符时的显式定型:pgjdbc系驱动对日期参数以UNSPECIFIED OID发送,
	 * vanilla
	 * PG的to_char(unknown,unknown)因timestamp/date/numeric/interval多重载报"function is
	 * not unique"(postgresql16.15实爆),openGauss/gaussdb误选numeric重载报"invalid input
	 * syntax for type numeric",og7报"could not determine data
	 * type",仅vastbase恰好选对——同一SQL四种结局,统一以::timestamp
	 * 显式定型修复。注意:函数转换发生在命名参数替换为?之前,首参可能是?、:name或#[name]三种占位形态,
	 * 须保留原token返回(替换为?会破坏参数索引对齐);oracle/dm/oceanbase驱动日期参数定型发送且无::语法,不在处理范围。
	 *
	 * @param dialect              目标方言dbType
	 * @param firstArg             to_char首参SQL片段
	 * @param format               转换后的格式模型串(用于数值模型判别)
	 * @param numericModelPossible 是否可能为数值格式化场景(to_char(numeric,'999.99')):格式模型
	 *                             含9/0数值占位时不cast——数值参数经setBigDecimal等定型绑定
	 *                             原生可解重载,强转timestamp反而破坏该场景
	 * @return 处理后的首参SQL片段
	 */
	public static String pgToCharParamCast(int dialect, String firstArg, String format, boolean numericModelPossible) {
		if (firstArg == null) {
			return firstArg;
		}
		String argTrim = firstArg.trim();
		// 参数占位符三形态:?(已替换)、:name(命名参数)、#[name](sqltoy中括号命名参数)
		boolean placeholder = "?".equals(argTrim) || argTrim.matches(":[A-Za-z_][A-Za-z0-9_]*")
				|| argTrim.matches("#\\[[^\\]]+\\]");
		// update 2026-10-20
		// 字符串日期字面量同样须定型:oracle的to_char('2026-..','hh24:mi:ss')按数字隐式转换报ORA-01722,
		// pg的to_char(unknown,unknown)报重载歧义(真库实测);仅日期模型处理,数值格式模型(to_char(x,'999.99'))保持原类型
		boolean dateLiteral = isQuotedLiteral(argTrim);
		if (!placeholder && !dateLiteral) {
			return firstArg;
		}
		// update 2026-10-11 pgSyntax方言集补
		// KINGBASE(KingbaseES基于PG,占位符参数同样存在to_char(unknown,unknown)重载歧义)
		// 与 HIGHGO(瀚高PG12内核,同vanilla PG的to_char重载歧义)
		boolean pgSyntax = dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.GAUSSDB
				|| dialect == DBType.MOGDB || dialect == DBType.STARDB || dialect == DBType.OSCAR
				|| dialect == DBType.OPENGAUSS || dialect == DBType.VASTBASE || dialect == DBType.KINGBASE
				|| dialect == DBType.HIGHGO;
		if (numericModelPossible && isNumericFormat(format)) {
			return firstArg;
		}
		if (dateLiteral) {
			if (pgSyntax) {
				return "(" + argTrim + "::timestamp)";
			}
			// oracle/to_char要求日期或数字,字面量按长度启发式包to_date(与ToDate单参同法)
			if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11) {
				return oracleDateLiteralExpr(argTrim);
			}
			return firstArg;
		}
		if (!pgSyntax) {
			return firstArg;
		}
		return "(" + argTrim + "::timestamp)";
	}

}
