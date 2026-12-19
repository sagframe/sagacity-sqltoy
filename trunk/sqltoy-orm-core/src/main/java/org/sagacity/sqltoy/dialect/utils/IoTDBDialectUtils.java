package org.sagacity.sqltoy.dialect.utils;

import org.sagacity.sqltoy.plugins.function.FunctionUtils;

/**
 * Apache IoTDB 2.0 表模型方言统一工具类。
 *
 * <p>
 * 集中存放 IoTDB 专属的 SQL 表达式构件(函数适配返回片段、时间区间锚点、格式化 token
 * 映射等),避免把 IoTDB 专属知识散落到通用 Dialect/FunctionUtils 中。仅覆盖经
 * IoTDB 2.0.12 真实库验证过的表模型写法。
 * </p>
 */
public class IoTDBDialectUtils {

	/** date_bin 以本地零点切日/月/年等区间的锚点 */
	private static final String EPOCH_ORIGIN = "1970-01-01T00:00:00.000";

	/** ISO 周一锚点:1969-12-29 是周一,用于 week 截断与其他方言对齐 */
	private static final String MONDAY_ORIGIN = "1969-12-29T00:00:00.000";

	private IoTDBDialectUtils() {
	}

	/**
	 * IoTDB 无 LEFT/RIGHT 函数(left/right 为关键字),以 SUBSTRING(1-based) 等价实现。
	 *
	 * @return SQL 表达式;right 且 source/count 含位置占位符(会被复制)时返回 null
	 */
	public static String leftRight(boolean isLeft, String source, String countArg, boolean hasPositionalArg) {
		String count = countArg.trim();
		if (count.matches("-?\\d+(\\.\\d+)?") && Double.parseDouble(count) <= 0) {
			return "substring(" + source + ",1,0)";
		}
		if (isLeft) {
			return "substring(" + source + ",1," + count + ")";
		}
		if (hasPositionalArg) {
			return null;
		}
		String rightCount = count.matches("\\d+(\\.\\d+)?") ? count : "(" + count + ")";
		return "substring(" + source + ",length(" + source + ")-" + rightCount + "+1," + rightCount + ")";
	}

	/**
	 * 单参 to_number → DOUBLE(IoTDB 无 DECIMAL 精度类型)。
	 */
	public static String toNumber(String value) {
		return "CAST(" + value + " AS DOUBLE)";
	}

	/**
	 * UnixTimestamp: 时间戳内部为 epoch 毫秒,转 INT64 后 /1000 得秒;无参取 now()。
	 */
	public static String unixTimestamp(String timestampExpr) {
		if (timestampExpr == null || timestampExpr.trim().isEmpty()) {
			return "CAST(NOW() AS INT64)/1000";
		}
		return "CAST(" + asTimestamp(timestampExpr) + " AS INT64)/1000";
	}

	/**
	 * FromUnixTime: epoch 秒先升 DOUBLE 乘 1000(直接 int64 相乘会溢出)再 CAST TIMESTAMP。
	 */
	public static String fromUnixTime(String epochSeconds) {
		return "CAST(CAST(" + epochSeconds + " AS DOUBLE)*1000 AS TIMESTAMP)";
	}

	/**
	 * DateTrunc: 将 date_trunc/trunc 的年月日周截断映射为 date_bin + 本地零点/周一锚点。
	 */
	public static String dateTrunc(String base, String unit) {
		String interval;
		switch (unit) {
		case "YEAR":
			interval = "1y";
			break;
		case "QUARTER":
			interval = "3mo";
			break;
		case "MONTH":
			interval = "1mo";
			break;
		case "WEEK":
			interval = "1week";
			break;
		default:
			interval = "1d";
			break;
		}
		String origin = "WEEK".equals(unit) ? MONDAY_ORIGIN : EPOCH_ORIGIN;
		return "date_bin(" + interval + "," + asTimestamp(base) + "," + origin + ")";
	}

	/**
	 * CurrentDate: 用 date_bin 取本地今天零点并转 DATE;IoTDB 不接受 CURRENT_DATE 关键字。
	 */
	public static String currentDate() {
		return "CAST(date_bin(1d,CAST(now() AS TIMESTAMP)," + EPOCH_ORIGIN + ") AS DATE)";
	}

	/**
	 * weekday/dayofweek: IoTDB EXTRACT(DOW) 为 ISO 周一=1..周日=7。
	 *
	 * @return weekday 或 dayofweek 表达式;week() 等未支持函数返回 null
	 */
	public static String weekPart(String functionName, String timestampExpr) {
		if ("weekday".equals(functionName)) {
			return "EXTRACT(DOW FROM " + asTimestamp(timestampExpr) + ") - 1";
		}
		if ("dayofweek".equals(functionName)) {
			return "(EXTRACT(DOW FROM " + asTimestamp(timestampExpr) + ") % 7) + 1";
		}
		return null;
	}

