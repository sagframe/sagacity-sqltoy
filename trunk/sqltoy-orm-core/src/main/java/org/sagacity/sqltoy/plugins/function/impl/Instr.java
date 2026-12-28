package org.sagacity.sqltoy.plugins.function.impl;

import java.util.Locale;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @project sagacity-sqltoy
 * @description 针对不同数据库字符串indexOf 函数的不同用法转换
 * @author zhongxuchen
 * @version v1.0,Date:2013-03-21
 */
public class Instr extends IFunction {
	private static Pattern regex = Pattern.compile("(?i)\\W(instr|charindex|position|strpos|locate|posstr)\\(");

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
		String[] realArgs;
		String funLow = functionName.toLowerCase(Locale.ROOT);
		// update 2026-12-10 参数个数防御:instr/charindex/locate/strpos/posstr至少两参,单参属非法写法
		// (或标识符定义被误识别),原样保留交目标库报错,不得越界访问realArgs[1];
		// position为"sub in str"单参形态,由下方splitPositionArgs单独处理
		if (!"position".equals(funLow) && args.length < 2) {
			return super.IGNORE;
		}
		if ("position".equals(funLow)) {
			// position(needle in haystack):按引号/括号感知定位第一个顶层" in ",
			// 规避字面量或子表达式内的" in "把参数切坏
			realArgs = splitPositionArgs(args[0]);
			if (realArgs == null) {
				return super.IGNORE;
			}
		} else {
			realArgs = args;
		}
		if (dialect == DBType.IOTDB) {
			// update 2026-12-18 IoTDB 2.0 表模型原生只有 STRPOS(字符串,子串),没有 INSTR/LOCATE/
			// CHARINDEX;STRPOS/POSSTR/INSTR 为 haystack-first,LOCATE/CHARINDEX/POSITION 为
			// needle-first。仅两参形态有明确等价物,起始位/occurrence 保持原样交目标库报错。
			if (realArgs.length != 2) {
				return super.IGNORE;
			}
			if ("locate".equals(funLow) || "charindex".equals(funLow) || "position".equals(funLow)) {
				return wrapArgs("strpos", realArgs[1], realArgs[0]);
			}
			return wrapArgs("strpos", realArgs[0], realArgs[1]);
		}
		// update 2026-10-20 四参 instr(str,sub,pos,occurrence) 分三类处理:
		// ①原生四参库(oracle/dm/db2/h2/hana)透传,由下方既有分支处理;
		// ②有 REGEXP_INSTR
		// 的库直接套用(sqlserver2025/mysql8+/oceanbase/pg15+/opengauss/gaussdb),
		// 注意第二参按目标库正则表达式解释;
		// ③其余无简单四参等价物的库(mysql57/tidb/doris/starrocks/pg14/sqlite/clickhouse/kingbase等)
		// 原样输出,交目标库响亮报错,不静默错值
		if ("instr".equals(funLow) && realArgs.length == 4) {
			if (dialect == DBType.SQLSERVER || dialect == DBType.MYSQL || dialect == DBType.OCEANBASE) {
				return "REGEXP_INSTR(" + realArgs[0] + "," + realArgs[1] + "," + realArgs[2] + "," + realArgs[3] + ")";
			}
			if (dialect == DBType.POSTGRESQL || dialect == DBType.OPENGAUSS || dialect == DBType.GAUSSDB) {
				return "regexp_instr(" + realArgs[0] + "," + realArgs[1] + "," + realArgs[2] + "," + realArgs[3] + ")";
			}
		}
		// update 2026-10-4 补 strpos 源函数:strpos(str,sub) 为 pg 系原生写法,参数序与 instr
		// 一致(haystack在前),
		// pg系/clickhouse原生支持直接透传;其余库无strpos(instr可原生透传而 strpos不能,须显式转换),
		// 2参形态按instr同序映射:charindex与db2的locate须对调参数,hana的locate同序,其余instr系库直接换名;
		// >2参为CH的start_pos/occurrence扩展,其余库无对应形态,原样保留交由目标库报错

