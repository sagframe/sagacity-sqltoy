package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.ElasticEndpoint;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.quarkus.deployment.support.RealServiceProbe;
import org.sagacity.sqltoy.quarkus.deployment.support.StaffQuery;
import org.sagacity.sqltoy.quarkus.deployment.support.TestDataSet;
import org.sagacity.sqltoy.quarkus.deployment.vo.StaffDocVO;
import org.sagacity.sqltoy.quarkus.deployment.vo.StatusCountVO;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description Elasticsearch 真实服务端到端验证:quarkus.sqltoy.elastic.* 配置在启动期装配为
 *              ElasticEndpoint (多地址/单地址、超时、认证抢占开关)并完成 Rest5Client
 *              初始化;lightDao.elastic() 经 &lt;eql&gt; 完成 DSL 查询(条件块判空剔除、fields
 *              提取、缓存翻译、findTop、findPage、terms 聚合)、原生 SQL 查询(_sql
 *              接口、游标分页)、端点切换(端点 id / 自定义 url)与错误响应转 DataAccessException。 容器由
 *              docker/docker-compose.yml 提供,探针取
 *              target/elastic-probe.properties,不可达时整类跳过。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(ElasticRealServerTest.ElasticProfile.class)
public class ElasticRealServerTest implements RealDbBackedTest {

	/**
	 * 探针缺失时的默认地址(与 docker/docker-compose.yml 的宿主机端口一致)
	 */
	static final String DEFAULT_URL = "http://127.0.0.1:9201";

	private static final String INDEX = "sqltoy_quarkus_staff";

	private static final String MISSING_INDEX = "sqltoy_quarkus_no_such_index_xyz";

	private static String baseUrl;

	private static HttpClient admin;

