package org.sagacity.sqltoy.plugins.function.impl;

import java.util.regex.Pattern;

import org.sagacity.sqltoy.dialect.utils.IoTDBDialectUtils;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @project sagacity-sqltoy
 * @description 将其它类型数据转换成字符串
 * @author zhongxuchen
 * @version v1.0,Date:2013-01-02
 */
public class ToChar extends IFunction {
	// update 2026-9-9 正则收窄为仅匹配 to_char:原先同时匹配 date_format/FORMATDATETIME 与
	// DateFormat 职责重叠,
	// date_format 在 H2 目标下先被 DateFormat 正确转为 formatdatetime,再被本函数二次转成 to_char
	// (H2 2.x 无此函数),最终产物取决于注册顺序,存在链式改写风险
	private static Pattern regex = Pattern.compile("(?i)\\Wto_char\\(");

	/**
	 * update 2026-10-9 日期模型标记:格式串含任一标记恒为日期模型(用于数值/日期模型判别);刻意不含 mi: 纯分钟格式' mi
	 * '不含9/0不进判别,而数值模型的 MI 后缀('999MI')不得误判为日期
	 */
	private static final Pattern DATE_MODEL_PATTERN = Pattern
			.compile("(?i)(yyyy|yy|mm|dd|hh|ss|mon|month|day|year|am|pm)|:|%[ymdhis]");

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
		if (args == null || args.length < 2) {
			return super.IGNORE;
		}
		// java风格HH:mm统一归一为Oracle的hh24:mi,后续各库按Oracle模型分派,mm不再被误当分钟
		args[1] = FunctionUtils.normalizeJavaTimePattern(args[1]);
		String format;
		if (dialect == DBType.IOTDB) {
			// update 2026-12-18 首轮仅承接日期时间格式模型(转 Java Formatter 的 %1$tX);
			// Oracle 数值格式(999.99)与 Oracle 自定义字面量片段不转换,保留原 SQL。
			if (isNumericModel(args[1])) {
				return super.IGNORE;
			}
			String converted = IoTDBDialectUtils.formatDate(args[0], args[1]);
			return converted == null ? super.IGNORE : converted;
		}
		switch (dialect) {
		case DBType.MYSQL:
		case DBType.TIDB:
		case DBType.DORIS:
		case DBType.STARROCKS:
		case DBType.MYSQL57: {
			// update 2026-10-9 数值格式模型分流:to_char(123.45,'999.99')原落 date_format,数值参数静默返回
			// NULL
			// (date_format 为日期语义,mysql9 实测);改 CAST AS DECIMAL(20,scale) 保留 oracle 数值模型语义
			// (scale=小数点后9/0占位数;无千分位分隔,与 oracle 形态一致)。
			// 数值模型判别精化:含9/0即数值的朴素判据会将日期格式中的字面数字
			// ('yyyy-MM-dd 00:00:00')误判为数值模型转 CAST DECIMAL(日期被 cast 成小数,静默错值),
			// 含日期模型标记时恒按日期处理
			if (isNumericModel(args[1])) {
				return "CAST(" + args[0] + " AS DECIMAL(20," + numericScale(args[1]) + "))";
			}
			// update 2026-10-9 日期
			// 补大写 oracle 惯用形态 YYYY/YY/DD(oracle 模型大小写不敏感,'YYYY-MM-DD' 与 'yyyy-mm-dd' 同义;
			// 原仅时间 token 补了大写,日期 token 漏补致 YYYY/DD 残留字面量,mysql 目标静默输出
			// 'YYYY-10-DD' 垃圾文本;YYYY 须先于 YY 替换避免子串误命中)
			format = args[1].replace("yyyy", "%Y").replace("YYYY", "%Y").replace("yy", "%y").replace("YY", "%y")
					.replace("MM", "%m").replace("dd", "%d").replace("DD", "%d");
			// update 2026-10-19 时间处理:补 java 24小时制 HH→%H 与分钟 mm→%i,需置于 hh24/hh 映射之后;
			// HH24/hh24 双形态优先替换(原仅替换小写 hh24,大写 HH24 先被 HH→%H 命中残留字面"24",
			// mysql 实测 'HH24:mi:ss' 得 '1024:30'),并补大写 MI/SS 形态;
			// 口径:裸 HH 按框架约定为24小时制(与 DateFormat 及 Oracle/PG 分支一致),小写 hh 才是12小时制;
			// HH24/hh24 仍恒为24小时
			format = format.replace("HH24", "%H").replace("hh24", "%H").replace("HH", "%H").replace("hh", "%h")
					.replace("mm", "%m").replace("MI", "%i").replace("mi", "%i").replace("SS", "%s")
					.replace("ss", "%s");
			return "date_format(" + args[0] + "," + format + ")";
		}
		case DBType.POSTGRESQL:
		case DBType.POSTGRESQL14:
		case DBType.ORACLE:
		case DBType.GAUSSDB:
		case DBType.MOGDB:
		case DBType.STARDB:
		case DBType.OSCAR:
		case DBType.OPENGAUSS:
		case DBType.VASTBASE:
			// update 2026-9-14 补 KINGBASE(KingbaseES 基于 PG,TO_CHAR 归 PG 系格式模型)
		case DBType.KINGBASE:
		case DBType.HIGHGO:
		case DBType.OCEANBASE:
		case DBType.DM:
			// HANA 的 TO_CHAR 为 oracle 兼容格式模型(日期 yyyy/MM/dd/hh24/mi/ss 与数值9/0双场景)
		case DBType.HANA:
		case DBType.ORACLE11: {
			// 日期
			format = args[1].replace("%Y", "yyyy").replace("%y", "yy").replace("%m", "MM").replace("%d", "dd");
			// 时间处理
			format = format.replace("%T", "hh24:mi:ss");
			format = format.replace("%H", "hh24").replace("%h", "hh").replace("%i", "mi").replace("%s", "ss");
			// update 2026-10-9 补 java 风格时间 token 归一(同 DateFormat 的 pg/oracle 系分支):
			// java 的 HH=24小时/mm=分钟,oracle 模型 HH=12小时/mm=月,原样透传静默错值;
			// 仅归一冒号邻接的 HH:mm/hh:mm 形态,HH24 等 oracle token 与纯日期裸 mm 不受影响;
			// 另补独立 HH(小时分桶等无分钟形态):\b 词边界不伤 HH24,HH:mm 已被上步消费
			format = format.replace("HH:mm", "hh24:mi").replace("hh:mm", "hh:mi").replaceAll("\\bHH\\b", "hh24");
			// update 2026-9-10 PG 语法系裸?首参补 ::timestamp:vanilla PG 对
			// to_char(unknown,unknown) 报重载歧义
			// (pgjdbc 日期参数 UNSPECIFIED OID);to_char 兼有数值格式化场景,格式模型含9/0数值占位时
			// 不 cast(numericModelPossible=true,数值参数定型绑定原生可解重载)
			String toCharInner = "to_char(" + FunctionUtils.pgToCharParamCast(dialect, args[0], format, true) + ","
					+ format + ")";
			return toCharInner;
		}
		case DBType.DB2: {
			// update 2026-10-19 DB2 12.1.5 实测:to_char 的 HH 为12小时、HH24 为24小时;按框架约定裸 HH=24小时,
			// 仅调整 HH token,其余格式模型原样交由 DB2 解析(保留原 token 大小写,避免影响既有断言)
			format = args[1].replace("HH24", "@H24U@").replace("hh24", "@H24L@");
			format = format.replace("HH", "HH24").replace("@H24U@", "HH24").replace("@H24L@", "hh24");
			return "to_char(" + args[0] + "," + format + ")";
		}
		case DBType.H2: {
			// update 2026-9-9 H2原生支持to_char(oracle兼容格式模型,端到端实测验证);
			// 修正%y(两位年)误映射为yyyy(四位年)
			format = args[1].replace("%Y", "yyyy").replace("%y", "yy").replace("%m", "MM").replace("%d", "dd");
			// update 2026-9-5 时间处理:H2 to_char 为 oracle 兼容格式模型,%H 应为 HH24 24小时制,原 hh 为12小时制
			format = format.replace("%T", "hh24:mi:ss");
			format = format.replace("%H", "hh24").replace("%h", "hh").replace("%i", "mi").replace("%s", "ss");
			// update 2026-10-19 H2 2.4 实测:to_char 的 HH/hh 均输出12小时,HH24 才输出24小时;
			// 按框架约定裸 HH=24小时,须归一为 HH24,小写 hh 保留12小时(保留原 token 大小写)
			format = format.replace("HH24", "@H24U@").replace("hh24", "@H24L@");
			format = format.replace("HH", "HH24").replace("@H24U@", "HH24").replace("@H24L@", "hh24");
			return "to_char(" + FunctionUtils.h2DateFormatArg(args[0]) + "," + format + ")";
		}
		case DBType.CLICKHOUSE: {
			// update 2026-10-9 数值格式模型分流(同 mysql 分支:toDateTime 包裹数值会按 epoch 秒误析);
			// 数值模型判别精化(同 mysql 分支,日期格式含字面数字不再误判)
			if (isNumericModel(args[1])) {
				return "CAST(" + args[0] + " AS Decimal(20," + numericScale(args[1]) + "))";
			}
			// update 2026-10-9 clickhouse 无 to_char,以 date_format(formatDateTime 的 mysql
			// 兼容别名)承担,token 与 mysql
			// 分支同构(%i分钟/%s秒);补大写 oracle 形态 YYYY/YY/DD/MI/SS(同 mysql 分支,原残留字面量)
			format = args[1].replace("yyyy", "%Y").replace("YYYY", "%Y").replace("yy", "%y").replace("YY", "%y")
					.replace("MM", "%m").replace("dd", "%d").replace("DD", "%d");
			// update 2026-10-19 口径:裸 HH 为24小时制(%H),小写 hh 才映射12小时(%h)
			format = format.replace("HH24", "%H").replace("hh24", "%H").replace("hh", "%h").replace("HH", "%H")
					.replace("mm", "%m").replace("mi", "%i").replace("MI", "%i").replace("ss", "%s")
					.replace("SS", "%s");
			// update 2026-10-4 补 %T(mysql 源原生 token,时:分:秒),原残留字面 %T
			format = format.replace("%T", "%H:%i:%s");
			// update 2026-9-11 首参包 toDateTime(同 DateFormat 的 CLICKHOUSE 分支:驱动日期参数以 String
			// 发送,
			// formatDateTime(String) 报 Illegal type)
			return "date_format(toDateTime(" + args[0] + ")," + format + ")";
		}
		case DBType.SQLSERVER: {
			// update 2026-9-10 sqlserver 无 to_char(原样透传报 'to_char' is not a recognized
			// built-in function name,
			// 2022/2025 实测),以 FORMAT 承担(2012+):.NET 自定义格式 token 与 oracle 模型部分同形
			// (yyyy/yy/MM/dd 直接一致),差异 token 映射 hh24→HH、mi→mm;数值格式模型(含9/0占位)
			// 将9映射为0(.NET '000.00' 自定义数值格式);%token 先归一到 oracle 模型再映射
			// (与其余分支入参口径一致)
			format = args[1].replace("%Y", "yyyy").replace("%y", "yy").replace("%m", "MM").replace("%d", "dd");
			format = format.replace("%T", "hh24:mi:ss");
			format = format.replace("%H", "hh24").replace("%h", "hh").replace("%i", "mi").replace("%s", "ss");
			boolean numericModel = isNumericModel(format);
			if (numericModel) {
				// 数值格式模型:9→0(.NET零占位),FM/S999等oracle前缀修饰不在支持范围
				format = format.replace("9", "0");
			} else {
				// update 2026-10-4 补大写 oracle 惯用形态与月/分 token 歧义:.NET FORMAT 的 token 大小写敏感
				// (yyyy年/MM月/dd日/HH时/mm分/ss秒),原仅映射小写 hh24/mi,大写
				// 'YYYY-MM-DD HH24:MI:SS' 的 YYYY/DD/MI/SS 错值;且 oracle 的 mm(月)/mi(分)常全小写书写,
				// 月归一须先于分钟摘取(此时分钟尚为 mi/MI 无歧义),占位符 @M1@ 不含 mi/MI/mm 子串,
				// 避免替换互相击中
				format = format.replace("HH24", "@H24@").replace("hh24", "@H24@");
				format = format.replace("mm", "MM");
				format = format.replace("MI", "@M1@").replace("mi", "@M1@");
				// update 2026-10-19 口径:裸 HH 按框架约定为24小时制(.NET 的 HH),不再转12小时的 hh;
				// 小写 hh 保留12小时语义,24小时 token 已由 @H24@ 占位,最后还原为 HH
				format = format.replace("@H24@", "HH").replace("@M1@", "mm").replace("SS", "ss").replace("YYYY", "yyyy")
						.replace("YY", "yy").replace("DD", "dd");
			}
			// update 2026-10-4 引号归一:带引号的格式串原样保留(内嵌"字面量"转义不被破坏),裸格式才补包裹引号
			// (原裸格式直接输出 FORMAT 第二参不带引号报语法错)
			String fmtArg = format.trim();
			if (!(fmtArg.length() > 1 && fmtArg.startsWith("'") && fmtArg.endsWith("'"))) {
				fmtArg = "'" + fmtArg.replace("'", "") + "'";
			}
			// 日期格式化时字符串字面量须定型为datetime(FORMAT不接受varchar首参,2025真库实测);
			// 数值模型保持原参数类型
			String formatArg = numericModel ? args[0] : FunctionUtils.wrapSqlServerDateFormatArg(args[0]);
			return "FORMAT(" + formatArg + "," + fmtArg + ")";
		}
		case DBType.SQLITE: {
			// update 2026-9-10 sqlite 无 to_char,以 strftime 承担(token
			// 映射:yyyy→%Y、MM→%m、dd→%d、hh24→%H、
			// hh→%I、mi→%M、ss→%S);参数归一与 DateFormat 同源;数值格式模型(含9/0占位)非 strftime
			// 语义,原样保留交目标库响亮报错
			if (isNumericModel(args[1])) {
				return super.IGNORE;
			}
			// update 2026-10-9 补 java 风格时间 token 归一(HH:mm→hh24:mi):java 的 mm=分钟在 sqlite
			// 链无映射原样残留;
			// 归一后由下方 hh24→%H、mi→%M 链接手
			format = args[1].replace("HH:mm", "hh24:mi").replace("hh:mm", "hh:mi");
			format = format.replace("%Y", "yyyy").replace("%y", "yy").replace("%m", "MM").replace("%d", "dd");
			format = format.replace("%T", "hh24:mi:ss");
			format = format.replace("%H", "hh24").replace("%h", "hh").replace("%i", "mi").replace("%s", "ss");
			format = format.replace("yyyy", "%Y").replace("YYYY", "%Y").replace("yy", "%y").replace("YY", "%y")
					.replace("MM", "%m").replace("dd", "%d").replace("DD", "%d");
			// update 2026-10-19 补大写 MI/SS 形态(原 'HH24:MI:SS' 的 MI/SS 残留字面量,strftime
			// 静默输出垃圾文本);
			// 口径:裸 HH 为24小时制(%H),小写 hh 才映射12小时(%I)
			format = format.replace("HH24", "%H").replace("hh24", "%H").replace("HH", "%H").replace("hh", "%I")
					.replace("mm", "%m").replace("mi", "%M").replace("MI", "%M").replace("ss", "%S")
					.replace("SS", "%S");
			return "strftime(" + format + "," + FunctionUtils.sqliteDateTextExpr(args[0]) + ")";
		}
		default:
			return super.IGNORE;
		}
	}

	/**
	 * update 2026-9-11 数值格式模型的小数位数:小数点后9/0占位符个数(无小数点返回0),如'999.99'→2、'999'→0, 供
	 * mysql 系/CH 的 CAST AS DECIMAL(20,scale) 数值 to_char 承担
	 */
	private static int numericScale(String format) {
		int dot = format.lastIndexOf('.');
		if (dot < 0) {
			return 0;
		}
		int scale = 0;
		for (int i = dot + 1; i < format.length(); i++) {
			char c = format.charAt(i);
			if (c == '9' || c == '0') {
				scale++;
			}
		}
		return scale;
	}

	/**
	 * update 2026-10-9 数值/日期模型判别:含9或0且无任何日期模型标记(DATE_MODEL_PATTERN)才是数值模型;
	 * 日期格式含字面数字(如'yyyy-MM-dd 00:00:00')不再误判
	 * 
	 * @param format 格式模型串
	 * @return
	 */
	private static boolean isNumericModel(String format) {
		if (format.indexOf('9') < 0 && format.indexOf('0') < 0) {
			return false;
		}
		return !DATE_MODEL_PATTERN.matcher(format).find();
	}

	/*
	 * (non-Javadoc)
	 *
	 * @see org.sagacity.sqltoy.config.function.IFunction#regex()
	 */
	@Override
	public Pattern regex() {
		return regex;
	}
}
