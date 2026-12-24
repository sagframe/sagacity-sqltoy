package org.sagacity.sqltoy.plugins.function;

import java.util.regex.Pattern;

import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyThreadDataHolder;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * @project sagacity-sqltoy
 * @description 定义不同数据函数转换接口，为加载sql文件时将不同数据库的函数转换成目标数据库的函数 写法
 * @author zhongxuchen
 * @version v1.0,Date:2013-01-02
 */
public abstract class IFunction {
	static final String ARGUMENT_VALUES_ALIAS = "sqltoy_args";

	private static final String COLUMN_NAME = "(?:[\\p{L}_][\\p{L}\\p{N}_$#]*|\"(?:[^\"]++|\"\")*+\""
			+ "|`(?:[^`]++|``)*+`|\\[(?:[^\\]]++|\\]\\])*+\\])";
	private static final Pattern COLUMN_REFERENCE = Pattern.compile(COLUMN_NAME + "(?:\\s*\\.\\s*" + COLUMN_NAME + ")*+");

	/**
	 * 表示支持全部数据库类型
	 */
	public final String ALL = "";

	/**
	 * 返回null,表示忽视函数转换处理，原样输出
	 */
	public final String IGNORE = null;

	/**
	 * 函数适配的数据库方言,用逗号分隔,返回空或null表示适配所有数据库
	 * 
	 * @return
	 */
	public abstract String dialects();

	/**
	 * 函数匹配表达式
	 * 
	 * @return
	 */
	public abstract Pattern regex();

	/**
	 * 函数转换,通过不同方言重新组织当前的函数
	 *
	 * @param dialect      数据库方言
	 * @param functionName 函数名称
	 * @param hasArgs      函数中是否含参数
	 * @param args         函数中的参数
	 * @return
	 */
	public abstract String wrap(int dialect, String functionName, boolean hasArgs, String... args);

	/**
	 * @description 带投影上下文的重载:projection=true表示函数位于select列表/值位置
	 *              (需要返回可投影的值,如find_in_set的位置整数),false表示条件/布尔上下文。
	 *              默认忽略上下文走原wrap,只有需要区分返回类型的适配器(如find_in_set)覆盖。
	 *
	 * @param dialect      数据库方言
	 * @param functionName 函数名称
	 * @param hasArgs      函数中是否含参数
	 * @param projection   是否投影/值上下文
	 * @param args         函数中的参数
	 * @return
	 */
	public String wrap(int dialect, String functionName, boolean hasArgs, boolean projection, String... args) {
		return wrap(dialect, functionName, hasArgs, args);
	}

	/** SQL Server 的调用位置禁止子查询时，返回可用的标量表达式。缺省保留原文。 */
	public String wrapWithoutSubquery(int dialect, String functionName, boolean hasArgs, String... args) {
		return IGNORE;
	}

	/**
	 * update 2026-10-11 尾部子句的两种形态:true=括号子句(如within group (order by
	 * …),按平衡括号消费,默认,维持既有适配器语义);
	 * false=裸操作符子句(如函数后的">0"比较符,按pattern命中长度消费)。find_in_set的">0/=0"布尔口径适配即此形态:
	 * 改写产物为boolean,须连带消费比较符以在PG系(_where必须boolean_)同时兼容裸真值与显式比较两种惯用法
	 *
	 * @return true按平衡括号消费尾部子句,false按pattern命中长度消费
	 */
	public boolean suffixNeedsParen() {
		return true;
	}

	/**
	 * update 2026-10-4 尾部子句钩子:函数调用闭括号之后紧邻的附属子句(如聚合的 within group (order by …)),
	 * 返回null表示本函数不消费尾部子句(默认)。pattern须以\(*结尾且以\s*开头承担间隔空白;
	 * 框架在字面量掩码串上探测防误伤,命中后按平衡括号消费整个子句并交由 {@link #wrapWithSuffix} 处理
	 *
	 * @return 尾部子句的匹配pattern, null表示不处理
	 */
	public Pattern suffixPattern() {
		return null;
	}

	/**
	 * update 2026-10-4 尾部子句钩子命中时的处理入口,仅当 {@link #suffixPattern()} 非null且实际命中时被调用;
	 * suffix为原始文本(自子句起始至平衡闭括号,含leading空白)。 返回null表示连同子句原样保留(同名原生透传的安全兜底)
	 *
	 * @param dialect      数据库方言
	 * @param functionName 函数名称
	 * @param suffix       尾部子句原文
	 * @param args         函数中的参数
	 * @return
	 */
	public String wrapWithSuffix(int dialect, String functionName, String suffix, String... args) {
		return IGNORE;
	}

	protected static boolean isColumnReference(String arg) {
		return COLUMN_REFERENCE.matcher(arg.trim()).matches();
	}

	protected static boolean isNamedParameter(String arg) {
		return SqlToyConstants.SQL_NAMED_PATTERN.matcher(" " + arg.trim()).matches();
	}

	/**
	 * mysql/mysql57方言下判断当前线程连接档案的真实库是否为Kingbase(MySQL兼容模式):
	 * 连接执行期由DataSourceUtils.processDataSource绑定有效档案(realDBType/realDialect保留连接探测事实),
	 * 启动期解析/纯函数调用无档案时返回false按原生MySQL处理
	 */
	protected static boolean isKingbaseMysql(int dialect) {
		if (dialect != DBType.MYSQL && dialect != DBType.MYSQL57) {
			return false;
		}
		DBProfile profile = SqlToyThreadDataHolder.getDBProfile();
		return profile != null && profile.isKingbase();
	}

	/** 判断函数实参是否含 JDBC 位置参数，跳过字面量及 JDBC 的 ?? 转义。 */
	protected static boolean hasPositionalArg(int dialect, String value) {
		return value != null && value.indexOf('?') >= 0 && SqlConfigParseUtils.hasQuestMarkArgs(
				SqlConfigParseUtils.maskLiterals(value, SqlConfigParseUtils.isBackslashEscapeDialect(dialect)));
	}

	/** 通过单行 VALUES 让源实参在生成的 SQL 中按原顺序出现一次。 */
	protected static String selectFromArgumentValues(String expression, String[] args, String... columns) {
		return "(select " + expression + " from (values (" + String.join(",", args) + ")) " + ARGUMENT_VALUES_ALIAS + "("
				+ String.join(",", columns) + "))";
	}

	/**
	 * 提供默认的函数加工拼接方式实现
	 * 
	 * @param functionName 函数名称
	 * @param args         函数中的参数如ifnull(name)这里就是name
	 * @return
	 */
	protected String wrapArgs(String functionName, String... args) {
		StringBuilder result = new StringBuilder(functionName);
		result.append("(");
		if (args != null && args.length > 0) {
			for (int i = 0; i < args.length; i++) {
				if (i > 0) {
					result.append(",");
				}
				result.append(args[i]);
			}
		}
		return result.append(")").toString();
	}
}