package org.sagacity.sqltoy.plugins.function.impl;

import java.util.Locale;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.dialect.utils.IoTDBDialectUtils;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;

/**
 * @project sagacity-sqltoy
 * @description 日期截断族的跨库适配(A方案2026-10-11):源形态覆盖oracle的trunc(x[,unit])
 *              (单位码DD/MM/Q/YYYY/IW)、pg的date_trunc('unit',x)与db2的trunc_timestamp,
 *              三种惯用写法统一进入转换。单位支持DAY/WEEK/MONTH/QUARTER/YEAR
 *              (周统一ISO周一锚定,注释声明);时分秒截断不支持响亮保留。
 *              安全边界:1参trunc(x)全库透传——oracle的数值截断trunc(123.45,2)单位词
 *              映射不上日期单位自然响亮,防误伤;数值2参同理。
 *              原生透传(真库探针2026-10-11):trunc系=oracle/oracle11/dm/db2/og系/
 *              kingbase/vastbase;date_trunc=pg/pg14/ch(单位前置)/h2/doris(双参数序实测
 *              均可)/db2;trunc_timestamp=db2。starrocks/tidb/mysql系无原生,mysql组合形态;
 *              sqlserver用DATEFROMPARTS族;hana用TO_DATE+TO_CHAR组合;sqlite用修饰符链
 *              (季截断的月份回退须printf形态,||拼接实测得null)。
 * @author zhongxuchen
 * @version v1.0,Date:2026-10-11
 */
public class DateTrunc extends IFunction {
	private static Pattern regex = Pattern.compile("(?i)\\W(trunc|date_trunc|trunc_timestamp)\\(");
	private static final Pattern ISO_DATE_LITERAL = Pattern.compile("'\\d{4}-\\d{2}-\\d{2}'");
	private static final Pattern DATE_LITERAL = Pattern.compile("(?i)^date\\s*'");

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
		String converted = convertTrunc(dialect, functionName, hasArgs, args);
		if (converted != null && args != null) {
			int sourceCount = 0;
			for (String arg : args) {
				sourceCount += countPositionalArgs(dialect, arg);
			}
			// update 2026-12-24 复制位置占位符会改变JDBC绑定(如week/quarter分支多次引用base),
			// 无法保持参数个数时保留源函数(与DateDiff/Extract同口径)
			if (sourceCount > 0 && sourceCount != countPositionalArgs(dialect, converted)) {
				return super.IGNORE;
			}
		}
		return converted;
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

