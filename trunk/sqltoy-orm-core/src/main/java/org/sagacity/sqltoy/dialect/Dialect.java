package org.sagacity.sqltoy.dialect;

import java.io.Serializable;
import java.sql.Connection;
import java.util.HashMap;
import java.util.List;

import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.callback.DecryptHandler;
import org.sagacity.sqltoy.callback.ReflectPropsHandler;
import org.sagacity.sqltoy.callback.UpdateRowCallback;
import org.sagacity.sqltoy.callback.UpdateRowHandler;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.dialect.utils.DefaultDialectUtils;
import org.sagacity.sqltoy.model.ColumnMeta;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.LockMode;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.model.StoreResult;
import org.sagacity.sqltoy.model.TableMeta;
import org.sagacity.sqltoy.model.inner.QueryExecutorExtend;

/**
 * @project sagacity-sqltoy
 * @description 针对不同数据库进行功能封装实现，使得整个结构更加清晰更易维护
 * @author zhongxuchen
 * @version v1.0,Date:2013-08-29
 * @update Date:2017-12-8 {修改接口定义:1、增加为开发者提供自行控制autoCommit机制; 2、增加分库分表的支持}
 * @update Date:2019-09-15 {统一扩展dbType和dialect传递到下层}
 * @update Date:2026-9-12 {dbType+dialect双轨参数统一为DBProfile连接档案传递}
 * @update Date:2026-9-12 {dbType+dialect双轨参数统一为DBProfile连接档案传递}
 */
@SuppressWarnings({ "rawtypes" })
public interface Dialect {

	/**
	 * 判断唯一性
	 * 
	 * @param sqlToyContext
	 * @param entity
	 * @param paramsNamed   对象属性名称(不是数据库表字段名称)
	 * @param conn
	 * @param profile       数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param tableName     分表场景对应取得的表名(无分表则当前表名)
	 * @return
	 */
	public boolean isUnique(final SqlToyContext sqlToyContext, final Serializable entity, final String[] paramsNamed,
			Connection conn, final DBProfile profile, final String tableName, final Integer queryTimeout);

	/**
	 * 获取随机记录
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param queryExecutor
	 * @param totalCount
	 * @param randomCount
	 * @param conn
	 * @param profile       数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param fetchSize
	 * @param maxRows
	 * @return
	 * @throws Exception
	 */
	public QueryResult getRandomResult(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig,
			final QueryExecutor queryExecutor, final DecryptHandler decryptHandler, final Long totalCount,
			final Long randomCount, final Connection conn, final DBProfile profile, final int fetchSize,
			final int maxRows) throws Exception;

	/**
	 * 分页查询
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param queryExecutor
	 * @param pageNo
	 * @param pageSize
	 * @param conn
	 * @param profile       数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param fetchSize
	 * @param maxRows
	 * @return
	 * @throws Exception
	 */
	public QueryResult findPageBySql(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig,
			final QueryExecutor queryExecutor, final DecryptHandler decryptHandler, final Long pageNo,
			final Integer pageSize, final Connection conn, final DBProfile profile, final int fetchSize,
			final int maxRows) throws Exception;

	/**
	 * 取top记录数
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param queryExecutor
	 * @param topSize
	 * @param conn
	 * @param profile       数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param fetchSize
	 * @param maxRows
	 * @return
	 * @throws Exception
	 */
	public QueryResult findTopBySql(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig,
			final QueryExecutor queryExecutor, final DecryptHandler decryptHandler, final Integer topSize,
			final Connection conn, final DBProfile profile, final int fetchSize, final int maxRows) throws Exception;

	/**
	 * 普通sql查询
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param sql
	 * @param paramsValue
	 * @param queryExecutorExtend
	 * @param decryptHandler
	 * @param conn
	 * @param lockMode
	 * @param profile             数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param fetchSize
	 * @param maxRows             设置最大查询记录，一般无需设置
	 * @return
	 * @throws Exception
	 */
	public QueryResult findBySql(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig, final String sql,
			final Object[] paramsValue, final QueryExecutorExtend queryExecutorExtend,
			final DecryptHandler decryptHandler, final Connection conn, final LockMode lockMode,
			final DBProfile profile, final int fetchSize, final int maxRows) throws Exception;

