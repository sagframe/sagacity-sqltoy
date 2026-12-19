package org.sagacity.sqltoy.plugins.function.impl;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @project sagacity-sqltoy
 * @description MySQL系find_in_set(str,逗号分隔串)的跨库适配:判断str是否为list中的完整元素。
 *              条件上下文改写为boolean(pg系where必须boolean,不接受"非零整数即真"),函数后的
 *              ">0/>=1/!=0/&lt;&gt;0"命中比较与"=0"未命中比较由suffix钩子连带消费改写;
 *              投影/值上下文(select列表、then/else、order/group by等)改写为整数位置,
 *              支持"=2"等位置比较;裸真值形态(WHERE find_in_set(..)...)与显式比较形态全兼容。
 * @author zhongxuchen
 * @version v1.0,Date:2026-10-11
 */
public class FindInSet extends IFunction {
	private static Pattern regex = Pattern.compile("(?i)\\W(find_in_set)\\(");

	private static final String COMPARISON = ">=|<=|<>|!=|=|>|<";
	private static final String INTEGER_COMPARISON = "\\s*(" + COMPARISON + ")\\s*(\\d+)";
	private static final Pattern cmpPattern = Pattern.compile(INTEGER_COMPARISON);
	// 动态段以 AND/OR 开始时，前面的整数比较已结束。#[+ :delta] 等仍属于比较右值。
	private static final Pattern valueSuffix = Pattern.compile("(?i)" + INTEGER_COMPARISON
			+ "(?=\\s*(?:$|[),;\\]]|#\\[\\s*(?:and|or)\\b"
			+ "|\\b(?:and|or|then|else|end|when|from|as|order|group|having|limit|offset|fetch|union|intersect|except)\\b))"
			+ "|(?=\\s*(?:" + COMPARISON + "|(?:not\\s+)?(?:between|in)\\b|is\\s+(?:not\\s+)?null\\b|,))");

	@Override
	public String dialects() {
		return ALL;
	}

	@Override
	public Pattern regex() {
		return regex;
	}

	@Override
	public boolean suffixNeedsParen() {
		return false;
	}

	@Override
	public Pattern suffixPattern() {
		return valueSuffix;
	}

	@Override
	public String wrap(int dialect, String functionName, boolean hasArgs, String... args) {
		return wrapInternal(dialect, args, true);
	}

	@Override
	public String wrap(int dialect, String functionName, boolean hasArgs, boolean projection, String... args) {
		if (projection) {
			return projectionExpr(dialect, args);
		}
		return wrapInternal(dialect, args, true);
	}

	@Override
	public String wrapWithSuffix(int dialect, String functionName, String suffix, String... args) {
		String compact = suffix == null ? "" : suffix.replaceAll("\\s+", "");
		// 既有布尔口径族保持不变:>0/>=1/!=0/<>0按命中boolean,=0按未命中boolean
		if (">0".equals(compact) || ">=1".equals(compact) || "!=0".equals(compact) || "<>0".equals(compact)) {
			return wrapInternal(dialect, args, true);
		}
		if ("=0".equals(compact)) {
			return wrapInternal(dialect, args, false);
		}
		// update 2026-10-20 位置口径:=1/=2/>1/<3等按整数位置比较
		String position = projectionExpr(dialect, args);
		if (position == null) {
			return super.IGNORE;
		}
		if (compact.isEmpty()) {
			// SQLite 的 JDBC BigDecimal 可按文本绑定，显式整数亲和性保证数值比较。
			return dialect == DBType.SQLITE ? "cast(" + position + " as integer)" : position;
		}
		Matcher matcher = cmpPattern.matcher(suffix);
		if (!matcher.matches()) {
			return super.IGNORE;
		}
		return "(" + position + " " + matcher.group(1) + " " + matcher.group(2) + ")";
	}