	private String convertTrunc(int dialect, String functionName, boolean hasArgs, String... args) {
		String funLow = functionName.toLowerCase(Locale.ROOT);
		// 仅适配两参形式，保留单参截断及 PostgreSQL 三参 date_trunc 的显式时区。
		if (args == null || args.length != 2) {
			return super.IGNORE;
		}
		String base;
		String unitWord;
		if ("date_trunc".equals(funLow)) {
			// pg序:('unit', x)
			base = args[1].trim();
			unitWord = args[0].trim().replace("'", "");
		} else {
			// oracle/db2序:(x, unit)
			base = args[0].trim();
			unitWord = args[1].trim().replace("'", "");
		}
		String unit = normalizeUnit(unitWord);
		String timeUnit = unitWord.toLowerCase(Locale.ROOT);
		if ("date_trunc".equals(funLow) && ("hour".equals(timeUnit) || "minute".equals(timeUnit)
				|| "second".equals(timeUnit)) && (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14
						|| dialect == DBType.KINGBASE || dialect == DBType.OPENGAUSS || dialect == DBType.DB2
						|| dialect == DBType.H2)) {
			String typedBase = (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14)
					? FunctionUtils.castLiteralTimestamp(base)
					: FunctionUtils.castTimestampArg(base);
			return typedBase.equals(base) ? super.IGNORE
					: "date_trunc('" + timeUnit + "'," + typedBase + ")";
		}
		if (unit == null) {
			// update 2026-11-10 数值截断trunc(123.45,2):转发数值映射(Oracle/PG系用户写法在
			// MySQL系/doris等得到truncate等价形态,真库实测doris无trunc透传报can not found function);
			// 罕见日期单位仍null响亮
			// update 2026-11-10 转发须先甄别"看起来像数值位数"的入参,否则两类日期写法会被静默误转:
			// ①date_trunc('hour',ts)的第一参恒为单位,第二参是日期表达式,转发会产出truncate(ts,ts);
			// ②Oracle的TRUNC(ts,'HH')(时间截断)单位表未收录,转发会产出truncate(ts,'HH')(MySQL把'HH'
			// 当0位小数,静默截掉时分秒)。故date_trunc源不转发,trunc/truncate源仅当第二参是日期单位才不转发;
			// 双引号按目标方言分流(MySQL系=字符串,非数值即日期单位;其余=标识符放行),单引号数值('2')放行
			if (!"date_trunc".equals(funLow) && !Truncate.isDateUnitArg(dialect, args[1].trim())) {
				String numeric = Truncate.numericTrunc(dialect, funLow, base, args[1].trim());
				return (numeric == null) ? super.IGNORE : numeric;
			}
			return super.IGNORE;
		}
		if (dialect == DBType.IOTDB) {
			// update 2026-12-18 IoTDB date_bin 需显式时间戳入参和本地零点 origin;week 以
			// 1969-12-29(周一)为锚点,与其他方言 ISO 周一语义对齐;quarter 用 3mo。
			return IoTDBDialectUtils.dateTrunc(base, unit);
		}
		// PG 的 date_trunc 也接受 interval，只有日期字面量能在解析时直接定型。
		String originalBase = base;
		if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14) {
			base = "date_trunc".equals(funLow) ? FunctionUtils.castLiteralTimestamp(base)
					: FunctionUtils.castTimestampArg(base);
		} else if (dialect == DBType.DB2 || dialect == DBType.H2 || dialect == DBType.KINGBASE
				|| dialect == DBType.OPENGAUSS || dialect == DBType.GAUSSDB || dialect == DBType.MOGDB
				|| dialect == DBType.VASTBASE || dialect == DBType.STARDB || dialect == DBType.OSCAR
				|| dialect == DBType.HIGHGO) {
			// TRUNC(?, 'MM') 可能被解析成数值截断或 interval 重载(vastbase 系真库实测:
			// 未定型时 TRUNC('2024-02-10','MM') / TRUNC(?, 'MM') 绑定 String 参数报 interval 语法错;
			// HighGo 上 date_trunc 字面量同样存在重载歧义)。og 系会归一为 TRUNC(x,'code'),
			// 运行期 resolvePgDateArguments 只识别 date_trunc(...), 故须在转换期显式定型,
			// 与 openGauss/Kingbase 同口径。
			base = FunctionUtils.castTimestampArg(base);
		} else if ((dialect == DBType.ORACLE || dialect == DBType.ORACLE11) && "trunc".equals(funLow)
				&& ISO_DATE_LITERAL.matcher(base).matches()) {
			base = "date " + base;
		}
		// ---- 原生透传族 ----
		// oracle兼容格式模型;无date_trunc函数由下方转换族承担)
		boolean truncNative = dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.DM
				|| dialect == DBType.OCEANBASE || dialect == DBType.DB2 || dialect == DBType.OPENGAUSS
				|| dialect == DBType.GAUSSDB || dialect == DBType.MOGDB || dialect == DBType.OSCAR
				|| dialect == DBType.STARDB || dialect == DBType.VASTBASE || dialect == DBType.KINGBASE;
		// trunc(x,'code')原生:oracle/oracle11/dm/db2/og系/kingbase/vastbase(真库探针);
		// 例外:WEEK单位在og内核族(og5实测不认IW码,与og7同方言名无法按方言区分)统一
		// 走下方date_trunc('week')转换,该形态og5/og7/kb/vb真库均验证
		boolean ogCore = dialect == DBType.OPENGAUSS || dialect == DBType.GAUSSDB || dialect == DBType.MOGDB
				|| dialect == DBType.OSCAR || dialect == DBType.STARDB || dialect == DBType.VASTBASE
				|| dialect == DBType.KINGBASE;
		if (("trunc".equals(funLow) && truncNative && !("WEEK".equals(unit) && ogCore))
				|| ("trunc_timestamp".equals(funLow) && dialect == DBType.DB2)) {
			return base.equals(originalBase) ? super.IGNORE : wrapArgs(functionName, base, args[1]);
		}
		// h2的date_trunc('week')锚定随JDK翻转(JDK17实测周日锚定2026-03-15;JDK21+实测周一锚定2026-03-10),
		// WEEK单位不走透传,转组合形态;其余单位h2原生透传
		if ("date_trunc".equals(funLow) && !"WEEK".equals(unit)
				&& (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.CLICKHOUSE
						|| dialect == DBType.HIGHGO || dialect == DBType.H2 || dialect == DBType.DORIS
						|| dialect == DBType.DB2)) {
			return base.equals(originalBase) ? super.IGNORE : wrapArgs(functionName, args[0], base);
		}
		if (dialect == DBType.H2 && "WEEK".equals(unit)) {
			// update 2026-12-05 h2周一起点:原用DAYOFWEEK(1=周日..7=周六)偏移,但h2的DAYOFWEEK语义
			// 随JDK翻转(JDK17为ODBC/JDK21+为ISO,2.3.232实测同jar两结果),改iso_day_of_week恒定组合
			// (ISO周一=1..周日=7,回退天数=(iso+6)%7,任何JDK下都锚定周一)
			// update 2026-12-24 组合形态两次引用base,base含位置?时改用单行values标量子查询单绑定
			// (同SubStr口径),保持?个数不变,避免外层守卫因?复制IGNORE后退回原生date_trunc('week')
			// 的JDK相关周锚点(IncludeCountSourceRegressionTest回归);列/字面量base保持内联形态不变
			if (hasPositionalArg(dialect, base)) {
				return selectFromArgumentValues("DATEADD('DAY',-((ISO_DAY_OF_WEEK(s)+6)%7), date_trunc('day',s))",
						new String[] { base }, "s");
			}
			return "DATEADD('DAY',-((ISO_DAY_OF_WEEK(" + base + ")+6)%7), date_trunc('day'," + base + "))";
		}
		// ---- 转换族 ----
		if (truncNative) {
			// og内核族的WEEK:og5不认IW码,统一pg内核形态date_trunc('week')(og5/og7/kb/vb验证)
			if ("WEEK".equals(unit) && ogCore) {
				return "date_trunc('week'," + FunctionUtils.castLiteralTimestamp(base) + ")";
			}
			// date_trunc/trunc_timestamp源转oracle码形态TRUNC(x,'code')
			String baseExpr = FunctionUtils.oracleDateLiteralExpr(base);
			return "TRUNC(" + baseExpr + ",'" + oracleCode(unit) + "')";
		}
		if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.CLICKHOUSE
				|| dialect == DBType.HIGHGO || dialect == DBType.H2 || dialect == DBType.DORIS) {
			// trunc源转date_trunc('unit',x)(字面量经::timestamp定型)
			return "date_trunc('" + unit.toLowerCase(Locale.ROOT) + "'," + FunctionUtils.castLiteralTimestamp(base)
					+ ")";
		}
		// update 2026-12-22 mysql/mysql57季/周截断改跨兼容形态:KingbaseES V9 mysql兼容模式不接受
		// INTERVAL 后接表达式((MONTH(x)-1)%3 / WEEKDAY(x))及WEEKDAY作interval值(真库报语法错);
		// 季改 EXTRACT+CONCAT+LPAD+CAST AS DATE,周改 FROM_DAYS(TO_DAYS(...)-WEEKDAY(...)),
		// 两者在MySQL与Kingbase mysql模式均实测可执行;tidb/starrocks保持既有组合形态不波及
		if (dialect == DBType.MYSQL || dialect == DBType.MYSQL57) {
			// update 2026-12-24 KingbaseES V9 mysql模式原生支持trunc(date,'Q'/'IW');
			// QUARTER/WEEK组合形态会重复引用base,若base含位置?会复制绑定参数,改为原生trunc单次引用
			if ((unit.equals("QUARTER") || unit.equals("WEEK")) && hasPositionalArg(dialect, base)
					&& isKingbaseMysql(dialect)) {
				return "trunc(" + castDateIfNeeded(base) + ",'" + oracleCode(unit) + "')";
			}
			switch (unit) {
			case "DAY":
				return castDateIfNeeded(base);
			case "MONTH":
				return "DATE_FORMAT(" + base + ",'%Y-%m-01')";
			case "QUARTER":
				return "CAST(CONCAT(EXTRACT(YEAR FROM " + base + "),'-',LPAD(FLOOR((EXTRACT(MONTH FROM " + base
						+ ")-1)/3)*3+1,2,'0'),'-01') AS DATE)";
			case "YEAR":
				return "DATE_FORMAT(" + base + ",'%Y-01-01')";
			default:
				// update 2026-12-24 MySQL系DATE(base)在KingbaseES V9 MySQL兼容模式报语法错,
				// 改用两端均支持的标准CAST(已CAST AS DATE/DATE字面量不重复包装)
				String dateExpr = castDateIfNeeded(base);
				return "FROM_DAYS(TO_DAYS(" + dateExpr + ") - WEEKDAY(" + dateExpr + "))";
			}
		}
		// mysql语法族(含tidb/starrocks):组合形态
		// update 2026-11-12 OB移出:框架约定dialect=oceanbase即Oracle模式租户,归truncNative族
		if (dialect == DBType.TIDB || dialect == DBType.STARROCKS) {
			switch (unit) {
			case "DAY":
				return "DATE(" + base + ")";
			case "MONTH":
				return "DATE_FORMAT(" + base + ",'%Y-%m-01')";
			case "QUARTER":
				return "DATE_FORMAT(DATE_SUB(" + base + ", INTERVAL (MONTH(" + base + ")-1)%3 MONTH),'%Y-%m-01')";
			case "YEAR":
				return "DATE_FORMAT(" + base + ",'%Y-01-01')";
			default:
				return "DATE_SUB(DATE(" + base + "), INTERVAL WEEKDAY(" + base + ") DAY)";
			}
		}
		if (dialect == DBType.SQLSERVER) {
			switch (unit) {
			case "DAY":
				return "CONVERT(date, " + base + ")";
			case "MONTH":
				return "DATEFROMPARTS(YEAR(" + base + "),MONTH(" + base + "),1)";
			case "QUARTER":
				return "DATEFROMPARTS(YEAR(" + base + "),(MONTH(" + base + ")-1)/3*3+1,1)";
			case "YEAR":
				return "DATEFROMPARTS(YEAR(" + base + "),1,1)";
			default:
				// ISO周一锚定:1900-01-01为周一,按天数差%7回退;不要用DATEDIFF(week),
				// 它受SET DATEFIRST影响(默认周日),会静默错一天
				return "DATEADD(day,-((DATEDIFF(day,0," + base + ")%7+7)%7),CONVERT(date," + base + "))";
			}
		}
		if (dialect == DBType.HANA) {
			switch (unit) {
			case "DAY":
				return "TO_DATE(TO_CHAR(" + base + ",'YYYY-MM-DD'))";
			case "MONTH":
				return "TO_DATE(TO_CHAR(" + base + ",'YYYY-MM'),'YYYY-MM')";
			case "QUARTER":
				// hana无%取模运算符(真库实测语法错),用MOD函数
				return "TO_DATE(TO_CHAR(ADD_MONTHS(" + base + ",-MOD(MONTH(" + base + ")-1,3)),'YYYY-MM'),'YYYY-MM')";
			case "YEAR":
				return "TO_DATE(TO_CHAR(" + base + ",'YYYY'),'YYYY')";
			default:
				return "ADD_DAYS(TO_DATE(TO_CHAR(" + base + ",'YYYY-MM-DD')),-WEEKDAY(" + base + "))";
			}
		}
		if (dialect == DBType.SQLITE) {
			String m = FunctionUtils.sqliteDateTextExpr(base);
			switch (unit) {
			case "DAY":
				return "date(" + m + ")";
			case "MONTH":
				return "date(" + m + ",'start of month')";
			case "QUARTER":
				// 月份回退须printf形态(||拼接实测null)
				return "date(" + m + ",'start of month',printf('-%d months'," + "(cast(strftime('%m'," + m
						+ ") as integer)-1)%3))";
			case "YEAR":
				return "date(" + m + ",'start of year')";
			default:
				return "date(" + m + ",'-'||((cast(strftime('%w'," + m + ") as integer)+6)%7)||' days')";
			}
		}
		return super.IGNORE;
	}

	/**
	 * MySQL系日期截断入参归一为DATE:CAST(x AS DATE)在MySQL与KingbaseES MySQL兼容模式均可执行
	 * (Kingbase不接受DATE(x)写法);已是CAST(... AS DATE)/DATE字面量(含外层括号包裹)时返回原表达式不重复包装,
	 * 源写法DATE(x)归一为CAST(x AS DATE),内层已定型时同样不重复CAST
	 */
	private static String castDateIfNeeded(String base) {
		String expr = base.trim();
		String pivot = expr;
		// 剥掉整体包裹的括号用于已定型识别(命中时仍返回原表达式,保留原括号语义)
		while (pivot.startsWith("(")) {
			int close = StringUtil.getSymMarkIndex("(", ")", pivot, 0);
			if (close != pivot.length() - 1) {
				break;
			}
			pivot = pivot.substring(1, close).trim();
		}
		if (FunctionUtils.isTopLevelCastTo(pivot, "DATE") || DATE_LITERAL.matcher(pivot).find()) {
			return expr;
		}
		if (pivot.length() > 5 && pivot.regionMatches(true, 0, "date(", 0, 5)
				&& StringUtil.getSymMarkIndex("(", ")", pivot, 4) == pivot.length() - 1) {
			return castDateIfNeeded(pivot.substring(5, pivot.length() - 1).trim());
		}
		return "CAST(" + expr + " AS DATE)";
	}

	// 单位归一:oracle码与pg名双形态
	private static String normalizeUnit(String w) {
		String u = w.trim().toUpperCase(Locale.ROOT);
		switch (u) {
		case "DD":
		case "DAY":
			return "DAY";
		case "MM":
		case "MONTH":
			return "MONTH";
		case "Q":
		case "QUARTER":
			return "QUARTER";
		case "YY":
		case "YYYY":
		case "Y":
		case "YEAR":
		case "SYYYY":
		case "IYYY":
			return "YEAR";
		case "IW":
		case "WEEK":
			return "WEEK";
		default:
			return null;
		}
	}

	private static String oracleCode(String unit) {
		switch (unit) {
		case "MONTH":
			return "MM";
		case "QUARTER":
			return "Q";
		case "YEAR":
			return "YYYY";
		case "WEEK":
			return "IW";
		default:
			return "DD";
		}
	}
}