	/**
	 * 取记录数量
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param sql
	 * @param paramsValue
	 * @param isLastSql
	 * @param conn
	 * @param profile       数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @return
	 * @throws Exception
	 */
	public Long getCountBySql(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig, final String sql,
			final Object[] paramsValue, final boolean isLastSql, final QueryExecutorExtend extend,
			final Connection conn, final DBProfile profile) throws Exception;

	/**
	 * 获取单个对象
	 * 
	 * @param sqlToyContext
	 * @param entity
	 * @param onlySubTables
	 * @param cascadeTypes
	 * @param lockMode
	 * @param lockWaitTimeout
	 * @param conn
	 * @param profile         数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param tableName       分表场景对应取得的表名(无分表则当前表名)
	 * @return
	 * @throws Exception
	 */
	public Serializable load(final SqlToyContext sqlToyContext, final Serializable entity, final boolean onlySubTables,
			final List<Class> cascadeTypes, final LockMode lockMode, final int lockWaitTimeout, final Connection conn,
			final DBProfile profile, final String tableName, final Integer queryTimeout) throws Exception;

	/**
	 * 批量级联查询
	 * 
	 * @param sqlToyContext
	 * @param entities
	 * @param onlySubTables,
	 * @param cascadeTypes
	 * @param lockMode
	 * @param lockWaitTimeout
	 * @param conn
	 * @param profile         数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param tableName       分表场景对应取得的表名(无分表则当前表名)
	 * @param fetchSize
	 * @param maxRows
	 * @return
	 * @throws Exception
	 */
	public List<?> loadAll(final SqlToyContext sqlToyContext, List<?> entities, boolean onlySubTables,
			List<Class> cascadeTypes, LockMode lockMode, final int lockWaitTimeout, final Connection conn,
			final DBProfile profile, final String tableName, final int fetchSize, final int maxRows,
			final Integer queryTimeout) throws Exception;

	/**
	 * 保存单条记录
	 * 
	 * @param sqlToyContext
	 * @param entity
	 * @param conn
	 * @param profile       数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param tableName     分表场景对应取得的表名(无分表则当前表名)
	 * @return
	 * @throws Exception
	 */
	public Object save(final SqlToyContext sqlToyContext, final Serializable entity, final Connection conn,
			final DBProfile profile, final String tableName) throws Exception;

	/**
	 * 批量保存对象
	 * 
	 * @param sqlToyContext
	 * @param entities
	 * @param batchSize
	 * @param reflectPropsHandler 此参数已经无实际意义
	 * @param conn
	 * @param profile             数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param autoCommit
	 * @param tableName           分表场景对应取得的表名(无分表则当前表名)
	 * @return
	 * @throws Exception
	 */
	public Long saveAll(final SqlToyContext sqlToyContext, final List<?> entities, final int batchSize,
			final ReflectPropsHandler reflectPropsHandler, final Connection conn, final DBProfile profile,
			final Boolean autoCommit, final String tableName) throws Exception;

	/**
	 * 修改单个对象
	 * 
	 * @param sqlToyContext
	 * @param entity
	 * @param forceUpdateFields
	 * @param cascade
	 * @param forceCascadeClasses
	 * @param subTableForceUpdateProps
	 * @param conn
	 * @param profile                  数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param tableName                分表场景对应取得的表名(无分表则当前表名)
	 * @return
	 * @throws Exception
	 */
	public Long update(final SqlToyContext sqlToyContext, final Serializable entity, final String[] forceUpdateFields,
			final boolean cascade, final Class[] forceCascadeClasses,
			final HashMap<Class, String[]> subTableForceUpdateProps, final Connection conn, final DBProfile profile,
			final String tableName) throws Exception;

	/**
	 * 实现：1、锁查询；2、记录存在则修改；3、记录不存在则执行insert；4、返回修改或插入的记录信息
	 * 
	 * @param sqlToyContext
	 * @param entity
	 * @param updateRowHandler
	 * @param lockWaitTimeout  秒
	 * @param uniqueProps      唯一性pojo属性，为空默认为主键字段
	 * @param conn
	 * @param profile          数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param tableName
	 * @return
	 * @throws Exception
	 */
	public Serializable updateSaveFetch(final SqlToyContext sqlToyContext, final Serializable entity,
			final UpdateRowHandler updateRowHandler, final int lockWaitTimeout, final String[] uniqueProps,
			final Connection conn, final DBProfile profile, final String tableName) throws Exception;

