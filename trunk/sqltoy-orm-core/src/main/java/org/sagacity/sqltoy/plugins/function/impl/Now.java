package org.sagacity.sqltoy.plugins.function.impl;

import java.util.regex.Pattern;

import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @project sagacity-sqltoy
 * @description 不同数据库当前系统时间获取方式
 * @author zhongxuchen
 * @version v1.0,Date:2013-03-25
 */
public class Now extends IFunction {
	// update 2026-10-11
	// 补current_timestamp关键字源拼写(标准SQL写法,pg/oracle/hana/db2用户惯用),带括号fsp形态与裸关键字双形态;
	// sqlite的CURRENT_TIMESTAMP为UTC墙钟(东八区差8小时)须转本地
	private static Pattern regex = Pattern.compile(
			"(?i)\\W(((now|getdate|sysdate|systimestamp|current_timestamp)\\()|(sysdate|systimestamp|current_timestamp)(?!\\s*\\()\\W)");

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
		String funLow = functionName.toLowerCase(java.util.Locale.ROOT);
		if (dialect == DBType.IOTDB) {
			// update 2026-12-18 IoTDB 2.0.12 只接受 now(),不接受 current_timestamp/
			// current_date/current_time/sysdate/getdate 等裸关键字或函数拼写。
			// now(fsp) 的精度参数会被丢弃;若实参是占位符,丢弃占位符会改变 JDBC 参数
			// 数量并使后续参数错位,此时保留原 SQL 交目标库明确拒绝。
			if (args != null) {
				for (String arg : args) {
					if (hasPositionalArg(dialect, arg) || isNamedParameter(arg) || arg.contains("#[")) {
						return super.IGNORE;
					}
				}
			}
			return "now()";
		}
		// update 2026-10-11
		// current_timestamp在sqlite为UTC墙钟,与datetime(now)的localtime策略统一转本地;
		// 其余库走下方既有分支(mysql系now()等价改名/oracle系sysdate等价/pg的now()/db2的CURRENT
		// TIMESTAMP等均为该库原生等价物)
		if ("current_timestamp".equals(funLow) && dialect == DBType.SQLITE) {
			return "datetime('now','localtime')";
		}
		// CURRENT关键字承担(无括号形态,真库探针2026-10-12)

		// update 2026-10-4
		// 补oracle源形态systimestamp(带小数秒,可带精度参数):oracle系原生透传(返回sysdate会丢精度;
		// 裸形态正则带\W后缀,IGNORE会重复其空白字符,须返回同名文本);其余库走下方now()同路径分派(fsp/精度参数mysql系保留,其余库不带)
		if ("systimestamp".equals(funLow) && (dialect == DBType.ORACLE || dialect == DBType.OCEANBASE
				|| dialect == DBType.DM || dialect == DBType.ORACLE11)) {
			return functionName;
		}
		// mysql系now(fsp)支持小数秒精度参数,保留
		if (dialect == DBType.MYSQL || dialect == DBType.TIDB || dialect == DBType.MYSQL57 || dialect == DBType.DORIS
				|| dialect == DBType.STARROCKS) {
			return wrapArgs("now", args);
		}
		// update 2026-9-14
		// 其余支持now()的库不带fsp参数(mysql特有的now(6)转到这些库需丢弃参数,否则语法非法);补KINGBASE(KingbaseES基于PG,函数语法归PG系)
		if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.GAUSSDB
				|| dialect == DBType.OPENGAUSS || dialect == DBType.MOGDB || dialect == DBType.STARDB
				|| dialect == DBType.OSCAR || dialect == DBType.VASTBASE || dialect == DBType.H2
				|| dialect == DBType.CLICKHOUSE || dialect == DBType.KINGBASE || dialect == DBType.HIGHGO) {
			return "now()";
		}
		if (dialect == DBType.ORACLE || dialect == DBType.OCEANBASE || dialect == DBType.DM
				|| dialect == DBType.ORACLE11) {
			// current_timestamp是标准TIMESTAMP WITH TIME ZONE语义,不能退化为sysdate(丢时区/小数秒);
			// now()/sysdate/getdate等源才按oracle习惯转sysdate
			if ("current_timestamp".equals(funLow)) {
				return (args == null || args.length == 0) ? "CURRENT_TIMESTAMP" : wrapArgs("CURRENT_TIMESTAMP", args);
			}
			// (H2在now()分支已处理,此处不再重复)
			return "sysdate";
		}
		if (dialect == DBType.SQLSERVER) {
			// update 2026-9-15 getdate()不接受精度参数(now(6)的fsp带过去报"getdate function requires 0
			// argument(s)"),sqlserver精度形态用sysdatetime()承担
			if (args != null && args.length > 0) {
				return "sysdatetime()";
			}
			return wrapArgs("getdate", args);
		}
		// update 2026-9-5
		// 补充DB2/sqlite(此前sysdate/now/getdate在目标原样输出,DB2无这些函数,sqlite用CURRENT_TIMESTAMP)
		if (dialect == DBType.DB2) {
			return "CURRENT TIMESTAMP";
		}
		if (dialect == DBType.SQLITE) {
			// update 2026-10-4
			// CURRENT_TIMESTAMP为UTC墙钟(东八区差8小时),与sqliteDateTextExpr已确立的'localtime'策略统一,取本地墙钟
			return "datetime('now','localtime')";
		}
		// 2026-9-11 hana无now()/sysdate/getdate函数,取标准CURRENT_TIMESTAMP
		if (dialect == DBType.HANA) {
			return "CURRENT_TIMESTAMP";
		}
		return super.IGNORE;
	}
}
