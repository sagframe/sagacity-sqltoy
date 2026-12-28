package org.sagacity.sqltoy.dialect.utils;

import java.io.IOException;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Type;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.sagacity.sqltoy.SqlExecuteStat;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.SqlToyThreadDataHolder;
import org.sagacity.sqltoy.callback.CallableStatementResultHandler;
import org.sagacity.sqltoy.callback.DecryptHandler;
import org.sagacity.sqltoy.callback.GenerateSavePKStrategy;
import org.sagacity.sqltoy.callback.GenerateSqlHandler;
import org.sagacity.sqltoy.callback.InsertRowCallbackHandler;
import org.sagacity.sqltoy.callback.LockSqlHandler;
import org.sagacity.sqltoy.callback.PreparedStatementResultHandler;
import org.sagacity.sqltoy.callback.ReflectPropsHandler;
import org.sagacity.sqltoy.callback.UniqueSqlHandler;
import org.sagacity.sqltoy.callback.UpdateRowHandler;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.DataVersionConfig;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.FieldMeta;
import org.sagacity.sqltoy.config.model.FieldSecureConfig;
import org.sagacity.sqltoy.config.model.FieldTranslate;
import org.sagacity.sqltoy.config.model.OperateType;
import org.sagacity.sqltoy.config.model.PKStrategy;
import org.sagacity.sqltoy.config.model.ShardingStrategyConfig;
import org.sagacity.sqltoy.config.model.SqlParamsModel;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.config.model.SqlWithAnalysis;
import org.sagacity.sqltoy.config.model.TableCascadeModel;
import org.sagacity.sqltoy.dialect.QueryExecutorBuilder;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.IgnoreCaseSet;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.model.JdbcTypes;
import org.sagacity.sqltoy.model.LockMode;
import org.sagacity.sqltoy.model.MapKit;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.model.SavePKStrategy;
import org.sagacity.sqltoy.model.SecureType;
import org.sagacity.sqltoy.model.StoreResult;
import org.sagacity.sqltoy.model.inner.QueryExecutorExtend;
import org.sagacity.sqltoy.plugins.IUnifyFieldsHandler;
import org.sagacity.sqltoy.plugins.SqlInterceptor;
import org.sagacity.sqltoy.plugins.interceptors.TenantFilterInterceptor;
import org.sagacity.sqltoy.plugins.secure.DesensitizeProvider;
import org.sagacity.sqltoy.plugins.secure.FieldsSecureProvider;
import org.sagacity.sqltoy.plugins.sharding.ShardingUtils;
import org.sagacity.sqltoy.utils.BeanUtil;
import org.sagacity.sqltoy.utils.CollectionUtil;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.DateUtil;
import org.sagacity.sqltoy.utils.NativeTypeUtils;
import org.sagacity.sqltoy.utils.ReservedWordsUtil;
import org.sagacity.sqltoy.utils.ResultUtils;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.SqlUtilsExt;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @author zhongxuchen
 * @version v1.0,Date:2014-12-26
 * @project sagacity-sqltoy
 * @description 提供一些不同数据库都通用的逻辑处理, 避免在各个数据库工具类中写重复代码
 * @modify Date:2017-02-24 优化count sql处理逻辑,排除统计型查询导致的问题,本质统计性查询不应该用分页方式查询
 * @modify Date:2018-01-06 优化对数据库表字段默认值的处理,提供统一的处理方法
 * @modify Date:2018-01-22 增加业务主键生成赋值,同时对saveAll等操作返回生成的主键值映射到VO集合中
 * @modify Date:2018-05-03 修复getCountBySql关于剔除order by部分的逻辑错误
 * @modify Date:2018-09-25 修复select和from对称判断问题,影响分页查询时剔除from之前语句构建select
 *         count(1) from错误}
 * @modify Date:2024-03-22 修复分页取count记录剔除order by片段未剔除对应参数的缺陷
 * @modify Date:2024-07-21 增加sqlInterceptor场景下，merge into on (条件) update
 *         set需要跳过on ()中存在的字段}
 */
@SuppressWarnings({ "rawtypes", "unchecked" })
public class DialectUtils {

	// update 2026-9-8 级联loadAll的字段匹配正则按字段名缓存(字段名->预编译Pattern),避免每次现场编译
	private static final java.util.concurrent.ConcurrentHashMap<String, Pattern> CASCADE_FIELD_PATTERN_CACHE = new java.util.concurrent.ConcurrentHashMap<>();
	/**
	 * 定义日志
	 */
	protected final static Logger logger = LoggerFactory.getLogger(DialectUtils.class);

	// union 匹配模式
	public static final Pattern UNION_PATTERN = Pattern.compile("(?i)\\W+union\\W+");

	/**
	 * 集合操作匹配模式:update 2026-11-10 count改写器此前的union守卫不识别minus/except/intersect,
	 * 裸集合查询走fast-path后count(1)被塞进第一个分支参与集合运算,分页记录数静默失真
	 * (h2真库复现:except实际3行、count读出0);命中即改走包裹路径 update 2026-11-12
	 * 与SqlUtil.SET_OPERATION_PATTERN口径对齐:排除函数调用形态
	 * (minus(a,b)是ClickHouse算术函数,关键字后紧跟"("且括号内非select时不命中),
	 * 否则count改写/top/random链路误包派生表(旧版CH子查询重复列名报Duplicate column name); except(select
	 * ...)等集合运算紧贴括号写法仍命中
	 */
	public static final Pattern SET_OPERATION_PATTERN = Pattern
			.compile("(?i)\\W+(minus|except|intersect)(?!\\s*\\((?!\\s*select))(\\W+|$)");

	public static final Pattern ORDER_BY_PATTERN = Pattern.compile("(?i)\\Worder\\s+by\\W");

	public static final Pattern GROUP_BY_PATTERN = Pattern.compile("(?i)\\Wgroup\\s+by\\W");

	/**
	 * 存储过程格式
	 */
	public static final Pattern STORE_PATTERN = Pattern.compile("^(\\s*\\{)?\\s*\\?");

	// distinct 匹配模式
	public static final Pattern DISTINCT_PATTERN = Pattern.compile("(?i)^select\\s+distinct\\s+");

	/**
	 * 统计正则表达式
	 */
	public static final Pattern STAT_PATTERN = Pattern
			.compile("\\W(sum|avg|min|max|first|last|first_value|last_value)\\(");

	/**
	 * 查询select 匹配
	 */
	private static final String SELECT_REGEX = "select\\s+";

	/**
	 * 查询from 匹配
	 */
	private static final String FROM_REGEX = "\\s+from[\\(\\s+]";

	private static final String WHERE_REGEX = "\\s+where[\\(\\s+]";

	private static final HashMap<String, String> QuesFilters = new HashMap<String, String>() {
		private static final long serialVersionUID = 7135705054559913831L;

		{
			put("'", "'");
			put("\"", "\"");
		}
	};

	/**
	 * 处理分页sql的参数
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param queryExecutor
	 * @param pageSql
	 * @param startIndex
	 * @param endIndex
	 * @param dialect
	 * @return
	 * @throws Exception
	 */
	public static SqlToyResult wrapPageSqlParams(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig,
			QueryExecutor queryExecutor, String pageSql, Object startIndex, Object endIndex, DBProfile profile)
			throws Exception {
		String dialect = profile.getDialect();
		QueryExecutorExtend extend = queryExecutor.getInnerModel();
		String[] paramsNamed = extend.getParamsName();
		Object[] paramsValue = extend.getParamsValue(sqlToyContext, sqlToyConfig);
		if (startIndex == null && endIndex == null) {
			return SqlConfigParseUtils.processSql(pageSql, paramsNamed, paramsValue, dialect);
		}
		String[] realParamNamed = null;
		Object[] realParamValue = null;
		int paramLength;
		// 分页2个参数，top一个参数
		int extendSize = (endIndex == null) ? 1 : 2;
		if (sqlToyConfig.isNamedParam()) {
			paramLength = paramsNamed.length;
			// 防止传null
			if (paramsValue == null) {
				paramsValue = new Object[paramLength];
			}
			realParamValue = new Object[paramLength + extendSize];
			// 设置开始记录和截止记录参数名称和对应的值
			realParamNamed = new String[paramLength + extendSize];
			if (paramLength > 0) {
				System.arraycopy(paramsNamed, 0, realParamNamed, 0, paramLength);
				System.arraycopy(paramsValue, 0, realParamValue, 0, paramLength);
			}
			realParamNamed[paramLength] = SqlToyConstants.PAGE_FIRST_PARAM_NAME;
			realParamValue[paramLength] = startIndex;
			if (extendSize == 2) {
				realParamNamed[paramLength + 1] = SqlToyConstants.PAGE_LAST_PARAM_NAME;
				realParamValue[paramLength + 1] = endIndex;
			}
		} else {
			// 参数计数需字面量感知,规避字面量内的?被计入导致分页参数错位
			boolean backslashEscape = SqlConfigParseUtils.isBackslashEscapeDialect(DataSourceUtils.getDBType(dialect));
			int totalParamCnt = getParamsCount(sqlToyConfig.getSql(null), backslashEscape);
			// sql中没有?条件参数
			if (totalParamCnt == 0) {
				realParamValue = new Object[extendSize];
				realParamValue[0] = startIndex;
				if (extendSize == 2) {
					realParamValue[1] = endIndex;
				}
			} else {
				if (paramsValue == null && totalParamCnt > 0) {
					paramsValue = new Object[totalParamCnt];
				}
				paramLength = (paramsValue == null) ? 0 : paramsValue.length;
				realParamValue = new Object[paramLength + extendSize];
				if (sqlToyConfig.isHasFast()) {
					int tailSqlParamCnt = getParamsCount(sqlToyConfig.getFastTailSql(null), backslashEscape);
					// @fast() tail 前面部分参数数量
					int tailPreParamCnt = totalParamCnt - tailSqlParamCnt;
					System.arraycopy(paramsValue, 0, realParamValue, 0, tailPreParamCnt);
					realParamValue[tailPreParamCnt] = startIndex;
					if (extendSize == 2) {
						realParamValue[tailPreParamCnt + 1] = endIndex;
					}
					if (tailSqlParamCnt > 0) {
						System.arraycopy(paramsValue, tailPreParamCnt, realParamValue, tailPreParamCnt + extendSize,
								tailSqlParamCnt);
					}
				} else {
					if (paramLength > 0) {
						System.arraycopy(paramsValue, 0, realParamValue, 0, paramLength);
					}
					realParamValue[paramLength] = startIndex;
					if (extendSize == 2) {
						realParamValue[paramLength + 1] = endIndex;
					}
				}
			}
		}
		// 通过参数处理最终的sql和参数值
		return SqlConfigParseUtils.processSql(pageSql, realParamNamed, realParamValue, dialect);
	}

	// update 2026-9-13 ==================== 分页/top/随机查询三件套骨架 ====================
	// 统一"取方言sql→标记原始sql→fast包裹→片段拼装→wrapPageSqlParams→doInterceptors→
	// findBySql"管线,Default/Oracle/PostgreSql各utils的三件套仅保留SQL片段与包裹形态差异

	/**
	 * 取fast优先的内层sql并标记原始sql边界(便于sql拦截器快速定位原始sql并进行条件补充)
	 */
	public static String markInnerSql(SqlToyConfig sqlToyConfig, String dialect) {
		String innerSql = sqlToyConfig.isHasFast() ? sqlToyConfig.getFastSql(dialect) : sqlToyConfig.getSql(dialect);
		return SqlUtilsExt.markOriginalSql(innerSql);
	}

	/**
	 * fast场景的前置包裹:preSql + "("(@fast场景的inner join派生形态)
	 */
	public static StringBuilder openFastWrap(SqlToyConfig sqlToyConfig, String dialect) {
		StringBuilder sql = new StringBuilder();
		if (sqlToyConfig.isHasFast()) {
			sql.append(sqlToyConfig.getFastPreSql(dialect));
			if (!sqlToyConfig.isIgnoreBracket()) {
				sql.append(" (");
			}
		}
		return sql;
	}

	/**
	 * fast场景的后置包裹:")" + tailSql,与openFastWrap配对
	 */
	public static void closeFastWrap(SqlToyConfig sqlToyConfig, String dialect, StringBuilder sql) {
		if (sqlToyConfig.isHasFast()) {
			if (!sqlToyConfig.isIgnoreBracket()) {
				sql.append(") ");
			}
			sql.append(sqlToyConfig.getFastTailSql(dialect));
		}
	}

	/**
	 * 三件套统一执行管线:wrapPageSqlParams参数化(startIndex/endIndex为null即普通processSql)
	 * →sql执行拦截器→findBySql
	 *
	 * @param operateType page/top/random,供拦截器与日志区分操作场景
	 */
	public static QueryResult executeWrappedQuery(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig,
			QueryExecutor queryExecutor, final DecryptHandler decryptHandler, final Connection conn, DBProfile profile,
			String wrappedSql, Object startIndex, Object endIndex, OperateType operateType, final int fetchSize,
			final int maxRows) throws Exception {
		return executeWrappedQuery(sqlToyContext, sqlToyConfig, queryExecutor, decryptHandler, conn, profile,
				wrappedSql, startIndex, endIndex, operateType, 0, fetchSize, maxRows);
	}

	/**
	 * 带结果集列跳过数的执行管线(oracle11g的rownum分页派生层会暴露page_row_id伪列,
	 * 无@fast包裹时须跳过第1列,@fast外层select只取引用列则无需跳过)
	 *
	 * @param columnSkip 结果集需跳过的辅助列数(仅findBySql的列下标偏移,常规为0)
	 */
	public static QueryResult executeWrappedQuery(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig,
			QueryExecutor queryExecutor, final DecryptHandler decryptHandler, final Connection conn, DBProfile profile,
			String wrappedSql, Object startIndex, Object endIndex, OperateType operateType, final int columnSkip,
			final int fetchSize, final int maxRows) throws Exception {
		SqlToyResult queryParam = wrapPageSqlParams(sqlToyContext, sqlToyConfig, queryExecutor, wrappedSql, startIndex,
				endIndex, profile);
		QueryExecutorExtend extend = queryExecutor.getInnerModel();
		// update 2022-9-10 调用sql执行拦截器(doInterceptors)
		queryParam = doInterceptors(sqlToyContext, sqlToyConfig, operateType, queryParam, extend.entityClass, profile);
		return findBySql(sqlToyContext, sqlToyConfig, queryParam.getSql(), queryParam.getParamsValue(), extend,
				decryptHandler, conn, profile, columnSkip, fetchSize, maxRows);
	}

