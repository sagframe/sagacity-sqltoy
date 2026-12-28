package org.sagacity.sqltoy.plugins.function.impl;

import java.util.regex.Pattern;

import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.plugins.function.IFunction;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @project sagacity-sqltoy
 * @description oracle decode函数
 * @author zhongxuchen
 * @version v1.0,Date:2013-01-02
 */
public class Decode extends IFunction {
	private static Pattern regex = Pattern.compile("(?i)\\Wdecode\\(");
	private static final Pattern NUMBER_LITERAL = Pattern
			.compile("[+-]?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?");

	/*
	 * (non-Javadoc)
	 * 
	 * @see org.sagacity.sqltoy.config.function.IFunction#regex()
	 */
	@Override
	public Pattern regex() {
		return regex;
	}

	@Override
	public String dialects() {
		return super.ALL;
	}

	/*
	 * (non-Javadoc)
	 * 
	 * @see org.sagacity.sqltoy.config.function.IFunction#wrap(java.lang.String [])
	 */
	@Override
	public String wrap(int dialect, String functionName, boolean hasArgs, String... args) {
		return decode(dialect, true, args);
	}

	@Override
	public String wrapWithoutSubquery(int dialect, String functionName, boolean hasArgs, String... args) {
		return decode(dialect, false, args);
	}

	private String decode(int dialect, boolean subqueryAllowed, String[] args) {
		if (args == null || args.length < 3) {
			return super.IGNORE;
		}
		/*
		 * if (dialect == DBType.MYSQL || dialect == DBType.MYSQL8) { return
		 * wrapArgs("ELT", args); } else
		 */
		// oracle系/h2原生decode,原样保留
		if (dialect == DBType.ORACLE || dialect == DBType.DM || dialect == DBType.OCEANBASE
				|| dialect == DBType.ORACLE11 || dialect == DBType.H2) {
			return super.IGNORE;
		}
		// decode(param,a1,a11,a2,a21,other)
		String param = args[0];
		StringBuilder sql = new StringBuilder(" case ");
		int loopSize = (args.length - 1) / 2;
		if (loopSize > 1 && hasPositionalArg(dialect, param)) {
			return super.IGNORE;
		}
		for (int i = 0; i < loopSize; i++) {
			String condition = matchSearch(dialect, param, args[1 + i * 2], subqueryAllowed);
			if (condition == null) {
				return super.IGNORE;
			}
			sql.append(" when ").append(condition).append(" then ").append(args[1 + i * 2 + 1]);
		}
		// update 2026-9-5 decode参数结构:expr + n*(search,result) +
		// 可选default:参数个数为偶数时末参为默认值(生成else);
		// 奇数时无默认值,不生成else子句(oracle decode无匹配返回null,不再将最后一个结果值误当默认值)。
		if (args.length % 2 == 0) {
			sql.append(" else ").append(args[args.length - 1]);
		}
		sql.append(" end ");
		return "(" + sql.toString().trim() + ")";
	}

	private String matchSearch(int dialect, String param, String search, boolean subqueryAllowed) {
		String left = "(" + param + ")";
		String right = "(" + search + ")";
		if ("null".equalsIgnoreCase(search.trim())) {
			return left + " is null";
		}
		if ("null".equalsIgnoreCase(param.trim())) {
			return right + " is null";
		}
		String equal = param + "=" + search;
		if (isNonNullLiteral(param) || isNonNullLiteral(search)) {
			return equal;
		}
		if (dialect == DBType.POSTGRESQL || dialect == DBType.POSTGRESQL14 || dialect == DBType.KINGBASE
				|| dialect == DBType.DB2) {
			return left + " is not distinct from " + right;
		}
		if (dialect == DBType.MYSQL || dialect == DBType.MYSQL57 || dialect == DBType.TIDB || dialect == DBType.DORIS) {
			return left + "<=>" + right;
		}
		if (hasPositionalArg(dialect, param) || hasPositionalArg(dialect, search)) {
			if (dialect == DBType.SQLITE) {
				return left + " is " + right;
			}
			if (dialect == DBType.SQLSERVER) {
				if (subqueryAllowed) {
					return selectFromArgumentValues(
							"case when " + nullSafeEquality("decode_expr", "decode_search") + " then 1 else 0 end",
							new String[] { param, search }, "decode_expr", "decode_search") + "=1";
				}
				// SQL Server 禁止此位置使用局部子查询，普通等号会静默丢失 NULL=NULL 语义。
				return super.IGNORE;
			}
			// 保留原有的单次绑定比较，兼容不支持标量子查询或空值安全比较的调用位置。
			return equal;
		}
		if (isStableReference(param) && isStableReference(search)) {
			return nullSafeEquality(left, right);
		}
		return equal;
	}

	private static String nullSafeEquality(String left, String right) {
		return "(" + left + "=" + right + " or (" + left + " is null and " + right + " is null))";
	}

	private static boolean isStableReference(String value) {
		return isColumnReference(value) || isNamedParameter(value);
	}

	private static boolean isNonNullLiteral(String value) {
		String trimmed = value.trim();
		return NUMBER_LITERAL.matcher(trimmed).matches()
				|| (trimmed.length() > 2 && FunctionUtils.isQuotedLiteral(trimmed)) || "true".equalsIgnoreCase(trimmed)
				|| "false".equalsIgnoreCase(trimmed);
	}
}