	/**
	 * DateFormat/ToChar 的 IoTDB FORMAT 改写:将已归一(或可归一)的 MySQL % 格式模型转成
	 * Java Formatter 的 %1$tX token,返回 FORMAT(pattern, valueExpr) SQL 表达式。
	 *
	 * @return SQL 表达式;非字面量格式、双引号字面量片段或不支持的 token 返回 null
	 */
	public static String formatDate(String valueExpr, String formatArg) {
		String normalized = FunctionUtils.toMySqlFormat(formatArg);
		if (!FunctionUtils.isQuotedLiteral(normalized)) {
			return null;
		}
		String tmp = normalized.trim();
		String content = tmp.substring(1, tmp.length() - 1);
		// Oracle 双引号字面量片段在 Java Formatter 中没有同义写法,保守不转换。
		if (content.indexOf('"') >= 0) {
			return null;
		}
		StringBuilder out = new StringBuilder(content.length() + 24);
		for (int i = 0; i < content.length(); i++) {
			char c = content.charAt(i);
			if (c != '%') {
				out.append(c);
				continue;
			}
			if (++i >= content.length()) {
				return null;
			}
			char token = content.charAt(i);
			if (token == '%') {
				out.append("%%");
				continue;
			}
			String mapped;
			switch (token) {
			case 'Y':
				mapped = "%1$tY";
				break;
			case 'y':
				mapped = "%1$ty";
				break;
			case 'm':
				mapped = "%1$tm";
				break;
			case 'd':
				mapped = "%1$td";
				break;
			case 'e':
				mapped = "%1$te";
				break;
			case 'H':
				mapped = "%1$tH";
				break;
			case 'h':
			case 'I':
				mapped = "%1$tI";
				break;
			case 'i':
				mapped = "%1$tM";
				break;
			case 's':
			case 'S':
				mapped = "%1$tS";
				break;
			case 'T':
				mapped = "%1$tT";
				break;
			case 'F':
				mapped = "%1$tF";
				break;
			case 'R':
				mapped = "%1$tH:%1$tM";
				break;
			case 'r':
				mapped = "%1$tr";
				break;
			case 'p':
				mapped = "%1$tp";
				break;
			case 'a':
				mapped = "%1$ta";
				break;
			case 'W':
				mapped = "%1$tA";
				break;
			case 'b':
				mapped = "%1$tb";
				break;
			case 'M':
				mapped = "%1$tB";
				break;
			case 'j':
				mapped = "%1$tj";
				break;
			case 'z':
				mapped = "%1$tz";
				break;
			case 'Z':
				mapped = "%1$tZ";
				break;
			default:
				return null;
			}
			out.append(mapped);
		}
		// 入参须先 CAST AS TIMESTAMP:IoTDB 对未定型的绑定参数与 now() 按 UTC 渲染(差会话时区),
		// 字符串参数还会报 701 Invalid format string(Y != Binary);列本身已定型,CAST 无副作用。
		// 与同文件 lastDay/dateTrunc/dateDiff/unixTimestamp 的 asTimestamp 口径一致。
		return "format('" + out + "'," + asTimestamp(valueExpr) + ")";
	}

	/**
	 * ConcatWs 分隔符为列/命名参数时的 NULL 守卫:IoTDB CASE 不允许无类型 NULL 与 STRING 混用。
	 */
	public static String nullSeparatorGuard(String separator, String value) {
		return "(case when " + separator + " is null then CAST(NULL AS STRING) else " + value + " end)";
	}

	/**
	 * ToDate 单参:标准日期文本/列由 IoTDB 自身 CAST TIMESTAMP 解析;带格式模型的形态由调用方 IGNORE。
	 */
	public static String toDate(String valueExpr) {
		return asTimestamp(valueExpr);
	}

	/**
	 * DateDiff: 返回 first-second 的整数差;只生成 IoTDB 有原语可表达的单位,
	 * 其余返回 null(调用方 IGNORE)。
	 * DAY/WEEK 基于本地日历日零点(经 ROUND 消除夏令时 23h/25h 偏移);HOUR/MINUTE/SECOND
	 * 基于 epoch 毫秒向零整数除;YEAR/MONTH 基于 EXTRACT 年月分量差(与 Sqltoy 统一契约一致)。
	 */
	public static String dateDiff(String unit, String first, String second) {
		switch (unit) {
		case "DAY":
			return calendarDayDiff(first, second);
		case "WEEK":
			return "CAST((" + calendarDayDiff(first, second) + ")/7 AS INT32)";
		case "HOUR":
			return "((" + epochMillis(first) + "-" + epochMillis(second) + ")/3600000)";
		case "MINUTE":
			return "((" + epochMillis(first) + "-" + epochMillis(second) + ")/60000)";
		case "SECOND":
			return "((" + epochMillis(first) + "-" + epochMillis(second) + ")/1000)";
		case "YEAR":
			return "(EXTRACT(YEAR FROM " + asTimestamp(first) + ")-EXTRACT(YEAR FROM " + asTimestamp(second) + "))";
		case "MONTH":
			return "((EXTRACT(YEAR FROM " + asTimestamp(first) + ")-EXTRACT(YEAR FROM " + asTimestamp(second)
					+ "))*12+EXTRACT(MONTH FROM " + asTimestamp(first) + ")-EXTRACT(MONTH FROM " + asTimestamp(second)
					+ "))";
		default:
			return null;
		}
	}

