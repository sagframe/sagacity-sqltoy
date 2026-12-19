package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.Serializable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.sql.DataSource;

import org.apache.iotdb.jdbc.IoTDBDataSource;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.callback.StreamResultHandler;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.annotation.Sharding;
import org.sagacity.sqltoy.config.annotation.Strategy;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.ShardingDBModel;
import org.sagacity.sqltoy.config.model.PageOptimize;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.dialect.impl.IoTDBDialect;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.integration.impl.SimpleConnectionFactory;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.IgnoreCaseLinkedMap;
import org.sagacity.sqltoy.model.LockMode;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;
import org.sagacity.sqltoy.plugins.sharding.ShardingStrategy;
import org.sagacity.sqltoy.utils.DBTransUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * Apache IoTDB 2.0 表模型真实库冒烟:
 * 1. JDBC URL 带 sql_dialect=table 时识别为 iotdb/DBType.IOTDB;
 * 2. 分页经 IoTDBDialect 生成 OFFSET ... LIMIT ... 并正确翻页;
 * 3. 实体 saveAll 经 JDBC 批写落库;
 * 4. 读操作请求锁时忽略 LockMode,不拼出 IoTDB 不支持的 for update。
 * 5. 实体 save/saveAll/load/loadAll(时间+设备复合主键、同毫秒多设备、毫秒精度);
 * 6. 事务入口 DBTransUtils 在回调前拒绝;saveOrUpdate 主键完整时拒绝、TAG 为空时拒绝、时间为空时自动填充后
 *    回退 save(含分库目标为 IoTDB);
 * 7. 公共分页路径及 executeSql 原始 DDL/DML。
 *
 * 连接配置从 target/iotdb-probe.properties 读取(不入库),文件不存在时整类跳过:
 * url=jdbc:iotdb://127.0.0.1:6667/sqltoy_iotdb_probe?sql_dialect=table
 * username=root
 * password=root
 * 其中 sqltoy_iotdb_probe 数据库需预先创建(CREATE DATABASE sqltoy_iotdb_probe)。
 * 建议使用 apache/iotdb:2.0.12-standalone,与 DataX 探针相同需确认 dn_rpc_address
 * 对容器外可达(镜像默认监听容器内 127.0.0.1 时需改为 0.0.0.0).
 */
public class IoTDBRealDbSmokeTest {

	private static Connection conn;

	private static SqlToyContext context;

	private static DBProfile profile;

	private static IoTDBDataSource dataSource;

	private static LightDao lightDao;

	private static boolean available = false;

