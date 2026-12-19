package org.sagacity.sqltoy.dialect.utils;

import java.io.Serializable;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.sagacity.sqltoy.SqlExecuteStat;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.SqlToyThreadDataHolder;
import org.sagacity.sqltoy.callback.DecryptHandler;
import org.sagacity.sqltoy.callback.PreparedStatementResultHandler;
import org.sagacity.sqltoy.callback.ReflectPropsHandler;
import org.sagacity.sqltoy.callback.ThreeBiConsumer;
import org.sagacity.sqltoy.callback.UpdateRowCallback;
import org.sagacity.sqltoy.callback.UpdateRowHandler;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.DataVersionConfig;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.FieldMeta;
import org.sagacity.sqltoy.config.model.GeneratedType;
import org.sagacity.sqltoy.config.model.OperateType;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.config.model.SqlWithAnalysis;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.model.ColumnMeta;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.JdbcTypes;
import org.sagacity.sqltoy.model.LockMode;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.model.ResultColumnMeta;
import org.sagacity.sqltoy.model.TableMeta;
import org.sagacity.sqltoy.plugins.IUnifyFieldsHandler;
import org.sagacity.sqltoy.plugins.TypeHandler;
import org.sagacity.sqltoy.translate.DynamicCacheFetch;
import org.sagacity.sqltoy.translate.model.DynamicCacheHolder;
import org.sagacity.sqltoy.utils.BeanUtil;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.DateUtil;
import org.sagacity.sqltoy.utils.NumberUtil;
import org.sagacity.sqltoy.utils.ReservedWordsUtil;
import org.sagacity.sqltoy.utils.ResultUtils;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.SqlUtilsExt;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 提供默认方言的通用处理工具
 * @author zhongxuchen
 * @version v1.0,Date:2021-05-20
 * @modify Date:2024-08-08 修复updateSaveFetch中uniqueProps对应属性值为null时构建的sql where
 *         id=null改为id is null
 */
public class DefaultDialectUtils {
	private final static Logger logger = LoggerFactory.getLogger(DefaultDialectUtils.class);

	/**
	 * 取随机记录
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param queryExecutor
	 * @param decryptHandler
	 * @param totalCount
	 * @param randomCount
	 * @param conn
	 * @param profile
	 * @param dialect
	 * @param fetchSize
	 * @param maxRows
	 * @return
	 * @throws Exception
	 */
	public static QueryResult getRandomResult(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig,
			QueryExecutor queryExecutor, final DecryptHandler decryptHandler, Long totalCount, Long randomCount,
			Connection conn, DBProfile profile, final int fetchSize, final int maxRows) throws Exception {
		String dialect = profile.getDialect();
		// select * from table order by rand() limit :randomCount 性能比较差,通过产生rand()
		// row_number 再排序方式性能稍好 同时也可以保证通用性
		StringBuilder sql = DialectUtils.openFastWrap(sqlToyConfig, dialect);
		String innerSql = sqlToyConfig.isHasFast() ? sqlToyConfig.getFastSql(dialect) : sqlToyConfig.getSql(dialect);
		// 存在with语句,将with部分剥离置前,避免replaceFirst将随机列误插入with定义内部
		if (sqlToyConfig.isHasWith()) {
			SqlWithAnalysis sqlWith = new SqlWithAnalysis(innerSql, profile.getDbType());
			sql.append(sqlWith.getWithSql());
			innerSql = sqlWith.getRejectWithSql();
		}
		// 给原始sql标记上特殊的开始和结尾，便于sql拦截器快速定位到原始sql并进行条件补充
		innerSql = SqlUtilsExt.markOriginalSql(innerSql);
		// update 2026-9-10 移除sag_row_number随机列,改派生表+order by
		// rand():原形态将随机列混入结果集(注入形态居首/
		// 包裹形态亦含),单值映射(findRandom的resultType=String/Long等按第1列取值)读到随机数而非业务列,
		// 多列行更触发ArrayList cannot be cast(mysql系实测);order by rand() limit
		// n为mysql/clickhouse/
		// impala系取随机行的标准形态,结果集与原始sql列完全一致,VO/Map映射也不再混入sag_row_number键;
		// 派生表包裹天然中和内层order by/union(原hasOrderByOrUnion双分支统一为单一包裹形态)
		sql.append("select " + SqlToyConstants.INTERMEDIATE_TABLE1 + ".* from (");
		sql.append(innerSql);
		sql.append(" )  as " + SqlToyConstants.INTERMEDIATE_TABLE1);
		sql.append(" order by rand() limit ");
		sql.append(randomCount);
		DialectUtils.closeFastWrap(sqlToyConfig, dialect, sql);
		return DialectUtils.executeWrappedQuery(sqlToyContext, sqlToyConfig, queryExecutor, decryptHandler, conn,
				profile, sql.toString(), null, null,
				(queryExecutor.getInnerModel().entityClass == null) ? OperateType.random : OperateType.singleTable,
				fetchSize, maxRows);
	}

	/**
	 * 分页查询
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param queryExecutor
	 * @param pageNo
	 * @param pageSize
	 * @param conn
	 * @param profile
	 * @param dialect
	 * @param fetchSize
	 * @param maxRows
	 * @return
	 * @throws Exception
	 */
	public static QueryResult findPageBySql(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig,
			QueryExecutor queryExecutor, final DecryptHandler decryptHandler, Long pageNo, Integer pageSize,
			Connection conn, DBProfile profile, final int fetchSize, final int maxRows) throws Exception {
		Integer dbType = profile.getDbType();
		String dialect = profile.getDialect();
		boolean isNamed = sqlToyConfig.isNamedParam();
		String innerSql = DialectUtils.markInnerSql(sqlToyConfig, dialect);
		boolean useDefault = true;
		// 未匹配数据库类型
		if (dbType == DBType.UNDEFINE && !sqlToyContext.isDefaultPageOffset()) {
			useDefault = false;
		}
		StringBuilder sql = DialectUtils.openFastWrap(sqlToyConfig, dialect);
		// update 2026-11-10 集合语句先包派生表再limit/offset:CH的limit/offset在集合运算尾部绑定右侧SELECT
		// (分页页行数与偏移整体失效);Impala同族行为——官方UNION文档明确"要让ORDER BY/LIMIT作用于整个结果集,
		// 须把UNION整条包成子查询再在外层排序/限制",即裸挂LIMIT只作用于最后一个SELECT。
		// update 2026-11-12 Impala的WITH不支持出现在子查询块内(必须位于最外层语句开头),包裹前先剥离置前,
		// 与SqlServer分支口径一致;CH对子查询内CTE与外层WITH均合法(26.8真库实测),统一上提无副作用
		// 其余库(DB2/Hana/PG/MySQL/SQLite等标准语义)保持原形态,避免多包一层派生表改变执行计划;
		// 别名复用SqlToyConstants.INTERMEDIATE_TABLE与其他包裹路径统一
		if ((dbType == DBType.CLICKHOUSE || dbType == DBType.IMPALA) && SqlUtil.hasSetOperation(innerSql, true)) {
			if (sqlToyConfig.isHasWith()) {
				SqlWithAnalysis sqlWith = new SqlWithAnalysis(innerSql, dbType);
				String withSql = sqlWith.getWithSql();
				// 防御:hasWith标记与传入innerSql不一致时getWithSql可能为空,不能append(null)产出"null"文本
				if (StringUtil.isNotBlank(withSql)) {
					sql.append(withSql);
				}
				innerSql = sqlWith.getRejectWithSql();
			}
			sql.append("select * from (").append(innerSql).append(") ").append(SqlToyConstants.INTERMEDIATE_TABLE);
		} else {
			sql.append(innerSql);
		}
		// update 2026-12-15 IoTDB 表模型分页语法为 OFFSET n LIMIT m(OFFSET 在前);
		// 命名参数按名称绑定可交换书写顺序,位置参数须按 SQL 出现顺序传入 offset/limit
		boolean offsetFirst = (dbType == DBType.IOTDB);
		if (offsetFirst) {
			sql.append(" offset ");
			sql.append(isNamed ? ":" + SqlToyConstants.PAGE_LAST_PARAM_NAME : "?");
			sql.append(" limit ");
			sql.append(isNamed ? ":" + SqlToyConstants.PAGE_FIRST_PARAM_NAME : "?");
		} else {
			sql.append(" limit ");
			sql.append(isNamed ? ":" + SqlToyConstants.PAGE_FIRST_PARAM_NAME : "?");
			sql.append(useDefault ? " offset " : " , ");
			sql.append(isNamed ? ":" + SqlToyConstants.PAGE_LAST_PARAM_NAME : "?");
		}
		DialectUtils.closeFastWrap(sqlToyConfig, dialect, sql);
		// 将Long类型尽量转Integer，避免部分数据库setLong不支持(hive)
		Long startIndex = (pageNo - 1) * pageSize;
		Object start = startIndex.intValue();
		if (startIndex > Integer.MAX_VALUE) {
			start = startIndex;
		}
		// limit ? offset ?模式:useDefault时limit参数为pageSize,兼容低版本的limit start,size模式相反
		Object firstParam = useDefault ? pageSize : start;
		Object lastParam = useDefault ? start : pageSize;
		if (offsetFirst) {
			if (isNamed) {
				// 命名参数按名称绑定: PAGE_LAST=offset, PAGE_FIRST=limit
				firstParam = pageSize;
				lastParam = start;
			} else {
				// 位置参数按 SQL 出现顺序: offset 在前
				firstParam = start;
				lastParam = pageSize;
			}
		}
		return DialectUtils.executeWrappedQuery(sqlToyContext, sqlToyConfig, queryExecutor, decryptHandler, conn,
				profile, sql.toString(), firstParam, lastParam,
				(queryExecutor.getInnerModel().entityClass == null) ? OperateType.page : OperateType.singleTable,
				fetchSize, maxRows);
	}

