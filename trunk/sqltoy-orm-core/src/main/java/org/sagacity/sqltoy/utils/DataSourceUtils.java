package org.sagacity.sqltoy.utils;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import javax.sql.DataSource;

import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.SqlToyThreadDataHolder;
import org.sagacity.sqltoy.callback.DataSourceCallbackHandler;
import org.sagacity.sqltoy.config.model.CaseType;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @author zhongxuchen
 * @version v1.0,Date:2015-03-03
 * @project sagacity-sqltoy
 * @description 提供统一的dataSource管理
 * @modify Date:2020-06-10 剔除mssql2008,hana,增加tidb、guassdb、oceanbase、dm数据库方言的支持
 * @modify Date:2022-08-29 增加h2数据库的支持
 * @modify Date:2022-09-29 getDialect(DataSource)和getDBType(DataSource)
 *         增加缓存机制，避免获取connection来判断
 */
public class DataSourceUtils {
	/**
	 * 定义日志
	 */
	protected final static Logger logger = LoggerFactory.getLogger(DataSourceUtils.class);

	private DataSourceUtils() {

	}

	// 存放数据库方言(dataSource.toString(),dialect)
	public static ConcurrentHashMap<String, String> DBDialectMap = new ConcurrentHashMap<String, String>();
	// 存放数据库方言类型(dataSource.toString(),dbType)
	public static ConcurrentHashMap<String, Integer> DBTypeMap = new ConcurrentHashMap<String, Integer>();
	public static ConcurrentHashMap<String, Integer> DBNameTypeMap = new ConcurrentHashMap<String, Integer>();
	public static IgnoreKeyCaseMap<String, String> dialectMap = new IgnoreKeyCaseMap<String, String>();

	// 以DataSource对象为key的dbType/方言缓存:身份语义避免hashCode碰撞互串,
	// weak引用使动态数据源被替换后旧条目可随GC回收,不再永久持有失效数据源
	private static final Map<DataSource, Integer> dataSourceDbTypeCache = Collections
			.synchronizedMap(new WeakHashMap<DataSource, Integer>());
	private static final Map<DataSource, String> dataSourceDialectCache = Collections
			.synchronizedMap(new WeakHashMap<DataSource, String>());

	/**
	 * 数据库方言定义
	 */
	public static final class Dialect {
		// oracle12c+
		public final static String ORACLE = "oracle";

		// oracle11g
		public final static String ORACLE11 = "oracle11";
		// 10.x
		public final static String DB2 = "db2";

		// sqlserver2016或以上版本
		public final static String SQLSERVER = "sqlserver";
		public final static String MSSQL = "mssql";

		// mysql的三个变种，5.6版本或以上
		public final static String MYSQL = "mysql";
		public final static String MYSQL57 = "mysql57";
		public final static String INNOSQL = "innosql";
		public final static String MARIADB = "mariadb";
		public final static String DORIS = "doris";
		public final static String STARROCKS = "starrocks";

		// 9.5+ 开始
		public final static String POSTGRESQL = "postgresql";
		// postgresql 的常用别名(与 mssql 之于 sqlserver 同口径):用于方言识别与 include 变体命名兼容
		public final static String POSTGRES = "postgres";
		public final static String PGSQL = "pgsql";
		// public final static String POSTGRESQL15 = "postgresql15";
		public final static String POSTGRESQL14 = "postgresql14";
		public final static String GREENPLUM = "greenplum";
		// 神通数据库
		public final static String OSCAR = "oscar";

		// 华为gaussdb(源于postgresql)未验证
		public final static String GAUSSDB = "gaussdb";

		// 3.0以上版本
		public final static String SQLITE = "sqlite";

		// mongodb
		public final static String MONGO = "mongo";

		// elasticsearch
		public final static String ES = "elastic";

		// 19.x版本
		public final static String CLICKHOUSE = "clickhouse";

		// 阿里 oceanbase(未验证)
		public final static String OCEANBASE = "oceanbase";

		// tidb(语法遵循mysql)
		public final static String TIDB = "tidb";

		// 达梦数据库(dm8验证)
		public final static String DM = "dm";

		// 人大金仓数据库
		public final static String KINGBASE = "kingbase";
		public final static String IMPALA = "impala";
		public final static String TDENGINE = "tdengine";
		// update 2026-12-15 IoTDB 2.0 表模型(JDBC URL 必须携带 sql_dialect=table)
		public final static String IOTDB = "iotdb";

		// h2
		public final static String H2 = "h2";

		// mogdb
		public final static String MOGDB = "mogdb";
		// 海量数据库(opengauss)
		public final static String VASTBASE = "vastbase";
		public final static String OPENGAUSS = "opengauss";
		public final static String STARDB = "stardb";
		// SAP HANA 2.0(驱动产品名上报HDB,URL schema为jdbc:sap:)
		public final static String HANA = "hana";
		// update 2026-10-11 瀚高数据库(PG12内核+oracle兼容层)
		public final static String HIGHGO = "highgo";
		public final static String UNDEFINE = "undefine";
	}

	/*
	 * 数据库类型数字标识
	 */
	public static final class DBType {
		// 未定义未识别
		public final static int UNDEFINE = 0;
		// 12c+
		public final static int ORACLE = 10;
		// 11g
		public final static int ORACLE11 = 11;
		// 10.x版本
		public final static int DB2 = 20;
		// 2017及以上版本
		public final static int SQLSERVER = 30;
		public final static int MYSQL = 40;
		public final static int MYSQL57 = 42;
		public final static int DORIS = 46;
		public final static int STARROCKS = 47;

		// update 2026-7-30 默认15+版本(postgresql默认按15+版本,postgresql14 承接<=14的老版本)
		public final static int POSTGRESQL = 50;
		// public final static int POSTGRESQL15 = 51;
		public final static int POSTGRESQL14 = 52;

		// clickhouse
		public final static int CLICKHOUSE = 60;

		// gaussdb
		public final static int GAUSSDB = 70;
		// sqlite
		public final static int SQLITE = 80;
		// tidb
		public final static int TIDB = 90;
		// 阿里oceanbase
		public final static int OCEANBASE = 100;
		// 达梦
		public final static int DM = 110;

		// 人大金仓数据库
		public final static int KINGBASE = 120;
		public final static int MONGO = 130;
		public final static int ES = 140;
		public final static int TDENGINE = 150;
		public final static int IMPALA = 160;
		// h2
		public final static int H2 = 170;
		public final static int OSCAR = 180;

		// MOGDB 基于openGauss开发。
		public final static int MOGDB = 190;
		public final static int VASTBASE = 200;
		public final static int OPENGAUSS = 210;
		public final static int STARDB = 220;
		// SAP HANA 2.0
		public final static int HANA = 230;
		public final static int HIGHGO = 240;
		// Apache IoTDB 2.0 表模型
		public final static int IOTDB = 250;
	}

	static {
		initialize();
	}