	/**
	 * 按方言组织"完整元素相等"的boolean表达式
	 *
	 * @param dialect 目标方言
	 * @param args    函数参数(str, list)
	 * @param hit     true=命中口径(strpos…>0),false=未命中口径(strpos…=0)
	 * @return 改写表达式;参数形态不完整或MySQL系原生返回null(原样保留)
	 */
	private String wrapInternal(int dialect, String[] args, boolean hit) {
		if (args == null || args.length != 2 || isMysqlFamily(dialect)) {
			return super.IGNORE;
		}
		String str = args[0], list = args[1];
		// 列表需要重复引用，位置参数只能绑定一次。
		if (hasPositionalArg(dialect, list)) {
			return positionalListExpr(dialect, str, list, hit);
		}
		String haystack = paddedValue(dialect, list);
		String needle = paddedValue(dialect, str);
		boolean positionalStr = hasPositionalArg(dialect, str);
		if (positionalStr) {
			needle = paddedPositionalNeedle(dialect, str, needle);
			// 单个问号保持在查找串中。空列表只补一个逗号，保留非空列表中的空元素。
			haystack = searchList(dialect, list, haystack);
		}
		String position = positionExpr(dialect, needle, haystack);
		if (position == null) {
			return super.IGNORE;
		}
		if (isQuotedComma(str)) {
			position = commaLiteralPosition(dialect, list);
		} else if (!positionalStr) {
			position = guardPosition(dialect, str, list, position);
		}
		return "(" + position + (hit ? ">0)" : "=0)");
	}

	/**
	 * 投影/值上下文:返回整数位置表达式(含首参逗号守卫)。
	 *
	 * @param dialect 目标方言
	 * @param args    函数参数(str, list)
	 * @return 位置表达式;MySQL系原生/参数不完整/未知方言返回null(原样保留)
	 */
	private String projectionExpr(int dialect, String[] args) {
		if (args == null || args.length != 2 || isMysqlFamily(dialect)) {
			return super.IGNORE;
		}
		String str = args[0], list = args[1];
		if (hasPositionalArg(dialect, str) || hasPositionalArg(dialect, list)) {
			// 计算元素序号时会重复引用实参。
			return super.IGNORE;
		}
		String position = positionExpr(dialect, paddedValue(dialect, str), paddedValue(dialect, list));
		if (position == null) {
			return super.IGNORE;
		}
		if (isQuotedComma(str)) {
			return commaLiteralPosition(dialect, list);
		}
		return guardedOrdinal(dialect, str, list, position);
	}

