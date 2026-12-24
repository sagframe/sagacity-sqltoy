package org.sagacity.sqltoy.plugins.function.impl;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;

/**
 * @project sagacity-sqltoy
 * @description 标准EXTRACT(分量 FROM x)与pg的date_part('分量',x)作为源形态的跨库适配
 *              (A方案2026-10-11,遵循"不能只认mysql写法"——pg/oracle用户的原生写法)。
 *              支持分量:YEAR/MONTH/DAY/QUARTER/HOUR/MINUTE/SECOND,以及update 2026-12-21补的EPOCH
 *              (单时间戳=距1970-01-01的秒数,两时间戳相减=耗时秒数,保留小数秒,详见wrapEpoch)。
 *              绝大多数库EXTRACT原生(mysql系/pg系/og族/kingbase/vastbase/ch/hana/h2/
 *              db2/oracle[年月日]);例外:sqlserver转DATEPART;sqlite转cast+strftime;
 *              oracle的QUARTER不被EXTRACT支持(ORA-00907,真库实测)转to_number(to_char);
 *              db2的QUARTER走原生QUARTER(x);hana的QUARTER实测返回'2026-Q1'非数值,
 *              以月份算术承担;oracle的时分秒须timestamp定型,包CAST。
 * @author zhongxuchen
 * @version v1.0,Date:2026-10-11
 */
public class Extract extends IFunction {
	private static Pattern regex = Pattern.compile("(?i)\\W(extract|date_part|datepart)\\(");

	// extract(x from y)参数内的分量 FROM 分隔:
	// update 2026-12-22 兼容紧凑写法 extract(epoch from(x)) 与多行参数(DOTALL + 词边界防误吃 fromage)
	private static Pattern FROM_PATTERN = Pattern.compile("(?is)^(\\w+)\\s+from\\b\\s*(.+)$");

	private static final Pattern TIMESTAMP_CAST_START = Pattern.compile("(?i)^cast\\s*\\(");
	private static final Pattern TIMESTAMP_CAST_END = Pattern.compile("(?i)\\s+as\\s+timestamp(?:\\s*\\(\\s*\\d+\\s*\\))?\\s*\\)$");

	@Override
	public String dialects() {
		return ALL;
	}

	@Override
	public Pattern regex() {
		return regex;
	}

