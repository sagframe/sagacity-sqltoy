package org.sagacity.sqltoy.plugins.function.impl;

import java.util.Locale;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.dialect.utils.IoTDBDialectUtils;
import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @project sagacity-sqltoy update 2026-10-4 @description
 *          当前日期(不带时间)函数的跨库转换。新增本函数类: 统一口径为「本地时区的今天零点日期」(典型用途 create_time >=
 *          CURRENT_DATE);
 *          覆盖mysql的curdate()/current_date()与标准裸关键字current_date两种源形态。
 *          已知边界:裸关键字位于整条SQL末尾无后继字符时\W不命中(与sysdate同款既有限制,
 *          实际SQL不出现);mysql习惯的current_date()带括号形态(hasArgs区分)剥括号转裸关键字。
 */
public class CurrentDate extends IFunction {

	// \W前缀须涵盖全部分支(裸关键字current_date\W同样要求前导非单词字符),否则匹配自token
	// 中部起始,替换会残留首字母(实测产出cTRUNC/cdate)
	// 已生成的TRUNC(CURRENT_DATE)仅屏蔽裸current_date分支,TRUNC内带括号源函数仍须转换
	private static Pattern regex = Pattern
			.compile("(?i)\\W((curdate|current_date)\\(|(?<!TRUNC\\()current_date(?!\\s*\\()\\W)");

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
		if (dialect == DBType.IOTDB) {
			// update 2026-12-18 IoTDB 2.0.12 不接受 CURRENT_DATE 裸关键字/函数;用 date_bin
			// 以本地日零点为锚点截取 now()(先转 TIMESTAMP,否则 date_bin 的类型检查报错)。
			return IoTDBDialectUtils.currentDate();
		}
		// update 2026-10-4 mysql系两种形态原生(CURDATE()/CURRENT_DATE),同名透传
		if (dialect == DBType.MYSQL || dialect == DBType.MYSQL57 || dialect == DBType.TIDB || dialect == DBType.DORIS
				|| dialect == DBType.STARROCKS) {
			return super.IGNORE;
		}
		// update 2026-10-4 oracle系的CURRENT_DATE带时间部分(会话时区),与「零点日期」口径不一致(同条件在mysql的
		// CURDATE下为今天零点),统一转TRUNC(CURRENT_DATE)截断到零点并保留会话时区
		// (实例/会话时区不一致的部署不受影响)
		if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.DM
				|| dialect == DBType.OCEANBASE) {
			return "TRUNC(CURRENT_DATE)";
		}
		if (dialect == DBType.SQLSERVER) {
			return "CAST(GETDATE() AS date)";
		}
		// update 2026-10-4
		// db2对CURRENT_DATE注册专名透传即可;mysql习惯的curdate转db2惯用的带空格关键字形态CURRENT DATE;
		// update 2026-11-10 current_date()带括号形态(hasArgs)同样转CURRENT DATE(db2无下划线函数形态,
		// 透传报-440 SQLERRMC=CURRENT_DATE;FUNCTION,真库实测)
		if (dialect == DBType.DB2) {
			return ("curdate".equals(functionName.toLowerCase(Locale.ROOT)) || hasArgs) ? "CURRENT DATE" : super.IGNORE;
		}
		// update 2026-10-4
		// sqlite的CURRENT_DATE关键字为UTC墙钟(东八区晚8小时才算「今天」),与Now的localtime策略一致取本地墙钟
		if (dialect == DBType.SQLITE) {
			return "date('now','localtime')";
		}
		if (dialect == DBType.CLICKHOUSE) {
			// CH无裸CURRENT_DATE标识符;curdate()与裸current_date统一转原生today()(Date类型)
			return ("curdate".equals(functionName.toLowerCase(Locale.ROOT)) || !hasArgs) ? "today()" : super.IGNORE;
		}
		// pg系/h2/hana原生支持CURRENT_DATE:同名透传;mysql习惯的curdate()转CURRENT_DATE
		if ("curdate".equals(functionName.toLowerCase(Locale.ROOT))) {
			return "CURRENT_DATE";
		}
		// update 2026-11-10 current_date()带括号形态(仅mysql合法,hasArgs=true区分裸关键字)剥括号转
		// 裸CURRENT_DATE——与curdate()转换口径对齐(消除原实现"curdate转/current_date()不转"的不对称),
		// 裸关键字mysql/标准库双合法
		if (hasArgs) {
			return "CURRENT_DATE";
		}
		return super.IGNORE;
	}
}
