package org.sagacity.sqltoy.plugins.ddl;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

import javax.sql.DataSource;

import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.callback.DataSourceCallbackHandler;
import org.sagacity.sqltoy.config.EntityManager;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.TableMeta;
import org.sagacity.sqltoy.plugins.ddl.impl.DefaultDDLGenerator;
import org.sagacity.sqltoy.plugins.ddl.impl.H2DDLGenerator;
import org.sagacity.sqltoy.plugins.ddl.impl.MySqlDDLGenerator;
import org.sagacity.sqltoy.plugins.ddl.impl.OracleDDLGenerator;
import org.sagacity.sqltoy.plugins.ddl.impl.PostgreSqlDDLGenerator;
import org.sagacity.sqltoy.plugins.ddl.impl.SqlServerDDLGenerator;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;
import org.sagacity.sqltoy.utils.FileUtil;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 数据库表脚本创建、更新等操作
 * @author zhongxuchen
 * @version v1.0,Date:2023-07-13
 * @modify Date:2023-07-13, 修改说明
 */
public class DDLFactory {
	/**
	 * 定义日志
	 */
	private final static Logger logger = LoggerFactory.getLogger(DDLFactory.class);

	private static String NEWLINE = "\r\n";

	static DialectDDLGenerator getGenerator(Integer dbType) {
		if (dbType == null) {
			return new DefaultDDLGenerator();
		}
		DialectDDLGenerator generator = null;
		switch (dbType) {
		case DBType.MYSQL:
		case DBType.MYSQL57:
			// update 2026-10-13
			// 补TIDB(mysql协议,DDL语法与mysql同构;真库实测mysql-full.sql全兼容含TO_DAYS分区):原落default的DefaultDDLGenerator,
			// 任何DDL生成调用直接抛"DDL generation is not implemented for this dialect"
		case DBType.TIDB: {
			generator = new MySqlDDLGenerator();
			break;
		}
		case DBType.DORIS: {
			generator = new org.sagacity.sqltoy.plugins.ddl.impl.DorisDDLGenerator();
			break;
		}
		case DBType.STARROCKS: {
			generator = new org.sagacity.sqltoy.plugins.ddl.impl.StarRocksDDLGenerator();
			break;
		}
		case DBType.CLICKHOUSE: {
			generator = new org.sagacity.sqltoy.plugins.ddl.impl.ClickHouseDDLGenerator();
			break;
		}
		case DBType.GAUSSDB:
		case DBType.MOGDB:
		case DBType.OSCAR:
		case DBType.STARDB:
		case DBType.OPENGAUSS:
		case DBType.VASTBASE:
			// update 2026-9-14
			// 补KINGBASE(KingbaseES基于PG):原落入default的DefaultDDLGenerator,任何DDL生成调用直接抛"DDL
			// generation is not implemented for this dialect"
		case DBType.KINGBASE:
		case DBType.HIGHGO:
		case DBType.POSTGRESQL:
		case DBType.POSTGRESQL14: {
			generator = new PostgreSqlDDLGenerator();
			break;
		}
		case DBType.ORACLE:
		case DBType.ORACLE11:
		case DBType.DM:
			// OceanBase 的 oceanbase 方言继承 OracleDialect,DDL 走 Oracle 生成器
		case DBType.OCEANBASE: {
			generator = new OracleDDLGenerator();
			break;
		}
		case DBType.SQLSERVER: {
			generator = new SqlServerDDLGenerator();
			break;
		}
		case DBType.H2: {
			generator = new H2DDLGenerator();
			break;
		}
		case DBType.DB2: {
			generator = new org.sagacity.sqltoy.plugins.ddl.impl.DB2DDLGenerator();
			break;
		}
		case DBType.HANA: {
			generator = new org.sagacity.sqltoy.plugins.ddl.impl.HanaDDLGenerator();
			break;
		}
		case DBType.SQLITE: {
			generator = new org.sagacity.sqltoy.plugins.ddl.impl.SQLiteDDLGenerator();
			break;
		}
		default:
			generator = new DefaultDDLGenerator();
		}
		return generator;
	}

	public static void createSqlFile(String[] scanPackages, String saveFile, Integer dbType, String schema,
			DialectDDLGenerator dialectDDLGenerator) throws Exception {
		createSqlFile(scanPackages, saveFile, null, dbType, schema, dialectDDLGenerator);
	}

