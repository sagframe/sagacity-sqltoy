package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;

/**
 * 回归测试:getCurrentDBDialect数据库类型识别
 * (a)主流数据库驱动getDatabaseProductName实际返回值逐一识别准确;
 * (b)产品名为null时返回UNDEFINE不再NPE;
 * (c)dialectMap兜底匹配按key长度降序(最长优先),产品名同时命中多个key时结果稳定;
 * (d)dialectMap方言名映射(如oscar->oracle)保持生效
 */
public class DataSourceUtilsDialectTest {

	/**
	 * 通过JDK动态代理构造仅支持元数据方法的Connection mock
	 */
	private static Connection mockConnection(final String productName) {
		return mockConnection(productName, null);
	}

	/**
	 * 带JDBC URL的Connection mock:用于验证URL schema特征优先于产品名的识别路径
	 */
	private static Connection mockConnection(final String productName, final String url) {
		DatabaseMetaData metaData = (DatabaseMetaData) Proxy.newProxyInstance(
				DataSourceUtilsDialectTest.class.getClassLoader(), new Class<?>[] { DatabaseMetaData.class },
				(proxy, method, args) -> {
					if ("getDatabaseProductName".equals(method.getName())) {
						return productName;
					}
					if ("getDatabaseMajorVersion".equals(method.getName())) {
						return 0;
					}
					if ("getURL".equals(method.getName())) {
						return url;
					}
					return defaultAnswer(method.getName(), proxy, args);
				});
		return (Connection) Proxy.newProxyInstance(DataSourceUtilsDialectTest.class.getClassLoader(),
				new Class<?>[] { Connection.class }, (proxy, method, args) -> {
					if ("getMetaData".equals(method.getName())) {
						return metaData;
					}
					return defaultAnswer(method.getName(), proxy, args);
				});
	}

	private static Object defaultAnswer(String methodName, Object proxy, Object[] args) {
		if ("toString".equals(methodName)) {
			return "mock";
		}
		if ("hashCode".equals(methodName)) {
			return System.identityHashCode(proxy);
		}
		if ("equals".equals(methodName)) {
			return proxy == args[0];
		}
		return null;
	}

	@Test
	public void dialectDetectionForEachProduct() throws Exception {
		Map<String, String> cases = new HashMap<String, String>();
		cases.put("Oracle", "oracle");
		cases.put("MySQL", "mysql");
		cases.put("MariaDB", "mysql");
		cases.put("PostgreSQL", "postgresql");
		// mssql-jdbc实际返回值
		cases.put("Microsoft SQL Server", "sqlserver");
		cases.put("DB2/LINUXX8664", "db2");
		cases.put("ClickHouse", "clickhouse");
		// 达梦驱动返回"DM DBMS"
		cases.put("DM DBMS", "dm");
		// TDengine官方驱动(2.0.39+/3.x)返回"TDengine"
		cases.put("TDengine", "tdengine");
		// 金仓kingbase8驱动返回"KingbaseES",不应被postgresql截胡
		cases.put("KingbaseES", "kingbase");
		cases.put("openGauss", "opengauss");
		cases.put("GaussDB", "gaussdb");
		cases.put("MogDB", "mogdb");
		cases.put("SQLite", "sqlite");
		cases.put("H2", "h2");
		cases.put("OSCAR", "oscar");
		// greenplum专用驱动,内部映射为postgresql方言
		cases.put("Greenplum", "postgresql");
		cases.put("Apache Doris", "doris");
		cases.put("StarRocks", "starrocks");
		cases.put("Impala", "impala");
		cases.put("OceanBase", "oceanbase");
		cases.put("Elasticsearch", "elastic");
		cases.put("Vastbase", "vastbase");
		for (Map.Entry<String, String> entry : cases.entrySet()) {
			assertEquals(entry.getValue(), DataSourceUtils.getCurrentDBDialect(mockConnection(entry.getKey())),
					"产品名:" + entry.getKey() + " 识别错误!");
		}
	}

