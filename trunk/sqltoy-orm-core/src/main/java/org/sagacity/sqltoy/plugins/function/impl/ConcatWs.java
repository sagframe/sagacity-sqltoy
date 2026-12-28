package org.sagacity.sqltoy.plugins.function.impl;

import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.dialect.utils.IoTDBDialectUtils;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;

/**
 * @project sagacity-sqltoy
 * @description 针对mysql数据库字符连接函数concat_ws在其它数据库中的函数转换
 * @author zhongxuchen
 * @version v1.0,Date:2013-03-21
 */
public class ConcatWs extends IFunction {
	private static Pattern regex = Pattern.compile("(?i)\\Wconcat_ws\\(");
	private static final Pattern NULL_IF_EMPTY = Pattern.compile("(?is)nullif\\((.+),\\s*''\\s*\\)");

	/*
	 * (non-Javadoc)
	 * 
	 * @see org.sagacity.sqltoy.config.function.IFunction#dialects()
	 */
	@Override
	public String dialects() {
		return super.ALL;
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
		if (args == null || args.length < 2) {
			return super.IGNORE;
		}
		// update 2026-9-15
		// 补充OCEANBASE(oracle模式无concat_ws)/DB2/sqlite/hana/clickhouse的||拼接转换
		// (此前仅oracle系处理,这些库原样输出concat_ws非法;sqlite 3.44+虽已原生提供,
		// ||拼接仍保留以统一跳过null语义);
		// hana(SPS08实测无CONCAT_WS函数,||拼接原生支持且null按空串处理同oracle系)
		// null参数语义:朴素a||sep||b拼接,参数为null时留下悬挂分隔符
		// (oracle真库实测concat_ws('-',name,nul_col)得'abcdef-'而非'abcdef');改为逐段case when
		// 跳过null参数及其分隔符,且前序参数全为null时当前段不加分隔符,与mysql concat_ws契约一致:
		// ('a',null,'b')='a-b'、(null,'b')='b'、(null,'a','b')='a-b'、('a','','b')='a--b'(空串非null不跳过)
		// clickhouse:新版CH(26.8实测)的concat_ws已改为null传播
		// (concat_ws('-','abc',NULL)返回NULL,与mysql跳过null语义漂移),一并转||拼接
		if (dialect == DBType.ORACLE || dialect == DBType.ORACLE11 || dialect == DBType.OCEANBASE
				|| dialect == DBType.DB2 || dialect == DBType.SQLITE || dialect == DBType.HANA
				|| dialect == DBType.CLICKHOUSE || dialect == DBType.IOTDB) {
			String split = args[0].replace("\\'", "''");
			// update 2026-9-15 db2的coalesce(:param,'')会把绑定参数类型推断为''的VARCHAR(0),
			// 绑定实际值报-302字符串超长(真库实测),兜底空串显式CAST定型;oracle/hana/sqlite
			// 的''语义无此问题,统一同形态无副作用(oracle的''即null,coalesce(arg,null)=arg)
			String emptyFallback = (dialect == DBType.DB2) ? "CAST('' AS VARCHAR(4000))" : "''";
			// 首参null以空串兜底(db2/sqlite的||传播null)
			StringBuilder result = new StringBuilder("coalesce(").append(args[1].replace("\\'", "''")).append(",")
					.append(emptyFallback).append(")");
			// 前序参数全为 null 时当前段不加分隔符
			java.util.List<String> prev = new ArrayList<String>();
			prev.add(args[1].replace("\\'", "''"));
			for (int i = 2; i < args.length; i++) {
				String arg = args[i].replace("\\'", "''");
				StringBuilder prevNull = new StringBuilder();
				for (String p : prev) {
					if (prevNull.length() > 0) {
						prevNull.append(" and ");
					}
					prevNull.append(p).append(" is null");
				}
				String prevIsNull = prevNull.toString();
				result.append("||case when ").append(arg).append(" is null then '' when ").append(prevIsNull)
						.append(" then ").append(arg).append(" else ").append(split).append("||").append(arg)
						.append(" end");
				prev.add(arg);
			}
			// 拼接模板会多次引用实参(分隔符/值参数依赖前面是否为空): 位置占位符出现次数改变会
			// 造成绑定错位,与 DateDiff 同口径按转换前后占位符数量守卫;命名参数可安全重复展开。
			int sourcePositional = 0;
			for (String arg : args) {
				sourcePositional += countPositionalArgs(dialect, arg);
			}
			if (sourcePositional > 0 && sourcePositional != countPositionalArgs(dialect, result.toString())) {
				return super.IGNORE;
			}
			// 仅对列引用和裸 NULL 判空。Oracle 的空字符串按 NULL 处理，空分隔符仍直接拼接。
			// 这里的分隔符可能被重复引用，因此只对无占位符、无副作用的形态加守卫。
			boolean guardSeparator = isColumnReference(split) || isNamedParameter(split);
			if (dialect == DBType.IOTDB) {
				// IoTDB CASE 的 NULL 分支不能与 STRING 分支混用无类型 NULL,须显式 CAST。
				return guardSeparator ? IoTDBDialectUtils.nullSeparatorGuard(split, result.toString())
						: result.toString();
			}
			return guardSeparator ? nullSeparatorGuard(split, result.toString()) : result.toString();
		} else if (dialect == DBType.DM) {
			String splitStr = args[0].trim();
			// dm concat_ws不支持双引号包装分割符号
			if (splitStr.startsWith("\"") && splitStr.endsWith("\"")) {
				args[0] = "'" + splitStr.substring(1, splitStr.length() - 1) + "'";
				return wrapArgs("concat_ws", args);
			}
		}
		// update 2026-9-15 补sqlserver/h2两参形态:h2的concat_ws同样要求至少2个值参数
		// (真库实测两参报语法错误)。分隔符非 NULL 时返回单值，单值为 NULL 则返回空串。
		if (dialect == DBType.SQLSERVER || dialect == DBType.H2) {
			if (args.length == 2) {
				String split = args[0].replace("\\'", "''");
				String value = "concat(" + args[1].replace("\\'", "''") + ",'')";
				// 分隔符与值各出现一次，保持 JDBC 参数顺序。
				return FunctionUtils.isQuotedLiteral(split) ? value : nullSeparatorGuard(split, value);
			}
			return guardNativeConcatWs(dialect, args);
		}
		return super.IGNORE;
	}