	public static void initialize() {
		DBNameTypeMap.put(Dialect.DB2, DBType.DB2);
		DBNameTypeMap.put(Dialect.ORACLE, DBType.ORACLE);
		DBNameTypeMap.put(Dialect.ORACLE11, DBType.ORACLE11);
		DBNameTypeMap.put(Dialect.SQLSERVER, DBType.SQLSERVER);
		DBNameTypeMap.put(Dialect.MSSQL, DBType.SQLSERVER);

		DBNameTypeMap.put(Dialect.MYSQL, DBType.MYSQL);
		DBNameTypeMap.put(Dialect.MYSQL57, DBType.MYSQL57);
		// mariaDB的方言以mysql为基准
		DBNameTypeMap.put(Dialect.MARIADB, DBType.MYSQL);
		DBNameTypeMap.put(Dialect.INNOSQL, DBType.MYSQL);
		DBNameTypeMap.put(Dialect.POSTGRESQL, DBType.POSTGRESQL);
		// postgres/pgsql 别名归 postgresql 家族(与 mssql→sqlserver、mariadb→mysql 同口径),
		// 使 getDBType("postgres"/"pgsql") 可识别,且 include 方言变体判定(DIALECTS)天然覆盖
		// frag_postgres/frag_pgsql 命名
		DBNameTypeMap.put(Dialect.POSTGRES, DBType.POSTGRESQL);
		DBNameTypeMap.put(Dialect.PGSQL, DBType.POSTGRESQL);
		// DBNameTypeMap.put(Dialect.POSTGRESQL15, DBType.POSTGRESQL15);
		DBNameTypeMap.put(Dialect.POSTGRESQL14, DBType.POSTGRESQL14);
		DBNameTypeMap.put(Dialect.GREENPLUM, DBType.POSTGRESQL);
		DBNameTypeMap.put(Dialect.GAUSSDB, DBType.GAUSSDB);
		// 20240702 增加对mogdb的支持
		DBNameTypeMap.put(Dialect.MOGDB, DBType.MOGDB);
		DBNameTypeMap.put(Dialect.OPENGAUSS, DBType.OPENGAUSS);
		DBNameTypeMap.put(Dialect.STARDB, DBType.STARDB);
		DBNameTypeMap.put(Dialect.MONGO, DBType.MONGO);
		DBNameTypeMap.put(Dialect.ES, DBType.ES);
		DBNameTypeMap.put(Dialect.SQLITE, DBType.SQLITE);
		DBNameTypeMap.put(Dialect.CLICKHOUSE, DBType.CLICKHOUSE);
		DBNameTypeMap.put(Dialect.OCEANBASE, DBType.OCEANBASE);
		// 2020-6-5 增加对达梦数据库的支持
		DBNameTypeMap.put(Dialect.DM, DBType.DM);
		// 2020-8-14 增加对人大金仓数据库支持
		DBNameTypeMap.put(Dialect.KINGBASE, DBType.KINGBASE);
		// 2020-6-7 启动增加对tidb的支持
		DBNameTypeMap.put(Dialect.TIDB, DBType.TIDB);
		DBNameTypeMap.put(Dialect.TDENGINE, DBType.TDENGINE);
		DBNameTypeMap.put(Dialect.IOTDB, DBType.IOTDB);
		DBNameTypeMap.put(Dialect.IMPALA, DBType.IMPALA);

		// 20220829 增加对h2的支持
		DBNameTypeMap.put(Dialect.H2, DBType.H2);
		DBNameTypeMap.put(Dialect.OSCAR, DBType.OSCAR);
		DBNameTypeMap.put(Dialect.VASTBASE, DBType.VASTBASE);
		DBNameTypeMap.put(Dialect.DORIS, DBType.DORIS);
		DBNameTypeMap.put(Dialect.STARROCKS, DBType.STARROCKS);
		// 2026-9-11 增加对SAP HANA的支持
		DBNameTypeMap.put(Dialect.HANA, DBType.HANA);
		// update 2026-10-11 瀚高数据库
		DBNameTypeMap.put(Dialect.HIGHGO, DBType.HIGHGO);

		// 默认设置oscar、vastbase数据库用gaussdb方言来实现
		// dialectMap.put(Dialect.OSCAR, Dialect.OPENGAUSS);
		DBNameTypeMap.put(Dialect.UNDEFINE, DBType.UNDEFINE);
	}

	/**
	 * @param dbType
	 * @return 获取数据库类型名称
	 */
	public static String getDialect(Integer dbType) {
		switch (dbType) {
		case DBType.MYSQL: {
			return Dialect.MYSQL;
		}
		case DBType.MYSQL57: {
			return Dialect.MYSQL57;
		}
		case DBType.ORACLE: {
			return Dialect.ORACLE;
		}
		case DBType.POSTGRESQL: {
			return Dialect.POSTGRESQL;
		}
		case DBType.POSTGRESQL14: {
			return Dialect.POSTGRESQL14;
		}
		case DBType.SQLSERVER: {
			return Dialect.SQLSERVER;
		}
		case DBType.DB2: {
			return Dialect.DB2;
		}
		case DBType.OCEANBASE: {
			return Dialect.OCEANBASE;
		}
		case DBType.GAUSSDB: {
			return Dialect.GAUSSDB;
		}
		case DBType.MOGDB: {
			return Dialect.MOGDB;
		}
		case DBType.STARDB: {
			return Dialect.STARDB;
		}
		case DBType.OPENGAUSS: {
			return Dialect.OPENGAUSS;
		}
		case DBType.CLICKHOUSE: {
			return Dialect.CLICKHOUSE;
		}
		case DBType.SQLITE: {
			return Dialect.SQLITE;
		}
		case DBType.TIDB: {
			return Dialect.TIDB;
		}
		case DBType.DM: {
			return Dialect.DM;
		}
		// 修复遗漏:kingbase的dbType映射成方言常量,避免退化为undefine导致方言变体sql失效
		case DBType.KINGBASE: {
			return Dialect.KINGBASE;
		}
		case DBType.ORACLE11: {
			return Dialect.ORACLE11;
		}
		case DBType.ES: {
			return Dialect.ES;
		}
		case DBType.MONGO: {
			return Dialect.MONGO;
		}
		case DBType.IMPALA: {
			return Dialect.IMPALA;
		}
		case DBType.TDENGINE: {
			return Dialect.TDENGINE;
		}
		case DBType.IOTDB: {
			return Dialect.IOTDB;
		}
		case DBType.H2: {
			return Dialect.H2;
		}
		case DBType.OSCAR: {
			return Dialect.OSCAR;
		}
		case DBType.VASTBASE: {
			return Dialect.VASTBASE;
		}
		case DBType.DORIS: {
			return Dialect.DORIS;
		}
		case DBType.STARROCKS: {
			return Dialect.STARROCKS;
		}
		case DBType.HANA: {
			return Dialect.HANA;
		}
		case DBType.HIGHGO: {
			return Dialect.HIGHGO;
		}
		default:
			return Dialect.UNDEFINE;
		}
	}

	/**
	 * @param conn
	 * @return 获取数据库批量sql语句的分割符号
	 */
	public static String getDatabaseSqlSplitSign(Connection conn) {
		try {
			int dbType = getDBType(conn);
			return getDatabaseSqlSplitSign(dbType);
		} catch (Exception e) {
			logger.error("getDatabaseSqlSplitSign method execution failed", e);
		}
		return ";";
	}

	/**
	 * sqlserver批量脚本通过go进行分割(前后带空格)
	 */
	public static final String SQLSERVER_SPLIT_SIGN = " go ";

	public static String getDatabaseSqlSplitSign(int dbType) {
		// sqlserver
		if (dbType == DBType.SQLSERVER) {
			return SQLSERVER_SPLIT_SIGN;
		}
		return ";";
	}

	/**
	 * @param conn
	 * @return
	 * @throws SQLException 获取数据库类型
	 */
	public static String getCurrentDBDialect(final Connection conn) throws SQLException {
		// update 2026-9-6 委托DBProfile统筹缓存(以URL为key,dialect/dbType等一次解析);
		// 原始匹配逻辑(产品名+URL特征+dialectMap映射)提炼为resolveDialectByMeta,供getDBProfile
		// 未命中解析时调用,避免委托形成循环;dialectMap自定义映射自首次解析起冻结(与getDBType既有
		// 缓存行为一致),需热生效可显式配置dialect
		return getDBProfile(conn).getDialect();
	}