	/**
	 * 实现top记录查询
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param queryExecutor
	 * @param topSize
	 * @param conn
	 * @param profile
	 * @param dialect
	 * @param fetchSize
	 * @param maxRows
	 * @return
	 * @throws Exception
	 */
	public static QueryResult findTopBySql(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig,
			QueryExecutor queryExecutor, final DecryptHandler decryptHandler, Integer topSize, Connection conn,
			DBProfile profile, final int fetchSize, final int maxRows) throws Exception {
		Integer dbType = profile.getDbType();
		String dialect = profile.getDialect();
		String innerSql = DialectUtils.markInnerSql(sqlToyConfig, dialect);
		StringBuilder sql = DialectUtils.openFastWrap(sqlToyConfig, dialect);
		// update 2026-11-10 集合语句先包派生表再limit:CH的limit在集合运算尾部绑定右侧SELECT
		// (A except B limit N的N修饰B,整体不截断,真库实测top2返回全量);Impala同族行为(官方UNION文档:
		// 要让ORDER BY/LIMIT作用于整体须把UNION包成子查询)。
		// update 2026-11-12 WITH先剥离置前再包裹:Impala不支持子查询块内CTE(同findPageBySql,SqlServer同口径)
		// 其余库保持原形态(标准语义,无需多包一层)。
		// 别名复用SqlToyConstants.INTERMEDIATE_TABLE
		if ((dbType == DBType.CLICKHOUSE || dbType == DBType.IMPALA) && SqlUtil.hasSetOperation(innerSql, true)) {
			if (sqlToyConfig.isHasWith()) {
				SqlWithAnalysis sqlWith = new SqlWithAnalysis(innerSql, dbType);
				String withSql = sqlWith.getWithSql();
				// 防御:hasWith标记与传入innerSql不一致时getWithSql可能为空,不能append(null)产出"null"文本
				if (StringUtil.isNotBlank(withSql)) {
					sql.append(withSql);
				}
				innerSql = sqlWith.getRejectWithSql();
			}
			sql.append("select * from (").append(innerSql).append(") ").append(SqlToyConstants.INTERMEDIATE_TABLE);
		} else {
			sql.append(innerSql);
		}
		sql.append(" limit ");
		sql.append(topSize);
		DialectUtils.closeFastWrap(sqlToyConfig, dialect, sql);
		return DialectUtils.executeWrappedQuery(sqlToyContext, sqlToyConfig, queryExecutor, decryptHandler, conn,
				profile, sql.toString(), null, null,
				(queryExecutor.getInnerModel().entityClass == null) ? OperateType.top : OperateType.singleTable,
				fetchSize, maxRows);
	}