	public Serializable updateSaveFetch(final SqlToyContext sqlToyContext, final Serializable entity,
			final UpdateRowCallback updateRowCallback, final int lockWaitTimeout, final String[] uniqueProps,
			final Connection conn, final DBProfile profile, final String tableName) throws Exception;

	/**
	 * 单实体锁查询：存在则修改并返回修改后的实体；不存在且 insertIfAbsent=false 时返回 null，不执行 insert。
	 * <p>
	 * 与上面的 updateSaveFetch 共享锁查询、代理更新、数据版本、公共字段处理，仅多一个 insertIfAbsent 开关。
	 * </p>
	 */
	default Serializable updateSaveFetch(final SqlToyContext sqlToyContext, final Serializable entity,
			final UpdateRowCallback updateRowCallback, final int lockWaitTimeout, final String[] uniqueProps,
			final Connection conn, final DBProfile profile, final String tableName, final boolean insertIfAbsent)
			throws Exception {
		// update 2026-11-22 insertIfAbsent=true 时回到既有8参重载:方言/第三方Dialect对8参方法(回调形态)
		// 的覆写继续生效(自定义主键回填、锁语义、不支持异常等),避免新增9参方法把既有覆写变成死代码;
		// 仅新增的"不存在不插入"(updateFetch,insertIfAbsent=false)语义走默认实现
		if (insertIfAbsent) {
			return updateSaveFetch(sqlToyContext, entity, updateRowCallback, lockWaitTimeout, uniqueProps, conn,
					profile, tableName);
		}
		return DefaultDialectUtils.updateSaveFetch(sqlToyContext, entity, null, updateRowCallback, uniqueProps, conn,
				profile, tableName, lockWaitTimeout, false);
	}

	/**
	 * 批量修改对象
	 * 
	 * @param sqlToyContext
	 * @param entities
	 * @param batchSize
	 * @param uniqueFields
	 * @param forceUpdateFields
	 * @param reflectPropsHandler 此参数已经无实际意义
	 * @param conn
	 * @param profile             数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param autoCommit
	 * @param tableName           分表场景对应取得的表名(无分表则当前表名)
	 * @return
	 * @throws Exception
	 */
	public Long updateAll(final SqlToyContext sqlToyContext, final List<?> entities, final int batchSize,
			final String[] uniqueFields, final String[] forceUpdateFields,
			final ReflectPropsHandler reflectPropsHandler, final Connection conn, final DBProfile profile,
			final Boolean autoCommit, final String tableName) throws Exception;

	/**
	 * 保存或修改单条记录
	 * 
	 * @param sqlToyContext
	 * @param entity
	 * @param forceUpdateFields
	 * @param conn
	 * @param profile           数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param autoCommit
	 * @param tableName         分表场景对应取得的表名(无分表则当前表名)
	 * @return
	 * @throws Exception
	 */
	public Long saveOrUpdate(final SqlToyContext sqlToyContext, final Serializable entity,
			final String[] forceUpdateFields, final Connection conn, final DBProfile profile, final Boolean autoCommit,
			final String tableName) throws Exception;

	/**
	 * update 2026-12-15 方言是否支持 saveOrUpdate(UPSERT)语义。
	 * <p>
	 * 默认支持。不支持 UPSERT、且不允许主键为空回退 save 的方言可覆写返回 false,
	 * 供 DialectFactory 在主键为空准备回退 save 前统一判断。内置方言目前均不覆写:时序库主键为空时照常
	 * 回退 save,主键缺项由各方言的 save 处理(时间为空自动填充当前时间、TAG 为空拒绝)。
	 * </p>
	 */
	default boolean supportsSaveOrUpdate() {
		return true;
	}

	/**
	 * update 2026-12-19 单条保存(save 与 saveOrUpdate 空主键回退)时,主键策略产号后主键仍为空是否拒绝执行。
	 * <p>
	 * 默认不拒绝(交由数据库主键约束处理)。不校验主键约束、会静默写入空主键记录的方言(当前 ClickHouse)应覆写返回
	 * true,供 DialectFactory 在执行 save 前统一判断,避免写入空主键记录。
	 * </p>
	 */
	default boolean rejectEmptyPKOnSave() {
		return false;
	}