	/**
	 * update 2026-9-6
	 * 方言原始匹配(仅getDBProfile解析链内部使用):产品名匹配+URL特征优先+dialectMap自定义映射,无缓存实时
	 */
	private static String resolveDialectByMeta(final Connection conn) throws SQLException {
		String dilectName = Dialect.UNDEFINE;
		// 从hashMap中获取
		if (null != conn) {
			// update 2026-9-5 URL schema特征优先:openGauss系驱动上报ProductName=PostgreSQL,
			// 特征命中以识别名替代产品名走后续匹配(识别名恰含方言关键字,自然命中对应分支;
			// 尾部dialectMap自定义映射对URL识别结果同样生效,尊重用户显式配置)
			String urlDialect = getDBDialectByUrl(conn);
			String dbDialect;
			if (urlDialect != null) {
				dbDialect = urlDialect;
			} else {
				String productName = conn.getMetaData().getDatabaseProductName();
				// 个别第三方驱动getDatabaseProductName可能返回null,按未识别处理,避免replaceAll抛NPE
				if (productName == null) {
					return dilectName;
				}
				// 剔除空白
				dbDialect = productName.replaceAll("\\s+", "");
			}
			// update 2026-12-15 IoTDB 表模型:树模型与表模型共用 jdbc:iotdb: 且产品名相同,
			// 仅当 JDBC URL 带 sql_dialect=table 时才自动命中表模型方言;树模型或无法确认模式时
			// 保持未识别,避免把表模型方言(分页/写入边界)误套到树模型;可通过 dialectMap 或显式 dialect 指定
			if (Dialect.IOTDB.equals(urlDialect)) {
				dilectName = Dialect.IOTDB;
			}
			// oracle
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.ORACLE) != -1) {
				dilectName = Dialect.ORACLE;
			} // mysql以及mysql的分支数据库
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.MYSQL) != -1
					|| StringUtil.indexOfIgnoreCase(dbDialect, Dialect.MARIADB) != -1
					|| StringUtil.indexOfIgnoreCase(dbDialect, Dialect.INNOSQL) != -1) {
				dilectName = Dialect.MYSQL;
				// update 2026-9-6 StarRocks/Doris的current_version()引擎探测上移至getDBProfile统一处理
				// (探测属档案属性解析,随URL_PROFILE_CACHE每URL缓存一次),本方法保持纯产品名+URL特征的实时语义
			} // doris
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.DORIS) != -1) {
				dilectName = Dialect.DORIS;
			} else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.STARROCKS) != -1) {
				dilectName = Dialect.STARROCKS;
			}
			// postgresql
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.POSTGRESQL) != -1) {
				dilectName = Dialect.POSTGRESQL;
			} // sqlserver,只支持2012或以上版本
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.SQLSERVER) != -1
					|| StringUtil.indexOfIgnoreCase(dbDialect, "mssql") != -1
					|| StringUtil.indexOfIgnoreCase(dbDialect, "microsoftsqlserver") != -1) {
				dilectName = Dialect.SQLSERVER;
			} // db2
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.DB2) != -1) {
				dilectName = Dialect.DB2;
			} // clickhouse
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.CLICKHOUSE) != -1) {
				dilectName = Dialect.CLICKHOUSE;
			} // OCEANBASE
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.OCEANBASE) != -1) {
				dilectName = Dialect.OCEANBASE;
			} // opengauss
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.OPENGAUSS) != -1) {
				dilectName = Dialect.OPENGAUSS;
			}
			// GAUSSDB
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.GAUSSDB) != -1
					|| "zenith".equalsIgnoreCase(dbDialect)) {
				dilectName = Dialect.GAUSSDB;
			} // MOGDB
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.MOGDB) != -1) {
				dilectName = Dialect.MOGDB;
			} else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.STARDB) != -1) {
				dilectName = Dialect.STARDB;
			} else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.SQLITE) != -1) {
				dilectName = Dialect.SQLITE;
			} // dm
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.DM) != -1) {
				dilectName = Dialect.DM;
			} // TIDB
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.TIDB) != -1) {
				dilectName = Dialect.TIDB;
			} // 2022-12-14 验证
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.TDENGINE) != -1) {
				dilectName = Dialect.TDENGINE;
			} else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.KINGBASE) != -1) {
				dilectName = Dialect.KINGBASE;
			} else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.GREENPLUM) != -1) {
				dilectName = Dialect.POSTGRESQL;
			} else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.IMPALA) != -1) {
				dilectName = Dialect.IMPALA;
			} // elasticsearch
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.ES) != -1) {
				dilectName = Dialect.ES;
			} // 20220829 h2
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.H2) != -1) {
				dilectName = Dialect.H2;
			} else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.OSCAR) != -1) {
				dilectName = Dialect.OSCAR;
			} else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.VASTBASE) != -1) {
				dilectName = Dialect.VASTBASE;
			} // SAP HANA 2.2026-9-11 驱动getDatabaseProductName()上报"HDB"(不含hana字样),
				// URL特征jdbc:sap:已在getDBDialectByUrl优先命中,此处按产品名兜底
			else if (StringUtil.indexOfIgnoreCase(dbDialect, Dialect.HIGHGO) != -1) {
				dilectName = Dialect.HIGHGO;
				// SAP HANA 2.2026-9-11 驱动getDatabaseProductName()上报"HDB"(不含hana字样),
				// URL特征jdbc:sap:已在getDBDialectByUrl优先命中,此处按产品名兜底
			} else if (StringUtil.indexOfIgnoreCase(dbDialect, "hdb") != -1
					|| StringUtil.indexOfIgnoreCase(dbDialect, Dialect.HANA) != -1) {
				dilectName = Dialect.HANA;
			} else if (!dialectMap.isEmpty()) {
				// 针对框架未支持的数据库，通过dialectMap的key进行匹配;
				// IgnoreKeyCaseMap基于ConcurrentHashMap,entrySet迭代顺序不确定,
				// 按key长度降序(最长优先)遍历,保证产品名同时命中多个key时结果稳定且取最具体匹配
				List<Map.Entry<String, String>> dialectEntries = new ArrayList<Map.Entry<String, String>>(
						dialectMap.entrySet());
				dialectEntries.sort((one, two) -> two.getKey().length() - one.getKey().length());
				for (Map.Entry<String, String> entry : dialectEntries) {
					if (StringUtil.indexOfIgnoreCase(dbDialect, entry.getKey()) != -1) {
						dilectName = entry.getValue().toLowerCase(Locale.ROOT);
						break;
					}
				}
			}
		}
		// 存在数据库方言映射，将类似oscar数据库映射成oracle执行
		if (dialectMap.containsKey(dilectName)) {
			dilectName = dialectMap.get(dilectName).toLowerCase(Locale.ROOT);
		}
		return dilectName;
	}

	/**
	 * @param conn
	 * @return
	 * @throws SQLException 获取当前数据库的版本
	 */
	private static int getDBVersion(final Connection conn) throws SQLException {
		// -1表示版本不确定
		int result = -1;
		// 部分数据库驱动还不支持此方法
		try {
			result = conn.getMetaData().getDatabaseMajorVersion();
		} catch (Exception e) {
			// ignore,部分数据库驱动还不支持此方法
		}
		return result;
	}

	/**
	 * update 2026-9-10 db2的GSE空间扩展schema探测(随URL档案每URL一次):12.1起内置空间引擎与 db2gse
	 * GSE扩展可并存
	 * (实测12.1.5容器GSE仍启用、12.1.2容器仅内置),且内置ST_GEOMETRY与db2gse.ST_GEOMETRY为不同UDT
	 * (函数产物与列类型错配报-408),geometry参数化包装须按GSE存在性分派db2gse前缀或内置非限定形态;
	 * 非db2为null;探测异常按版本回落:11.5及以下仅GSE(无内置空间引擎)偏TRUE保GSE形态,12.1起内置可用偏FALSE
	 * (避免无GSE却误选db2gse前缀致-408),版本未知(-1)回落GSE默认(保持11.5既有行为),并打 warn 带完整堆栈。
	 * 原probeSqlServerJsonType服务器级json类型探测已移除:merge/insert-ignore统一裸?+coalesce形态,
	 * 对原生json列与nvarchar承载列双兼容,不再依赖服务器级探测
	 */
	private static Boolean probeDB2GseSchema(final Connection conn, int dbType, int majorVersion) {
		if (dbType != DBType.DB2) {
			return null;
		}
		try (Statement st = conn.createStatement();
				ResultSet rs = st.executeQuery("select 1 from syscat.schemata where schemaname='DB2GSE'")) {
			return rs.next() ? Boolean.TRUE : Boolean.FALSE;
		} catch (Exception e) {
			// 探测瞬时失败:回落方向随版本。11.5及以下仅GSE(无内置空间引擎)→偏TRUE保GSE形态(修复永久缓存FALSE
			// 致11.5空间写入持续报-440的回归);12.1起内置可用→偏FALSE(避免无GSE误用db2gse致-408);
			// 版本未知(-1)回落GSE默认,保持"默认GSE形态(保持11.5既有行为)"的分派优先级
			boolean fallbackGse = majorVersion < 12;
			logger.warn("failed to probe DB2 GSE schema (DB2GSE), fallback by version(major={}): treat as {}",
					majorVersion, fallbackGse ? "present(GSE form)" : "absent(built-in form)", e);
			return fallbackGse ? Boolean.TRUE : Boolean.FALSE;
		}
	}

	/**
	 * update 2026-9-5 JDBC URL
	 * schema特征与方言识别名的映射:openGauss/MOGDB/VASTBASE/STARDB等国产PG系内核的
	 * getDatabaseProductName()误报为PostgreSQL(openGauss
	 * 5.0.0实测上报PostgreSQL/9.2.4),仅靠产品名 会被误判为postgresql方言,而其saveOrUpdate生成的 ON
	 * CONFLICT语法在这些内核默认不解析; JDBC
	 * URL的schema段(jdbc:opengauss:等)由驱动忠实保留,特征命中以识别名参与后续方言匹配 (含dialectMap自定义映射)
	 */
	private static final Map<String, String> URL_SCHEMA_DIALECT = new HashMap<>();
	static {
		URL_SCHEMA_DIALECT.put("opengauss", Dialect.OPENGAUSS);
		URL_SCHEMA_DIALECT.put("mogdb", Dialect.MOGDB);
		URL_SCHEMA_DIALECT.put("vastbase", Dialect.VASTBASE);
		URL_SCHEMA_DIALECT.put("stardb", Dialect.STARDB);
		URL_SCHEMA_DIALECT.put("gaussdb", Dialect.GAUSSDB);
		// update 2026-10-11 瀚高官方驱动URL形态jdbc:highgo://
		URL_SCHEMA_DIALECT.put("highgo", Dialect.HIGHGO);
		// update 2026-9-6
		// DM驱动compatibleMode=oracle时ProductName伪装成Oracle(实测被误判为oracle方言走
		// Oracle11gDialect,identity列生成nvl(?,null)赋值形态报-2723),URL特征优先纠正
		// (与openGauss伪装PostgreSQL同构场景)
		URL_SCHEMA_DIALECT.put("dm", Dialect.DM);
		// update 2026-9-6 oceanbase的ProductName为"MySQL
		// 5.7.25-OceanBase_CE..."(mysql分支在产品名判定链中
		// 先命中被误判mysql方言,ob4.3无string_to_vector等mysql9函数),URL特征jdbc:oceanbase://优先纠正
		URL_SCHEMA_DIALECT.put("oceanbase", Dialect.OCEANBASE);
		// update 2026-9-11 SAP HANA的URL schema为jdbc:sap:(产品名HDB不含hana字样,URL特征优先命中)
		URL_SCHEMA_DIALECT.put("sap", Dialect.HANA);
		// update 2026-9-17
		// StarRocks原生驱动(starrocks-connector-j,com.starrocks.jdbc.Driver)的
		// URL schema为jdbc:starrocks:(FE的9030 MySQL协议端口),产品名依旧伪装MySQL,URL特征优先
		// 直命中starrocks方言;resolveDialect的引擎探测仅对mysql方言触发,URL命中后自动跳过
		URL_SCHEMA_DIALECT.put("starrocks", Dialect.STARROCKS);
		// 金仓(kingbase)URL
		// schema带产品代际号(jdbc:kingbase8:,老驱动jdbc:kingbase:,未来可能kingbase9等),
		// 精确表难以穷举版本号,统一在getDBDialectByUrl按"kingbase"前缀兜底识别,不在此逐版本登记
	}

	/**
	 * @param conn
	 * @return URL schema特征命中的方言识别名,未命中或获取URL失败返回null
	 */
	private static String getDBDialectByUrl(final Connection conn) {
		try {
			String jdbcUrl = conn.getMetaData().getURL();
			if (jdbcUrl != null && jdbcUrl.startsWith("jdbc:")) {
				int schemaEnd = jdbcUrl.indexOf(':', 5);
				if (schemaEnd > 5) {
					String schema = jdbcUrl.substring(5, schemaEnd).toLowerCase(Locale.ROOT);
					// update 2026-12-15 IoTDB:表模型要求 URL 带 sql_dialect=table,未带参数不自动识别
					if ("iotdb".equals(schema)) {
						return isIoTDBTableMode(jdbcUrl) ? Dialect.IOTDB : null;
					}
					String dialect = URL_SCHEMA_DIALECT.get(schema);
					if (dialect != null) {
						return dialect;
					}
					// update 2026-12-08 金仓驱动为PG系魔改,个别版本/兼容模式getDatabaseProductName()
					// 伪装PostgreSQL,仅靠产品名会被误判postgresql(与openGauss同构场景),URL特征优先纠正;
					// schema带产品代际号(kingbase8/kingbase9...),精确表难穷举,按kingbase前缀兜底覆盖各代际
					if (schema.startsWith("kingbase")) {
						return Dialect.KINGBASE;
					}
				}
			}
		} catch (Exception e) {
			// 部分驱动或连接代理场景获取url失败,回退产品名探测
		}
		return null;
	}

	/**
	 * update 2026-12-15 判断 IoTDB JDBC URL 是否显式声明表模型(sql_dialect=table): 树模型与表模型共用
	 * jdbc:iotdb: 协议,仅表模型有完整的表/列语义可供 ORM 方言使用; 按 URL 查询参数完整匹配参数名与值,避免把
	 * sql_dialect=tableX 或其它参数值误判为表模型
	 *
	 * @param jdbcUrl JDBC URL
	 * @return true 表示表模型
	 */
	private static boolean isIoTDBTableMode(String jdbcUrl) {
		String lowerUrl = jdbcUrl.toLowerCase(Locale.ROOT);
		int index = lowerUrl.indexOf("sql_dialect=table");
		if (index < 0) {
			return false;
		}
		int end = index + "sql_dialect=table".length();
		boolean before = index == 0 || lowerUrl.charAt(index - 1) == '?' || lowerUrl.charAt(index - 1) == '&';
		boolean after = end == lowerUrl.length() || lowerUrl.charAt(end) == '&' || lowerUrl.charAt(end) == '#';
		return before && after;
	}

	/**
	 * @param conn
	 * @return
	 * @throws SQLException 获取数据库类型
	 */
	public static int getDBType(final Connection conn) throws SQLException {
		// update 2026-9-6
		// 委托DBProfile统筹缓存(以URL为key,dialect/dbType/productName/majorVersion
		// 及PG系扩展类型句柄一次解析),取代原DBNameTypeMap键式缓存,外部行为不变
		return getDBProfile(conn).getDbType();
	}

	// update 2026-9-6 连接维度特征档案缓存:以JDBC URL为key(同一URL必然指向同一数据库实例),
	// getDBType/getCurrentDBDialect消费方/SqlUtil的PGobject绑定统一走此档案
	private static final ConcurrentHashMap<String, DBProfile> URL_PROFILE_CACHE = new ConcurrentHashMap<String, DBProfile>(
			16);

	/**
	 * update 2026-9-6 获取连接的数据库特征档案(进程级缓存,以JDBC URL为key):
	 * 一次解析dialect/productName/majorVersion/dbType及PG系扩展类型PGobject绑定句柄,
	 * 统筹此前DataSourceUtils与SqlUtil各自独立的解析与缓存。
	 * 热路径仅一次getMetaData().getURL()(实测均摊0.04us)+缓存查找,productName/majorVersion
	 * 等重解析仅在缓存未命中时执行(含StarRocks的current_version探测),每URL至多一次。
	 * 不缓存运行期可变属性(dialectMap自定义映射、backslashEscaping全局开关),保持实时语义。
	 * 
	 * @param conn 数据库连接
	 * @return 特征档案(url获取失败的连接返回实时解析的临时档案,不入缓存)
	 */
	public static DBProfile getDBProfile(final Connection conn) throws SQLException {
		// 仅取URL用于缓存查找(轻量),缓存命中直接返回
		String connUrl = null;
		try {
			connUrl = conn.getMetaData().getURL();
		} catch (Exception e) {
			// 部分代理连接获取url失败,走实时解析
		}
		// URL可否作为缓存key:非null即可(getURL契约返回合法jdbc URL或null,ConcurrentHashMap
		// 不允许null key会抛NPE);获取不到url的连接只实时解析不入缓存
		boolean urlAsCacheKey = (connUrl != null);
		if (urlAsCacheKey) {
			DBProfile profile = URL_PROFILE_CACHE.get(connUrl);
			if (profile != null) {
				return profile;
			}
		}
		// 缓存未命中(或URL不可得):完整解析(产品名/版本/方言映射/引擎探测/PGobject句柄)
		String productName = conn.getMetaData().getDatabaseProductName();
		int majorVersion = getDBVersion(conn);
		// 解析链:resolveDialectByMeta(产品名+URL特征+dialectMap映射,实时) + StarRocks引擎探测
		String dialect = resolveDialect(conn, resolveDialectByMeta(conn));
		int dbType = dialectToDbType(dialect, majorVersion);
		DBProfile profile = new DBProfile(connUrl, dialect, dbType, productName, majorVersion,
				resolvePGobjectHolder(connUrl, dbType), probeDB2GseSchema(conn, dbType, majorVersion),
				isBackslashEscapeDbType(dbType));
		// URL可标识的连接入缓存(并发竞争时保留先入条目)
		if (urlAsCacheKey) {
			DBProfile exist = URL_PROFILE_CACHE.putIfAbsent(connUrl, profile);
			if (exist != null) {
				return exist;
			}
		}
		return profile;
	}

	/**
	 * update 2026-9-10 获取当前执行上下文的数据库特征档案:连接获取阶段绑定至线程上下文(setDBProfile),
	 * 数据库运行期特征(反斜杠转义约定等)统一经此档案提供,消费方无需直接访问ThreadDataHolder;
	 * 配置解析期等无连接上下文场景返回null,由调用方回退配置方言
	 * 
	 * @return 当前线程上下文的特征档案,无连接上下文时为null
	 */
	public static DBProfile getCurrentDBProfile() {
		return SqlToyThreadDataHolder.getDBProfile();
	}

	/**
	 * update 2026-9-10 判断dbType是否属反斜杠转义族(字面量内反斜杠为转义字符,'不终结字面量):
	 * mysql/mysql57/tidb/doris/starrocks/oceanbase;PostgreSQL/Oracle/SQLServer/DB2/h2/kingbase等
	 * 按标准SQL单反斜杠语义(kingbase即使mysql兼容模式亦单斜杠)。
	 * 构建DBProfile解析出dbType时即完成判定并随档案缓存,运行期经profile.isBackslashEscape()直取
	 * 
	 * @param dbType 数据库类型,参见DBType
	 * @return true表示字面量内反斜杠为转义字符
	 */
	public static boolean isBackslashEscapeDbType(int dbType) {
		return dbType == DBType.MYSQL || dbType == DBType.MYSQL57 || dbType == DBType.TIDB || dbType == DBType.DORIS
				|| dbType == DBType.STARROCKS || dbType == DBType.OCEANBASE;
	}

	/**
	 * update 2026-9-10
	 * 方言的引擎探测统一处理:mysql协议方言(mysql系元数据同形)时校正StarRocks/Doris——实测其经mysql
	 * 驱动连接时ProductName/Version/URL三信号全部伪装成MySQL(8.0.33/jdbc:mysql)无法靠元数据区分。
	 * 探测顺序:一级@@version_comment(所有mysql协议引擎均支持,零报错风险)命中doris字样归DORIS——
	 * current_version()先行的探测在Doris(无此函数,实测2.1.0/4.1.3均无)报HY000/ErrorCode 1105,
	 * 命中Hikari对mysql驱动的fatal vendor错误码清单,池连接被标记broken逐出引发后续用例 "Connection is
	 * closed"雪崩(真mysql报42000非fatal故此前未暴露);二级current_version()兜底
	 * StarRocks(SR有该函数探测不报错,返回值校验版本串特征如4.1.4-4a9848e含git哈希后缀,而其
	 * 
	 * @@version_comment无产品名仅"4.1.4-4a9848e"无法一级识别),特征不符保持mysql方言并warn, 可显式配置dialect覆盖。DialectFactory中DORIS与STARROCKS共用DorisDialect,两家均正确落方言
	 *                                                                  (本方法仅在getDBProfile解析时调用,随URL缓存每URL探测一次)
	 */
	/**
	 * update 2026-10-12 PG系引擎探测(仅getDBProfile解析链调用,随URL缓存每URL一次):
	 * 瀚高oracle兼容层的系统目录硬指纹——oracle_catalog schema与sys_guid函数,vanilla
	 * PostgreSQL与orafce扩展均无此两者(真库对比实测:highgo有/vanilla无,
	 * orafce提供add_months/last_day/nvl但不提供sys_guid、不建oracle_catalog),
	 * 任一命中即校正为highgo方言;探测异常或无指纹保持postgresql
	 * (显式dialectMap映射结果非postgresql时本方法不会被调用,显式配置不受影响)
	 */
	private static String resolvePgEngine(Connection conn) {
		try (java.sql.Statement probe = conn.createStatement()) {
			try (java.sql.ResultSet rs = probe
					.executeQuery("select count(*) from pg_catalog.pg_namespace where nspname='oracle_catalog'")) {
				if (rs.next() && rs.getInt(1) > 0) {
					logger.info("detected highgo engine by oracle_catalog schema!");
					return Dialect.HIGHGO;
				}
			}
			try (java.sql.ResultSet rs = probe
					.executeQuery("select count(*) from pg_catalog.pg_proc where proname='sys_guid'")) {
				if (rs.next() && rs.getInt(1) > 0) {
					logger.info("detected highgo engine by sys_guid function!");
					return Dialect.HIGHGO;
				}
			}
		} catch (Exception e) {
			logger.debug("failed to probe highgo fingerprint, keep postgresql dialect!", e);
		}
		return Dialect.POSTGRESQL;
	}

	private static String resolveDialect(Connection conn, String dialect) {
		// update 2026-10-12 PG系内核引擎探测:瀚高(vanilla
		// pg驱动场景)的version()与驱动ProductName完全伪装成vanilla
		// PostgreSQL(实测12.3无任何HighGo标记),但其oracle兼容层在系统目录留有硬指纹(见resolvePgEngine);
		// 误归postgresql会走pg15+的merge into路径(PG12内核无merge)直接语法错,故须校正
		if (Dialect.POSTGRESQL.equals(dialect)) {
			return resolvePgEngine(conn);
		}
		if (!Dialect.MYSQL.equals(dialect)) {
			return dialect;
		}
		// update 2026-9-10 一级:@@version_comment(零报错风险)——Doris返回"Doris version
		// doris-x.y.z-..."(2.1/4.1实测),
		// 真mysql返回"MySQL Community Server...",TiDB返回"TiDB Server...";
		// TiDB 8.5.1的元数据ProductName已由"TiDB"变为"MySQL"(7.5.1为TiDB),产品名识别链失效致
		// 误归MYSQL方言生成string_to_vector等mysql9专属语法,此处按version_comment纠正归TIDB;
		// SR返回纯版本串无产品名(落二级current_version兜底)
		try (java.sql.Statement probe = conn.createStatement();
				java.sql.ResultSet prs = probe.executeQuery("select @@version_comment")) {
			if (prs.next()) {
				String versionComment = prs.getString(1);
				if (versionComment != null) {
					String commentLow = versionComment.toLowerCase(Locale.ROOT);
					if (commentLow.contains("doris")) {
						logger.info("detected doris engine by version_comment={}", versionComment);
						return Dialect.DORIS;
					}
					if (commentLow.contains("starrocks")) {
						logger.info("detected starrocks engine by version_comment={}", versionComment);
						return Dialect.STARROCKS;
					}
					if (commentLow.contains("tidb")) {
						logger.info("detected tidb engine by version_comment={}", versionComment);
						return Dialect.TIDB;
					}
				}
			}
		} catch (Exception ignore) {
			// 个别引擎不支持@@version_comment查询,落二级探测
		}
		// 二级:current_version()为StarRocks特有函数(mysql报Unknown function 42000非fatal),
		// 返回值须校验版本串特征,防御其他数据库未来实现同名函数导致误判
		try (java.sql.Statement probe = conn.createStatement();
				java.sql.ResultSet prs = probe.executeQuery("select current_version()")) {
			if (prs.next()) {
				String engineVersion = prs.getString(1);
				if (engineVersion != null && (engineVersion.matches("(?i).*(starrocks|doris).*")
						|| engineVersion.matches("\\d+\\.\\d+\\.\\d+-[0-9a-zA-Z]{6,}.*"))) {
					logger.info("detected starrocks/doris compatible engine by current_version()={}", engineVersion);
					return engineVersion.toLowerCase(Locale.ROOT).contains("doris") ? Dialect.DORIS : Dialect.STARROCKS;
				}
				logger.warn(
						"current_version()={} does not match starrocks/doris version pattern, keep mysql dialect! "
								+ "if this engine is actually starrocks/doris, please config dialect explicitly!",
						engineVersion);
			}
		} catch (Exception ignore) {
			// mysql无此函数,保持mysql方言
		}
		return Dialect.MYSQL;
	}

	/**
	 * 方言名+主版本→dbType(自原getDBType(conn)的判定链提炼,含版本修正)
	 */
	private static int dialectToDbType(String dbDialect, int majorVersion) {
		if (dbDialect.equals(Dialect.ORACLE)) {
			if (majorVersion <= 11) {
				return DBType.ORACLE11;
			}
			return DBType.ORACLE;
		} else if (dbDialect.equals(Dialect.ORACLE11)) {
			return DBType.ORACLE11;
		} else if (dbDialect.equals(Dialect.MYSQL)) {
			if (majorVersion <= 5) {
				return DBType.MYSQL57;
			}
			return DBType.MYSQL;
		} else if (dbDialect.equals(Dialect.MYSQL57)) {
			return DBType.MYSQL57;
		} else if (dbDialect.equals(Dialect.POSTGRESQL)) {
			if (majorVersion < 15) {
				return DBType.POSTGRESQL14;
			}
			return DBType.POSTGRESQL;
		} else if (dbDialect.equals(Dialect.GREENPLUM)) {
			return DBType.POSTGRESQL;
		} else if (dbDialect.equals(Dialect.SQLSERVER)) {
			return DBType.SQLSERVER;
		} else if (dbDialect.equals(Dialect.DB2)) {
			return DBType.DB2;
		} else if (dbDialect.equals(Dialect.CLICKHOUSE)) {
			return DBType.CLICKHOUSE;
		} else if (dbDialect.equals(Dialect.OCEANBASE)) {
			return DBType.OCEANBASE;
		} else if (dbDialect.equals(Dialect.OPENGAUSS)) {
			return DBType.OPENGAUSS;
		} else if (dbDialect.equals(Dialect.GAUSSDB)) {
			return DBType.GAUSSDB;
		} else if (dbDialect.equals(Dialect.MOGDB)) {
			return DBType.MOGDB;
		} else if (dbDialect.equals(Dialect.STARDB)) {
			return DBType.STARDB;
		} else if (dbDialect.equals(Dialect.SQLITE)) {
			return DBType.SQLITE;
		} else if (dbDialect.equals(Dialect.DM)) {
			return DBType.DM;
		} else if (dbDialect.equals(Dialect.TIDB)) {
			return DBType.TIDB;
		} else if (dbDialect.equals(Dialect.IMPALA)) {
			return DBType.IMPALA;
		} else if (dbDialect.equals(Dialect.TDENGINE)) {
			return DBType.TDENGINE;
		} else if (dbDialect.equals(Dialect.IOTDB)) {
			return DBType.IOTDB;
		} else if (dbDialect.equals(Dialect.KINGBASE)) {
			return DBType.KINGBASE;
		} else if (dbDialect.equals(Dialect.ES)) {
			return DBType.ES;
		} else if (dbDialect.equals(Dialect.H2)) {
			return DBType.H2;
		} else if (dbDialect.equals(Dialect.OSCAR)) {
			return DBType.OSCAR;
		} else if (dbDialect.equals(Dialect.VASTBASE)) {
			return DBType.VASTBASE;
		} else if (dbDialect.equals(Dialect.DORIS)) {
			return DBType.DORIS;
		} else if (dbDialect.equals(Dialect.STARROCKS)) {
			return DBType.STARROCKS;
		} else if (dbDialect.equals(Dialect.HANA)) {
			return DBType.HANA;
		} else if (dbDialect.equals(Dialect.HIGHGO)) {
			return DBType.HIGHGO;
		}
		return DBType.UNDEFINE;
	}

	/**
	 * update 2026-9-16 URL scheme→同源驱动PGobject反射句柄(自SqlUtil迁入统筹):
	 * 实测PGobject不能跨驱动setObject(pg驱动收到org.opengauss的PGobject报Can't infer the SQL
	 * type,反向同理);按URL的schema段选择同源驱动的PGobject类,对应不上
	 * classpath中的驱动类时返回constructor为null的哨兵,由调用方回退setObject(str,OTHER)。
	 * 注意本匹配的对象是"驱动"而非"数据库":用postgresql官方驱动连openGauss/vastbase等
	 * PG系库时(pom注释中明示的兼容用法),URL必为jdbc:postgresql:从而解析出org.postgresql的
	 * PGobject,与实际驱动同源,天然正确;实测openGauss默认SCRAM(sha256)认证下PG官方驱动连接即被拒 (Invalid SCRAM
	 * client initialization),须openGauss侧开启兼容认证方可使用此形态。 dbType守卫:URL
	 * schema未显式建映射时仅PG系dbType才兜底探测org.postgresql.util.PGobject,
	 * 非PG系(mysql/oracle等)直接返回哨兵,避免对optional依赖的无谓Class.forName
	 * (纯mysql用户必抛ClassNotFoundException产生误导日志)
	 */
	private static DBProfile.PGobjectHolder resolvePGobjectHolder(String url, int dbType) {
		try {
			if (url == null || !url.startsWith("jdbc:")) {
				return NULL_PG_HOLDER;
			}
			int schemaEnd = url.indexOf(':', 5);
			if (schemaEnd <= 5) {
				return NULL_PG_HOLDER;
			}
			String schema = url.substring(5, schemaEnd).toLowerCase(Locale.ROOT);
			String pgObjectClass;
			if ("opengauss".equals(schema) || "mogdb".equals(schema)) {
				pgObjectClass = "org.opengauss.util.PGobject";
			} else if ("vastbase".equals(schema)) {
				pgObjectClass = "cn.com.vastbase.util.PGobject";
			} else if ("gaussdb".equals(schema)) {
				// update 2026-9-6 GaussDB Kernel JDBC(com.huaweicloud.gaussdb:gaussdbjdbc,
				// Driver类com.huawei.gaussdb.jdbc.Driver)的PGobject在华为自有包路径
				pgObjectClass = "com.huawei.gaussdb.jdbc.util.PGobject";
			} else if ("kingbase8".equals(schema) || "kingbase".equals(schema)) {
				// update 2026-9-10 金仓驱动(jdbc:kingbase8:)整包重定位com.kingbase8,PGobject同构类为
				// com.kingbase8.util.KBobject(小写o);若走else兜底误构org.postgresql.util.PGobject,
				// 跨驱动setObject必败(KES V9容器实测KSQLException:Can't infer the SQL type)
				pgObjectClass = "com.kingbase8.util.KBobject";
			} else if ("postgresql".equals(schema)) {
				pgObjectClass = "org.postgresql.util.PGobject";
			} else if (DBProfile.isPGFamily(dbType)) {
				// stardb等其他PG系驱动:多数兼容postgresql驱动包路径,尝试后失败由调用方回退
				pgObjectClass = "org.postgresql.util.PGobject";
			} else {
				// update 2026-9-16 兜底探测以PG系dbType为守卫:mysql/oracle/sqlserver/h2等非PG系库直接返回哨兵,
				// 不再盲探org.postgresql.util.PGobject——postgresql驱动为optional依赖,
				// 纯mysql等用户classpath无此类,盲探必抛ClassNotFoundException产生误导性debug日志
				// (消费方SqlUtil/JSONTypeUtil本就有isPGFamily守卫,非PG系holder从不被消费,行为不变);
				// oscar(神通)不在isPGFamily白名单(老pgjdbc深度魔改,无PGobject同构类,跨驱动setObject
				// 必败),守卫后天然走此分支,其json/vector以setString绑定为正确形态
				return NULL_PG_HOLDER;
			}
			Class<?> clazz = Class.forName(pgObjectClass);
			return new DBProfile.PGobjectHolder(clazz.getDeclaredConstructor(),
					clazz.getMethod("setType", String.class), clazz.getMethod("setValue", String.class));
		} catch (Throwable e) {
			// update 2026-9-14 补debug日志(原完全静默):占位句柄回退后json/vector统一以setString绑定,
			// 一旦探测在特定驱动上持续失败,问题现场无任何线索(回退行为本身是设计预期,故只记debug)
			logger.debug("failed to probe PGobject class by url:{}, json/vector will be bound as string!", url, e);
			return NULL_PG_HOLDER;
		}
	}

	// 无法解析URL/驱动的占位句柄(constructor为null)
	private static final DBProfile.PGobjectHolder NULL_PG_HOLDER = new DBProfile.PGobjectHolder(null, null, null);

	/**
	 * @param dialect
	 * @return 这里的方言已经在SqlToyContext中已经做了规整(因此不会超出范围)
	 */
	public static int getDBType(String dialect) {
		if (StringUtil.isBlank(dialect)) {
			return DBType.UNDEFINE;
		}
		String dialectLow = dialect.toLowerCase(Locale.ROOT);
		// 方言映射
		if (dialectMap.containsKey(dialectLow)) {
			dialectLow = dialectMap.get(dialectLow).toLowerCase(Locale.ROOT);
		}
		if (!DBNameTypeMap.containsKey(dialectLow)) {
			logger.warn("the database dialect:[{}] is not included in the dialect map initialized by sqltoy",
					dialectLow);
			return DBType.UNDEFINE;
		}
		return DBNameTypeMap.get(dialectLow);
	}

	/**
	 * 获取不同数据库validator语句
	 *
	 * @param dbType
	 * @return
	 * @throws Exception
	 */
	public static String getValidateQuery(final int dbType) throws Exception {
		switch (dbType) {
		case DBType.DB2: {
			return "select 1 from sysibm.sysdummy1";
		}
		case DBType.ORACLE:
		case DBType.OCEANBASE:
		case DBType.DM:
		case DBType.H2:
		case DBType.ORACLE11: {
			return "select 1 from dual";
		}
		case DBType.POSTGRESQL:
		case DBType.POSTGRESQL14:
		case DBType.OSCAR:
		case DBType.VASTBASE:
		case DBType.MOGDB:
		case DBType.STARDB:
		case DBType.OPENGAUSS:
		case DBType.GAUSSDB: {
			return "select version()";
		}
		// mysql、tidb、sqlserver、sqlite、doris等
		default:
			return "select 1";
		}
	}

	/**
	 * @param conn
	 * @return
	 * @throws Exception 获取不同数据库validator语句
	 */
	public static String getValidateQuery(final Connection conn) throws Exception {
		int dbType = getDBType(conn);
		return getValidateQuery(dbType);
	}

	/**
	 * @param sqltoyContext
	 * @param datasource
	 * @param handler
	 * @return 统一处理DataSource以及对应的Connection，便于跟spring事务集成
	 */
	public static Object processDataSource(SqlToyContext sqltoyContext, DataSource datasource,
			DataSourceCallbackHandler handler) {
		if (datasource == null) {
			throw new IllegalArgumentException(
					"dataSource is null, possible causes:\n 1. the connection pool is misconfigured and no DataSource was created;\n 2. in multi-datasource scenario spring.sqltoy.defaultDataSource=xxx is not configured;\n 3. the dataSource name specified in the dao does not exist, please check!");
		}
		// 保存调用前线程上的DBProfile:嵌套processDataSource/嵌套DAO调用结束应恢复外层档案,
		// 不能无条件清除,否则外层后续的方言判断/方言覆盖会丢失上下文
		DBProfile previousProfile = SqlToyThreadDataHolder.getDBProfile();
		Connection conn = sqltoyContext.getConnection(datasource);
		try {
			// update 2026-9-12 统一提取数据库方言类型,构建有效执行档案整体传递
			DBProfile connProfile = getDBProfile(conn);
			// update 2026-9-15 显式dialect时走asEffective产出有效执行档案
			// (dbType/dialect=配置覆盖,realDBType/realDialect=连接探测事实);
			// ThreadLocal统一存effective profile(一个对象承载两层语义),消费方按需取
			DBProfile profile = (StringUtil.isNotBlank(sqltoyContext.getDialect()))
					? connProfile.asEffective(getDBType(sqltoyContext.getDialect()), sqltoyContext.getDialect())
					: connProfile;
			SqlToyThreadDataHolder.setDBProfile(profile);
			// 调试显示数据库信息,便于在多数据库场景下辨别查询对应的数据库
			if (SqlToyConstants.showDatasourceInfo()) {
				logger.debug("db.dialect={};conn.url={};schema={};catalog={};username={}", profile.getDialect(),
						conn.getMetaData().getURL(), conn.getSchema(), conn.getCatalog(),
						conn.getMetaData().getUserName());
			}
			// 调用反调，传入conn和数据库类型进行实际业务处理(数据库类型主要便于DialectFactory获取对应方言处理类)
			handler.doConnection(conn, profile);
		} catch (Exception e) {
			logger.error("processDataSource method execution failed", e);
			sqltoyContext.releaseConnection(conn, datasource);
			conn = null;
			throw new RuntimeException(e);
		} finally {
			if (previousProfile == null) {
				SqlToyThreadDataHolder.clearDBProfile();
			} else {
				SqlToyThreadDataHolder.setDBProfile(previousProfile);
			}
			// 释放连接,连接池实际是归还连接，未必一定关闭
			sqltoyContext.releaseConnection(conn, datasource);
		}
		// 返回反调的结果
		return handler.getResult();
	}

	/**
	 * @param sqltoyContext
	 * @param datasource
	 * @return 获取数据库的类型
	 */
	public static int getDBType(SqlToyContext sqltoyContext, DataSource datasource) {
		if (datasource == null) {
			return DBType.UNDEFINE;
		}
		Integer dbType = dataSourceDbTypeCache.get(datasource);
		if (dbType != null) {
			return dbType;
		}
		Connection conn = sqltoyContext.getConnection(datasource);
		dbType = DBType.UNDEFINE;
		try {
			dbType = getDBType(conn);
			dataSourceDbTypeCache.put(datasource, dbType);
		} catch (Exception e) {
			logger.error("getDBType method execution failed", e);
			sqltoyContext.releaseConnection(conn, datasource);
			conn = null;
			throw new RuntimeException(e);
		} finally {
			// 释放连接,连接池实际是归还连接，未必一定关闭
			sqltoyContext.releaseConnection(conn, datasource);
		}
		return dbType;
	}

	/**
	 * @param sqltoyContext
	 * @param datasource
	 * @return
	 * @TDDO 获取数据库类型的名称
	 */
	public static String getDialect(SqlToyContext sqltoyContext, DataSource datasource) {
		if (datasource == null) {
			return Dialect.UNDEFINE;
		}
		// update 2022-9-30 增加缓存避免通过connection获取数据库方言
		String dialect = dataSourceDialectCache.get(datasource);
		if (dialect != null) {
			return dialect;
		}
		Connection conn = sqltoyContext.getConnection(datasource);
		try {
			dialect = getDialect(conn);
			dataSourceDialectCache.put(datasource, dialect);
		} catch (Exception e) {
			logger.error("getDialect method execution failed", e);
			sqltoyContext.releaseConnection(conn, datasource);
			conn = null;
			throw new RuntimeException(e);
		} finally {
			// 释放连接,连接池实际是归还连接，未必一定关闭
			sqltoyContext.releaseConnection(conn, datasource);
		}
		return dialect;
	}

	/**
	 * @param conn
	 * @return
	 * @throws Exception 根据连接获取数据库方言
	 */
	private static String getDialect(Connection conn) throws Exception {
		if (conn == null) {
			return Dialect.UNDEFINE;
		}
		// update 2026-11-13 统一复用getDialect(Integer)的dbType->方言映射:原独立switch遗漏
		// HANA/HIGHGO(返回undefine并按DataSource缓存,导致方言变体sql不生效);单一映射源同时
		// 避免后续新增DBType时两处switch再次漂移
		return getDialect(getDBType(conn));
	}

	/**
	 * @param dbType
	 * @return 获取数据库对应的nvl函数
	 */
	/**
	 * update 2026-9-14 按SQL标准(ANSI COALESCE)统一空值判定函数:
	 * 既有各库方言(nvl/ifnull/isnull/NVL)全部原生支持COALESCE,不再按库分派;COALESCE为短路求值, 较oracle
	 * NVL的全参数求值更优。保留方法供dbType-only场景(无DBProfile档案)获取空值函数
	 */
	public static String getNvlFunction(Integer dbType) {
		// oracle 23ai实测:COALESCE中对绑定变量按CHAR推断类型,与VECTOR/SDO_GEOMETRY
		// 等扩展类型列不兼容(ORA-00932),而NVL会从列侧推断绑定类型——oracle族保留NVL;
		// 其余库COALESCE为ANSI标准函数,已真库验证
		if (dbType != null && (dbType == DBType.ORACLE || dbType == DBType.ORACLE11)) {
			return "nvl";
		}
		return "COALESCE";
	}

	/**
	 * update 2026-10-13 虚表(伪表)名称的单一事实源:select常量行伪表按方言获取,
	 * 供@virtualTable()宏展开(SqlConfigParseUtils.expandVirtualTable)、DBProfile
	 * 派生getter及各方言Dialect的VIRTUAL_TABLE常量统一引用。映射与各方言Dialect实现自身生成merge语句所用伪表同源:
	 * oracle系(oracle/oracle11/dm/oceanbase)→dual;db2→SYSIBM.SYSDUMMY1;hana→dummy;
	 * 其余方言(mysql系/pg系/sqlserver/sqlite/h2/clickhouse/impala/tdengine等)原生支持无from
	 * select,返回空串。新增DBType若未纳入分支,返回空串(经由VirtualTableMacroTest.allDbTypesCovered
	 * 反射穷举断言暴露),不会产生错误伪表
	 *
	 * @param dbType 数据库类型,参见DBType
	 * @return 该库的虚表名(不含from前缀,如"dual"/"SYSIBM.SYSDUMMY1"/"dummy"),无虚表返回空串
	 */
	public static String getVirtualTable(Integer dbType) {
		if (dbType == null) {
			return "";
		}
		switch (dbType) {
		// oracle系:必须dual伪表(dm兼容dual视图,oceanbase继承oracle方言)
		case DBType.ORACLE:
		case DBType.ORACLE11:
		case DBType.DM:
		case DBType.OCEANBASE:
			return "dual";
		// db2:sysibm.sysdummy1单行伪表(DB2对系统schema大小写不敏感,取小写与宏展开既有产物一致)
		case DBType.DB2:
			return "sysibm.sysdummy1";
		// hana:dummy单行伪表(HanaDialect.VIRTUAL_TABLE)
		case DBType.HANA:
			return "dummy";
		default:
			return "";
		}
	}

	/**
	 * 默认postgresql、gaussdb、mogdb、vastbase要转小写
	 * 
	 * @param dbType
	 * @return
	 */
	public static CaseType getReturnPrimaryKeyColumnCase(Integer dbType) {
		String dialect = getDialect(dbType);
		if (SqlToyConstants.dialectReturnPrimaryColumnCase != null) {
			String caseType = SqlToyConstants.dialectReturnPrimaryColumnCase.get(dialect);
			if (caseType != null) {
				return CaseType.getCaseType(caseType);
			}
		}
		// update 2026-10-12 postgresql系列数据库默认转小写
		// 对齐注释与代码并补齐pg折叠家族(原仅POSTGRESQL/POSTGRESQL14):
		// 15库真库矩阵核实——getGeneratedKeys列提示在pg折叠内核上大小写敏感(opengauss/
		// og7/vastbase/highgo的"ID"/"Id"报column does not exist,kingbase混合大小写"Id"
		// 报错而全大写可过,转小写对全家族安全),mysql系/tidb/ob/sqlserver/db2/dm/oracle/
		// OSCAR无docker环境未实测,按opengauss同内核系谱与原注释声明一并纳入
		if (dbType == DBType.POSTGRESQL || dbType == DBType.POSTGRESQL14 || dbType == DBType.OPENGAUSS
				|| dbType == DBType.GAUSSDB || dbType == DBType.MOGDB || dbType == DBType.VASTBASE
				|| dbType == DBType.STARDB || dbType == DBType.OSCAR || dbType == DBType.KINGBASE
				|| dbType == DBType.HIGHGO) {
			return CaseType.LOWER;
		}
		return CaseType.DEFAULT;
	}

	/**
	 * 单行记录插入需要返回主键值时,主键字段名称是否需要大小写转换，postgresql要转小写
	 * 
	 * @param columnName
	 * @param dbType
	 * @return
	 */
	public static String getReturnPrimaryKeyColumn(String columnName, Integer dbType) {
		CaseType caseType = getReturnPrimaryKeyColumnCase(dbType);
		if (caseType == CaseType.UPPER) {
			return columnName.toUpperCase(Locale.ROOT);
		} else if (caseType == CaseType.LOWER) {
			return columnName.toLowerCase(Locale.ROOT);
		}
		return columnName;
	}

	/**
	 * 数据库是否支持where (code,type) in ((:codeList,:typeList)) 多字段in场景
	 * 
	 * @param dbType
	 * @return
	 */
	public static boolean isSupportMultiFieldIn(Integer dbType) {
		// 通过sqltoy.close.multiFieldIn 参数关闭多字段in,避免当前数据库不支持多字段in
		if (SqlToyConstants.closeMultiFieldIn()) {
			return false;
		}
		if (dbType == DBType.MYSQL || dbType == DBType.POSTGRESQL || dbType == DBType.GAUSSDB || dbType == DBType.ORACLE
				|| dbType == DBType.DM || dbType == DBType.TIDB || dbType == DBType.KINGBASE || dbType == DBType.MOGDB
				|| dbType == DBType.STARDB || dbType == DBType.OSCAR || dbType == DBType.OPENGAUSS
				|| dbType == DBType.VASTBASE || dbType == DBType.POSTGRESQL14 || dbType == DBType.CLICKHOUSE
				|| dbType == DBType.H2 || dbType == DBType.SQLITE || dbType == DBType.ORACLE11) {
			return true;
		}
		// update 2025-10-13 starrocks不支持
		return false;
	}
}
