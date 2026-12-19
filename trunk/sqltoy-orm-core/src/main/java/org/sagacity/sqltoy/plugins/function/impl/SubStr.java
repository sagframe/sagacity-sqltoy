package org.sagacity.sqltoy.plugins.function.impl;

import java.util.regex.Pattern;

import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @project sagacity-sqltoy
 * @description 不同数据库substr函数的转化
 * @author zhongxuchen
 * @version v1.0,Date:2013-03-21
 */
public class SubStr extends IFunction {
	// update 2026-10-11 补mid源拼写(mysql的同义词写法,语义与substring完全一致)
	private static Pattern regex = Pattern.compile("(?i)\\W(substr|substring|mid)\\(");

	/**
	 * 本身就支持substr的数据库
	 */
	@Override
	public String dialects() {
		return ALL;
	}

	/**
	 * 匹配substr(xx，xx)函数的正则表达式
	 */
	@Override
	public Pattern regex() {
		return regex;
	}

	/**
	 * 针对不同数据库对如：substr(arg1,arg2,arg3)进行转换，框架自动将arg1和arg2等参数作为数组传进来
	 */
	@Override
	public String wrap(int dialect, String functionName, boolean hasArgs, String... args) {
		// 单参substr为非法SQL(各库 substr 至少两参),原样保留交目标库报错,
		// 不能在这里访问args[1]抛ArrayIndexOutOfBoundsException打断SQL解析
		if (args == null || args.length < 2) {
			return super.IGNORE;
		}
		// update 2026-10-20 起点0按"从开头截取"统一:当前接管的SQL方言substr首位均为1
		// (mysql的0是空串特例/oracle的0当1/pg与sqlserver的0少取1个/db2的0非法),
		// 字面量0(含+0/-0/00)统一归一为1;未来若接入真正的0-based方言,在首位映射处调整
		boolean zeroStart = false;
		if (args.length > 1) {
			String zeroStartArg = args[1].trim();
			if (zeroStartArg.matches("[+-]?0+(\\.0+)?")) {
				args[1] = "1";
				zeroStart = true;
			}
		}
		if (dialect == DBType.IOTDB) {
			// update 2026-12-18 IoTDB 2.0 表模型原生函数为 SUBSTRING(1-based),没有 SUBSTR/MID;
			// 非负起点可安全换名。负起点与 IoTDB substring 原生语义(返回整串)和 MySQL 末 n 位
			// 口径不同,本轮不接管,保留原语句避免静默错值。
			if (args.length > 3) {
				return super.IGNORE;
			}
			String start = args[1].trim();
			if (start.startsWith("-") && start.substring(1).matches("\\d+")) {
				return super.IGNORE;
			}
			return wrapArgs("substring", args);
		}
		// update 2026-9-14 (真库实测语法错),归下方substr族(原生SUBSTR)
		// 补KINGBASE(KingbaseES基于PG,函数语法归PG系)
		if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.GAUSSDB
				|| dialect == DBType.OPENGAUSS || dialect == DBType.MOGDB || dialect == DBType.VASTBASE
				|| dialect == DBType.SQLSERVER || dialect == DBType.H2 || dialect == DBType.STARDB
				|| dialect == DBType.OSCAR || dialect == DBType.KINGBASE || dialect == DBType.HIGHGO) {
			// update 2026-10-4 负起点字面量(mysql惯用substr(s,-n)取末n位)统一处理:
			// 两参转RIGHT(s,n);三参转case守卫形态(start=串长-n+1,串长不足n时取1,mysql语义)。
			// 原仅sqlserver两参做了RIGHT,pg系substring(s,-n)按"串首之前偏移"返回整串静默错值。
			// 表达式起点无法判断正负,原样保留交由目标库响亮报错
			String start = args[1].trim();
			if (start.startsWith("-") && start.substring(1).matches("\\d+")) {
				String n = start.substring(1);
				// sqlserver无length函数(为len),pg系/h2为length
				String lenFn = (dialect == DBType.SQLSERVER) ? "len" : "length";
				// update 2026-10-9 对齐mysql负起点契约:|n|超过串长时起点<1返回空串(原两参
				// RIGHT短串返回整串、三参守卫短串分支返回substring(s,1,len),均与mysql的''
				// 偏离且静默错值)
				if (args.length == 2) {
					return "case when " + lenFn + "(" + args[0] + ")>=" + n + " then RIGHT(" + args[0] + "," + n
							+ ") else '' end";
				}
				return "case when " + lenFn + "(" + args[0] + ")<" + n + " then '' else substring(" + args[0] + ","
						+ lenFn + "(" + args[0] + ")-" + n + "+1," + args[2] + ") end";
			}
			if (dialect == DBType.SQLSERVER && args.length == 2) {
				// update 2026-9-5 mysql惯用负数起点(substr(s,-2)=末2位):
				// sqlserver substring负起点语义不同,字面量负数转RIGHT(表达式无法判断,原样处理)
				return "substring(" + args[0] + "," + args[1] + ",len(" + args[0] + "))";
			}
			return wrapArgs("substring", args);
		}
		if (dialect == DBType.DB2) {
			// 负起点字面量转 RIGHT/CASE 守卫；起点0已在入口归一为1
			String start = args[1].trim();
			if (args.length == 2 && start.startsWith("-") && start.substring(1).matches("\\d+")) {
				// update 2026-10-9 同pg系:|n|超串长时mysql返回空串,RIGHT短串返回整串须守卫
				String n = start.substring(1);
				return "case when length(" + args[0] + ")>=" + n + " then RIGHT(" + args[0] + "," + n + ") else '' end";
			}
			// DB2 substr 长度越界报 SQL0138，需 CASE 守卫
			if (args.length == 3) {
				if (isDb2Guard(args[0], args[1]) || isDb2Guard(args[0], args[2])) {
					return wrapArgs("substr", args);
				}
				return "substr(" + args[0] + "," + args[1] + ",case when length(" + args[0] + ")<(" + args[1]
						+ ") then 0 else least(" + args[2] + ",length(" + args[0] + ")-(" + args[1] + ")+1) end)";
			}
			return "substr(" + args[0] + ",case when length(" + args[0] + ")<(" + args[1] + ") then 0 else " + args[1]
					+ " end,case when length(" + args[0] + ")<(" + args[1] + ") then 0 else length(" + args[0] + ")-("
					+ args[1] + ")+1 end)";
		}
		if (dialect == DBType.MYSQL || dialect == DBType.ORACLE || dialect == DBType.TIDB || dialect == DBType.DM
				|| dialect == DBType.OCEANBASE || dialect == DBType.ORACLE11 || dialect == DBType.DORIS
				|| dialect == DBType.STARROCKS) {
			return wrapArgs("substr", args);
		}
		// update 2026-10-4 表示不做修改
		// hana的substr负起点为pg语义(真库实测substr('abcdef',-2)='abcdef'
		// 返回整串、substr('abcdef',-2,1)='a',与mysql取末n位/起点串长-n+1不兼容,静默错值),
		// 负起点字面量转RIGHT/CASE守卫(形态与substring分支一致);非负起点的substr为hana原生
		// (SUBSTRING别名),保持透传
		if (dialect == DBType.HANA) {
			String start = args[1].trim();
			if (start.startsWith("-") && start.substring(1).matches("\\d+")) {
				String n = start.substring(1);
				// update 2026-10-9 同pg系:|n|超串长时mysql返回空串,守卫短串分支
				if (args.length == 2) {
					return "case when length(" + args[0] + ")>=" + n + " then RIGHT(" + args[0] + "," + n
							+ ") else '' end";
				}
				return "case when length(" + args[0] + ")<" + n + " then '' else substring(" + args[0] + ",length("
						+ args[0] + ")-" + n + "+1," + args[2] + ") end";
			}
			// update 2026-10-11 hana原生形态为substr/substring,无mid():非substr拼写换名为substr
			// (mid/substring写法透传会报函数不存在)
			if (zeroStart || !"substr".equals(functionName.toLowerCase(java.util.Locale.ROOT))) {
				return wrapArgs("substr", args);
			}
			return super.IGNORE;
		}
		// update 2026-10-20 sqlite原生substr无mid别名(真库实测no such function: mid),
		// 非substr拼写统一换名为substr(负起点/substring三参语义与mysql一致)
		if (dialect == DBType.SQLITE) {
			if (args.length > 3) {
				return super.IGNORE;
			}
			// SQLite 原生 substr，保留原拼写并使用已完成适配的内层参数。
			String name = zeroStart || !"substr".equalsIgnoreCase(functionName) ? "substr" : functionName;
			return wrapArgs(name, args);
		}
		// 其余原生支持substr的方言(ch等):起点0归一后必须回写SQL(直接IGNORE会丢弃args修改)
		if (zeroStart) {
			return wrapArgs(functionName, args);
		}
		return super.IGNORE;
	}

	/**
	 * 是否存在参数，如：oracle中的sysdate 就不是一个函数模式
	 */
	public boolean hasArgs() {
		return true;
	}

	private static boolean isDb2Guard(String base, String arg) {
		String text = arg.trim();
		return text.endsWith(" end") && (text.startsWith("case when char_length(" + base + ")<(")
				|| text.startsWith("case when length(" + base + ")<("));
	}

}