	/**
	 * 批量保存或修改记录
	 * 
	 * @param sqlToyContext
	 * @param entities
	 * @param batchSize
	 * @param reflectPropsHandler 此参数已经无实际意义
	 * @param forceUpdateFields
	 * @param conn
	 * @param profile             数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param autoCommit
	 * @param tableName           分表场景对应取得的表名(无分表则当前表名)
	 * @return
	 * @throws Exception
	 */
	public Long saveOrUpdateAll(final SqlToyContext sqlToyContext, final List<?> entities, final int batchSize,
			final ReflectPropsHandler reflectPropsHandler, final String[] forceUpdateFields, final Connection conn,
			final DBProfile profile, final Boolean autoCommit, final String tableName) throws Exception;

	/**
	 * 批量保存,主键冲突的则忽视
	 * 
	 * @param sqlToyContext
	 * @param entities
	 * @param batchSize
	 * @param reflectPropsHandler 此参数已经无实际意义
	 * @param conn
	 * @param profile             数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param autoCommit
	 * @param tableName           分表场景对应取得的表名(无分表则当前表名)
	 * @return
	 * @throws Exception
	 */
	public Long saveAllIgnoreExist(final SqlToyContext sqlToyContext, final List<?> entities, final int batchSize,
			final ReflectPropsHandler reflectPropsHandler, final Connection conn, final DBProfile profile,
			final Boolean autoCommit, final String tableName) throws Exception;

	/**
	 * 删除单个对象
	 * 
	 * @param sqlToyContext
	 * @param entity
	 * @param conn
	 * @param profile       数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param tableName     分表场景对应取得的表名(无分表则当前表名)
	 * @return
	 * @throws Exception
	 */
	public Long delete(final SqlToyContext sqlToyContext, final Serializable entity, final Connection conn,
			final DBProfile profile, final String tableName) throws Exception;

	/**
	 * 批量删除对象
	 * 
	 * @param sqlToyContext
	 * @param entities
	 * @param batchSize
	 * @param conn
	 * @param profile       数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param autoCommit
	 * @param tableName     分表场景对应取得的表名(无分表则当前表名)
	 * @return
	 * @throws Exception
	 */
	public Long deleteAll(final SqlToyContext sqlToyContext, final List<?> entities, final int batchSize,
			final Connection conn, final DBProfile profile, final Boolean autoCommit, final String tableName)
			throws Exception;

	/**
	 * lock记录查询，并立即修改查询的结果反写到数据库
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param sql
	 * @param paramValues
	 * @param updateRowHandler
	 * @param conn
	 * @param profile          数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param lockMode
	 * @param lockWaitTimeout  秒
	 * @param fetchSize
	 * @param maxRows
	 * @return
	 * @throws Exception
	 */
	public QueryResult updateFetch(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig, final String sql,
			final Object[] paramValues, final UpdateRowHandler updateRowHandler, final Connection conn,
			final DBProfile profile, final LockMode lockMode, final int lockWaitTimeout, final int fetchSize,
			final int maxRows) throws Exception;

	/**
	 * 执行存储过程
	 * 
	 * @param sqlToyContext
	 * @param sqlToyConfig
	 * @param sql
	 * @param inParamsValue
	 * @param outParamsType
	 * @param moreResult
	 * @param conn
	 * @param profile       数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @param fetchSize
	 * @return
	 * @throws Exception
	 */
	public StoreResult executeStore(final SqlToyContext sqlToyContext, final SqlToyConfig sqlToyConfig,
			final String sql, final Object[] inParamsValue, final Integer[] outParamsType, final boolean moreResult,
			final Connection conn, final DBProfile profile, final int fetchSize, final Integer timeout)
			throws Exception;

	/**
	 * 获得表的字段信息
	 * 
	 * @param catalog
	 * @param schema
	 * @param tableName
	 * @param conn
	 * @param profile   数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @return
	 * @throws Exception
	 */
	public List<ColumnMeta> getTableColumns(final String catalog, final String schema, final String tableName,
			final Connection conn, final DBProfile profile) throws Exception;

	/**
	 * 获得数据库的表信息
	 * 
	 * @param catalog
	 * @param schema
	 * @param tableName
	 * @param conn
	 * @param profile   数据库连接特征档案(DBProfile,含dbType/dialect等连接事实)
	 * @return
	 * @throws Exception
	 */
	public List<TableMeta> getTables(final String catalog, final String schema, final String tableName,
			final Connection conn, final DBProfile profile) throws Exception;
}
