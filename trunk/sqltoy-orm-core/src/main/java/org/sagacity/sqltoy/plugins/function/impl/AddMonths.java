package org.sagacity.sqltoy.plugins.function.impl;

import java.util.regex.Pattern;

import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @project sagacity-sqltoy
 * @description add_months(x,n)月份加减(oracle惯用写法)的跨库适配。oracle系/dm/hana/
 *              openGauss系/kingbase原生透传(月末溢出均钳制到月末,与oracle语义一致);
 *              mysql系转DATE_ADD(x, INTERVAL n
 *              MONTH);sqlserver转DATEADD(month,n,x); vanilla
 *              pg用make_interval(months => n);db2用(x + n MONTHS);
 *              ch用addMonths(x,n);h2用DATEADD('MONTH',n,x)。
 *              响亮放弃(2026-10-11真库探针):sqlite的date修饰符月份加法不钳制月末
 *              (date('2026-01-31','+1 months')得2026-03-03,oracle系为2026-02-28),
 *              静默错值风险故不转换,交由目标库响亮报错(sqlite无add_months函数)。
 * @author zhongxuchen
 * @version v1.0,Date:2026-10-11
 */
public class AddMonths extends IFunction {
	private static Pattern regex = Pattern.compile("(?i)\\Wadd_months\\(");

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
		String base = args[0].trim();
		String cnt = args[1].trim();
		// 原生:oracle/oracle11、dm/hana(真库实测)、openGauss系(og实测原生)、kingbase(实测)
		if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.DM || dialect == DBType.HANA
				|| dialect == DBType.OPENGAUSS || dialect == DBType.GAUSSDB || dialect == DBType.MOGDB
				|| dialect == DBType.VASTBASE || dialect == DBType.OSCAR || dialect == DBType.STARDB
				|| dialect == DBType.KINGBASE || dialect == DBType.HIGHGO) {
			// update 2026-10-11 瀚高:add_months对裸字符串字面量报interval解析错(真库实测),字面量包cast(x as
			// date);列/表达式保持原生透传
			if (dialect == DBType.HIGHGO && !base.equals(FunctionUtils.castLiteralDate(base).trim())) {
				return "add_months(" + FunctionUtils.castLiteralDate(base) + "," + cnt + ")";
			}
			// update 2026-10-11
			// oracle系(含dm/kingbase)对裸字符串字面量按NLS解析报ORA-01861,字面量参数包to_date渲染(真库实测);列/表达式保持原生透传
			if ((dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.DM
					|| dialect == DBType.KINGBASE || dialect == DBType.HIGHGO)
					&& !base.equals(FunctionUtils.oracleDateLiteralExpr(base).trim())) {
				return "add_months(" + FunctionUtils.oracleDateLiteralExpr(base) + "," + cnt + ")";
			}
			return super.IGNORE;
		}
		// update 2026-12-22 mysql/mysql57:纯数字月数包引号(KingbaseES V9 mysql兼容模式要求 INTERVAL 'n' MONTH,
		// 裸数字报语法错;MySQL同样接受字符串字面量)
		// update 2026-12-23 表达式月数:Kingbase mysql模式同样不接受 INTERVAL 后接列/表达式,
		// 改用MySQL/Kingbase均支持的TIMESTAMPADD(MONTH,expr,base),月末钳制语义与DATE_ADD一致(真库实测)
		if (dialect == DBType.MYSQL || dialect == DBType.MYSQL57) {
			if (cnt.matches("[-+]?\\d+(\\.\\d+)?")) {
				return "DATE_ADD(" + base + ", INTERVAL '" + cnt + "' MONTH)";
			}
			// update 2026-12-24 base与cnt均含位置占位符时TIMESTAMPADD(cnt,base)会颠倒绑定顺序:
			// MySQL改用DATE_ADD(base,INTERVAL cnt MONTH)保持源顺序;Kingbase不接受INTERVAL后接占位符,保留源函数
			if (hasPositionalArg(dialect, base) && hasPositionalArg(dialect, cnt)) {
				if (isKingbaseMysql(dialect)) {
					return super.IGNORE;
				}
				return "DATE_ADD(" + base + ", INTERVAL " + cnt + " MONTH)";
			}
			// update 2026-12-24 KingbaseES V9(部分构建)MySQL兼容模式TIMESTAMPADD首参须为字符串字面量
			// (裸MONTH被解析为列名报column "MONTH" does not exist),MySQL要求裸关键字,按真实库类型区分
			String unit = isKingbaseMysql(dialect) ? "'MONTH'" : "MONTH";
			return "TIMESTAMPADD(" + unit + ", " + cnt + ", " + base + ")";
		}
		// mysql系:DATE_ADD(x, INTERVAL n MONTH)(月末钳制语义与oracle一致)
		if (dialect == DBType.TIDB || dialect == DBType.DORIS
				|| dialect == DBType.STARROCKS || dialect == DBType.OCEANBASE) {
			return "DATE_ADD(" + base + ", INTERVAL " + cnt + " MONTH)";
		}
		if (dialect == DBType.SQLSERVER) {
			return "DATEADD(month, " + cnt + ", " + base + ")";
		}
		// vanilla pg:make_interval支持表达式月数(真库实测),date+interval月末钳制同oracle;
		// 字面量基座包::timestamp(裸字符串+interval按interval解析报错,真库实测,与DateAdd同口径)
		if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14) {
			return "(" + FunctionUtils.castTimestampParam(FunctionUtils.castLiteralTimestamp(base))
					+ " + make_interval(months => " + cnt + "))";
		}
		if (dialect == DBType.DB2) {
			// DB2 在预编译阶段要求日期运算的基座类型，JDBC 绑定值无法补足该信息。
			base = FunctionUtils.castTimestampArg(base);
			// db2 labeled-duration:不画蛇添足,选绝对认可的写法——
			// ① 符号归一(负负得正):纯数字带符号折入运算符,负数转减法 x-1 MONTHS,杜绝 x+(-1)/x--1;
			// ② 括号内仅一个数字/占位符则裸拼不加括号(多余括号在 Kingbase mysql 模式会报错,DateAdd:117 真库实证);
			// ③ 仅含运算符的表达式加括号防 x+1+2 MONTHS 被解析成 (x+1)+2 MONTHS(真库实测静默错值)
			String mag = cnt;
			boolean neg = false;
			if (cnt.matches("[-+]\\d+(\\.\\d+)?")) {
				neg = cnt.startsWith("-");
				mag = cnt.substring(1);
			}
			if (mag.matches("\\d+(\\.\\d+)?")) {
				return "(" + base + (neg ? " - " : " + ") + mag + " MONTHS)";
			}
			// 单个占位符(位置?/命名:name)裸拼,不加多余括号
			if (cnt.equals("?") || cnt.matches(":\\w+")) {
				return "(" + base + " + " + cnt + " MONTHS)";
			}
			return "(" + base + " + (" + cnt + ") MONTHS)";
		}
		if (dialect == DBType.CLICKHOUSE) {
			return "addMonths(" + base + "," + cnt + ")";
		}
		if (dialect == DBType.H2) {
			return "DATEADD('MONTH', " + cnt + ", " + FunctionUtils.castTimestampParam(base) + ")";
		}
		// sqlite:月份修饰符不钳制月末(实测2026-01-31+1月=2026-03-03),不转换响亮保留
		return super.IGNORE;
	}
}