	private String positionalListExpr(int dialect, String str, String list, boolean hit) {
		if (!"?".equals(list.trim()) || hasPositionalArg(dialect, str)) {
			return super.IGNORE;
		}
		// 子查询只绑定列表，查找值仍在外层解析，避免与绑定列重名时被遮蔽。
		String listColumn = "fis_list";
		String paddedList = searchList(dialect, listColumn, paddedValue(dialect, listColumn));
		String haystack;
		if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.OCEANBASE) {
			haystack = "(select " + paddedList + " from (select ? " + listColumn + " from dual) fis_bind)";
		} else {
			// jre8同步适配:switch表达式(JDK14)改if-else链
			String listArg;
			if (dialect == DBType.H2) {
				listArg = "cast(? as varchar)";
			} else if (dialect == DBType.SQLSERVER) {
				listArg = "cast(? as nvarchar(max))";
			} else if (dialect == DBType.DB2) {
				listArg = "cast(? as clob)";
			} else {
				listArg = isPgFamily(dialect) ? "cast(? as varchar)" : null;
			}
			if (listArg == null) {
				return super.IGNORE;
			}
			haystack = selectFromArgumentValues(paddedList, new String[] { listArg }, listColumn);
		}
		String needle = dialect == DBType.SQLSERVER ? "cast((" + str + ") as nvarchar(max))" : "(" + str + ")";
		String position = isQuotedComma(str) ? commaLiteralPosition(dialect, haystack)
				: "(case when (" + str + ") is null then null else "
						+ positionExpr(dialect, paddedValue(dialect, needle), haystack) + " end)";
		return "(" + position + (hit ? ">0)" : "=0)");
	}

	private String searchList(int dialect, String list, String paddedList) {
		return "(case when (" + list + ") is null then null when " + emptyList(dialect, paddedList)
				+ " then ',' else " + paddedList + " end)";
	}

	private String guardedOrdinal(int dialect, String str, String list, String position) {
		String ordinal = ordinalExpr(dialect, list, position);
		if (dialect == DBType.IOTDB) {
			// IoTDB 2.0.12 真库实测:早期把 strpos 放进 CASE 条件/分支的守卫形态会返回 NULL,
			// 改用纯算术因子消掉 comma 守卫,避免把 strpos 条件与 strpos 分支放进 CASE。
			String commaGuard = "(1-LEAST(" + commaExpr(dialect, str) + ",1))";
			String result = "CAST((" + ordinal + ") * " + commaGuard + " AS INT32)";
			return guardPosition(dialect, str, list, result);
		}
		String result = "case when " + commaExpr(dialect, str) + " > 0 then 0 else " + ordinal + " end";
		return guardPosition(dialect, str, list, result);
	}

	private String guardPosition(int dialect, String str, String list, String position) {
		if (dialect == DBType.IOTDB) {
			// IoTDB 2.0.12 真库实测:早期 CASE/IF 守卫配合 strpos/replace 的表达式会返回 NULL;
			// 改用纯算术:空列表(补逗号后长度2)用 SIGN(...)=0 归零;str/list 为 NULL 时
			// length(NULL)=NULL,用 +0*length(...) 传播 NULL 语义(MySQL 的 NULL 入参契约)。
			String paddedList = paddedValue(dialect, list);
			return "CAST((" + position + ") * SIGN(length(" + paddedList + ")-2) AS INT32) + 0*length(" + list
					+ ") + 0*length(" + str + ")";
		}
		return "(case when (" + str + ") is null or (" + list + ") is null then null when "
				+ emptyList(dialect, paddedValue(dialect, list)) + " then 0 else " + position + " end)";
	}

	private String paddedPositionalNeedle(int dialect, String str, String padded) {
		if (!"?".equals(str.trim())) {
			return padded;
		}
		String from;
		if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.DM
				|| dialect == DBType.OCEANBASE) {
			from = " from dual";
		} else if (dialect == DBType.KINGBASE) {
			from = "";
		} else {
			return padded;
		}
		// 这些方言的拼接在 Oracle 兼容语义下会把 NULL 变成空元素。局部引用使问号只出现一次。
		return "(select case when fis_arg is null then null else " + paddedValue(dialect, "fis_arg")
				+ " end from (select ? fis_arg" + from + ") fis_bind)";
	}

	private String emptyList(int dialect, String paddedList) {
		// 用补逗号后的长度区分空列表和仅含空格的元素，也兼容可隐式拼接的数值列。
		return lengthFn(dialect) + "(" + paddedList + ")=2";
	}

	private String commaLiteralPosition(int dialect, String list) {
		if (dialect == DBType.IOTDB) {
			return "(case when (" + list + ") is null then CAST(NULL AS INT32) else CAST(0 AS INT32) end)";
		}
		return "(case when (" + list + ") is null then null else 0 end)";
	}

	/**
	 * @description 把"补逗号后子串定位"的字符位置还原成元素序号(MySQL find_in_set返回值):
	 *              序号=匹配起点之前的逗号个数+1。例:',a,b,' 中 ',b,' 起点为3,前段',a'含1个逗号,
	 *              序号=2;元素a的起点为1,前段空串,序号=1。
	 * @param dialect  目标方言
	 * @param list     逗号分隔集合串
	 * @param position 字符位置表达式(0表示未找到)
	 * @return 元素序号表达式
	 */
	private String ordinalExpr(int dialect, String list, String position) {
		String padded = paddedValue(dialect, list);
		if (dialect == DBType.IOTDB) {
			// IoTDB 2.0.12 真库实测:早期 CASE 内重复 strpos 的形态返回 NULL,这里改为纯算术:
			// 取补逗号串从开头到命中起点(含起点前导逗号)的子串,逗号个数即元素序号;
			// position=0(未命中)时长度 0 的子串得到 0 个逗号,天然返回 0。
			String prefix = substringExpr(dialect, padded, position);
			String prefixLength = ordinalLength(dialect, prefix);
			String replacedLength = ordinalLength(dialect, replaceExpr(dialect, prefix));
			return "((" + prefixLength + ")-(" + replacedLength + "))";
		}
		// 长度用case钳到>=0:未找到(position=0)或首元素(position=1)时 substring长度0,
		// 规避sqlserver "Invalid length parameter"、pg负长度等报错
		String prefixLen = "case when (" + position + ")>1 then (" + position + ")-1 else 0 end";
		String prefix = substringExpr(dialect, padded, prefixLen);
		String prefixLength = ordinalLength(dialect, prefix);
		String replacedLength = ordinalLength(dialect, replaceExpr(dialect, prefix));
		return "case when (" + position + ")=0 then 0 else (" + prefixLength + "-" + replacedLength + "+1) end";
	}

	private String ordinalLength(int dialect, String value) {
		if (dialect == DBType.SQLSERVER) {
			// 加后缀让前后两次 LEN 都计入空格，后缀长度在相减时抵消。
			return "len(concat(cast('' as varchar(max))," + value + ",'.'))";
		}
		if (dialect == DBType.IOTDB) {
			// IoTDB COALESCE 要求各分支严格同型,length('')=0 直接可用,无需 coalesce。
			return lengthFn(dialect) + "(" + value + ")";
		}
		// Oracle 的空子串是 NULL，长度按 0 比较。
		return "coalesce(" + lengthFn(dialect) + "(" + value + "),0)";
	}

	private String paddedValue(int dialect, String value) {
		if (dialect == DBType.SQLSERVER) {
			return "','+cast((" + value + ") as nvarchar(max))+','";
		}
		if (dialect == DBType.DORIS || dialect == DBType.STARROCKS || dialect == DBType.CLICKHOUSE) {
			return "concat(','," + value + ",',')";
		}
		// H2 的 concat 会跳过 NULL，|| 会传播 NULL。
		return "','||" + value + "||','";
	}

	private String substringExpr(int dialect, String source, String lengthExpr) {
			if (dialect == DBType.SQLSERVER || dialect == DBType.CLICKHOUSE || dialect == DBType.IOTDB) {
				return "substring(" + source + ",1," + lengthExpr + ")";
			}
		return "substr(" + source + ",1," + lengthExpr + ")";
	}

	private String lengthFn(int dialect) {
		if (dialect == DBType.SQLSERVER) {
			return "len";
		}
		if (dialect == DBType.CLICKHOUSE) {
			return "lengthUTF8";
		}
		return "length";
	}

	private String replaceExpr(int dialect, String source) {
		if (dialect == DBType.CLICKHOUSE) {
			return "replaceAll(" + source + ", ',', '')";
		}
		return "replace(" + source + ", ',', '')";
	}

	/**
	 * @return 整数位置表达式(不含首参逗号守卫);未知方言返回null
	 */
	private String positionExpr(int dialect, String needle, String haystack) {
		// 精确子串定位，元素中的 % 和 _ 不具有通配符含义。
		if (isPgFamily(dialect) || dialect == DBType.IOTDB) {
			return "strpos(" + haystack + ", " + needle + ")";
		}
		if (dialect == DBType.H2 || dialect == DBType.DORIS || dialect == DBType.STARROCKS
				|| dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.DM
				|| dialect == DBType.OCEANBASE || dialect == DBType.SQLITE) {
			return "instr(" + haystack + ", " + needle + ")";
		}
		if (dialect == DBType.SQLSERVER) {
			return "charindex(" + needle + ", " + haystack + ")";
		}
		if (dialect == DBType.DB2) {
			return "locate(" + needle + ", " + haystack + ")";
		}
		if (dialect == DBType.HANA) {
			return "locate(" + haystack + ", " + needle + ")";
		}
		if (dialect == DBType.CLICKHOUSE) {
			return "position(" + haystack + ", " + needle + ")";
		}
		return null;
	}

	/**
	 * @return 首参是否包含逗号的表达式(整数>0表示含逗号)
	 */
	private String commaExpr(int dialect, String str) {
		if (isPgFamily(dialect) || dialect == DBType.IOTDB) {
			return "strpos(" + str + ", ',')";
		}
		if (dialect == DBType.SQLSERVER) {
			return "charindex(',', cast((" + str + ") as nvarchar(max)))";
		}
		if (dialect == DBType.DB2) {
			return "locate(',', " + str + ")";
		}
		if (dialect == DBType.HANA) {
			return "locate(" + str + ", ',')";
		}
		if (dialect == DBType.CLICKHOUSE) {
			return "position(" + str + ", ',')";
		}
		return "instr(" + str + ", ',')";
	}

	private static boolean isMysqlFamily(int dialect) {
		// update 2026-11-12 OB移出:框架约定dialect=oceanbase即Oracle模式租户(与DateDiff等一致),
		// Oracle模式无find_in_set,走Oracle系instr+||组合
		return dialect == DBType.MYSQL || dialect == DBType.MYSQL57 || dialect == DBType.TIDB;
	}

	private static boolean isPgFamily(int dialect) {
		return dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.GAUSSDB
				|| dialect == DBType.OPENGAUSS || dialect == DBType.OSCAR || dialect == DBType.STARDB
				|| dialect == DBType.MOGDB || dialect == DBType.VASTBASE || dialect == DBType.KINGBASE
				|| dialect == DBType.HIGHGO;
	}

	private static boolean isQuotedComma(String str) {
		String strTrim = str.trim();
		boolean quotedStr = strTrim.length() > 1 && strTrim.startsWith("'") && strTrim.endsWith("'")
				&& strTrim.indexOf('\'', 1) == strTrim.length() - 1;
		return quotedStr && strTrim.indexOf(',', 1) >= 0;
	}
}
