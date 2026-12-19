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
import org.sagacity.sqltoy.config.annotation.Column;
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
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description Apache IoTDB 2.0 表模型(table model)方言。
 *
 *              <p>
 *              仅当 JDBC URL 带 {@code sql_dialect=table} 时自动识别(树模型与表模型共用
 *              {@code jdbc:iotdb:} 协议,树模型 SQL/建模语义不同,不纳入本方言支持范围):
 *              {@code jdbc:iotdb://127.0.0.1:6667/?sql_dialect=table}。
 *              <p>
 *              支持范围:
 *              <ul>
 *              <li><b>查询</b>:find/count/top/分页走通用路径;表模型分页语法为
 *              {@code OFFSET n LIMIT m}(OFFSET 在前),由 DefaultDialectUtils 按
 *              DBType.IOTDB 生成。IoTDB 2.0.11+ 支持无 FROM 查询,因此 @virtualTable()
 *              宏按剔除型处理;</li>
	 *              <li><b>对象插入</b>:save/saveAll 生成标准列清单 INSERT,要求目标表已经存在
	 *              (IoTDB 的 INSERT 不会自动建表);主键用 ASSIGN 策略,不要依赖自增/序列/主键回填;
	 *              单条 save 时时间列为空自动填充当前时间,TAG 主键列为空直接拒绝(数据库不拦截,
	 *              会写出 TAG 为 null 的记录);批量 saveAll 不做处理,须由业务赋值;</li>
 *              <li><b>对象加载</b>:load/loadAll 可按实体主键查询,但 IoTDB 设备由 TAG 组合
 *              唯一标识,实体 @Id 必须完整覆盖 time + 全部 TAG 列,否则可能读回同时间点的
 *              其它设备数据。</li>
 *              </ul>
 *              <p>
 *              引擎不提供的语义使用明确异常提示,避免静默错写:
 *              <ul>
 *              <li>表模型无关系库式多语句事务、无 SELECT ... FOR UPDATE 行锁,读操作忽略
 *              LockMode;框架内置事务入口 DBTransUtils.doTrans 会在执行回调前拒绝 IoTDB,
 *              外部事务管理器也无法让该库的多语句操作具备回滚语义;</li>
 *              <li>UPDATE 仅支持 ATTRIBUTE 列(WHERE 仅 TAG/ATTRIBUTE),无法映射通用实体
 *              update/updateAll,统一拒绝;</li>
 *              <li>无 UPSERT/MERGE、INSERT IGNORE、唯一约束、随机取数、存储过程;</li>
 *              <li>通用按主键 delete 可能只带 time 条件而跨设备误删,不启用,请用显式
 *              WHERE 的 DELETE SQL。</li>
 *              </ul>
 *              <p>
 *              JDBC 驱动(iotdb-jdbc 2.0.12)特性与适配:仅实现 prepareStatement(String);
 *              executeUpdate 成功恒返回0、executeBatch 返回 TSStatusCode;表模型 PreparedStatement
 *              以 SQL 首词判断查询,故 SQL 签名注释对 IoTDB 不生成;不支持
 *              current_timestamp/current_date/current_time,数据库时间填充用 now();
 *              实体时间按 JDBC Timestamp 毫秒精度绑定(已验证毫秒及同毫秒多设备读取,
 *              微秒/纳秒未验证)。
 *              自动建表/DDL 生成不在本方言范围内,表需预建;复杂写入请通过
 *              executeSql/XML 手写 IoTDB 表模型 SQL。
 *
	 * @author zhongxuchen
	 * @version v1.0,Date:2026-12-15
	 * @modify Date:2026-12-19,单条 save 主键缺项处理:时间为空自动填充当前时间,TAG 为空拒绝;
	 *         主键为空时 saveOrUpdate 恢复回退 save
	 */
@SuppressWarnings({ "rawtypes" })
public class IoTDBDialect extends DefaultDialect {

	protected final Logger logger = LoggerFactory.getLogger(IoTDBDialect.class);

	/**
	 * 表模型时间列固定名称
	 */
	private static final String TIME_COLUMN = "time";

	/**
	 * IoTDB 表模型无行级锁:忽略并告警,避免通用路径拼出 " for update" 坏 SQL
	 *
	 * @param lockMode 调用方请求的锁模式
	 * @param operate  操作名
	 * @return 恒为 null
	 */
	private LockMode ignoreLock(LockMode lockMode, String operate) {
		if (lockMode != null) {
			logger.warn("IoTDB 不支持行级锁,{} 忽略 LockMode={}(表模型无 SELECT ... FOR UPDATE)", operate, lockMode);
		}
		return null;
	}

	@Override
	public QueryResult findPageBySql(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig,
			QueryExecutor queryExecutor, DecryptHandler decryptHandler, Long pageNo, Integer pageSize, Connection conn,
			DBProfile profile, int fetchSize, int maxRows) throws Exception {
		// IoTDB 表模型的分页语法为 OFFSET n LIMIT m,语法差异由 DefaultDialectUtils 按
		// DBType.IOTDB 处理,此处保留覆盖用于说明方言边界
		return super.findPageBySql(sqlToyContext, sqlToyConfig, queryExecutor, decryptHandler, pageNo, pageSize, conn,
				profile, fetchSize, maxRows);
	}

	@Override
	public QueryResult findBySql(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig, String sql,
			Object[] paramsValue, QueryExecutorExtend queryExecutorExtend, DecryptHandler decryptHandler,
			Connection conn, LockMode lockMode, DBProfile profile, int fetchSize, int maxRows) throws Exception {
		// IoTDB 无行锁,忽略 lockMode 避免拼出 " for update"
		return super.findBySql(sqlToyContext, sqlToyConfig, sql, paramsValue, queryExecutorExtend, decryptHandler, conn,
				ignoreLock(lockMode, "findBySql"), profile, fetchSize, maxRows);
	}

	@Override
	public Serializable load(SqlToyContext sqlToyContext, Serializable entity, boolean onlySubTables,
			List<Class> cascadeTypes, LockMode lockMode, int lockWaitTimeout, Connection conn, DBProfile profile,
			String tableName, final Integer queryTimeout) throws Exception {
		return super.load(sqlToyContext, entity, onlySubTables, cascadeTypes, ignoreLock(lockMode, "load"),
				lockWaitTimeout, conn, profile, tableName, queryTimeout);
	}

	@Override
	public List<?> loadAll(SqlToyContext sqlToyContext, List<?> entities, boolean onlySubTables,
			List<Class> cascadeTypes, LockMode lockMode, final int lockWaitTimeout, Connection conn, DBProfile profile,
			String tableName, int fetchSize, int maxRows, final Integer queryTimeout) throws Exception {
		return super.loadAll(sqlToyContext, entities, onlySubTables, cascadeTypes, ignoreLock(lockMode, "loadAll"),
				lockWaitTimeout, conn, profile, tableName, fetchSize, maxRows, queryTimeout);
	}

	/**
	 * 表模型列清单 INSERT:表须预先存在(INSERT 不自动建表),主键须 ASSIGN 策略。
	 * <p>
	 * update 2026-12-19 写入前先处理主键缺项:时间列为空自动填充当前时间,TAG 列为空拒绝
	 * (见 {@link #fillEmptyTimeAndValidateTags});仅单条 save 处理,批量 saveAll 不处理。
	 * </p>
	 */
	@Override
	public Object save(SqlToyContext sqlToyContext, Serializable entity, Connection conn, DBProfile profile,
			String tableName) throws Exception {
		fillEmptyTimeAndValidateTags(sqlToyContext, entity);
		return super.save(sqlToyContext, entity, conn, profile, tableName);
	}

	/**
	 * update 2026-12-19 主键缺项处理(时序库口径,与 TDengine 一致):时间列(time)为空自动填充当前时间;
	 * 任一 TAG 列为空直接拒绝——IoTDB 对缺 TAG 的 INSERT 不报错(实测会写出 device_id 为 null 的记录),
	 * 设备标识没有合理默认值,必须在执行前拦下。仅处理单条 save(saveOrUpdate 空主键回退亦经此入口)。
	 *
	 * @param sqlToyContext
	 * @param entity
	 * @return 是否填充了时间列
	 */
	public boolean fillEmptyTimeAndValidateTags(SqlToyContext sqlToyContext, Serializable entity) {
		EntityMeta entityMeta = sqlToyContext.getEntityMeta(entity.getClass());
		String[] ids = entityMeta.getIdArray();
		if (ids == null) {
			return false;
		}
		boolean filled = false;
		for (String id : ids) {
			// 已有值的主键列不处理
			if (BeanUtil.getProperty(entity, id) != null) {
				continue;
			}
			Field field = DialectUtils.getDeclaredField(entity.getClass(), id);
			Column column = field == null ? null : field.getAnnotation(Column.class);
			String columnName = (column == null || StringUtil.isBlank(column.name())) ? id : column.name();
			// 表模型时间列固定为 time,其余主键列即 TAG 列
			if (!TIME_COLUMN.equalsIgnoreCase(columnName)) {
				throw new UnsupportedOperationException("IoTDB 表模型主键 TAG 列[" + columnName
						+ "]为空,无法定位设备,不会执行 save(数据库不拦截,会写出 TAG 为 null 的记录);请先对 TAG 列赋值!");
			}
			Object value = DialectUtils.currentTimeForFieldType(field == null ? null : field.getType());
			if (value == null) {
				logger.warn("IoTDB 时间列[{}]不是 Date/Timestamp/LocalDateTime 时间类型,为空时不自动填充,请显式赋值!",
						columnName);
				continue;
			}
			BeanUtil.setProperty(entity, id, value);
			filled = true;
		}
		return filled;
	}

	@Override
	public Long saveAll(SqlToyContext sqlToyContext, List<?> entities, int batchSize,
			ReflectPropsHandler reflectPropsHandler, Connection conn, DBProfile profile, Boolean autoCommit,
			String tableName) throws Exception {
		return super.saveAll(sqlToyContext, entities, batchSize, reflectPropsHandler, conn, profile, autoCommit,
				tableName);
	}

	@Override
	public boolean isUnique(SqlToyContext sqlToyContext, Serializable entity, String[] paramsNamed, Connection conn,
			DBProfile profile, String tableName, final Integer queryTimeout) {
		throw new UnsupportedOperationException(
				"IoTDB 表模型没有唯一约束/唯一键语义(TAG 决定设备、相同 TAG+时间戳重复 INSERT 为覆盖写),isUnique 不适用;请通过查询判断重复!");
	}

	@Override
	public QueryResult getRandomResult(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig,
			QueryExecutor queryExecutor, DecryptHandler decryptHandler, Long totalCount, Long randomCount,
			Connection conn, DBProfile profile, int fetchSize, int maxRows) throws Exception {
		throw new UnsupportedOperationException("IoTDB 不支持 order by rand() 随机取数,getRandomResult 不适用;请改用带 ORDER BY 的 LIMIT 查询!");
	}

	@Override
	public Long update(SqlToyContext sqlToyContext, Serializable entity, String[] forceUpdateFields, boolean cascade,
			Class[] forceCascadeClass, HashMap<Class, String[]> subTableForceUpdateProps, Connection conn,
			DBProfile profile, String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"IoTDB 表模型仅支持 UPDATE ATTRIBUTE 列(WHERE 仅 TAG/ATTRIBUTE),无法映射通用实体更新;请用 executeSql/XML 手写 UPDATE 或按相同 TAG+时间戳重新 INSERT!");
	}

	@Override
	public Long updateAll(SqlToyContext sqlToyContext, List<?> entities, int batchSize, String[] uniqueFields,
			String[] forceUpdateFields, ReflectPropsHandler reflectPropsHandler, Connection conn, DBProfile profile,
			Boolean autoCommit, String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"IoTDB 表模型仅支持 UPDATE ATTRIBUTE 列(WHERE 仅 TAG/ATTRIBUTE),无法映射通用批量更新;请用 executeSql/XML 手写 UPDATE 或按相同 TAG+时间戳重新 INSERT!");
	}

	@Override
	public Serializable updateSaveFetch(SqlToyContext sqlToyContext, Serializable entity,
			UpdateRowHandler updateRowHandler, int lockWaitTimeout, String[] uniqueProps, Connection conn,
			DBProfile profile, String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"IoTDB 无行级锁且仅支持 ATTRIBUTE 更新,updateSaveFetch/updateFetch 不适用;请用 SQL 手写编辑流程!");
	}

	@Override
	public Serializable updateSaveFetch(SqlToyContext sqlToyContext, Serializable entity,
			UpdateRowCallback updateRowCallback, int lockWaitTimeout, String[] uniqueProps, Connection conn,
			DBProfile profile, String tableName, boolean insertIfAbsent) throws Exception {
		throw new UnsupportedOperationException("IoTDB 无行级锁且仅支持 ATTRIBUTE 更新,"
				+ (insertIfAbsent ? "updateSaveFetch" : "updateFetch") + " 不适用;请用 SQL 手写编辑流程!");
	}

	// update 2026-12-19 不覆写 supportsSaveOrUpdate()(默认支持):表模型虽无 UPSERT,但主键为空时 saveOrUpdate
	// 回退 save,由 save 统一处理主键缺项(时间为空自动填充、TAG 为空拒绝),主键非空仍由下方 saveOrUpdate 拒绝

	@Override
	public Long saveOrUpdate(SqlToyContext sqlToyContext, Serializable entity, String[] forceUpdateFields,
			Connection conn, DBProfile profile, Boolean autoCommit, String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"IoTDB 表模型无 UPSERT/MERGE 语义(相同 TAG+时间戳重复 INSERT 即覆盖写),saveOrUpdate 不适用;请用 save 或手写 SQL!");
	}

	@Override
	public Long saveOrUpdateAll(SqlToyContext sqlToyContext, List<?> entities, int batchSize,
			ReflectPropsHandler reflectPropsHandler, String[] forceUpdateFields, Connection conn, DBProfile profile,
			Boolean autoCommit, String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"IoTDB 表模型无 UPSERT/MERGE 语义(相同 TAG+时间戳重复 INSERT 即覆盖写),saveOrUpdateAll 不适用;请用 saveAll 或手写 SQL!");
	}

	@Override
	public Long saveAllIgnoreExist(SqlToyContext sqlToyContext, List<?> entities, int batchSize,
			ReflectPropsHandler reflectPropsHandler, Connection conn, DBProfile profile, Boolean autoCommit,
			String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"IoTDB 表模型无 INSERT IGNORE/ON CONFLICT 语义(相同 TAG+时间戳重复 INSERT 即覆盖写),saveAllIgnoreExist 不适用!");
	}

	@Override
	public Long delete(SqlToyContext sqlToyContext, Serializable entity, Connection conn, DBProfile profile,
			String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"为避免通用主键删除只带 time 条件而跨设备误删,IoTDB 表模型不启用按主键 delete;请用显式 WHERE 的 DELETE SQL!");
	}

	@Override
	public Long deleteAll(SqlToyContext sqlToyContext, List<?> entities, int batchSize, Connection conn,
			DBProfile profile, Boolean autoCommit, String tableName) throws Exception {
		throw new UnsupportedOperationException(
				"为避免通用主键删除只带 time 条件而跨设备误删,IoTDB 表模型不启用按主键 deleteAll;请用显式 WHERE 的 DELETE SQL!");
	}

	@Override
	public QueryResult updateFetch(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig, String sql,
			Object[] paramValues, UpdateRowHandler updateRowHandler, Connection conn, DBProfile profile,
			LockMode lockMode, int lockWaitTimeout, int fetchSize, int maxRows) throws Exception {
		throw new UnsupportedOperationException("IoTDB 无行级锁且 UPDATE 仅支持 ATTRIBUTE 列,updateFetch 不适用!");
	}

	@Override
	public StoreResult executeStore(SqlToyContext sqlToyContext, SqlToyConfig sqlToyConfig, String sql,
			Object[] inParamsValue, Integer[] outParamsType, final boolean moreResult, Connection conn,
			DBProfile profile, int fetchSize, final Integer timeout) throws Exception {
		throw new UnsupportedOperationException("IoTDB 无存储过程,executeStore 不适用!");
	}
}