	@Entity(tableName = "sqltoy_iotdb_probe")
	public static class ProbeVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "time")
		private Timestamp time;

		@Id
		@Column(name = "device_id")
		private String deviceId;

		@Column(name = "model")
		private String model;

		@Column(name = "temperature")
		private Float temperature;

		@Column(name = "humidity")
		private Double humidity;

		public Timestamp getTime() {
			return time;
		}

		public void setTime(Timestamp time) {
			this.time = time;
		}

		public String getDeviceId() {
			return deviceId;
		}

		public void setDeviceId(String deviceId) {
			this.deviceId = deviceId;
		}

		public String getModel() {
			return model;
		}

		public void setModel(String model) {
			this.model = model;
		}

		public Float getTemperature() {
			return temperature;
		}

		public void setTemperature(Float temperature) {
			this.temperature = temperature;
		}

		public Double getHumidity() {
			return humidity;
		}

		public void setHumidity(Double humidity) {
			this.humidity = humidity;
		}
	}

	@Entity(tableName = "sqltoy_iotdb_probe")
	@Sharding(db = @Strategy(name = "routeToIotdbByShard", fields = { "time" }))
	public static class ShardedProbeVO extends ProbeVO {
		private static final long serialVersionUID = 1L;
	}

	/**
	 * identity 主键策略实体:INSERT 不含主键列,依赖库端自增。
	 * 只保留一个 @Id:@Id 默认 strategy="assign" 非空,多个 @Id 会相互覆盖 idStrategy。
	 */
	@Entity(tableName = "sqltoy_iotdb_probe")
	public static class IdentityProbeVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id(strategy = "identity")
		@Column(name = "time")
		private Timestamp time;

		@Column(name = "device_id")
		private String deviceId;

		@Column(name = "model")
		private String model;

		@Column(name = "temperature")
		private Float temperature;

		@Column(name = "humidity")
		private Double humidity;

		public Timestamp getTime() {
			return time;
		}

		public void setTime(Timestamp time) {
			this.time = time;
		}

		public String getDeviceId() {
			return deviceId;
		}

		public void setDeviceId(String deviceId) {
			this.deviceId = deviceId;
		}

		public String getModel() {
			return model;
		}

		public void setModel(String model) {
			this.model = model;
		}

		public Float getTemperature() {
			return temperature;
		}

		public void setTemperature(Float temperature) {
			this.temperature = temperature;
		}

		public Double getHumidity() {
			return humidity;
		}

		public void setHumidity(Double humidity) {
			this.humidity = humidity;
		}
	}

	/**
	 * sequence 主键策略实体:DefaultDialect 对 sequence 允许主键赋值(isAssignPK=true),
	 * 主键未赋值时仍走 sequence 表达式。
	 */
	@Entity(tableName = "sqltoy_iotdb_probe")
	public static class SequenceProbeVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id(strategy = "sequence", sequence = "sqltoy_iotdb_seq")
		@Column(name = "time")
		private Timestamp time;

		@Column(name = "device_id")
		private String deviceId;

		@Column(name = "model")
		private String model;

		@Column(name = "temperature")
		private Float temperature;

		@Column(name = "humidity")
		private Double humidity;

		public Timestamp getTime() {
			return time;
		}

		public void setTime(Timestamp time) {
			this.time = time;
		}

		public String getDeviceId() {
			return deviceId;
		}

		public void setDeviceId(String deviceId) {
			this.deviceId = deviceId;
		}

		public String getModel() {
			return model;
		}

		public void setModel(String model) {
			this.model = model;
		}

		public Float getTemperature() {
			return temperature;
		}

		public void setTemperature(Float temperature) {
			this.temperature = temperature;
		}

		public Double getHumidity() {
			return humidity;
		}

		public void setHumidity(Double humidity) {
			this.humidity = humidity;
		}
	}

	/**
	 * 分库场景测试策略:不论决策字段值,固定路由到传入的 IoTDB 数据源。
	 */
	public static class RouteToIoTDBShardingStrategy implements ShardingStrategy {
		private final DataSource target;

		private final AtomicInteger routeCalls = new AtomicInteger();

		public RouteToIoTDBShardingStrategy(DataSource target) {
			this.target = target;
		}

		@Override
		public String getShardingTable(SqlToyContext sqlToyContext, Class entityClass, String baseTableName,
				String decisionType, IgnoreCaseLinkedMap<String, Object> paramsMap) {
			return null;
		}

		@Override
		public ShardingDBModel getShardingDB(SqlToyContext sqlToyContext, Class entityClass, String tableOrSql,
				String decisionType, IgnoreCaseLinkedMap<String, Object> paramsMap) {
			routeCalls.incrementAndGet();
			ShardingDBModel model = new ShardingDBModel();
			model.setDataSource(target);
			return model;
		}

		@Override
		public void initialize() {
		}

		public int getRouteCalls() {
			return routeCalls.get();
		}
	}

	@BeforeAll
	public static void init() throws Exception {
		File cfg = new File("target/iotdb-probe.properties");
		if (!cfg.exists()) {
			org.junit.jupiter.api.Assumptions.abort("iotdb probe not configured, skipped: " + cfg.getPath());
		}
		Properties p = new Properties();
		try (InputStream in = new FileInputStream(cfg)) {
			p.load(in);
		}
		String url = p.getProperty("url");
		if (url == null || !url.contains("sql_dialect=table")) {
			org.junit.jupiter.api.Assumptions.abort("iotdb probe url must declare sql_dialect=table: " + url);
		}
		Class.forName("org.apache.iotdb.jdbc.IoTDBDriver");
		try {
			conn = DriverManager.getConnection(url, p.getProperty("username"), p.getProperty("password"));
		} catch (Exception e) {
			org.junit.jupiter.api.Assumptions.abort("iotdb not reachable, skipped: " + e.getMessage());
		}
		try (Statement st = conn.createStatement()) {
			st.execute("drop table if exists sqltoy_iotdb_probe");
			st.execute("create table sqltoy_iotdb_probe (time TIMESTAMP TIME, device_id STRING TAG, "
					+ "model STRING ATTRIBUTE, temperature FLOAT FIELD, humidity DOUBLE FIELD)");
			for (int i = 1; i <= 5; i++) {
				st.execute("insert into sqltoy_iotdb_probe (time, device_id, model, temperature, humidity) values ("
						+ "'2026-01-01 00:00:0" + i + "', 'd" + (i % 2 + 1) + "', 'm1', " + (10 + i) + ".0, "
						+ (100 + i) + ".0)");
			}
		}
		profile = DataSourceUtils.getDBProfile(conn);
		dataSource = new IoTDBDataSource();
		dataSource.setUrl(url);
		dataSource.setUser(p.getProperty("username"));
		dataSource.setPassword(p.getProperty("password"));
		context = new SqlToyContext();
		context.setConnectionFactory(new SimpleConnectionFactory());
		context.setDefaultDataSource(dataSource);
		lightDao = new DefaultLightDaoImpl(context);
		available = true;
	}

	@AfterAll
	public static void destroy() throws Exception {
		if (conn != null) {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table if exists sqltoy_iotdb_probe");
			} catch (Exception e) {
				// ignore
			}
			conn.close();
		}
	}

	private Object querySingle(String sql) throws Exception {
		try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
			rs.next();
			return rs.getObject(1);
		}
	}

	@Test
	public void tableJdbcUrlIsDetectedAsIoTDB() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		assertEquals(DataSourceUtils.Dialect.IOTDB, DataSourceUtils.getCurrentDBDialect(conn),
				"jdbc:iotdb: 且 sql_dialect=table 应识别为 iotdb");
		assertEquals(DBType.IOTDB, DataSourceUtils.getDBType(conn), "dbType 应为 IOTDB");
		assertEquals(DBType.IOTDB, profile.getDbType(), "连接档案 dbType 应为 IOTDB");
		assertTrue(conn.getMetaData().getURL().toLowerCase().contains("sql_dialect=table"),
				"连接元数据应保留表模型 URL 参数");
	}

	@Test
	public void paginationUsesOffsetBeforeLimit() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String sql = "select time, device_id, temperature from sqltoy_iotdb_probe order by time";
		SqlToyConfig config = new SqlToyConfig("iotdb");
		config.setSql(sql);
		QueryResult page = new IoTDBDialect().findPageBySql(context, config, new QueryExecutor(sql), null, 2L, 2, conn,
				profile, 500, -1);
		List<?> rows = (List<?>) page.getRows();
		assertEquals(2, rows.size(), "第二页应返回2行");
		// 第3、4行(1-based)按 time 升序: device_id 分别应为 d2、d1
		assertEquals("d2", String.valueOf(((List<?>) rows.get(0)).get(1)), "第二页第1行");
		assertEquals("d1", String.valueOf(((List<?>) rows.get(1)).get(1)), "第二页第2行");
	}

	@Test
	public void fullPagePipelineWithCount() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String sql = "select time, device_id, temperature from sqltoy_iotdb_probe "
				+ "where temperature < 16 order by time";
		SqlToyConfig config = new SqlToyConfig("iotdb_page_probe", sql);
		QueryResult page = DialectFactory.getInstance().findPage(context, new QueryExecutor(sql), config, 2L, 2,
				Boolean.FALSE, dataSource);
		assertEquals(5L, page.getRecordCount(), "count 查询应返回初始5行");
		assertEquals(2, page.getRows().size(), "第二页应返回2行");
		assertEquals(2L, page.getPageNo(), "页号应保持2");
	}

	@Test
	public void namedParameterQueryThroughPipeline() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String sql = "select device_id, temperature from sqltoy_iotdb_probe "
				+ "where device_id = :deviceId and temperature < 16 order by time";
		SqlToyConfig config = new SqlToyConfig("iotdb_named_probe", sql);
		QueryExecutor executor = new QueryExecutor(sql).names("deviceId").values("d1");
		QueryResult result = DialectFactory.getInstance().findByQuery(context, executor, config, null, dataSource);
		assertEquals(2, result.getRows().size(), "命名参数查询应返回d1的2行");
	}

	@Test
	public void fetchStreamReturnsRowsThroughIoTDBPreparedStatementOverload() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		final List<String> deviceIds = new ArrayList<>();
		final int[] lifecycle = new int[3];
		String sql = "select device_id, temperature from sqltoy_iotdb_probe "
				+ "where temperature < ? order by time";
		lightDao.fetchStream(new QueryExecutor(sql).values(16.0), new StreamResultHandler() {
			@Override
			public void start(String[] columnsLabels, String[] columnsTypes) {
				lifecycle[0]++;
			}

			@Override
			public void consume(Object row, int rowIndex) {
				lifecycle[1]++;
				deviceIds.add(String.valueOf(((List<?>) row).get(0)));
			}

			@Override
			public void end() {
				lifecycle[2]++;
			}
		});
		assertEquals(1, lifecycle[0], "流式查询 start 应回调1次");
		assertEquals(5, lifecycle[1], "初始5条低温记录应全部逐行回调");
		assertEquals(1, lifecycle[2], "流式查询 end 应回调1次");
		assertEquals(5, deviceIds.size(), "流式查询应返回5行");
		assertEquals("d2", deviceIds.get(0), "第1行设备应一致");
		assertEquals("d1", deviceIds.get(1), "第2行设备应一致");
	}

	@Test
	public void virtualTableMacroTablelessSelectWorksOnIoTDB() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String sql = SqlConfigParseUtils
				.parseSqlToyConfig("select 1 v from @virtualTable() where 1=1", "iotdb",
						org.sagacity.sqltoy.config.model.SqlType.search)
				.getSql("iotdb");
		assertFalse(sql.contains("@virtualTable"), "IoTDB 支持无 FROM 查询,宏应被剔除:" + sql);
		assertFalse(sql.toLowerCase().contains(" from "), "剔除型方言不应生成伪表:" + sql);
		QueryResult result = DialectFactory.getInstance().findByQuery(context, new QueryExecutor(sql),
				new SqlToyConfig("iotdb_virtual_table_probe", sql), null, dataSource);
		assertEquals(1, result.getRows().size(), "无 FROM 查询应返回1行");
		assertEquals(1, ((Number) ((List<?>) result.getRows().get(0)).get(0)).intValue(), "无 FROM 查询值应为1");
	}

	@Test
	public void findTopBySql() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String sql = "select device_id, temperature from sqltoy_iotdb_probe "
				+ "where temperature < 16 order by time";
		SqlToyConfig config = new SqlToyConfig("iotdb_top_probe", sql);
		QueryResult top = new IoTDBDialect().findTopBySql(context, config, new QueryExecutor(sql), null, 2, conn,
				profile, 500, -1);
		assertEquals(2, top.getRows().size(), "top 2 应返回2行");
	}

	@Test
	public void findBySqlIgnoresRequestedRowLock() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		// 只取初始5行(批写用例的温度为21+),避免用例执行顺序影响断言
		String sql = "select device_id from sqltoy_iotdb_probe where temperature < 16 order by time";
		SqlToyConfig config = new SqlToyConfig("iotdb");
		config.setSql(sql);
		QueryExecutor executor = new QueryExecutor(sql);
		QueryResult result = new IoTDBDialect().findBySql(context, config, sql, null, executor.getInnerModel(), null,
				conn, LockMode.UPGRADE, profile, 500, -1);
		assertNotNull(result.getRows(), "查询结果不应为空指针");
		assertEquals(5, result.getRows().size(), "带锁查询应被降级为普通读并返回全部5行");
	}

	@Test
	public void entitySaveAllBatchWritesRows() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		long before = ((Number) querySingle("select count(1) from sqltoy_iotdb_probe")).longValue();
		List<ProbeVO> batch = new ArrayList<>();
		for (int i = 1; i <= 3; i++) {
			ProbeVO vo = new ProbeVO();
			vo.setTime(Timestamp.valueOf("2026-01-02 00:00:0" + i));
			vo.setDeviceId("batch" + i);
			vo.setModel("m2");
			vo.setTemperature(20.0f + i);
			vo.setHumidity(200.0 + i);
			batch.add(vo);
		}
		Long saved = new IoTDBDialect().saveAll(context, batch, 10, null, conn, profile, Boolean.TRUE, null);
		assertEquals(3L, saved.longValue(), "saveAll 应返回批量写入条数");
		long after = ((Number) querySingle("select count(1) from sqltoy_iotdb_probe")).longValue();
		assertEquals(before + 3, after, "IoTDB 表模型应新增3行");
	}

	@Test
	public void singleRowSaveAllReturnsOne() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		ProbeVO vo = new ProbeVO();
		vo.setTime(Timestamp.valueOf("2026-01-04 00:00:01"));
		vo.setDeviceId("single");
		vo.setModel("m4");
		vo.setTemperature(40.0f);
		vo.setHumidity(400.0);
		Long saved = new IoTDBDialect().saveAll(context, java.util.Collections.singletonList(vo), 10, null, conn,
				profile, Boolean.TRUE, null);
		assertEquals(1L, saved.longValue(), "单行saveAll应返回1(IoTDB executeUpdate恒返回0时按1行计)");
	}

	@Test
	public void lightDaoBatchSaveAndLoad() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		List<ProbeVO> batch = new ArrayList<>();
		for (int i = 1; i <= 2; i++) {
			ProbeVO vo = new ProbeVO();
			vo.setTime(Timestamp.valueOf("2026-01-03 00:00:0" + i));
			vo.setDeviceId("dao" + i);
			vo.setModel("m3");
			vo.setTemperature(30.0f + i);
			vo.setHumidity(300.0 + i);
			batch.add(vo);
		}
		Long saved = lightDao.saveAll(batch);
		assertEquals(2L, saved.longValue(), "LightDao.saveAll 应返回2");
		ProbeVO key = new ProbeVO();
		key.setTime(batch.get(0).getTime());
		key.setDeviceId("dao1");
		ProbeVO loaded = lightDao.load(key);
		assertNotNull(loaded, "按时间+设备复合主键应能加载回实体");
		assertEquals("dao1", loaded.getDeviceId(), "加载实体设备号应一致");
		assertEquals(31.0f, loaded.getTemperature().floatValue(), 0.0001f, "加载实体温度应一致");
	}

	@Test
	public void lightDaoSingleSave() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		ProbeVO vo = new ProbeVO();
		vo.setTime(Timestamp.valueOf("2026-01-06 00:00:01"));
		vo.setDeviceId("singleDao");
		vo.setModel("m6");
		vo.setTemperature(60.0f);
		vo.setHumidity(600.0);
		lightDao.save(vo);
		assertEquals(1L, ((Number) querySingle(
				"select count(1) from sqltoy_iotdb_probe where device_id = 'singleDao'")).longValue(),
				"LightDao.save 单条写入应落库");
	}

	@Test
	public void compositeKeyLoadsSameMillisecondDevices() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		Timestamp ts = Timestamp.valueOf("2026-01-07 00:00:00.123");
		ProbeVO a = new ProbeVO();
		a.setTime(ts);
		a.setDeviceId("sameA");
		a.setModel("m7");
		a.setTemperature(78.0f);
		a.setHumidity(700.0);
		ProbeVO b = new ProbeVO();
		b.setTime(ts);
		b.setDeviceId("sameB");
		b.setModel("m7");
		b.setTemperature(89.0f);
		b.setHumidity(701.0);
		lightDao.saveAll(java.util.Arrays.asList(a, b));
		ProbeVO keyB = new ProbeVO();
		keyB.setTime(ts);
		keyB.setDeviceId("sameB");
		ProbeVO loadedB = lightDao.load(keyB);
		assertNotNull(loadedB, "完整复合主键加载应命中");
		assertEquals("sameB", loadedB.getDeviceId(), "加载设备应一致");
		assertEquals(89.0f, loadedB.getTemperature().floatValue(), 0.0001f, "同毫秒第二台设备温度应为89");
		assertEquals(ts.getTime(), loadedB.getTime().getTime(), "毫秒精度应保留");
		ProbeVO keyA = new ProbeVO();
		keyA.setTime(ts);
		keyA.setDeviceId("sameA");
		List<ProbeVO> loaded = lightDao.loadAll(java.util.Arrays.asList(keyA, keyB));
		assertEquals(2, loaded.size(), "同一毫秒两台设备应批量加载2条");
		boolean foundA = false;
		boolean foundB = false;
		for (ProbeVO vo : loaded) {
			if ("sameA".equals(vo.getDeviceId())) {
				foundA = true;
				assertEquals(78.0f, vo.getTemperature().floatValue(), 0.0001f, "sameA 温度应为78");
			} else if ("sameB".equals(vo.getDeviceId())) {
				foundB = true;
				assertEquals(89.0f, vo.getTemperature().floatValue(), 0.0001f, "sameB 温度应为89");
			}
		}
		assertTrue(foundA && foundB, "loadAll 应分别返回 sameA/sameB");
	}

	@Test
	public void transactionEntryRejectsIoTDB() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		AtomicInteger callbackRuns = new AtomicInteger();
		DataAccessException ex = assertThrows(DataAccessException.class, () -> DBTransUtils.doTrans(dataSource, () -> {
			callbackRuns.incrementAndGet();
			lightDao.executeSql("insert into sqltoy_iotdb_probe (time, device_id, model, temperature, humidity) "
					+ "values ('2026-03-01 00:00:01', 'tx_row', 'm8', 80.0, 800.0)");
			throw new IllegalStateException("transaction callback must not run");
		}));
		assertEquals(0, callbackRuns.get(), "事务回调不应执行");
		Throwable root = ex.getRootCause() == null ? ex : ex.getRootCause();
		assertTrue(root instanceof UnsupportedOperationException, "根因应为 UnsupportedOperationException,实际:" + root);
		assertTrue(root.getMessage().contains("IoTDB"), "异常应说明 IoTDB 不支持事务:" + root.getMessage());
		assertEquals(0L, ((Number) querySingle(
				"select count(1) from sqltoy_iotdb_probe where device_id = 'tx_row'")).longValue(),
				"事务入口拒绝后不应写入数据");
	}

	@Test
	public void saveOrUpdateRejectsCompleteKeyAndEmptyTag() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		Timestamp ts = Timestamp.valueOf("2026-03-02 00:00:01");
		ProbeVO complete = new ProbeVO();
		complete.setTime(ts);
		complete.setDeviceId("su_complete");
		complete.setModel("m9");
		complete.setTemperature(90.0f);
		complete.setHumidity(900.0);
		DataAccessException exComplete = assertThrows(DataAccessException.class,
				() -> lightDao.saveOrUpdate(complete));
		Throwable rootComplete = exComplete.getRootCause() == null ? exComplete : exComplete.getRootCause();
		assertTrue(rootComplete.getMessage().contains("saveOrUpdate"),
				"完整主键应命中原生方言拒绝:" + rootComplete.getMessage());
		assertEquals(0L, ((Number) querySingle(
				"select count(1) from sqltoy_iotdb_probe where device_id = 'su_complete'")).longValue(),
				"完整主键 saveOrUpdate 不应写入");
		// TAG 为空:回退 save 后由 IoTDB 主键缺项规则拒绝,不写出 TAG 为 null 的记录
		ProbeVO emptyTag = new ProbeVO();
		emptyTag.setTime(ts);
		emptyTag.setDeviceId(null);
		emptyTag.setModel("m9");
		emptyTag.setTemperature(91.0f);
		emptyTag.setHumidity(900.0);
		DataAccessException exEmptyTag = assertThrows(DataAccessException.class,
				() -> lightDao.saveOrUpdate(emptyTag));
		assertTrue(exEmptyTag.getMessage().contains("TAG"),
				"TAG 为空应在回退 save 时拒绝:" + exEmptyTag.getMessage());
		assertEquals(0L, ((Number) querySingle(
				"select count(1) from sqltoy_iotdb_probe where temperature = 91.0")).longValue(),
				"TAG 为空 saveOrUpdate 不应写入");
		// 时间为空:自动填充当前时间后回退 save 写入
		ProbeVO emptyTime = new ProbeVO();
		emptyTime.setTime(null);
		emptyTime.setDeviceId("su_empty_time");
		emptyTime.setModel("m9");
		emptyTime.setTemperature(92.0f);
		emptyTime.setHumidity(900.0);
		assertEquals(1L, lightDao.saveOrUpdate(emptyTime).longValue(), "时间为空应自动填充并回退 save");
		assertNotNull(emptyTime.getTime(), "自动填充的时间应回写到实体");
		assertEquals(1L, ((Number) querySingle(
				"select count(1) from sqltoy_iotdb_probe where device_id = 'su_empty_time'")).longValue(),
				"时间为空 saveOrUpdate 应写入 1 行");
	}

	@Test
	public void shardedSaveOrUpdateAppliesTargetDialectRulesOnFallback() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		JdbcDataSource h2 = new JdbcDataSource();
		h2.setURL("jdbc:h2:mem:iotdb_shard_guard;DB_CLOSE_DELAY=-1");
		h2.setUser("sa");
		h2.setPassword("");
		try (Connection h2Conn = h2.getConnection(); Statement st = h2Conn.createStatement()) {
			st.execute("drop table if exists sqltoy_iotdb_probe");
			st.execute("create table sqltoy_iotdb_probe (time timestamp, device_id varchar(32), model varchar(32),"
					+ " temperature float, humidity double)");
		}
		Map<String, ShardingStrategy> strategies = new HashMap<>();
		RouteToIoTDBShardingStrategy strategy = new RouteToIoTDBShardingStrategy(dataSource);
		strategies.put("routeToIotdbByShard", strategy);
		SqlToyContext shardContext = new SqlToyContext();
		shardContext.setConnectionFactory(new SimpleConnectionFactory());
		shardContext.setDefaultDataSource(h2);
		shardContext.setShardingStrategys(strategies);
		ShardedProbeVO vo = new ShardedProbeVO();
		vo.setTime(Timestamp.valueOf("2026-03-02 00:00:01"));
		vo.setDeviceId(null);
		vo.setModel("shard");
		vo.setTemperature(91.0f);
		vo.setHumidity(910.0);
		DataAccessException ex = assertThrows(DataAccessException.class,
				() -> DialectFactory.getInstance().saveOrUpdate(shardContext, vo, null, h2));
		// 默认数据源是 H2,但主键缺项规则按实际目标分片(IoTDB)的方言执行:TAG 为空拒绝
		assertTrue(ex.getMessage().contains("TAG"), "分片目标为 IoTDB 时应按 IoTDB 的 TAG 校验拒绝:" + ex.getMessage());
		assertEquals(1, strategy.getRouteCalls(), "方言判断与执行应复用同一次分片路由");
		assertEquals(0L, ((Number) querySingle(
				"select count(1) from sqltoy_iotdb_probe where temperature = 91.0")).longValue(),
				"默认 H2 + 实际分片 IoTDB 时 TAG 为空不应写入 IoTDB");
		try (Connection h2Conn = h2.getConnection(); Statement st = h2Conn.createStatement();
				ResultSet rs = st.executeQuery(
						"select count(*) from sqltoy_iotdb_probe where temperature = 91.0")) {
			rs.next();
			assertEquals(0L, rs.getLong(1), "默认 H2 数据源也不应被写入");
		}
	}

	@Test
	public void singleSaveFillsEmptyTimeAndRejectsEmptyTag() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		// 显式 save:时间为空自动填充当前时间后写入
		ProbeVO emptyTime = new ProbeVO();
		emptyTime.setTime(null);
		emptyTime.setDeviceId("save_empty_time");
		emptyTime.setModel("m9");
		emptyTime.setTemperature(93.0f);
		emptyTime.setHumidity(900.0);
		lightDao.save(emptyTime);
		assertNotNull(emptyTime.getTime(), "自动填充的时间应回写到实体");
		assertEquals(1L, ((Number) querySingle(
				"select count(1) from sqltoy_iotdb_probe where device_id = 'save_empty_time'")).longValue(),
				"时间为空的单条 save 应写入 1 行");
		// 显式 save:TAG 为空拒绝(数据库自身不拦截,会写出 device_id 为 null 的记录)
		ProbeVO emptyTag = new ProbeVO();
		emptyTag.setTime(Timestamp.valueOf("2026-03-02 00:00:02"));
		emptyTag.setDeviceId(null);
		emptyTag.setModel("m9");
		emptyTag.setTemperature(94.0f);
		emptyTag.setHumidity(900.0);
		DataAccessException ex = assertThrows(DataAccessException.class, () -> lightDao.save(emptyTag));
		assertTrue(ex.getMessage().contains("TAG"), "TAG 为空的单条 save 应拒绝:" + ex.getMessage());
		assertEquals(0L, ((Number) querySingle(
				"select count(1) from sqltoy_iotdb_probe where temperature = 94.0")).longValue(),
				"TAG 为空的单条 save 不应写入");
	}

	@Test
	public void publicPageThirdPagePositionalAndNamed() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String positionalSql = "select device_id, temperature from sqltoy_iotdb_probe "
				+ "where temperature < ? order by time";
		QueryExecutor positional = new QueryExecutor(positionalSql).values(16.0);
		assertThirdPage(lightDao.findPageByQuery(new Page(2, 3), positional));
		String namedSql = "select device_id, temperature from sqltoy_iotdb_probe "
				+ "where temperature < :maxTemp order by time";
		QueryExecutor named = new QueryExecutor(namedSql).names("maxTemp").values(16.0);
		assertThirdPage(lightDao.findPageByQuery(new Page(2, 3), named));
	}

	private void assertThirdPage(QueryResult result) {
		List<?> rows = (List<?>) result.getRows();
		assertEquals(1, rows.size(), "第3页应只返回1行");
		List<?> row = (List<?>) rows.get(0);
		assertEquals("d2", String.valueOf(row.get(0)), "第5行设备应为d2");
		assertEquals(15.0f, ((Number) row.get(1)).floatValue(), 0.0001f, "第5行温度应为15");
	}

	private static List<String> deviceColumn(QueryResult result) {
		List<String> devices = new ArrayList<>();
		if (result.getRows() != null) {
			for (Object row : (List<?>) result.getRows()) {
				devices.add(String.valueOf(((List<?>) row).get(0)));
			}
		}
		return devices;
	}

	/**
	 * 分页边界与复杂形态真库回归:超界页/超大页、UNION ALL(尾缀 offset/limit 作用于整个集合)、
	 * CTE、@fast 尾段位置参数、并行 count。用独立临时表(5行,按 time 升序设备 d2,d1,d2,d1,d2,
	 * 温度11..15),避免共享探针表被其它用例追加的高温度行干扰 union/计数断言。
	 */
	@Test
	public void paginationBoundaryUnionCteFastAndParallel() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String table = "sqltoy_iotdb_page_boundary";
		lightDao.executeSql("drop table if exists " + table);
		lightDao.executeSql("create table " + table
				+ " (time TIMESTAMP TIME, device_id STRING TAG, temperature INT32 FIELD)");
		try {
			for (int i = 1; i <= 5; i++) {
				lightDao.executeSql("insert into " + table + " (time, device_id, temperature) values "
						+ "('2026-01-01 00:00:0" + i + "', 'd" + (i % 2 + 1) + "', " + (10 + i) + ")");
			}
			String baseSql = "select device_id, temperature from " + table
					+ " where temperature < :maxTemp order by time";
			// 超界页:0行但count保持全量
			QueryResult over = lightDao.findPageByQuery(new Page(2, 10),
					new QueryExecutor(baseSql).names("maxTemp").values(16.0));
			assertTrue(deviceColumn(over).isEmpty(), "超界页应无数据");
			assertEquals(5L, over.getRecordCount(), "超界页count仍为全量5");
			// 超大页:一次取全
			QueryResult big = lightDao.findPageByQuery(new Page(100, 1),
					new QueryExecutor(baseSql).names("maxTemp").values(16.0));
			assertEquals(5, big.getRows().size(), "超大页应返回全部5行");
			// UNION ALL:IoTDB 尾缀 offset/limit 作用于整个集合(不同于CH/Impala绑定末分支),order by保证确定性
			String unionSql = "select device_id from " + table + " where temperature < 13 "
					+ "union all select device_id from " + table + " where temperature >= 13 order by device_id";
			QueryResult union = lightDao.findPageByQuery(new Page(2, 2), new QueryExecutor(unionSql));
			assertEquals(List.of("d2", "d2"), deviceColumn(union), "union第2页应为排序后第3、4行");
			assertEquals(5L, union.getRecordCount(), "union count应为两分支合计5");
			// CTE
			String cteSql = "with w as (select device_id, temperature from " + table + ") "
					+ "select device_id from w where temperature > 12 order by temperature";
			QueryResult cte = lightDao.findPageByQuery(new Page(2, 2), new QueryExecutor(cteSql));
			assertEquals(List.of("d2"), deviceColumn(cte), "CTE第2页应只剩第3行");
			assertEquals(3L, cte.getRecordCount(), "CTE count应为3");
			// @fast 尾段位置参数:分页参数插在尾段参数之前
			String fastSql = "select t.device_id from @fast(select device_id, temperature from " + table
					+ " where temperature > ? order by temperature) t where t.temperature < ?";
			QueryResult fast = lightDao.findPageByQuery(new Page(2, 2),
					new QueryExecutor(fastSql).values(11.0, 100.0));
			assertEquals(List.of("d1", "d2"), deviceColumn(fast), "@fast第2页应为内层第3、4行");
			assertEquals(4L, fast.getRecordCount(), "@fast count应为内层4行");
			// 并行count:config须解析命名参数;守护线程避免JVM滞留
			ExecutorService pool = Executors.newFixedThreadPool(2, r -> {
				Thread t = new Thread(r);
				t.setDaemon(true);
				return t;
			});
			context.setTaskExecutor(pool);
			try {
				SqlToyConfig pcfg = SqlConfigParseUtils.parseSqlToyConfig(baseSql, "iotdb", SqlType.search);
				pcfg.setPageOptimize(new PageOptimize().parallel(true));
				QueryResult parallel = DialectFactory.getInstance().findPage(context,
						new QueryExecutor(baseSql).names("maxTemp").values(16.0), pcfg, 2L, 2, Boolean.FALSE,
						dataSource);
				assertEquals(List.of("d2", "d1"), deviceColumn(parallel), "并行分页第2页应为第3、4行");
				assertEquals(5L, parallel.getRecordCount(), "并行count应为5");
			} finally {
				context.setTaskExecutor(null);
				pool.shutdownNow();
			}
		} finally {
			lightDao.executeSql("drop table if exists " + table);
		}
	}

	@Test
	public void rawSqlExecuteThroughLightDao() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		lightDao.executeSql("insert into sqltoy_iotdb_probe (time, device_id, model, temperature, humidity) "
				+ "values ('2026-01-05 00:00:01', 'raw', 'm5', 50.0, 500.0)");
		assertEquals(1L,
				((Number) querySingle("select count(1) from sqltoy_iotdb_probe where device_id = 'raw'")).longValue(),
				"executeSql 原始SQL应能写入表模型");
	}

	@Test
	public void rawDdlExecuteThroughLightDao() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		try {
			lightDao.executeSql("drop table if exists sqltoy_iotdb_raw_ddl");
			lightDao.executeSql("create table sqltoy_iotdb_raw_ddl (device_id STRING TAG, v FLOAT FIELD)");
			assertEquals(0L, ((Number) querySingle("select count(1) from sqltoy_iotdb_raw_ddl")).longValue(),
					"executeSql 原始DDL应能建表");
		} finally {
			lightDao.executeSql("drop table if exists sqltoy_iotdb_raw_ddl");
		}
	}

	@Test
	public void executeSqlReturnsOneWhenDriverReportsZeroRows() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		Long affected = lightDao.executeSql(
				"insert into sqltoy_iotdb_probe (time, device_id, model, temperature, humidity) "
						+ "values ('2026-05-01 00:00:01', 'execCount', 'm11', 110.0, 1100.0)");
		assertEquals(1L, affected.longValue(), "IoTDB executeUpdate 恒返回0时应按1行计");
		assertEquals(1L,
				((Number) querySingle("select count(1) from sqltoy_iotdb_probe where device_id = 'execCount'"))
						.longValue(),
				"executeSql 应真实落库");
	}

	/**
	 * IoTDB executeUpdate 恒返回0:仅 INSERT 按1行兜底,UPDATE/DELETE/DDL 保留驱动原值0,
	 * 避免0行匹配的更新/删除及DDL被虚报为1行。用独立临时表,不干扰共享探针表计数。
	 */
	@Test
	public void executeSqlRowCountFallbackOnlyForInsert() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		String table = "sqltoy_iotdb_exec_count";
		lightDao.executeSql("drop table if exists " + table);
		lightDao.executeSql("create table " + table
				+ " (time TIMESTAMP TIME, device_id STRING TAG, model STRING ATTRIBUTE, v INT32 FIELD)");
		try {
			assertEquals(1L, lightDao.executeSql("insert into " + table
					+ " (time, device_id, model, v) values ('2026-01-01 00:00:01', 'd1', 'm1', 1)").longValue(),
					"INSERT 应按1行兜底");
			assertEquals(0L, lightDao.executeSql(
					"update " + table + " set model='m2' where device_id='nope'").longValue(),
					"0行匹配的UPDATE不应虚报为1");
			assertEquals(0L, lightDao.executeSql(
					"delete from " + table + " where device_id='nope'").longValue(),
					"0行匹配的DELETE不应虚报为1");
			assertEquals(0L, lightDao.executeSql("create table " + table
					+ "_ddl (time TIMESTAMP TIME, device_id STRING TAG, v INT32 FIELD)").longValue(),
					"DDL不应虚报为1");
			lightDao.executeSql("drop table " + table + "_ddl");
		} finally {
			lightDao.executeSql("drop table if exists " + table);
		}
	}

	@Test
	public void insertReturnPrimaryKeyIsRejectedForIoTDB() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		ProbeVO vo = new ProbeVO();
		vo.setTime(Timestamp.valueOf("2026-05-02 00:00:01"));
		vo.setDeviceId("pkReturn");
		vo.setModel("m12");
		vo.setTemperature(120.0f);
		vo.setHumidity(1200.0);
		DataAccessException ex = assertThrows(DataAccessException.class,
				() -> lightDao.insertReturnPrimaryKey(
						"insert into sqltoy_iotdb_probe (time, device_id, model, temperature, humidity) "
								+ "values (:time, :deviceId, :model, :temperature, :humidity)",
						vo, "time"));
		Throwable root = ex.getRootCause() == null ? ex : ex.getRootCause();
		assertTrue(root instanceof UnsupportedOperationException,
				"根因应为 UnsupportedOperationException,实际:" + root);
		assertTrue(root.getMessage().contains("IoTDB"), "异常应说明 IoTDB 无生成键回填:" + root.getMessage());
		assertEquals(0L,
				((Number) querySingle("select count(1) from sqltoy_iotdb_probe where device_id = 'pkReturn'"))
						.longValue(),
				"拒绝后不应写入数据");
	}

	@Test
	public void identityStrategySaveIsRejectedWithClearMessage() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		IdentityProbeVO vo = new IdentityProbeVO();
		vo.setTime(Timestamp.valueOf("2026-05-03 00:00:01"));
		vo.setDeviceId("identityPk");
		vo.setModel("m13");
		vo.setTemperature(130.0f);
		vo.setHumidity(1300.0);
		DataAccessException ex = assertThrows(DataAccessException.class, () -> lightDao.save(vo));
		Throwable root = ex.getRootCause() == null ? ex : ex.getRootCause();
		assertTrue(root instanceof UnsupportedOperationException,
				"根因应为 UnsupportedOperationException,实际:" + root);
		assertTrue(root.getMessage().contains("IoTDB"), "异常应说明 IoTDB 无自增主键:" + root.getMessage());
		assertEquals(0L,
				((Number) querySingle("select count(1) from sqltoy_iotdb_probe where device_id = 'identityPk'"))
						.longValue(),
				"拒绝后不应写入数据");
	}

	@Test
	public void sequenceStrategySaveKeepsSingleArgPrepareStatement() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		SequenceProbeVO vo = new SequenceProbeVO();
		vo.setDeviceId("sequencePk");
		vo.setModel("m14");
		vo.setTemperature(140.0f);
		vo.setHumidity(1400.0);
		// 主键未赋值:时间为空由 IoTDBDialect.save 自动填充当前时间(sequence 策略在 DefaultDialect 允许主键赋值,
		// 不触发拒绝守卫),随后必须走单参 prepareStatement;驱动不支持的重载一旦被调用会直接抛
		// "Does not support prepareStatement",因此写入成功即证明未暴露该重载
		lightDao.save(vo);
		assertNotNull(vo.getTime(), "时间为空应自动填充当前时间");
		assertEquals(1L,
				((Number) querySingle("select count(1) from sqltoy_iotdb_probe where device_id = 'sequencePk'"))
						.longValue(),
				"sequence 策略实体时间为空应自动填充后写入");
	}

	@Test
	public void identityStrategySaveAllIsRejectedWithoutSilentWrite() throws Exception {
		assertTrue(available, "探针环境不可用,跳过");
		IdentityProbeVO vo = new IdentityProbeVO();
		vo.setTime(Timestamp.valueOf("2026-05-04 00:00:01"));
		vo.setDeviceId("identityBatch");
		vo.setModel("m15");
		vo.setTemperature(150.0f);
		vo.setHumidity(1500.0);
		// saveAll 不像 save 那样按主键赋值降级:identity 的 INSERT 不含主键列,不加守卫时 IoTDB
		// 不报错而用当前时间补齐 time(静默错写),且批量口径按行数计为写入成功
		DataAccessException ex = assertThrows(DataAccessException.class,
				() -> lightDao.saveAll(java.util.Collections.singletonList(vo)));
		Throwable root = ex.getRootCause() == null ? ex : ex.getRootCause();
		assertTrue(root instanceof UnsupportedOperationException,
				"根因应为 UnsupportedOperationException,实际:" + root);
		assertTrue(root.getMessage().contains("IoTDB"), "异常应说明 IoTDB 无自增主键:" + root.getMessage());
		assertEquals(0L,
				((Number) querySingle("select count(1) from sqltoy_iotdb_probe where device_id = 'identityBatch'"))
						.longValue(),
				"拒绝后不应写入数据");
	}
}
