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
				// update 2026-12-23 PostgreSQL系/SQLServer/H2负起点统一为:
				// 2参 case when len(s)<n then '' else RIGHT(s,n) end;
				// 3参 substring(同款case,1,m) —— 先取末尾n位再截前m位,且m为NULL时短串分支也经
				// substring(...,1,NULL)返回NULL(与原正向>=条件/短串直接''相比保留MySQL NULL语义)。
				// 字符串/长度实参含字面位置?时不能重复引用实参(会复制?破坏JDBC按位绑定),也不能IGNORE
				// 透传(PG系/SQLServer原生负起点与MySQL取末n位语义不同,会静默错值),改用单行values标量
				// 子查询让被截串只求值一次;仅长度参数含?时被截串重复引用是安全的,保持内联CASE即可,
				// 否则(values (name,?))在H2的相关标量子查询派生表中无法引用外层name(Column "NAME" not found)。
				// 被截串含?而长度为列/表达式时只把args[0]放进values,长度保留在查询表达式内,避免把外层列
				// 放进派生表;两者都含?时仍按原实参顺序一起放进values,保持占位符绑定次序。
				boolean positionalBase = hasPositionalArg(dialect, args[0]);
				boolean positionalLength = args.length > 2 && hasPositionalArg(dialect, args[2]);
				if (args.length == 2) {
					if (positionalBase) {
						return selectFromArgumentValues(
								"case when " + lenFn + "(s)<" + n + " then '' else RIGHT(s," + n + ") end",
								new String[] { args[0] }, "s");
					}
					return "case when " + lenFn + "(" + args[0] + ")<" + n + " then '' else RIGHT(" + args[0] + "," + n
							+ ") end";
				}
				if (positionalBase && positionalLength) {
					return selectFromArgumentValues(
							"substring(case when " + lenFn + "(s)<" + n + " then '' else RIGHT(s," + n + ") end,1,m)",
							new String[] { args[0], args[2] }, "s", "m");
				}
				if (positionalBase) {
					return selectFromArgumentValues("substring(case when " + lenFn + "(s)<" + n
							+ " then '' else RIGHT(s," + n + ") end,1," + args[2] + ")", new String[] { args[0] }, "s");
				}
				return "substring(case when " + lenFn + "(" + args[0] + ")<" + n + " then '' else RIGHT(" + args[0]
						+ "," + n + ") end,1," + args[2] + ")";
			}
			if (dialect == DBType.SQLSERVER && args.length == 2) {
				// update 2026-12-23
				// SQLServer两参substr转三参substring(s,n,2147483647):substring长度参数为int,
				// int上限常量表达"从n到末尾"(2025真库实测varchar(max)20000->19999,与len(s)等价不截断;>int上限溢出),
				// 三参全版本2008+恒支持。原len(s)形态二次引用args[0]致?串复制(substr(?,2)1->2、substr(?,?)2->3),
				// 常量长度不引用args[0],无守卫无复制
				return "substring(" + args[0] + "," + args[1] + ",2147483647)";
			}
			return wrapArgs("substring", args);
		}
		if (dialect == DBType.DB2) {
			// update 2026-12-23 含位置参数?时原生透传:下方CASE/least越界守卫会多次引用实参,位置?被复制
			// 会破坏JDBC按位绑定(substr(name,?,?)原2个?变4个)。substr本为DB2原生函数,含?直接透传绑定即正确,
			// 字面量参数才走越界守卫——修复?复制缺陷,无需事后数?回退守卫
			if (hasPositionalArg(dialect, args[0]) || hasPositionalArg(dialect, args[1])
					|| (args.length > 2 && hasPositionalArg(dialect, args[2]))) {
				return wrapArgs("substr", args);
			}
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
		// update 2026-12-22 mysql/mysql57负起点字面量显式转RIGHT/CASE守卫:
		// KingbaseES V9 mysql兼容模式虽然接受substr(s,-n)语法但按PG语义返回整串(静默错值);
		// case+char_length+RIGHT在MySQL与Kingbase mysql模式语义一致(LEFT(RIGHT(s,n),len)承担三参,
		// 避免Kingbase mysql模式对substring(s,length(s)-n+1,len)计算型起点返回空串的问题)
		if (dialect == DBType.MYSQL || dialect == DBType.MYSQL57) {
			String start = args[1].trim();
			if (start.startsWith("-") && start.substring(1).matches("\\d+")) {
				String n = start.substring(1);
				// update 2026-12-23 前置判断替代"建CASE→数?→回退":CASE仅重复引用args[0](char_length/RIGHT),
				// args[0]含位置?即原生透传(mysql substr原生,绑定正确);args[2]长度仅出现一次可安全转换。
				// 行为与原countPositionalArgs守卫等价(仅args[0]被复制),去掉先建产物再数?的绕弯
				if (hasPositionalArg(dialect, args[0])) {
					return super.IGNORE;
				}
				String converted;
				if (args.length == 2) {
					// 反向条件:入参NULL时WHEN条件未知走ELSE的RIGHT(NULL,n)返回NULL,保留MySQL原生NULL语义
					// (正向>=写法会落ELSE ''把NULL静默改为空串)
					converted = "case when char_length(" + args[0] + ")<" + n + " then '' else RIGHT(" + args[0] + ","
							+ n + ") end";
				} else if (args.length == 3) {
					// LEFT(...,len)放外层:短串分支也经过len,长度参数为NULL时仍返回NULL
					// (若短串分支直接返回''则会把substr('abc',-5,NULL)的NULL语义改成空串)
					converted = "LEFT(case when char_length(" + args[0] + ")<" + n + " then '' else RIGHT(" + args[0]
							+ "," + n + ") end," + args[2] + ")";
				} else {
					return super.IGNORE;
				}
				return converted;
			}
			return wrapArgs("substr", args);
		}
		if (dialect == DBType.ORACLE || dialect == DBType.TIDB || dialect == DBType.DM || dialect == DBType.OCEANBASE
				|| dialect == DBType.ORACLE11 || dialect == DBType.DORIS || dialect == DBType.STARROCKS) {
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
				// update 2026-12-23 同pg系单绑定修复?复制:HANA不支持VALUES派生表(真库syntax error near
				// "values"),改用select派生表(select ? as s from dummy)让实参只求值一次、?数量不变;
				// 非位置实参(列/字面量/命名参数)保持无子查询CASE。反向条件<n保NULL语义(NULL时WHEN未知
				// 走ELSE的RIGHT(NULL,n)=NULL,与mysql一致;原正向>=会把NULL静默改空串)
				// 与PG系同口径:仅被截串含?才需要单绑定;只有长度参数含?时被截串重复引用无?复制风险,
				// 继续内联CASE,避免HANA相关子查询派生表引用外层列/把长度列放入派生表的类型问题。
				boolean positionalBase = hasPositionalArg(dialect, args[0]);
				boolean positionalLength = args.length > 2 && hasPositionalArg(dialect, args[2]);
				if (args.length == 2) {
					if (positionalBase) {
						return hanaSingleBind("case when length(s)<" + n + " then '' else RIGHT(s," + n + ") end",
								new String[] { args[0] }, "s");
					}
					// 非位置实参保持既有守卫形态(不改动,避免影响固化契约)
					return "case when length(" + args[0] + ")>=" + n + " then RIGHT(" + args[0] + "," + n
							+ ") else '' end";
				}
				if (positionalBase && positionalLength) {
					return hanaSingleBind(
							"substring(case when length(s)<" + n + " then '' else RIGHT(s," + n + ") end,1,m)",
							new String[] { args[0], args[2] }, "s", "m");
				}
				if (positionalBase) {
					return hanaSingleBind("substring(case when length(s)<" + n + " then '' else RIGHT(s," + n
							+ ") end,1," + args[2] + ")", new String[] { args[0] }, "s");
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

	/**
	 * HANA 单绑定:不支持 VALUES 派生表,用 select 派生表(from dummy)让源实参各出现一次,
	 * 表达式引用列别名(s/m),?数量不变。HANA 派生表可省外层别名(列名取自内层 select 别名,真库实测)。
	 */
	private static String hanaSingleBind(String expression, String[] args, String... columns) {
		StringBuilder inner = new StringBuilder();
		for (int i = 0; i < args.length; i++) {
			if (i > 0) {
				inner.append(", ");
			}
			inner.append(args[i]).append(" as ").append(columns[i]);
		}
		return "(select " + expression + " from (select " + inner + " from dummy))";
	}

	private static boolean isDb2Guard(String base, String arg) {
		String text = arg.trim();
		return text.endsWith(" end") && (text.startsWith("case when char_length(" + base + ")<(")
				|| text.startsWith("case when length(" + base + ")<("));
	}

}