	@Override
	public String wrap(int dialect, String functionName, boolean hasArgs, String... args) {
		if (args == null || args.length == 0) {
			return super.IGNORE;
		}
		String funLow = functionName.toLowerCase(Locale.ROOT);
		String part;
		String base;
		// update 2026-11-10 补datepart源(sqlserver习惯):与date_part同序(part,base),part为裸
		// 标识符(不带引号),replace后同路径;sqlserver特有分量(dw/wk)未在归一表走default响亮
		if ("date_part".equals(funLow) || "datepart".equals(funLow)) {
			if (args.length < 2) {
				return super.IGNORE;
			}
			part = args[0].trim().replace("'", "").toUpperCase(Locale.ROOT);
			base = args[1].trim();
		} else {
			Matcher m = FROM_PATTERN.matcher(args[0].trim());
			if (!m.matches()) {
				// 非分量FROM形态(异常写法),原样保留响亮
				return super.IGNORE;
			}
			part = m.group(1).toUpperCase(Locale.ROOT);
			base = m.group(2).trim();
		}
		if ("EPOCH".equals(part)) {
			return wrapEpoch(dialect, base);
		}
		if (!isSupported(part) && !(dialect == DBType.DB2
				&& ("DOW".equals(part) || "DOY".equals(part) || "WEEK".equals(part)))) {
			return super.IGNORE;
		}
		boolean datePart = !"HOUR".equals(part) && !"MINUTE".equals(part) && !"SECOND".equals(part);
		if (dialect == DBType.DB2 || (datePart && "datepart".equals(funLow)
				&& (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14
						|| dialect == DBType.KINGBASE || dialect == DBType.OPENGAUSS))) {
			base = FunctionUtils.castTimestampParam(base);
		}
		// 原生EXTRACT族(mysql系含OB/tidb/doris/starrocks/pg系含og族/kingbase/vastbase/
		// ch/hana/h2;oracle年月日原生):归一EXTRACT形态渲染(幂等)
		boolean extractNative = dialect == DBType.MYSQL || dialect == DBType.MYSQL57 || dialect == DBType.TIDB
				|| dialect == DBType.DORIS || dialect == DBType.STARROCKS || dialect == DBType.OCEANBASE
				|| dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.GAUSSDB
				|| dialect == DBType.OPENGAUSS || dialect == DBType.MOGDB || dialect == DBType.VASTBASE
				|| dialect == DBType.OSCAR || dialect == DBType.STARDB || dialect == DBType.KINGBASE
				|| dialect == DBType.HIGHGO || dialect == DBType.CLICKHOUSE || dialect == DBType.HANA
				|| dialect == DBType.H2;
		if (extractNative) {
			// 基参定型按家族:pg系::timestamp;hana包to_date;mysql系/ch/h2裸参原生可解析
			String typed = typedBase(dialect, base);
			if ("QUARTER".equals(part)) {
				if (dialect == DBType.HANA) {
					return "(floor((month(" + typed + ")-1)/3)+1)";
				}
				return "EXTRACT(QUARTER FROM " + typed + ")";
			}
			return "EXTRACT(" + part + " FROM " + typed + ")";
		}
		// 达梦原生 DATEPART 保留整型秒，EXTRACT 和 date_part 的秒分量允许小数。
		if (dialect == DBType.SQLSERVER || (dialect == DBType.DM && "datepart".equals(funLow))) {
			return "DATEPART(" + part.toLowerCase(Locale.ROOT) + "," + base + ")";
		}
		if (dialect == DBType.SQLITE) {
			if ("QUARTER".equals(part)) {
				String m1 = FunctionUtils.sqliteDateTextExpr(base);
				return "(cast((cast(strftime('%m'," + m1 + ") as integer)-1)/3 as integer)+1)";
			}
			String fmt = fmtOf(part);
			return "cast(strftime('" + fmt + "'," + FunctionUtils.sqliteDateTextExpr(base) + ") as integer)";
		}
		// oracle/oracle11/dm:年月日原生;QUARTER不被EXTRACT支持(实测oracle ORA-00907/
		// dm报参数非法)转to_char('Q');时分秒须timestamp定型包CAST(DATE列直接EXTRACT报错)
		if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.DM) {
			String ob = FunctionUtils.oracleDateLiteralExpr(base);
			if ("QUARTER".equals(part)) {
				return "to_number(to_char(" + ob + ",'Q'))";
			}
			if ("HOUR".equals(part) || "MINUTE".equals(part) || "SECOND".equals(part)) {
				if (!isTimestampCast(ob)) {
					ob = "CAST(" + ob + " AS TIMESTAMP)";
				}
				return "EXTRACT(" + part + " FROM " + ob + ")";
			}
			return "EXTRACT(" + part + " FROM " + ob + ")";
		}
		// db2:EXTRACT年月日时分秒原生;QUARTER走原生QUARTER(x)
		if (dialect == DBType.DB2) {
			if ("QUARTER".equals(part)) {
				return "QUARTER(" + base + ")";
			}
			return "EXTRACT(" + part + " FROM " + base + ")";
		}
		return super.IGNORE;
	}

	/**
	 * update 2026-12-21 补 pg 的 EPOCH 分量(此前不在支持清单,所有方言原样放行,达梦/oracle/mysql 等报
	 * 语法错或不认分量)。单时间戳=距 1970-01-01 00:00:00 的秒数,两时间戳相减=耗时秒数,按无时区墙钟差口径
	 * (与 pg 对 timestamp 的原生语义一致)。pg 系(og 族/kingbase/vastbase/瀚高)原生支持,原样保留;
	 * 其余库统一改写成"被减数-减数"的差值表达式:达梦时间戳相减折秒、oracle 转日期相减折秒、mysql 系/
	 * sqlserver/h2 微秒差折秒、hana 秒差、sqlite 儒略日差、db2/clickhouse/doris/starrocks 整秒差。
	 * 除 db2 外每个实参在产物中只出现一次且保持原序,不影响位置占位符绑定。
	 */
	private String wrapEpoch(int dialect, String base) {
		String expr = (base == null) ? "" : base.trim();
		if (expr.isEmpty()) {
			return super.IGNORE;
		}
		if (isPgEpochNative(dialect)) {
			return wrapPgEpoch(expr);
		}
		String[] range = splitEpochRange(expr, SqlConfigParseUtils.isBackslashEscapeDialect(dialect));
		if (range == null) {
			return super.IGNORE;
		}
		String converted = renderEpoch(dialect, range);
		if (converted == null) {
			return super.IGNORE;
		}
		// db2 模板会两次引用实参,复制位置占位符会改变 JDBC 绑定,数量变化即保留源函数(与 DateDiff 同口径)
		if (countPositionalArgs(dialect, expr) != countPositionalArgs(dialect, converted)) {
			return super.IGNORE;
		}
		return converted;
	}

	/**
	 * @description 识别 EPOCH 的作用对象:剥掉整体包裹的括号后,顶层恰好一个减号即两时间戳相减→[被减数,减数];
	 *              没有顶层减号即单时间戳→[null,时间戳];其余形态(interval 运算/多个减号/一元负号等)返回 null 不处理
	 */
	private static String[] splitEpochRange(String expr, boolean backslashEscape) {
		String body = expr;
		while (body.startsWith("(")) {
			int close = StringUtil.getSymMarkIndexSkipQuoted("(", ")", body, 0, backslashEscape);
			if (close != body.length() - 1) {
				break;
			}
			body = body.substring(1, close).trim();
		}
		int depth = 0;
		int minus = -1;
		for (int i = 0; i < body.length(); i++) {
			char c = body.charAt(i);
			if (c == '\'' || c == '"' || c == '`') {
				i = skipQuoted(body, i, c, backslashEscape);
			} else if (c == '(' || c == '[' || c == '{') {
				depth++;
			} else if (c == ')' || c == ']' || c == '}') {
				depth--;
			} else if (c == '-' && depth == 0) {
				// -> / ->> 是 json 取值运算符,不是减号
				if (i + 1 < body.length() && body.charAt(i + 1) == '>') {
					i++;
					continue;
				}
				if (minus >= 0) {
					return null;
				}
				minus = i;
			}
		}
		if (minus < 0) {
			// interval 字面量等非时间戳形态不做换算
			return isIntervalExpr(body) ? null : new String[] { null, body };
		}
		String left = body.substring(0, minus).trim();
		String right = body.substring(minus + 1).trim();
		if (left.isEmpty() || right.isEmpty() || isIntervalExpr(left) || isIntervalExpr(right)) {
			return null;
		}
		return new String[] { left, right };
	}

	private static boolean isIntervalExpr(String expr) {
		return expr.length() > 8 && expr.regionMatches(true, 0, "interval", 0, 8)
				&& !Character.isJavaIdentifierPart(expr.charAt(8));
	}

	/**
	 * @description EPOCH 分量的各库差值表达式:两时间戳相减按源次序(被减数-减数),单时间戳即时间戳减 1970-01-01;
	 *              实参保持原序且只出现一次(db2 除外),保证位置占位符绑定次序
	 * @param range [被减数,减数],被减数为 null 表示单时间戳
	 * @return 目标库表达式,不支持的库返回 null
	 */
	private static String renderEpoch(int dialect, String[] range) {
		boolean single = range[0] == null;
		String left = single ? range[1] : range[0];
		String right = single ? null : range[1];
		// 达梦:时间戳相减得 interval day to second,可直接乘数值折秒
		if (dialect == DBType.DM) {
			return "((" + dmTimestamp(left) + " - " + dmTimestamp(single ? "TIMESTAMP '1970-01-01 00:00:00'" : right)
					+ ") * 86400)";
		}
		// oracle:timestamp 相减得 interval 不能乘,转 DATE 相减得天数(整秒精度,DATE 无小数秒)
		if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.OCEANBASE) {
			return "ROUND((" + oracleDate(left) + " - " + oracleDate(single ? "DATE '1970-01-01'" : right)
					+ ") * 86400, 6)";
		}
		// timestampdiff(unit,d1,d2)=d2-d1,取负得 d1-d2 且实参保持原序;微秒差乘系数避免除法截断小数位
		if (dialect == DBType.MYSQL || dialect == DBType.MYSQL57 || dialect == DBType.TIDB) {
			// update 2026-12-24 KingbaseES V9(部分构建,如V009R001C001B0025)MySQL兼容模式按mysql方言配置时,
			// timestampdiff单位写作裸标识符会报column "MICROSECOND" does not exist,须为字符串字面量;
			// MySQL原生要求裸关键字(写成字符串语法错),按当前连接档案真实库类型区分
			String unit = ((dialect == DBType.MYSQL || dialect == DBType.MYSQL57) && isKingbaseMysql(dialect))
					? "'MICROSECOND'"
					: "MICROSECOND";
			return "(-timestampdiff(" + unit + "," + left + "," + (single ? "'1970-01-01 00:00:00'" : right)
					+ ") * 0.000001)";
		}
		// doris/starrocks 的 timestampdiff 是否支持微秒单位未经真库验证,取整秒
		if (dialect == DBType.DORIS || dialect == DBType.STARROCKS) {
			return "(-timestampdiff(SECOND," + left + "," + (single ? "'1970-01-01 00:00:00'" : right) + "))";
		}
		// datediff_big 自 SQL Server 2016 起可用(同 DateDiff),避免与 1970 基准比较时 int 溢出
		if (dialect == DBType.SQLSERVER) {
			return "(-DATEDIFF_BIG(MICROSECOND," + left + "," + (single ? "'1970-01-01 00:00:00'" : right)
					+ ") * 0.000001)";
		}
		if (dialect == DBType.H2) {
			return "(-DATEDIFF(MICROSECOND," + h2Timestamp(left) + ","
					+ h2Timestamp(single ? "'1970-01-01 00:00:00'" : right) + ") * 0.000001)";
		}
		// sqlite:儒略日相减乘 86400 得秒(实参归一见 sqliteJulian);儒略日数值量级大,double 只能分辨到约 40 微秒,
		// 按 sqlite 时间函数自身的毫秒精度取整
		if (dialect == DBType.SQLITE) {
			return "round((" + sqliteJulian(left) + " - " + sqliteJulian(single ? "'1970-01-01 00:00:00'" : right)
					+ ") * 86400.0, 3)";
		}
		// db2:以 DAYS()*86400+MIDNIGHT_SECONDS() 换算秒差(整秒精度),实参被引用两次,位置占位符由 wrapEpoch 守卫;
		// update 2026-12-22 DAYS()/MIDNIGHT_SECONDS()返回INTEGER,乘法前转BIGINT防2038后SQLCODE -803
		if (dialect == DBType.DB2) {
			String ta = db2Timestamp(left);
			String tb = db2Timestamp(single ? "TIMESTAMP('1970-01-01-00.00.00')" : right);
			return "(CAST(DAYS(" + ta + ") - DAYS(" + tb + ") AS BIGINT) * 86400 + (MIDNIGHT_SECONDS(" + ta
					+ ") - MIDNIGHT_SECONDS(" + tb + ")))";
		}
		// hana seconds_between(d1,d2)=d2-d1(同 DateDiff),取负得 d1-d2
		if (dialect == DBType.HANA) {
			return "(-SECONDS_BETWEEN(CAST(" + left + " AS TIMESTAMP),CAST("
					+ (single ? "'1970-01-01 00:00:00'" : right) + " AS TIMESTAMP)))";
		}
		// clickhouse:epoch 秒差(整秒精度,同 DateDiff);两实参同一时区换算,差值不受服务器时区影响
		if (dialect == DBType.CLICKHOUSE) {
			return "(toInt64(toUnixTimestamp(toDateTime(" + left + "))) - toInt64(toUnixTimestamp(toDateTime("
					+ (single ? "'1970-01-01 00:00:00'" : right) + "))))";
		}
		return null;
	}

	// pg 内核各库原生支持 extract(epoch from 时间戳/interval),但两侧都是裸字符串字面量时 unknown 无法定界
	// (pg 报 operator is not unique、opengauss 按数值减法解析报错)。仅对裸字面量补 ::timestamp 定型,
	// 列/表达式/已定型字面量保持原 SQL 不动(date 字面量相减在 pg 是整数天,须先转 timestamp 才能取秒)
	private static String wrapPgEpoch(String expr) {
		String[] range = splitEpochRange(expr, false);
		if (range == null) {
			return null;
		}
		boolean single = range[0] == null;
		String left = single ? range[1] : range[0];
		String right = single ? null : range[1];
		String typedLeft = pgTypedLiteral(left);
		String typedRight = single ? null : pgTypedLiteral(right);
		if (typedLeft.equals(left) && (single || typedRight.equals(right))) {
			// 全是列/表达式/已定型字面量:保留原 SQL(与 pg 原生形态一致)
			return null;
		}
		return "extract(epoch from (" + typedLeft + (single ? "" : " - " + typedRight) + "))";
	}

	private static String pgTypedLiteral(String arg) {
		String tmp = arg.trim();
		if (FunctionUtils.isQuotedLiteral(tmp)) {
			return FunctionUtils.castLiteralTimestamp(tmp);
		}
		if (DATE_LITERAL.matcher(tmp).find()) {
			return "(" + tmp + ")::timestamp";
		}
		return arg;
	}

	// pg 内核各库原生支持 extract(epoch from 时间戳/interval),原样保留
	// update 2026-12-22 补OSCAR(同文件extractNative/typedBase及Week/UnixTimestamp等均按PG系归类)
	private static boolean isPgEpochNative(int dialect) {
		return dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.OPENGAUSS
				|| dialect == DBType.GAUSSDB || dialect == DBType.MOGDB || dialect == DBType.VASTBASE
				|| dialect == DBType.STARDB || dialect == DBType.KINGBASE || dialect == DBType.HIGHGO
				|| dialect == DBType.OSCAR;
	}

	private static final Pattern TYPED_LITERAL = Pattern.compile("(?i)^(timestamp|date)\\s*'");

	private static final Pattern DATE_LITERAL = Pattern.compile("(?i)^date\\s*'");

	// 达梦:统一 CAST AS TIMESTAMP 定型(同 DateDiff 达梦分支;DATE 列/字符串/占位符直接参与减法类型不清)
	private static String dmTimestamp(String arg) {
		String tmp = arg.trim();
		if (FunctionUtils.isTopLevelCastTo(tmp, "TIMESTAMP") || TYPED_LITERAL.matcher(tmp).find()) {
			return tmp;
		}
		return "CAST(" + tmp + " AS TIMESTAMP)";
	}

	// oracle:裸字面量包 to_date(规避 NLS);带小数秒的字面量 to_date 会 ORA-01830,经 to_timestamp('…ff') 定型再转 DATE;
	// 其余 CAST AS DATE(已定型不再包)。注意 timestamp 字面量/列相减是 interval 不能乘,必须转 DATE
	private static String oracleDate(String arg) {
		String tmp = arg.trim();
		if (FunctionUtils.isQuotedLiteral(tmp)) {
			if (tmp.indexOf('.') > 0) {
				return "CAST(to_timestamp(" + tmp + ",'yyyy-MM-dd hh24:mi:ss.ff') AS DATE)";
			}
			return FunctionUtils.oracleDateLiteralExpr(tmp);
		}
		if (FunctionUtils.isTopLevelCastTo(tmp, "DATE") || DATE_LITERAL.matcher(tmp).find()) {
			return tmp;
		}
		return "CAST(" + tmp + " AS DATE)";
	}

	// h2 不接受字符串日期,统一 CAST AS TIMESTAMP 定型
	private static String h2Timestamp(String arg) {
		String tmp = arg.trim();
		if (FunctionUtils.isTopLevelCastTo(tmp, "TIMESTAMP") || TYPED_LITERAL.matcher(tmp).find()) {
			return tmp;
		}
		return "CAST(" + tmp + " AS TIMESTAMP)";
	}

	// db2 字面量/占位符参数无类型信息,CAST AS TIMESTAMP 定型(同 DateDiff);列原样保留
	private static String db2Timestamp(String arg) {
		String tmp = arg.trim();
		if (FunctionUtils.isQuotedLiteral(tmp) || "?".equals(tmp) || tmp.matches(":[A-Za-z_][A-Za-z0-9_]*")
				|| tmp.matches("#\\[[^\\]]+\\]")) {
			return "CAST(" + tmp + " AS TIMESTAMP)";
		}
		return tmp;
	}

	// sqlite 的 EPOCH 实参归一为儒略日:字面量/函数表达式直接取(保留小数秒);占位符按 JDBC setTimestamp
	// 绑定口径(毫秒整数绝对时刻)只引用一次,保证位置占位符不被复制;裸列名分两种存储形态——
	// JDBC 写入的毫秒 INTEGER 按绝对时刻经 'localtime' 还原本地墙钟,TEXT 按本地墙钟文本直接解析。
	// 不能沿用 FunctionUtils.sqliteDateTextExpr:它归一出的 datetime(x) 会截掉小数秒
	private static String sqliteJulian(String arg) {
		String tmp = arg.trim();
		if (FunctionUtils.isQuotedLiteral(tmp) || tmp.indexOf('(') >= 0) {
			return "strftime('%J'," + tmp + ")";
		}
		if ("?".equals(tmp) || isNamedParameter(tmp)) {
			return "strftime('%J'," + tmp + "/1000.0,'unixepoch','localtime')";
		}
		return "case when typeof(" + tmp + ") in ('integer','real') then strftime('%J'," + tmp
				+ "/1000.0,'unixepoch','localtime') else strftime('%J'," + tmp + ") end";
	}

	// 返回引号字符的结束位置(含 '' 连写转义)
	private static int skipQuoted(String sql, int start, char quote, boolean backslashEscape) {
		for (int i = start + 1; i < sql.length(); i++) {
			char c = sql.charAt(i);
			if (backslashEscape && c == '\\') {
				i++;
			} else if (c == quote) {
				if (i + 1 < sql.length() && sql.charAt(i + 1) == quote) {
					i++;
				} else {
					return i;
				}
			}
		}
		return sql.length();
	}

	private static int countPositionalArgs(int dialect, String expression) {
		if (expression == null || expression.indexOf('?') < 0) {
			return 0;
		}
		boolean backslashEscape = SqlConfigParseUtils.isBackslashEscapeDialect(dialect);
		String masked = SqlConfigParseUtils.maskLiterals(
				SqlUtil.maskSqlComments(expression, backslashEscape, dialect), backslashEscape);
		return StringUtil.matchCnt(SqlConfigParseUtils.clearDblQuestMark(masked), "\\?");
	}

	private static boolean isTimestampCast(String base) {
		Matcher start = TIMESTAMP_CAST_START.matcher(base);
		return start.find() && TIMESTAMP_CAST_END.matcher(base).find()
				&& StringUtil.getSymMarkIndexSkipQuoted("(", ")", base, start.end() - 1) == base.length() - 1;
	}

	private static boolean isSupported(String part) {
		return "YEAR".equals(part) || "MONTH".equals(part) || "DAY".equals(part) || "QUARTER".equals(part)
				|| "HOUR".equals(part) || "MINUTE".equals(part) || "SECOND".equals(part);
	}

	// 原生EXTRACT族的基参定型:pg系字面量包::timestamp(og7等严格类型);hana包to_date;
	// mysql系/ch/h2对裸字面量原生可解析,原样返回
	private static String typedBase(int dialect, String base) {
		if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.GAUSSDB
				|| dialect == DBType.OPENGAUSS || dialect == DBType.MOGDB || dialect == DBType.VASTBASE
				|| dialect == DBType.OSCAR || dialect == DBType.STARDB || dialect == DBType.KINGBASE
				|| dialect == DBType.HIGHGO) {
			return FunctionUtils.castLiteralTimestamp(base);
		}
		if (dialect == DBType.HANA) {
			return FunctionUtils.oracleDateLiteralExpr(base);
		}
		return base;
	}

	private static String fmtOf(String part) {
		switch (part) {
		case "YEAR":
			return "%Y";
		case "MONTH":
			return "%m";
		case "HOUR":
			return "%H";
		case "MINUTE":
			return "%M";
		case "SECOND":
			return "%S";
		default:
			return "%d";
		}
	}
}
