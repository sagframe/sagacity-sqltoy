package org.sagacity.sqltoy.plugins.function.impl;

import java.util.Locale;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.dialect.utils.IoTDBDialectUtils;
import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @project sagacity-sqltoy
 * @description left(str,n)/right(str,n)前缀后缀取串的跨库适配(A方案2026-10-11)。
 *              绝大多数库原生(mysql系含OB/tidb/doris/starrocks/pg系含og族/kingbase/
 *              vastbase/sqlserver/db2/dm/h2/ch/hana均真库实测原生);仅oracle与sqlite
 *              无此二函数,转substr形态(两库substr负起点均自尾部取,probed)。
 * @author zhongxuchen
 * @version v1.0,Date:2026-10-11
 */
public class LeftRight extends IFunction {
	private static Pattern regex = Pattern.compile("(?i)\\W(left|right)\\(");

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
		boolean isLeft = "left".equals(functionName.toLowerCase(Locale.ROOT));
		if (dialect == DBType.IOTDB) {
			// update 2026-12-18 IoTDB 2.0 表模型没有 LEFT/RIGHT 函数(left/right 还是关键字),
			// 用原生 SUBSTRING(1-based) 等价实现;right 的 source/count 都会重复引用,含位置占位符不复制。
			String converted = IoTDBDialectUtils.leftRight(isLeft, args[0], args[1],
					hasPositionalArg(dialect, args[0]) || hasPositionalArg(dialect, args[1]));
			return converted == null ? super.IGNORE : converted;
		}
		// oracle/sqlite无left()/right():substr等效(oracle系字面量日期不涉及,此处为字符串参)
		if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.SQLITE) {
			// update 2026-10-20
			// 真库实测:mysql的left/right(str,0)与负数长度返回空串,而oracle的substr(str,-0)返回整串、
			// substr(str,1,0)返回NULL,sqlite的substr(str,-0)同样返回整串;长度字面量<=0统一转
			// substr(str,1,0)(sqlite得空串,oracle得空值,至少不返回整串);长度表达式RIGHT侧加括号保优先级
			String count = args[1].trim();
			if (count.matches("-?\\d+(\\.\\d+)?") && Double.parseDouble(count) <= 0) {
				return "substr(" + args[0] + ",1,0)";
			}
			if (isLeft) {
				return "substr(" + args[0] + ",1," + count + ")";
			}
			// RIGHT:负起点自尾部取;纯数字裸拼,表达式加括号防 -1+2 被解析成 (-1)+2 而返回整串(真库实测)
			String neg = count.matches("\\d+(\\.\\d+)?") ? count : "(" + count + ")";
			return "substr(" + args[0] + ",-" + neg + ")";
		}
		return super.IGNORE;
	}
}