	/**
	 * 提供动态根据POJO产生数据库表创建的脚本文件
	 * 
	 * @param scanPackages
	 * @param saveFile
	 * @param upperOrLower        upper|lower
	 * @param dbType
	 * @param schema              针对sqlserver一般需要提供
	 * @param dialectDDLGenerator 自己指定ddl创建器
	 * @throws Exception
	 */
	public static void createSqlFile(String[] scanPackages, String saveFile, String upperOrLower, Integer dbType,
			String schema, DialectDDLGenerator dialectDDLGenerator) throws Exception {
		EntityManager entityManager = new EntityManager();
		entityManager.setPackagesToScan(scanPackages);
		entityManager.initialize(null);
		ConcurrentHashMap<String, EntityMeta> entitysMetaMap = entityManager.getAllEntities();
		if (entitysMetaMap == null || entitysMetaMap.isEmpty()) {
			logger.warn("no entity classes were scanned, please check whether scanPackages is correct!");
			return;
		}
		List<EntityMeta> allTableEntities = DDLUtils.sortTables(entitysMetaMap);
		List<TableMeta> tableMetas = new ArrayList<>();
		for (EntityMeta entityMeta : allTableEntities) {
			tableMetas.add(DDLUtils.wrapTableMeta(entityMeta, dbType));
		}
		// 写文件
		if (!tableMetas.isEmpty()) {
			DialectDDLGenerator generator = (dialectDDLGenerator == null) ? getGenerator(dbType) : dialectDDLGenerator;
			// 先删除文件
			FileUtil.delFile(saveFile);
			// sqlserver从2017开始支持;符号
			String splitSign = ";";
			int index = 0;
			String tableSql;
			logger.debug("total:[{}] entity objects need to generate create table statements!", tableMetas.size());
			for (TableMeta tableMeta : tableMetas) {
				logger.debug("begin generate table:[{}] ddl sql!", tableMeta.getTableName());
				tableSql = generator.createTableSql(tableMeta, schema, upperOrLower, dbType);
				if (tableSql != null && !tableSql.equals("")) {
					if (index > 0) {
						tableSql = splitSign.concat(NEWLINE).concat(NEWLINE).concat(tableSql);
					}
					FileUtil.appendFileByStream(saveFile, tableSql);
					index++;
				}
			}
		}
	}

