package org.sagacity.sqltoy.plugins.function.impl;

import java.util.Locale;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @author zhongxuchen
 * @version v1.0,Date:2013-04-12
 * @project sagacity-sqltoy
 * @description 数据库判断空的处理逻辑函数转换
 * @modify Date:2013-04-12 填写修改说明
 */
public class Nvl extends IFunction {

	private static Pattern regex = Pattern.compile("(?i)\\W(nvl2|nvl|isnull|ifnull)\\(");

	/*
	 * (non-Javadoc)
	 *
	 * @see org.sagacity.sqltoy.config.function.IFunction#dialects()
	 */
	@Override
	public String dialects() {
		return ALL;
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

	/*
	 * (non-Javadoc)
	 *
	 * @see org.sagacity.sqltoy.config.function.IFunction#wrap(int,
	 * java.lang.String[])
	 */
	@Override
	public String wrap(int dialect, String functionName, boolean hasArgs, String... args) {
		if (args == null || args.length == 0) {
			return super.IGNORE;
		}
		String funLow = functionName.toLowerCase(Locale.ROOT);
		// update 2026-10-4 补oracle源nvl2(a,b,c):非oracle系转case
		// when判非空取b否则c(语义无损),oracle系原生透传;参数个数非3属误用,原样保留响亮报错
		if ("nvl2".equals(funLow)) {
			if (args.length != 3) {
				return super.IGNORE;
			}
			if (dialect == DBType.ORACLE || dialect == DBType.DM || dialect == DBType.OCEANBASE
					|| dialect == DBType.ORACLE11) {
				// nvl2 为原生函数，保留调用并使用已完成适配的内层参数。
				return wrapArgs(functionName, args);
			}
			return "case when " + args[0] + " is not null then " + args[1] + " else " + args[2] + " end";
		}
		// update 2026-10-4
		// 单参判空:mysql的isnull(expr)为判空语义返回0/1(唯一合法单参形态);原映射生成nvl(x)/coalesce(x)/ifnull(x)均要求>=2参,目标库报参数个数错
		if (args.length == 1) {
			return "case when " + args[0] + " is null then 1 else 0 end";
		}
		if (dialect == DBType.SQLSERVER) {
			return wrapArgs("isnull", args);
		}
		// update 2026-9-14
		// 补CLICKHOUSE(原生coalesce,此前落IGNORE原样输出nvl报函数不存在);补KINGBASE(KingbaseES基于PG,函数语法归PG系)
		if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.DB2
				|| dialect == DBType.OPENGAUSS || dialect == DBType.STARDB || dialect == DBType.OSCAR
				|| dialect == DBType.GAUSSDB || dialect == DBType.MOGDB || dialect == DBType.VASTBASE
				|| dialect == DBType.H2 || dialect == DBType.CLICKHOUSE || dialect == DBType.KINGBASE
				|| dialect == DBType.HIGHGO || dialect == DBType.IOTDB) {
			return wrapArgs("coalesce", args);
		}
		if (dialect == DBType.MYSQL || dialect == DBType.TIDB || dialect == DBType.MYSQL57 || dialect == DBType.DORIS
				|| dialect == DBType.STARROCKS) {
			// (单参已在上方统一判空处理,此处恒为2参)
			return wrapArgs("ifnull", args);
		}
		// update 2026-9-11 补hana(SPS08实测无NVL函数,报invalid name of function or procedure:
		// NVL;IFNULL/COALESCE原生支持,ifnull对geometry类型同样可行)
		if (dialect == DBType.SQLITE || dialect == DBType.HANA) {
			return wrapArgs("ifnull", args);
		}
		if (dialect == DBType.ORACLE || dialect == DBType.DM || dialect == DBType.OCEANBASE
				|| dialect == DBType.ORACLE11) {
			String nvlInner = wrapArgs("nvl", args);
			return nvlInner;
		}
		// (H2已在coalesce分支处理,此处原重复分支已移除)
		return super.IGNORE;
	}

}