	private static int countPositionalArgs(int dbType, String expression) {
		if (expression == null || expression.indexOf('?') < 0) {
			return 0;
		}
		boolean backslashEscape = SqlConfigParseUtils.isBackslashEscapeDialect(dbType);
		String masked = SqlConfigParseUtils.maskLiterals(SqlUtil.maskSqlComments(expression, backslashEscape, dbType),
				backslashEscape);
		return StringUtil.matchCnt(SqlConfigParseUtils.clearDblQuestMark(masked), "\\?");
	}

	private String guardNativeConcatWs(int dialect, String[] args) {
		String separator = args[0].trim();
		Matcher nullIfEmpty = NULL_IF_EMPTY.matcher(separator);
		String reference = nullIfEmpty.matches() ? nullIfEmpty.group(1) : separator;
		// NULLIF(列或命名参数,'') 是常用的可空分隔符，重复引用仍是稳定值。
		if (isColumnReference(reference) || isNamedParameter(reference)) {
			return nativeConcatWs(separator, args.clone());
		}
		if (hasPositionalArg(dialect, separator)) {
			if (dialect == DBType.H2 && hasOtherPositionalArg(dialect, args)) {
				String[] references = args.clone();
				ArrayList<String> values = new ArrayList<>();
				ArrayList<String> columns = new ArrayList<>();
				for (int i = 0; i < args.length; i++) {
					if (hasPositionalArg(dialect, args[i])) {
						// 表达式可能引用外层列，无法安全移入 H2 的 VALUES 时保留源函数。
						if (!"?".equals(args[i].trim())) {
							return super.IGNORE;
						}
						values.add(args[i]);
						references[i] = "ws_arg" + i;
						columns.add(references[i]);
					}
				}
				return selectFromArgumentValues(nativeConcatWs(references[0], references),
						values.toArray(new String[0]), columns.toArray(new String[0]));
			}
			// H2派生表不能引用外层列:其余实参无位置参数时,只把分隔符放进values,
			// 其余实参(列/表达式)留在标量子查询的select列表,分隔符?仍只绑定一次。
			// 其余实参还有位置参数时必须走VALUES保持原绑定顺序(SQLServer允许相关引用,保持原产物)。
			if (dialect == DBType.H2 && !hasOtherPositionalArg(dialect, args)) {
				String separatorAlias = "ws_arg0";
				return "(select " + nativeConcatWs(separatorAlias, args.clone()) + " from (values (" + separator
						+ ")) sqltoy_args(" + separatorAlias + "))";
			}
			String[] aliases = new String[args.length];
			for (int i = 0; i < args.length; i++) {
				aliases[i] = "ws_arg" + i;
			}
			return selectFromArgumentValues(nativeConcatWs(aliases[0], aliases.clone()), args, aliases);
		}
		return super.IGNORE;
	}

	private boolean hasOtherPositionalArg(int dialect, String[] args) {
		for (int i = 1; i < args.length; i++) {
			if (hasPositionalArg(dialect, args[i])) {
				return true;
			}
		}
		return false;
	}

	private String nativeConcatWs(String separator, String[] args) {
		// ELSE 中分隔符已非 NULL。使用 COALESCE 使生成的 CONCAT_WS 在再次适配时直接透传。
		args[0] = "coalesce(" + separator + ",'')";
		return nullSeparatorGuard("(" + separator + ")", wrapArgs("concat_ws", args));
	}

	private static String nullSeparatorGuard(String separator, String value) {
		return "(case when " + separator + " is null then null else " + value + " end)";
	}

}