	/**
	 * 动态向数据库创建表结构
	 * 
	 * @param sqlToyContext
	 * @param entitysMetaMap
	 * @param dataSource
	 */
	public static void createDDL(SqlToyContext sqlToyContext, ConcurrentHashMap<String, EntityMeta> entitysMetaMap,
			DataSource dataSource) {
		if (entitysMetaMap == null || entitysMetaMap.isEmpty()) {
			return;
		}
		try {
			List<EntityMeta> allTableEntities = DDLUtils.sortTables(entitysMetaMap);
			final String upperOrLower = sqlToyContext.getDdlLowerOrUpper();
			// oracle 是否接受一次调用发送多条语句:本次建表内探测一次后复用(同一数据源)
			final OracleMultiStatementProbe oracleProbe = new OracleMultiStatementProbe();
			for (EntityMeta entityMeta : allTableEntities) {
				DataSourceUtils.processDataSource(sqlToyContext, dataSource, new DataSourceCallbackHandler() {
					@Override
					public void doConnection(Connection conn, DBProfile profile) throws Exception {
						Integer dbType = profile.getDbType();
						String dialect = profile.getDialect();
						// 判断表是否已经存在
						String tableName = getTable(conn, entityMeta, upperOrLower);
						// 增加一次判断
						if (tableName == null && upperOrLower == null) {
							if (entityMeta.getTableName().toUpperCase(Locale.ROOT).equals(entityMeta.getTableName())) {
								tableName = getTable(conn, entityMeta, "lower");
							} else if (entityMeta.getTableName().toLowerCase(Locale.ROOT)
									.equals(entityMeta.getTableName())) {
								tableName = getTable(conn, entityMeta, "upper");
							}
						}
						// 数据库不存在当前表，则进行创建
						if (tableName == null) {
							TableMeta tableMeta = DDLUtils.wrapTableMeta(entityMeta, dbType);
							logger.debug("start creating the table structure for table:[{}]!",
									tableMeta.getTableName());
							DialectDDLGenerator dialectDDLGenerator = (sqlToyContext.getDialectDDLGenerator() == null)
									? getGenerator(dbType)
									: sqlToyContext.getDialectDDLGenerator();
							String createSql = dialectDDLGenerator.createTableSql(tableMeta, conn.getSchema(),
									upperOrLower, dbType);
							try {
								if (createSql != null && !createSql.equals("")) {
									// update 2026-12-05 保留字引用符转换跳过字符串字面量(DDLUtils.convertReservedWords):整段DDL直接经
									// convertSql会把与保留字同名的字面量改成标识符——sqlserver扩展属性的列名参数N'comment'被改成
									// N[comment]致整批语法错,列注释/默认值里的同类字面量同样被改写;注解预引用的保留字列名([comment]等)
									// 仍按方言转换。转换已在此完成,执行时不再重复处理
									String realSql = DDLUtils.convertReservedWords(createSql, dbType);
									// update 2026-12-05 Oracle 26ai 起一次调用不再接受分号分隔的多条语句(ORA-03405),而建表DDL(建表;注释;索引;
									// 外键)是整串发送:服务器拒绝时按顶层分号拆成单条依次执行,首条失败即停(与整串发送时服务端顺序执行、
									// 遇错即止一致)。接受的(23ai 及以前)仍走原有整串路径
									if ((DBType.ORACLE == dbType || DBType.ORACLE11 == dbType) && realSql.indexOf(';') != -1
											&& oracleProbe.rejects(conn)) {
										for (String statement : DDLUtils.splitTopLevelStatements(realSql)) {
											SqlUtil.executeSql(null, statement, null, null, conn, profile, null, false);
										}
									} else {
										SqlUtil.executeSql(null, realSql, null, null, conn, profile, null, false);
									}
								}
							} catch (Exception e) {
								logger.warn(
										"for example: table already exists error, you can try the config:spring.sqltoy.ddlLowerOrUpper=upper|lower!");
								logger.error("doConnection method execution failed", e);
							}
						} else {
							logger.debug("table:[{}] already exists in the database!", tableName);
						}
					}
				});
			}
		} catch (Exception e) {
			logger.error("doConnection method execution failed", e);
		}
	}

	/**
	 * Oracle 是否接受一次调用发送分号分隔的多条语句。26ai 起服务端不再接受(ORA-03405: End of query reached,
	 * oerr 给出的处置即 Include only one SQL statement at a time)。以一条无害的双语句探测并缓存结果(单线程使用,
	 * 每次建表一个实例):接受的走原有整串路径,行为零变化;探测因其它原因失败时同样按拆分执行,逐条执行与整串等价
	 */
	private static class OracleMultiStatementProbe {
		private Boolean accepted;

		/**
		 * @param conn 建表所用连接(仅首次调用时探测)
		 * @return true表示服务器拒绝多语句,建表DDL须拆成单条执行
		 */
		boolean rejects(Connection conn) {
			if (accepted == null) {
				try (Statement st = conn.createStatement()) {
					st.execute("select 1 from dual; select 1 from dual");
					accepted = Boolean.TRUE;
				} catch (Exception e) {
					accepted = Boolean.FALSE;
					logger.info("sqltoy: oracle server rejects multi-statement execution, the create table ddl "
							+ "will be executed statement by statement!");
				}
			}
			return !accepted.booleanValue();
		}
	}

	private static String getTable(Connection conn, EntityMeta entityMeta, String upperOrLower) throws Exception {
		// 判断表是否已经存在
		ResultSet rs = null;
		String tableName = null;
		try {
			rs = conn.getMetaData().getTables(conn.getCatalog(),
					(entityMeta.getSchema() == null) ? conn.getSchema()
							: StringUtil.toLowerOrUpper(entityMeta.getSchema(), upperOrLower),
					StringUtil.toLowerOrUpper(entityMeta.getTableName(), upperOrLower), new String[] { "TABLE" });
			while (rs.next()) {
				tableName = rs.getString("TABLE_NAME");
				break;
			}
		} catch (Exception e) {
			logger.warn("exception occurred while checking table existence, the table may not exist: {}",
					e.getMessage());
		} finally {
			if (rs != null) {
				rs.close();
				rs = null;
			}
		}
		return tableName;
	}
}