	/**
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param sql
	 * @param paramsValue
	 * @param extend
	 * @param decryptHandler 解密
	 * @param conn
	 * @param profile
	 * @param startIndex
	 * @param fetchSize
	 * @param maxRows
	 * @return
	 * @throws Exception 实现普通的sql语句查询
	 */
	public static QueryResult findBySql(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig,
			final String sql, final Object[] paramsValue, final QueryExecutorExtend extend,
			final DecryptHandler decryptHandler, final Connection conn, DBProfile profile, final int startIndex,
			final int fetchSize, final int maxRows) throws Exception {
		Integer dbType = profile.getDbType();
		// 清除分页、取随机记录、取top 封装的开始和截止特殊标记
		String lastSql = SqlUtilsExt.clearOriginalSqlMark(sql);
		// 做sql签名
		lastSql = SqlUtilsExt.signSql(lastSql, dbType, sqlToyConfig);
		// 打印sql
		SqlExecuteStat.showSql("execute query", lastSql, paramsValue);
		PreparedStatement pst = null;
		// 常规单查询语句(load 查询extend为null)
		if (extend == null || !extend.sqlSegment) {
			// update 2026-12-15 IoTDB JDBC 仅实现 prepareStatement(String),其余重载直接抛
			// "Does not support prepareStatement"
			pst = (dbType == DBType.IOTDB) ? conn.prepareStatement(lastSql)
					: conn.prepareStatement(lastSql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
			if (fetchSize > 0) {
				pst.setFetchSize(fetchSize);
			}
			if (maxRows > 0) {
				pst.setMaxRows(maxRows);
			}
		} else {
			// sql段落，含多句sql(正常不使用)
			pst = conn.prepareStatement(lastSql);
		}
		// 设置查询超时(秒)
		if (extend != null && extend.timeout != null && extend.timeout > 0) {
			pst.setQueryTimeout(extend.timeout);
		} else if (SqlToyConstants.defaultStatementTimeout != null && SqlToyConstants.defaultStatementTimeout > 0) {
			pst.setQueryTimeout(SqlToyConstants.defaultStatementTimeout);
		}
		ResultSet rs = null;
		return (QueryResult) SqlUtil.preparedStatementProcess(null, pst, rs, new PreparedStatementResultHandler() {
			@Override
			public void execute(Object obj, PreparedStatement pst, ResultSet rs) throws Exception {
				try {
					SqlUtil.setParamsValue(sqlToyContext.getTypeHandler(), conn, profile, pst, paramsValue, null, 0);
					rs = pst.executeQuery();
					this.setResult(ResultUtils.processResultSet(dbType, sqlToyContext, sqlToyConfig, conn, rs, extend,
							null, decryptHandler, startIndex));
				} catch (Exception e) {
					throw e;
				} finally {
					if (rs != null) {
						rs.close();
						rs = null;
					}
				}
			}
		});
	}

	/**
	 * 实现普通的sql语句查询
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param sql
	 * @param paramsValue
	 * @param updateRowHandler
	 * @param conn
	 * @param profile
	 * @param startIndex
	 * @param fetchSize
	 * @param maxRows
	 * @return
	 * @throws Exception
	 */
	public static QueryResult updateFetchBySql(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig,
			final String sql, final Object[] paramsValue, final UpdateRowHandler updateRowHandler,
			final Connection conn, DBProfile profile, final int startIndex, final int fetchSize, final int maxRows)
			throws Exception {
		Integer dbType = profile.getDbType();
		// 做sql签名
		String lastSql = SqlUtilsExt.signSql(sql, dbType, sqlToyConfig);
		// 打印sql
		SqlExecuteStat.showSql("execute updateFetch", lastSql, paramsValue);
		PreparedStatement pst = null;
		if (updateRowHandler == null) {
			pst = conn.prepareStatement(lastSql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
		} else {
			// update 2026-9-14 DM驱动FORWARD_ONLY+UPDATABLE组合prepare即报-2123无效cursor
			// name(真库实测),
			// SCROLL_INSENSITIVE+UPDATABLE可用(updateRow正常落库);其余库维持FORWARD_ONLY不动
			int rsType = (dbType == DBType.DM) ? ResultSet.TYPE_SCROLL_INSENSITIVE : ResultSet.TYPE_FORWARD_ONLY;
			pst = conn.prepareStatement(lastSql, rsType, ResultSet.CONCUR_UPDATABLE);
		}
		if (fetchSize > 0) {
			pst.setFetchSize(fetchSize);
		}
		if (maxRows > 0) {
			pst.setMaxRows(maxRows);
		}
		ResultSet rs = null;
		return (QueryResult) SqlUtil.preparedStatementProcess(null, pst, rs, new PreparedStatementResultHandler() {
			@Override
			public void execute(Object obj, PreparedStatement pst, ResultSet rs) throws Exception {
				try {
					SqlUtil.setParamsValue(sqlToyContext.getTypeHandler(), conn, profile, pst, paramsValue, null, 0);
					rs = pst.executeQuery();
					// g8驱动CONCUR_UPDATABLE的updateRow SQL组装缺陷且无读可见性,代理承接
					// (与DefaultDialectUtils.updateSaveFetch同因钩子),where以select首列原值定位
					this.setResult(ResultUtils.processResultSet(dbType, sqlToyContext, sqlToyConfig, conn, rs, null,
							updateRowHandler, null, startIndex));
				} catch (Exception e) {
					throw e;
				} finally {
					if (rs != null) {
						rs.close();
						rs = null;
					}
				}
			}
		});
	}

	/**
	 * update 2026-9-12 dbType入径(无连接档案的直调场景):构建最小DBProfile档案后委托核心实现
	 */
	public static Long getCountBySql(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig,
			final String sql, final Object[] paramsValue, final boolean isLastSql, final QueryExecutorExtend extend,
			final Connection conn, Integer dbType) throws Exception {
		return getCountBySql(sqlToyContext, sqlToyConfig, sql, paramsValue, isLastSql, extend, conn,
				new DBProfile(null, DataSourceUtils.getDialect(dbType), dbType, null, 0, null, null, false));
	}

	/**
	 * 通用的查询记录总数(包含剔除order by和智能判断是直接select count from () 还是直接剔除from之前的语句补充select
	 * count)
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param sql
	 * @param paramsValue
	 * @param isLastSql
	 * @param conn
	 * @param profile
	 * @return
	 * @throws Exception
	 */
	public static Long getCountBySql(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig,
			final String sql, final Object[] paramsValue, final boolean isLastSql, final QueryExecutorExtend extend,
			final Connection conn, DBProfile profile) throws Exception {
		Integer dbType = profile.getDbType();
		String lastCountSql;
		int paramCnt = 0;
		int withParamCnt = 0;
		// order by 语句片段中存在的参数数量
		int orderByParamsCnt = 0;
		// 通过配置直接给定的最优化count 语句
		if (isLastSql) {
			lastCountSql = sql;
		} else {
			String countPart = " count(1) ";
			// es count(1) 不起作用
			if (dbType.equals(DBType.ES)) {
				countPart = " count(*) ";
			}
			String query_tmp = sql;
			String withSql = "";
			// with as分析器(避免每次做with 检测,提升效率)
			if (sqlToyConfig != null && sqlToyConfig.isHasWith()) {
				SqlWithAnalysis sqlWith = new SqlWithAnalysis(sql, dbType);
				// 判断with as是否在开始位置，如果在内部不做优化处理
				if (StringUtil.isBlank(sqlWith.getPreSql())) {
					query_tmp = sqlWith.getRejectWithSql();
					withSql = sqlWith.getWithSql();
				}
			}
			// 检测类扫描(order by/group by/from/distinct/union定位)在字面量掩码串上执行,
			// 掩码串与原串等长,偏移可直接用于原串截取;规避字面量内的)/order by/from等
			// 被误识别为语法特征导致count sql破碎(字符串手术仍使用原串)
			boolean backslashEscape = SqlConfigParseUtils.isBackslashEscapeDialect(dbType);
			String maskedSql = SqlConfigParseUtils.maskLiterals(query_tmp, backslashEscape);
			// 最后一个真实括号:字面量内的)已置空,规避其干扰order by所在层级的判断
			int lastBracketIndex = maskedSql.lastIndexOf(")");
			int sql_from_index = 0;
			// sql不以from开头，截取from 后的部分语句
			if (StringUtil.indexOfIgnoreCase(maskedSql, "from") != 0) {
				// update 2024-11-8 优化 select (day from) as a from xxx 语句的兼容
				sql_from_index = SqlUtil.getSymMarkIndexExcludeKeyWords(maskedSql, SELECT_REGEX, FROM_REGEX, 0);
			}
			// 剔除order提高运行效率
			int orderByIndex = StringUtil.matchLastIndex(maskedSql, ORDER_BY_PATTERN, 1);
			// order by 在from 之后
			if (orderByIndex > sql_from_index) {
				// orderBy片段
				String orderBySql = null;
				// 剔除order by 语句
				if (orderByIndex > lastBracketIndex) {
					orderBySql = query_tmp.substring(orderByIndex + 1);
					query_tmp = query_tmp.substring(0, orderByIndex + 1);
				} else {
					// 剔除掉order by 后面语句对称的() 内容
					// 入参片段来自maskedSql截取,传preMasked=true跳过重复全量掩码
					String orderJudgeSql = clearDisturbSql(maskedSql.substring(orderByIndex + 1), true);
					// 在order by 不在子查询内,说明可以整体切除掉order by
					if (orderJudgeSql.indexOf(")") == -1) {
						orderBySql = query_tmp.substring(orderByIndex + 1);
						query_tmp = query_tmp.substring(0, orderByIndex + 1);
					}
				}
				// 存在order by被剔除，获取其参数数量，从全部参数数组中剔除
				if (null != orderBySql) {
					orderByParamsCnt = getParamsCount(orderBySql, backslashEscape);
				}
			}
			int groupIndex = StringUtil.matchLastIndex(maskedSql, GROUP_BY_PATTERN, 1);
			// 判断group by 是否是内层，如select * from (select * from table group by)
			// 外层group by 必须要进行包裹(update by chenrenfei 2016-4-21)
			boolean isInnerGroup = false;
			if (groupIndex != -1) {
				// update 2026-11-10 改为括号深度扫描:group by之后的片段存在无对应'('的孤立')'
				// 才说明group by位于外层括号内(真内层分组)。原clearDisturbSql先删首个select..from对称段,
				// having子查询的开括号随之消失而留下孤立')',顶层group by被误判为内层,count改写
				// 保留group by/having后每组一行、只读第一行,记录数失真(h2真库复现)
				isInnerGroup = hasUnmatchedCloseParen(maskedSql.substring(groupIndex + 1));
			}
			final StringBuilder countQueryStr = new StringBuilder();
			// update 2024-2-1 是否包含union,每次都判断,避免极端情况
			boolean hasUnion = SqlUtil.hasUnion(maskedSql, false);
			// 不包含distinct和group by 等,则剔除[select * ] from 变成select count(1) from
			// 性能最优
			if (!StringUtil.matches(maskedSql.trim(), DISTINCT_PATTERN) && !hasUnion
					&& !StringUtil.matches(maskedSql, SET_OPERATION_PATTERN)
					&& (groupIndex == -1 || (groupIndex < lastBracketIndex && isInnerGroup))) {
				int selectIndex = StringUtil.matchIndex(maskedSql.toLowerCase(Locale.ROOT), SELECT_REGEX);
				// 截取出select 和from之间的语句(取掩码串,规避字面量内的count/sum等统计词误判)
				String selectFields = (sql_from_index < 1) ? ""
						: maskedSql.substring(selectIndex + 6, sql_from_index).toLowerCase(Locale.ROOT);
				// 剔除嵌套的子查询语句中select 和 from 之间的内容,便于判断统计函数的作用位置
				selectFields = clearSymSelectFromSql(selectFields);
				// 存在统计函数 update by chenrenfei ,date: 2017-2-24
				if (StringUtil.matches(selectFields, STAT_PATTERN)) {
					countQueryStr.append("select ").append(countPart).append(" from (").append(query_tmp)
							.append(") sag_count_tmpTable ");
				} else {
					// 截取from后的部分
					countQueryStr.append("select ").append(countPart)
							.append((sql_from_index != -1 ? query_tmp.substring(sql_from_index) : query_tmp));
				}
			} // 包含distinct 或包含union则直接将查询作为子表(普通做法)
			else {
				countQueryStr.append("select ").append(countPart).append(" from (").append(query_tmp)
						.append(") sag_count_tmpTable ");
			}
			boolean countBackslashEscape = SqlConfigParseUtils.isBackslashEscapeDialect(dbType);
			paramCnt = getParamsCount(countQueryStr.toString(), countBackslashEscape);
			withParamCnt = getParamsCount(withSql, countBackslashEscape);
			countQueryStr.insert(0, withSql + " ");
			lastCountSql = countQueryStr.toString();
		}
		Object[] realParamsTemp = paramsValue;
		if (realParamsTemp != null && !isLastSql) {
			// 剔除order by 语句中的参数对应的值
			if (orderByParamsCnt > 0) {
				realParamsTemp = CollectionUtil.subtractArray(realParamsTemp, realParamsTemp.length - orderByParamsCnt,
						orderByParamsCnt);
			}
			// 将select from之间语句中的参数剔除
			realParamsTemp = CollectionUtil.subtractArray(realParamsTemp, withParamCnt,
					realParamsTemp.length - withParamCnt - paramCnt);
		}
		final Object[] realParams = realParamsTemp;
		// 做sql签名
		lastCountSql = SqlUtilsExt.signSql(lastCountSql, dbType, sqlToyConfig);
		// 打印sql
		SqlExecuteStat.showSql("execute count query", lastCountSql, realParams);
		PreparedStatement pst = conn.prepareStatement(lastCountSql);
		// 设置查询超时时长(秒)
		if (extend != null && extend.timeout != null && extend.timeout > 0) {
			pst.setQueryTimeout(extend.timeout);
		} else if (SqlToyConstants.defaultStatementTimeout != null && SqlToyConstants.defaultStatementTimeout > 0) {
			pst.setQueryTimeout(SqlToyConstants.defaultStatementTimeout);
		}
		ResultSet rs = null;
		return (Long) SqlUtil.preparedStatementProcess(null, pst, rs, new PreparedStatementResultHandler() {
			@Override
			public void execute(Object obj, PreparedStatement pst, ResultSet rs) throws SQLException, IOException {
				long resultCount = 0;
				try {
					if (realParams != null) {
						SqlUtil.setParamsValue(sqlToyContext.getTypeHandler(), conn, profile, pst, realParams, null, 0);
					}
					rs = pst.executeQuery();
					if (rs.next()) {
						resultCount = rs.getLong(1);
					}
					this.setResult(resultCount);
				} catch (Exception e) {
					throw e;
				} finally {
					if (rs != null) {
						rs.close();
						rs = null;
					}
				}
			}
		});
	}

	/**
	 * 统一将查询的sql参数由?形式变成:named形式(分页和查询随机记录时)
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param queryExecutor
	 * @param dialect
	 * @param wrapNamed     只在分页场景下需要将?模式传参统一成:name模式，便于跟后面分页startIndex和endIndex参数结合，从而利用sql预编译功能
	 * @return
	 * @throws Exception
	 */
	public static SqlToyConfig getUnifyParamsNamedConfig(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig,
			QueryExecutor queryExecutor, DBProfile profile, boolean wrapNamed) throws Exception {
		String dialect = profile.getDialect();
		QueryExecutorExtend extend = queryExecutor.getInnerModel();
		// update 2026-9-23 realDialectFirst:顶层查询的sqlId变体在连接外按配置方言解析完成(线程档案未绑定),
		// 此处连接档案在手,按真实方言重解析变体(真实方言变体不存在时保持原config,配置方言变体不降级为base)
		SqlToyConfig resolved = sqlToyContext.resolveRealDialectVariant(extend.sql, sqlToyConfig, profile);
		if (resolved != sqlToyConfig) {
			QueryExecutorBuilder.checkCountSqlConflict(resolved, extend.countSql);
			String attachedCountSql = StringUtil.isBlank(extend.countSql) ? null : sqlToyConfig.getCountSql(null);
			if (attachedCountSql != null) {
				resolved = resolved.clone();
				// 直接传入的 count 按真实方言从原文适配，@include 沿用入口已展开的 SQL。
				if (sqlToyConfig.getSourceCountSql() != null) {
					SqlConfigParseUtils.configureCountSql(resolved, sqlToyConfig.getSourceCountSql(),
							profile.getRealDialect());
				} else {
					resolved.setCountSql(attachedCountSql);
				}
			}
			sqlToyConfig = resolved;
		}
		// 本身就是:named参数形式或sql中没有任何参数
		boolean isNamed = false;
		// 在QueryExecutorBuilder中已经对wrappedParamNames做了判断赋值
		if (!extend.wrappedParamNames) {
			// sql中是否存在? 形式参数
			boolean hasQuestArg = SqlConfigParseUtils.hasQuestMarkArgs(sqlToyConfig.getSql());
			isNamed = ((extend.paramsName != null && extend.paramsName.length > 0) || !hasQuestArg);
		}
		// 以queryExecutor自定义的分表策略覆盖sql xml中定义的
		List<ShardingStrategyConfig> tableShardings = sqlToyConfig.getTableShardings();
		if (!extend.tableShardings.isEmpty()) {
			tableShardings = extend.tableShardings;
		}
		// sql条件以:named形式、无分表、无扩展缓存翻译则不存在对SqlToyConfig 内容的修改，直接返回
		if ((isNamed || !wrapNamed) && tableShardings.isEmpty() && extend.translates.isEmpty()
				&& extend.linkModel == null) {
			return sqlToyConfig;
		}
		// clone sqltoyConfig避免直接修改原始的sql配置对后续执行产生影响
		SqlToyConfig result = sqlToyConfig.clone();
		// 存在扩展的缓存翻译
		if (!extend.translates.isEmpty()) {
			HashMap<String, FieldTranslate> transMap = result.getTranslateMap();
			// colName自动已经小写，无需再处理
			extend.translates.forEach((translate) -> {
				String colName = translate.getExtend().column.toLowerCase(Locale.ROOT);
				if (transMap.containsKey(colName)) {
					transMap.get(colName).put(translate);
				} else {
					FieldTranslate fieldTranslate = new FieldTranslate();
					fieldTranslate.colName = colName;
					fieldTranslate.put(translate);
					transMap.put(colName, fieldTranslate);
				}
			});
			result.setTranslateMap(transMap);
		}
		// 扩展的link计算
		if (extend.linkModel != null) {
			result.setLinkModel(extend.linkModel);
		}
		// XML 位置参数分页先编号，再按执行方言适配函数。
		String pagingSource = wrapNamed && extend.wrappedParamNames && !result.isNamedParam()
				? result.getPagingSourceSql()
				: null;
		if (pagingSource != null) {
			preparePositionalPageSql(result, pagingSource, dialect);
		} else if (!isNamed && wrapNamed) {
			SqlParamsModel sqlParams;
			// 将?形式的参数替换成:named形式参数
			// 存在fast查询
			if (result.isHasFast()) {
				// @fast 前部分
				String fastPreSql = SqlConfigParseUtils.clearDblQuestMark(result.getFastPreSql(null));
				sqlParams = convertParamsToNamed(fastPreSql, 0);
				fastPreSql = SqlConfigParseUtils.recoverDblQuestMark(sqlParams.getSql());
				result.setFastPreSql(fastPreSql);
				int index = sqlParams.getParamCnt();
				// @fas() 中间部分
				String fastSql = SqlConfigParseUtils.clearDblQuestMark(result.getFastSql(null));
				sqlParams = convertParamsToNamed(fastSql, index);
				fastSql = SqlConfigParseUtils.recoverDblQuestMark(sqlParams.getSql());
				result.setFastSql(fastSql);
				index = index + sqlParams.getParamCnt();
				// 尾部
				String tailSql = SqlConfigParseUtils.clearDblQuestMark(result.getFastTailSql(null).concat(" "));
				sqlParams = convertParamsToNamed(tailSql, index);
				tailSql = SqlConfigParseUtils.recoverDblQuestMark(sqlParams.getSql());
				result.setFastTailSql(tailSql);
				index += sqlParams.getParamCnt();
				// 完整sql
				result.setSql(fastPreSql.concat(" (").concat(fastSql).concat(") ").concat(tailSql));
				// 构造对应?参数个数的:named模式参数名数组
				String[] paramsName = new String[index];
				for (int i = 0; i < index; i++) {
					paramsName[i] = SqlToyConstants.DEFAULT_PARAM_NAME + (i + 1);
				}
				result.setParamsName(paramsName);
			} else {
				sqlParams = convertParamsToNamed(SqlConfigParseUtils.clearDblQuestMark(result.getSql(null)), 0);
				result.setSql(SqlConfigParseUtils.recoverDblQuestMark(sqlParams.getSql()));
				result.setParamsName(sqlParams.getParamsName());
			}
			namePagingCountParams(result, result.resolveSqlDialect(dialect));
			// 清空方言缓存
			result.clearDialectSql();
			SqlConfigParseUtils.processFastWith(result, dialect);
		}
		// sharding table 替换sql中的表名称
		ShardingUtils.replaceShardingSqlToyConfig(sqlToyContext, result, tableShardings, dialect,
				extend.getTableShardingParamsName(), extend.getTableShardingParamsValue());
		return result;
	}

	// count 中的函数可能重复或调换实参，按原文编号后再适配，保持与主查询的参数顺序一致。
	private static void namePagingCountParams(SqlToyConfig config, String dialect) {
		String source = config.getSourceCountSql();
		if (source == null) {
			config.setCountSql(namePagingParams(config.getCountSql(null)).getSql());
		} else {
			String cleaned = SqlConfigParseUtils.clearCountSql(source, dialect);
			SqlParamsModel sourceParams = namePagingParams(cleaned);
			SqlParamsModel convertedParams = namePagingParams(config.getCountSql(dialect));
			// 代码 SQL 在位置参数下完成函数适配。若占位符数量保持不变，count 沿用同样的适配产物，
			// 避免编号后再次转换原本保守透传的函数，导致主查询与 count 的日期口径不同。
			if (config.getId() == null && sourceParams.getParamCnt() == convertedParams.getParamCnt()) {
				config.setCountSql(convertedParams.getSql());
			} else {
				SqlConfigParseUtils.configureCountSql(config, sourceParams.getSql(), dialect);
			}
		}
	}

	private static void preparePositionalPageSql(SqlToyConfig config, String pagingSource, String dialect) {
		String sqlDialect = config.resolveSqlDialect(dialect);
		if (StringUtil.isBlank(sqlDialect) || DataSourceUtils.Dialect.UNDEFINE.equalsIgnoreCase(sqlDialect)) {
			sqlDialect = config.getDialect();
		}
		// 先分配参数名，再适配函数，保留源码中每个 ? 与实参的对应关系。
		SqlParamsModel params = namePagingParams(pagingSource);
		SqlToyConfig parsed = SqlConfigParseUtils.parseSqlToyConfig(params.getSql(), sqlDialect, config.getSqlType());
		namePagingCountParams(config, sqlDialect);
		String countSql = config.getCountSql(sqlDialect);

		config.setSql(parsed.getSql());
		config.setDialect(sqlDialect);
		config.setParamsName(params.getParamsName());
		config.setHasWith(parsed.isHasWith());
		config.setHasUnion(parsed.isHasUnion());
		config.setHasFast(parsed.isHasFast());
		config.setIgnoreBracket(parsed.isIgnoreBracket());
		config.setFastPreSql(parsed.getFastPreSql(null));
		config.setFastSql(parsed.getFastSql(null));
		config.setFastTailSql(parsed.getFastTailSql(null));
		config.setFastWithSql(parsed.getFastWithSql(null));
		config.setFastWithIndex(parsed.getFastWithIndex());
		config.setCountSql(countSql);
	}

	/** 分页编号沿用框架内部参数名，保留 JDBC 转义问号和句尾的参数。 */
	public static SqlParamsModel namePagingParams(String sql) {
		if (StringUtil.isBlank(sql)) {
			return new SqlParamsModel();
		}
		SqlParamsModel params = convertParamsToNamed(SqlConfigParseUtils.clearDblQuestMark(sql.concat(" ")), 0);
		params.setSql(SqlConfigParseUtils.recoverDblQuestMark(params.getSql()));
		return params;
	}

	/**
	 * update 2020-08-15 增强对非条件参数?的判断处理
	 * 
	 * sql中替换?为:sagParamName+i形式,便于查询处理(主要针对分页和取随机记录的查询)
	 * 
	 * @param sql
	 * @param startIndex
	 * @return
	 */
	public static SqlParamsModel convertParamsToNamed(String sql, int startIndex) {
		SqlParamsModel sqlParam = new SqlParamsModel();
		if (sql == null || "".equals(sql.trim())) {
			return sqlParam;
		}
		// 以?号对字符串进行切割，并忽视'' 和"" 之间的
		String[] strs = StringUtil.splitExcludeSymMark(sql, SqlConfigParseUtils.ARG_NAME, QuesFilters);
		int size = strs.length;
		if (size == 1) {
			sqlParam.setSql(sql);
			return sqlParam;
		}
		String preName = SqlToyConstants.DEFAULT_PARAM_NAME;
		StringBuilder result = new StringBuilder();
		String[] paramsName = new String[size - 1];
		int index;
		for (int i = 0; i < size - 1; i++) {
			index = i + startIndex + 1;
			result.append(strs[i]).append(":" + preName + index);
			paramsName[i] = preName + index;
		}
		result.append(strs[size - 1]);
		sqlParam.setSql(result.toString());
		sqlParam.setParamsName(paramsName);
		sqlParam.setParamCnt(size - 1);
		return sqlParam;
	}

	/**
	 * 执行批量保存或修改操作
	 * 
	 * @param sqlToyContext
	 * @param entities
	 * @param batchSize
	 * @param entityMeta
	 * @param forceUpdateFields
	 * @param generateSqlHandler
	 * @param reflectPropsHandler
	 * @param conn
	 * @param profile
	 * @param autoCommit
	 * @return
	 * @throws Exception
	 */
	public static Long saveOrUpdateAll(SqlToyContext sqlToyContext, List<?> entities, final int batchSize,
			EntityMeta entityMeta, String[] forceUpdateFields, GenerateSqlHandler generateSqlHandler,
			ReflectPropsHandler reflectPropsHandler, Connection conn, DBProfile profile, Boolean autoCommit)
			throws Exception {
		Integer dbType = profile.getDbType();
		// 重新构造修改或保存的属性赋值反调
		ReflectPropsHandler handler = getSaveOrUpdateReflectHandler(entityMeta.getIdArray(), reflectPropsHandler,
				forceUpdateFields, sqlToyContext.getUnifyFieldsHandler());
		// 字段加密处理
		handler = getSecureReflectHandler(handler, sqlToyContext.getFieldsSecureProvider(),
				sqlToyContext.getDesensitizeProvider(), entityMeta.getSecureFields());
		List<Object[]> paramValues = BeanUtil.reflectBeansToInnerAry(entities, entityMeta.getFieldsArray(true), null,
				handler);
		int generatedColCnt = entityMeta.getGeneratedColsCnt();
		int pkIndex = entityMeta.getIdIndex() - generatedColCnt;
		// 是否存在业务ID
		boolean hasBizId = entityMeta.hasBusinessIdGenerator();
		int bizIdColIndex = hasBizId ? entityMeta.getFieldIndex(entityMeta.getBusinessIdField()) - generatedColCnt : 0;
		// 标识符
		String signature = entityMeta.getBizIdSignature();
		Integer[] relatedColumn = entityMeta.getBizIdRelatedColIndex();
		int relatedColumnSize = (relatedColumn == null) ? 0 : relatedColumn.length;
		boolean hasId = (entityMeta.getIdStrategy() != null && entityMeta.hasIdGenerator());
		// 生成主键、业务主键值，并回写填充到POJO，便于前端获取(saveOrUpdate不回写数据版本号的值)
		if (hasId || hasBizId) {
			int bizIdLength = entityMeta.getBizIdLength();
			int idLength = entityMeta.getIdLength();
			Object[] rowData;
			Object[] relatedColValue = null;
			String idJdbcType = entityMeta.getIdType();
			String businessIdType = hasBizId ? entityMeta.getColumnJavaType(entityMeta.getBusinessIdField()) : "";
			for (int i = 0, end = paramValues.size(); i < end; i++) {
				rowData = (Object[]) paramValues.get(i);
				// 获取主键策略关联字段的值
				if (relatedColumn != null) {
					relatedColValue = new Object[relatedColumnSize];
					for (int meter = 0; meter < relatedColumnSize; meter++) {
						relatedColValue[meter] = rowData[relatedColumn[meter] - generatedColCnt];
					}
					// 这里不做是否为null的校验，因为不明确是新增还是修改
				}
				// 主键
				if (hasId && StringUtil.isBlank(rowData[pkIndex])) {
					rowData[pkIndex] = entityMeta.getIdGenerator().getId(entityMeta.getTableName(), signature,
							entityMeta.getBizIdRelatedColumns(), relatedColValue, null, idJdbcType, idLength,
							entityMeta.getBizIdSequenceSize());
					// 回写主键值
					BeanUtil.setProperty(entities.get(i), entityMeta.getIdArray()[0], rowData[pkIndex]);
				}
				// 业务主键
				if (hasBizId && StringUtil.isBlank(rowData[bizIdColIndex])) {
					rowData[bizIdColIndex] = entityMeta.getBusinessIdGenerator().getId(entityMeta.getTableName(),
							signature, entityMeta.getBizIdRelatedColumns(), relatedColValue, null, businessIdType,
							bizIdLength, entityMeta.getBizIdSequenceSize());
					// 回写业务主键值
					BeanUtil.setProperty(entities.get(i), entityMeta.getBusinessIdField(), rowData[bizIdColIndex]);
				}
			}
		}
		// 批量回写saveOrUpdate公共属性值
		BeanUtil.batchBackWriteUnifyFields(entities,
				BeanUtil.getUnifyFieldIndex(sqlToyContext.getUnifyFieldsHandler(), entityMeta.getFieldsArray(true), 3),
				paramValues);
		String saveOrUpdateSql = generateSqlHandler.generateSql(entityMeta, forceUpdateFields);
		List<Object[]> realParams = paramValues;
		String realSql = saveOrUpdateSql;
		if (sqlToyContext.hasSqlInterceptors()) {
			SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
			sqlToyConfig.setSqlType(SqlType.insert);
			sqlToyConfig.setSql(saveOrUpdateSql);
			sqlToyConfig.setParamsName(entityMeta.getFieldsArray(true));
			SqlToyResult sqlToyResult = new SqlToyResult(saveOrUpdateSql, paramValues.toArray());
			sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.saveOrUpdate, sqlToyResult,
					entities.get(0).getClass(), profile);
			realSql = sqlToyResult.getSql();
			realParams = CollectionUtil.arrayToList(sqlToyResult.getParamsValue());
		}
		SqlExecuteStat.showSql("execute saveOrUpdate sql", realSql, null);
		final Integer[] updateTypes = resolveOracleLobBindTypes(entityMeta, entityMeta.getFieldsArray(true),
				entityMeta.getFieldsTypeArray(true), dbType);
		InsertRowCallbackHandler bindHandler = null;
		// update 2026-9-5
		// sqlserver的timestamp(rowversion)列不能赋值,merge/insert语句生成时已排除该列,绑定时同步跳过对应参数保持占位符对齐
		// 判据按目标库元数据校准(entityMeta.isRowVersionField),规避oracle迁移场景误伤datetime2业务列
		if (dbType != null && dbType.intValue() == DBType.SQLSERVER) {
			// 参数按fieldsArray(true)反射,与fieldMeta一一对应,预计算跳过标志
			final String[] bindFields = entityMeta.getFieldsArray(true);
			final boolean[] skipBind = new boolean[bindFields.length];
			boolean hasSkip = false;
			for (int i = 0; i < bindFields.length; i++) {
				skipBind[i] = entityMeta.isRowVersionField(entityMeta.getFieldMeta(bindFields[i]));
				hasSkip = hasSkip || skipBind[i];
			}
			// 全部字段可绑定时走默认绑定,保持行为不变
			if (hasSkip) {
				bindHandler = (pst, index, rowData) -> {
					Object[] rowValues = CollectionUtil.convertArray(rowData);
					int bindIndex = 0;
					for (int i = 0; i < rowValues.length; i++) {
						if (!skipBind[i]) {
							try {
								SqlUtil.setParamValue(sqlToyContext.getTypeHandler(), conn, profile, pst, rowValues[i],
										updateTypes[i], ++bindIndex);
							} catch (IOException e) {
								throw new SQLException(
										"sqlserver failed to bind parameters when executing saveOrUpdate!", e);
							}
						}
					}
				};
			}
		}
		return SqlUtil.batchUpdateByJdbc(sqlToyContext.getTypeHandler(), realSql, realParams, batchSize, bindHandler,
				updateTypes, autoCommit, conn, profile);
	}

	/**
	 * 处理加工对象基于db2、oracle数据库的saveOrUpdateSql
	 * 
	 * @update Date:2026-9-13 拆分为merge into各子句拼装方法(appendMergeIntoUsingSelect/
	 *         appendMergeOnConditions/appendMergeMatchedUpdate/appendMergeNotMatchedInsert)
	 * 
	 * @param sqlToyContext
	 * @param unifyFieldsHandler
	 * @param profile
	 * @param entityMeta
	 * @param pkStrategy
	 * @param forceUpdateFields
	 * @param fromTable
	 * @param isNullFunction
	 * @param sequence
	 * @param isAssignPK
	 * @param tableName
	 * @return
	 */
	public static String getSaveOrUpdateSql(SqlToyContext sqlToyContext, IUnifyFieldsHandler unifyFieldsHandler,
			DBProfile profile, EntityMeta entityMeta, PKStrategy pkStrategy, String[] forceUpdateFields,
			String fromTable, String sequence, boolean isAssignPK, String tableName) {
		Integer dbType = profile.getDbType();
		String realTable = entityMeta.getSchemaTable(tableName, dbType);
		// postgresql15+ 不支持别名,目标表列限定只能用不带schema的表名(schema.table.col三段式列引用非法)
		String pgNoSchemaTable = ReservedWordsUtil
				.convertWord((StringUtil.isBlank(tableName)) ? entityMeta.getTableName() : tableName, dbType);
		if (entityMeta.getSchema() != null && pgNoSchemaTable.startsWith(entityMeta.getSchema().concat("."))) {
			pgNoSchemaTable = pgNoSchemaTable.substring(entityMeta.getSchema().length() + 1);
		}
		// 在无主键的情况下产生insert sql语句
		if (entityMeta.getIdArray() == null) {
			return DialectExtUtils.generateInsertSql(unifyFieldsHandler, profile, entityMeta, pkStrategy, sequence,
					isAssignPK, realTable);
		}
		// 将新增记录统一赋值属性模拟成默认值模式
		IgnoreKeyCaseMap<String, Object> createUnifyFields = null;
		if (unifyFieldsHandler != null && unifyFieldsHandler.createUnifyFields() != null
				&& !unifyFieldsHandler.createUnifyFields().isEmpty()) {
			createUnifyFields = new IgnoreKeyCaseMap<String, Object>();
			createUnifyFields.putAll(unifyFieldsHandler.createUnifyFields());
		}
		// 创建记录时，创建时间、最后修改时间等取数据库时间
		IgnoreCaseSet createSqlTimeFields = (unifyFieldsHandler == null
				|| unifyFieldsHandler.createSqlTimeFields() == null) ? new IgnoreCaseSet()
						: unifyFieldsHandler.createSqlTimeFields();
		// 修改记录时，最后修改时间等取数据库时间
		IgnoreCaseSet updateSqlTimeFields = (unifyFieldsHandler == null
				|| unifyFieldsHandler.updateSqlTimeFields() == null) ? new IgnoreCaseSet()
						: unifyFieldsHandler.updateSqlTimeFields();
		IgnoreCaseSet forceUpdateSqlTimeFields = (unifyFieldsHandler == null
				|| unifyFieldsHandler.forceUpdateFields() == null) ? new IgnoreCaseSet()
						: unifyFieldsHandler.forceUpdateFields();
		MergeContext ctx = new MergeContext(createUnifyFields, createSqlTimeFields, updateSqlTimeFields,
				forceUpdateSqlTimeFields, entityMeta.getFieldsArray(true).length);
		ctx.pgNoSchemaTable = pgNoSchemaTable;
		appendMergeIntoUsingSelect(ctx, profile, entityMeta, realTable, fromTable);
		appendMergeOnConditions(ctx, profile, entityMeta, entityMeta.getIdArray(), true);
		boolean allIds = appendMergeMatchedUpdate(sqlToyContext, ctx, profile, entityMeta, pkStrategy,
				forceUpdateFields);
		appendMergeNotMatchedInsert(ctx, profile, entityMeta, pkStrategy, sequence, isAssignPK, allIds);
		return ctx.sql.toString();
	}

	/**
	 * update 2026-9-13 拼装merge into ... using (select ...)子句:目标表头与实际输出列
	 * (各库wrapSelectFields分派、geometry/vector/json类型cast规则)
	 */
	private static void appendMergeIntoUsingSelect(MergeContext ctx, DBProfile profile, EntityMeta entityMeta,
			String realTable, String fromTable) {
		Integer dbType = profile.getDbType();
		StringBuilder sql = ctx.sql;
		String columnName;
		sql.append("merge into ");
		sql.append(realTable);
		// postgresql15+ 在set 环节不支持别名
		if (DBType.POSTGRESQL != dbType) {
			sql.append(" ta ");
		}
		sql.append(" using (select ");
		FieldMeta fieldMeta;
		// update 2026-9-7 实际输出列计数:sqlserver的rowversion列跳过输出后,逗号按实际输出列组织
		int usingCols = 0;
		String[] fieldsArray = entityMeta.getFieldsArray(true);
		int columnSize = fieldsArray.length;
		for (int i = 0; i < columnSize; i++) {
			fieldMeta = entityMeta.getFieldMeta(fieldsArray[i]);
			// update 2026-9-7 sqlserver的timestamp(rowversion)列不可写入,merge各环节整体排除
			// (判据entityMeta.isRowVersionField按目标库元数据校准,非sqlserver库不启用,自SqlServerDialectUtils迁入)
			if (DBType.SQLSERVER == dbType && entityMeta.isRowVersionField(fieldMeta)) {
				continue;
			}
			columnName = ReservedWordsUtil.convertWord(fieldMeta.getColumnName(), dbType);
			if (usingCols > 0) {
				sql.append(",");
			}
			// postgresql15+ 需要case(? as type) as column
			// postgresql14 不走merge into
			if (DBType.POSTGRESQL == dbType || DBType.KINGBASE == dbType || DBType.HIGHGO == dbType) {
				PostgreSqlDialectUtils.wrapSelectFields(sql, columnName, fieldMeta);
			} else if (DBType.GAUSSDB == dbType || DBType.OPENGAUSS == dbType || DBType.MOGDB == dbType
					|| DBType.VASTBASE == dbType || DBType.STARDB == dbType || DBType.OSCAR == dbType) {
				OpenGaussDialectUtils.wrapSelectFields(sql, columnName, fieldMeta, profile);
			} else if (DBType.H2 == dbType) {
				H2DialectUtils.wrapSelectFields(sql, columnName, fieldMeta);
			} else if (DBType.DB2 == dbType) {
				DB2DialectUtils.wrapSelectFields(sql, columnName, fieldMeta);
			} else if (DBType.DM == dbType) {
				DMDialectUtils.wrapSelectFields(sql, columnName, fieldMeta);
			} else {
				// update 2026-9-7
				// sqlserver(2008+)、oracle(23ai)支持vector类型;sqlserver(2008+)支持geometry类型
				// merge into的using select子查询中显式cast保证类型正确
				// oracle geometry改由驱动层SDO
				// STRUCT绑定(见SqlUtil.setGeometryValue),SQL层SDO_UTIL.FROM_WKTGEOMETRY
				// 包装在null参数时报ORA-29532,故还原为普通?占位;sqlserver VECTOR同样还原为裸?:实测2025版
				// cast(? as VECTOR)缺维度报"not a defined system
				// type",而字符串到vector为隐式转换(自SqlServerDialectUtils迁入)
				int extType = fieldMeta.getType();
				// 统一模式:先按数据类型分支,再在分支内部按数据库方言处理(与generateInsertSql保持一致)
				if (extType == JdbcTypes.GEOMETRY) {
					if (DBType.SQLSERVER == dbType) {
						sql.append("cast(? as geometry)");
					} else if (DBType.HANA == dbType) {
						// 2026-9-11 hana的merge using select须显式ST_GeomFromText定型
						// (ST_GEOMETRY无字符串隐式转换)
						sql.append("ST_GeomFromText(?,0)");
					} else {
						// oracle由驱动层SDO STRUCT绑定(见SqlUtil.setGeometryValue),维持裸?
						sql.append("?");
					}
				} else if (extType == JdbcTypes.VECTOR) {
					// update 2026-9-7 实测sqlserver 2025的cast(? as VECTOR)缺维度报"not a defined system
					// type",
					// 而字符串到vector为隐式转换,维持裸?
					sql.append("?");
				} else if (extType == JdbcTypes.JSON || extType == JdbcTypes.JSONB) {
					// update 2026-9-10 移除服务器级convert(json,?)门控,统一裸?:2025
					// GA实测裸?(按nvarchar传递)+matched update的
					// coalesce包裹对原生json列与nvarchar承载列双形态均成立(见下方update环节分派);
					// convert(json,?)产物为json类型值,赋给GA服务器上的存量nvarchar承载列反报
					// "Implicit conversion json to nvarchar not allowed"(服务器级探测无法区分列级承载形态,门控废弃)
					sql.append("?");
				} else if (extType == java.sql.Types.BOOLEAN && DBType.HANA == dbType) {
					// update 2026-11-22 hana merge using select裸?被推断VARCHAR,与BOOLEAN列冲突
					// ([266]inconsistent datatype VARCHAR incompatible BOOLEAN,真库实证);显式cast定型
					sql.append("cast(? as BOOLEAN)");
				} else if ((DBType.ORACLE == dbType || DBType.ORACLE11 == dbType)
						&& NativeTypeUtils.isTextLob(fieldMeta.getNativeType(), extType)) {
					// update 2026-12-23 Oracle文本LOB仅NCLOB需SQL定型:绑定阶段已按字段元数据切CLOB/NCLOB,
					// CLOB绑定下裸?的null/超长文本/merge两端同型均通过(11g/23ai真库实证),无需to_clob。
					// NCLOB在Oracle23ai的NULL参数即使setNull(NCLOB),裸?的nvl仍报ORA-12704,须保留to_nclob(?);
					// 非空NCLOB绑定与CLOB路径均正常。
					if (NativeTypeUtils.isNationalTextLob(fieldMeta.getNativeType(), extType)) {
						sql.append("to_nclob(?)");
					} else {
						sql.append("?");
					}
				} else {
					sql.append("?");
				}
				sql.append(" as ");
				sql.append(columnName);
			}
			usingCols++;
		}
		if (StringUtil.isNotBlank(fromTable)) {
			// systables单行伪表(from systables where tabid=1,等价from dual)
			sql.append(" from ").append(fromTable);
		}
	}

	/**
	 * update 2026-9-13 拼装 ) tv on ( 主键条件子句,同时产出idColumns(供insert子句复用)
	 */
	private static void appendMergeOnConditions(MergeContext ctx, DBProfile profile, EntityMeta entityMeta,
			String[] onFields, boolean fieldNames) {
		Integer dbType = profile.getDbType();
		StringBuilder sql = ctx.sql;
		String columnName;
		// 真库实测无括号on ta.id=tv.id通过;伪表见appendMergeIntoUsingSelect的fromTable分支)
		sql.append(SqlToyConstants.MERGE_ALIAS_ON);
		// 组织on部分的主键(或无主键时的唯一索引列)条件判断
		for (int i = 0, n = onFields.length; i < n; i++) {
			columnName = fieldNames ? entityMeta.getColumnName(onFields[i]) : onFields[i];
			columnName = ReservedWordsUtil.convertWord(columnName, dbType);
			if (i > 0) {
				sql.append(" and ");
				ctx.idColumns.append(",");
			}
			// 不支持别名
			if (DBType.POSTGRESQL == dbType) {
				sql.append(ctx.pgNoSchemaTable + ".");
			} else {
				sql.append("ta.");
			}
			sql.append(columnName).append("=tv.").append(columnName);
			ctx.idColumns.append("ta.").append(columnName);
		}
		sql.append(" ) ");
	}

	/**
	 * update 2026-9-13 拼装 when matched then update
	 * 子句(nvl包裹/sqlserver的isnull、coalesce与decimal定长cast等方言分派),
	 * 同一字段循环内顺带组织非主键列与其values (供when not matched then insert子句消费,共享循环是本质复杂度不硬拆)
	 *
	 * @return 是否全部字段都是主键(无update环节,insert子句按全主键形态组织)
	 */
	private static boolean appendMergeMatchedUpdate(SqlToyContext sqlToyContext, MergeContext ctx, DBProfile profile,
			EntityMeta entityMeta, PKStrategy pkStrategy, String[] forceUpdateFields) {
		String isNullFunction = profile.getNullFunction();
		Integer dbType = profile.getDbType();
		StringBuilder sql = ctx.sql;
		String columnName;
		FieldMeta fieldMeta;
		String currentTimeStr;
		// 排除id的其他字段信息
		StringBuilder insertRejIdCols = ctx.insertRejIdCols;
		StringBuilder insertRejIdColValues = ctx.insertRejIdColValues;
		IgnoreKeyCaseMap<String, Object> createUnifyFields = ctx.createUnifyFields;
		// 修改/新增环节的时间取值集合(创建时间、最后修改时间等取数据库时间)
		IgnoreCaseSet createSqlTimeFields = ctx.createSqlTimeFields;
		IgnoreCaseSet updateSqlTimeFields = ctx.updateSqlTimeFields;
		IgnoreCaseSet forceUpdateSqlTimeFields = ctx.forceUpdateSqlTimeFields;
		String[] rejectIdFieldArray = entityMeta.getRejectIdFieldArray(true);
		// 是否全部是ID,匹配上则无需进行更新，只需将未匹配上的插入即可
		boolean allIds = (rejectIdFieldArray == null);
		// update 2024-7-21 sqlInterceptor场景下,merge into on (条件) update 需要跳过on中存在的字段
		// (sqlToyContext为null时为第三方直调工具类的兼容路径,无拦截器可取)
		IgnoreCaseSet tenantFields = (sqlToyContext == null) ? new IgnoreCaseSet()
				: getTenantFields(sqlToyContext.getSqlInterceptors(), entityMeta, OperateType.saveOrUpdate);
		if (!allIds) {
			// update 操作
			sql.append(SqlToyConstants.MERGE_UPDATE);
			int rejectIdColumnSize = rejectIdFieldArray.length;
			// 需要被强制修改的字段
			HashSet<String> fupc = new HashSet<String>();
			if (forceUpdateFields != null) {
				for (String field : forceUpdateFields) {
					fupc.add(ReservedWordsUtil.convertWord(entityMeta.getColumnName(field), dbType));
				}
			}
			String defaultValue;
			boolean ignoreUpdate = false;
			boolean notFirst = false;
			int insCols = 0;
			// update 只针对非主键字段进行修改
			for (int i = 0; i < rejectIdColumnSize; i++) {
				fieldMeta = entityMeta.getFieldMeta(rejectIdFieldArray[i]);
				// update 2026-9-7
				// sqlserver的rowversion列在update/insert环节均不参与(自SqlServerDialectUtils迁入)
				if (DBType.SQLSERVER == dbType && entityMeta.isRowVersionField(fieldMeta)) {
					continue;
				}
				columnName = ReservedWordsUtil.convertWord(fieldMeta.getColumnName(), dbType);
				ignoreUpdate = tenantFields.contains(fieldMeta.getFieldName());
				// 修改字段
				currentTimeStr = SqlUtil.getDBTime(dbType, fieldMeta, updateSqlTimeFields);
				// 被统一sqlInterceptor中on 中增加了条件，update不能修改
				if (!ignoreUpdate) {
					if (notFirst) {
						sql.append(",");
					}
					// postgresql15+ 不支持别名
					if (DBType.POSTGRESQL != dbType) {
						sql.append(" ta.");
					}
					sql.append(columnName).append("=");
					if (null != currentTimeStr && forceUpdateSqlTimeFields.contains(fieldMeta.getFieldName())) {
						sql.append(currentTimeStr);
					} else if (fupc.contains(columnName)) {
						sql.append("tv.").append(columnName);
					} else {
						// update 2026-9-10 oracle的SDO_GEOMETRY换full镜像实测:using
						// select裸?以驱动STRUCT绑定(MDSYS.SDO_GEOMETRY)定型后,
						// nvl(tv.g,ta.g)同型可行,非null更新生效、null参数保留原值(弹性语义完整),统一纳入nvl包裹
						// 注意逻辑，nvl(tv.field,ta.field) 不要改变
						// sqlserver的JSON/JSONB列改coalesce包裹(与getUpdateSql的SQLSERVER+JSON分派同款):isnull取首参类型
						// (tv侧裸?按nvarchar传递),原生json列报"Implicit conversion json to nvarchar not
						// allowed";
						// coalesce按类型优先级解析,2025 GA实测裸?+coalesce对原生json列与nvarchar承载列双形态均为
						// 更新生效、null保留原值
						if (DBType.SQLSERVER == dbType
								&& (fieldMeta.getType() == JdbcTypes.JSON || fieldMeta.getType() == JdbcTypes.JSONB)) {
							sql.append("coalesce");
						} else {
							sql.append(isNullFunction);
						}
						// 驱动声明为高精度decimal(BatchUpdateException精度超限,真库实测),
						// update set的nvl内对tv列按列定义cast定型(同sqlserver decimal模式)
						if (DBType.SQLSERVER == dbType && fieldMeta.getType() == java.sql.Types.DECIMAL) {
							// update 2026-9-7
							// sqlserver经isnull赋值会丢decimal小数位,cast定长保精度(自SqlServerDialectUtils迁入)
							int decimalLength = (fieldMeta.getLength() > 35) ? fieldMeta.getLength() : 35;
							int decimalScale = (fieldMeta.getScale() > 5) ? fieldMeta.getScale() : 5;
							sql.append("(cast(tv.").append(columnName)
									.append(" as decimal(" + decimalLength + "," + decimalScale + "))");
						} else {
							sql.append("(tv.").append(columnName);
						}
						sql.append(",");
						if (null != currentTimeStr) {
							sql.append(currentTimeStr);
						} else {
							// postgresql15 set环节不支持别名
							if (DBType.POSTGRESQL == dbType) {
								sql.append(ctx.pgNoSchemaTable + ".");
							} else {
								sql.append("ta.");
							}
							sql.append(columnName);
						}
						sql.append(")");
					}
					notFirst = true;
				}
				if (insCols > 0) {
					insertRejIdCols.append(",");
					insertRejIdColValues.append(",");
				}
				insertRejIdCols.append(columnName);
				insCols++;
				// 新增
				currentTimeStr = SqlUtil.getDBTime(dbType, fieldMeta, createSqlTimeFields);
				if (null != currentTimeStr && forceUpdateSqlTimeFields.contains(fieldMeta.getFieldName())) {
					insertRejIdColValues.append(currentTimeStr);
				} else {
					// 将创建人、创建时间等模拟成默认值
					defaultValue = DialectExtUtils.getInsertDefaultValue(createUnifyFields, profile, fieldMeta);
					// 存在默认值
					if (null != defaultValue) {
						insertRejIdColValues.append(isNullFunction);
						insertRejIdColValues.append("(").append("tv." + columnName).append(",");
						DialectExtUtils.processDefaultValue(insertRejIdColValues, dbType, fieldMeta, defaultValue);
						insertRejIdColValues.append(")");
					} else {
						if (null != currentTimeStr) {
							insertRejIdColValues.append(isNullFunction);
							insertRejIdColValues.append("(").append("tv." + columnName).append(",");
							insertRejIdColValues.append(currentTimeStr);
							insertRejIdColValues.append(")");
						} else {
							insertRejIdColValues.append("tv." + columnName);
						}
					}
				}
			}
		}
		return allIds;
	}

	/**
	 * update 2026-9-13 拼装 when not matched then insert 子句
	 * (allIds全主键/SEQUENCE/IDENTITY/默认tv镜像四种形态)
	 */
	private static void appendMergeNotMatchedInsert(MergeContext ctx, DBProfile profile, EntityMeta entityMeta,
			PKStrategy pkStrategy, String sequence, boolean isAssignPK, boolean allIds) {
		String isNullFunction = profile.getNullFunction();
		Integer dbType = profile.getDbType();
		StringBuilder sql = ctx.sql;
		String columnName;
		sql.append(SqlToyConstants.MERGE_INSERT);
		sql.append(" (");
		StringBuilder insertRejIdCols = ctx.insertRejIdCols;
		StringBuilder insertRejIdColValues = ctx.insertRejIdColValues;
		String idsColumnStr = ctx.idColumns.toString();
		// 不考虑只有一个字段且还是主键的情况
		if (allIds) {
			sql.append(idsColumnStr.replace("ta.", ""));
			sql.append(") values (");
			sql.append(idsColumnStr.replace("ta.", "tv."));
		} else {
			sql.append(insertRejIdCols.toString());
			// sequence方式主键(pkStrategy为null时@Id未配strategy/generator,判空防御避免NPE)
			if (PKStrategy.SEQUENCE.equals(pkStrategy)) {
				columnName = entityMeta.getColumnName(entityMeta.getIdArray()[0]);
				columnName = ReservedWordsUtil.convertWord(columnName, dbType);
				sql.append(",");
				sql.append(columnName);
				sql.append(") values (");
				sql.append(insertRejIdColValues).append(",");
				if (isAssignPK) {
					sql.append(isNullFunction);
					sql.append("(tv.").append(columnName).append(",");
					sql.append(sequence).append(") ");
				} else {
					sql.append(sequence);
				}
			} else if (PKStrategy.IDENTITY.equals(pkStrategy)) {
				columnName = entityMeta.getColumnName(entityMeta.getIdArray()[0]);
				columnName = ReservedWordsUtil.convertWord(columnName, dbType);
				if (isAssignPK) {
					sql.append(",");
					sql.append(columnName);
				}
				sql.append(") values (");
				// identity 模式insert无需写插入该字段语句
				sql.append(insertRejIdColValues);
				if (isAssignPK) {
					sql.append(",").append("tv.").append(columnName);
				}
			} else {
				sql.append(",");
				sql.append(idsColumnStr.replace("ta.", ""));
				sql.append(") values (");
				sql.append(insertRejIdColValues).append(",");
				sql.append(idsColumnStr.replace("ta.", "tv."));
			}
		}
		sql.append(")");
	}

	/**
	 * update 2026-9-13 merge into形态saveOrUpdateSql的构建上下文:持有贯穿各拼装阶段的 sql
	 * builder与跨阶段共享的中间产物
	 * (idColumns由on条件段产出、insert子句消费;insertRejIdCols/ColValues由matched update段产出、not
	 * matched insert子句消费)
	 */
	private static class MergeContext {
		final StringBuilder sql;
		final IgnoreKeyCaseMap<String, Object> createUnifyFields;
		final IgnoreCaseSet createSqlTimeFields;
		final IgnoreCaseSet updateSqlTimeFields;
		final IgnoreCaseSet forceUpdateSqlTimeFields;
		// postgresql15+ 不支持别名,目标表列限定只能用不带schema的表名(schema.table.col三段式列引用非法)
		String pgNoSchemaTable;
		// on条件中的主键列
		StringBuilder idColumns = new StringBuilder();
		// 排除id的其他字段与其values
		StringBuilder insertRejIdCols = new StringBuilder();
		StringBuilder insertRejIdColValues = new StringBuilder();

		MergeContext(IgnoreKeyCaseMap<String, Object> createUnifyFields, IgnoreCaseSet createSqlTimeFields,
				IgnoreCaseSet updateSqlTimeFields, IgnoreCaseSet forceUpdateSqlTimeFields, int columnSize) {
			this.sql = new StringBuilder(columnSize * 30 + 100);
			this.createUnifyFields = createUnifyFields;
			this.createSqlTimeFields = createSqlTimeFields;
			this.updateSqlTimeFields = updateSqlTimeFields;
			this.forceUpdateSqlTimeFields = forceUpdateSqlTimeFields;
		}
	}

	/**
	 * 处理加工对象基于dm、oceanbase、oracle数据库的saveIgnoreExist(merge into只插不改形态)
	 *
	 * @update Date:2026-9-14 自DialectExtUtils迁入并复用getSaveOrUpdateSql的公共拼装方法
	 *         (appendMergeIntoUsingSelect/appendMergeOnConditions), on条件支持无主键时
	 *         以唯一索引列替代; insert列组织与MERGE_INSERT形态保留自身版本
	 *         (无createUnifyFields默认值与update子句, 多pkStrategy==null分支)
	 */
	public static String mergeIgnore(IUnifyFieldsHandler unifyFieldsHandler, DBProfile profile, EntityMeta entityMeta,
			PKStrategy pkStrategy, String fromTable, String sequence, boolean isAssignPK, String tableName) {
		String isNullFunction = profile.getNullFunction();
		Integer dbType = profile.getDbType();
		String realTable = entityMeta.getSchemaTable(tableName, dbType);
		// postgresql15+ 不支持别名,目标表列限定只能用不带schema的表名(schema.table.col三段式列引用非法)
		String pgNoSchemaTable = ReservedWordsUtil
				.convertWord((StringUtil.isBlank(tableName)) ? entityMeta.getTableName() : tableName, dbType);
		if (entityMeta.getSchema() != null && pgNoSchemaTable.startsWith(entityMeta.getSchema().concat("."))) {
			pgNoSchemaTable = pgNoSchemaTable.substring(entityMeta.getSchema().length() + 1);
		}
		if (entityMeta.getIdArray() == null && entityMeta.getUniqueIndex() == null) {
			return DialectExtUtils.generateInsertSql(unifyFieldsHandler, profile, entityMeta, pkStrategy, sequence,
					isAssignPK, realTable);
		}
		// sql 缓存，避免每次重复产生
		// update 2026-11-15
		// key同步纳入unifyFieldsHandler与DBProfile维度(与insert/insertIgnore一致)
		String sqlCacheKey = DialectExtUtils.getCacheKey(entityMeta, tableName, profile, pkStrategy, unifyFieldsHandler,
				sequence, isAssignPK);
		// mergeIgnore SQL还拼接了fromTable作为数据源,必须进入key,避免不同来源表复用同一merge语句
		sqlCacheKey = sqlCacheKey + "|from=" + ((fromTable == null) ? "-" : fromTable);
		String mergeIgnoreSql = mergeIgnoreSqlCache.get(sqlCacheKey);
		if (null != mergeIgnoreSql) {
			return mergeIgnoreSql;
		}
		// 创建记录时，创建时间、最后修改时间等取数据库时间
		IgnoreCaseSet createSqlTimeFields = (unifyFieldsHandler == null
				|| unifyFieldsHandler.createSqlTimeFields() == null) ? new IgnoreCaseSet()
						: unifyFieldsHandler.createSqlTimeFields();
		IgnoreCaseSet forceUpdateSqlTimeFields = new IgnoreCaseSet();
		if (unifyFieldsHandler != null && unifyFieldsHandler.forceUpdateFields() != null) {
			forceUpdateSqlTimeFields = unifyFieldsHandler.forceUpdateFields();
		}
		MergeContext ctx = new MergeContext(null, createSqlTimeFields, new IgnoreCaseSet(), forceUpdateSqlTimeFields,
				entityMeta.getFieldsArray(true).length);
		ctx.pgNoSchemaTable = pgNoSchemaTable;
		StringBuilder sql = ctx.sql;
		String columnName;
		appendMergeIntoUsingSelect(ctx, profile, entityMeta, realTable, fromTable);
		boolean hasId = (entityMeta.getIdArray() == null) ? false : true;
		String[] fields = hasId ? entityMeta.getIdArray() : entityMeta.getUniqueIndex().getColumns();
		appendMergeOnConditions(ctx, profile, entityMeta, fields, hasId);
		// 排除id的其他字段信息
		StringBuilder insertRejIdCols = ctx.insertRejIdCols;
		StringBuilder insertRejIdColValues = ctx.insertRejIdColValues;
		// 是否全部是ID,insert 按主键来构造语句
		String[] rejectIdFieldArray = entityMeta.getRejectIdFieldArray(true);
		boolean allIds = (rejectIdFieldArray == null);
		String currentTimeStr;
		// 部分主键，则按非主键来构造insert字段
		if (!allIds) {
			int rejectIdColumnSize = rejectIdFieldArray.length;
			int insCols = 0;
			for (int i = 0; i < rejectIdColumnSize; i++) {
				FieldMeta fieldMeta = entityMeta.getFieldMeta(rejectIdFieldArray[i]);
				// update 2026-9-7 sqlserver的rowversion列在insert环节同样不参与(自SqlServerDialectUtils迁入)
				if (DBType.SQLSERVER == dbType && entityMeta.isRowVersionField(fieldMeta)) {
					continue;
				}
				columnName = ReservedWordsUtil.convertWord(fieldMeta.getColumnName(), dbType);
				if (insCols > 0) {
					insertRejIdCols.append(",");
					insertRejIdColValues.append(",");
				}
				insertRejIdCols.append(columnName);
				// 使用数据库时间nvl(tv.field,current_timestamp)
				currentTimeStr = SqlUtil.getDBTime(dbType, fieldMeta, createSqlTimeFields);
				if (null != currentTimeStr) {
					if (forceUpdateSqlTimeFields.contains(fieldMeta.getFieldName())) {
						insertRejIdColValues.append(currentTimeStr);
					} else {
						insertRejIdColValues.append(isNullFunction);
						insertRejIdColValues.append("(tv.").append(columnName);
						insertRejIdColValues.append(",").append(currentTimeStr);
						insertRejIdColValues.append(")");
					}
				} else {
					insertRejIdColValues.append("tv.").append(columnName);
				}
				insCols++;
			}
		}
		// 主键未匹配上则进行插入操作
		sql.append(SqlToyConstants.MERGE_INSERT);
		sql.append(" (");
		String idsColumnStr = ctx.idColumns.toString();
		// 不考虑只有一个字段且还是主键的情况
		if (allIds) {
			sql.append(idsColumnStr.replace("ta.", ""));
			sql.append(") values (");
			sql.append(idsColumnStr.replace("ta.", "tv."));
		} else {
			sql.append(insertRejIdCols.toString());
			// 无主键
			if (pkStrategy == null) {
				sql.append(") values (");
				sql.append(insertRejIdColValues);
			} else {
				// sequence方式主键
				if (PKStrategy.SEQUENCE.equals(pkStrategy)) {
					columnName = entityMeta.getColumnName(entityMeta.getIdArray()[0]);
					columnName = ReservedWordsUtil.convertWord(columnName, dbType);
					sql.append(",");
					sql.append(columnName);
					sql.append(") values (");
					sql.append(insertRejIdColValues).append(",");
					if (isAssignPK) {
						sql.append(isNullFunction);
						sql.append("(tv.").append(columnName).append(",");
						sql.append(sequence).append(") ");
					} else {
						sql.append(sequence);
					}
				} else if (PKStrategy.IDENTITY.equals(pkStrategy)) {
					columnName = entityMeta.getColumnName(entityMeta.getIdArray()[0]);
					columnName = ReservedWordsUtil.convertWord(columnName, dbType);
					if (isAssignPK) {
						sql.append(",");
						sql.append(columnName);
					}
					sql.append(") values (");
					// identity 模式insert无需写插入该字段语句
					sql.append(insertRejIdColValues);
					if (isAssignPK) {
						sql.append(",").append("tv.").append(columnName);
					}
				} else {
					sql.append(",");
					sql.append(idsColumnStr.replace("ta.", ""));
					sql.append(") values (");
					sql.append(insertRejIdColValues).append(",");
					sql.append(idsColumnStr.replace("ta.", "tv."));
				}
			}
		}
		sql.append(")");
		mergeIgnoreSql = sql.toString();
		if (mergeIgnoreSqlCache.size() < 256) {
			mergeIgnoreSqlCache.put(sqlCacheKey, mergeIgnoreSql);
		}
		return mergeIgnoreSql;
	}

	// POJO 对应的merge into not match insert语句缓存
	private static ConcurrentHashMap<String, String> mergeIgnoreSqlCache = new ConcurrentHashMap<String, String>(256);

	/**
	 * 获取参与条件过滤的租户字段
	 * 
	 * @param sqlInterceptors
	 * @param entityMeta
	 * @param operateType
	 * @return
	 */
	public static IgnoreCaseSet getTenantFields(List<SqlInterceptor> sqlInterceptors, EntityMeta entityMeta,
			OperateType operateType) {
		IgnoreCaseSet result = new IgnoreCaseSet();
		if (sqlInterceptors == null || sqlInterceptors.isEmpty()) {
			return result;
		}
		String[] fields;
		for (SqlInterceptor sqlInterceptor : sqlInterceptors) {
			fields = sqlInterceptor.tenantFieldNames(entityMeta, operateType);
			if (fields != null) {
				for (String str : fields) {
					if (null != str) {
						result.add(str);
					}
				}
			}
		}
		return result;
	}

	/**
	 * 产生对象update的语句
	 * 
	 * @param unifyFieldsHandler
	 * @param profile
	 * @param entityMeta
	 * @param forceUpdateFields
	 * @param tableName          已经增加了schema
	 * @return
	 */
	private static String generateUpdateSql(IUnifyFieldsHandler unifyFieldsHandler, DBProfile profile,
			EntityMeta entityMeta, String[] forceUpdateFields, String tableName) {
		String nullFunction = profile.getNullFunction();
		Integer dbType = profile.getDbType();
		if (entityMeta.getIdArray() == null) {
			return null;
		}
		StringBuilder sql = new StringBuilder(entityMeta.getFieldsArray(true).length * 30 + 30);
		sql.append(" update  ");
		// 已经增加了schema
		sql.append(tableName);
		sql.append(" set ");
		String columnName;
		// 需要被强制修改的字段
		HashSet<String> fupc = new HashSet<String>();
		if (forceUpdateFields != null) {
			for (String field : forceUpdateFields) {
				fupc.add(ReservedWordsUtil.convertWord(entityMeta.getColumnName(field), dbType));
			}
		}
		FieldMeta fieldMeta;
		IgnoreCaseSet updateSqlTimeFields = new IgnoreCaseSet();
		if (unifyFieldsHandler != null && unifyFieldsHandler.updateSqlTimeFields() != null) {
			updateSqlTimeFields = unifyFieldsHandler.updateSqlTimeFields();
		}
		// kingbase/gaussdb同为pg内核,bytea未定型参数同样需要cast(2023-06-11误删,现恢复)
		boolean convertBlob = (dbType == DBType.POSTGRESQL || dbType == DBType.POSTGRESQL14 || dbType == DBType.GAUSSDB
				|| dbType == DBType.KINGBASE || dbType == DBType.HIGHGO);
		boolean isMSsql = (dbType == DBType.SQLSERVER);
		int meter = 0;
		int decimalLength;
		int decimalScale;
		String currentTimeStr;
		String[] rejectIdFieldArray = entityMeta.getRejectIdFieldArray(true);
		for (int i = 0, n = rejectIdFieldArray.length; i < n; i++) {
			fieldMeta = entityMeta.getFieldMeta(rejectIdFieldArray[i]);
			// update 2026-9-5 排除sqlserver
			// timestamp类型:判据按目标库元数据校准,规避oracle迁移场景误伤datetime2业务列
			if (!(isMSsql && entityMeta.isRowVersionField(fieldMeta))) {
				columnName = ReservedWordsUtil.convertWord(fieldMeta.getColumnName(), dbType);
				if (meter > 0) {
					sql.append(",");
				}
				sql.append(columnName);
				sql.append("=");
				// 判断强制修改
				if (fupc.contains(columnName)) {
					// update 2026-11-22 vastbase boolean强制更新须cast(? as
					// boolean):裸?+setString/setNull
					// 经驱动发varchar/smallint与boolean列拒收(真库实证U1/U2);cast定型后值与null均可行(U5/U7)
					if (fieldMeta.getType() == java.sql.Types.BOOLEAN && dbType == DBType.VASTBASE) {
						sql.append("cast(? as boolean)");
					} else {
						sql.append("?");
					}
				} else {
					String defaultColName = columnName;
					// update 2026-9-7 注意这里nvl的逻辑是数据弹性修改，请不要随意去除
					// 实测部分库的nvl/isnull对geometry/json类型对物理不支持(dm -5403参数不兼容/db2 -408值转换失败/
					// ob 5083 Invalid data type/sqlserver udt转换不支持),这些库组合以coalesce包裹替代(实测coalesce接受
					// geometry/json类型对,null不覆盖原值语义完整保持);其余库沿用nullFunction
					String wrapFunc = nullFunction;
					// 直赋形态(不包裹null保持函数):部分库扩展类型无法参与类型合并
					boolean directAssign = false;
					if (fieldMeta.getType() == JdbcTypes.GEOMETRY && (dbType == DBType.DM || dbType == DBType.DB2
							|| dbType == DBType.OCEANBASE || profile.isOceanBase() || dbType == DBType.SQLSERVER)) {
						wrapFunc = "coalesce";
					} else if ((fieldMeta.getType() == JdbcTypes.JSON || fieldMeta.getType() == JdbcTypes.JSONB)
							&& dbType == DBType.SQLSERVER) {
						wrapFunc = "coalesce";
					} else if (fieldMeta.getType() == JdbcTypes.VECTOR
							&& (dbType == DBType.OCEANBASE || profile.isOceanBase())) {
						// update 2026-9-10 ob
						// 4.3.5实测vector列(ob内部为array类型)null保持包裹全形态失败:coalesce(?,col)/coalesce(col,?)
						// 报"merge array with other type is not supported"(1235)、ifnull(col,?)报5083
						// Invalid data type、
						// case when同报merge array、cast(? as vector)语法不支持——唯一可行形态为直赋col=?(null将覆盖原值,
						// ob vector更新的能力边界,与geometry/json的coalesce可行结论不同)
						directAssign = true;
					} else if (fieldMeta.getType() == java.sql.Types.BLOB && dbType == DBType.STARROCKS) {
						// update 2026-11-22 starrocks VARBINARY列coalesce类型合并失败:setBytes的hex串被推断
						// DECIMAL,coalesce(?,col)/coalesce(cast(? as VARBINARY),col)/内联X'..'均报Cannot
						// cast
						// DECIMAL to VARBINARY(真库A/B实证);直赋col=?+setBytes可行(同ob vector能力边界,
						// null参数将覆盖原值,非null更新生效)
						directAssign = true;
					}
					// 强调:这里必须要加类似nvl(?,col)模式，逻辑就是弹性修改(directAssign直赋形态除外)
					if (!directAssign) {
						sql.append(wrapFunc).append("(");
					}
					// 统一模式:先按数据类型分支,类型内再按数据库分派
					if (fieldMeta.getType() == JdbcTypes.GEOMETRY) {
						// geometry: 函数名按库分派;ob的ifnull对geometry类型对拒绝(5083),
						// 用coalesce包裹(实测coalesce+ST_GeomFromText参数化null保持可行)
						if (dbType == DBType.DM) {
							sql.append("DMGEO.ST_GeomFromText(?,0)");
						} else if (dbType == DBType.DB2) {
							// update 2026-9-10
							// 按GSE探测+nativeType分派(12.1起内置引擎与GSE可并存,纯版本分派会在GSE列上误选内置函数报-408),
							// 详见db2GeomFromTextWrap
							sql.append(DialectExtUtils.db2GeomFromTextWrap(fieldMeta));
						} else if (dbType == DBType.SQLSERVER) {
							sql.append("geometry::STGeomFromText(?,0)");
						} else if (dbType == DBType.OCEANBASE) {
							sql.append("ST_GeomFromText(?,0)");
						} else if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.TIDB) {
							sql.append("ST_GeomFromText(?,0)");
						} else if (dbType == DBType.HANA) {
							// 2026-9-11 hana的ST_GEOMETRY无字符串隐式转换,构造函数与mysql系同名同参
							sql.append("ST_GeomFromText(?,0)");
						} else if (dbType == DBType.KINGBASE) {
							sql.append("cast(? as geometry)");
						} else {
							sql.append("?");
						}
					} else if (fieldMeta.getType() == JdbcTypes.VECTOR) {
						if (dbType == DBType.OCEANBASE || profile.isOceanBase()) {
							sql.append("?");
						} else if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57) {
							// update 2026-9-6 实测mysql
							// 9.x的vector列update裸?+setString报类型转换错误,以string_to_vector(?)包装
							sql.append("string_to_vector(?)");
						} else if (dbType == DBType.GAUSSDB || dbType == DBType.VASTBASE) {
							// update 2026-9-10 vastbase G100
							// 3.0实测向量类型名为floatvector(无vector别名),cast+外层nvl包裹两端同型,
							// null不覆盖原值语义保持(nvl('[7,8,9]'::floatvector,v)实库验证可行);gaussdb企业版同型floatvector,
							// 与setVectorValue/OpenGaussDialectUtils既有分派对齐
							sql.append("cast(? as floatvector)");
						} else if (dbType == DBType.KINGBASE || dbType == DBType.OPENGAUSS || dbType == DBType.MOGDB
								|| dbType == DBType.STARDB) {
							// update 2026-9-10 og7内核nvl/coalesce(?,vector)裸?绑定报"could not convert type
							// vector to text"(unknown参数被内核降解为text),
							// 以cast产生类型化表达式后nvl两端同型,null不覆盖原值语义完整保持(实库验证null更新后原值保留,非null更新生效);
							// kingbase(og同源内核)同型;og同源内核mogdb/stardb统一纳入该分派
							// oscar摘除:驱动jar解包实证传统Oscar(com.oscar.Driver)为老pgjdbc深度魔改衍生(默认Oracle兼容模式),
							// 非og同源内核,无vector类型亦无PGobject同构类,cast(? as vector)必败,回归裸?+setString
							// (神通openGauss版走opengauss驱动识别为OPENGAUSS,不落本分派)
							sql.append("cast(? as vector)");
						} else {
							// 其余数据库裸?绑定(实测隐式转换可行)
							sql.append("?");
						}
					} else if (fieldMeta.getType() == JdbcTypes.JSON || fieldMeta.getType() == JdbcTypes.JSONB) {
						// update 2026-9-10
						// oscar摘除:传统Oscar无json类型(json数据以CLOB/VARCHAR列承载,社区7.0.8实测),cast(? as json)必败,
						// 裸?+setString为正确形态(驱动jar解包实证非og同源内核,详见上方vector分派注释)
						if (dbType == DBType.OPENGAUSS || dbType == DBType.GAUSSDB || dbType == DBType.VASTBASE
								|| dbType == DBType.MOGDB || dbType == DBType.STARDB || dbType == DBType.KINGBASE) {
							sql.append("cast(? as ").append((fieldMeta.getType() == JdbcTypes.JSONB) ? "jsonb" : "json")
									.append(")");
						} else {
							// 其余数据库裸?绑定(json参数经JSONTypeUtil按json类型绑定)
							sql.append("?");
						}
					} // 2020-6-13 修复postgresql\kingbase bytea类型处理错误
					else if (fieldMeta.getType() == JdbcTypes.BLOB) {
						if (convertBlob && "byte[]".equals(fieldMeta.getFieldType())) {
							sql.append("cast(? as bytea)");
						} else if (dbType == DBType.DM) {
							// update 2026-12-25 DM BLOB列弹性修改与文本LOB对称:null参数裸?被定型后
							// coalesce(?,BLOB列)报"无效的数据类型"(真库实证update/updateAll均失败);
							// cast(? as BLOB)定型后两端同型,null保留原值/非null赋值均正常
							sql.append("cast(? as BLOB)");
						} else {
							// starrocks VARBINARY经上方directAssign直赋col=?+setBytes(真库实证可行),
							// 不可cast(? as VARBINARY):hex串被推断DECIMAL,cast DECIMAL→VARBINARY失败
							sql.append("?");
						}
					} else if (fieldMeta.getType() == java.sql.Types.BOOLEAN
							&& (dbType == DBType.VASTBASE || dbType == DBType.HANA || dbType == DBType.OPENGAUSS
									|| dbType == DBType.GAUSSDB || dbType == DBType.MOGDB || dbType == DBType.STARDB)) {
						// update 2026-11-22 vastbase
						// boolean:驱动setBoolean发smallint拒收,绑定setObject(文本,OTHER)(见SqlUtil),
						// update以cast(? as
						// boolean)定型,nvl两端同型(varchar→boolean可cast,smallint→boolean非法,真库实证)
						// update 2026-11-22 hana boolean:coalesce(?,flag)的裸?被推断VARCHAR,报
						// [266]inconsistent datatype VARCHAR incompatible BOOLEAN(真库实证);cast(? as
						// boolean)
						// 后coalesce两端同型通过(merge路径的同类cast由DialectUtils merge分支承担)
						// update 2026-12-23 openGauss系(OPENGAUSS/GAUSSDB/MOGDB/STARDB):coalesce(?,flag)
						// 裸?按smallint(setBoolean)/varchar(setString)定型,报COALESCE types smallint and
						// boolean cannot be matched(真库实证);cast(? as boolean)定型后各绑定均通过
						sql.append("cast(? as boolean)");
					} else if (dbType == DBType.DM && DMDialectUtils.isTextLobField(fieldMeta)) {
						// update 2026-12-23 DM TEXT/CLOB列弹性修改:null参数被定型为VARCHAR后coalesce结果类型退化为
						// VARCHAR(32767),列中已有数据超长时报"-6108 字符串截断"(setNull(CLOB)同样失败,且结果类型
						// 随该SQL首次执行的参数类型而定,行为不稳定;真库实证);cast(? as CLOB)定型后两端同型,
						// null保持原值/非null赋值(setString/setClob)均正常
						sql.append("cast(? as CLOB)");
					} else if (dbType == DBType.DM && (fieldMeta.getType() == java.sql.Types.BINARY
							|| NativeTypeUtils.isBinaryLob(fieldMeta.getNativeType(), null))) {
						// update 2026-12-25
						// DM二进制LOB弹性修改与文本分支/merge侧(DMDialectUtils.wrapSelectFields)同口径:
						// jdbcType=VARBINARY+nativeType=blob族(quickvo按mysql源生成)或BINARY,达梦实际列为BLOB,
						// 裸?的coalesce报"无效的数据类型"(真库实证);cast(? as BLOB)定型后null保留/长值赋值均正常。
						// 普通VARBINARY(nativeType非blob族)与merge侧一致保持裸?,不误伤
						sql.append("cast(? as BLOB)");
					} else if ((dbType == DBType.ORACLE || dbType == DBType.ORACLE11)
							&& NativeTypeUtils.isTextLob(fieldMeta.getNativeType(), fieldMeta.getType())) {
						// update 2026-12-23 Oracle文本LOB仅NCLOB需SQL定型:绑定阶段已按字段元数据切CLOB/NCLOB,
						// CLOB绑定下裸?的null保留/超长文本(60000字节)在11g/23ai均通过,无需to_clob。
						// NCLOB列在Oracle23ai的NULL参数即使setNull(NCLOB),裸?的nvl仍报ORA-12704,须保留to_nclob(?);
						// 非空NCLOB绑定与CLOB路径均正常。
						if (NativeTypeUtils.isNationalTextLob(fieldMeta.getNativeType(), fieldMeta.getType())) {
							sql.append("to_nclob(?)");
						} else {
							sql.append("?");
						}
					} else {
						// 解决sqlserver decimal 类型小数位丢失问题
						if (isMSsql && fieldMeta.getType() == java.sql.Types.DECIMAL) {
							decimalLength = (fieldMeta.getLength() > 35) ? fieldMeta.getLength() : 35;
							decimalScale = (fieldMeta.getScale() > 5) ? fieldMeta.getScale() : 5;
							sql.append("cast(? as decimal(" + decimalLength + "," + decimalScale + "))");
						} else {
							// 2023-5-11 这里待完善修改时间取数据库时间问题nvl(?,current_timestamp)
							currentTimeStr = SqlUtil.getDBTime(dbType, fieldMeta, updateSqlTimeFields);
							if (null != currentTimeStr) {
								defaultColName = currentTimeStr;
							}
							sql.append("?");
						}
					}
					// nvl的收尾(directAssign直赋形态无包裹无需收尾)
					if (!directAssign) {
						sql.append(",").append(defaultColName).append(")");
					}
				}
				meter++;
			}
		}
		sql.append(" where ");
		for (int i = 0, n = entityMeta.getIdArray().length; i < n; i++) {
			columnName = entityMeta.getColumnName(entityMeta.getIdArray()[i]);
			columnName = ReservedWordsUtil.convertWord(columnName, dbType);
			if (i > 0) {
				sql.append(" and ");
			}
			sql.append(columnName);
			sql.append("=?");
		}
		return sql.toString();
	}

	/**
	 * 加载获取单笔数据库记录
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param sql
	 * @param entityMeta
	 * @param entity
	 * @param cascadeTypes
	 * @param conn
	 * @param profile
	 * @return
	 * @throws Exception
	 */
	public static Serializable load(final SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig, String sql,
			EntityMeta entityMeta, Serializable entity, boolean onlySubTables, List<Class> cascadeTypes,
			Connection conn, DBProfile profile, final Integer queryTimeout) throws Exception {
		Integer dbType = profile.getDbType();
		Object[] pkValues = BeanUtil.reflectBeanToAry(entity, entityMeta.getIdArray());
		// 检查主键值是否合法
		for (int i = 0; i < pkValues.length; i++) {
			if (StringUtil.isBlank(pkValues[i])) {
				throw new IllegalArgumentException(entityMeta.getSchemaTable(null, dbType)
						+ " load method must assign value for pk,null pk field is:" + entityMeta.getIdArray()[i]);
			}
		}
		SqlToyResult sqlToyResult = null;
		Serializable result = null;
		// 加载主表
		if (!onlySubTables) {
			sqlToyResult = SqlConfigParseUtils.processSql(sql, entityMeta.getIdArray(), pkValues, profile.getDialect());
			// 加密字段解密
			DecryptHandler decryptHandler = null;
			if (entityMeta.getSecureColumns() != null) {
				decryptHandler = new DecryptHandler(sqlToyContext.getFieldsSecureProvider(),
						entityMeta.getSecureColumns());
			}
			// update 2022-9-10 调用sql执行拦截器(doInterceptors)
			sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.load, sqlToyResult,
					entity.getClass(), profile);
			QueryExecutorExtend extend = null;
			if (queryTimeout > 0) {
				extend = new QueryExecutorExtend();
				extend.timeout = queryTimeout;
			}
			QueryResult queryResult = findBySql(sqlToyContext, sqlToyConfig, sqlToyResult.getSql(),
					sqlToyResult.getParamsValue(), extend, decryptHandler, conn, profile, 0, -1, -1);
			List rows = queryResult.getRows();
			Class entityClass;
			if (rows != null && rows.size() > 0) {
				entityClass = BeanUtil.getEntityClass(entity.getClass());
				rows = BeanUtil.reflectListToBean(sqlToyContext.getTypeHandler(), rows,
						ResultUtils.humpFieldNames(queryResult.getLabelNames(), entityMeta.getColumnFieldMap()),
						queryResult.getLabelTypes(), entityClass);
				result = (Serializable) rows.get(0);
				// 处理类中的@Translate注解，进行缓存翻译
				ResultUtils.wrapResultTranslate(sqlToyContext, result, entityClass);
			}
			if (result == null) {
				return null;
			}
		} else {
			result = entity;
		}
		// 存在主表对应子表
		if (null != cascadeTypes && !cascadeTypes.isEmpty() && !entityMeta.getCascadeModels().isEmpty()) {
			List pkRefDetails;
			EntityMeta mappedMeta;
			Object[] mainFieldValues;
			String loadSubTableSql;
			for (TableCascadeModel cascadeModel : entityMeta.getCascadeModels()) {
				// 判定是否要加载
				if (cascadeTypes.contains(cascadeModel.getMappedType())) {
					mainFieldValues = BeanUtil.reflectBeanToAry(result, cascadeModel.getFields());
					loadSubTableSql = ReservedWordsUtil.convertSql(cascadeModel.getLoadSubTableSql(), dbType);
					sqlToyResult = SqlConfigParseUtils.processSql(loadSubTableSql, cascadeModel.getMappedFields(),
							mainFieldValues, profile.getDialect());
					SqlExecuteStat.showSql("cascade sub table load query", sqlToyResult.getSql(),
							sqlToyResult.getParamsValue());
					mappedMeta = sqlToyContext.getEntityMeta(cascadeModel.getMappedType());
					// 子表加密字段解密
					DecryptHandler subDecryptHandler = null;
					if (mappedMeta.getSecureColumns() != null) {
						subDecryptHandler = new DecryptHandler(sqlToyContext.getFieldsSecureProvider(),
								mappedMeta.getSecureColumns());
					}
					SqlToyConfig subLoadConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
					subLoadConfig.setSql(sqlToyResult.getSql());
					subLoadConfig.setParamsName(cascadeModel.getFields());
					sqlToyResult = doInterceptors(sqlToyContext, subLoadConfig, OperateType.load, sqlToyResult,
							cascadeModel.getMappedType(), profile);
					pkRefDetails = SqlUtil.findByJdbcQuery(sqlToyContext.getTypeHandler(), sqlToyResult.getSql(),
							sqlToyResult.getParamsValue(), cascadeModel.getMappedType(), null, subDecryptHandler, conn,
							profile, false, mappedMeta.getColumnFieldMap(), SqlToyConstants.FETCH_SIZE, -1,
							queryTimeout);
					// 处理子类中@Translate注解，进行缓存翻译
					ResultUtils.wrapResultTranslate(sqlToyContext, pkRefDetails, cascadeModel.getMappedType());
					if (null != pkRefDetails && !pkRefDetails.isEmpty()) {
						// oneToMany
						if (cascadeModel.getCascadeType() == 1) {
							BeanUtil.setProperty(result, cascadeModel.getProperty(), pkRefDetails);
						} else {
							// update 2022-5-18 增加oneToOne级联数据校验
							if (pkRefDetails.size() > 1) {
								throw new DataAccessException("@OneToOne cascade query for entity ["
										+ entityMeta.getEntityClass().getName() + "] returned size="
										+ pkRefDetails.size()
										+ " >1 rows, expect a single record, please check the @OneToOne cascade configuration!");
							}
							BeanUtil.setProperty(result, cascadeModel.getProperty(), pkRefDetails.get(0));
						}
					}
				}
			}
		}
		return result;
	}

	/**
	 * 提供统一的loadAll处理机制
	 * 
	 * @param sqlToyContext
	 * @param entities
	 * @param onlySubTables
	 * @param cascadeTypes
	 * @param lockMode
	 * @param conn
	 * @param profile
	 * @param tableName
	 * @param lockSqlHandler
	 * @param fetchSize
	 * @param maxRows
	 * @return
	 * @throws Exception
	 */
	public static List<?> loadAll(final SqlToyContext sqlToyContext, List<?> entities, boolean onlySubTables,
			List<Class> cascadeTypes, LockMode lockMode, Connection conn, DBProfile profile, String tableName,
			LockSqlHandler lockSqlHandler, final int fetchSize, final int maxRows, Integer queryTimeout)
			throws Exception {
		Integer dbType = profile.getDbType();
		if (entities == null || entities.isEmpty()) {
			return entities;
		}
		Class entityClass = BeanUtil.getEntityClass(entities.get(0).getClass());
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(entityClass);
		// 没有主键不能进行load相关的查询
		if (null == entityMeta.getIdArray() || entityMeta.getIdArray().length < 1) {
			throw new IllegalArgumentException(
					entityClass.getName() + " Entity Object hasn't primary key,cann't use loadAll method!");
		}
		List<?> entitySet = null;
		if (!onlySubTables) {
			SqlToyResult sqlToyResult = null;
			DecryptHandler decryptHandler = null;
			if (entityMeta.getSecureColumns() != null) {
				decryptHandler = new DecryptHandler(sqlToyContext.getFieldsSecureProvider(),
						entityMeta.getSecureColumns());
			}
			int idSize = entityMeta.getIdArray().length;
			List<Object[]> sortIds = new ArrayList();
			// 单主键
			if (idSize == 1) {
				// 按行提取原始主键值(sliceToArray会过滤null导致行号错位,null主键实体被静默跳过),
				// null主键给出带行号的明确错误(与复合主键分支防护对称),而非悄悄少查
				List idRows = BeanUtil.reflectBeansToList(entities, new String[] { entityMeta.getIdArray()[0] }, null);
				if (idRows == null || idRows.isEmpty()) {
					throw new IllegalArgumentException(
							tableName + " loadAll method must assign value for pk field:" + entityMeta.getIdArray()[0]);
				}
				List idList = new ArrayList(idRows.size());
				Object cellValue;
				for (int i = 0, n = idRows.size(); i < n; i++) {
					cellValue = (idRows.get(i) == null) ? null : ((List) idRows.get(i)).get(0);
					if (cellValue == null) {
						throw new IllegalArgumentException(tableName + " loadAll method must assign value for pk,row:"
								+ i + " pk field:" + entityMeta.getIdArray()[0]);
					}
					idList.add(cellValue);
				}
				Object[] idValues = idList.toArray(new Object[idList.size()]);
				for (int i = 0; i < idValues.length; i++) {
					sortIds.add(new Object[] { idValues[i] });
				}
				// 组织loadAll sql语句
				String sql = wrapLoadAll(entityMeta, idValues.length, tableName, lockSqlHandler, lockMode, profile);
				sqlToyResult = SqlConfigParseUtils.processSql(sql, null, new Object[] { idValues },
						profile.getDialect());
			} // 复合主键
			else {
				List<Object[]> idValues = BeanUtil.reflectBeansToInnerAry(entities, entityMeta.getIdArray(), null,
						null);
				sortIds = idValues;
				Object[] rowData;
				Object cellValue;
				// 将条件构造成一个数组
				Object[] realValues = new Object[idValues.size() * idSize];
				int index = 0;
				for (int i = 0, n = idValues.size(); i < n; i++) {
					rowData = idValues.get(i);
					for (int j = 0; j < idSize; j++) {
						cellValue = rowData[j];
						// 验证主键值是否合法
						if (StringUtil.isBlank(cellValue)) {
							throw new IllegalArgumentException(
									tableName + " loadAll method must assign value for pk,row:" + i + " pk field:"
											+ entityMeta.getIdArray()[j]);
						}
						realValues[index] = cellValue;
						index++;
					}
				}
				// 组织loadAll sql语句
				String sql = wrapLoadAll(entityMeta, idValues.size(), tableName, lockSqlHandler, lockMode, profile);
				sqlToyResult = new SqlToyResult(sql, realValues);
			}
			// update 2022-9-10 调用sql执行拦截器(doInterceptors)
			SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
			sqlToyConfig.setSqlType(SqlType.search);
			sqlToyConfig.setSql(sqlToyResult.getSql());
			sqlToyConfig.setParamsName(entityMeta.getIdArray());
			sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.loadAll, sqlToyResult, entityClass,
					profile);
			SqlExecuteStat.showSql("execute batch query by primary key", sqlToyResult.getSql(),
					sqlToyResult.getParamsValue());
			entitySet = SqlUtil.findByJdbcQuery(sqlToyContext.getTypeHandler(), sqlToyResult.getSql(),
					sqlToyResult.getParamsValue(), entityClass, null, decryptHandler, conn, profile, false,
					entityMeta.getColumnFieldMap(), fetchSize, maxRows, queryTimeout);
			// 处理类中的@Translate注解，进行缓存翻译
			ResultUtils.wrapResultTranslate(sqlToyContext, entitySet, entityClass);
			if (entitySet == null || entitySet.isEmpty()) {
				return entitySet;
			}
			// update 2026-9-8
			// 按传入的集合顺序进行排序(网友夜孤城反馈);重排算法由双层循环逐条比对+ArrayList.remove(整体O(n²)~O(n³),
			// 万级行明显劣化)改为主键组合键Map一次归位O(n);Arrays.asList的equals/hashCode基于元素逐一比较,
			// 与原逐字段equals语义一致
			List<Object[]> resultIds = BeanUtil.reflectBeansToInnerAry(entitySet, entityMeta.getIdArray(), null, null);
			Map<List, Object> idEntityMap = new HashMap<>(entitySet.size() * 2);
			for (int j = 0; j < resultIds.size(); j++) {
				idEntityMap.put(Arrays.asList(resultIds.get(j)), entitySet.get(j));
			}
			List sortEntities = new ArrayList();
			for (int i = 0; i < sortIds.size(); i++) {
				Object matched = idEntityMap.remove(Arrays.asList(sortIds.get(i)));
				if (matched != null) {
					sortEntities.add(matched);
				}
			}
			entitySet = sortEntities;
		} else {
			entitySet = entities;
		}
		// 存在主表对应子表
		if (null != cascadeTypes && !cascadeTypes.isEmpty() && !entityMeta.getCascadeModels().isEmpty()) {
			StringBuilder subTableSql = new StringBuilder();
			List items;
			SqlToyResult subToyResult;
			EntityMeta mappedMeta;
			int fieldSize;
			List<Object[]> idValues = null;
			String colName;
			Object[] rowData;
			Object cellValue;
			int dataSize = entitySet.size();
			boolean supportMultiFieldIn = DataSourceUtils.isSupportMultiFieldIn(dbType);
			for (TableCascadeModel cascadeModel : entityMeta.getCascadeModels()) {
				if (cascadeTypes.contains(cascadeModel.getMappedType())) {
					mappedMeta = sqlToyContext.getEntityMeta(cascadeModel.getMappedType());
					// 清空buffer
					subTableSql.delete(0, subTableSql.length());
					fieldSize = cascadeModel.getMappedFields().length;
					// loadSql中用in作为条件，支持批量
					if (cascadeModel.isLoadSqlSupportBatch()) {
						String sql = cascadeModel.getLoadBatchSubTableSql();
						Pattern pattern;
						Matcher matcher;
						String group;
						StringBuilder result = new StringBuilder();
						boolean hasMatched = false;
						// 替换in (:id)笔名为?
						for (int i = 0; i < fieldSize; i++) {
							hasMatched = false;
							// update 2026-9-8 字段名固定的级联匹配正则按cascadedModel字段名缓存(原每次loadAll现场编译)
							pattern = CASCADE_FIELD_PATTERN_CACHE.computeIfAbsent(cascadeModel.getMappedFields()[i],
									k -> Pattern.compile("(?i)\\:" + k + "\\W"));
							matcher = pattern.matcher(sql);
							while (matcher.find()) {
								hasMatched = true;
								group = matcher.group();
								matcher.appendReplacement(result, "?" + group.substring(group.length() - 1));
							}
							if (hasMatched) {
								matcher.appendTail(result);
								sql = result.toString();
								result.delete(0, result.length());
							}
						}
						subTableSql.append(ReservedWordsUtil.convertSimpleSql(sql, dbType));
					} else {
						// update 2019-12-09 构造查询语句,使用完整字段
						subTableSql.append(ReservedWordsUtil.convertSimpleSql(mappedMeta.getLoadAllSql(), dbType))
								.append(" where ");
						String orderCols = "";
						boolean hasOrder = StringUtil.isNotBlank(cascadeModel.getOrderBy());
						boolean hasExtCondtion = StringUtil.isNotBlank(cascadeModel.getLoadExtCondition()) ? true
								: false;
						// 单主键
						if (fieldSize == 1) {
							colName = cascadeModel.getMappedColumns()[0];
							colName = ReservedWordsUtil.convertWord(colName, dbType);
							subTableSql.append(colName);
							subTableSql.append(" in (?) ");
							if (hasOrder) {
								orderCols = orderCols.concat(colName).concat(",");
							}
						} // 复合主键
						else {
							if (supportMultiFieldIn) {
								String columns = "(";
								String condition = "(";
								for (int i = 0; i < fieldSize; i++) {
									if (i > 0) {
										columns = columns.concat(",");
										condition = condition.concat(",");
									}
									colName = cascadeModel.getMappedColumns()[i];
									colName = ReservedWordsUtil.convertWord(colName, dbType);
									condition = condition.concat("?");
									columns = columns.concat(colName);
									if (hasOrder) {
										orderCols = orderCols.concat(colName).concat(",");
									}
								}
								condition = condition.concat(")");
								columns = columns.concat(")");
								StringBuilder conditionStr = new StringBuilder();
								int groupIndex = 0;
								int groupCnt = 0;
								int groupSize = 1000;
								if (dataSize > groupSize) {
									subTableSql.append(" ( ");
								}
								for (int i = 0; i < dataSize; i++) {
									if (groupIndex > 0) {
										conditionStr.append(",");
									}
									conditionStr.append(condition);
									groupIndex++;
									// in 最大支持1000
									if (((i + 1) % groupSize) == 0 || i + 1 == dataSize) {
										if (groupCnt > 0) {
											subTableSql.append(" or ");
										}
										subTableSql.append(columns).append(" in (").append(conditionStr.toString())
												.append(")");
										groupIndex = 0;
										groupCnt++;
										// 清空
										conditionStr.setLength(0);
									}
								}
								if (dataSize > groupSize) {
									subTableSql.append(" ) ");
								}
							} else {
								// 构造(field1=? and field2=?)
								String condition = " (";
								for (int i = 0; i < fieldSize; i++) {
									colName = cascadeModel.getMappedColumns()[i];
									colName = ReservedWordsUtil.convertWord(colName, dbType);
									if (i > 0) {
										condition = condition.concat(" and ");
									}
									condition = condition.concat(colName).concat("=?");
									if (hasOrder) {
										orderCols = orderCols.concat(colName).concat(",");
									}
								}
								condition = condition.concat(") ");
								// 构造成 (field1=? and field2=?) or (field1=? and field2=?)
								if (hasExtCondtion) {
									subTableSql.append(" (");
								}
								for (int i = 0; i < dataSize; i++) {
									if (i > 0) {
										subTableSql.append(" or ");
									}
									subTableSql.append(condition);
								}
								if (hasExtCondtion) {
									subTableSql.append(") ");
								}
							}
						}
						// 自定义扩展条件
						if (hasExtCondtion) {
							subTableSql.append(" and ").append(cascadeModel.getLoadExtCondition());
						}
						if (hasOrder) {
							subTableSql.append(" order by ").append(orderCols).append(cascadeModel.getOrderBy());
						}
					}
					// 单主键
					if (fieldSize == 1) {
						Object[] pkValues = BeanUtil.sliceToArray(entitySet, cascadeModel.getFields()[0]);
						subToyResult = SqlConfigParseUtils.processSql(subTableSql.toString(), null,
								new Object[] { pkValues }, profile.getDialect());
					} else {
						idValues = BeanUtil.reflectBeansToInnerAry(entitySet, cascadeModel.getFields(), null, null);
						// 复合主键,将条件值构造成一个数组
						Object[] realValues = new Object[idValues.size() * fieldSize];
						int index = 0;
						for (int i = 0, n = idValues.size(); i < n; i++) {
							rowData = idValues.get(i);
							for (int j = 0; j < fieldSize; j++) {
								cellValue = rowData[j];
								realValues[index] = cellValue;
								index++;
							}
						}
						subToyResult = new SqlToyResult(subTableSql.toString(), realValues);
					}
					// 加密字段解密
					DecryptHandler subDecryptHandler = null;
					if (mappedMeta.getSecureColumns() != null) {
						subDecryptHandler = new DecryptHandler(sqlToyContext.getFieldsSecureProvider(),
								mappedMeta.getSecureColumns());
					}
					SqlToyConfig subLoadConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
					subLoadConfig.setSqlType(SqlType.search);
					subLoadConfig.setSql(subToyResult.getSql());
					subToyResult = doInterceptors(sqlToyContext, subLoadConfig, OperateType.loadAll, subToyResult,
							cascadeModel.getMappedType(), profile);
					SqlExecuteStat.showSql("cascade load sub table", subToyResult.getSql(),
							subToyResult.getParamsValue());
					items = SqlUtil.findByJdbcQuery(sqlToyContext.getTypeHandler(), subToyResult.getSql(),
							subToyResult.getParamsValue(), cascadeModel.getMappedType(), null, subDecryptHandler, conn,
							profile, false, mappedMeta.getColumnFieldMap(), SqlToyConstants.FETCH_SIZE, maxRows,
							queryTimeout);
					// 处理子类中的@Translate注解，进行缓存翻译
					ResultUtils.wrapResultTranslate(sqlToyContext, items, cascadeModel.getMappedType());
					SqlExecuteStat.debug("sub table load result", "sub records:{} rows", items.size());
					// 将item的值分配映射到main主表对象上
					BeanUtil.loadAllMapping(entitySet, items, cascadeModel);
				}
			}
		}
		return entitySet;
	}

	/**
	 * @param entityMeta
	 * @param dataSize
	 * @param tableName
	 * @param lockSqlHandler
	 * @param lockMode
	 * @param profile
	 * @return 组织loadAll sql语句
	 */
	private static String wrapLoadAll(EntityMeta entityMeta, int dataSize, String tableName,
			LockSqlHandler lockSqlHandler, LockMode lockMode, DBProfile profile) {
		Integer dbType = profile.getDbType();
		int idSize = entityMeta.getIdArray().length;
		StringBuilder loadSql = new StringBuilder();
		loadSql.append("select ").append(ReservedWordsUtil.convertSimpleSql(entityMeta.getAllColumnNames(), dbType));
		loadSql.append(" from ");
		loadSql.append(entityMeta.getSchemaTable(tableName, dbType));
		// sqlserver 锁语句不同于其他
		if (dbType == DBType.SQLSERVER && lockMode != null) {
			switch (lockMode) {
			case UPGRADE:
				loadSql.append(" with (rowlock xlock) ");
				break;
			case UPGRADE_NOWAIT:
				// nowait语义是拿不到锁立即报错,不能用readpast(会静默跳过被锁行)
				loadSql.append(" with (rowlock xlock nowait) ");
				break;
			case UPGRADE_SKIPLOCK:
				loadSql.append(" with (rowlock readpast) ");
				break;
			}
		}
		loadSql.append(" where ");
		String field;
		String colName;
		// 单主键
		if (idSize == 1) {
			field = entityMeta.getIdArray()[0];
			colName = ReservedWordsUtil.convertWord(entityMeta.getColumnName(field), dbType);
			loadSql.append(colName);
			loadSql.append(" in (?) ");
		} else {
			// 构造 (id,code) in ((?,?),(?,?)) 形式
			if (DataSourceUtils.isSupportMultiFieldIn(dbType)) {
				String columns = "(";
				String condition = "(";
				for (int i = 0; i < idSize; i++) {
					if (i > 0) {
						columns = columns.concat(",");
						condition = condition.concat(",");
					}
					field = entityMeta.getIdArray()[i];
					colName = ReservedWordsUtil.convertWord(entityMeta.getColumnName(field), dbType);
					condition = condition.concat("?");
					columns = columns.concat(colName);
				}
				condition = condition.concat(")");
				columns = columns.concat(")");
				StringBuilder conditionStr = new StringBuilder();
				int groupIndex = 0;
				int groupCnt = 0;
				int groupSize = 1000;
				if (dataSize > groupSize) {
					loadSql.append(" ( ");
				}
				for (int i = 0; i < dataSize; i++) {
					if (groupIndex > 0) {
						conditionStr.append(",");
					}
					conditionStr.append(condition);
					groupIndex++;
					// in 最大支持1000
					if (((i + 1) % groupSize) == 0 || i + 1 == dataSize) {
						if (groupCnt > 0) {
							loadSql.append(" or ");
						}
						loadSql.append(columns).append(" in (").append(conditionStr.toString()).append(")");
						groupIndex = 0;
						groupCnt++;
						// 清空
						conditionStr.setLength(0);
					}
				}
				if (dataSize > groupSize) {
					loadSql.append(" ) ");
				}
			} else {
				// 复合主键构造 (field1=? and field2=?)
				String condition = " (";
				for (int i = 0; i < idSize; i++) {
					field = entityMeta.getIdArray()[i];
					colName = ReservedWordsUtil.convertWord(entityMeta.getColumnName(field), dbType);
					if (i > 0) {
						condition = condition.concat(" and ");
					}
					condition = condition.concat(colName).concat("=?");
				}
				condition = condition.concat(")");
				// 构造 (field1=? and field2=?) or (field1=? and field2=?)
				for (int i = 0; i < dataSize; i++) {
					if (i > 0) {
						loadSql.append(" or ");
					}
					loadSql.append(condition);
				}
			}
		}
		if (lockSqlHandler != null) {
			loadSql.append(lockSqlHandler.getLockSql(loadSql.toString(), dbType, lockMode));
		}
		return loadSql.toString();
	}

	/**
	 * @param sqlToyContext
	 * @param entityMeta
	 * @param pkStrategy
	 * @param isAssignPK
	 * @param insertSql
	 * @param entity
	 * @param generateSqlHandler
	 * @param generateSavePKStrategy
	 * @param conn
	 * @param profile
	 * @return
	 * @throws Exception 保存对象
	 */
	public static Object save(final SqlToyContext sqlToyContext, final EntityMeta entityMeta,
			final PKStrategy pkStrategy, final boolean isAssignPK, final String insertSql, Serializable entity,
			final GenerateSqlHandler generateSqlHandler, final GenerateSavePKStrategy generateSavePKStrategy,
			final Connection conn, DBProfile profile) throws Exception {
		Integer dbType = profile.getDbType();
		final boolean isIdentity = (pkStrategy != null && PKStrategy.IDENTITY.equals(pkStrategy));
		final boolean isSequence = (pkStrategy != null && PKStrategy.SEQUENCE.equals(pkStrategy));
		String[] reflectColumns;
		if ((isIdentity && !isAssignPK) || (isSequence && !isAssignPK)) {
			reflectColumns = entityMeta.getRejectIdFieldArray(true);
		} else {
			reflectColumns = entityMeta.getFieldsArray(true);
		}
		// 构造全新的新增记录参数赋值反射(覆盖之前的)
		ReflectPropsHandler handler = getAddReflectHandler(entityMeta, null, sqlToyContext.getUnifyFieldsHandler());
		// 字段加密处理
		handler = getSecureReflectHandler(handler, sqlToyContext.getFieldsSecureProvider(),
				sqlToyContext.getDesensitizeProvider(), entityMeta.getSecureFields());
		// update 2022-7-16 增加默认值的代入
		Object[] fullParamValues = BeanUtil.reflectBeanToAry(entity, reflectColumns,
				SqlUtilsExt.getDefaultValues(entityMeta, true), handler);
		boolean hasId = (pkStrategy != null && entityMeta.hasIdGenerator());
		// 业务主键取值赋值
		boolean hasBizId = entityMeta.hasBusinessIdGenerator();
		int generatedColCnt = entityMeta.getGeneratedColsCnt();
		int bizIdColIndex = hasBizId ? entityMeta.getFieldIndex(entityMeta.getBusinessIdField()) - generatedColCnt : 0;
		// 主键采用assign方式赋予，则调用generator产生id并赋予其值
		boolean needUpdatePk = false;

		int pkIndex = entityMeta.getIdIndex() - generatedColCnt;
		// 主键、业务主键生成并回写对象
		if (hasId || hasBizId) {
			Integer[] relatedColumn = entityMeta.getBizIdRelatedColIndex();
			Object[] relatedColValue = null;
			// 优先提取业务主键所依赖的字段属性的值，用于产生业务主键
			if (relatedColumn != null) {
				int relatedColumnSize = relatedColumn.length;
				relatedColValue = new Object[relatedColumnSize];
				for (int meter = 0; meter < relatedColumnSize; meter++) {
					relatedColValue[meter] = fullParamValues[relatedColumn[meter] - generatedColCnt];
					if (StringUtil.isBlank(relatedColValue[meter])) {
						throw new IllegalArgumentException("generate business id for entity ["
								+ entityMeta.getEntityClass().getName() + "], the related field ["
								+ entityMeta.getBizIdRelatedColumns()[meter] + "] value is null, please check!");
					}
				}
			}
			// update 2026-9-14 主键
			// 值数组由reflectColumns(identity/sequence不赋主键时已排除主键)构造,与末尾result回退处同源,
			// 同样需长度判定(explicit identity/sequence+generator的配置下越界)
			if (hasId && pkIndex < fullParamValues.length && StringUtil.isBlank(fullParamValues[pkIndex])) {
				// id通过generator机制产生，设置generator产生的值
				fullParamValues[pkIndex] = entityMeta.getIdGenerator().getId(entityMeta.getTableName(),
						entityMeta.getBizIdSignature(), entityMeta.getBizIdRelatedColumns(), relatedColValue, null,
						entityMeta.getIdType(), entityMeta.getIdLength(), entityMeta.getBizIdSequenceSize());
				needUpdatePk = true;
			}
			// 业务主键
			if (hasBizId && StringUtil.isBlank(fullParamValues[bizIdColIndex])) {
				fullParamValues[bizIdColIndex] = entityMeta.getBusinessIdGenerator().getId(entityMeta.getTableName(),
						entityMeta.getBizIdSignature(), entityMeta.getBizIdRelatedColumns(), relatedColValue, null,
						entityMeta.getColumnJavaType(entityMeta.getBusinessIdField()), entityMeta.getBizIdLength(),
						entityMeta.getBizIdSequenceSize());
				// 回写业务主键值
				BeanUtil.setProperty(entity, entityMeta.getBusinessIdField(), fullParamValues[bizIdColIndex]);
			}
		}
		// 回写save公共属性值
		BeanUtil.backWriteUnifyFields(entity,
				BeanUtil.getUnifyFieldIndex(sqlToyContext.getUnifyFieldsHandler(), reflectColumns, 1), fullParamValues);
		SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
		sqlToyConfig.setSqlType(SqlType.insert);
		sqlToyConfig.setSql(insertSql);
		sqlToyConfig.setParamsName(reflectColumns);
		SqlToyResult sqlToyResult = new SqlToyResult(insertSql, fullParamValues);
		sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.insert, sqlToyResult, entity.getClass(),
				profile);
		String realInsertSql = sqlToyResult.getSql();
		SqlExecuteStat.showSql("single record insert", realInsertSql, null);
		final Object[] paramValues = sqlToyResult.getParamsValue();
		// update 2026-9-7
		// sqlserver的rowversion列在insert语句生成时已排除,绑定参数与类型需按reflectColumns平行剔除,
		// 保持占位符与参数严格1:1(自SqlServerDialectUtils.save迁入;identity/sequence场景参数按rejectId反射,
		// 类型与参数必须同源,不能直接用fieldsTypeArray)
		Object[] rowBindValues = paramValues;
		Integer[] rowBindTypes = resolveOracleLobBindTypes(entityMeta, reflectColumns,
				entityMeta.getFieldsTypeArray(true), dbType);
		if (dbType != null && dbType.intValue() == DBType.SQLSERVER) {
			int[] keepIndex = new int[reflectColumns.length];
			int keepCnt = 0;
			for (int i = 0; i < reflectColumns.length; i++) {
				if (!entityMeta.isRowVersionField(entityMeta.getFieldMeta(reflectColumns[i]))) {
					keepIndex[keepCnt++] = i;
				}
			}
			Integer[] msBindTypes = new Integer[keepCnt];
			for (int i = 0; i < keepCnt; i++) {
				msBindTypes[i] = entityMeta.getFieldMeta(reflectColumns[keepIndex[i]]).getType();
			}
			rowBindTypes = msBindTypes;
			if (keepCnt != reflectColumns.length) {
				Object[] tmpValues = new Object[keepCnt];
				for (int i = 0; i < keepCnt; i++) {
					tmpValues[i] = paramValues[keepIndex[i]];
				}
				rowBindValues = tmpValues;
			}
		}
		final Object[] bindValues = rowBindValues;
		final Integer[] bindTypes = rowBindTypes;
		// update 2026-9-7 sqlserver的sequence主键通过select
		// @mySeqVariable结果集回填,不能走getGeneratedKeys(自SqlServerDialectUtils.save迁入)
		final boolean isMsSequence = (isSequence && dbType != null && dbType.intValue() == DBType.SQLSERVER);
		// update 2026-9-11 对列提示形态prepareStatement即报"Error In Specifying Automatically
		// (Server) Generated Keys"
		// (serial裸列省略id的列提示取键可用、nvl包装不可用,真库实测),sequence改会话级currval回取
		// (同hana模式:select seq.currval,同连接同会话可靠);现行驱动(3.6.5.21)create sequence语法错,
		// sequence策略在g8下线(建序列即响亮报错),本分支为老驱动兼容残迹
		// hana:ngdbc拒绝一切generated-keys
		// prepare形态(RETURN_GENERATED_KEYS与String[]列名数组均实测报not supported),
		// identity/sequence主键回填改会话级取值:identity用CURRENT_IDENTITY_VALUE()(当前会话最近生成值),
		// sequence用CURRVAL(当前会话最近nextval值),同连接同会话内取值可靠(SPS08实测)
		final boolean isHana = (dbType != null && dbType.intValue() == DBType.HANA);
		// update 2026-12-18 IoTDB JDBC 仅实现 prepareStatement(String),列名数组重载直接抛
		// "Does not support prepareStatement";表模型也没有自增/序列与生成键回填语义:
		// 主键列随 INSERT 提交(isAssignPK)时走单参重载且不取生成键,依赖库端生成主键时明确拒绝
		final boolean isIoTDB = (dbType != null && dbType.intValue() == DBType.IOTDB);
		if (isIoTDB && (isIdentity || isSequence) && !isAssignPK) {
			throw new UnsupportedOperationException(
					"IoTDB table model has no auto-increment/sequence primary key (INSERT does not auto-generate time or TAG columns); the primary key must use the ASSIGN strategy with application-assigned values; current entity primary key strategy is "
							+ pkStrategy);
		}
		PreparedStatement pst = null;
		if ((isIdentity || (isSequence && !isMsSequence)) && !isHana && !isIoTDB) {
			// RETURN_GENERATED_KEYS 适合auto_increment,不适合sequence
			// pst = conn.prepareStatement(realInsertSql, Statement.RETURN_GENERATED_KEYS);
			pst = conn.prepareStatement(realInsertSql, new String[] { DataSourceUtils
					.getReturnPrimaryKeyColumn(entityMeta.getColumnName(entityMeta.getIdArray()[0]), dbType) });
		} else {
			pst = conn.prepareStatement(realInsertSql);
		}
		// 设置全局statementTimeout，默认为null
		if (SqlToyConstants.defaultStatementTimeout != null && SqlToyConstants.defaultStatementTimeout > 0) {
			pst.setQueryTimeout(SqlToyConstants.defaultStatementTimeout);
		}
		Object result = SqlUtil.preparedStatementProcess(null, pst, null, new PreparedStatementResultHandler() {
			@Override
			public void execute(Object obj, PreparedStatement pst, ResultSet rs) throws SQLException, IOException {
				SqlUtil.setParamsValue(sqlToyContext.getTypeHandler(), conn, profile, pst, bindValues, bindTypes, 0);
				if (isMsSequence) {
					// update 2026-9-14 与hana分支同步改try-with-resources:原形态next()抛异常时close()不执行
					try (ResultSet msKeyResult = pst.executeQuery()) {
						if (msKeyResult != null) {
							while (msKeyResult.next()) {
								this.setResult(msKeyResult.getObject(1));
							}
						}
					}
					return;
				}
				pst.execute();
				if (isHana && (isIdentity || isSequence)) {
					// update 2026-9-14 hana会话级主键回填(ngdbc不支持getGeneratedKeys,详见isHana声明处注释)
					// keyPst改try-with-resources:原形态executeQuery/next异常时statement不关闭,池化连接上累积泄漏
					String hanaKeySql = isIdentity ? "select CURRENT_IDENTITY_VALUE() from dummy"
							: "select " + entityMeta.getSequence() + ".CURRVAL from dummy";
					try (PreparedStatement keyPst = conn.prepareStatement(hanaKeySql);
							ResultSet hanaKeyResult = keyPst.executeQuery()) {
						while (hanaKeyResult.next()) {
							this.setResult(hanaKeyResult.getObject(1));
						}
					}
				} else if ((isIdentity || isSequence) && !isIoTDB) {
					// update 2026-9-14 与hana分支同步改try-with-resources:原形态next()抛异常时close()不执行
					try (ResultSet keyResult = pst.getGeneratedKeys()) {
						if (keyResult != null) {
							while (keyResult.next()) {
								this.setResult(keyResult.getObject(1));
							}
						}
					}
				}
			}
		});
		// 回写数据版本号
		if (entityMeta.getDataVersion() != null) {
			String dataVersionField = entityMeta.getDataVersion().getField();
			int dataVersionIndex = entityMeta.getFieldIndex(dataVersionField) - generatedColCnt;
			BeanUtil.setProperty(entity, dataVersionField, fullParamValues[dataVersionIndex]);
		}
		// 无主键直接返回null
		if (entityMeta.getIdArray() == null) {
			return null;
		}
		if (result == null && pkIndex < fullParamValues.length) {
			result = fullParamValues[pkIndex];
		}
		// 回置到entity 主键值
		if (needUpdatePk || isIdentity || isSequence) {
			BeanUtil.setProperty(entity, entityMeta.getIdArray()[0], result);
		}
		// 判定是否有级联子表数据保存
		if (!entityMeta.getCascadeModels().isEmpty()) {
			List subTableData = null;
			EntityMeta subTableEntityMeta;
			String insertSubTableSql;
			SavePKStrategy savePkStrategy;
			for (TableCascadeModel cascadeModel : entityMeta.getCascadeModels()) {
				final String[] mappedFields = cascadeModel.getMappedFields();
				final Object[] mappedFieldValues = BeanUtil.reflectBeanToAry(entity, cascadeModel.getFields());
				subTableEntityMeta = sqlToyContext.getEntityMeta(cascadeModel.getMappedType());
				// update 2026-9-7
				// sqlserver的级联子表按目标库元数据校准rowversion判据(自SqlServerDialectUtils.save迁入)
				if (dbType != null && dbType.intValue() == DBType.SQLSERVER) {
					SqlServerDialectUtils.ensureRowVersionMeta(sqlToyContext, conn, profile, null,
							cascadeModel.getMappedType());
				}
				// oneToMany
				if (cascadeModel.getCascadeType() == 1) {
					subTableData = (List) BeanUtil.getProperty(entity, cascadeModel.getProperty());
				} else {
					subTableData = new ArrayList();
					Object item = BeanUtil.getProperty(entity, cascadeModel.getProperty());
					if (item != null) {
						subTableData.add(item);
					}
				}
				if (subTableData != null && !subTableData.isEmpty()) {
					logger.info("batch save the cascade sub table:{} for save operation!",
							subTableEntityMeta.getTableName());
					SqlExecuteStat.debug("cascade save sub table", null);
					// 回写关联字段赋值
					BeanUtil.batchSetProperties(subTableData, mappedFields, mappedFieldValues, true);
					insertSubTableSql = generateSqlHandler.generateSql(subTableEntityMeta, null);
					savePkStrategy = generateSavePKStrategy.generate(subTableEntityMeta);
					saveAll(sqlToyContext, subTableEntityMeta, savePkStrategy.getPkStrategy(),
							savePkStrategy.isAssginValue(), insertSubTableSql, subTableData,
							sqlToyContext.getBatchSize(), null, conn, profile, null);
				} else {
					logger.info(
							"batch save of the cascade sub table:{} is not executed for save operation, sub table data is empty!",
							subTableEntityMeta.getTableName());
				}
			}
		}
		return result;
	}

	/**
	 * @param sqlToyContext
	 * @param entityMeta
	 * @param pkStrategy
	 * @param isAssignPK
	 * @param insertSql
	 * @param entities
	 * @param batchSize
	 * @param reflectPropsHandler
	 * @param conn
	 * @param profile
	 * @param autoCommit
	 * @return
	 * @throws Exception 保存批量对象数据
	 */
	public static Long saveAll(SqlToyContext sqlToyContext, EntityMeta entityMeta, PKStrategy pkStrategy,
			boolean isAssignPK, String insertSql, List<?> entities, final int batchSize,
			ReflectPropsHandler reflectPropsHandler, Connection conn, DBProfile profile, final Boolean autoCommit)
			throws Exception {
		Integer dbType = profile.getDbType();
		boolean isIdentity = pkStrategy != null && PKStrategy.IDENTITY.equals(pkStrategy);
		boolean isSequence = pkStrategy != null && PKStrategy.SEQUENCE.equals(pkStrategy);
		// update 2026-12-18 IoTDB 表模型没有自增/序列主键:identity 的 INSERT 不含主键列(实测缺 time 列
		// 不报错,IoTDB 用当前时间补齐,静默错写);sequence 的主键列用库端 sequence 表达式(IoTDB 语法错误)。
		// saveAll 不像 save 那样按主键赋值降级为 ASSIGN,统一明确拒绝
		if (dbType != null && dbType.intValue() == DBType.IOTDB && (isIdentity || isSequence)) {
			throw new UnsupportedOperationException(
					"IoTDB table model has no auto-increment/sequence primary key (INSERT does not auto-generate time or TAG columns); saveAll does not support identity/sequence primary key strategies; please use the ASSIGN strategy with application-assigned values!");
		}
		String[] reflectColumns;
		if ((isIdentity && !isAssignPK) || (isSequence && !isAssignPK)) {
			reflectColumns = entityMeta.getRejectIdFieldArray(true);
		} else {
			reflectColumns = entityMeta.getFieldsArray(true);
		}
		// 构造全新的新增记录参数赋值反射(覆盖之前的)
		ReflectPropsHandler handler = getAddReflectHandler(entityMeta, reflectPropsHandler,
				sqlToyContext.getUnifyFieldsHandler());
		// 字段加密处理
		handler = getSecureReflectHandler(handler, sqlToyContext.getFieldsSecureProvider(),
				sqlToyContext.getDesensitizeProvider(), entityMeta.getSecureFields());
		// update 2022-7-16 增加默认值代入
		List<Object[]> paramValues = BeanUtil.reflectBeansToInnerAry(entities, reflectColumns,
				SqlUtilsExt.getDefaultValues(entityMeta, true), handler);
		// 标识符
		String signature = entityMeta.getBizIdSignature();
		Integer[] relatedColumn = entityMeta.getBizIdRelatedColIndex();
		String[] relatedColumnNames = entityMeta.getBizIdRelatedColumns();
		int relatedColumnSize = (relatedColumn == null) ? 0 : relatedColumn.length;
		boolean hasDataVersion = entityMeta.hasDataVersion();
		boolean hasId = (pkStrategy != null && entityMeta.hasIdGenerator());
		int generatedColCnt = entityMeta.getGeneratedColsCnt();
		int dataVerIndex = hasDataVersion
				? entityMeta.getFieldIndex(entityMeta.getDataVersion().getField()) - generatedColCnt
				: 0;
		int pkIndex = entityMeta.getIdIndex() - generatedColCnt;
		// 是否存在业务ID
		boolean hasBizId = entityMeta.hasBusinessIdGenerator();
		int bizIdColIndex = hasBizId ? entityMeta.getFieldIndex(entityMeta.getBusinessIdField()) - generatedColCnt : 0;
		Object[] relatedColValue = null;
		String businessIdType = hasBizId ? entityMeta.getColumnJavaType(entityMeta.getBusinessIdField()) : "";
		Object[] rowData;
		for (int i = 0, end = paramValues.size(); i < end; i++) {
			rowData = (Object[]) paramValues.get(i);
			// 业务主键关联字段值校验
			if (relatedColumn != null) {
				relatedColValue = new Object[relatedColumnSize];
				for (int meter = 0; meter < relatedColumnSize; meter++) {
					relatedColValue[meter] = rowData[relatedColumn[meter] - generatedColCnt];
					if (StringUtil.isBlank(relatedColValue[meter])) {
						throw new IllegalArgumentException("generate business id for entity ["
								+ entityMeta.getEntityClass().getName() + "], the related field ["
								+ relatedColumnNames[meter] + "] value is null, please check!");
					}
				}
			}
			// update 2026-9-14 主键值为null,调用主键生成策略并赋值
			// 同上方save:值数组由reflectColumns构造,需长度判定防越界
			if (hasId && pkIndex < rowData.length && StringUtil.isBlank(rowData[pkIndex])) {
				rowData[pkIndex] = entityMeta.getIdGenerator().getId(entityMeta.getTableName(), signature,
						relatedColumnNames, relatedColValue, null, entityMeta.getIdType(), entityMeta.getIdLength(),
						entityMeta.getBizIdSequenceSize());
				// 回写主键值
				BeanUtil.setProperty(entities.get(i), entityMeta.getIdArray()[0], rowData[pkIndex]);
			}
			if (hasBizId && StringUtil.isBlank(rowData[bizIdColIndex])) {
				rowData[bizIdColIndex] = entityMeta.getBusinessIdGenerator().getId(entityMeta.getTableName(), signature,
						relatedColumnNames, relatedColValue, null, businessIdType, entityMeta.getBizIdLength(),
						entityMeta.getBizIdSequenceSize());
				// 回写业务主键值
				BeanUtil.setProperty(entities.get(i), entityMeta.getBusinessIdField(), rowData[bizIdColIndex]);
			}
			// 回写数据版本
			if (hasDataVersion) {
				BeanUtil.setProperty(entities.get(i), entityMeta.getDataVersion().getField(), rowData[dataVerIndex]);
			}
		}
		// 批量回写save公共属性值
		BeanUtil.batchBackWriteUnifyFields(entities,
				BeanUtil.getUnifyFieldIndex(sqlToyContext.getUnifyFieldsHandler(), reflectColumns, 1), paramValues);
		List<Object[]> realParams = paramValues;
		String realSql = insertSql;
		if (sqlToyContext.hasSqlInterceptors()) {
			SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
			sqlToyConfig.setSqlType(SqlType.insert);
			sqlToyConfig.setSql(insertSql);
			sqlToyConfig.setParamsName(reflectColumns);
			SqlToyResult sqlToyResult = new SqlToyResult(insertSql, paramValues.toArray());
			sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.insertAll, sqlToyResult,
					entities.get(0).getClass(), profile);
			realSql = sqlToyResult.getSql();
			realParams = CollectionUtil.arrayToList(sqlToyResult.getParamsValue());
		}
		SqlExecuteStat.showSql("batch save [" + realParams.size() + "] rows", realSql, null);
		// update 2026-9-7
		// sqlserver的rowversion列在insert语句生成时已排除,绑定参数行与类型数组需按reflectColumns平行剔除,
		// 保持占位符与参数严格1:1(自SqlServerDialectUtils.saveAll迁入;identity/sequence场景参数本就按rejectId反射,
		// 类型必须与参数同源,不能直接用fieldsTypeArray)
		Integer[] bindTypes = resolveOracleLobBindTypes(entityMeta, reflectColumns, entityMeta.getFieldsTypeArray(true),
				dbType);
		List<Object[]> bindParams = realParams;
		if (dbType != null && dbType.intValue() == DBType.SQLSERVER) {
			int[] keepIndex = new int[reflectColumns.length];
			int keepCnt = 0;
			for (int i = 0; i < reflectColumns.length; i++) {
				if (!entityMeta.isRowVersionField(entityMeta.getFieldMeta(reflectColumns[i]))) {
					keepIndex[keepCnt++] = i;
				}
			}
			Integer[] rowBindTypes = new Integer[keepCnt];
			for (int i = 0; i < keepCnt; i++) {
				rowBindTypes[i] = entityMeta.getFieldMeta(reflectColumns[keepIndex[i]]).getType();
			}
			bindTypes = rowBindTypes;
			if (keepCnt != reflectColumns.length) {
				List<Object[]> filteredParams = new ArrayList<Object[]>(realParams.size());
				for (Object[] row : realParams) {
					Object[] tmpRow = new Object[keepCnt];
					for (int i = 0; i < keepCnt; i++) {
						tmpRow[i] = row[keepIndex[i]];
					}
					filteredParams.add(tmpRow);
				}
				bindParams = filteredParams;
			}
		}
		return SqlUtil.batchUpdateForPOJO(sqlToyContext.getTypeHandler(), realSql, bindParams, bindTypes, batchSize,
				autoCommit, conn, profile);
	}

	/**
	 * @param sqlToyContext
	 * @param entities
	 * @param batchSize
	 * @param entityMeta
	 * @param generateSqlHandler
	 * @param reflectPropsHandler
	 * @param conn
	 * @param profile
	 * @param autoCommit
	 * @return
	 * @throws Exception 执行批量保存或修改操作
	 */
	public static Long saveAllIgnoreExist(SqlToyContext sqlToyContext, List<?> entities, final int batchSize,
			EntityMeta entityMeta, GenerateSqlHandler generateSqlHandler, ReflectPropsHandler reflectPropsHandler,
			Connection conn, DBProfile profile, Boolean autoCommit) throws Exception {
		Integer dbType = profile.getDbType();
		// 构造全新的新增记录参数赋值反射(覆盖之前的)
		ReflectPropsHandler handler = getAddReflectHandler(entityMeta, reflectPropsHandler,
				sqlToyContext.getUnifyFieldsHandler());
		// 字段加密处理
		handler = getSecureReflectHandler(handler, sqlToyContext.getFieldsSecureProvider(),
				sqlToyContext.getDesensitizeProvider(), entityMeta.getSecureFields());
		// update 2022-7-16 增加默认值代入,insert sql上去除了nvl(?,default),适应一些框架
		List<Object[]> paramValues = BeanUtil.reflectBeansToInnerAry(entities, entityMeta.getFieldsArray(true),
				SqlUtilsExt.getDefaultValues(entityMeta, true), handler);
		// 是否存在业务ID
		boolean hasBizId = entityMeta.hasBusinessIdGenerator();
		int generatedColCnt = entityMeta.getGeneratedColsCnt();
		int bizIdColIndex = hasBizId ? entityMeta.getFieldIndex(entityMeta.getBusinessIdField()) - generatedColCnt : 0;
		// 标识符
		String signature = entityMeta.getBizIdSignature();
		Integer[] relatedColumn = entityMeta.getBizIdRelatedColIndex();
		String[] relatedColumnNames = entityMeta.getBizIdRelatedColumns();
		int relatedColumnSize = (relatedColumn == null) ? 0 : relatedColumn.length;
		int pkIndex = entityMeta.getIdIndex() - generatedColCnt;
		boolean hasId = (entityMeta.getIdStrategy() != null && entityMeta.hasIdGenerator());
		// 主键、业务主键生成并回写对象(不回写数据版本号,因为已经存在数据版本号重新生成就不一致了)
		if (hasId || hasBizId) {
			Object[] rowData;
			Object[] relatedColValue = null;
			String businessIdType = hasBizId ? entityMeta.getColumnJavaType(entityMeta.getBusinessIdField()) : "";
			for (int i = 0, end = paramValues.size(); i < end; i++) {
				rowData = (Object[]) paramValues.get(i);
				// 业务主键关联字段值校验
				if (relatedColumn != null) {
					relatedColValue = new Object[relatedColumnSize];
					for (int meter = 0; meter < relatedColumnSize; meter++) {
						relatedColValue[meter] = rowData[relatedColumn[meter] - generatedColCnt];
						if (relatedColValue[meter] == null) {
							throw new IllegalArgumentException("generate business id for entity ["
									+ entityMeta.getEntityClass().getName() + "], the related field ["
									+ relatedColumnNames[meter] + "] value is null, please check!");
						}
					}
				}
				// 主键
				if (hasId && StringUtil.isBlank(rowData[pkIndex])) {
					rowData[pkIndex] = entityMeta.getIdGenerator().getId(entityMeta.getTableName(), signature,
							relatedColumnNames, relatedColValue, null, entityMeta.getIdType(), entityMeta.getIdLength(),
							entityMeta.getBizIdSequenceSize());
					// 回写主键值
					BeanUtil.setProperty(entities.get(i), entityMeta.getIdArray()[0], rowData[pkIndex]);
				}
				// 业务主键
				if (hasBizId && StringUtil.isBlank(rowData[bizIdColIndex])) {
					rowData[bizIdColIndex] = entityMeta.getBusinessIdGenerator().getId(entityMeta.getTableName(),
							signature, relatedColumnNames, relatedColValue, null, businessIdType,
							entityMeta.getBizIdLength(), entityMeta.getBizIdSequenceSize());
					// 回写业务主键值
					BeanUtil.setProperty(entities.get(i), entityMeta.getBusinessIdField(), rowData[bizIdColIndex]);
				}
			}
		}
		String saveAllNotExistSql = generateSqlHandler.generateSql(entityMeta, null);
		List<Object[]> realParams = paramValues;
		String realSql = saveAllNotExistSql;
		if (sqlToyContext.hasSqlInterceptors()) {
			SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
			sqlToyConfig.setSqlType(SqlType.insert);
			sqlToyConfig.setSql(saveAllNotExistSql);
			sqlToyConfig.setParamsName(entityMeta.getFieldsArray(true));
			SqlToyResult sqlToyResult = new SqlToyResult(saveAllNotExistSql, paramValues.toArray());
			sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.insertAll, sqlToyResult,
					entities.get(0).getClass(), profile);
			realSql = sqlToyResult.getSql();
			realParams = CollectionUtil.arrayToList(sqlToyResult.getParamsValue());
		}
		SqlExecuteStat.showSql("batch insert ignore existed records", realSql, null);
		// update 2026-9-6
		// sqlserver的rowversion列在merge/insert语句生成时已按校准判据排除,绑定参数行与类型数组需同步剔除该列,
		// 保持占位符与参数严格1:1(此前saveAllIgnoreExist路径遗漏)
		Integer[] bindTypes = resolveOracleLobBindTypes(entityMeta, entityMeta.getFieldsArray(true),
				entityMeta.getFieldsTypeArray(true), dbType);
		if (dbType != null && dbType.intValue() == DBType.SQLSERVER) {
			String[] fields = entityMeta.getFieldsArray(true);
			int rejectCnt = 0;
			for (String field : fields) {
				if (entityMeta.isRowVersionField(entityMeta.getFieldMeta(field))) {
					rejectCnt++;
				}
			}
			if (rejectCnt > 0) {
				int[] keepIndex = new int[fields.length - rejectCnt];
				int keepCnt = 0;
				for (int i = 0; i < fields.length; i++) {
					if (!entityMeta.isRowVersionField(entityMeta.getFieldMeta(fields[i]))) {
						keepIndex[keepCnt++] = i;
					}
				}
				Integer[] tmpTypes = new Integer[keepCnt];
				for (int i = 0; i < keepCnt; i++) {
					tmpTypes[i] = bindTypes[keepIndex[i]];
				}
				bindTypes = tmpTypes;
				List<Object[]> filteredParams = new ArrayList<Object[]>(realParams.size());
				for (Object[] row : realParams) {
					Object[] tmpRow = new Object[keepCnt];
					for (int i = 0; i < keepCnt; i++) {
						tmpRow[i] = row[keepIndex[i]];
					}
					filteredParams.add(tmpRow);
				}
				realParams = filteredParams;
			}
		}
		return SqlUtil.batchUpdateForPOJO(sqlToyContext.getTypeHandler(), realSql, realParams, bindTypes, batchSize,
				autoCommit, conn, profile);
	}

	/**
	 * Oracle LOB字段绑定兼容:文本LOB字段声明jdbcType=VARCHAR/OTHER+nativeType=LONGTEXT/NCLOB时,
	 * 若绑定类型仍沿用jdbcType会走setString;Oracle 11g对超过4000字节的setString按LONG发送报ORA-01461
	 * (真库实证),而绑定切CLOB/NCLOB后走setClob/setNClob正常。切换后CLOB的裸?无需to_clob(11g/23ai实证),
	 * NCLOB在Oracle23ai的NULL参数裸?仍报ORA-12704,SQL继续用to_nclob(?)。文本LOB切换见NativeTypeUtils。
	 * 同理非BLOB映射的二进制LOB字段绑定仍按BINARY/VARBINARY(RAW(2000))定型,裸 nvl(?,列) 对BLOB列
	 * 已有数据>2000字节报ORA-22835(真库实证),须切BLOB走setBlob/setNull(BLOB)两端同型。
	 * 字段元数据已能确认实际是LOB,故仅将这些字段的绑定类型切换为CLOB/NCLOB/BLOB(不按值长度猜测,
	 * 不影响普通标量字段及原生LOB映射);返回副本,不修改EntityMeta共享类型数组。
	 */
	private static Integer[] resolveOracleLobBindTypes(EntityMeta entityMeta, String[] fields, Integer[] types,
			Integer dbType) {
		// update 2026-12-23 IDENTITY/SEQUENCE 的 save/saveAll 传入
		// fields=rejectId(去主键)、types=含主键全量,
		// 主键排末尾(EntityManager fieldList 非主键先入、ID 最后追加),故 types 前 fields.length 项与
		// fields
		// 前缀对齐;原 types.length!=fields.length 直接返回会整段跳过 LOB 绑定适配(大文本仍按 VARCHAR 绑定,
		// 旧 ojdbc 有 ORA-01461 风险)。改为仅 types 短于 fields 才退回,调整时按 fields 长度建数组与绑定值
		// (reflectColumns 同源)严格对齐;匹配案(fields.length==types.length)arraycopy 全量等价原
		// clone,行为不变
		if (types == null || fields == null || types.length < fields.length || dbType == null
				|| (dbType.intValue() != DBType.ORACLE && dbType.intValue() != DBType.ORACLE11)) {
			return types;
		}
		Integer[] adjusted = null;
		FieldMeta fieldMeta;
		Integer bindType;
		for (int i = 0; i < fields.length; i++) {
			fieldMeta = entityMeta.getFieldMeta(fields[i]);
			if (fieldMeta == null) {
				continue;
			}
			bindType = NativeTypeUtils.getLobBindType(fieldMeta.getNativeType(), fieldMeta.getType());
			if (bindType != null && !bindType.equals(types[i])) {
				if (adjusted == null) {
					adjusted = new Integer[fields.length];
					System.arraycopy(types, 0, adjusted, 0, fields.length);
				}
				adjusted[i] = bindType;
			}
		}
		return adjusted == null ? types : adjusted;
	}

	/**
	 * @param sqlToyContext
	 * @param entity
	 * @param entityMeta
	 * @param forceUpdateFields
	 * @param conn
	 * @param profile
	 * @param tableName
	 * @return
	 * @throws Exception 单笔记录修改
	 */
	public static Long update(SqlToyContext sqlToyContext, Serializable entity, EntityMeta entityMeta,
			String[] forceUpdateFields, Connection conn, DBProfile profile, String tableName) throws Exception {
		Integer dbType = profile.getDbType();
		String realTable = entityMeta.getSchemaTable(tableName, dbType);
		// 无主键
		if (entityMeta.getIdArray() == null) {
			throw new IllegalArgumentException("table [" + realTable
					+ "] has no primary key, does not match the update/updateAll rules, please check the table design!");
		}
		// 全部是主键则无需update
		if (entityMeta.getRejectIdFieldArray(true) == null) {
			logger.warn(
					"table:{} all fields are primary keys and there is no field to update, skip the update operation!",
					realTable);
			return 0L;
		}
		// 构造全新的修改记录参数赋值反射(覆盖之前的)
		ReflectPropsHandler handler = getUpdateReflectHandler(null, forceUpdateFields,
				sqlToyContext.getUnifyFieldsHandler());
		// 字段加密处理
		handler = getSecureReflectHandler(handler, sqlToyContext.getFieldsSecureProvider(),
				sqlToyContext.getDesensitizeProvider(), entityMeta.getSecureFields());
		Object[] fieldsValues = BeanUtil.reflectBeanToAry(entity, entityMeta.getFieldsArray(true), null, handler);
		// 判断主键是否为空
		int pkIndex = entityMeta.getIdIndex() - entityMeta.getGeneratedColsCnt();
		for (int i = pkIndex, end = pkIndex + entityMeta.getIdArray().length; i < end; i++) {
			if (StringUtil.isBlank(fieldsValues[i])) {
				throw new IllegalArgumentException("update table [" + realTable
						+ "] by entity, the primary key fields must be assigned, please check!");
			}
		}
		// 构建update语句
		String updateSql = generateUpdateSql(sqlToyContext.getUnifyFieldsHandler(), profile, entityMeta,
				forceUpdateFields, realTable);
		if (updateSql == null) {
			throw new IllegalArgumentException(
					"update sql is null, the reason is that no fields to update are configured, please check!");
		}
		String[] paramsName = entityMeta.getFieldsArray(true);
		// 回写update公共属性值
		BeanUtil.backWriteUnifyFields(entity,
				BeanUtil.getUnifyFieldIndex(sqlToyContext.getUnifyFieldsHandler(), paramsName, 2), fieldsValues);
		// update 2026-9-5 sqlserver的rowversion列在update set生成时被排除,绑定的参数数组需同步剔除,保持占位符对齐
		Object[] bindValues = fieldsValues;
		Integer[] bindTypes = resolveOracleLobBindTypes(entityMeta, paramsName, entityMeta.getFieldsTypeArray(true),
				dbType);
		if (dbType != null && dbType.intValue() == DBType.SQLSERVER) {
			String[] fields = entityMeta.getFieldsArray(true);
			List<String> tmpNames = new ArrayList<String>();
			List<Object> tmpValues = new ArrayList<Object>();
			List<Integer> tmpTypes = new ArrayList<Integer>();
			for (int i = 0; i < fields.length; i++) {
				if (!entityMeta.isRowVersionField(entityMeta.getFieldMeta(fields[i]))) {
					tmpNames.add(fields[i]);
					tmpValues.add(fieldsValues[i]);
					tmpTypes.add(bindTypes[i]);
				}
			}
			if (tmpValues.size() != fields.length) {
				paramsName = tmpNames.toArray(new String[0]);
				bindValues = tmpValues.toArray();
				bindTypes = tmpTypes.toArray(new Integer[0]);
			}
		}
		SqlToyResult sqlToyResult = new SqlToyResult(updateSql, bindValues);
		SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
		sqlToyConfig.setSqlType(SqlType.update);
		sqlToyConfig.setSql(updateSql);
		sqlToyConfig.setParamsName(paramsName);
		// update 2022-9-10 调用sql执行拦截器(doInterceptors)
		sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.update, sqlToyResult, entity.getClass(),
				profile);
		return SqlUtil.executeSql(sqlToyContext.getTypeHandler(), sqlToyResult.getSql(), sqlToyResult.getParamsValue(),
				bindTypes, conn, profile, null, false);
	}

	/**
	 * @param sqlToyContext
	 * @param entity
	 * @param forceUpdateFields
	 * @param cascade
	 * @param generateSqlHandler
	 * @param forceCascadeClasses
	 * @param subTableForceUpdateProps
	 * @param conn
	 * @param profile
	 * @param tableName
	 * @throws Exception 单个对象修改，包含接连修改
	 */
	public static Long update(SqlToyContext sqlToyContext, Serializable entity, String[] forceUpdateFields,
			final boolean cascade, final GenerateSqlHandler generateSqlHandler, final Class[] forceCascadeClasses,
			final HashMap<Class, String[]> subTableForceUpdateProps, Connection conn, DBProfile profile,
			String tableName) throws Exception {
		Integer dbType = profile.getDbType();
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(entity.getClass());
		String realTable = entityMeta.getSchemaTable(tableName, dbType);
		// 无主键
		if (entityMeta.getIdArray() == null) {
			throw new IllegalArgumentException("table [" + realTable
					+ "] has no primary key, does not match the update/updateAll rules, please check the table design!");
		}
		// 全部是主键则无需update
		if (entityMeta.getRejectIdFieldArray(true) == null) {
			logger.warn(
					"table:{} all fields are primary keys and there is no field to update, skip the update operation!",
					realTable);
			return 0L;
		}
		Long updateCnt = update(sqlToyContext, entity, entityMeta, forceUpdateFields, conn, profile, tableName);
		// 不存在级联操作
		if (!cascade || entityMeta.getCascadeModels().isEmpty()) {
			return updateCnt;
		}
		// 级联保存
		HashMap<Type, String> typeMap = new HashMap<Type, String>();
		// 即使子对象数据是null,也强制进行级联修改(null表示删除子表数据)
		if (forceCascadeClasses != null) {
			for (Type type : forceCascadeClasses) {
				typeMap.put(type, "");
			}
		}
		// 级联子表数据
		List subTableData = null;
		String[] forceUpdateProps = null;
		EntityMeta subTableEntityMeta;
		// 对子表进行级联处理
		for (TableCascadeModel cascadeModel : entityMeta.getCascadeModels()) {
			final String[] mappedFields = cascadeModel.getMappedFields();
			final Object[] mappedFieldValues = BeanUtil.reflectBeanToAry(entity, cascadeModel.getFields());
			subTableEntityMeta = sqlToyContext.getEntityMeta(cascadeModel.getMappedType());
			// update 2026-9-7
			// sqlserver的级联子表按目标库元数据校准rowversion判据(自SqlServerDialectUtils.update迁入)
			if (dbType != null && dbType.intValue() == DBType.SQLSERVER) {
				SqlServerDialectUtils.ensureRowVersionMeta(sqlToyContext, conn, profile, null,
						cascadeModel.getMappedType());
			}
			forceUpdateProps = (subTableForceUpdateProps == null) ? null
					: subTableForceUpdateProps.get(cascadeModel.getMappedType());
			// oneToMany
			if (cascadeModel.getCascadeType() == 1) {
				subTableData = (List) BeanUtil.getProperty(entity, cascadeModel.getProperty());
			} else {
				subTableData = new ArrayList();
				Object item = BeanUtil.getProperty(entity, cascadeModel.getProperty());
				if (item != null) {
					subTableData.add(item);
				}
			}
			// 针对子表存量数据,调用级联修改的语句，分delete 和update两种操作 1、删除存量数据;2、设置存量数据状态为停用
			if (cascadeModel.getCascadeUpdateSql() != null && ((subTableData != null && !subTableData.isEmpty())
					|| typeMap.containsKey(cascadeModel.getMappedType()))) {
				SqlExecuteStat.debug("update existed records before cascade update sub table", null);
				// 根据quickvo配置文件针对cascade中update-cascade配置组织具体操作sql
				SqlToyResult sqlToyResult = SqlConfigParseUtils.processSql(cascadeModel.getCascadeUpdateSql(),
						mappedFields, mappedFieldValues, profile.getDialect());
				SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
				sqlToyConfig.setSqlType(SqlType.update);
				sqlToyConfig.setSql(cascadeModel.getCascadeUpdateSql());
				sqlToyConfig.setParamsName(mappedFields);
				// update 2022-9-10 调用sql执行拦截器(doInterceptors)
				sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.execute, sqlToyResult,
						cascadeModel.getMappedType(), profile);
				SqlUtil.executeSql(sqlToyContext.getTypeHandler(), sqlToyResult.getSql(), sqlToyResult.getParamsValue(),
						null, conn, profile, null, true);
			}
			// 子表数据不为空,采取saveOrUpdateAll操作
			if (subTableData != null && !subTableData.isEmpty()) {
				logger.info("update the main table:{} with its cascade sub table:{} for update operation!", realTable,
						subTableEntityMeta.getTableName());
				SqlExecuteStat.debug("cascade update sub table", null);
				// 回写关联字段赋值
				BeanUtil.batchSetProperties(subTableData, mappedFields, mappedFieldValues, true);
				// update 2020-07-30
				// 针对mysql和postgresql、sqlite常用数据库做针对性处理:这些库存在缺陷(字段值不为null时会报错),
				// 这里需要进行修改
				if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.TIDB
						|| dbType == DBType.DORIS || dbType == DBType.STARROCKS) {
					mysqlSaveOrUpdateAll(sqlToyContext, subTableEntityMeta, subTableData, null, forceUpdateProps, conn,
							profile);
				} else if (dbType == DBType.POSTGRESQL14 || dbType == DBType.HIGHGO) {
					// update 2026-10-12 补HIGHGO:PG12内核无merge(级联子表merge真库报syntax error at or near
					// "merge"),
					// 走pg14形态update+saveIgnore兜底(与PostgreSqlDialect.saveOrUpdateAll的HIGHGO兜底同因;
					// 此静态调用不经方言虚分派,须在此显式分派)
					postgres14SaveOrUpdateAll(sqlToyContext, subTableEntityMeta, subTableData, null, forceUpdateProps,
							conn, profile);
				} else if (dbType == DBType.OCEANBASE) {
					oceanBaseSaveOrUpdateAll(sqlToyContext, subTableEntityMeta, subTableData, null, forceUpdateProps,
							conn, profile);
				} else if (dbType == DBType.SQLITE) {
					sqliteSaveOrUpdateAll(sqlToyContext, subTableEntityMeta, subTableData, null, forceUpdateProps, conn,
							profile);
				}
				// db2/oracle/mssql/postgresql15+/gaussdb/kingbase/dm/h2 通过merge 方式
				else {
					saveOrUpdateAll(sqlToyContext, subTableData, sqlToyContext.getBatchSize(), subTableEntityMeta,
							forceUpdateProps, generateSqlHandler,
							// 设置关联外键字段的属性值(来自主表的主键)
							null, conn, profile, null);
				}
			} else {
				logger.info(
						"update of the main table:{} with its cascade sub table:{} is not executed, sub table data is empty!",
						realTable, subTableEntityMeta.getTableName());
			}
		}
		return updateCnt;
	}

	// update 2020-07-30 级联操作时,子表会涉及saveOrUpdateAll动作,而mysql和postgresql对应的ON
	// DUPLICATE KEY UPDATE
	// 当字段为非空时报错,因此需特殊处理
	private static void mysqlSaveOrUpdateAll(SqlToyContext sqlToyContext, final EntityMeta entityMeta, List<?> entities,
			ReflectPropsHandler reflectPropsHandler, final String[] forceUpdateFields, Connection conn,
			DBProfile profile) throws Exception {
		Integer dbType = profile.getDbType();
		int batchSize = sqlToyContext.getBatchSize();
		final String tableName = entityMeta.getSchemaTable(null, dbType);
		Long updateCnt = updateAll(sqlToyContext, entities, batchSize, forceUpdateFields, reflectPropsHandler, conn,
				profile, null, tableName, true);
		// update 2026-9-14 如果修改的记录数量跟总记录数量一致,表示全部是修改
		// 与MySqlDialect.saveOrUpdateAll同步豁免oceanbase:ob按mysql方言配置时dbType为MYSQL从本方法进入,
		// 其驱动批量计数失真会把待新增行判为已修改而跳过insert,级联子表静默丢行;
		// 真mysql计数精确保留判据,SR/Doris计数可靠且判据跳过为其null保持语义所需
		if (updateCnt >= entities.size() && !profile.isOceanBase()) {
			logger.debug("updated records of the cascade sub table{} is:{}", tableName, updateCnt);
			return;
		}
		// mysql只支持identity,sequence 值忽略
		boolean isAssignPK = MySqlDialectUtils.allowAssignPKValue(entityMeta.getIdStrategy(), profile);
		String insertSql = DialectExtUtils.generateInsertSql(sqlToyContext.getUnifyFieldsHandler(), profile, entityMeta,
				entityMeta.getIdStrategy(), "NEXTVAL FOR " + entityMeta.getSequence(), isAssignPK, tableName);
		// update 2026-9-14 与DorisDialect.saveAllIgnoreExist同步:SR/Doris不支持insert
		// ignore语法(报Unexpected input 'ignore'),
		// 其PK/UNIQUE模型insert即整行upsert无需前缀
		if (dbType != DBType.DORIS && dbType != DBType.STARROCKS) {
			insertSql = insertSql.replaceFirst("(?i)insert ", "insert ignore ");
		}
		Long saveCnt = saveAll(sqlToyContext, entityMeta, entityMeta.getIdStrategy(), isAssignPK, insertSql, entities,
				batchSize, reflectPropsHandler, conn, profile, null);
		logger.debug("cascade sub table:{} updated records:{}, saved records:{}", tableName, updateCnt, saveCnt);
	}

	// 针对oceanBase
	private static void oceanBaseSaveOrUpdateAll(SqlToyContext sqlToyContext, final EntityMeta entityMeta,
			List<?> entities, ReflectPropsHandler reflectPropsHandler, final String[] forceUpdateFields,
			Connection conn, DBProfile profile) throws Exception {
		Integer dbType = profile.getDbType();
		int batchSize = sqlToyContext.getBatchSize();
		final String tableName = entityMeta.getSchemaTable(null, dbType);
		Long updateCnt = updateAll(sqlToyContext, entities, batchSize, forceUpdateFields, reflectPropsHandler, conn,
				profile, null, tableName, true);
		// 如果修改的记录数量跟总记录数量一致,表示全部是修改
		if (updateCnt >= entities.size()) {
			logger.debug("updated records of the cascade sub table{} is:{}", tableName, updateCnt);
			return;
		}
		Long saveCnt = saveAllIgnoreExist(sqlToyContext, entities, batchSize, entityMeta, new GenerateSqlHandler() {
			@Override
			public String generateSql(EntityMeta entityMeta, String[] forceUpdateFields) {
				PKStrategy pkStrategy = entityMeta.getIdStrategy();
				String sequence = entityMeta.getSequence() + ".nextval";
				if (pkStrategy != null && PKStrategy.IDENTITY.equals(pkStrategy)) {
					pkStrategy = PKStrategy.SEQUENCE;
					sequence = entityMeta.getFieldMeta(entityMeta.getIdArray()[0]).getDefaultValue();
				}
				return DialectUtils.mergeIgnore(sqlToyContext.getUnifyFieldsHandler(), profile, entityMeta, pkStrategy,
						"dual", sequence, OracleDialectUtils.allowAssignPKValue(pkStrategy), tableName);
			}
		}, reflectPropsHandler, conn, profile, null);
		logger.debug("cascade sub table:{} updated records:{}, saved records:{}", tableName, updateCnt, saveCnt);
	}

	// 针对postgresql14以下版本 数据库
	private static void postgres14SaveOrUpdateAll(SqlToyContext sqlToyContext, final EntityMeta entityMeta,
			List<?> entities, ReflectPropsHandler reflectPropsHandler, final String[] forceUpdateFields,
			Connection conn, DBProfile profile) throws Exception {
		Integer dbType = profile.getDbType();
		int batchSize = sqlToyContext.getBatchSize();
		final String tableName = entityMeta.getSchemaTable(null, dbType);
		Long updateCnt = updateAll(sqlToyContext, entities, batchSize, forceUpdateFields, reflectPropsHandler, conn,
				profile, null, tableName, true);
		// 如果修改的记录数量跟总记录数量一致,表示全部是修改
		if (updateCnt >= entities.size()) {
			logger.debug("updated records of the cascade sub table{} is:{}", tableName, updateCnt);
			return;
		}
		// identity不再伪造成sequence+DEFAULT(COALESCE(?,DEFAULT)在pg系是非法sql,DEFAULT只能裸用于VALUES项),
		// 统一改走saveAll:identity主键按rejectId反射,与insertIgnore省略主键列的sql保持占位符与参数对齐
		PKStrategy pkStrategy = entityMeta.getIdStrategy();
		String sequence = "nextval('" + entityMeta.getSequence() + "')";
		if ((dbType == DBType.GAUSSDB || dbType == DBType.OPENGAUSS || dbType == DBType.STARDB || dbType == DBType.OSCAR
				|| dbType == DBType.MOGDB || dbType == DBType.VASTBASE) && pkStrategy != null
				&& PKStrategy.SEQUENCE.equals(pkStrategy)) {
			sequence = entityMeta.getSequence() + ".nextval";
		}
		boolean isAssignPK = PostgreSqlDialectUtils.allowAssignPKValue(pkStrategy);
		if (dbType == DBType.GAUSSDB || dbType == DBType.MOGDB || dbType == DBType.STARDB || dbType == DBType.OSCAR
				|| dbType == DBType.OPENGAUSS || dbType == DBType.VASTBASE) {
			isAssignPK = OpenGaussDialectUtils.allowAssignPKValue(pkStrategy);
		}
		String insertIgnoreSql = DialectExtUtils.insertIgnore(sqlToyContext.getUnifyFieldsHandler(), profile,
				entityMeta, pkStrategy, sequence, isAssignPK, tableName);
		Long saveCnt = saveAll(sqlToyContext, entityMeta, pkStrategy, isAssignPK, insertIgnoreSql, entities, batchSize,
				reflectPropsHandler, conn, profile, null);
		logger.debug("cascade sub table:{} updated records:{}, saved records:{}", tableName, updateCnt, saveCnt);
	}

	// 针对sqlite 数据库
	private static void sqliteSaveOrUpdateAll(SqlToyContext sqlToyContext, final EntityMeta entityMeta,
			List<?> entities, ReflectPropsHandler reflectPropsHandler, final String[] forceUpdateFields,
			Connection conn, DBProfile profile) throws Exception {
		Integer dbType = profile.getDbType();
		int batchSize = sqlToyContext.getBatchSize();
		final String tableName = entityMeta.getSchemaTable(null, dbType);
		Long updateCnt = updateAll(sqlToyContext, entities, batchSize, forceUpdateFields, reflectPropsHandler, conn,
				profile, null, tableName, true);
		// 如果修改的记录数量跟总记录数量一致,表示全部是修改
		if (updateCnt >= entities.size()) {
			logger.debug("updated records of the cascade sub table{} is:{}", tableName, updateCnt);
			return;
		}
		// sqlite只支持identity,sequence 值忽略
		boolean isAssignPK = SqliteDialectUtils.allowAssignPKValue(entityMeta.getIdStrategy());
		String insertSql = DialectExtUtils
				.generateInsertSql(sqlToyContext.getUnifyFieldsHandler(), profile, entityMeta,
						entityMeta.getIdStrategy(), "NEXTVAL FOR " + entityMeta.getSequence(), isAssignPK, tableName)
				.replaceFirst("(?i)insert ", "insert or ignore ");
		Long saveCnt = saveAll(sqlToyContext, entityMeta, entityMeta.getIdStrategy(), isAssignPK, insertSql, entities,
				batchSize, reflectPropsHandler, conn, profile, null);
		logger.debug("cascade sub table:{} updated records:{}, saved records:{}", tableName, updateCnt, saveCnt);
	}

	/**
	 * @param sqlToyContext
	 * @param entities
	 * @param batchSize
	 * @param forceUpdateFields
	 * @param reflectPropsHandler
	 * @param conn
	 * @param profile
	 * @param autoCommit
	 * @param tableName
	 * @param skipNull
	 * @return
	 * @throws Exception 批量对象修改
	 */
	public static Long updateAll(SqlToyContext sqlToyContext, List<?> entities, final int batchSize,
			final String[] forceUpdateFields, ReflectPropsHandler reflectPropsHandler, Connection conn,
			DBProfile profile, final Boolean autoCommit, String tableName, boolean skipNull) throws Exception {
		Integer dbType = profile.getDbType();
		if (entities == null || entities.isEmpty()) {
			return 0L;
		}
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(entities.get(0).getClass());
		String realTable = entityMeta.getSchemaTable(tableName, dbType);
		// 无主键
		if (entityMeta.getIdArray() == null) {
			throw new IllegalArgumentException("table [" + realTable
					+ "] has no primary key, does not match the update/updateAll rules, please check the table design!");
		}
		// 全部是主键则无需update
		if (entityMeta.getRejectIdFieldArray(true) == null) {
			logger.warn(
					"table:{} all fields are primary keys and there is no field to update, skip the update operation!",
					realTable);
			return 0L;
		}
		// 构造全新的修改记录参数赋值反射(覆盖之前的)
		ReflectPropsHandler handler = getUpdateReflectHandler(reflectPropsHandler, forceUpdateFields,
				sqlToyContext.getUnifyFieldsHandler());
		// 字段加密处理
		handler = getSecureReflectHandler(handler, sqlToyContext.getFieldsSecureProvider(),
				sqlToyContext.getDesensitizeProvider(), entityMeta.getSecureFields());
		List<Object[]> paramsValues = BeanUtil.reflectBeansToInnerAry(entities, entityMeta.getFieldsArray(true), null,
				handler);
		// update 2026-1-20 批量回写update公共属性值(移到判主键为null前面,避免数据被移除回写无法对应)
		BeanUtil.batchBackWriteUnifyFields(entities,
				BeanUtil.getUnifyFieldIndex(sqlToyContext.getUnifyFieldsHandler(), entityMeta.getFieldsArray(true), 2),
				paramsValues);
		// 判断主键是否为空
		int pkIndex = entityMeta.getIdIndex() - entityMeta.getGeneratedColsCnt();
		int end = pkIndex + entityMeta.getIdArray().length;
		int index = 0;
		// 累计多少行为空
		int skipCount = 0;
		Iterator<Object[]> iter = paramsValues.iterator();
		Object[] rowValues;
		while (iter.hasNext()) {
			rowValues = iter.next();
			for (int i = pkIndex; i < end; i++) {
				// 判断主键值是否为空
				if (StringUtil.isBlank(rowValues[i])) {
					// 跳过主键值为空的
					if (skipNull) {
						skipCount++;
						iter.remove();
						break;
					} else {
						throw new IllegalArgumentException("updateAll table [" + realTable
								+ "] by entity, the primary key fields must be assigned! row:" + index
								+ " pk field value is null!");
					}
				}
			}
			index++;
		}
		if (skipCount > 0) {
			logger.debug("a total of:{} rows were skipped for update because their primary key values are null!",
					skipCount);
		}
		// 构建update语句
		String updateSql = generateUpdateSql(sqlToyContext.getUnifyFieldsHandler(), profile, entityMeta,
				forceUpdateFields, realTable);
		if (updateSql == null) {
			throw new IllegalArgumentException(
					"updateAll sql is null, the reason is that no fields to update are configured, please check!");
		}
		List<Object[]> realParams = paramsValues;
		String realSql = updateSql;
		if (sqlToyContext.hasSqlInterceptors()) {
			SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
			sqlToyConfig.setSqlType(SqlType.update);
			sqlToyConfig.setSql(updateSql);
			sqlToyConfig.setParamsName(entityMeta.getFieldsArray(true));
			SqlToyResult sqlToyResult = new SqlToyResult(updateSql, paramsValues.toArray());
			sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.updateAll, sqlToyResult,
					entities.get(0).getClass(), profile);
			realSql = sqlToyResult.getSql();
			realParams = CollectionUtil.arrayToList(sqlToyResult.getParamsValue());
		}
		SqlExecuteStat.showSql("batch update [" + realParams.size() + "] rows", realSql, null);
		// update 2026-9-5 sqlserver的rowversion列在update set生成时被排除,绑定的参数需同步剔除,保持占位符对齐
		Integer[] bindTypes = resolveOracleLobBindTypes(entityMeta, entityMeta.getFieldsArray(true),
				entityMeta.getFieldsTypeArray(true), dbType);
		if (dbType != null && dbType.intValue() == DBType.SQLSERVER) {
			String[] fields = entityMeta.getFieldsArray(true);
			boolean hasRowVersion = false;
			for (String field : fields) {
				if (entityMeta.isRowVersionField(entityMeta.getFieldMeta(field))) {
					hasRowVersion = true;
					break;
				}
			}
			if (hasRowVersion) {
				int[] keepIndex = new int[fields.length];
				int keepCnt = 0;
				for (int i = 0; i < fields.length; i++) {
					if (!entityMeta.isRowVersionField(entityMeta.getFieldMeta(fields[i]))) {
						keepIndex[keepCnt++] = i;
					}
				}
				Integer[] tmpTypes = new Integer[keepCnt];
				for (int i = 0; i < keepCnt; i++) {
					tmpTypes[i] = bindTypes[keepIndex[i]];
				}
				bindTypes = tmpTypes;
				List<Object[]> filteredParams = new ArrayList<Object[]>(realParams.size());
				for (Object[] row : realParams) {
					Object[] tmpRow = new Object[keepCnt];
					for (int i = 0; i < keepCnt; i++) {
						tmpRow[i] = row[keepIndex[i]];
					}
					filteredParams.add(tmpRow);
				}
				realParams = filteredParams;
			}
		}
		return SqlUtil.batchUpdateForPOJO(sqlToyContext.getTypeHandler(), realSql, realParams, bindTypes, batchSize,
				autoCommit, conn, profile);
	}

	/**
	 * @param sqlToyContext
	 * @param entity
	 * @param conn
	 * @param profile
	 * @param tableName
	 * @return
	 * @throws Exception 删除单个对象以及其级联表数据
	 */
	public static Long delete(SqlToyContext sqlToyContext, Serializable entity, Connection conn, DBProfile profile,
			final String tableName) throws Exception {
		Integer dbType = profile.getDbType();
		if (entity == null) {
			return 0L;
		}
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(entity.getClass());
		String realTable = entityMeta.getSchemaTable(tableName, dbType);
		if (null == entityMeta.getIdArray()) {
			throw new IllegalArgumentException(
					"delete operation, table [" + realTable + "] has no primary key, please check the table design!");
		}
		Object[] idValues = BeanUtil.reflectBeanToAry(entity, entityMeta.getIdArray());
		Integer[] parameterTypes = new Integer[idValues.length];
		boolean validator = true;
		// 判断主键值是否为空
		for (int i = 0, n = idValues.length; i < n; i++) {
			parameterTypes[i] = entityMeta.getColumnJdbcType(entityMeta.getIdArray()[i]);
			if (StringUtil.isBlank(idValues[i])) {
				validator = false;
				break;
			}
		}
		if (!validator) {
			throw new IllegalArgumentException(realTable
					+ " delete operate is illegal,table must has primary key and all primaryKey's value must has value!");
		}
		String cascadeParentSql = cascadeDeleteParentSql(sqlToyContext, entityMeta, realTable, OperateType.delete,
				dbType);
		// 级联删除子表数据
		if (!entityMeta.getCascadeModels().isEmpty()) {
			int mapFieldSize;
			for (TableCascadeModel cascadeModel : entityMeta.getCascadeModels()) {
				EntityMeta subMeta;
				// 如果数据库本身通过on delete cascade机制，则sqltoy无需进行删除操作
				if (cascadeModel.isDelete()) {
					subMeta = sqlToyContext.getEntityMeta(cascadeModel.getMappedType());
					Object[] mainFieldValues = BeanUtil.reflectBeanToAry(entity, cascadeModel.getFields());
					mapFieldSize = cascadeModel.getFields().length;
					for (int i = 0; i < mapFieldSize; i++) {
						if (mainFieldValues[i] == null) {
							throw new IllegalArgumentException("table [" + realTable + "] cascade delete sub table ["
									+ subMeta.getTableName() + "], the mapped property [" + cascadeModel.getFields()[i]
									+ "] value is null, please check!");
						}
					}
					int parentParamSize = cascadeParentSql == null ? 0 : idValues.length;
					Integer[] subTableFieldType = new Integer[mapFieldSize + parentParamSize];
					for (int i = 0, n = mapFieldSize; i < n; i++) {
						subTableFieldType[i] = subMeta.getColumnJdbcType(cascadeModel.getMappedFields()[i]);
					}
					String subDeleteSql = ReservedWordsUtil.convertSql(cascadeModel.getDeleteSubTableSql(), dbType);
					SqlExecuteStat.debug("cascade delete", null);
					SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
					sqlToyConfig.setSqlType(SqlType.delete);
					sqlToyConfig.setSql(subDeleteSql);
					sqlToyConfig.setParamsName(cascadeModel.getFields());
					SqlToyResult sqlToyResult = new SqlToyResult(subDeleteSql, mainFieldValues);
					// update 2022-9-10 调用sql执行拦截器(doInterceptors)
					sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.deleteAll, sqlToyResult,
							cascadeModel.getMappedType(), profile);
					if (cascadeParentSql != null) {
						sqlToyResult.setSql(sqlToyResult.getSql() + " and exists (" + cascadeParentSql + ")");
						Object[] childParams = sqlToyResult.getParamsValue();
						Object[] params = new Object[childParams.length + parentParamSize];
						System.arraycopy(childParams, 0, params, 0, childParams.length);
						System.arraycopy(idValues, 0, params, childParams.length, parentParamSize);
						System.arraycopy(parameterTypes, 0, subTableFieldType, mapFieldSize, parentParamSize);
						sqlToyResult.setParamsValue(params);
					}
					SqlUtil.executeSql(sqlToyContext.getTypeHandler(), sqlToyResult.getSql(),
							sqlToyResult.getParamsValue(), subTableFieldType, conn, profile, null, true);
				}
			}
		}
		// 与deleteAll保持一致,对delete语句做保留字转换(idArgWhereSql中的保留字以sqlserver的[]形式标记)
		String deleteSql = ReservedWordsUtil
				.convertSql("delete from ".concat(realTable).concat(" ").concat(entityMeta.getIdArgWhereSql()), dbType);
		SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
		sqlToyConfig.setSqlType(SqlType.delete);
		sqlToyConfig.setSql(deleteSql);
		sqlToyConfig.setParamsName(entityMeta.getIdArray());
		SqlToyResult sqlToyResult = new SqlToyResult(deleteSql, idValues);
		// update 2022-9-10 调用sql执行拦截器(doInterceptors)
		sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.delete, sqlToyResult, entity.getClass(),
				profile);
		return SqlUtil.executeSql(sqlToyContext.getTypeHandler(), sqlToyResult.getSql(), sqlToyResult.getParamsValue(),
				parameterTypes, conn, profile, null, true);
	}

	/**
	 * @param sqlToyContext
	 * @param entities
	 * @param batchSize
	 * @param conn
	 * @param profile
	 * @param autoCommit
	 * @param tableName
	 * @return
	 * @throws Exception 批量删除对象并级联删除掉子表数据
	 */
	public static Long deleteAll(SqlToyContext sqlToyContext, List<?> entities, final int batchSize, Connection conn,
			DBProfile profile, final Boolean autoCommit, final String tableName) throws Exception {
		Integer dbType = profile.getDbType();
		if (null == entities || entities.isEmpty()) {
			return 0L;
		}
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(entities.get(0).getClass());
		String realTable = entityMeta.getSchemaTable(tableName, dbType);
		if (null == entityMeta.getIdArray()) {
			throw new IllegalArgumentException("delete/deleteAll operation, table [" + realTable
					+ "] has no primary key, please check the table design!");
		}
		List<Object[]> idValues = BeanUtil.reflectBeansToInnerAry(entities, entityMeta.getIdArray(), null, null);
		// 判断主键值是否存在空
		Object[] idsValue;
		for (int i = 0, n = idValues.size(); i < n; i++) {
			idsValue = idValues.get(i);
			for (Object obj : idsValue) {
				if (StringUtil.isBlank(obj)) {
					throw new IllegalArgumentException(
							"row:" + i + " pk field value is blank, batch delete is based on primary key, table ["
									+ realTable + "] primary key must not be null!");
				}
			}
		}
		int idsLength = entityMeta.getIdArray().length;
		Integer[] parameterTypes = new Integer[idsLength];
		for (int i = 0, n = idsLength; i < n; i++) {
			parameterTypes[i] = entityMeta.getColumnJdbcType(entityMeta.getIdArray()[i]);
		}
		// 数据库是否支持(field1,field2) in (:value1,:value2) 多字段in
		boolean supportMultiFieldIn = DataSourceUtils.isSupportMultiFieldIn(dbType);
		String cascadeParentSql = cascadeDeleteParentSql(sqlToyContext, entityMeta, realTable, OperateType.deleteAll,
				dbType);
		// 级联批量删除子表数据
		if (!entityMeta.getCascadeModels().isEmpty()) {
			EntityMeta subTableMeta;
			String delSubTableSql;
			int mapFieldSize;
			int meter = 0;
			for (TableCascadeModel cascadeModel : entityMeta.getCascadeModels()) {
				// 如果数据库本身通过on delete cascade机制，则sqltoy无需进行删除操作
				if (cascadeModel.isDelete()) {
					subTableMeta = sqlToyContext.getEntityMeta(cascadeModel.getMappedType());
					List<Object[]> mainFieldValues = BeanUtil.reflectBeansToInnerAry(entities, cascadeModel.getFields(),
							null, null);
					mapFieldSize = cascadeModel.getFields().length;
					meter = 0;
					for (Object[] row : mainFieldValues) {
						for (int i = 0; i < mapFieldSize; i++) {
							if (row[i] == null) {
								throw new IllegalArgumentException(
										"row:" + meter + ", table [" + realTable + "] cascade delete sub table ["
												+ subTableMeta.getTableName() + "], the mapped property ["
												+ cascadeModel.getFields()[i] + "] value is null, please check!");
							}
						}
						meter++;
					}
					// 单主键或多主键且数据库支持in 多字段
					if (cascadeParentSql == null && (mapFieldSize == 1 || supportMultiFieldIn)) {
						deleteByIds(sqlToyContext, subTableMeta, cascadeModel.getFields(),
								cascadeModel.getMappedFields(), conn, profile, autoCommit,
								subTableMeta.getSchemaTable(null, null), entities);
					} else {
						int parentParamSize = cascadeParentSql == null ? 0 : idsLength;
						Integer[] subTableFieldType = new Integer[mapFieldSize + parentParamSize];
						for (int i = 0, n = mapFieldSize; i < n; i++) {
							subTableFieldType[i] = subTableMeta.getColumnJdbcType(cascadeModel.getMappedFields()[i]);
						}
						delSubTableSql = ReservedWordsUtil.convertSql(cascadeModel.getDeleteSubTableSql(), dbType);
						List<Object[]> realParams = mainFieldValues;
						String realSql = delSubTableSql;
						if (sqlToyContext.hasSqlInterceptors()) {
							SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
							sqlToyConfig.setSqlType(SqlType.delete);
							sqlToyConfig.setSql(delSubTableSql);
							sqlToyConfig.setParamsName(cascadeModel.getFields());
							SqlToyResult sqlToyResult = new SqlToyResult(delSubTableSql, mainFieldValues.toArray());
							sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.deleteAll,
									sqlToyResult, cascadeModel.getMappedType(), profile);
							realSql = sqlToyResult.getSql();
							realParams = CollectionUtil.arrayToList(sqlToyResult.getParamsValue());
						}
						if (cascadeParentSql != null) {
							realSql += " and exists (" + cascadeParentSql + ")";
							System.arraycopy(parameterTypes, 0, subTableFieldType, mapFieldSize, parentParamSize);
							List<Object[]> guardedParams = new ArrayList<Object[]>(realParams.size());
							for (int i = 0; i < realParams.size(); i++) {
								Object[] childParams = realParams.get(i);
								Object[] params = new Object[childParams.length + parentParamSize];
								System.arraycopy(childParams, 0, params, 0, childParams.length);
								System.arraycopy(idValues.get(i), 0, params, childParams.length, parentParamSize);
								guardedParams.add(params);
							}
							realParams = guardedParams;
						}
						SqlExecuteStat.showSql("cascade delete sub table records", realSql, null);
						SqlUtil.batchUpdateForPOJO(sqlToyContext.getTypeHandler(), realSql, realParams,
								subTableFieldType, sqlToyContext.getBatchSize(), null, conn, profile);
					}
				}
			}
		}
		// 单主键或多主键且数据库支持in 多字段
		if (idsLength == 1 || supportMultiFieldIn) {
			return deleteByIds(sqlToyContext, entityMeta, entityMeta.getIdArray(), entityMeta.getIdArray(), conn,
					profile, autoCommit, realTable, entities);
		}

		String deleteSql = ReservedWordsUtil
				.convertSql("delete from ".concat(realTable).concat(" ").concat(entityMeta.getIdArgWhereSql()), dbType);
		List<Object[]> realParams = idValues;
		String realSql = deleteSql;
		if (sqlToyContext.hasSqlInterceptors()) {
			SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
			sqlToyConfig.setSqlType(SqlType.delete);
			sqlToyConfig.setSql(deleteSql);
			sqlToyConfig.setParamsName(entityMeta.getIdArray());
			SqlToyResult sqlToyResult = new SqlToyResult(deleteSql, idValues.toArray());
			sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.deleteAll, sqlToyResult,
					entities.get(0).getClass(), profile);
			realSql = sqlToyResult.getSql();
			realParams = CollectionUtil.arrayToList(sqlToyResult.getParamsValue());
		}
		SqlExecuteStat.showSql("batch delete [" + realParams.size() + "] rows", realSql, null);
		return SqlUtil.batchUpdateForPOJO(sqlToyContext.getTypeHandler(), realSql, realParams, parameterTypes,
				batchSize, autoCommit, conn, profile);
	}

	// 子表删除在同一条 SQL 中检查父记录的租户范围，保持先子后父的外键删除顺序。
	private static String cascadeDeleteParentSql(SqlToyContext sqlToyContext, EntityMeta entityMeta, String table,
			OperateType operateType, Integer dbType) {
		if (entityMeta.getCascadeModels().isEmpty() || entityMeta.getTenantField() == null
				|| !sqlToyContext.hasSqlInterceptors()) {
			return null;
		}
		String sql = ReservedWordsUtil.convertSql("select 1 from " + table + " " + entityMeta.getIdArgWhereSql(),
				dbType);
		SqlToyConfig config = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
		config.setSql(sql);
		config.setSqlType(SqlType.delete);
		config.setParamsName(entityMeta.getIdArray());
		SqlToyResult result = new SqlToyResult(sql, new Object[entityMeta.getIdArray().length]);
		for (SqlInterceptor interceptor : sqlToyContext.getSqlInterceptors()) {
			if (interceptor instanceof TenantFilterInterceptor) {
				result = interceptor.decorate(sqlToyContext, config, operateType, result, entityMeta.getEntityClass(),
						dbType);
			}
		}
		if (sql.equals(result.getSql())) {
			return null;
		}
		if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57) {
			// LIMIT 阻止派生表合并，兼容树结构在同一张表中检查父记录并删除子记录。
			return "select 1 from (" + result.getSql() + " limit 1) sqltoy_cascade_parent";
		}
		return result.getSql();
	}

	/**
	 * 根据主键或外键组织in (?,?) 或多字段in模式批量删除
	 * 
	 * @param sqlToyContext
	 * @param entityMeta
	 * @param fields
	 * @param mappedFields
	 * @param conn
	 * @param profile
	 * @param autoCommit
	 * @param tableName
	 * @param entities
	 * @return
	 * @throws Exception
	 */
	private static Long deleteByIds(SqlToyContext sqlToyContext, EntityMeta entityMeta, String[] fields,
			String[] mappedFields, Connection conn, DBProfile profile, Boolean autoCommit, String tableName,
			List<?> entities) throws Exception {
		Integer dbType = profile.getDbType();
		StringBuilder sqlString;
		String key = "entities";
		if (dbType == DBType.CLICKHOUSE) {
			// alter table tableName delete where
			sqlString = new StringBuilder("alter table ".concat(tableName).concat(" delete where "));
		} else {
			sqlString = new StringBuilder("delete from ".concat(tableName).concat(" where "));
		}
		// 构造成:where (column1,column2) in ((:entities.field1,:entities.field2))
		// 是否多个条件字段
		int fieldsCnt = fields.length;
		if (fieldsCnt > 1) {
			sqlString.append(" (");
		}
		int index = 0;
		StringBuilder argsParamName = new StringBuilder();
		for (String mappedField : mappedFields) {
			if (index > 0) {
				sqlString.append(",");
				argsParamName.append(",");
			}
			sqlString.append(ReservedWordsUtil.convertWord(entityMeta.getColumnName(mappedField), dbType));
			argsParamName.append(":").append(key).append(".").append(fields[index]);
			index++;
		}
		if (fieldsCnt > 1) {
			sqlString.append(") ");
		}
		sqlString.append(" in ");
		if (fieldsCnt > 1) {
			sqlString.append(" ((").append(argsParamName.toString()).append("))");
		} else {
			sqlString.append(" (").append(argsParamName.toString()).append(")");
		}
		String dialect = DataSourceUtils.getDialect(dbType);
		// 借用查询语句参数提取机制
		QueryExecutor query = new QueryExecutor(sqlString.toString(), MapKit.map(key, entities));
		SqlToyConfig sqlToyConfig = sqlToyContext.getSqlToyConfig(query, SqlType.delete, dialect);
		QueryExecutorBuilder.initQueryExecutor(sqlToyContext, query.getInnerModel(), sqlToyConfig, false, false);
		SqlToyResult queryParam = SqlConfigParseUtils.processSql(sqlToyConfig.getSql(null),
				sqlToyConfig.getParamsName(), query.getInnerModel().getParamsValue(sqlToyContext, sqlToyConfig),
				dialect);
		queryParam = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.deleteAll, queryParam,
				entityMeta.getEntityClass(), profile);
		return SqlUtil.executeSql(sqlToyContext.getTypeHandler(), queryParam.getSql(), queryParam.getParamsValue(),
				null, conn, profile, autoCommit, false);
	}

	/**
	 * @param sqlToyContext
	 * @param entity
	 * @param paramsNamed
	 * @param conn
	 * @param profile
	 * @param tableName
	 * @param uniqueSqlHandler
	 * @return 进行唯一性查询判定
	 */
	public static boolean isUnique(SqlToyContext sqlToyContext, Serializable entity, final String[] paramsNamed,
			Connection conn, DBProfile profile, final String tableName, final UniqueSqlHandler uniqueSqlHandler,
			final Integer queryTimeout) {
		Integer dbType = profile.getDbType();
		try {
			EntityMeta entityMeta = sqlToyContext.getEntityMeta(entity.getClass());
			String[] realParamNamed;
			Object[] paramValues;
			// 边界必须与getFieldsArray(false)对齐(含生成列,尾部为主键),用(false)变体取长度,
			// 避免混用(true)变体导致有计算列时非主键/主键分界前移、字段漏判
			int rejectIdFieldsSize = (entityMeta.getRejectIdFieldArray(false) == null) ? 0
					: entityMeta.getRejectIdFieldArray(false).length;
			// 如果没有特别指定属性，则通过数据是否为null来判断具体的字段
			if (paramsNamed == null || paramsNamed.length == 0) {
				String[] fieldsArray = entityMeta.getFieldsArray(false);
				Object[] fieldValues = BeanUtil.reflectBeanToAry(entity, fieldsArray);
				List paramValueList = new ArrayList();
				List<String> paramNames = new ArrayList<String>();
				boolean hasNoPkField = false;
				for (int i = 0; i < fieldValues.length; i++) {
					if (null != fieldValues[i]) {
						// 非主键字段
						if (i < rejectIdFieldsSize) {
							hasNoPkField = true;
						}
						// 存在主键字段，则主键值仅仅作为返回结果的比较，判断是否是记录本身
						if (i >= rejectIdFieldsSize && hasNoPkField) {
							break;
						}
						paramNames.add(fieldsArray[i]);
						paramValueList.add(fieldValues[i]);
					}
				}
				paramValues = paramValueList.toArray();
				realParamNamed = paramNames.toArray(new String[0]);
			} else {
				realParamNamed = paramsNamed;
				paramValues = BeanUtil.reflectBeanToAry(entity, paramsNamed);
			}
			// 取出符合条件的2条记录
			String queryStr = uniqueSqlHandler.process(entityMeta, realParamNamed, tableName, 2);
			// update 2023-3-5 优化参数值为null场景,构造成paramName is null
			SqlToyResult sqlToyResult = SqlConfigParseUtils.processSql(queryStr, realParamNamed, paramValues,
					profile.getDialect());
			// update 2022-9-10 调用sql执行拦截器(doInterceptors)
			SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
			sqlToyConfig.setSqlType(SqlType.search);
			sqlToyConfig.setSql(queryStr);
			sqlToyConfig.setParamsName(realParamNamed);
			sqlToyResult = doInterceptors(sqlToyContext, sqlToyConfig, OperateType.unique, sqlToyResult,
					entity.getClass(), profile);
			SqlExecuteStat.showSql("uniqueness validation", sqlToyResult.getSql(), sqlToyResult.getParamsValue());
			List result = SqlUtil.findByJdbcQuery(sqlToyContext.getTypeHandler(), sqlToyResult.getSql(),
					sqlToyResult.getParamsValue(), null, null, null, conn, profile, false, null, -1, -1, queryTimeout);
			SqlExecuteStat.debug("uniqueness validation result", "record count:{}", result.size());
			if (result.size() == 0) {
				return true;
			}
			if (result.size() > 1) {
				return false;
			}
			// 表没有主键,单条记录算重复
			if (null == entityMeta.getIdArray()) {
				return false;
			}
			boolean allPK = false;
			// 判断是否是主键字段的唯一性验证
			if (realParamNamed.length == entityMeta.getIdArray().length) {
				allPK = true;
				for (String field : realParamNamed) {
					if (!entityMeta.getFieldMeta(field).isPK()) {
						allPK = false;
						break;
					}
				}
			}
			// 针对主键字段的唯一性验证,查询有记录则表示主键已经存在
			if (allPK) {
				return false;
			}
			// 判断是否是本身
			Object[] idValues = BeanUtil.reflectBeanToAry(entity, entityMeta.getIdArray());
			List compareValues = (List) result.get(0);
			// 相等表示唯一
			boolean isEqual = true;
			for (int i = 0, n = idValues.length; i < n; i++) {
				// result 第一列数据为固定的1(select 1,pk1,pk2模式),因此compareValues(i+1);
				if (null == idValues[i] || null == compareValues.get(i + 1)
						|| !idValues[i].toString().equals(compareValues.get(i + 1).toString())) {
					isEqual = false;
					break;
				}
			}
			return isEqual;
		} catch (Exception e) {
			logger.error("uniqueness query failed:{}", e.getMessage());
			logger.error("isUnique method execution failed", e);
			throw new DataAccessException(
					"isUnique query on entity=" + entity.getClass().getName() + " occurs exception:" + e.getMessage(),
					e);
		}
	}

	/**
	 * @param queryStr
	 * @return 判断是否复杂分页查询(union, 多表关联 、 存在top 、 distinct等)
	 */
	public static boolean isComplexPageQuery(String queryStr) {
		// 清除不必要的字符并转小写
		String tmpQuery = SqlUtil.clearMistyChars(queryStr.toLowerCase(Locale.ROOT), " ");
		// 字面量内容掩为等长空白,规避字面量内的join/union/','/'('参与复杂度判定
		// (hasUnion/getSymMarkIndexExcludeKeyWords内部亦会掩码,此处先掩码保证fromLastStr等截取扫描同样不受字面量干扰)
		tmpQuery = SqlConfigParseUtils.maskLiterals(tmpQuery, false);
		boolean isComplexQuery = SqlUtil.hasUnion(tmpQuery, false);
		// from 和 where之间有","表示多表查询
		if (!isComplexQuery) {
			int fromIndex = SqlUtil.getSymMarkIndexExcludeKeyWords(tmpQuery, SELECT_REGEX, FROM_REGEX, 0);
			int fromWhereIndex = SqlUtil.getSymMarkIndexExcludeKeyWords(tmpQuery, FROM_REGEX, WHERE_REGEX,
					(fromIndex < 1) ? 0 : (fromIndex - 1));
			String fromLastStr = (fromWhereIndex == -1) ? tmpQuery.substring(fromIndex)
					: tmpQuery.substring(fromIndex, fromWhereIndex);
			if (fromLastStr.indexOf(",") != -1 || fromLastStr.indexOf(" join ") != -1
					|| fromLastStr.indexOf("(") != -1) {
				isComplexQuery = true;
			}

			// 不存在union且非复杂关联查询
			if (!isComplexQuery) {
				// 截取select 到 from之间的字段
				String tmpColumn = tmpQuery.substring(0, fromIndex);
				if (tmpColumn.indexOf(" top ") != -1 || tmpColumn.indexOf(" distinct ") != -1) {
					isComplexQuery = true;
				}
			}
		}
		return isComplexQuery;
	}

	/**
	 * @param sql
	 * @return 判断是否含order by
	 *         或集合运算(union/except/intersect/minus)语句:方言的top/random派生表包裹判定
	 *         依赖此方法——集合语句上追加随机表达式排序(rand()/random()/dbms_random)在DB2/Oracle/PG/SQLServer
	 *         均非法(SQLCODE=-214/ORA-01785/只允许结果列名/Msg 104),必须先包派生表
	 */
	public static boolean hasOrderByOrUnion(String sql) {
		String unDisturbSql = clearDisturbSql(sql);
		// update 2026-11-10 补集合运算判定:原仅union,导致except/intersect/minus的随机查询不包裹派生表,
		// 真库实测DB2(-214/42822)、Oracle(ORA-01785)、PG(invalid UNION/INTERSECT/EXCEPT ORDER
		// BY clause)均报错
		if (StringUtil.matches(unDisturbSql, UNION_PATTERN) || StringUtil.matches(unDisturbSql, SET_OPERATION_PATTERN)
				|| StringUtil.matches(unDisturbSql, ORDER_BY_PATTERN)) {
			return true;
		}
		return false;
	}

	/**
	 * @param maskedFragment 字面量已掩码的sql片段
	 * @return 片段中是否存在无对应'('的孤立')'(存在即说明该片段整体位于某个外层括号之内)
	 */
	private static boolean hasUnmatchedCloseParen(String maskedFragment) {
		int depth = 0;
		for (int i = 0, n = maskedFragment.length(); i < n; i++) {
			char ch = maskedFragment.charAt(i);
			if (ch == '(') {
				depth++;
			} else if (ch == ')') {
				depth--;
				if (depth < 0) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * @param sql
	 * @return 去除掉sql中的所有对称的括号中的内容，排除干扰
	 *         字面量内容不参与判定:先将'...'字面量内部掩为等长空白,规避字面量内的'('、')'干扰括号剔除
	 */
	public static String clearDisturbSql(String sql) {
		return clearDisturbSql(sql, false);
	}

	/**
	 * @param preMasked update 2026-11-10
	 *                  true时入参已经过maskLiterals掩码(getCountBySql在maskedSql上
	 *                  截取的片段),跳过重复的全量掩码拷贝
	 */
	public static String clearDisturbSql(String sql, boolean preMasked) {
		// 字面量内容掩为等长空白,掩码串与原串等长,位置偏移不受影响
		String maskedSql = preMasked ? sql : SqlConfigParseUtils.maskLiterals(sql, false);
		StringBuilder lastSql = new StringBuilder(maskedSql);
		// 找到第一个select 所对称的from位置，排除掉子查询中的内容
		int fromIndex = StringUtil.getSymMarkMatchIndex(SELECT_REGEX, FROM_REGEX, maskedSql.toLowerCase(Locale.ROOT),
				0);
		if (fromIndex != -1) {
			lastSql.delete(0, fromIndex);
		}
		// 删除所有对称的括号中的内容
		int start = lastSql.indexOf("(");
		int symMarkEnd;
		while (start != -1) {
			symMarkEnd = StringUtil.getSymMarkIndex("(", ")", lastSql.toString(), start);
			if (symMarkEnd != -1) {
				lastSql.delete(start, symMarkEnd + 1);
				start = lastSql.indexOf("(");
			} else {
				break;
			}
		}
		return lastSql.toString();
	}

	/**
	 * @param sql
	 * @return 去除掉sql中的所有对称的select 和 from 中的内容，排除干扰
	 */
	private static String clearSymSelectFromSql(String sql) {
		// 先转化为小写
		String realSql = sql.toLowerCase(Locale.ROOT);
		StringBuilder lastSql = new StringBuilder(realSql);
		String SELECT_REGEX = "\\Wselect\\s+";
		String FROM_REGEX = "\\sfrom[\\(|\\s+]";

		// 删除所有对称的括号中的内容
		int start = StringUtil.matchIndex(realSql, SELECT_REGEX);
		int symMarkEnd;
		while (start != -1) {
			symMarkEnd = StringUtil.getSymMarkMatchIndex(SELECT_REGEX, FROM_REGEX, lastSql.toString(), start);
			if (symMarkEnd != -1) {
				lastSql.delete(start + 1, symMarkEnd + 5);
				start = StringUtil.matchIndex(lastSql.toString(), SELECT_REGEX);
			} else {
				break;
			}
		}
		return lastSql.toString();
	}

	/**
	 * @param sqlToyConfig
	 * @param sqlToyContext
	 * @param storeSql
	 * @param inParamValues
	 * @param outParamTypes
	 * @param moreResult
	 * @param conn
	 * @param profile
	 * @param fetchSize
	 * @return
	 * @throws Exception 通用的存储过程调用，inParam需放在outParam前面
	 */
	public static StoreResult executeStore(final SqlToyConfig sqlToyConfig, final SqlToyContext sqlToyContext,
			final String storeSql, final Object[] inParamValues, final Integer[] outParamTypes,
			final boolean moreResult, final Connection conn, DBProfile profile, final int fetchSize,
			final Integer timeout) throws Exception {
		Integer dbType = profile.getDbType();
		CallableStatement callStat = null;
		ResultSet rs = null;
		return (StoreResult) SqlUtil.callableStatementProcess(null, callStat, rs, new CallableStatementResultHandler() {
			@Override
			public void execute(Object obj, CallableStatement callStat, ResultSet rs) throws Exception {
				try {
					callStat = conn.prepareCall(storeSql);
					if (fetchSize > 0) {
						callStat.setFetchSize(fetchSize);
					}
					Integer realTimeout = sqlToyConfig.getQueryTimeout();
					if (timeout != null && timeout > 0) {
						realTimeout = timeout;
					}
					if (realTimeout != null && realTimeout > 0) {
						callStat.setQueryTimeout(realTimeout);
					} else if (SqlToyConstants.defaultStatementTimeout != null
							&& SqlToyConstants.defaultStatementTimeout > 0) {
						callStat.setQueryTimeout(SqlToyConstants.defaultStatementTimeout);
					}
					boolean isFirstResult = StringUtil.matches(storeSql, STORE_PATTERN);
					int addIndex = isFirstResult ? 1 : 0;
					SqlUtil.setParamsValue(sqlToyContext.getTypeHandler(), conn, profile, callStat, inParamValues, null,
							addIndex);
					int inCount = (inParamValues == null) ? 0 : inParamValues.length;
					int outCount = (outParamTypes == null) ? 0 : outParamTypes.length;
					// 注册输出参数
					if (outCount != 0) {
						if (isFirstResult) {
							callStat.registerOutParameter(1, outParamTypes[0]);
						}
						for (int i = addIndex; i < outCount; i++) {
							callStat.registerOutParameter(i + inCount + 1, outParamTypes[i]);
						}
					}
					StoreResult storeResult = new StoreResult();
					// 存在多个返回集合
					if (moreResult) {
						boolean hasResult = callStat.execute();
						List<String[]> labelsList = new ArrayList<String[]>();
						List<String[]> labelTypesList = new ArrayList<String[]>();
						List<List> dataSets = new ArrayList<List>();
						int meter = 0;
						SqlToyConfig notFirstConfig = new SqlToyConfig(sqlToyConfig.getId(), sqlToyConfig.getSql());
						while (hasResult) {
							rs = callStat.getResultSet();
							if (rs != null) {
								QueryResult tempResult = ResultUtils.processResultSet(dbType, sqlToyContext,
										(meter == 0) ? sqlToyConfig : notFirstConfig, conn, rs, null, null, null, 0);
								labelsList.add(tempResult.getLabelNames());
								labelTypesList.add(tempResult.getLabelTypes());
								dataSets.add(tempResult.getRows());
								meter++;
							}
							hasResult = callStat.getMoreResults();
						}
						storeResult.setLabelsList(labelsList);
						storeResult.setLabelTypesList(labelTypesList);
						List[] moreResults = new List[dataSets.size()];
						dataSets.toArray(moreResults);
						storeResult.setMoreResults(moreResults);
						// 默认第一个集合作为后续sql 配置处理的对象(如缓存翻译、格式化等)
						if (dataSets.size() > 0) {
							storeResult.setLabelNames(labelsList.get(0));
							storeResult.setLabelTypes(labelTypesList.get(0));
							storeResult.setRows(dataSets.get(0));
						}
					} else {
						boolean hasResult = callStat.execute();
						if (hasResult) {
							rs = callStat.getResultSet();
							if (rs != null) {
								QueryResult tempResult = ResultUtils.processResultSet(dbType, sqlToyContext,
										sqlToyConfig, conn, rs, null, null, null, 0);
								storeResult.setLabelNames(tempResult.getLabelNames());
								storeResult.setLabelTypes(tempResult.getLabelTypes());
								storeResult.setRows(tempResult.getRows());
							}
						}
					}

					// 有返回参数如:(?=call (? in,? out) )
					if (outCount != 0) {
						Object[] outParams = new Object[outCount];
						if (isFirstResult) {
							outParams[0] = callStat.getObject(1);
						}
						for (int i = addIndex; i < outCount; i++) {
							outParams[i] = callStat.getObject(i + inCount + 1);
						}
						storeResult.setOutResult(outParams);
					}
					storeResult.setUpdateCount(Long.valueOf(callStat.getUpdateCount()));
					this.setResult(storeResult);
				} catch (Exception e) {
					throw e;
				} finally {
					SqlUtil.closeQuietly(rs, callStat);
				}
			}
		});
	}

	/**
	 * @param entityMeta
	 * @param preHandler
	 * @param unifyFieldsHandler
	 * @return 构造新增记录参数反射赋值处理器
	 */
	public static ReflectPropsHandler getAddReflectHandler(EntityMeta entityMeta, final ReflectPropsHandler preHandler,
			IUnifyFieldsHandler unifyFieldsHandler) {
		// 数据版本，新增记录时初始化
		final DataVersionConfig versionConfig = (entityMeta == null) ? null : entityMeta.getDataVersion();
		if (unifyFieldsHandler == null && versionConfig == null) {
			return preHandler;
		}
		final Map<String, Object> keyValues = (unifyFieldsHandler == null) ? null
				: unifyFieldsHandler.createUnifyFields();
		if ((keyValues == null || keyValues.isEmpty()) && versionConfig == null) {
			return preHandler;
		}
		Integer dataVersion = 1;
		// 数据版本号以日期开头
		if (versionConfig != null && versionConfig.isStartDate()) {
			dataVersion = Integer.valueOf(DateUtil.formatDate(DateUtil.getNowTime(), DateUtil.FORMAT.DATE_8CHAR) + 1);
		}
		// 强制修改字段赋值
		IgnoreCaseSet tmpSet = (unifyFieldsHandler == null) ? null : unifyFieldsHandler.forceUpdateFields();
		final IgnoreCaseSet forceUpdateFields = (!SqlToyThreadDataHolder.useUnifyFields() || tmpSet == null)
				? new IgnoreCaseSet()
				: tmpSet;
		final Integer realVersion = dataVersion;
		ReflectPropsHandler handler = new ReflectPropsHandler() {
			@Override
			public void process() {
				if (preHandler != null) {
					preHandler.setPropertyIndexMap(this.getPropertyIndexMap());
					preHandler.setRowIndex(this.getRowIndex());
					preHandler.setRowData(this.getRowData());
					preHandler.process();
				}
				if (keyValues != null) {
					for (Map.Entry<String, Object> entry : keyValues.entrySet()) {
						if (StringUtil.isBlank(this.getValue(entry.getKey()))
								|| forceUpdateFields.contains(entry.getKey())) {
							this.setValue(entry.getKey(), entry.getValue());
						}
					}
				}
				if (versionConfig != null) {
					this.setValue(versionConfig.getField(), realVersion);
				}
			}
		};
		return handler;
	}

	/**
	 * @param preHandler
	 * @param forceUpdateProps
	 * @param unifyFieldsHandler
	 * @return 构造修改记录参数反射赋值处理器
	 */
	public static ReflectPropsHandler getUpdateReflectHandler(final ReflectPropsHandler preHandler,
			String[] forceUpdateProps, IUnifyFieldsHandler unifyFieldsHandler) {
		if (unifyFieldsHandler == null || !SqlToyThreadDataHolder.useUnifyFields()) {
			return preHandler;
		}
		final Map<String, Object> keyValues = unifyFieldsHandler.updateUnifyFields();
		if (keyValues == null || keyValues.isEmpty()) {
			return preHandler;
		}
		// update操作强制更新字段优先
		final Set<String> forceSet = new HashSet<String>();
		if (forceUpdateProps != null && forceUpdateProps.length > 0) {
			for (String field : forceUpdateProps) {
				forceSet.add(field.toLowerCase(Locale.ROOT).replace("_", ""));
			}
		}
		// 强制修改字段赋值
		IgnoreCaseSet tmpSet = unifyFieldsHandler.forceUpdateFields();
		final IgnoreCaseSet forceUpdateFields = (tmpSet == null) ? new IgnoreCaseSet() : tmpSet;
		ReflectPropsHandler handler = new ReflectPropsHandler() {
			@Override
			public void process() {
				if (preHandler != null) {
					preHandler.setPropertyIndexMap(this.getPropertyIndexMap());
					preHandler.setRowIndex(this.getRowIndex());
					preHandler.setRowData(this.getRowData());
					preHandler.process();
				}
				// 修改操作
				for (Map.Entry<String, Object> entry : keyValues.entrySet()) {
					// 统一修改字段不在强制更新字段范围内
					if (!forceSet.contains(entry.getKey().toLowerCase(Locale.ROOT))) {
						if (StringUtil.isBlank(this.getValue(entry.getKey()))
								|| forceUpdateFields.contains(entry.getKey())) {
							this.setValue(entry.getKey(), entry.getValue());
						}
					}
				}
			}
		};
		return handler;
	}

	/**
	 * @param preHandler
	 * @param fieldsSecureProvider
	 * @param desensitizeProvider
	 * @param secureFields
	 * @return 对字段值进行加密
	 */
	public static ReflectPropsHandler getSecureReflectHandler(final ReflectPropsHandler preHandler,
			final FieldsSecureProvider fieldsSecureProvider, final DesensitizeProvider desensitizeProvider,
			List<FieldSecureConfig> secureFields) {
		if (fieldsSecureProvider == null || secureFields == null || secureFields.isEmpty()) {
			return preHandler;
		}
		ReflectPropsHandler handler = new ReflectPropsHandler() {
			@Override
			public void process() {
				if (preHandler != null) {
					preHandler.setPropertyIndexMap(this.getPropertyIndexMap());
					preHandler.setRowIndex(this.getRowIndex());
					preHandler.setRowData(this.getRowData());
					preHandler.process();
				}
				Object value;
				String contents;
				String field;
				String sourceField;
				// 提取加密的字段，加密跟脱敏不能同时存在
				Set<String> secureColumns = new HashSet<>();
				for (FieldSecureConfig config : secureFields) {
					if (SecureType.ENCRYPT.equals(config.getSecureType())) {
						secureColumns.add(config.getField());
					}
				}
				// 加密操作
				for (FieldSecureConfig config : secureFields) {
					field = config.getField();
					sourceField = config.getSourceField();
					// 安全脱敏便于检索的字段，优先依据其来源加密字段
					if (StringUtil.isNotBlank(sourceField)) {
						value = this.getValue(sourceField);
					} else {
						value = this.getValue(field);
					}
					if (value != null) {
						contents = value.toString();
						// update 2026-9-14
						// 判据与读取侧DecryptHandler统一为StringUtil.isBlank(等价trim判空):空白(含纯空格)不加密、保持原值落库;
						// 原形态仅按空串判断只挡空串,导致纯空格被加密而读取侧又不解密,两侧对"空白"的处理漂移
						if (!StringUtil.isBlank(contents)) {
							// 加密
							if (SecureType.ENCRYPT.equals(config.getSecureType())) {
								this.setValue(field, fieldsSecureProvider.encrypt(contents));
							} // 脱敏
							else {
								if (!secureColumns.contains(field)) {
									this.setValue(field, desensitizeProvider.desensitize(contents, config.getMask()));
								}
							}
						}
					}
				}
			}
		};
		return handler;
	}

	/**
	 * @param idFields
	 * @param prepHandler
	 * @param forceUpdateProps
	 * @param unifyFieldsHandler
	 * @return 构造创建和修改记录时的反射
	 */
	public static ReflectPropsHandler getSaveOrUpdateReflectHandler(final String[] idFields,
			final ReflectPropsHandler prepHandler, String[] forceUpdateProps, IUnifyFieldsHandler unifyFieldsHandler) {
		if (unifyFieldsHandler == null) {
			return prepHandler;
		}
		final Map<String, Object> addKeyValues = unifyFieldsHandler.createUnifyFields();
		final Map<String, Object> updateKeyValues = SqlToyThreadDataHolder.useUnifyFields()
				? unifyFieldsHandler.updateUnifyFields()
				: null;
		if ((addKeyValues == null || addKeyValues.isEmpty())
				&& (updateKeyValues == null || updateKeyValues.isEmpty())) {
			return prepHandler;
		}
		// update操作强制更新字段优先
		final Set<String> forceSet = new HashSet<String>();
		if (forceUpdateProps != null && forceUpdateProps.length > 0) {
			for (String field : forceUpdateProps) {
				forceSet.add(field.toLowerCase(Locale.ROOT).replace("_", ""));
			}
		}
		// 强制修改字段赋值
		IgnoreCaseSet tmpSet = unifyFieldsHandler.forceUpdateFields();
		final IgnoreCaseSet forceUpdateFields = (tmpSet == null) ? new IgnoreCaseSet() : tmpSet;
		final int idLength = (idFields == null) ? 0 : idFields.length;
		// 构造一个新的包含update和save 的字段处理
		ReflectPropsHandler handler = new ReflectPropsHandler() {
			@Override
			public void process() {
				if (prepHandler != null) {
					prepHandler.setPropertyIndexMap(this.getPropertyIndexMap());
					prepHandler.setRowIndex(this.getRowIndex());
					prepHandler.setRowData(this.getRowData());
					prepHandler.process();
				}
				// 主键为空表示save操作
				if (idLength > 0 && this.getValue(idFields[0]) == null && addKeyValues != null) {
					for (Map.Entry<String, Object> entry : addKeyValues.entrySet()) {
						if (StringUtil.isBlank(this.getValue(entry.getKey()))) {
							this.setValue(entry.getKey(), entry.getValue());
						}
					}
				}
				// 修改属性值
				if (updateKeyValues != null) {
					for (Map.Entry<String, Object> entry : updateKeyValues.entrySet()) {
						// 统一修改字段不在强制更新字段范围内
						if (!forceSet.contains(entry.getKey().toLowerCase(Locale.ROOT))) {
							if (StringUtil.isBlank(this.getValue(entry.getKey()))
									|| forceUpdateFields.contains(entry.getKey())) {
								this.setValue(entry.getKey(), entry.getValue());
							}
						}
					}
				}
			}
		};
		return handler;
	}

	/**
	 * 提取sql中参数的个数,字面量内容不参与计数 (规避'50?'等字面量中的?/:xxx被误计入,导致分页参数错位或数量不匹配)
	 * 
	 * @param queryStr
	 * @param backslashEscape true时\'不终结字面量(mysql系);false时仅''成对转义(标准SQL)
	 * @return
	 */
	public static int getParamsCount(String queryStr, boolean backslashEscape) {
		if (StringUtil.isBlank(queryStr)) {
			return 0;
		}
		String sql = SqlConfigParseUtils.clearDblQuestMark(queryStr);
		// 字面量内容掩码(与原串等长),规避字面量内的参数形态干扰计数
		String maskedSql = SqlConfigParseUtils.maskLiterals(sql, backslashEscape);
		// 判断sql中参数模式，?或:named 模式，两种模式不可以混合使用
		// 用掩码后的sql判断:字面量内的?不能把named模式误判为positional模式
		if (maskedSql.indexOf(SqlConfigParseUtils.ARG_NAME) == -1) {
			return StringUtil.matchCnt(maskedSql, SqlToyConstants.SQL_NAMED_PATTERN, 1);
		}
		return StringUtil.matchCnt(maskedSql, SqlConfigParseUtils.ARG_REGEX);
	}

	/**
	 * 仅统计字面量外的 ? 个数(存储过程等只接受位置参数、不存在 :named 模式的场景)
	 * 
	 * @param queryStr
	 * @param backslashEscape true时\'不终结字面量(mysql系);false时仅''成对转义(标准SQL)
	 * @return
	 */
	public static int getQuestionMarkCount(String queryStr, boolean backslashEscape) {
		if (StringUtil.isBlank(queryStr)) {
			return 0;
		}
		String sql = SqlConfigParseUtils.clearDblQuestMark(queryStr);
		String maskedSql = SqlConfigParseUtils.maskLiterals(sql, backslashEscape);
		return StringUtil.matchCnt(maskedSql, SqlConfigParseUtils.ARG_REGEX);
	}

	/**
	 * @param sqlToyContext
	 * @param entity
	 * @return 判断主键值是否为空，用于saveOrUpdate判断是否save
	 */
	public static boolean isEmptyPK(SqlToyContext sqlToyContext, Serializable entity) {
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(entity.getClass());
		if (entityMeta.getIdArray() != null && entityMeta.getIdArray().length > 0) {
			Object[] idValues = BeanUtil.reflectBeanToAry(entity, entityMeta.getIdArray());
			for (Object obj : idValues) {
				if (null == obj) {
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * @param sql
	 * @param reflectPropsHandler
	 * @param unifyFieldsHandler
	 * @return 针对批量sql执行，判断是新增还是修改，并统一填充公共字段信息
	 */
	public static ReflectPropsHandler wrapReflectWithUnifyFields(String sql, ReflectPropsHandler reflectPropsHandler,
			IUnifyFieldsHandler unifyFieldsHandler) {
		if ((reflectPropsHandler == null && unifyFieldsHandler == null) || StringUtil.isBlank(sql)) {
			return null;
		}
		ReflectPropsHandler result = null;
		// insert 语句
		if (StringUtil.matches(sql.trim(), "(?i)^insert\\s+into\\W")) {
			result = getAddReflectHandler(null, reflectPropsHandler, unifyFieldsHandler);
		} // update
		else if (StringUtil.matches(sql.trim(), "(?i)^update\\s+")
				|| StringUtil.matches(sql.trim(), "(?i)^merge\\s+into\\W")
				|| StringUtil.matches(sql.trim(), "(?i)^replace\\s+into\\W")) {
			result = getUpdateReflectHandler(reflectPropsHandler, null, unifyFieldsHandler);
		}
		return result;
	}

	/**
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param operateType
	 * @param sqlToyResult
	 * @param entityClass
	 * @param profile
	 * @return 执行自定义sql拦截器, 对sql进行二次加工，比如加入租户过滤等
	 */
	public static SqlToyResult doInterceptors(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig,
			OperateType operateType, SqlToyResult sqlToyResult, Class entityClass, DBProfile profile) {
		Integer dbType = profile.getDbType();
		if (!sqlToyContext.hasSqlInterceptors()) {
			return sqlToyResult;
		}
		SqlToyResult result = sqlToyResult;
		for (SqlInterceptor interceptor : sqlToyContext.getSqlInterceptors()) {
			result = interceptor.decorate(sqlToyContext, sqlToyConfig, operateType, result, entityClass, dbType);
		}
		return result;
	}

	/**
	 * 统一根据主键是否赋值，来调整save行为的主键策略
	 * 
	 * @param entityMeta
	 * @param entity
	 * @param profile
	 * @return
	 */
	public static PKStrategy getSavePKStrategy(EntityMeta entityMeta, Serializable entity, DBProfile profile) {
		PKStrategy pkStrategy = entityMeta.getIdStrategy();
		// 主键值已经存在，则主键策略改为assign，避免跳号
		if (pkStrategy != null && PKStrategy.SEQUENCE.equals(pkStrategy)) {
			Object id = BeanUtil.getProperty(entity, entityMeta.getIdArray()[0]);
			if (StringUtil.isNotBlank(id)) {
				pkStrategy = PKStrategy.ASSIGN;
			}
		}
		return pkStrategy;
	}

	/**
	 * update 2026-12-19 沿父类链查找实体(或其父类)上声明的字段
	 *
	 * @param clazz
	 * @param fieldName
	 * @return 找不到返回 null
	 */
	public static Field getDeclaredField(Class clazz, String fieldName) {
		for (Class current = clazz; current != null; current = current.getSuperclass()) {
			try {
				return current.getDeclaredField(fieldName);
			} catch (NoSuchFieldException e) {
				// 继续向父类查找
			}
		}
		return null;
	}

	/**
	 * update 2026-12-19 按字段类型给出"当前时间"(时序库主键时间列为空时自动填充用)。
	 * <p>
	 * update 2026-12-19 填充值取系统时钟最高精度(通常微秒):毫秒库自动截断,微秒库(TDengine PRECISION
	 * 'US')可保留亚毫秒;Date 类型受类型上限约束为毫秒。经 TDengine 3.3.6 实测:微秒库上 setTimestamp
	 * 绑定路径微秒保留;IoTDB 微秒库因驱动毫秒/微秒单位错配不可用,与填充精度无关
	 * </p>
	 *
	 * @param fieldType 主键字段的 Java 类型
	 * @return Timestamp/Date/LocalDateTime 各自类型的当前时间;其它类型返回 null(表示不支持自动填充)
	 */
	public static Object currentTimeForFieldType(Class fieldType) {
		if (fieldType == java.sql.Timestamp.class) {
			return java.sql.Timestamp.from(java.time.Instant.now());
		}
		if (fieldType == java.util.Date.class) {
			return new java.util.Date(System.currentTimeMillis());
		}
		if (fieldType == java.time.LocalDateTime.class) {
			return java.time.LocalDateTime.now(SqlToyConstants.getZoneId());
		}
		return null;
	}
}