	/**
	 * 批量删除对象
	 * 
	 * @param sqlToyContext
	 * @param entities
	 * @param batchSize
	 * @param conn
	 * @param profile
	 * @param autoCommit
	 * @param tableName
	 * @return
	 * @throws Exception
	 */
	public static Long deleteAll(SqlToyContext sqlToyContext, List<?> entities, final int batchSize, Connection conn,
			DBProfile profile, final Boolean autoCommit, final String tableName) throws Exception {
		Integer dbType = profile.getDbType();
		if (null == entities || entities.isEmpty()) {
			return 0L;
		}
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(entities.get(0).getClass());
		String realTable = entityMeta.getSchemaTable(tableName, dbType);
		if (null == entityMeta.getIdArray() || entityMeta.getIdArray().length == 0) {
			throw new IllegalArgumentException("delete/deleteAll operation, table [" + realTable
					+ "] has no primary key, please check the table design!");
		}
		int idSize = entityMeta.getIdArray().length;
		// 构造delete 语句
		StringBuilder deleteSql = new StringBuilder();
		// clickhouse 删除语法特殊
		if (dbType == DBType.CLICKHOUSE) {
			deleteSql.append("alter table ");
			deleteSql.append(realTable);
			deleteSql.append(" delete where ");
		} else {
			deleteSql.append("delete from ");
			deleteSql.append(realTable);
			deleteSql.append(" where ");
		}
		String field;
		SqlToyResult sqlToyResult = null;
		String colName;
		// 单主键
		if (idSize == 1) {
			Object[] idValues = BeanUtil.sliceToArray(entities, entityMeta.getIdArray()[0]);
			if (idValues == null || idValues.length == 0) {
				throw new IllegalArgumentException(
						tableName + " deleteAll method must assign value for pk field:" + entityMeta.getIdArray()[0]);
			}
			field = entityMeta.getIdArray()[0];
			colName = ReservedWordsUtil.convertWord(entityMeta.getColumnName(field), dbType);
			deleteSql.append(colName);
			deleteSql.append(" in (?) ");
			sqlToyResult = SqlConfigParseUtils.processSql(deleteSql.toString(), null, new Object[] { idValues },
					profile.getDialect());
		} else {
			List<Object[]> idValues = BeanUtil.reflectBeansToInnerAry(entities, entityMeta.getIdArray(), null, null);
			int dataSize = idValues.size();
			Object[] rowData;
			Object cellValue;
			// 将条件构造成一个数组
			Object[] realValues = new Object[idValues.size() * idSize];
			int index = 0;
			for (int i = 0; i < dataSize; i++) {
				rowData = idValues.get(i);
				for (int j = 0; j < idSize; j++) {
					cellValue = rowData[j];
					// 验证主键值是否合法
					if (StringUtil.isBlank(cellValue)) {
						throw new IllegalArgumentException(tableName + " deleteAll method must assign value for pk,row:"
								+ i + " pk field:" + entityMeta.getIdArray()[j]);
					}
					realValues[index] = cellValue;
					index++;
				}
			}
			// 复合主键构造 (field1=? and field2=?)
			String condition = " (";
			for (int i = 0, n = idSize; i < n; i++) {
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
					deleteSql.append(" or ");
				}
				deleteSql.append(condition);
			}
			sqlToyResult = SqlConfigParseUtils.processSql(deleteSql.toString(), null, realValues, profile.getDialect());
		}
		// update 2022-9-10 增加sql执行拦截器
		SqlToyConfig sqlToyConfig = new SqlToyConfig(DataSourceUtils.getDialect(dbType));
		sqlToyConfig.setSqlType(SqlType.delete);
		sqlToyConfig.setSql(sqlToyResult.getSql());
		sqlToyResult = DialectUtils.doInterceptors(sqlToyContext, sqlToyConfig, OperateType.execute, sqlToyResult,
				entities.get(0).getClass(), profile);
		return SqlUtil.executeSql(sqlToyContext.getTypeHandler(), sqlToyResult.getSql(), sqlToyResult.getParamsValue(),
				null, conn, profile, autoCommit, false);
	}

	public static Serializable updateSaveFetch(final SqlToyContext sqlToyContext, final Serializable entity,
			final UpdateRowHandler updateRowHandler, String[] uniqueProps, final Connection conn, DBProfile profile,
			String tableName, int lockWaitTimeout) throws Exception {
		return updateSaveFetch(sqlToyContext, entity, updateRowHandler, null, uniqueProps, conn, profile, tableName,
				lockWaitTimeout, true);
	}

	public static Serializable updateSaveFetch(final SqlToyContext sqlToyContext, final Serializable entity,
			final UpdateRowCallback updateRowCallback, String[] uniqueProps, final Connection conn, DBProfile profile,
			String tableName, int lockWaitTimeout) throws Exception {
		return updateSaveFetch(sqlToyContext, entity, null, updateRowCallback, uniqueProps, conn, profile, tableName,
				lockWaitTimeout, true);
	}

	/**
	 * 实现：1、锁查询；2、记录存在则修改；3、记录不存在且允许插入时执行insert；4、返回修改或插入的记录信息，
	 * 尽量不要使用identity、sequence主键
	 * 
	 * @param sqlToyContext
	 * @param entity
	 * @param updateRowHandler
	 * @param uniqueProps
	 * @param conn
	 * @param profile
	 * @param dialect
	 * @param tableName
	 * @param insertIfAbsent   记录不存在时是否执行insert(false即updateFetch语义)
	 * @return
	 * @throws Exception
	 */
	public static Serializable updateSaveFetch(final SqlToyContext sqlToyContext, final Serializable entity,
			final UpdateRowHandler updateRowHandler, final UpdateRowCallback updateRowCallback, String[] uniqueProps,
			final Connection conn, DBProfile profile, String tableName, int lockWaitTimeout, boolean insertIfAbsent)
			throws Exception {
		Integer dbType = profile.getDbType();
		final String operateName = insertIfAbsent ? "updateSaveFetch" : "updateFetch";
		final EntityMeta entityMeta = sqlToyContext.getEntityMeta(entity.getClass());
		// 条件字段
		String[] whereFields = uniqueProps;
		if (whereFields == null || whereFields.length == 0) {
			whereFields = entityMeta.getIdArray();
		}
		if (whereFields == null || whereFields.length == 0) {
			throw new DataAccessException(operateName + " table [" + tableName
					+ "] has no condition fields to uniquely fetch a single record, please check!");
		}
		// 全部字段的值
		Object[] tempFieldValues = null;
		// 条件字段值
		Object[] whereParamValues = BeanUtil.reflectBeanToAry(entity, whereFields);
		Object tmpVersionValue = null;
		// 提取数据版本字段的值
		if (entityMeta.getDataVersion() != null) {
			tmpVersionValue = BeanUtil.getProperty(entity, entityMeta.getDataVersion().getField());
		}
		for (int i = 0; i < whereParamValues.length; i++) {
			if (StringUtil.isBlank(whereParamValues[i])) {
				// 唯一性属性值存在空:updateSaveFetch 表示首次插入(处理主键策略、默认值等)
				if (insertIfAbsent) {
					// 调用默认值、主键策略等
					tempFieldValues = processFieldValues(sqlToyContext, entityMeta, entity, false);
					// 重新反射获取主键等字段值
					whereParamValues = BeanUtil.reflectBeanToAry(entity, whereFields);
					break;
				}
				// update 2026-11-22 updateFetch(insertIfAbsent=false)定位值为空即"记录不存在",必须在此
				// 直接返回:继续往下会由wrapFetchSql把null值渲染成"col is null",从而命中"业务键为NULL"的
				// 无关行并对其实施更新(真库实测H2:stockCode=null的updateFetch改写了stock_code IS NULL
				// 那一行);updateSaveFetch的空值走上方插入分支不会到达本形态,故此处仅约束updateFetch
				SqlExecuteStat.debug("execute updateFetch",
						"the unique property values are blank, treat as no record matched");
				return null;
			}
		}
		// 统一字段赋值处理
		IUnifyFieldsHandler unifyFieldsHandler = SqlToyThreadDataHolder.useUnifyFields()
				? sqlToyContext.getUnifyFieldsHandler()
				: null;
		final Object[] fieldValues = tempFieldValues;
		final Object entityVersion = tmpVersionValue;
		TypeHandler typeHandler = sqlToyContext.getTypeHandler();
		final boolean hasUpdateRow = (updateRowHandler == null && updateRowCallback == null) ? false : true;
		// 组织select * from table for update 语句
		SqlToyResult queryParam = wrapFetchSql(entityMeta, profile, whereFields, whereParamValues, tableName,
				lockWaitTimeout);
		// update 2022-9-10 增加sql执行拦截器
		queryParam = DialectUtils.doInterceptors(sqlToyContext, null, OperateType.singleTable, queryParam,
				entity.getClass(), profile);
		SqlExecuteStat.showSql("execute lock records query", queryParam.getSql(), queryParam.getParamsValue());
		// update 2026-9-14 oracle系(ojdbc)autocommit=false时updateRow后当前行缓存不反映本次修改
		// (真库实测标签/序号update均陈旧,refreshRow亦无效),回读值为旧值致返回实体失真;
		// 以独立语句重查回读(同事务可见自身修改,for update重复执行为重入加锁故省略);
		// 重查定位列优先主键(回调可能修改uniqueProps对应列致原条件失配),无主键退回条件列
		String[] usfLocatorProps = (entityMeta.getIdArray() != null && entityMeta.getIdArray().length > 0)
				? entityMeta.getIdArray()
				: whereFields;
		StringBuilder reReadSqlB = new StringBuilder("select ");
		String[] usfFields = entityMeta.getFieldsArray(false);
		for (int i = 0; i < usfFields.length; i++) {
			if (i > 0) {
				reReadSqlB.append(",");
			}
			reReadSqlB.append(ReservedWordsUtil.convertWord(entityMeta.getColumnName(usfFields[i]), dbType));
		}
		reReadSqlB.append(" from ").append(entityMeta.getSchemaTable(tableName, dbType)).append(" where ");
		for (int i = 0; i < usfLocatorProps.length; i++) {
			if (i > 0) {
				reReadSqlB.append(" and ");
			}
			reReadSqlB.append(ReservedWordsUtil.convertWord(entityMeta.getColumnName(usfLocatorProps[i]), dbType))
					.append(" = ?");
		}
		final String usfReReadSql = reReadSqlB.toString();
		final String[] usfReReadProps = usfLocatorProps;
		// update 2026-9-14 可编辑结果集
		// DM驱动FORWARD_ONLY+UPDATABLE组合prepare即报-2123无效cursor name(真库实测),
		// SCROLL_INSENSITIVE+UPDATABLE可用(updateRow正常落库);其余库维持FORWARD_ONLY
		int usfRsType = (dbType == DBType.DM) ? ResultSet.TYPE_SCROLL_INSENSITIVE : ResultSet.TYPE_FORWARD_ONLY;
		PreparedStatement pst = conn.prepareStatement(queryParam.getSql(), usfRsType, ResultSet.CONCUR_UPDATABLE);
		// 设置全局statementTimeout，默认为null
		if (SqlToyConstants.defaultStatementTimeout != null && SqlToyConstants.defaultStatementTimeout > 0) {
			pst.setQueryTimeout(SqlToyConstants.defaultStatementTimeout);
		}
		DynamicCacheFetch dynamicCacheFetch = sqlToyContext.getDynamicCacheFetch();
		DynamicCacheHolder dynamicCacheHolder = new DynamicCacheHolder();
		List updateResult = (List) SqlUtil.preparedStatementProcess(queryParam.getParamsValue(), pst, null,
				new PreparedStatementResultHandler() {
					@Override
					public void execute(Object rowData, PreparedStatement pst, ResultSet rs) throws Exception {
						SqlUtil.setParamsValue(sqlToyContext.getTypeHandler(), conn, profile, pst, (Object[]) rowData,
								null, 0);
						// 执行类似 select xxx from table for update(sqlserver语法有差异)
						ResultSet executeRs = pst.executeQuery();
						// SQL组装缺陷(真库实测updateRow报"Found a quote for which there is no
						// updateRow/insertRow转独立update/insert语句、行内读可见性);行定位键
						// 取usfReReadProps(优先主键)的列名,代理在next()时捕获其原始值;
						// 其余流程(dataVersion/公共字段/insert分支/回读组装)对代理透明不变

						final ResultSet finalRs = executeRs;
						try {
							int rowCnt = finalRs.getMetaData().getColumnCount();
							// 列类型名与读取策略查询级一次预计算(结果集元数据恒定,置于行循环外;
							// oracle的vector/json列getObject直接报ORA-17004,TEXT_READ预分类改走getString)
							String[] usfTypeNames = ResultUtils.readColumnTypeNames(finalRs, rowCnt);
							int[] usfKinds = ResultUtils.buildColumnKinds(dbType, usfTypeNames);
							// update 2026-11-12 列元数据一次构建直传processResultRow新签名(与linkCols预计算
							// 口径一致):原走废弃桥接签名每次回读逐列重建ResultColumnMeta,自此废弃签名无
							// 框架内部调用方仅保留对外兼容;USF回读不带列标签(label为null),不参与
							// 按列名的翻译/解密定位
							ResultColumnMeta[] usfCols = new ResultColumnMeta[rowCnt];
							for (int i = 0; i < rowCnt; i++) {
								String tn = usfTypeNames[i];
								usfCols[i] = new ResultColumnMeta(null, null, i + 1, tn, tn,
										ResultColumnMeta.ReadStrategy.of(usfKinds[i]), ResultColumnMeta.ExtType.of(tn),
										0, null);
							}
							int index = 0;
							List result = new ArrayList();
							DataVersionConfig dataVersion = entityMeta.getDataVersion();
							final String dataVersionField = (dataVersion == null) ? null : dataVersion.getField();
							ThreeBiConsumer<String, String[], Object> setValConsumer = (updateRowHandler == null) ? null
									: (fieldName, forcedFieldNames, fieldValue) -> {
										// 排除dataVersionField字段避免被重复处理
										if (dataVersionField == null || !fieldName.equals(dataVersionField)) {
											Optional.ofNullable(entityMeta.getFieldMeta(fieldName))
													.ifPresent(fieldMeta -> {
														try {
															SqlUtilsExt.resultUpdate(typeHandler, conn, finalRs,
																	fieldMeta, fieldValue, profile, dbType, false,
																	(forcedFieldNames != null && Arrays
																			.stream(forcedFieldNames)
																			.anyMatch(x -> fieldName != null
																					&& fieldName.equalsIgnoreCase(x))));
														} catch (Exception e) {
															throw new RuntimeException(e);
														}
													});
										}
									};
							while (finalRs.next()) {
								if (index > 0) {
									throw new DataAccessException(operateName
											+ " can only operate on a single record, please check the uniqueProps setting!");
								}
								// update 2026-9-14 oracle系重查回读的行定位值:须在回调执行前提取
								// (回调可能修改uniqueProps对应列,主键值则稳定)
								Object[] locatorVals = null;
								if (hasUpdateRow && (dbType == DBType.ORACLE || dbType == DBType.ORACLE11
										|| dbType == DBType.DM)) {
									locatorVals = new Object[usfReReadProps.length];
									for (int i = 0; i < usfReReadProps.length; i++) {
										locatorVals[i] = finalRs.getObject(entityMeta.getColumnName(usfReReadProps[i]));
									}
								}
								// 存在修改记录
								if (hasUpdateRow) {
									SqlExecuteStat.debug("execute updateRow",
											"record exists, invoke updateRowHandler.updateRow!");
									// 存在数据版本:1、校验当前的版本是否为null;2、对比传递过来的版本值跟数据库中的值是否一致；3、修改数据库中数据版本+1
									if (dataVersion != null) {
										String nowVersion = finalRs
												.getString(entityMeta.getColumnName(dataVersionField));
										if (nowVersion == null) {
											throw new IllegalArgumentException("table [" + entityMeta.getTableName()
													+ "] data version field [" + dataVersionField
													+ "] is null in database, unable to verify and update the version, please complete the version value of historical data!");
										}
										if (entityVersion != null && !entityVersion.toString().equals(nowVersion)) {
											throw new IllegalArgumentException("table [" + entityMeta.getTableName()
													+ "] has @DataVersion configuration, when " + operateName
													+ " updates, the property [" + dataVersionField
													+ "] value does not equal the current value in database:"
													+ entityVersion + "<>" + nowVersion
													+ ", the data has been modified by others!");
										}
										// 以日期开头
										if (dataVersion.isStartDate()) {
											String nowDate = DateUtil.formatDate(DateUtil.getNowTime(),
													DateUtil.FORMAT.DATE_8CHAR);
											if (nowVersion.startsWith(nowDate)
													&& NumberUtil.isInteger(nowVersion.substring(8))) {
												nowVersion = nowDate + (Integer.parseInt(nowVersion.substring(8)) + 1);
											} else {
												nowVersion = nowDate + 1;
											}
										} else {
											nowVersion = "" + (Integer.parseInt(nowVersion.trim()) + 1);
										}
										// 修改数据版本
										SqlUtilsExt.resultUpdate(typeHandler, conn, finalRs,
												entityMeta.getFieldMeta(dataVersionField), nowVersion, profile, dbType,
												false);
									}
									// 执行update反调，实现锁定行记录值的修改
									if (updateRowHandler != null) {
										updateRowHandler.updateRow(finalRs, index);
										updateRowHandler.updateRow(finalRs, index, (fieldName, fieldValue) -> {
											setValConsumer.accept(fieldName, null, fieldValue);
										});
										updateRowHandler.updateRow(finalRs, index,
												(fieldName, forcedFieldNames, fieldValue) -> {
													setValConsumer.accept(fieldName, forcedFieldNames, fieldValue);
												});
									} else if (updateRowCallback != null) {
										updateRowCallback.updateRow(typeHandler, profile, conn, finalRs, index);
									}
									// 考虑公共字段修改
									if (unifyFieldsHandler != null && unifyFieldsHandler.updateUnifyFields() != null) {
										Map<String, Object> updateProps = unifyFieldsHandler.updateUnifyFields();
										String field;
										FieldMeta fieldMeta;
										Object fieldValue;
										for (Map.Entry<String, Object> entry : updateProps.entrySet()) {
											field = entry.getKey();
											fieldValue = entry.getValue();
											fieldMeta = entityMeta.getFieldMeta(field);
											// 存在公共的修改属性
											if (fieldMeta != null) {
												// 强制修改
												if (unifyFieldsHandler.forceUpdateFields() != null
														&& unifyFieldsHandler.forceUpdateFields().contains(field)) {
													SqlUtilsExt.resultUpdate(typeHandler, conn, finalRs, fieldMeta,
															fieldValue, profile, dbType, false);
												} else {
													// 反射对象属性取值
													Object pojoFieldValue = BeanUtil.getProperty(entity, field);
													// 不为null，则以对象传递的值为准
													if (pojoFieldValue != null) {
														fieldValue = pojoFieldValue;
													}
													SqlUtilsExt.resultUpdate(typeHandler, conn, finalRs, fieldMeta,
															fieldValue, profile, dbType, false);
												}
											}
										}
									}
									// 执行update
									finalRs.updateRow();
								}
								index++;
								// update 2026-9-14 oracle系(ojdbc)/DM真库实测:autocommit=false时updateRow后
								// 当前行缓存不反映本次修改(标签/序号update均陈旧,refreshRow/滚动集亦无效),
								// 直接回读当前行得到旧值致返回实体失真;以独立语句重查回读(行锁已由本事务
								// 持有,同事务可见自身修改);其余库驱动updateRow后当前行即新值,维持原形态
								// update 2026-11-9 真库复测(26ai Free 23.26.3.0.0 与 21c XE 21.3.0.0.0 表现一致;
								// ojdbc11 23.26.4 / ojdbc8 19.33 / ojdbc8 19.3 三档驱动一致):
								// 若回调只改普通列、不碰库里会被触发器/默认值改写的列,updateRow后立即回读即新值;
								// 但只要把这些列的实体旧值一并updateXxx回写(本方法逐列resultUpdate的真实形态),回读仍是旧值,
								// 而独立select证实库内已是新值,refreshRow亦无效(实测0/100修复)——26ai未改变该驱动行为,本重查不可省
								ResultSet readRs = finalRs;
								PreparedStatement reReadPst = null;
								if (hasUpdateRow && (dbType == DBType.ORACLE || dbType == DBType.ORACLE11
										|| dbType == DBType.DM)) {
									reReadPst = conn.prepareStatement(usfReReadSql);
									SqlUtil.setParamsValue(sqlToyContext.getTypeHandler(), conn, profile, reReadPst,
											locatorVals, null, 0);
									ResultSet rrs = reReadPst.executeQuery();
									rrs.next();
									readRs = rrs;
								}
								try {
									// 重新获得修改后的值(列元数据已在循环前查询级一次构建,重查
									// select列清单与锁查询完全一致,类型名/序号一一对应)
									result.add(ResultUtils.processResultRow(dbType, typeHandler, dynamicCacheFetch,
											dynamicCacheHolder, readRs, null, rowCnt, null, null, false, usfCols, 0));
								} finally {
									if (reReadPst != null) {
										// close语句连带关闭其结果集
										reReadPst.close();
									}
								}
							}
							// 没有查询到记录且允许插入时，表示是需要首次插入；updateFetch 直接返回 null
							if (index == 0 && insertIfAbsent) {
								SqlExecuteStat.debug("execute insertRow",
										"perform the first insert when the query does not match any result!");
								// 移到插入行
								finalRs.moveToInsertRow();
								FieldMeta fieldMeta;
								// 过滤掉计算列
								Object[] fullFieldvalues = (fieldValues == null)
										? processFieldValues(sqlToyContext, entityMeta, entity, false)
										: fieldValues;
								String[] fieldsArray = entityMeta.getFieldsArray(false);
								for (int i = 0, n = fieldsArray.length; i < n; i++) {
									fieldMeta = entityMeta.getFieldMeta(fieldsArray[i]);
									SqlUtilsExt.resultUpdate(typeHandler, conn, finalRs, fieldMeta, fullFieldvalues[i],
											profile, dbType, true);
								}
								// 执行插入
								finalRs.insertRow();
							}
							this.setResult(result);
						} catch (Exception e) {
							throw e;
						} finally {
							if (finalRs != null) {
								finalRs.close();
							}
						}
					}
				});
		// 记录不存在：updateSaveFetch 返回entity自身；updateFetch 不做save，返回null
		if (updateResult == null || updateResult.isEmpty()) {
			return insertIfAbsent ? entity : null;
		}
		List rowList = (List) updateResult.get(0);
		// update 2026-9-10 覆盖返回值
		// 传入字段注解的jdbcType:回读行值已归一为文本形态(json列=String),
		// 原OTHER类型转换不触发json→POJO/List反序列化,String直设对象属性报argument type
		// mismatch(vastbase G100真库updateSaveFetch的json对象列实爆,vector/geometry属性同理受益)
		String[] overrideFields = entityMeta.getFieldsArray(false);
		for (int i = 0; i < overrideFields.length; i++) {
			FieldMeta overrideFieldMeta = entityMeta.getFieldMeta(overrideFields[i]);
			BeanUtil.setProperty(entity, overrideFields[i], rowList.get(i),
					(overrideFieldMeta == null) ? JdbcTypes.OTHER : overrideFieldMeta.getType());
		}
		return entity;
	}

	/**
	 * 组织updateSaveFetch的锁查询sql
	 * 
	 * @param entityMeta
	 * @param profile
	 * @param uniqueProps
	 * @param whereParamValues
	 * @param tableName
	 * @param lockWaitTimeout
	 * @return
	 */
	private static SqlToyResult wrapFetchSql(EntityMeta entityMeta, DBProfile profile, String[] uniqueProps,
			Object[] whereParamValues, String tableName, int lockWaitTimeout) {
		Integer dbType = profile.getDbType();
		String realTable = entityMeta.getSchemaTable(tableName, dbType);
		StringBuilder sql = new StringBuilder("select ");
		String columnName;
		String[] fieldsArray = entityMeta.getFieldsArray(false);
		for (int i = 0; i < fieldsArray.length; i++) {
			columnName = entityMeta.getColumnName(fieldsArray[i]);
			if (i > 0) {
				sql.append(",");
			}
			// 含关键字处理
			sql.append(ReservedWordsUtil.convertWord(columnName, dbType));
		}
		sql.append(" from ").append(realTable).append(" where ");
		int index = 0;
		List<Object> realParamValues = new ArrayList<>();
		for (String field : uniqueProps) {
			if (index > 0) {
				sql.append(" and ");
			}
			columnName = entityMeta.getColumnName(field);
			sql.append(ReservedWordsUtil.convertWord(columnName, dbType));
			// update 2024-8-7 条件值为null的场景(rabbit反馈)
			if (whereParamValues[index] == null) {
				sql.append(" is null ");
			} else {
				sql.append("=?");
				realParamValues.add(whereParamValues[index]);
			}
			index++;
		}
		String lastSql;
		// 设置锁
		if (dbType == DBType.SQLSERVER) {
			lastSql = SqlServerDialectUtils.lockSql(sql.toString(), realTable, LockMode.UPGRADE);
		} else if (dbType == DBType.DB2) {
			lastSql = sql.append(" for update with rs").toString();
		} else {
			lastSql = sql.append(" for update").toString();
		}
		// 设置锁等待超时时长(oracle、dm、oceanbase、kingbase)
		if (lockWaitTimeout > 0 && (dbType == DBType.ORACLE || dbType == DBType.ORACLE11 || dbType == DBType.DM
				|| dbType == DBType.KINGBASE || dbType == DBType.OCEANBASE)) {
			lastSql = lastSql.concat(" wait " + lockWaitTimeout);
		}
		return new SqlToyResult(lastSql, realParamValues.toArray());
	}

	/**
	 * 反射实体对象的属性值到数组，并调用主键策略产生主键值并写回到entity中
	 * 
	 * @param sqlToyContext
	 * @param entityMeta
	 * @param entity
	 * @param excludeGeneratedCols
	 * @return
	 * @throws Exception
	 */
	private static Object[] processFieldValues(final SqlToyContext sqlToyContext, EntityMeta entityMeta,
			Serializable entity, boolean excludeGeneratedCols) throws Exception {
		// 构造全新的新增记录参数赋值反射(覆盖之前的)，涉及数据版本、创建人、创建时间、租户等
		ReflectPropsHandler handler = DialectUtils.getAddReflectHandler(entityMeta, null,
				sqlToyContext.getUnifyFieldsHandler());
		handler = DialectUtils.getSecureReflectHandler(handler, sqlToyContext.getFieldsSecureProvider(),
				sqlToyContext.getDesensitizeProvider(), entityMeta.getSecureFields());
		int generatedColCnt = excludeGeneratedCols ? entityMeta.getGeneratedColsCnt() : 0;
		// 这里不体现defaultValue 值，产生的insert sql语句中已经处理了default值问题
		Object[] fullParamValues = BeanUtil.reflectBeanToAry(entity, entityMeta.getFieldsArray(excludeGeneratedCols),
				null, handler);
		// 主键采用assign方式赋予，则调用generator产生id并赋予其值
		boolean hasId = (entityMeta.getIdStrategy() != null && entityMeta.hasIdGenerator());
		// 是否存在业务ID
		boolean hasBizId = entityMeta.hasBusinessIdGenerator();
		int bizIdColIndex = hasBizId ? entityMeta.getFieldIndex(entityMeta.getBusinessIdField()) - generatedColCnt : 0;
		// 主键、业务主键生成并回写对象
		if (hasId || hasBizId) {
			int pkIndex = entityMeta.getIdIndex() - generatedColCnt;
			Integer[] relatedColumn = entityMeta.getBizIdRelatedColIndex();
			Object[] relatedColValue = null;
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
			// 主键
			if (hasId && StringUtil.isBlank(fullParamValues[pkIndex])) {
				// id通过generator机制产生，设置generator产生的值
				fullParamValues[pkIndex] = entityMeta.getIdGenerator().getId(entityMeta.getTableName(),
						entityMeta.getBizIdSignature(), entityMeta.getBizIdRelatedColumns(), relatedColValue, null,
						entityMeta.getIdType(), entityMeta.getIdLength(), entityMeta.getBizIdSequenceSize());
				// 回写主键值
				BeanUtil.setProperty(entity, entityMeta.getIdArray()[0], fullParamValues[pkIndex]);
			}
			// 业务主键
			if (hasBizId && StringUtil.isBlank(fullParamValues[bizIdColIndex])) {
				String businessIdType = entityMeta.getColumnJavaType(entityMeta.getBusinessIdField());
				fullParamValues[bizIdColIndex] = entityMeta.getBusinessIdGenerator().getId(entityMeta.getTableName(),
						entityMeta.getBizIdSignature(), entityMeta.getBizIdRelatedColumns(), relatedColValue, null,
						businessIdType, entityMeta.getBizIdLength(), entityMeta.getBizIdSequenceSize());
				// 回写业务主键值
				BeanUtil.setProperty(entity, entityMeta.getBusinessIdField(), fullParamValues[bizIdColIndex]);
			}
		}
		// 回写数据版本号
		if (entityMeta.getDataVersion() != null) {
			String dataVersionField = entityMeta.getDataVersion().getField();
			int dataVersionIndex = entityMeta.getFieldIndex(dataVersionField) - generatedColCnt;
			BeanUtil.setProperty(entity, dataVersionField, fullParamValues[dataVersionIndex]);
		}
		return fullParamValues;
	}

	@SuppressWarnings("unchecked")
	public static List<ColumnMeta> getTableColumns(String catalog, String schema, String tableName, Connection conn,
			DBProfile profile) throws Exception {
		Integer dbType = profile.getDbType();
		String dialect = profile.getDialect();
		String realCatalog = SqlToyConstants.getDialectLowcaseStrategyName(catalog, dialect);
		String realSchema = SqlToyConstants.getDialectLowcaseStrategyName(schema, dialect);
		String realTableName = SqlToyConstants.getDialectLowcaseStrategyName(tableName, dialect);
		ResultSet rs = conn.getMetaData().getColumns(realCatalog, realSchema, realTableName, "%");
		// 通过preparedStatementProcess反调，第二个参数是pst
		List<ColumnMeta> tableCols = (List<ColumnMeta>) SqlUtil.preparedStatementProcess(null, null, rs,
				new PreparedStatementResultHandler() {
					@Override
					public void execute(Object rowData, PreparedStatement pst, ResultSet rs) throws Exception {
						List<ColumnMeta> colMetas = new ArrayList<ColumnMeta>();
						String isAutoIncrement;
						while (rs.next()) {
							ColumnMeta colMeta = new ColumnMeta();
							colMeta.setColName(rs.getString("COLUMN_NAME"));
							colMeta.setDataType(rs.getInt("DATA_TYPE"));
							colMeta.setTypeName(rs.getString("TYPE_NAME"));
							colMeta.setDefaultValue(SqlUtil.clearDefaultValue(rs.getString("COLUMN_DEF")));
							colMeta.setColumnSize(rs.getInt("COLUMN_SIZE"));
							colMeta.setDecimalDigits(rs.getInt("DECIMAL_DIGITS"));
							colMeta.setNumPrecRadix(rs.getInt("NUM_PREC_RADIX"));
							colMeta.setComments(StringUtil.escapeComment(readRemarks(rs, "REMARKS")));
							// colMeta.setReadOnly(rs.getBoolean("READ_ONLY"));
							colMeta.setAutoIncrement(false);
							// oracle autoincrement 取法不同
							if (dbType == DBType.ORACLE || dbType == DBType.ORACLE11) {
								if (colMeta.getDefaultValue() != null
										&& colMeta.getDefaultValue().toLowerCase(Locale.ROOT).endsWith(".nextval")) {
									colMeta.setAutoIncrement(true);
									colMeta.setDefaultValue(colMeta.getDefaultValue().replaceAll("\"", "\\\\\""));
								}
							} else {
								try {
									isAutoIncrement = rs.getString("IS_AUTOINCREMENT");
									if (isAutoIncrement != null && ("true".equalsIgnoreCase(isAutoIncrement)
											|| "YES".equalsIgnoreCase(isAutoIncrement)
											|| "Y".equalsIgnoreCase(isAutoIncrement) || "1".equals(isAutoIncrement))) {
										colMeta.setAutoIncrement(true);
									}
								} catch (Exception e) {
									// 部分驱动不支持IS_AUTOINCREMENT伪列,保持默认非自增
									logger.debug(
											"failed to read the IS_AUTOINCREMENT column info (the driver may not support it)!",
											e);
								}
							}
							// update 2026-9-11 计算列(生成列)识别:JDBC4.3可选伪列IS_GENERATEDCOLUMN
							// (mysql/pg/sqlserver/h2等驱动实测支持),命中置generatedType=STORED——
							// JDBC元数据无法区分VIRTUAL/STORED,统一按STORED语义(不可参与insert/update
							// 写链路,与实体注解GeneratedType.STORED的框架处理一致);sqlite-jdbc等
							// 无此伪列的驱动保持DEFAULT(0),VO侧可用@Column(generatedType=...)显式声明
							try {
								String isGenerated = rs.getString("IS_GENERATEDCOLUMN");
								if (isGenerated != null
										&& ("true".equalsIgnoreCase(isGenerated) || "YES".equalsIgnoreCase(isGenerated)
												|| "Y".equalsIgnoreCase(isGenerated) || "1".equals(isGenerated))) {
									colMeta.setGeneratedType(GeneratedType.STORED.getValue());
								}
							} catch (Exception e) {
								// 部分驱动不支持IS_GENERATEDCOLUMN伪列,保持默认非计算列
								logger.debug(
										"failed to read the IS_GENERATEDCOLUMN column info (the driver may not support it)!",
										e);
							}
							if (rs.getInt("NULLABLE") == 1) {
								colMeta.setNullable(true);
							} else {
								colMeta.setNullable(false);
							}
							colMetas.add(colMeta);
						}
						this.setResult(colMetas);
					}
				});
		ColumnMeta mapMeta;
		// 获取主键信息
		Map<String, ColumnMeta> pkMap = getTablePrimaryKeys(catalog, schema, tableName, conn, profile);
		if (pkMap != null && !pkMap.isEmpty()) {
			for (ColumnMeta colMeta : tableCols) {
				mapMeta = pkMap.get(colMeta.getColName());
				if (mapMeta != null) {
					colMeta.setPK(true);
				}
			}
		}
		// 获取索引信息
		Map<String, ColumnMeta> indexsMap = getTableIndexes(catalog, schema, tableName, conn, profile);
		if (indexsMap != null && !indexsMap.isEmpty()) {
			for (ColumnMeta colMeta : tableCols) {
				mapMeta = indexsMap.get(colMeta.getColName());
				if (mapMeta != null) {
					colMeta.setIndexName(mapMeta.getIndexName());
					colMeta.setUnique(mapMeta.isUnique());
					colMeta.setIndex(true);
				}
			}
		}
		return tableCols;
	}

	/**
	 * update 2026-9-11 备注列容错读取:oceanbase等mariadb系驱动的getTables将REMARKS以byte[]
	 * 返回(rs.getString被驱动toString为"[B@hash"形态,ob 4.3.5表备注实测),统一按UTF-8归一为文本
	 *
	 * @param rs         元数据结果集
	 * @param columnName 备注列名
	 * @return 备注文本,null保持null
	 * @throws SQLException
	 */
	static String readRemarks(ResultSet rs, String columnName) throws SQLException {
		Object raw = rs.getObject(columnName);
		if (raw == null) {
			return null;
		}
		if (raw instanceof byte[]) {
			return new String((byte[]) raw, java.nio.charset.StandardCharsets.UTF_8);
		}
		String str = raw.toString();
		// oceanbase驱动实测getObject已将byte[]备注预先toString为"[B@hash"形态,
		// 按字节重取并UTF-8解码还原(getBytes为字节访问器,不经过驱动的字符串转换)
		if (str.matches("\\[B@[0-9a-fA-F]+")) {
			byte[] bytes = rs.getBytes(columnName);
			if (bytes != null) {
				return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
			}
		}
		return str;
	}

	/**
	 * 获取表的索引信息(这里只能用于标记字段是否是索引列)
	 * 
	 * @param catalog
	 * @param schema
	 * @param tableName
	 * @param conn
	 * @param profile
	 * @param dialect
	 * @return
	 * @throws Exception
	 */
	@SuppressWarnings("unchecked")
	public static Map<String, ColumnMeta> getTableIndexes(String catalog, String schema, String tableName,
			Connection conn, DBProfile profile) throws Exception {
		Integer dbType = profile.getDbType();
		String dialect = profile.getDialect();
		String realCatalog = SqlToyConstants.getDialectLowcaseStrategyName(catalog, dialect);
		String realSchema = SqlToyConstants.getDialectLowcaseStrategyName(schema, dialect);
		String realTableName = SqlToyConstants.getDialectLowcaseStrategyName(tableName, dialect);
		if (dbType == DBType.ORACLE || dbType == DBType.ORACLE11) {
			return getOracleTableIndexes(realCatalog, realSchema, realTableName, conn, profile);
		}
		Map<String, ColumnMeta> result = new HashMap<>();
		boolean[] uniqueAndNotUnique = { false, true };
		ResultSet rs;
		Map<String, ColumnMeta> tableIndexes;
		for (int i = 0; i < uniqueAndNotUnique.length; i++) {
			boolean isUnique = uniqueAndNotUnique[i];
			rs = conn.getMetaData().getIndexInfo(realCatalog, realSchema, realTableName, isUnique, false);
			tableIndexes = (Map<String, ColumnMeta>) SqlUtil.preparedStatementProcess(null, null, rs,
					new PreparedStatementResultHandler() {
						@Override
						public void execute(Object rowData, PreparedStatement pst, ResultSet rs) throws Exception {
							Map<String, ColumnMeta> indexsMeta = new HashMap<String, ColumnMeta>();
							while (rs.next()) {
								ColumnMeta colMeta = new ColumnMeta();
								colMeta.setColName(rs.getString("COLUMN_NAME"));
								colMeta.setIndex(true);
								colMeta.setUnique(isUnique);
								colMeta.setIndexName(rs.getString("INDEX_NAME"));
								indexsMeta.put(colMeta.getColName(), colMeta);
							}
							this.setResult(indexsMeta);
						}
					});
			if (tableIndexes != null) {
				result.putAll(tableIndexes);
			}
		}
		return result;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, ColumnMeta> getOracleTableIndexes(String catalog, String schema, String tableName,
			Connection conn, DBProfile profile) throws Exception {
		String tableNameUp = tableName.toUpperCase(Locale.ROOT);
		// 表名经?参数绑定,避免直接拼接形成注入面(同文件其他元数据查询一致)
		String sql = "SELECT t1.INDEX_NAME,t1.COLUMN_NAME,t0.UNIQUENESS FROM USER_IND_COLUMNS t1 LEFT JOIN "
				+ " (SELECT INDEX_NAME,UNIQUENESS FROM USER_INDEXES WHERE TABLE_NAME =?) t0 ON "
				+ " t1.INDEX_NAME = t0.INDEX_NAME WHERE TABLE_NAME =?";
		PreparedStatement pst = conn.prepareStatement(sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
		pst.setString(1, tableNameUp);
		pst.setString(2, tableNameUp);
		ResultSet rs = pst.executeQuery();
		return (Map<String, ColumnMeta>) SqlUtil.preparedStatementProcess(null, pst, rs,
				new PreparedStatementResultHandler() {
					@Override
					public void execute(Object obj, PreparedStatement pst, ResultSet rs) throws SQLException {
						Map<String, ColumnMeta> indexsMeta = new HashMap<String, ColumnMeta>();
						while (rs.next()) {
							ColumnMeta colMeta = new ColumnMeta();
							colMeta.setColName(rs.getString("COLUMN_NAME"));
							colMeta.setIndex(true);
							if ("UNIQUE".equalsIgnoreCase(rs.getString("UNIQUENESS"))) {
								colMeta.setUnique(true);
							}
							colMeta.setIndexName(rs.getString("INDEX_NAME"));
							indexsMeta.put(colMeta.getColName(), colMeta);
						}
						this.setResult(indexsMeta);
					}
				});
	}

	/**
	 * 获取表的主键字段
	 * 
	 * @param catalog
	 * @param schema
	 * @param tableName
	 * @param conn
	 * @param profile
	 * @param dialect
	 * @return
	 * @throws Exception
	 */
	@SuppressWarnings("unchecked")
	public static Map<String, ColumnMeta> getTablePrimaryKeys(String catalog, String schema, String tableName,
			Connection conn, DBProfile profile) throws Exception {
		Integer dbType = profile.getDbType();
		String dialect = profile.getDialect();
		String realCatalog = SqlToyConstants.getDialectLowcaseStrategyName(catalog, dialect);
		String realSchema = SqlToyConstants.getDialectLowcaseStrategyName(schema, dialect);
		String realTableName = SqlToyConstants.getDialectLowcaseStrategyName(tableName, dialect);
		ResultSet rs = null;
		try {
			rs = conn.getMetaData().getPrimaryKeys(realCatalog, realSchema, realTableName);
		} catch (Exception e) {
			// 部分库(如starrocks)不支持getPrimaryKeys,失败后走mysql desc等回退路径
			logger.debug("failed to get the primary keys of table:{} via getMetaData, will try the fallback way!",
					realTableName, e);
		}
		if (rs != null) {
			return (Map<String, ColumnMeta>) SqlUtil.preparedStatementProcess(null, null, rs,
					new PreparedStatementResultHandler() {
						@Override
						public void execute(Object rowData, PreparedStatement pst, ResultSet rs) throws Exception {
							Map<String, ColumnMeta> pkMeta = new HashMap<String, ColumnMeta>();
							while (rs.next()) {
								ColumnMeta colMeta = new ColumnMeta();
								colMeta.setColName(rs.getString("COLUMN_NAME"));
								colMeta.setPK(true);
								pkMeta.put(colMeta.getColName(), colMeta);
							}
							this.setResult(pkMeta);
						}
					});
		} // 针对starrocks(用的mysql驱动)
		else if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.DORIS
				|| dbType == DBType.STARROCKS) {
			Statement stmt = conn.createStatement();
			rs = stmt.executeQuery("desc " + tableName);
			try {
				return (Map<String, ColumnMeta>) SqlUtil.preparedStatementProcess(null, null, rs,
						new PreparedStatementResultHandler() {
							@Override
							public void execute(Object obj, PreparedStatement pst, ResultSet rs) throws SQLException {
								Map<String, ColumnMeta> pkMeta = new HashMap<String, ColumnMeta>();
								while (rs.next()) {
									ColumnMeta colMeta = new ColumnMeta();
									colMeta.setColName(rs.getString("FIELD"));
									colMeta.setPK(rs.getBoolean("KEY"));
									if (colMeta.isPK()) {
										pkMeta.put(colMeta.getColName(), colMeta);
									}
								}
								this.setResult(pkMeta);
							}
						});
			} finally {
				SqlUtil.closeQuietly(stmt);
			}
		}
		return null;
	}

	@SuppressWarnings("unchecked")
	public static List<TableMeta> getTables(String catalogPattern, String schemaPattern, String tableNamePattern,
			Connection conn, DBProfile profile) throws Exception {
		Integer dbType = profile.getDbType();
		String dialect = profile.getDialect();
		// update 2026-9-11 oceanbase驱动的getTables元数据构造缺陷:TABLE_COMMENT的byte[]被
		// 预先toString为"[B@hash"形态写入结果行(getString/getObject/getBytes均取不回原始
		// 字节,ob 4.3.5中文表备注实测不可恢复),绕行JDBC元数据直查information_schema
		if (dbType != null && (dbType.intValue() == DBType.OCEANBASE || profile.isOceanBase())) {
			return getTablesFromInformationSchema(conn, tableNamePattern);
		}
		String realCatalogPattern = SqlToyConstants.getDialectLowcaseStrategyName(catalogPattern, dialect);
		String realSchemaPattern = SqlToyConstants.getDialectLowcaseStrategyName(schemaPattern, dialect);
		String realTableNamePattern = SqlToyConstants.getDialectLowcaseStrategyName(tableNamePattern, dialect);
		// pg会拿出全部子分区表，需要排除掉
		ResultSet rs = conn.getMetaData().getTables(realCatalogPattern, realSchemaPattern, realTableNamePattern,
				new String[] { "TABLE", "VIEW" });
		// 通过preparedStatementProcess反调，第二个参数是pst
		return (List<TableMeta>) SqlUtil.preparedStatementProcess(null, null, rs, new PreparedStatementResultHandler() {
			@Override
			public void execute(Object rowData, PreparedStatement pst, ResultSet rs) throws Exception {
				List<TableMeta> tables = new ArrayList<TableMeta>();
				while (rs.next()) {
					TableMeta tableMeta = new TableMeta();
					tableMeta.setTableName(rs.getString("TABLE_NAME"));
					tableMeta.setSchema(rs.getString("TABLE_SCHEM"));
					tableMeta.setType(rs.getString("TABLE_TYPE"));
					tableMeta.setRemarks(StringUtil.escapeComment(readRemarks(rs, "REMARKS")));
					tables.add(tableMeta);
				}
				this.setResult(tables);
			}
		});
	}

	/**
	 * update 2026-9-11 oceanbase专用:直查information_schema.tables获取表元数据(规避驱动
	 * getTables将TABLE_COMMENT预先toString为"[B@hash"的构造缺陷),TABLE_TYPE按JDBC惯例归一(BASE
	 * TABLE→TABLE);表名匹配语义与默认实现一致(无%时按contains包裹)
	 *
	 * @param conn             数据库连接
	 * @param tableNamePattern 表名匹配串,支持%通配符
	 * @return 表元数据集合
	 * @throws Exception
	 */
	private static List<TableMeta> getTablesFromInformationSchema(Connection conn, String tableNamePattern)
			throws Exception {
		StringBuilder sql = new StringBuilder(
				"select table_name,table_comment,table_type from information_schema.tables"
						+ " where table_schema=database()");
		final String pattern;
		if (StringUtil.isNotBlank(tableNamePattern)) {
			sql.append(" and table_name like ?");
			pattern = tableNamePattern.contains("%") ? tableNamePattern : "%" + tableNamePattern + "%";
		} else {
			pattern = null;
		}
		PreparedStatement pst = conn.prepareStatement(sql.toString());
		// 设置全局statementTimeout，默认为null
		if (SqlToyConstants.defaultStatementTimeout != null && SqlToyConstants.defaultStatementTimeout > 0) {
			pst.setQueryTimeout(SqlToyConstants.defaultStatementTimeout);
		}
		ResultSet rs = null;
		// 通过preparedStatementProcess反调，第二个参数是pst
		return (List<TableMeta>) SqlUtil.preparedStatementProcess(null, pst, rs, new PreparedStatementResultHandler() {
			@Override
			public void execute(Object rowData, PreparedStatement pst, ResultSet rs) throws Exception {
				try {
					if (pattern != null) {
						pst.setString(1, pattern);
					}
					rs = pst.executeQuery();
					List<TableMeta> tables = new ArrayList<TableMeta>();
					while (rs.next()) {
						TableMeta tableMeta = new TableMeta();
						tableMeta.setTableName(rs.getString("table_name"));
						String tableType = rs.getString("table_type");
						tableMeta.setType(
								(tableType != null && tableType.toUpperCase(Locale.ROOT).contains("VIEW")) ? "VIEW"
										: "TABLE");
						tableMeta.setRemarks(StringUtil.escapeComment(rs.getString("table_comment")));
						tables.add(tableMeta);
					}
					this.setResult(tables);
				} catch (Exception e) {
					throw e;
				} finally {
					if (rs != null) {
						rs.close();
					}
				}
			}
		});
	}

	/**
	 * update 2026-9-13 行级锁for update语句模板(收编各方言类私有的getLockSql拷贝):差异点参数化——是否含skip
	 * locked分支、skip locked的方言形态、UPGRADE是否追加wait N
	 *
	 * @param sql               原sql
	 * @param dbType            数据库类型
	 * @param lockMode          锁模式
	 * @param lockWaitTimeout   锁等待秒数(仅appendWaitSeconds=true时参与拼装)
	 * @param supportSkipLocked 是否支持skip locked分支(h2不支持)
	 * @param skipLockedSuffix  skip locked分支的方言形态(skip locked/SKIP LOCKED /ignore )
	 * @param appendWaitSeconds UPGRADE模式是否追加 wait N(DM/Kingbase/Oracle/Hana系)
	 * @return 锁后缀,无需加锁或sql已含for update返回空串
	 */
	public static String getLockSql(String sql, Integer dbType, LockMode lockMode, int lockWaitTimeout,
			boolean supportSkipLocked, String skipLockedSuffix, boolean appendWaitSeconds) {
		// 判断是否已经包含for update
		if (lockMode == null || SqlUtil.hasLock(sql, dbType)) {
			return "";
		}
		if (lockMode == LockMode.UPGRADE_NOWAIT) {
			// for update(如需立即失败语义由会话级set lock mode to not wait承担)
			return " for update nowait ";
		}
		if (supportSkipLocked && lockMode == LockMode.UPGRADE_SKIPLOCK) {
			return skipLockedSuffix;
		}
		return " for update " + (appendWaitSeconds && lockWaitTimeout > 0 ? " wait " + lockWaitTimeout : "");
	}

	/**
	 * 设置会话级锁超时
	 *
	 * @param profile
	 * @param conn
	 * @param lockMode
	 * @param lockWaitTimeout 单位秒
	 * @throws Exception
	 */
	public static void setSessionLockWait(DBProfile profile, Connection conn, LockMode lockMode, int lockWaitTimeout)
			throws Exception {
		Integer dbType = profile.getDbType();
		if (lockWaitTimeout < 1 || lockMode == null || lockMode != LockMode.UPGRADE) {
			return;
		}
		if (dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.TIDB) {
			try (Statement setLockStmt = conn.createStatement()) {
				setLockStmt.execute("SET SESSION innodb_lock_wait_timeout =" + lockWaitTimeout);
			}
		} else if (dbType == DBType.SQLSERVER) {
			try (Statement setLockStmt = conn.createStatement()) {
				setLockStmt.execute("SET LOCK_TIMEOUT " + 1000 * lockWaitTimeout);
			}
		} else if (dbType == DBType.DB2) {
			try (Statement setLockStmt = conn.createStatement()) {
				setLockStmt.execute("SET CURRENT LOCK TIMEOUT=" + lockWaitTimeout);
			}
		} else if (dbType == DBType.POSTGRESQL || dbType == DBType.POSTGRESQL14 || dbType == DBType.GAUSSDB
				|| dbType == DBType.OPENGAUSS || dbType == DBType.STARDB || dbType == DBType.VASTBASE
				|| dbType == DBType.OSCAR || dbType == DBType.MOGDB || dbType == DBType.HIGHGO) {
			// update 2026-10-12 瀚高归PG系(lock_timeout)
			try (Statement setLockStmt = conn.createStatement()) {
				setLockStmt.execute("SET lock_timeout='" + 1000 * lockWaitTimeout + "ms'");
			}
		}
	}
}