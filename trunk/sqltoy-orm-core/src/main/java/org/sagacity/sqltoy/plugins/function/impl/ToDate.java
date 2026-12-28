package org.sagacity.sqltoy.plugins.function.impl;

import java.util.regex.Pattern;

import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.dialect.utils.IoTDBDialectUtils;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @project sagacity-sqltoy
 * @description 转换to_date函数
 * @author zhongxuchen
 * @version v1.0,Date:2013-01-02
 * @modify Date:2026-9-5 正则收窄为仅匹配to_date(:原先的裸date(会误伤mysql/sqlite等库原生的
 *         date()取日期函数;补充mysql映射(1参DATE()取日期,2参STR_TO_DATE+格式token互换)与
 *         pg系映射(2参to_date(text,text)原生保留,1参转CAST AS date); 已知边界:oracle
 *         1参按长度启发式猜测是否含时间,占位符/表达式参数不适用
 */
public class ToDate extends IFunction {
	// update 2026-10-11
	// 补str_to_date源拼写(mysql用户写法):mysql系原生透传,其余库将%token反转为oracle风格格式模型后按to_date两参路径转换;
	// update 2026-11-10 补to_timestamp双参源(PG/Oracle的字符串解析习惯,序同to_date):单参为epoch语义
	// 归FromUnixTime承接(此处对单参IGNORE让位,注册序在前其IGNORE后FromUnixTime接力)
	private static Pattern regex = Pattern.compile("(?i)\\W(to_date|str_to_date|to_timestamp)\\(");

	/*
	 * (non-Javadoc)
	 *
	 * @see org.sagacity.sqltoy.config.function.IFunction#regex()
	 */
	@Override
	public Pattern regex() {
		return regex;
	}

	@Override
	public String dialects() {
		return ALL;
	}

	/*
	 * (non-Javadoc)
	 *
	 * @see org.sagacity.sqltoy.config.function.IFunction#wrap(java.lang.String [])
	 */
	@Override
	public String wrap(int dialect, String functionName, boolean hasArgs, String... args) {
		if (args == null || args.length == 0) {
			return super.IGNORE;
		}
		String funLow = functionName.toLowerCase(java.util.Locale.ROOT);
		// update 2026-11-10 to_timestamp单参为epoch语义(PG习惯),让位FromUnixTime接力转换
		if ("to_timestamp".equals(funLow) && args.length < 2) {
			return super.IGNORE;
		}
		// update 2026-11-10 to_timestamp双参在oracle/db2是原生且更强:返回TIMESTAMP类型(而非DATE)、
		// 支持FF小数秒模型(真库实测db2:to_timestamp('..','YYYY-MM-DD HH24:MI:SS.FF3')保留.123)。
		// 转to_date会静默丢类型/精度,FF模型更会直接报格式错(ORA-01821),故原生库一律透传
		if ("to_timestamp".equals(funLow)
				&& (dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.DB2)) {
			return super.IGNORE;
		}
		// java风格HH:mm归一为Oracle的hh24:mi,后续按Oracle模型映射,避免mm(月)被当分钟
		if (args.length > 1) {
			args[1] = FunctionUtils.normalizeJavaTimePattern(args[1]);
		}
		// update 2026-10-11 str_to_date源:mysql系原生透传;其余库%token反转为oracle风格后按to_date路径走
		// (分支内不再区分源拼写,pg两参透传处以wrapArgs换名保持语义)
		boolean mysqlSrc = "str_to_date".equals(funLow);
		if (mysqlSrc) {
			if (dialect == DBType.MYSQL || dialect == DBType.MYSQL57 || dialect == DBType.TIDB
					|| dialect == DBType.DORIS || dialect == DBType.STARROCKS) {
				return super.IGNORE;
			}
			if (args.length > 1) {
				args[1] = args[1].replace("%T", "hh24:mi:ss").replace("%Y", "yyyy").replace("%y", "yy")
						.replace("%m", "MM").replace("%d", "dd").replace("%H", "hh24").replace("%h", "hh")
						.replace("%i", "mi").replace("%s", "ss");
			}
		}
		if (dialect == DBType.IOTDB) {
			// update 2026-12-18 仅单参标准文本/列走 CAST TIMESTAMP;带格式模型的两参形态
			// IoTDB 无解析函数,返回 IGNORE 保留原 SQL(由用户改用原生写法)。
			return args.length == 1 ? IoTDBDialectUtils.toDate(args[0]) : super.IGNORE;
		}
		if (dialect == DBType.SQLSERVER) {
			if (args.length == 1) {
				if (args[0].length() > 12) {
					return "convert(datetime," + args[0] + ")";
				}
				return "convert(date," + args[0] + ")";
			}
			// update 2026-9-10 两参形态补常用格式模型→CONVERT style映射(原样透传报「to_date is not a
			// recognized
			// built-in function name」,sqlserver2022/2025实测):覆盖ISO日期/日期时间/紧凑日期/美式,
			// 其余格式模型仍原样保留(响亮报错可察)
			String fmtLow = args[1].toLowerCase(java.util.Locale.ROOT).replace("'", "").replace(" ", "");
			if ("yyyy-mm-dd".equals(fmtLow)) {
				return "convert(date," + args[0] + ",23)";
			}
			if ("yyyy-mm-ddhh24:mi:ss".equals(fmtLow) || "yyyy-mm-ddhh:mi:ss".equals(fmtLow)) {
				return "convert(datetime," + args[0] + ",120)";
			}
			if ("yyyymmdd".equals(fmtLow)) {
				return "convert(date," + args[0] + ",112)";
			}
			if ("mm/dd/yyyy".equals(fmtLow)) {
				return "convert(datetime," + args[0] + ",101)";
			}
			return super.IGNORE;
		}
		if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11) {
			if (args.length > 1) {
				return wrapArgs("to_date", args);
			}
			// 已知边界(遗留):单参按长度启发式猜测是否含时间,占位符/表达式参数不适用
			if (args[0].length() > 12) {
				return "to_date(" + args[0] + ",'yyyy-MM-dd HH24:mi:ss')";
			}
			return "to_date(" + args[0] + ",'yyyy-MM-dd')";
		}
		// update 2026-9-15 补db2:db2的TO_DATE必须两参(单参真库实测报SQLCODE=-20448 cannot be
		// interpreted),
		// 单参按长度启发式补格式模型(db2支持oracle风格format model,与oracle单参同法);两参原样透传
		if (dialect == DBType.DB2) {
			if (args.length > 1) {
				return wrapArgs("to_date", args);
			}
			if (args[0].length() > 12) {
				return "to_date(" + args[0] + ",'yyyy-MM-dd HH24:mi:ss')";
			}
			return "to_date(" + args[0] + ",'yyyy-MM-dd')";
		}
		if (dialect == DBType.H2) {
			// update 2026-9-9
			// 单参须用PARSEDATETIME而非FORMATDATETIME:H2的FORMATDATETIME是格式化(日期→文本,产出VARCHAR),
			// to_date语义为解析(文本→日期),须用PARSEDATETIME,与两参分支一致
			if (args.length == 1) {
				if (args[0].length() > 12) {
					return "parsedatetime(" + args[0] + ",'yyyy-MM-dd HH:mm:ss')";
				} else {
					return "parsedatetime(" + args[0] + ",'yyyy-MM-dd')";
				}
			}
			// update 2026-10-19 两参解析方向:PARSEDATETIME(str,格式)
			// 补oracle风格令牌映射:入参'hh24:mi:ss'的hh24/mi为oracle模型,h2 PARSEDATETIME用java令牌
			// (HH=24小时,mm=分钟),原样透传真库实测报Error parsing;口径:裸HH保持H2的java HH(24小时),
			// 小写hh为12小时;24小时token先占位、最后还原,MI/mi归一到java分钟mm
			// update 2026-11-10 补大写日期token归一:oracle的YYYY/DD在java模型为yyyy/dd
			// (真库实测to_timestamp('2026-11-10','YYYY-MM-DD')报Error parsing)
			String fmt = args[1].replace("HH24", "@H24@").replace("hh24", "@H24@");
			fmt = fmt.replace("YYYY", "@Y4@").replace("DD", "@D2@");
			fmt = fmt.replace("mm", "MM");
			fmt = fmt.replace("MI", "@M1@").replace("mi", "@M1@");
			fmt = fmt.replace("@H24@", "HH").replace("@M1@", "mm").replace("SS", "ss");
			fmt = fmt.replace("@Y4@", "yyyy").replace("@D2@", "dd");
			return "parsedatetime(" + args[0] + "," + fmt + ")";
		}
		// update 2026-9-14 补KINGBASE(KingbaseES基于PG,函数语法归PG系)
		if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.GAUSSDB
				|| dialect == DBType.MOGDB || dialect == DBType.OPENGAUSS || dialect == DBType.VASTBASE
				|| dialect == DBType.STARDB || dialect == DBType.OSCAR || dialect == DBType.KINGBASE
				|| dialect == DBType.HIGHGO) {
			// pg系2参to_date(text,text)原生支持,原样保留;1参转CAST AS date
			// (str_to_date源换名to_date,pg无str_to_date)
			// update 2026-11-10 to_timestamp双参源为pg原生,直接透传(避免换名to_date丢失timestamp类型)
			if ("to_timestamp".equals(funLow)) {
				return super.IGNORE;
			}
			if (args.length > 1) {
				// update 2026-10-20
				// pg的to_date只返回date,时间部分被静默截断;格式含时间token时改to_timestamp(真库实测14:30:45可保留)
				if (FunctionUtils.hasTimeToken(args[1])) {
					return wrapArgs("to_timestamp", args);
				}
				return mysqlSrc ? wrapArgs("to_date", args) : super.IGNORE;
			}
			return "CAST(" + args[0] + " AS date)";
		}
		// update 2026-10-20 补HANA:to_date只返回date,格式含时间token时改to_timestamp
		if (dialect == DBType.HANA) {
			if (args.length > 1 && FunctionUtils.hasTimeToken(args[1])) {
				return wrapArgs("to_timestamp", args);
			}
			return super.IGNORE;
		}
		if (dialect == DBType.MYSQL || dialect == DBType.TIDB || dialect == DBType.MYSQL57 || dialect == DBType.DORIS
				|| dialect == DBType.STARROCKS) {
			// update 2026-9-14 补充mysql映射:1参DATE()取日期;
			// 2参STR_TO_DATE,格式token互换与DateFormat一致(yyyy↔%Y、MM↔%m、dd↔%d、HH24↔%H、
			// HH↔%H、mm↔%i、mi↔%i、ss↔%s)
			// 补java风格HH(24小时)→%H与mm(分钟)→%i:原链缺这两个token,to_date(x,'yyyy-MM-dd HH:mm:ss')
			// 在串中残留字面HH/mm致STR_TO_DATE解析错值
			if (args.length == 1) {
				return "DATE(" + args[0] + ")";
			}
			// update 2026-10-9 补大写oracle惯用形态YYYY/YY/DD/MI/SS(oracle模型大小写不敏感,原'YYYY-MM-DD
			// HH24:MI:SS'的
			// YYYY/DD/MI/SS残留字面量,STR_TO_DATE报格式错值)
			String format = args[1].replace("yyyy", "%Y").replace("YYYY", "%Y").replace("yy", "%y").replace("YY", "%y")
					.replace("MM", "%m").replace("dd", "%d").replace("DD", "%d");
			// update 2026-10-19 口径:裸HH为24小时制(%H),小写hh才为12小时(%h)
			format = format.replace("HH24", "%H").replace("hh24", "%H").replace("HH", "%H").replace("hh", "%h")
					.replace("mm", "%m").replace("mi", "%i").replace("MI", "%i").replace("ss", "%s")
					.replace("SS", "%s");
			// update 2026-12-22 mysql/mysql57常用ISO格式改CAST:KingbaseES V9
			// mysql兼容模式无STR_TO_DATE
			// (真库报函数不存在),CAST(s AS DATE/DATETIME)在MySQL与Kingbase mysql模式均实测可执行；
			// 非ISO格式仍走STR_TO_DATE(MySQL原生),tidb/doris/starrocks保持STR_TO_DATE不变
			if (dialect == DBType.MYSQL || dialect == DBType.MYSQL57) {
				String fmt = format.trim();
				if ("'%Y-%m-%d'".equals(fmt)) {
					return "CAST(" + args[0] + " AS DATE)";
				}
				if ("'%Y-%m-%d %H:%i:%s'".equals(fmt)) {
					return "CAST(" + args[0] + " AS DATETIME)";
				}
			}
			return "STR_TO_DATE(" + args[0] + "," + format + ")";
		}
		if (dialect == DBType.CLICKHOUSE) {
			// update 2026-10-20 clickhouse无to_date(原样透传报Unknown
			// function):toDate承担解析语义(ISO文本/日期时间类型
			// 自动转换);两参形态的格式模型被忽略(CH按ISO及常见格式自动解析,其他格式请直用
			// parseDateTimeBestEffort),与sqlite分支同为文本日期体系;格式含时间token时改toDateTime,
			// 避免时间被toDate截断;字符串字面量按框架时区(SqlToyConstants.getZoneId())解析,避免CH
			// 服务端UTC与JDBC use_time_zone不一致导致读回偏移(列/表达式保持原类型,不做二次转换)
			if (args.length > 1 && FunctionUtils.hasTimeToken(args[1])) {
				if (FunctionUtils.isQuotedLiteral(args[0])) {
					String zoneId = SqlToyConstants.getZoneId().getId().replace("'", "''");
					return "toDateTime(" + args[0] + ", '" + zoneId + "')";
				}
				return "toDateTime(" + args[0] + ")";
			}
			return "toDate(" + args[0] + ")";
		}
		if (dialect == DBType.SQLITE) {
			// update 2026-9-10 sqlite无to_date(原样透传报no such
			// function):日期即ISO文本,date()归一即完成解析语义;
			// 占位符多为字符串绑定(to_date语义即解析文本)直接date()包裹,列/表达式经sqliteDateTextExpr
			// 归一(字面量与文本函数表达式透传)
			String arg0 = args[0].trim();
			boolean placeholder = "?".equals(arg0) || arg0.matches(":[A-Za-z_][A-Za-z0-9_]*")
					|| arg0.matches("#\\[[^\\]]+\\]");
			// update 2026-10-20 格式含时间token时用datetime保留时分秒
			String dateFn = (args.length > 1 && FunctionUtils.hasTimeToken(args[1])) ? "datetime" : "date";
			return dateFn + "(" + (placeholder ? arg0 : FunctionUtils.sqliteDateTextExpr(args[0])) + ")";
		}
		// 表示不做修改
		return super.IGNORE;
	}
}
