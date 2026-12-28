package org.sagacity.sqltoy.dialect.impl;

import java.io.Serializable;
import java.lang.reflect.Field;
import java.sql.Connection;
import java.util.HashMap;
import java.util.List;

import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.callback.DecryptHandler;
import org.sagacity.sqltoy.callback.ReflectPropsHandler;
import org.sagacity.sqltoy.callback.UpdateRowCallback;
import org.sagacity.sqltoy.callback.UpdateRowHandler;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.dialect.utils.DialectUtils;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.LockMode;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.model.StoreResult;
import org.sagacity.sqltoy.model.inner.QueryExecutorExtend;
import org.sagacity.sqltoy.utils.BeanUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description TDengine IoT 物联网时序数据库方言。
 *
 *              <p>
 *              支持范围(基于 TDengine 3.3.6.x + taos-jdbcdriver 3.3.0 实测验证):
 *              <ul>
 *              <li><b>查询</b>:findBySql/findPageBySql/findTopBySql/getRandomResult/getCountBySql/load/loadAll
 *              均委托 DefaultDialect 走通用路径,实测可用——分页 {@code limit ? offset ?}、
 *              {@code count(1)}、随机查询 {@code order by rand()} TDengine 3.x
 *              均支持。</li>
 *              <li><b>对象插入</b>:save/saveAll 生成标准单表列清单 insert,写已存在子表/普通表可用。
 *              时序库典型的“自动建子表 +
 *              标签”写入({@code insert into :tb using 超表 tags(...) values(...)})
 *              与多表批量,经 sql xml 命名参数 + executeSql/batchUpdate 透传即可,实测全链路打通 (:tb
 *              经命名参数转 ? 后由 JDBC 驱动正确绑定表名,支持 addBatch 跨子表自动建表)。</li>
 *              </ul>
 *
 *              <p>
 *              使用约束:
 *              <ul>
 *              <li>实体主键必须是时间戳列且用 <b>ASSIGN</b> 策略——TDengine 无自增/序列,
 *              {@code getGeneratedKeys} 不支持(实测报 "this operation is NOT
 *              supported")。</li>
 *              <li>单条 save(saveOrUpdate 空主键回退亦同)时主键为空会自动填充当前时间(按主键字段类型
 *              Date/Timestamp/LocalDateTime,取系统时钟最高精度——通常微秒,毫秒库自动截断,微秒库实测
 *              保留;Date 类型上限为毫秒);批量 saveAll 不填充,多条同时间会相互覆盖,须由调用方显式赋值。</li>
 *              <li><b>服务端时区必须与 JVM 时区对齐</b>——REST 驱动(jdbc:TAOS-RS)按 JVM 时区把
 *              Timestamp 渲染成 SQL 文本,服务端按自身时区解析,两端不一致时存入时刻整体偏移(实测差 8 小时,显式赋值与
 *              自动填充同样受影响;读回为绝对毫秒值故仍显示偏移后的时刻)。taos-jdbcdriver 3.3.0 的 URL 参数 tz
 *              实测对此无效;根治办法是让服务端时区与 JVM 一致:容器部署加 TZ 环境变量或 taos.cfg 配 timezone(如
 *              Asia/Shanghai)后重启,实测偏移归零。</li>
 *              <li>子表名(:tb)由驱动内联进 SQL,务必在 service 层做白名单校验防注入。</li>
 *              </ul>
 *
 *              <p>
 *              以下操作为 <b>TDengine 引擎本身不具备</b>的语义(非框架缺陷),统一抛明确异常说明原因与替代方案: UPDATE
 *              语句、行级锁(SELECT ... FOR UPDATE)、存储过程、saveOrUpdate/UPSERT、INSERT
 *              IGNORE。 时序库为追加写(append-only)模型:数据更新以“相同时间戳重新 INSERT 覆盖”实现(3.x
 *              为列级合并), 数据过期用库级 KEEP 策略,删除用 DELETE(主要按时间范围)或 sql xml 手写。
 *
 * @author zhongxuchen
 * @version v1.0,Date:2022-09-13
 * @modify Date:2026-10-28,依据 TDengine 3.3.6.x 实测厘清支持边界:查询/对象插入可用,
 *         读操作忽略行锁,不支持操作改为 TDengine 具体原因说明(原为通用未支持文案)
 * @modify Date:2026-12-19,单条 save 主键(主时间戳)为空时自动填充当前时间;使用约束补充服务端与 JVM
 *         时区对齐要求(REST 驱动 URL 参数 tz 实测无效,taos.cfg timezone 或容器 TZ 对齐后偏移归零)
 */
@SuppressWarnings({ "rawtypes" })
public class TDengineDialect extends DefaultDialect {

	/**
	 * 定义日志
	 */
	protected final Logger logger = LoggerFactory.getLogger(TDengineDialect.class);

	/**
	 * TDengine 无行级锁(实测 SELECT ... FOR UPDATE 报 syntax error near "for update", code
	 * 9728)。 读操作忽略锁模式并告警,避免 DefaultDialect 拼出 " for update" 坏 SQL;时序库读取本就无需加锁。
	 *
	 * @param lockMode 调用方请求的锁模式(null 表示未请求锁)
	 * @param operate  操作名(用于日志)
	 * @return 恒为 null,即按无锁执行
	 */
	private LockMode ignoreLock(LockMode lockMode, String operate) {
		if (lockMode != null) {
			logger.warn("TDengine does not support row locks; {} ignores LockMode={} (time-series reads need no lock)",
					operate, lockMode);
		}
		return null;
	}

	@Override
	public boolean isUnique(SqlToyContext sqlToyContext, Serializable entity, String[] paramsNamed, Connection conn,
			DBProfile profile, String tableName, final Integer queryTimeout) {
		// TDengine 以时间戳为主键、重复时间戳为覆盖写,无关系库的唯一约束校验语义
		throw new UnsupportedOperationException(
				"TDengine has no unique-constraint semantics (the timestamp is the primary key, duplicate timestamps overwrite); isUnique is not supported!");
	}

	@Override
	public QueryResult getRandomResult(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig,
			QueryExecutor queryExecutor, DecryptHandler decryptHandler, Long totalCount, Long randomCount,
			Connection conn, DBProfile profile, int fetchSize, int maxRows) throws Exception {
		// 实测 TDengine 3.x 支持 order by rand(),通用路径可用
		return super.getRandomResult(sqlToyContext, sqlToyConfig, queryExecutor, decryptHandler, totalCount,
				randomCount, conn, profile, fetchSize, maxRows);
	}

	@Override
	public QueryResult findPageBySql(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig,
			QueryExecutor queryExecutor, DecryptHandler decryptHandler, Long pageNo, Integer pageSize, Connection conn,
			DBProfile profile, int fetchSize, int maxRows) throws Exception {
		// 实测 TDengine 支持 limit ? offset ?,通用分页路径可用
		return super.findPageBySql(sqlToyContext, sqlToyConfig, queryExecutor, decryptHandler, pageNo, pageSize, conn,
				profile, fetchSize, maxRows);
	}

	@Override
	public QueryResult findTopBySql(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig, QueryExecutor queryExecutor,
			DecryptHandler decryptHandler, Integer topSize, Connection conn, DBProfile profile, int fetchSize,
			int maxRows) throws Exception {
		return super.findTopBySql(sqlToyContext, sqlToyConfig, queryExecutor, decryptHandler, topSize, conn, profile,
				fetchSize, maxRows);
	}

	@Override
	public QueryResult findBySql(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig, String sql,
			Object[] paramsValue, QueryExecutorExtend queryExecutorExtend, DecryptHandler decryptHandler,
			Connection conn, LockMode lockMode, DBProfile profile, int fetchSize, int maxRows) throws Exception {
		// TDengine 无行锁,忽略 lockMode 避免拼出 " for update" 坏 SQL
		return super.findBySql(sqlToyContext, sqlToyConfig, sql, paramsValue, queryExecutorExtend, decryptHandler, conn,
				ignoreLock(lockMode, "findBySql"), profile, fetchSize, maxRows);
	}

	@Override
	public Long getCountBySql(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig, String sql, Object[] paramsValue,
			boolean isLastSql, final QueryExecutorExtend extend, Connection conn, DBProfile profile) throws Exception {
		// 实测 TDengine 3.x 支持 count(1),通用 count 路径可用
		return super.getCountBySql(sqlToyContext, sqlToyConfig, sql, paramsValue, isLastSql, extend, conn, profile);
	}

	@Override
	public Serializable load(SqlToyContext sqlToyContext, Serializable entity, boolean onlySubTables,
			List<Class> cascadeTypes, LockMode lockMode, int lockWaitTimeout, Connection conn, DBProfile profile,
			String tableName, final Integer queryTimeout) throws Exception {
		// TDengine 无行锁,忽略 lockMode
		return super.load(sqlToyContext, entity, onlySubTables, cascadeTypes, ignoreLock(lockMode, "load"),
				lockWaitTimeout, conn, profile, tableName, queryTimeout);
	}

	@Override
	public List<?> loadAll(SqlToyContext sqlToyContext, List<?> entities, boolean onlySubTables,
			List<Class> cascadeTypes, LockMode lockMode, final int lockWaitTimeout, Connection conn, DBProfile profile,
			String tableName, int fetchSize, int maxRows, final Integer queryTimeout) throws Exception {
		// TDengine 无行锁,忽略 lockMode
		return super.loadAll(sqlToyContext, entities, onlySubTables, cascadeTypes, ignoreLock(lockMode, "loadAll"),
				lockWaitTimeout, conn, profile, tableName, fetchSize, maxRows, queryTimeout);
	}

	/**
	 * 标准单表列清单 insert,写已存在子表/普通表可用;主键须为 ASSIGN 时间戳策略。
	 * <p>
	 * update 2026-12-19 主键(主时间戳)为空时自动填充当前时间后再走通用插入。TDengine 主键即首列时间戳且不允许为空, 此前为空直接
	 * insert 会被数据库拒绝(0x216: Primary timestamp column should not be null)。 仅处理单条
	 * save(saveOrUpdate 空主键回退亦经此入口);批量 saveAll 不做填充——同批多条取同一时间会相互覆盖, 须由调用方显式赋值。
	 * </p>
	 */
	@Override
	public Object save(SqlToyContext sqlToyContext, Serializable entity, Connection conn, DBProfile profile,
			String tableName) throws Exception {
		fillEmptyPKWithCurrentTime(sqlToyContext, entity);
		return super.save(sqlToyContext, entity, conn, profile, tableName);
	}

	@Override
	public Long saveAll(SqlToyContext sqlToyContext, List<?> entities, int batchSize,
			ReflectPropsHandler reflectPropsHandler, Connection conn, DBProfile profile, Boolean autoCommit,
			String tableName) throws Exception {
		return super.saveAll(sqlToyContext, entities, batchSize, reflectPropsHandler, conn, profile, autoCommit,
				tableName);
	}

	@Override
	public Long update(SqlToyContext sqlToyContext, Serializable entity, String[] forceUpdateFields, boolean cascade,
			Class[] forceCascadeClass, HashMap<Class, String[]> subTableForceUpdateProps, Connection conn,
			DBProfile profile, String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"TDengine has no UPDATE statement (append-only time-series model); to update, re-INSERT with the same timestamp to overwrite (column merge in 3.x)!");
	}

	@Override
	public Serializable updateSaveFetch(SqlToyContext sqlToyContext, Serializable entity,
			UpdateRowHandler updateRowHandler, int lockWaitTimeout, String[] uniqueProps, Connection conn,
			DBProfile profile, String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"TDengine has no UPDATE statement and no row locks; updateSaveFetch is not supported; to update, re-INSERT with the same timestamp to overwrite!");
	}

	@Override
	public Serializable updateSaveFetch(SqlToyContext sqlToyContext, Serializable entity,
			UpdateRowCallback updateRowCallback, int lockWaitTimeout, String[] uniqueProps, Connection conn,
			DBProfile profile, String tableName, boolean insertIfAbsent) throws Exception {
		// update 2026-11-22 按实际调用方给出方法名(updateSaveFetch 也经本9参方法分派,原先一律报updateFetch)
		throw new UnsupportedOperationException("TDengine has no UPDATE statement and no row locks, "
				+ (insertIfAbsent ? "updateSaveFetch" : "updateFetch")
				+ " is not supported; to update, re-INSERT with the same timestamp to overwrite!");
	}

	@Override
	public Long updateAll(SqlToyContext sqlToyContext, List<?> entities, int batchSize, String[] uniqueFields,
			String[] forceUpdateFields, ReflectPropsHandler reflectPropsHandler, Connection conn, DBProfile profile,
			Boolean autoCommit, String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"TDengine has no UPDATE statement (append-only time-series model); to update, re-INSERT with the same timestamp to overwrite (column merge in 3.x)!");
	}

	/**
	 * 主键为空时按主键字段的 Java 类型用当前时间填充
	 *
	 * @param sqlToyContext
	 * @param entity
	 * @return 是否发生了填充(无主键、联合主键、主键已有值或主键字段不是 Date/Timestamp/LocalDateTime 时不处理)
	 */
	public boolean fillEmptyPKWithCurrentTime(SqlToyContext sqlToyContext, Serializable entity) {
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(entity.getClass());
		String[] ids = entityMeta.getIdArray();
		// 仅处理单主键,且当前确实为空
		if (ids == null || ids.length != 1 || BeanUtil.getProperty(entity, ids[0]) != null) {
			return false;
		}
		Field field = DialectUtils.getDeclaredField(entity.getClass(), ids[0]);
		Object value = DialectUtils.currentTimeForFieldType(field == null ? null : field.getType());
		if (value == null) {
			logger.warn(
					"TDengine primary key field [{}] is not a Date/Timestamp/LocalDateTime type; an empty primary key is not auto-filled, please assign it explicitly!",
					ids[0]);
			return false;
		}
		BeanUtil.setProperty(entity, ids[0], value);
		return true;
	}

	// update 2026-12-19 不覆写 supportsSaveOrUpdate()(默认支持):TDengine 虽无 UPSERT,
	// 但主键为空时 saveOrUpdate 回退 save 并自动填充主时间戳(见上方 save),主键非空仍由下方 saveOrUpdate 拒绝

	@Override
	public Long saveOrUpdate(SqlToyContext sqlToyContext, Serializable entity, String[] forceUpdateFields,
			Connection conn, DBProfile profile, Boolean autoCommit, String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"TDengine has no UPDATE/UPSERT statement; saveOrUpdate is not supported; to overwrite, re-INSERT with the same timestamp!");
	}

	@Override
	public Long saveOrUpdateAll(SqlToyContext sqlToyContext, List<?> entities, int batchSize,
			ReflectPropsHandler reflectPropsHandler, String[] forceUpdateFields, Connection conn, DBProfile profile,
			Boolean autoCommit, String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"TDengine has no UPDATE/UPSERT statement; saveOrUpdateAll is not supported; to overwrite, re-INSERT with the same timestamp!");
	}

	@Override
	public Long saveAllIgnoreExist(SqlToyContext sqlToyContext, List<?> entities, int batchSize,
			ReflectPropsHandler reflectPropsHandler, Connection conn, DBProfile profile, Boolean autoCommit,
			String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"TDengine has no INSERT IGNORE/ON CONFLICT semantics (duplicate timestamps overwrite); saveAllIgnoreExist is not supported!");
	}

	@Override
	public Long delete(SqlToyContext sqlToyContext, Serializable entity, Connection conn, DBProfile profile,
			String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"TDengine 3.x supports DELETE (mainly by time range) but ORM key-based delete is not enabled; for data expiry prefer the database-level KEEP policy, or hand-write DELETE in sql xml!");
	}

	@Override
	public Long deleteAll(SqlToyContext sqlToyContext, List<?> entities, int batchSize, Connection conn,
			DBProfile profile, Boolean autoCommit, String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"TDengine 3.x supports DELETE (mainly by time range) but ORM batch key-based deleteAll is not enabled; for data expiry prefer the database-level KEEP policy, or hand-write DELETE in sql xml!");
	}

	@Override
	public QueryResult updateFetch(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig, String sql,
			Object[] paramValues, UpdateRowHandler updateRowHandler, Connection conn, DBProfile profile,
			LockMode lockMode, int lockWaitTimeout, int fetchSize, int maxRows) throws Exception {
		throw new UnsupportedOperationException(
				"TDengine has no UPDATE statement and no row locks (SELECT ... FOR UPDATE errors); updateFetch is not supported!");
	}

	@Override
	public StoreResult executeStore(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig, String sql,
			Object[] inParamsValue, Integer[] outParamsType, final boolean moreResult, Connection conn,
			DBProfile profile, int fetchSize, final Integer timeout) throws Exception {
		throw new UnsupportedOperationException("TDengine has no stored procedures; executeStore is not supported!");
	}

}