	/**
	 * 自然日差不能直接用 date_bin(1d) 的固定 24h 桶:夏令时切换日两个本地零点相差 23h/25h,
	 * date_bin 的桶还可能整段偏移 1h。CAST(ts AS DATE) 取会话时区的本地日历日后,先回到该日
	 * 本地零点(CAST(date AS TIMESTAMP));两个本地零点之差在典型时区只会是整数天 ±1h,故用
	 * double 除法后 ROUND 取最近整数天,既跨夏令时也不会丢天/多天。
	 */
	private static String calendarDayDiff(String first, String second) {
		return "CAST(ROUND((" + localDateStartMillis(first) + "-" + localDateStartMillis(second)
				+ ")/86400000.0) AS INT32)";
	}

	private static String localDateStartMillis(String valueExpr) {
		return "CAST(CAST(CAST(" + asTimestamp(valueExpr) + " AS DATE) AS TIMESTAMP) AS INT64)";
	}

	private static String epochMillis(String valueExpr) {
		return "CAST(" + asTimestamp(valueExpr) + " AS INT64)";
	}

	/**
	 * DateAdd: 仅固定时长单位(日/周/时/分/秒)转 epoch 毫秒加减;日历月/年返回 null(调用方 IGNORE)。
	 *
	 * @param signedAmount 已含正负号的数值/表达式文本
	 */
	public static String dateAdd(String base, String unit, String signedAmount) {
		long factor;
		switch (unit) {
		case "DAY":
			factor = 86400000L;
			break;
		case "WEEK":
			factor = 604800000L;
			break;
		case "HOUR":
			factor = 3600000L;
			break;
		case "MINUTE":
			factor = 60000L;
			break;
		case "SECOND":
			factor = 1000L;
			break;
		default:
			return null;
		}
		return "CAST(CAST(" + asTimestamp(base) + " AS INT64)+(" + signedAmount + ")*" + factor
				+ " AS TIMESTAMP)";
	}

	/**
	 * Truncate 数值截断:仅接收非负整数位数的字面量(可带单引号),用
	 * SIGN(x)*FLOOR(ABS(x)*10^d)/10^d 对正负数都向零截断。
	 * 动态位数、负位数或高精度会放大浮点误差的位数返回 null(调用方 IGNORE)。
	 */
	public static String numericTruncate(String value, String scaleArg) {
		String scale = scaleArg.trim();
		if (scale.length() > 2 && scale.charAt(0) == '\'' && scale.charAt(scale.length() - 1) == '\'') {
			scale = scale.substring(1, scale.length() - 1).trim();
		}
		if (!scale.matches("\\d{1,9}")) {
			return null;
		}
		int digits = Integer.parseInt(scale);
		if (digits > 9) {
			return null;
		}
		// 生成 10^digits 的浮点字面量,避免整数除法/大 double 指数造成的精度或语法差异。
		StringBuilder factor = new StringBuilder("1");
		for (int i = 0; i < digits; i++) {
			factor.append("0");
		}
		factor.append(".0");
		return "SIGN(" + value + ")*FLOOR(ABS(" + value + ")*" + factor + ")/" + factor;
	}

	/**
	 * LastDay: 夏令时下 date_bin(1mo) 的月桶本身可能偏移(实测 Europe/Berlin 十月回退到九月、
	 * Australia/Sydney 差一小时),不能再按月桶推算。改由 FORMAT 取会话时区的年/月文本,
	 * 用月份天数/闰年 CASE 拼出 YYYY-MM-最后一日,再 DATE→TIMESTAMP 得到本地零点。
	 */
	public static String lastDay(String valueExpr) {
		String timestamp = asTimestamp(valueExpr);
		String month = "EXTRACT(MONTH FROM " + timestamp + ")";
		String year = "EXTRACT(YEAR FROM " + timestamp + ")";
		String monthStartPrefix = "substring(format('%1$tY-%1$tm-01'," + timestamp + "),1,8)";
		String lastDayText = "case when " + month + " in (4,6,9,11) then '30' when " + month
				+ "=2 then case when (" + year + " % 4=0 and " + year + " % 100<>0) or " + year
				+ " % 400=0 then '29' else '28' end else '31' end";
		return "CAST(CAST(" + monthStartPrefix + "||(" + lastDayText + ") AS DATE) AS TIMESTAMP)";
	}

	/**
	 * 将入参归一为 TIMESTAMP;已经是顶层 CAST(... AS TIMESTAMP) 的显式定型/上一转换器产物不再重复套 CAST。
	 */
	private static String asTimestamp(String valueExpr) {
		String trimmed = valueExpr.trim();
		return FunctionUtils.isTopLevelCastTo(trimmed, "TIMESTAMP") ? trimmed
				: "CAST(" + trimmed + " AS TIMESTAMP)";
	}
}
