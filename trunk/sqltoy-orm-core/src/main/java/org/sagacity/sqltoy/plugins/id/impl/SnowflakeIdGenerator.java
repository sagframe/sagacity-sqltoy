package org.sagacity.sqltoy.plugins.id.impl;

import java.util.Date;

import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.plugins.id.IdGenerator;
import org.sagacity.sqltoy.utils.SnowflakeIdWorker;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;

/**
 * @project sagacity-sqltoy
 * @description 基于twitter的分布式自增ID生成策略
 * @author zhongxuchen
 * @version v1.0,Date:2017-03-21
 * @modify Date:2025-12-22 按照表名创建雪花算法实例
 */
public class SnowflakeIdGenerator implements IdGenerator {
	private static String DEFAULT_TABLE_NAME = "SQLTOY_SNOWFLAKE_GLOBAL_TABLE_NAME";

	private static IdGenerator me = new SnowflakeIdGenerator();

	private static volatile SnowflakeIdWorker idWorker = null;

	/**
	 * 双检锁获取雪花算法worker,避免多线程首次并发时重复创建与可见性问题
	 * 
	 * @return
	 */
	private static SnowflakeIdWorker getWorker() {
		if (null == idWorker) {
			synchronized (SnowflakeIdGenerator.class) {
				if (null == idWorker) {
					// 未显式配置 worker 时按 IP/属性懒推算,不占用 Context 首占权
					SqlToyConstants.ensureWorkerAndDataCenterId();
					idWorker = new SnowflakeIdWorker(SqlToyConstants.WORKER_ID, SqlToyConstants.DATA_CENTER_ID);
				}
			}
		}
		return idWorker;
	}

	/**
	 * 获取对象单例
	 * 
	 * @return
	 */
	public static IdGenerator getInstance() {
		return me;
	}

	/**
	 * 重置懒创建的 SnowflakeIdWorker:SqlToyContext 持有者 destroy /
	 * {@code setWorkerAndDataCenterId} 失败回滚常量后必须调用,否则常量已回到默认而生成器仍固化旧
	 * workerId
	 */
	public static void resetWorker() {
		synchronized (SnowflakeIdGenerator.class) {
			idWorker = null;
		}
	}

	/*
	 * (non-Javadoc)
	 * 
	 * @see org.sagacity.sqltoy.plugins.id.IdGenerator#getId(java.lang.String,
	 * java.lang.String, java.lang.Object[], int)
	 */
	@Override
	public Object getId(String tableName, String signature, String[] relatedColumns, Object[] relatedColValue,
			Date bizDate, String idJavaType, int length, int sequenceSize) {
		// 如果是多个应用，在一个节点服务器上(相同IP)，主键容易产生重复，要通过下面形式设置不同服务id
		// <32
		// java -Dsqltoy.snowflake.workerId=11
		// java -Dsqltoy.snowflake.dataCenterId=20
		String realTableName = StringUtil.ifBlank(tableName, DEFAULT_TABLE_NAME);
		return SqlUtil.convertIdValueType(getWorker().nextId(realTableName), idJavaType);
	}

	// 实例化时增加初始化，避免多线程并发问题
	@Override
	public void initialize(SqlToyContext sqlToyContext) throws Exception {
		getWorker();
	}

}
