package org.sagacity.sqltoy.plugins.function.impl;

import java.util.Locale;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.dialect.utils.IoTDBDialectUtils;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @project sagacity-sqltoy
 * @description 日期区间加减函数族的跨库适配(2026-10-11补齐AddMonths审计时的边界项):
 *              源拼写覆盖mysql的date_add(x, INTERVAL n unit)/date_sub/adddate(x,n天 或 INTERVAL n unit)/
 *              subdate与sqlserver的dateadd(unit,n,x)——参数内嵌单位关键字,按尾token解析。
 *              单位支持DAY/MONTH/YEAR/HOUR/MINUTE/SECOND/WEEK(含复数/大小写归一),
 *              QUARTER/MICROSECOND等罕见单位响亮保留。 边界:pg/oracle的表达式形态 x + INTERVAL 'n
 *              month' 非函数调用,正则框架 无法捕获(不改写,目标库原生可用);sqlite的月份修饰符不钳制月末
 *              (date('2026-01-31','+1 months')=2026-03-03,与oracle系02-28偏离),
 *              全单位响亮放弃;月末钳制语义:mysql系/oracle系/pg系/db2/hana/ch均钳制。
 * @author zhongxuchen
 * @version v1.0,Date:2026-10-11
 */
public class DateAdd extends IFunction {
	private static Pattern regex = Pattern.compile("(?i)\\W(date_add|date_sub|dateadd|adddate|subdate)\\(");
	/** 非负纯数字(整数或小数,不含正负号/表达式):各库可裸输出,无需括号 */
	private static final Pattern PLAIN_NUMBER = Pattern.compile("\\d+(\\.\\d+)?");
	/** mysql的 INTERVAL n unit 参数前缀(单位词另取尾部token) */
	private static final Pattern INTERVAL_PREFIX = Pattern.compile("(?i)^interval\\s+.+");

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
		if (args == null || args.length < 2) {
			return super.IGNORE;
		}
		String funLow = functionName.toLowerCase(Locale.ROOT);
		boolean sub = "date_sub".equals(funLow) || "subdate".equals(funLow);
		String base;
		String n;
		String unit;
		if ("dateadd".equals(funLow)) {
			// sqlserver形态:dateadd(unit, n, x);单位词可带引号
			if (args.length < 3) {
				return super.IGNORE;
			}
			// update 2026-12-24 引号单位形态:仅H2渲染产物(DATEADD('MONTH',n,x))需原样透传防止链式改写,
			// 其它方言下开发直接书写dateadd('week',n,x)等带引号单位仍按目标方言正常转换(引号只是源写法)
			if (dialect == DBType.H2 && args[0].trim().startsWith("'")) {
				return super.IGNORE;
			}
			unit = args[0].trim().replace("'", "").toUpperCase(Locale.ROOT);
			n = args[1].trim();
			base = args[2].trim();
		} else if ("adddate".equals(funLow) || "subdate".equals(funLow)) {
			// mysql简写:adddate(x, n)/subdate(x, n),单位为天;
			// update 2026-12-09 mysql原生 adddate/subdate 也接受二参 INTERVAL n unit 形态,
			// 按天数处理会把合法写法二次拼装成 DATE_ADD(x, INTERVAL -(INTERVAL 5 DAY) DAY) 之类非法SQL
			base = args[0].trim();
			String iv = args[1].trim();
			String[] interval = parseInterval(iv);
			if (interval != null) {
				n = interval[0];
				unit = interval[1];
			} else if (INTERVAL_PREFIX.matcher(iv).matches()) {
				// INTERVAL 但缺单位词,响亮保留交目标库报错
				return super.IGNORE;
			} else {
				n = iv;
				unit = "DAY";
			}
		} else {
			// mysql形态:date_add(x, INTERVAL n unit);自尾部取单位词(容忍n为含空格表达式)
			base = args[0].trim();
			String[] interval = parseInterval(args[1]);
			if (interval == null) {
				return super.IGNORE;
			}
			n = interval[0];
			unit = interval[1];
		}
		// 单位归一(复数→单数)
		if (unit.endsWith("S")) {
			unit = unit.substring(0, unit.length() - 1);
		}
		if (!isSupportedUnit(unit)) {
			// QUARTER/MICROSECOND等罕见单位,响亮保留交由目标库报错
			return super.IGNORE;
		}
		if (dialect == DBType.DB2) {
			base = FunctionUtils.castTimestampArg(base);
		} else if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.KINGBASE
				|| dialect == DBType.OPENGAUSS || dialect == DBType.HIGHGO || dialect == DBType.GAUSSDB
				|| dialect == DBType.MOGDB || dialect == DBType.VASTBASE || dialect == DBType.STARDB
				|| dialect == DBType.OSCAR || dialect == DBType.H2) {
			base = FunctionUtils.castTimestampParam(base);
		}
		// 负负得正:n 为带符号纯数字(如 -5/+5)时,把符号并入 sub 并取非负量值,使各分支符号正确
		// 且按非负纯数字裸输出;表达式(1+2/-(a)/MONTH(x)-1)不匹配此形态,保持原样加括号
		if (n.startsWith("-") || n.startsWith("+")) {
			String rest = n.substring(1).trim();
			if (plainNumber(rest)) {
				if (n.startsWith("-")) {
					sub = !sub;
				}
				n = rest;
			}
		}
		// 非负纯数字字面量裸输出:各库 INTERVAL/DATEADD/日期算术均接受裸数字,DB2 labeled-duration
		// 更要求裸整数(带括号(1)报-206)。表达式仍加括号防 *7/*12//24 优先级错位
		String nn = plainNumber(n) ? n : "(" + n + ")";
		if (sub) {
			nn = "-" + nn;
		}
		if (dialect == DBType.IOTDB) {
			// update 2026-12-18 仅固定时长(日/周/时/分/秒)转 epoch 毫秒加减;
			// 月/年等日历运算没有原生区间能力,返回 IGNORE 保留原 SQL。
			String converted = IoTDBDialectUtils.dateAdd(base, unit, nn);
			return converted == null ? super.IGNORE : converted;
		}
		// update 2026-12-22 mysql/mysql57字面量区间加引号并规避KingbaseES V9 mysql兼容模式的两处限制:
		// ① INTERVAL 裸数字报语法错,须 INTERVAL 'n' UNIT(真库实测;MySQL对字符串字面量同样兼容);
		// ② interval WEEK单位不被支持,按7天折算为DAY;
		// update 2026-12-23 表达式实参:Kingbase mysql模式同样拒绝 INTERVAL 后接列/表达式/括号(真库实测
		// date_add(dt,INTERVAL n DAY)/DATE_ADD(dt,INTERVAL (n) WEEK)均语法错),改通用TIMESTAMPADD(unit,expr,base);
		// 已实测Kingbase mysql模式与MySQL 8.4对日/周/月/时及负数表达式同值,且避免WEEK单位限制
		if (dialect == DBType.MYSQL || dialect == DBType.MYSQL57) {
			// 同时识别已带引号的数值区间(AddMonths产物/DATE_ADD源写法二次转换),保持幂等:
			// DATE_ADD(x, INTERVAL '2' MONTH)再次进入时应原样保留,不能当表达式改TIMESTAMPADD
			String numeric = mysqlNumericLiteral(n);
			if (numeric != null) {
				boolean negative = sub;
				String magnitude = numeric;
				if (magnitude.startsWith("-")) {
					negative = !negative;
					magnitude = magnitude.substring(1);
				} else if (magnitude.startsWith("+")) {
					magnitude = magnitude.substring(1);
				}
				if ("WEEK".equals(unit)) {
					try {
						magnitude = new java.math.BigDecimal(magnitude).multiply(new java.math.BigDecimal(7))
								.stripTrailingZeros().toPlainString();
						unit = "DAY";
					} catch (NumberFormatException e) {
						// mysqlNumericLiteral仅接受数字串,正常不可达;兜底保持WEEK原样交由数据库判定
					}
				}
				return "DATE_ADD(" + base + ", INTERVAL '" + (negative ? "-" : "") + magnitude + "' " + unit + ")";
			}
			// update 2026-12-24 date_add/date_sub/adddate/subdate源参数序为(base,n),动态分支TIMESTAMPADD(n,base)
			// 在base与n均含位置占位符时会颠倒绑定顺序,保留源函数(dateadd源序为(unit,n,base),与输出一致)
			if (!"dateadd".equals(funLow) && hasPositionalArg(dialect, base) && hasPositionalArg(dialect, n)) {
				return super.IGNORE;
			}
			// update 2026-12-24 KingbaseES V9(部分构建)MySQL兼容模式TIMESTAMPADD首参须为字符串字面量
			// (裸WEEK/DAY/MONTH被解析为列名),MySQL要求裸关键字,按真实库类型区分
			String unitArg = isKingbaseMysql(dialect) ? "'" + unit + "'" : unit;
			return "TIMESTAMPADD(" + unitArg + ", " + nn + ", " + base + ")";
		}
		// mysql系(含OB/tidb/doris/starrocks):date_add原生;本库原生拼写date_add/adddate透传,
		// 外来拼写(dateadd)与date_sub/subdate统一归一为DATE_ADD形态。
		// 纯数字interval裸拼(如-30而非-(30)):MySQL兼容库(Kingbase mysql模式)拒绝带括号的-(30)(真库实测)
		if (dialect == DBType.TIDB || dialect == DBType.DORIS || dialect == DBType.STARROCKS
				|| dialect == DBType.OCEANBASE) {
			if ("date_add".equals(funLow) || "adddate".equals(funLow)) {
				return super.IGNORE;
			}
			return "DATE_ADD(" + base + ", INTERVAL " + nn + " " + unit + ")";
		}
		// sqlserver:dateadd原生;外来拼写归一为DATEADD(unit,n,x)
		if (dialect == DBType.SQLSERVER) {
			if ("dateadd".equals(funLow)) {
				return super.IGNORE;
			}
			return "DATEADD(" + unit.toLowerCase(Locale.ROOT) + ", " + nn + ", " + base + ")";
		}
		// h2:DATEADD('UNIT',n,x)
		if (dialect == DBType.H2) {
			return "DATEADD('" + unit + "', " + nn + ", " + base + ")";
		}
		// clickhouse:addDays/addMonths/addYears/addHours/addMinutes/addSeconds
		if (dialect == DBType.CLICKHOUSE) {
			return chForm(unit, base, nn);
		}
		// db2:x +/- n UNITs(复数单位)
		if (dialect == DBType.DB2) {
			if ("WEEK".equals(unit)) {
				// update 2026-10-12 DB2的+n
				// DAYS要求n为整数字面量,不接受算术表达式(1*7报SQLCODE=-182)也不接受带括号的(1)(报-206),
				// 原始n预乘7;非纯数字(表达式/参数)响亮保留
				try {
					int n7 = Integer.parseInt(n.trim()) * 7;
					return "(" + base + (sub ? " - " : " + ") + n7 + " DAYS)";
				} catch (NumberFormatException e) {
					return super.IGNORE;
				}
			}
			return "(" + base + (sub ? " - " : " + ") + stripNeg(nn) + " " + unit + "S)";
		}
		// hana:ADD_DAYS/ADD_MONTHS/ADD_YEARS/ADD_SECONDS族(时分化秒)
		if (dialect == DBType.HANA) {
			if ("DAY".equals(unit)) {
				return "ADD_DAYS(" + base + "," + nn + ")";
			}
			// update 2026-10-12 hana无ADD_WEEKS,WEEK按7天转ADD_DAYS
			if ("WEEK".equals(unit)) {
				return "ADD_DAYS(" + base + "," + nn + "*7)";
			}
			if ("MONTH".equals(unit)) {
				return "ADD_MONTHS(" + base + "," + nn + ")";
			}
			if ("YEAR".equals(unit)) {
				return "ADD_YEARS(" + base + "," + nn + ")";
			}
			if ("HOUR".equals(unit)) {
				return "ADD_SECONDS(" + base + "," + nn + "*3600)";
			}
			if ("MINUTE".equals(unit)) {
				return "ADD_SECONDS(" + base + "," + nn + "*60)";
			}
			return "ADD_SECONDS(" + base + "," + nn + ")";
		}
		// oracle系(oracle/oracle11/dm)与kingbase:月走add_months,其余算术;
		// 裸字符串字面量按NLS解析报错(真库实测),base经oracleDateLiteralExpr包裹
		if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.DM
				|| dialect == DBType.KINGBASE) {
			String ob = FunctionUtils.oracleDateLiteralExpr(base);
			if ("MONTH".equals(unit)) {
				return "add_months(" + ob + "," + nn + ")";
			}
			if ("YEAR".equals(unit)) {
				return "add_months(" + ob + "," + nn + "*12)";
			}
			if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11) {
				// TIMESTAMP+NUMBER隐式降为DATE丢小数秒;NUMTODSINTERVAL保持类型(仅DAY/HOUR/MINUTE/SECOND/WEEK可达)
				return "((" + ob + ") + NUMTODSINTERVAL(" + ("WEEK".equals(unit) ? "(" + nn + ")*7" : nn)
						+ ",'" + ("WEEK".equals(unit) ? "DAY" : unit) + "'))";
			}
			String factor = dayFactor(unit);
			String sign = sub ? " - " : " + ";
			if (factor == null) {
				// 时分秒:天数折算(x +/- n/24|1440|86400,oracle的/为小数除)
				String div = "HOUR".equals(unit) ? "24" : ("MINUTE".equals(unit) ? "1440" : "86400");
				// DM 的整数除法返回整数(2/24=0),必须用小数除数才能得到日内比例
				if (dialect == DBType.DM) {
					div = div + ".0";
				}
				return "(" + ob + sign + stripNeg(nn) + "/" + div + ")";
			}
			return "(" + ob + sign + (factor.equals("1") ? stripNeg(nn) : stripNeg(nn) + "*" + factor) + ")";
		}
		// openGauss系(og/gaussdb/mogdb/vastbase/oscar/stardb):月/年走原生add_months
		// (og真库实测),其余单位走pg系区间乘法(月末钳制语义一致);字面量包::timestamp
		// (og7/vastbase真库实测:unknown字面量+interval按interval解析报错)
		if (dialect == DBType.OPENGAUSS || dialect == DBType.GAUSSDB || dialect == DBType.MOGDB
				|| dialect == DBType.VASTBASE || dialect == DBType.OSCAR || dialect == DBType.STARDB) {
			if ("MONTH".equals(unit)) {
				return "add_months(" + base + "," + nn + ")";
			}
			if ("YEAR".equals(unit)) {
				return "add_months(" + base + "," + nn + "*12)";
			}
			return "(" + FunctionUtils.castLiteralTimestamp(base) + (sub ? " - " : " + ") + (plainNumber(n) ? n : "(" + n + ")") + " * interval '1 "
					+ unit.toLowerCase(Locale.ROOT) + "')";
		}
		// vanilla pg:区间乘法(n * interval '1 unit',全单位钳制语义一致);字面量包::timestamp
		if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.HIGHGO) {
			return "(" + FunctionUtils.castLiteralTimestamp(base) + (sub ? " - " : " + ") + (plainNumber(n) ? n : "(" + n + ")") + " * interval '1 "
					+ unit.toLowerCase(Locale.ROOT) + "')";
		}
		// sqlite:月份修饰符不钳制月末(实测),全单位响亮保留
		return super.IGNORE;
	}

	private static boolean plainNumber(String n) {
		return n != null && PLAIN_NUMBER.matcher(n).matches();
	}

	/**
	 * mysql区间数值字面量(可来自原生INTERVAL 'n'或AddMonths生成产物),返回去掉外层单引号后的数字串;
	 * 非数值返回null(交由TIMESTAMPADD的表达式路径处理)
	 */
	private static String mysqlNumericLiteral(String n) {
		if (n == null) {
			return null;
		}
		String value = n.trim();
		if (value.length() >= 2 && value.charAt(0) == '\'' && value.charAt(value.length() - 1) == '\'') {
			value = value.substring(1, value.length() - 1).trim();
		}
		return value.matches("[-+]?\\d+(\\.\\d+)?") ? value : null;
	}

	/**
	 * update 2026-12-09 解析mysql的 INTERVAL n unit 参数形态(单位词取尾部token,容忍n为含空格表达式);
	 * 非interval形态或缺少单位词返回null,由调用方决定响亮保留还是按天处理
	 */
	private static String[] parseInterval(String expr) {
		if (expr == null) {
			return null;
		}
		String iv = expr.trim();
		if (!INTERVAL_PREFIX.matcher(iv).matches()) {
			return null;
		}
		iv = iv.substring(9).trim();
		int sp = iv.lastIndexOf(' ');
		if (sp < 0) {
			return null;
		}
		return new String[] { iv.substring(0, sp).trim(), iv.substring(sp + 1).trim().toUpperCase(Locale.ROOT) };
	}

	private static boolean isSupportedUnit(String unit) {
		return "DAY".equals(unit) || "MONTH".equals(unit) || "YEAR".equals(unit) || "HOUR".equals(unit)
				|| "MINUTE".equals(unit) || "SECOND".equals(unit) || "WEEK".equals(unit);
	}

	// 天类单位的倍数因子(非天类返回null)
	private static String dayFactor(String unit) {
		switch (unit) {
		case "DAY":
			return "1";
		case "WEEK":
			return "7";
		default:
			return null;
		}
	}

	private static String chForm(String unit, String base, String nn) {
		switch (unit) {
		case "DAY":
			return "addDays(" + base + "," + nn + ")";
		case "MONTH":
			return "addMonths(" + base + "," + nn + ")";
		case "YEAR":
			return "addYears(" + base + "," + nn + ")";
		case "HOUR":
			return "addHours(" + base + "," + nn + ")";
		case "MINUTE":
			return "addMinutes(" + base + "," + nn + ")";
		case "WEEK":
			return "addDays(" + base + "," + nn + "*7)";
		default:
			return "addSeconds(" + base + "," + nn + ")";
		}
	}

	// db2形态无括号负数前缀的整洁化:-(n)在"+ -(n) DAYS"不可用,改为" - (n) UNITs"由调用方拼
	private static String stripNeg(String nn) {
		return nn.startsWith("-") ? nn.substring(1) : nn;
	}
}
