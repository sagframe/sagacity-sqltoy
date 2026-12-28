package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.quarkus.QuarkusMongoQuery;
import org.sagacity.sqltoy.quarkus.deployment.support.RealServiceProbe;
import org.sagacity.sqltoy.quarkus.deployment.support.StaffQuery;
import org.sagacity.sqltoy.quarkus.deployment.support.TestDataSet;
import org.sagacity.sqltoy.quarkus.deployment.vo.StaffDocVO;
import org.sagacity.sqltoy.quarkus.deployment.vo.StatusCountVO;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;

import io.quarkus.arc.Arc;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description MongoDB 真实服务端到端验证(基类):lightDao.mongo() 经 &lt;mql&gt;
 *              完成条件过滤(fields 提取、 条件块判空剔除、$gt
 *              运算符、参数对象按属性名匹配)、缓存翻译、findTop、findPage、聚合管道, 底层由扩展内置的
 *              QuarkusMongoQuery 驱动。容器由 docker/docker-compose.yml 提供,探针取
 *              target/mongo-probe.properties,不可达时整类跳过。
 *              <p>
 *              QuarkusMongoQuery 有三条连接来源路径,分别由 {@link MongoDatabaseBeanTest}、
 *              {@link MongoContainerClientTest} 与
 *              {@link MongoSelfManagedClientTest} 以不同 profile 各跑一遍全部用例。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public abstract class AbstractMongoQueryTest implements RealDbBackedTest {

	/**
	 * 探针缺失时的默认地址(与 docker/docker-compose.yml 的宿主机端口一致)
	 */
	protected static final String DEFAULT_URL = "mongodb://127.0.0.1:27018";

	private static final String DEFAULT_DATABASE = "sqltoy_quarkus";

	/**
	 * 文档集合(与 &lt;mql collection="sqltoy_staff"&gt; 对应)
	 */
	protected static final String COLLECTION = "sqltoy_staff";

	private static MongoClient seedClient;

	private static String seedDatabase;

	@Inject
	LightDao lightDao;

	@Inject
	SqlToyContext sqlToyContext;

	/**
	 * QuarkusMongoQuery 的三条连接来源路径,分别由三个子类以不同 profile 各跑一遍全部功能用例
	 */
	protected enum MongoWiring {
		/** 应用 producer 提供 MongoDatabase bean */
		DATABASE_BEAN,
		/**
		 * quarkus-mongodb-client 提供 MongoClient bean(force-default-clients=true 或有注入点)
		 */
		CLIENT_BEAN,
		/** 容器无连接 bean:按 quarkus.sqltoy.mongo-* 配置自建客户端 */
		SELF_MANAGED
	}

	/**
	 * @return 当前 profile 下期望生效的连接来源路径
	 */
	protected abstract MongoWiring expectedWiring();

	/**
	 * @return 探针配置的连接地址(各 profile 注入 quarkus.mongodb.connection-string)
	 */
	public static String connectionString() {
		return RealServiceProbe.value("mongo", "url", DEFAULT_URL);
	}

	/**
	 * @return 探针配置的库名(各 profile 与测试 producer 共用,避免重复写默认值)
	 */
	public static String databaseName() {
		return RealServiceProbe.value("mongo", "database", DEFAULT_DATABASE);
	}

	@BeforeAll
	public static void seedDocuments() {
		RealServiceProbe.assumeReachable("mongo", DEFAULT_URL);
		seedDatabase = databaseName();
		// 独立连接准备/校验数据:绕开 sqltoy 直接操作集合
		seedClient = MongoClients.create(connectionString());
		MongoCollection<Document> collection = seedClient.getDatabase(seedDatabase).getCollection(COLLECTION);
		collection.drop();
		collection.insertMany(List.of(
				new Document("staffId", "M-1").append("staffName", "张三").append("status", 1).append("age", 28),
				new Document("staffId", "M-2").append("staffName", "李四").append("status", 2).append("age", 35),
				new Document("staffId", "M-3").append("staffName", "王五").append("status", 1).append("age", 42),
				new Document("staffId", "M-4").append("staffName", "赵六").append("status", 1).append("age", 24)));
	}

	@AfterAll
	public static void cleanUp() {
		if (seedClient != null) {
			try {
				seedClient.getDatabase(seedDatabase).getCollection(COLLECTION).drop();
			} finally {
				seedClient.close();
				seedClient = null;
			}
		}
	}

	@Test
	public void wiringPathIsAsExpected() {
		boolean databaseBean = Arc.container().instance(MongoDatabase.class).isAvailable();
		boolean clientBean = Arc.container().instance(MongoClient.class).isAvailable();
		MongoWiring expected = expectedWiring();
		if (expected == MongoWiring.DATABASE_BEAN) {
			assertTrue(databaseBean, "容器中应有应用 producer 提供的 MongoDatabase bean");
		} else if (expected == MongoWiring.CLIENT_BEAN) {
			assertFalse(databaseBean, "本 profile 未提供 MongoDatabase producer");
			assertTrue(clientBean, "force-default-clients=true 时容器应注册 MongoClient bean");
		} else {
			assertFalse(databaseBean, "本 profile 不应有 MongoDatabase bean");
			assertFalse(clientBean, "无注入点且未配置 force-default-clients 时 MongoClient 合成 bean 不会被注册");
		}
		// 应用未显式配置 mongo-query-class:mongodb 驱动在 classpath 上即默认为扩展内置实现
		assertEquals(QuarkusMongoQuery.class.getName(), sqlToyContext.getMongoQueryClass());
	}

	@Test
	public void findMapsDocumentFieldsToResultTypeWithTranslate() {
		// <translate> 的字典数据来自关系库(默认数据源),先确保字典就位
		TestDataSet.seedStatusDict(lightDao);
		List<?> rows = lightDao.mongo().sql("quarkus_mongo_staff").resultType(StaffDocVO.class).find();
		assertEquals(4, rows.size());
		Map<String, StaffDocVO> byId = new HashMap<>();
		for (Object row : rows) {
			StaffDocVO vo = (StaffDocVO) row;
			byId.put(vo.getStaffId(), vo);
		}
		assertEquals(Set.of("M-1", "M-2", "M-3", "M-4"), byId.keySet());
		assertEquals("张三", byId.get("M-1").getStaffName());
		assertEquals(28, byId.get("M-1").getAge().intValue());
		// fields 中 status:statusName 另起别名,缓存翻译依据 status 列填充 statusName
		assertEquals(1, byId.get("M-1").getStatus().intValue());
		assertEquals("在职", byId.get("M-1").getStatusName());
		assertEquals("离职", byId.get("M-2").getStatusName());
	}

	@Test
	public void conditionalBlocksDropNullParams() {
		// 仅 status:其余条件块整体剔除
		List<?> byStatus = lightDao.mongo().sql("quarkus_mongo_staff").names("status").values(1)
				.resultType(StaffDocVO.class).find();
		assertEquals(3, byStatus.size());
		assertTrue(byStatus.stream().noneMatch(row -> "M-2".equals(((StaffDocVO) row).getStaffId())));
		// 首个条件块被剔除、其后的块保留:剔除后仍是合法 JSON
		List<?> byName = lightDao.mongo().sql("quarkus_mongo_staff").names("staffName").values("李四")
				.resultType(StaffDocVO.class).find();
		assertEquals(1, byName.size());
		assertEquals("M-2", ((StaffDocVO) byName.get(0)).getStaffId());
		// 参数对象:按参数名与属性名自动匹配提取
		StaffQuery query = new StaffQuery();
		query.setStatus(2);
		List<?> byEntity = lightDao.mongo().sql("quarkus_mongo_staff").entity(query).resultType(StaffDocVO.class)
				.find();
		assertEquals(1, byEntity.size());
		assertEquals("李四", ((StaffDocVO) byEntity.get(0)).getStaffName());
	}

	@Test
	public void operatorConditionFiltersByComparison() {
		// age:{$gt:@(:age)} → 年龄大于 30
		Set<String> ids = new HashSet<>();
		for (Object row : lightDao.mongo().sql("quarkus_mongo_staff").names("age").values(30)
				.resultType(StaffDocVO.class).find()) {
			ids.add(((StaffDocVO) row).getStaffId());
		}
		assertEquals(Set.of("M-2", "M-3"), ids);
	}

	@Test
	public void getOneReturnsSingleRowAndRejectsMultiple() {
		Object one = lightDao.mongo().sql("quarkus_mongo_staff").names("staffId").values("M-3")
				.resultType(StaffDocVO.class).getOne();
		assertEquals("王五", ((StaffDocVO) one).getStaffName());
		// 无匹配返回 null
		assertNull(lightDao.mongo().sql("quarkus_mongo_staff").names("staffId").values("M-NONE")
				.resultType(StaffDocVO.class).getOne());
		// 多行抛出明确异常
		assertThrows(IllegalArgumentException.class,
				() -> lightDao.mongo().sql("quarkus_mongo_staff").resultType(StaffDocVO.class).getOne());
	}

	@Test
	public void findTopLimitsRows() {
		assertEquals(2, lightDao.mongo().sql("quarkus_mongo_staff").resultType(StaffDocVO.class).findTop(2f).size());
		// topSize 小于等于 1 时按总记录数的比例提取:4 条的 50%
		assertEquals(2, lightDao.mongo().sql("quarkus_mongo_staff").resultType(StaffDocVO.class).findTop(0.5f).size());
	}

	@Test
	public void findPageSlicesRowsAndCounts() {
		// Page 构造器参数顺序为 pageSize, pageNo
		Page first = lightDao.mongo().sql("quarkus_mongo_staff").resultType(StaffDocVO.class).findPage(new Page(2, 1));
		assertEquals(4, first.getRecordCount());
		assertEquals(2, first.getRows().size());
		Page second = lightDao.mongo().sql("quarkus_mongo_staff").resultType(StaffDocVO.class).findPage(new Page(2, 2));
		assertEquals(2, second.getRows().size());
		// 两页互补且合起来是全部记录
		Set<String> ids = new HashSet<>();
		for (Object row : first.getRows()) {
			ids.add(((StaffDocVO) row).getStaffId());
		}
		for (Object row : second.getRows()) {
			assertTrue(ids.add(((StaffDocVO) row).getStaffId()), "两页记录不应重复");
		}
		assertEquals(Set.of("M-1", "M-2", "M-3", "M-4"), ids);
		// 超出末页:无记录
		Page beyond = lightDao.mongo().sql("quarkus_mongo_staff").resultType(StaffDocVO.class).findPage(new Page(2, 3));
		assertTrue(beyond.getRows() == null || beyond.getRows().isEmpty());
	}

	@Test
	public void mapResultKeepsAliasLabels() {
		TestDataSet.seedStatusDict(lightDao);
		// 不指定 resultType 时 core 返回二维 List;显式 Map 类型才按列标签包装为 Map
		List<?> rows = lightDao.mongo().sql("quarkus_mongo_staff").names("staffId").values("M-2").resultType(Map.class)
				.find();
		assertEquals(1, rows.size());
		@SuppressWarnings("unchecked")
		Map<String, Object> row = (Map<String, Object>) rows.get(0);
		assertEquals("李四", row.get("staffName"));
		assertEquals("离职", row.get("statusName"));
	}

	@Test
	public void repeatedCallsDoNotCreateClientPerCall() {
		// core 的链式对象每次 mongo() 都新建实现类;连接必须共享,否则每次查询新建一个连接池
		long before = currentConnections();
		for (int i = 0; i < 20; i++) {
			assertEquals(4, lightDao.mongo().sql("quarkus_mongo_staff").resultType(StaffDocVO.class).find().size());
		}
		long after = currentConnections();
		// 允许监控/种子连接的少量波动,但不应随调用次数线性增长(每次新建池会增长数十条)
		assertTrue(after - before < 10, "20 次查询不应新建 20 个连接池: before=" + before + ", after=" + after);
	}

	/**
	 * @return 服务端当前连接数(黑盒观测连接池是否被重复创建)
	 */
	private static long currentConnections() {
		Document status = seedClient.getDatabase("admin").runCommand(new Document("serverStatus", 1));
		return ((Number) ((Document) status.get("connections")).get("current")).longValue();
	}

	@Test
	public void aggregateGroupsAndTranslates() {
		TestDataSet.seedStatusDict(lightDao);
		List<?> counts = lightDao.mongo().sql("quarkus_mongo_status_count").resultType(StatusCountVO.class).find();
		// $sort:{_id:1}:status 1 在前
		assertEquals(2, counts.size());
		assertStatusCount(counts.get(0), "在职", 3L);
		assertStatusCount(counts.get(1), "离职", 1L);
		// $match 内的条件块:age >= 30 → 仅 M-2(离职)、M-3(在职)
		List<?> elders = lightDao.mongo().sql("quarkus_mongo_status_count").names("age").values(30)
				.resultType(StatusCountVO.class).find();
		assertEquals(2, elders.size());
		assertStatusCount(elders.get(0), "在职", 1L);
		assertStatusCount(elders.get(1), "离职", 1L);
	}

	private static void assertStatusCount(Object row, String status, long count) {
		StatusCountVO vo = (StatusCountVO) row;
		assertEquals(status, vo.getStatus(), "status 应被缓存翻译为字典名称");
		assertEquals(count, vo.getCount().longValue());
	}
}