	@Test
	public void nullProductNameReturnsUndefine() throws Exception {
		// 修复前:getDatabaseProductName返回null时replaceAll直接NPE
		// 常量已小写化为undefine,断言引用常量避免大小写硬编码
		assertEquals(org.sagacity.sqltoy.utils.DataSourceUtils.Dialect.UNDEFINE,
				DataSourceUtils.getCurrentDBDialect(mockConnection(null)));
	}

	@Test
	public void dialectMapLongestKeyMatchWins() throws Exception {
		IgnoreKeyCaseMap<String, String> backup = new IgnoreKeyCaseMap<String, String>(DataSourceUtils.dialectMap);
		try {
			DataSourceUtils.dialectMap.clear();
			// 产品名同时含两个key,最长key优先且结果稳定(不依赖ConcurrentHashMap迭代顺序)
			DataSourceUtils.dialectMap.put("acme", "mysql");
			DataSourceUtils.dialectMap.put("acmedb", "sqlserver");
			assertEquals("sqlserver", DataSourceUtils.getCurrentDBDialect(mockConnection("AcmeDB Server")));
		} finally {
			DataSourceUtils.dialectMap.clear();
			DataSourceUtils.dialectMap.putAll(backup);
		}
	}

	@Test
	public void dialectMapNameMappingStillApplied() throws Exception {
		IgnoreKeyCaseMap<String, String> backup = new IgnoreKeyCaseMap<String, String>(DataSourceUtils.dialectMap);
		try {
			DataSourceUtils.dialectMap.clear();
			// 识别出的方言名再次映射:oscar->oracle
			DataSourceUtils.dialectMap.put("oscar", "oracle");
			assertEquals("oracle", DataSourceUtils.getCurrentDBDialect(mockConnection("OSCAR")));
		} finally {
			DataSourceUtils.dialectMap.clear();
			DataSourceUtils.dialectMap.putAll(backup);
		}
	}

	@Test
	public void getDBTypeResolvesPostgresAlias() {
		// 补入 DBNameTypeMap 后,按名称取 dbType 须正确识别 postgres 别名,且不影响规范名与反向映射
		DataSourceUtils.initialize();
		// postgres/pgsql 别名归 postgresql 家族(与 mssql→sqlserver 同口径)
		assertEquals(DataSourceUtils.DBType.POSTGRESQL, DataSourceUtils.getDBType("postgres"));
		assertEquals(DataSourceUtils.DBType.POSTGRESQL, DataSourceUtils.getDBType("POSTGRES"), "大小写规整后仍识别");
		assertEquals(DataSourceUtils.DBType.POSTGRESQL, DataSourceUtils.getDBType("pgsql"));
		assertEquals(DataSourceUtils.DBType.POSTGRESQL, DataSourceUtils.getDBType("PGSQL"));
		// 规范名/版本名不受影响
		assertEquals(DataSourceUtils.DBType.POSTGRESQL, DataSourceUtils.getDBType("postgresql"));
		assertEquals(DataSourceUtils.DBType.POSTGRESQL14, DataSourceUtils.getDBType("postgresql14"));
		assertEquals(DataSourceUtils.DBType.SQLSERVER, DataSourceUtils.getDBType("mssql"));
		assertEquals(DataSourceUtils.DBType.SQLSERVER, DataSourceUtils.getDBType("sqlserver"));
		// 反向 dbType→方言名走显式switch,仍返回规范名,不因新增别名漂移
		assertEquals(DataSourceUtils.Dialect.POSTGRESQL, DataSourceUtils.getDialect(DataSourceUtils.DBType.POSTGRESQL));
		assertEquals(DataSourceUtils.Dialect.SQLSERVER, DataSourceUtils.getDialect(DataSourceUtils.DBType.SQLSERVER));
		// 未知名仍 UNDEFINE
		assertEquals(DataSourceUtils.DBType.UNDEFINE, DataSourceUtils.getDBType("nosuchdb"));
	}