		// update 2026-10-11 补 locate 源函数(mysql与db2用户写法):needle-first
		// 参数序(needle,haystack[,pos])。
		// mysql系与db2原生同名同序透传;hana的locate虽原生但参数序相反(haystack在前),
		// 同名异序无法辨源,按本框架mysql源惯例统一按mysql序转换(类注释已声明);
		// posstr为DB2原生haystack-first语义,不能与locate同组,见下方strpos分支
		if ("locate".equals(funLow)) {
			if (dialect == DBType.MYSQL || dialect == DBType.MYSQL57 || dialect == DBType.TIDB
					|| dialect == DBType.DORIS || dialect == DBType.STARROCKS || dialect == DBType.DB2) {
				return super.IGNORE;
			}
			if (realArgs.length > 3) {
				return super.IGNORE;
			}
			// needle-first源:sub=realArgs[0], str=realArgs[1], pos=realArgs[2]
			if (dialect == DBType.SQLSERVER) {
				return "charindex(" + realArgs[0] + "," + realArgs[1] + ((realArgs.length > 2) ? "," + realArgs[2] : "")
						+ ")";
			}
			if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.DM
					|| dialect == DBType.OCEANBASE) {
				if (swapsPositionalArgs(dialect, realArgs)) {
					return nestedOrdered(dialect, realArgs,
							"instr(sqltoy_arg1, sqltoy_arg0" + (realArgs.length > 2 ? ", sqltoy_arg2" : "") + ")");
				}
				return "instr(" + realArgs[1] + "," + realArgs[0] + ((realArgs.length > 2) ? "," + realArgs[2] : "")
						+ ")";
			}
			if (dialect == DBType.HANA) {
				if (swapsPositionalArgs(dialect, realArgs)) {
					return nestedOrdered(dialect, realArgs,
							"locate(sqltoy_arg1, sqltoy_arg0" + (realArgs.length > 2 ? ", sqltoy_arg2" : "") + ")");
				}
				if (realArgs.length > 2) {
					return "locate(" + realArgs[1] + "," + realArgs[0] + "," + realArgs[2] + ")";
				}
				return "locate(" + realArgs[1] + "," + realArgs[0] + ")";
			}
			if (dialect == DBType.SQLITE && realArgs.length == 2) {
				if (swapsPositionalArgs(dialect, realArgs)) {
					return nestedOrdered(dialect, realArgs, "instr(sqltoy_arg1, sqltoy_arg0)");
				}
				return "instr(" + realArgs[1] + "," + realArgs[0] + ")";
			}
			if (dialect == DBType.CLICKHOUSE && realArgs.length == 2) {
				if (swapsPositionalArgs(dialect, realArgs)) {
					return nestedOrdered(dialect, realArgs, "position(sqltoy_arg1, sqltoy_arg0)");
				}
				return "position(" + realArgs[1] + "," + realArgs[0] + ")";
			}
			// pg系2参:position(needle in haystack);3参无对应形态响亮保留
			if ((dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.GAUSSDB
					|| dialect == DBType.OPENGAUSS || dialect == DBType.OSCAR || dialect == DBType.STARDB
					|| dialect == DBType.MOGDB || dialect == DBType.VASTBASE || dialect == DBType.KINGBASE
					|| dialect == DBType.HIGHGO) && realArgs.length == 2) {
				return "position(" + realArgs[0] + " in " + realArgs[1] + ")";
			}
			return super.IGNORE;
		}
		if ("strpos".equals(funLow) || "posstr".equals(funLow)) {
			// update 2026-10-11
			// strpos与DB2的posstr均为haystack-first:strpos(str,sub)/posstr(source,search)。
			// 总扫真库实测:CH无strpos函数,走下方position(haystack,needle)同序转换
			if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.GAUSSDB
					|| dialect == DBType.OPENGAUSS || dialect == DBType.OSCAR || dialect == DBType.STARDB
					|| dialect == DBType.MOGDB || dialect == DBType.VASTBASE || dialect == DBType.KINGBASE
					|| dialect == DBType.HIGHGO) {
				// pg系原生strpos直接透传;DB2的posstr在PG无同名函数,按标准position改写
				if ("strpos".equals(funLow)) {
					return super.IGNORE;
				}
				return swapsPositionalArgs(dialect, realArgs) ? wrapArgs("strpos", realArgs)
						: "position(" + realArgs[1] + " in " + realArgs[0] + ")";
			}
			if (realArgs.length > 2) {
				return super.IGNORE;
			}
			if (dialect == DBType.SQLSERVER) {
				return sqlServerCharIndex(realArgs);
			}
			if (dialect == DBType.DB2) {
				// DB2原生posstr直接透传;strpos源转locate(needle,haystack)
				if ("posstr".equals(funLow)) {
					return super.IGNORE;
				}
				return db2Locate(realArgs);
			}
			if (dialect == DBType.HANA) {
				return "locate(" + realArgs[0] + "," + realArgs[1] + ")";
			}
			if (dialect == DBType.CLICKHOUSE) {
				// CH无instr/strpos,position(haystack,needle)为原生逗号形态
				return "position(" + realArgs[0] + "," + realArgs[1] + ")";
			}
			return "instr(" + realArgs[0] + "," + realArgs[1] + ")";
		}
		StringBuilder result = new StringBuilder();
		if (dialect == DBType.SQLSERVER) {
			if ("charindex".equals(funLow)) {
				return super.IGNORE;
			}
			// update 2026-9-5 charindex不支持occurrence参数(instr第4参),静默丢弃会改变语义,
			// 保持原样交由目标库报错(响亮失败优于静默错误结果)
			if (realArgs.length > 3) {
				return super.IGNORE;
			}
			return "position".equals(funLow) ? wrapArgs("charindex", realArgs) : sqlServerCharIndex(realArgs);
		}
		// update 2026-9-9 Db2 LUW无INSTR函数(LOCATE/POSSTR承担),原分支对instr原样透传会报函数不存在;
		// LOCATE(search,source[,start])参数语义与mysql的locate一致,统一转locate
		if (dialect == DBType.DB2) {
			if ("position".equals(funLow)) {
				// position(sub in str):realArgs=[sub,str]
				return "locate(" + realArgs[0] + "," + realArgs[1] + ")";
			}
			if ("charindex".equals(funLow)) {
				// charindex(sub,str[,start]):参数序与locate一致
				return wrapArgs("locate", realArgs);
			}
			// instr(str,sub[,pos[,occurrence]]):第4参occurrence无locate对应形态,原样保留交由目标库报错
			if (realArgs.length > 3) {
				return super.IGNORE;
			}
			return db2Locate(realArgs);
		}
		if (dialect == DBType.MYSQL || dialect == DBType.ORACLE || dialect == DBType.OCEANBASE || dialect == DBType.DM
				|| dialect == DBType.TIDB || dialect == DBType.ORACLE11 || dialect == DBType.MYSQL57
				|| dialect == DBType.H2 || dialect == DBType.DORIS || dialect == DBType.STARROCKS) {
			// update 2026-9-15 补starrocks的position形态:starrocks真库实测不支持position(sub in
			// str)关键字语法
			// (Unexpected input 'in'),starrocks原生instr(str,sub)参数序与instr一致,直接换名
			if ("position".equals(funLow) && dialect == DBType.STARROCKS) {
				// locate(needle,haystack) 与源 position(needle in haystack) 同序,避免 instr 对调使两个 ?
				// 变成同一文本后按源顺序绑定造成静默 0
				return swapsPositionalArgs(dialect, realArgs) ? "locate(" + realArgs[0] + "," + realArgs[1] + ")"
						: "instr(" + realArgs[1] + "," + realArgs[0] + ")";
			}
			if ("instr".equals(funLow)) {
				// update 2026-9-5 三参instr(str,sub,pos)在mysql无此语法,转locate(sub,str,pos);
				// 四参(occurrence)mysql的locate同样不支持,原样保留交由目标库报错
				if (dialect == DBType.MYSQL || dialect == DBType.TIDB || dialect == DBType.MYSQL57
						|| dialect == DBType.DORIS || dialect == DBType.STARROCKS) {
					if (realArgs.length == 3) {
						// update 2026-12-17 前两参均为位置参数时文本对调是空操作(绑定仍按源顺序),改用派生列保序
						if (swapsPositionalArgs(dialect, realArgs)) {
							return nestedOrdered(dialect, realArgs, "locate(sqltoy_arg1, sqltoy_arg0, sqltoy_arg2)");
						}
						return "locate(" + realArgs[1] + "," + realArgs[0] + "," + realArgs[2] + ")";
					}
				}
				return super.IGNORE;
			}
			// update 2021-11-11 position mysql、h2也支持
			if (dialect == DBType.MYSQL || dialect == DBType.MYSQL57 || dialect == DBType.H2 || dialect == DBType.DORIS
					|| dialect == DBType.STARROCKS) {
				if ("position".equals(funLow)) {
					return super.IGNORE;
				}
			}
			// MySQL系/H2 的 locate(needle,haystack[,start]) 与 charindex 同序,直接复用可保留位置参数绑定顺序
			if ("charindex".equals(funLow) && swapsPositionalArgs(dialect, realArgs)
					&& (dialect == DBType.MYSQL || dialect == DBType.MYSQL57 || dialect == DBType.TIDB
							|| dialect == DBType.DORIS || dialect == DBType.STARROCKS || dialect == DBType.H2)) {
				// update 2026-12-17 locate至多三参,四参(occurrence)保留原函数交目标库响亮报错(不得丢占位符)
				if (realArgs.length > 3) {
					return super.IGNORE;
				}
				result.append("locate(").append(realArgs[0]).append(",").append(realArgs[1]);
				if (realArgs.length > 2) {
					result.append(",").append(realArgs[2]);
				}
				return result.append(")").toString();
			}
			// TiDB 的 position(needle in haystack) 转 locate(needle,haystack) 保持原序(不进入下方
			// instr 对调)
			if ("position".equals(funLow) && dialect == DBType.TIDB && swapsPositionalArgs(dialect, realArgs)) {
				return "locate(" + realArgs[0] + "," + realArgs[1] + ")";
			}
			// ORACLE/ORACLE11/DM/OCEANBASE: instr(haystack,needle) 须对调,两个位置参数时用派生列保持原绑定顺序
			if (swapsPositionalArgs(dialect, realArgs)) {
				if ("charindex".equals(funLow)) {
					// update 2026-12-17 第4参(occurrence)一并带入,丢参即静默退化为"首次出现位置"
					return nestedOrdered(dialect, realArgs,
							"instr(sqltoy_arg1, sqltoy_arg0" + (realArgs.length > 2 ? ", sqltoy_arg2" : "")
									+ (realArgs.length > 3 ? ", sqltoy_arg3" : "") + ")");
				}
				if (realArgs.length == 2) {
					return nestedOrdered(dialect, realArgs, "instr(sqltoy_arg1, sqltoy_arg0)");
				}
			}
			result.append("instr(").append(realArgs[1]).append(",").append(realArgs[0]);
			if (realArgs.length > 2) {
				result.append(",").append(realArgs[2]);
			}
			if (realArgs.length > 3) {
				result.append(",").append(realArgs[3]);
			}
			return result.append(")").toString();
		}
		// update 2026-9-14 补KINGBASE(KingbaseES基于PG,函数语法归PG系)
		if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.GAUSSDB
				|| dialect == DBType.OPENGAUSS || dialect == DBType.OSCAR || dialect == DBType.STARDB
				|| dialect == DBType.MOGDB || dialect == DBType.VASTBASE || dialect == DBType.KINGBASE
				|| dialect == DBType.HIGHGO) {
			if ("position".equals(funLow)) {
				return super.IGNORE;
			}
			if (realArgs.length == 2) {
				if ("instr".equals(funLow) && swapsPositionalArgs(dialect, realArgs)) {
					return wrapArgs("strpos", realArgs);
				}
				result.append("position(");
				if ("charindex".equals(funLow)) {
					result.append(realArgs[0]).append(" in ").append(realArgs[1]);
				} else {
					result.append(realArgs[1]).append(" in ").append(realArgs[0]);
				}
				return result.append(")").toString();
			}
			// update 2026-9-15 补三参instr(str,sub,pos):pg系position(strpos)无起始位参数,原样透传报
			// function instr does not exist(pg真库实测);以strpos(substr(str,pos),sub)
			// 组合表达“从pos起搜索”(命中则加pos-1偏移,未命中为0)
			if (realArgs.length == 3) {
				return positionFromStart(dialect, realArgs, "charindex".equals(funLow));
			}
		}
		// update 2026-9-15
		// clickhouse:无instr函数,position(haystack,needle)逗号形态且参数序与instr(str,substr)一致;
		// 3/4参的出现次数语义CH无对应,原样保留交目标库响亮报错。
		// 补charindex写法:charindex原生参数序(sub,str)与CH的position(haystack,needle)相反,
		// 须对调(真库实测未对调时恒为0)
		if (dialect == DBType.CLICKHOUSE) {
			if ("position".equals(funLow)) {
				// CH的position为position(haystack,needle)逗号形态,不支持 position(sub in str)
				if (swapsPositionalArgs(dialect, realArgs)) {
					return nestedOrdered(dialect, realArgs, "position(sqltoy_arg1, sqltoy_arg0)");
				}
				return "position(" + realArgs[1] + "," + realArgs[0] + ")";
			}
			if (realArgs.length == 2) {
				if ("charindex".equals(funLow)) {
					if (swapsPositionalArgs(dialect, realArgs)) {
						return nestedOrdered(dialect, realArgs, "position(sqltoy_arg1, sqltoy_arg0)");
					}
					return "position(" + realArgs[1] + "," + realArgs[0] + ")";
				}
				return "position(" + realArgs[0] + "," + realArgs[1] + ")";
			}
		}
		// update 2026-9-15
		// hana:无instr函数,LOCATE(<string>,<substring>[,<start>])参数序与instr(str,sub[,pos])一致
		// (haystack在前,注意与db2/mysql的locate(needle,haystack)相反);第4参occurrence无locate对应形态,
		// 原样保留交由目标库报错。hana真库实测并无标准SQL的POSITION(sub in str)形态(报invalid
		// name of function or procedure: POSITION,与此前注释假设不符),统一转LOCATE(str,sub)
		if (dialect == DBType.HANA) {
			if ("position".equals(funLow)) {
				if (swapsPositionalArgs(dialect, realArgs)) {
					return nestedOrdered(dialect, realArgs, "locate(sqltoy_arg1, sqltoy_arg0)");
				}
				return "locate(" + realArgs[1] + "," + realArgs[0] + ")";
			}
			if (realArgs.length > 3) {
				return super.IGNORE;
			}
			if ("charindex".equals(funLow)) {
				// charindex(sub,str[,start]):参数序对调转locate(str,sub[,start])
				if (swapsPositionalArgs(dialect, realArgs)) {
					return nestedOrdered(dialect, realArgs,
							"locate(sqltoy_arg1, sqltoy_arg0" + (realArgs.length > 2 ? ", sqltoy_arg2" : "") + ")");
				}
				result.append("locate(").append(realArgs[1]).append(",").append(realArgs[0]);
				if (realArgs.length > 2) {
					result.append(",").append(realArgs[2]);
				}
				return result.append(")").toString();
			}
			return wrapArgs("locate", realArgs);
		}
		// update 2026-9-15 补sqlite:sqlite无position形态(真库实测position('cd' in name)把in
		// name解析为IN子查询报
		// no such table),instr(str,sub)为sqlite原生仅两参;三参instr(str,sub,pos)以
		// “substr后移起点+instr+偏移”组合表达;charindex(sub,str)参数序对调
		if (dialect == DBType.SQLITE) {
			if ("position".equals(funLow)) {
				if (swapsPositionalArgs(dialect, realArgs)) {
					return nestedOrdered(dialect, realArgs, "instr(sqltoy_arg1, sqltoy_arg0)");
				}
				return "instr(" + realArgs[1] + "," + realArgs[0] + ")";
			}
			if ("charindex".equals(funLow) && realArgs.length == 2) {
				if (swapsPositionalArgs(dialect, realArgs)) {
					return nestedOrdered(dialect, realArgs, "instr(sqltoy_arg1, sqltoy_arg0)");
				}
				return "instr(" + realArgs[1] + "," + realArgs[0] + ")";
			}
			if (realArgs.length == 3) {
				return positionFromStart(dialect, realArgs, "charindex".equals(funLow));
			}
			return super.IGNORE;
		}
		return super.IGNORE;
	}

	private String sqlServerCharIndex(String[] args) {
		if (swapsPositionalArgs(DBType.SQLSERVER, args)) {
			// 仅两参形态用 VALUES 保留原绑定顺序。
			return args.length == 2
					? selectFromArgumentValues("charindex(search_text,source_text)", args, "source_text", "search_text")
					: super.IGNORE;
		}
		return args.length > 2 ? wrapArgs("charindex", args[1], args[0], args[2])
				: wrapArgs("charindex", args[1], args[0]);
	}

	private String db2Locate(String[] args) {
		if (swapsPositionalArgs(DBType.DB2, args)) {
			return wrapArgs(args.length == 2 ? "posstr" : "locate_in_string", args);
		}
		return args.length > 2 ? wrapArgs("locate", args[1], args[0], args[2]) : wrapArgs("locate", args[1], args[0]);
	}

	private static boolean swapsPositionalArgs(int dialect, String[] args) {
		return hasPositionalArg(dialect, args[0]) && hasPositionalArg(dialect, args[1]);
	}

	/**
	 * 两个以上位置参数且目标函数需要反转前后顺序时,在派生表列中按源顺序绑定,表达式引用列名, 避免生成的 instr(?,?) 两个占位符文本相同、JDBC
	 * 仍按源顺序赋值导致静默返回 0。 边界:实参中混有外层查询的列(如 charindex(?, concat(name,?)))时该列随实参移入派生表,
	 * Oracle/DM/MySQL系/SQLite 等支持关联引用仍可执行;ClickHouse 不支持关联列会报错(优于原先的静默错值)。
	 */
	private String nestedOrdered(int dialect, String[] args, String expression) {
		StringBuilder fields = new StringBuilder();
		for (int i = 0; i < args.length; i++) {
			if (i > 0) {
				fields.append(", ");
			}
			fields.append(args[i]).append(" as sqltoy_arg").append(i);
		}
		String from = "";
		if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.DM
				|| dialect == DBType.OCEANBASE) {
			from = " from dual";
		} else if (dialect == DBType.HANA) {
			from = " from dummy";
		}
		return "(select " + expression + " from (select " + fields + from + ") sqltoy_args)";
	}

	private String positionFromStart(int dialect, String[] args, boolean needleFirst) {
		String source = args[needleFirst ? 1 : 0];
		String needle = args[needleFirst ? 0 : 1];
		String start = args[2];
		if (hasPositionalArg(dialect, source) || hasPositionalArg(dialect, needle)
				|| hasPositionalArg(dialect, start)) {
			// 计算起点偏移时会重复引用实参。
			return super.IGNORE;
		}
		String search = dialect == DBType.SQLITE ? "instr" : "strpos";
		String position = search + "(substr(" + source + "," + start + ")," + needle + ")";
		return "(case when " + position + "=0 then 0 else " + position + "+(" + start + ")-1 end)";
	}

	/**
	 * @description 按引号/括号感知切分position(needle in haystack):只认第一个顶层" in ",
	 *              字面量或子表达式内的" in "不参与切分
	 * @param arg position括号内的参数原文
	 * @return [needle,haystack],无法切分返回null
	 */
	private static String[] splitPositionArgs(String arg) {
		if (arg == null) {
			return null;
		}
		int depth = 0;
		char quote = 0;
		for (int i = 0; i < arg.length(); i++) {
			char c = arg.charAt(i);
			if (quote != 0) {
				if (c == quote) {
					// 双写引号为字面量内的转义,跳过
					if (i + 1 < arg.length() && arg.charAt(i + 1) == quote) {
						i++;
					} else {
						quote = 0;
					}
				}
				continue;
			}
			if (c == '\'' || c == '"') {
				quote = c;
				continue;
			}
			if (c == '(') {
				depth++;
				continue;
			}
			if (c == ')') {
				if (depth > 0) {
					depth--;
				}
				continue;
			}
			if (depth == 0 && Character.isWhitespace(c)) {
				int j = i;
				while (j < arg.length() && Character.isWhitespace(arg.charAt(j))) {
					j++;
				}
				if (j + 2 < arg.length() && (arg.charAt(j) == 'i' || arg.charAt(j) == 'I')
						&& (arg.charAt(j + 1) == 'n' || arg.charAt(j + 1) == 'N')
						&& Character.isWhitespace(arg.charAt(j + 2))) {
					String left = arg.substring(0, i).trim();
					String right = arg.substring(j + 2).trim();
					if (!left.isEmpty() && !right.isEmpty()) {
						return new String[] { left, right };
					}
				}
			}
		}
		return null;
	}
}