	/**
	 * 两个端点:es1 为多地址(default-id 指向它),es2 为单地址并显式配置超时与认证开关
	 */
	public static class ElasticProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			String url = RealServiceProbe.value("elastic", "url", DEFAULT_URL);
			Map<String, String> config = new HashMap<>();
			config.put("quarkus.sqltoy.elastic.default-id", "es1");
			config.put("quarkus.sqltoy.elastic.endpoints[0].id", "es1");
			// 多地址端点:同一集群地址重复两次,验证 Rest5Client 多节点构建
			config.put("quarkus.sqltoy.elastic.endpoints[0].url", url + "," + url);
			config.put("quarkus.sqltoy.elastic.endpoints[1].id", "es2");
			config.put("quarkus.sqltoy.elastic.endpoints[1].url", url);
			config.put("quarkus.sqltoy.elastic.endpoints[1].auth-caching", "false");
			config.put("quarkus.sqltoy.elastic.endpoints[1].socket-timeout", "5000");
			config.put("quarkus.sqltoy.elastic.endpoints[1].connect-timeout", "2000");
			config.put("quarkus.sqltoy.elastic.endpoints[1].request-timeout", "7000");
			return config;
		}
	}

	@Inject
	LightDao lightDao;

	@Inject
	SqlToyContext sqlToyContext;

	@BeforeAll
	public static void prepareIndex() throws Exception {
		RealServiceProbe.assumeReachable("elastic", DEFAULT_URL);
		baseUrl = RealServiceProbe.value("elastic", "url", DEFAULT_URL);
		// 独立连接准备/校验数据:绕开 sqltoy 直接维护索引
		admin = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
		// TCP 可达不代表集群已就绪:等 yellow,最多 30 秒
		boolean ready = false;
		for (int i = 0; i < 60 && !ready; i++) {
			ready = send("GET", "/_cluster/health?wait_for_status=yellow&timeout=1s", null, null).statusCode() == 200;
			if (!ready) {
				Thread.sleep(500);
			}
		}
		Assumptions.assumeTrue(ready, "elasticsearch cluster not ready, skipped: " + baseUrl);
		// 重建验证索引
		send("DELETE", "/" + INDEX, null, null);
		int createCode = send("PUT", "/" + INDEX,
				"{\"settings\":{\"number_of_shards\":1,\"number_of_replicas\":0},"
						+ "\"mappings\":{\"properties\":{\"staffId\":{\"type\":\"keyword\"},"
						+ "\"staffName\":{\"type\":\"text\",\"fields\":{\"keyword\":{\"type\":\"keyword\"}}},"
						+ "\"status\":{\"type\":\"integer\"},\"age\":{\"type\":\"integer\"}}}}",
				"application/json").statusCode();
		Assumptions.assumeTrue(createCode == 200, "create index failed, status=" + createCode);
		StringBuilder bulk = new StringBuilder();
		String[][] docs = { { "E-1", "张三", "1", "28" }, { "E-2", "李四", "2", "35" }, { "E-3", "王五", "1", "42" },
				{ "E-4", "赵六", "1", "24" } };
		for (String[] doc : docs) {
			bulk.append("{\"index\":{\"_index\":\"").append(INDEX).append("\",\"_id\":\"").append(doc[0])
					.append("\"}}\n");
			bulk.append("{\"staffId\":\"").append(doc[0]).append("\",\"staffName\":\"").append(doc[1])
					.append("\",\"status\":").append(doc[2]).append(",\"age\":").append(doc[3]).append("}\n");
		}
		HttpResponse<String> bulkResp = send("POST", "/_bulk", bulk.toString(), "application/x-ndjson");
		assertEquals(200, bulkResp.statusCode(), "bulk 失败:" + bulkResp.body());
		assertFalse(bulkResp.body().contains("\"errors\":true"), "bulk 存在失败项:" + bulkResp.body());
		assertEquals(200, send("POST", "/" + INDEX + "/_refresh", null, null).statusCode());
	}

	@AfterAll
	public static void cleanUp() {
		if (admin != null) {
			send("DELETE", "/" + INDEX, null, null);
			// JDK 21 起 HttpClient 实现 AutoCloseable,显式关闭释放其选择器线程与连接池
			admin.close();
			admin = null;
		}
	}

	private static HttpResponse<String> send(String method, String path, String body, String contentType) {
		try {
			HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
					.timeout(Duration.ofSeconds(10));
			if (body == null) {
				builder.method(method, HttpRequest.BodyPublishers.noBody());
			} else {
				builder.header("Content-Type", contentType == null ? "application/json" : contentType);
				builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
			}
			return admin.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		} catch (Exception e) {
			throw new IllegalStateException("elasticsearch admin request failed: " + method + " " + path, e);
		}
	}

	@Test
	public void endpointsAreBuiltFromQuarkusConfigAtStartup() {
		// 未配置 default-id 时首个端点即默认;配置后默认端点为其指向的 id
		assertEquals("es1", sqlToyContext.getDefaultElastic());
		ElasticEndpoint es1 = sqlToyContext.getElasticEndpoint("es1");
		ElasticEndpoint es2 = sqlToyContext.getElasticEndpoint("es2");
		// es1 配置了两个地址,es2 为单地址
		assertEquals(2, es1.getUrlList().length);
		assertEquals(1, es2.getUrlList().length);
		// 两个端点均在启动期完成 rest5 客户端初始化
		assertNotNull(es1.getRestClient(), "多地址端点应构建 rest5 客户端");
		assertNotNull(es2.getRestClient(), "单地址端点应构建 rest5 客户端");
		// 未显式配置的属性取 core 默认值
		assertTrue(es1.isAuthCaching());
		assertEquals("es1", es1.getId());
	}

	@Test
	public void endpointTimeoutsAndAuthCachingAreMapped() {
		ElasticEndpoint es2 = sqlToyContext.getElasticEndpoint("es2");
		assertEquals(5000, es2.getSocketTimeout());
		assertEquals(2000, es2.getConnectTimeout());
		assertEquals(7000, es2.getRequestTimeout());
		assertFalse(es2.isAuthCaching(), "auth-caching=false 应关闭抢占式认证");
	}

	@Test
	public void dslQueryMapsHitsWithTranslate() {
		// <translate> 的字典数据来自关系库(默认数据源),先确保字典就位
		TestDataSet.seedStatusDict(lightDao);
		List<?> rows = lightDao.elastic().sql("quarkus_es_staff").resultType(StaffDocVO.class).find();
		// DSL 中的 sort 保证返回顺序
		assertEquals(4, rows.size());
		assertEquals("E-1", ((StaffDocVO) rows.get(0)).getStaffId());
		assertEquals("E-4", ((StaffDocVO) rows.get(3)).getStaffId());
		StaffDocVO second = (StaffDocVO) rows.get(1);
		assertEquals("李四", second.getStaffName());
		assertEquals(35, second.getAge().intValue());
		assertEquals(2, second.getStatus().intValue());
		// fields 中 status:statusName 另起别名,缓存翻译依据 status 列填充 statusName
		assertEquals("在职", ((StaffDocVO) rows.get(0)).getStatusName());
		assertEquals("离职", second.getStatusName());
	}

	@Test
	public void dslConditionalBlocksDropNullParams() {
		// 仅 status:match_phrase 条件块整体剔除
		assertEquals(3, lightDao.elastic().sql("quarkus_es_staff").names("status").values(1)
				.resultType(StaffDocVO.class).find().size());
		// 首个条件块被剔除、其后的块保留:剔除后仍是合法 JSON
		List<?> byName = lightDao.elastic().sql("quarkus_es_staff").names("staffName").values("李")
				.resultType(StaffDocVO.class).find();
		assertEquals(1, byName.size());
		assertEquals("E-2", ((StaffDocVO) byName.get(0)).getStaffId());
		// 参数对象:按参数名与属性名自动匹配提取
		StaffQuery query = new StaffQuery();
		query.setStatus(2);
		List<?> byEntity = lightDao.elastic().sql("quarkus_es_staff").entity(query).resultType(StaffDocVO.class).find();
		assertEquals(1, byEntity.size());
		assertEquals("李四", ((StaffDocVO) byEntity.get(0)).getStaffName());
		// getOne:单行返回,无匹配返回 null
		assertEquals("E-2", ((StaffDocVO) lightDao.elastic().sql("quarkus_es_staff").names("status").values(2)
				.resultType(StaffDocVO.class).getOne()).getStaffId());
		assertNull(lightDao.elastic().sql("quarkus_es_staff").names("status").values(9).resultType(StaffDocVO.class)
				.getOne());
	}

	@Test
	public void dslFindTopAndPage() {
		// findTop:框架改写 DSL 的 from/size
		List<?> top = lightDao.elastic().sql("quarkus_es_staff").resultType(StaffDocVO.class).findTop(2);
		assertEquals(List.of("E-1", "E-2"), top.stream().map(row -> ((StaffDocVO) row).getStaffId()).toList());
		// findPage:from/size 分页,recordCount 来自 hits.total
		Page page = lightDao.elastic().sql("quarkus_es_staff").resultType(StaffDocVO.class).findPage(new Page(3, 2));
		assertEquals(4, page.getRecordCount());
		assertEquals(2, page.getPageNo());
		assertEquals(3, page.getPageSize());
		assertEquals(1, page.getRows().size());
		assertEquals("E-4", ((StaffDocVO) page.getRows().get(0)).getStaffId());
		// 带条件的分页总数随条件变化
		Page byStatus = lightDao.elastic().sql("quarkus_es_staff").names("status").values(1)
				.resultType(StaffDocVO.class).findPage(new Page(2, 1));
		assertEquals(3, byStatus.getRecordCount());
		assertEquals(2, byStatus.getRows().size());
	}

	@Test
	public void dslTermsAggregationMapsBuckets() {
		TestDataSet.seedStatusDict(lightDao);
		List<?> counts = lightDao.elastic().sql("quarkus_es_status_count").resultType(StatusCountVO.class).find();
		// terms 桶按 doc_count 降序:status=1 三条、status=2 一条;key 列经缓存翻译为字典名称
		assertEquals(2, counts.size());
		StatusCountVO first = (StatusCountVO) counts.get(0);
		StatusCountVO second = (StatusCountVO) counts.get(1);
		assertEquals("在职", first.getStatus());
		assertEquals(3L, first.getCount().longValue());
		assertEquals("离职", second.getStatus());
		assertEquals(1L, second.getCount().longValue());
	}

	@Test
	public void nativeSqlQueryFiltersAndTranslates() {
		TestDataSet.seedStatusDict(lightDao);
		assertEquals(4, lightDao.elastic().sql("quarkus_es_staff_sql").resultType(StaffDocVO.class).find().size());
		assertEquals(3, lightDao.elastic().sql("quarkus_es_staff_sql").names("status").values(1)
				.resultType(StaffDocVO.class).find().size());
		List<?> byName = lightDao.elastic().sql("quarkus_es_staff_sql").names("staffName").values("%四%")
				.resultType(StaffDocVO.class).find();
		assertEquals(1, byName.size());
		StaffDocVO vo = (StaffDocVO) byName.get(0);
		assertEquals("E-2", vo.getStaffId());
		assertEquals("李四", vo.getStaffName());
		// sql 模式下 fields 的别名列同样参与缓存翻译
		assertEquals("离职", vo.getStatusName());
	}

	@Test
	public void nativeSqlCursorPagingWalksThroughAllRows() {
		// ES 原生 sql 不支持 limit/offset:采用 fetch_size + cursor 游标顺序翻页
		Page first = lightDao.elastic().sql("quarkus_es_staff_sql").resultType(StaffDocVO.class)
				.findPage(new Page(2, 1));
		assertEquals(2, first.getRows().size());
		assertEquals("E-1", ((StaffDocVO) first.getRows().get(0)).getStaffId());
		assertEquals("E-2", ((StaffDocVO) first.getRows().get(1)).getStaffId());
		// 把上一次的返回对象传回即续取下一页
		Page second = lightDao.elastic().sql("quarkus_es_staff_sql").resultType(StaffDocVO.class).findPage(first);
		assertEquals(2, second.getRows().size());
		assertEquals("E-3", ((StaffDocVO) second.getRows().get(0)).getStaffId());
		assertEquals("E-4", ((StaffDocVO) second.getRows().get(1)).getStaffId());
		// 数据取尽:再传回返回空页,循环可以 rows 为空安全终止
		Page third = lightDao.elastic().sql("quarkus_es_staff_sql").resultType(StaffDocVO.class).findPage(second);
		assertTrue(third.getRows() == null || third.getRows().isEmpty());
		Page fourth = lightDao.elastic().sql("quarkus_es_staff_sql").resultType(StaffDocVO.class).findPage(third);
		assertTrue(fourth.getRows() == null || fourth.getRows().isEmpty());
	}

	@Test
	public void endPointSelectsConfiguredOrCustomUrlEndpoint() {
		// 端点 id:es2 为单地址端点
		assertEquals(4,
				lightDao.elastic().sql("quarkus_es_staff").endPoint("es2").resultType(StaffDocVO.class).find().size());
		// es1 为多地址端点(同一集群)
		assertEquals(4,
				lightDao.elastic().sql("quarkus_es_staff").endPoint("es1").resultType(StaffDocVO.class).find().size());
		// 未注册为端点 id 的值按自定义 url 处理:客户端在首次查询时惰性构建
		String customUrl = baseUrl + "/" + INDEX + "/_search";
		assertEquals(4, lightDao.elastic().sql("quarkus_es_staff").endPoint(customUrl).resultType(StaffDocVO.class)
				.find().size());
		assertNotNull(sqlToyContext.getElasticEndpoint(customUrl).getRestClient(), "自定义 url 端点应已惰性构建客户端");
	}

	@Test
	public void errorResponseRaisesDataAccessException() {
		DataAccessException e = assertThrows(DataAccessException.class,
				() -> lightDao.elastic().sql("quarkus_es_missing").resultType(StaffDocVO.class).find());
		assertTrue(e.getMessage().contains(MISSING_INDEX), "错误信息应含索引名: " + e.getMessage());
	}
}