	@Test
	public void kingbaseUrlSchemaPriorityOverProductName() throws Exception {
		// 金仓驱动为PG系魔改,个别版本/兼容模式getDatabaseProductName伪装PostgreSQL,
		// URL特征jdbc:kingbase8:须优先纠正为kingbase(与openGauss伪装PostgreSQL同构场景);
		// 各用例用不同URL避免URL_PROFILE_CACHE命中掩盖真实解析路径
		assertEquals("kingbase",
				DataSourceUtils.getCurrentDBDialect(
						mockConnection("PostgreSQL", "jdbc:kingbase8://mock-kb8:54321/db")),
				"产品名伪装PostgreSQL时jdbc:kingbase8:应URL优先识别为kingbase");
		// 老驱动URL schema jdbc:kingbase:同样命中
		assertEquals("kingbase",
				DataSourceUtils.getCurrentDBDialect(
						mockConnection("PostgreSQL", "jdbc:kingbase://mock-kb:54321/db")),
				"jdbc:kingbase:应识别为kingbase");
		// 未来代际jdbc:kingbase9:按kingbase前缀兜底,无需逐版本登记精确表
		assertEquals("kingbase",
				DataSourceUtils.getCurrentDBDialect(
						mockConnection("PostgreSQL", "jdbc:kingbase9://mock-kb9:54321/db")),
				"jdbc:kingbase9:应按前缀识别为kingbase");
		// 正常上报KingbaseES时URL与产品名一致,结果不变
		assertEquals("kingbase",
				DataSourceUtils.getCurrentDBDialect(
						mockConnection("KingbaseES", "jdbc:kingbase8://mock-kb8-normal:54321/db")),
				"KingbaseES产品名+jdbc:kingbase8:应识别为kingbase");
	}

	@Test
	public void iotdbTableModelUrlAndDialectName() throws Exception {
		// 表模型 sql_dialect=table 参数大小写/位置不敏感,仅完整参数值命中
		assertEquals("iotdb",
				DataSourceUtils.getCurrentDBDialect(
						mockConnection("IoTDB", "jdbc:iotdb://mock-iotdb:6667/?sql_dialect=table")),
				"表模型URL应识别为iotdb");
		assertEquals("iotdb",
				DataSourceUtils.getCurrentDBDialect(
						mockConnection("IoTDB", "jdbc:iotdb://mock-iotdb:6667/?use_ssl=false&SQL_DIALECT=TABLE")),
				"参数顺序/大小写变化仍应识别");
		// 树模型与表模型共用 jdbc:iotdb: 协议,非表模型 URL 不自动套表模型方言
		assertEquals(DataSourceUtils.Dialect.UNDEFINE,
				DataSourceUtils.getCurrentDBDialect(mockConnection("IoTDB", "jdbc:iotdb://mock-iotdb:6667/")),
				"树模型URL不应自动识别为表模型方言");
		assertEquals(DataSourceUtils.Dialect.UNDEFINE,
				DataSourceUtils.getCurrentDBDialect(
						mockConnection("IoTDB", "jdbc:iotdb://mock-iotdb:6667/?sql_dialect=tree")),
				"sql_dialect=tree 不应识别为表模型方言");
		assertEquals(DataSourceUtils.Dialect.UNDEFINE,
				DataSourceUtils.getCurrentDBDialect(
						mockConnection("IoTDB", "jdbc:iotdb://mock-iotdb:6667/?sql_dialect=table2")),
				"参数值仅前缀相同不应识别");
		// 显式配置 fallback:方言名可反查 dbType,反向映射保持规范名
		assertEquals(DataSourceUtils.DBType.IOTDB, DataSourceUtils.getDBType("iotdb"));
		assertEquals(DataSourceUtils.DBType.IOTDB, DataSourceUtils.getDBType("IOTDB"));
		assertEquals(DataSourceUtils.Dialect.IOTDB, DataSourceUtils.getDialect(DataSourceUtils.DBType.IOTDB));
	}
}
