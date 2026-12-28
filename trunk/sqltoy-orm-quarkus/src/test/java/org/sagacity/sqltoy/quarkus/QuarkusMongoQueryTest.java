package org.sagacity.sqltoy.quarkus;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.Map;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.integration.AppContext;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;

import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;

/**
 * @project sagacity-sqltoy
 * @description QuarkusMongoQuery 装配逻辑单测(不依赖 Mongo 服务):连接来源优先级为 容器 MongoDatabase
 *              bean → 容器 MongoClient bean + 数据库名 → 按配置自建客户端
 *              (quarkus.sqltoy.mongo-connection-string →
 *              quarkus.mongodb.connection-string → 本地默认); 数据库名
 *              quarkus.sqltoy.mongo-database →
 *              quarkus.mongodb.database。另覆盖容器查询抛异常按"未找到"降级、 重复 initialize
 *              幂等、未初始化即使用的明确报错、自建客户端随登记表释放且缓存项被移除、容器连接不被关闭。 真实服务端的功能验证见
 *              deployment 模块的 MongoDB 端到端用例。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class QuarkusMongoQueryTest {

	private static final String SQLTOY_DATABASE_KEY = "quarkus.sqltoy.mongo-database";

	private static final String SQLTOY_CONNECTION_KEY = "quarkus.sqltoy.mongo-connection-string";

	private static final String MONGODB_DATABASE_KEY = "quarkus.mongodb.database";

	private static final String MONGODB_CONNECTION_KEY = "quarkus.mongodb.connection-string";

	/**
	 * 指向无人监听端口且选主超时极短:未关闭的客户端执行操作会快速抛选主超时异常, 已关闭的客户端则抛
	 * IllegalStateException,据此区分"客户端是否被关闭"而无需真实服务
	 */
	private static final String FAST_FAIL_URI = "mongodb://127.0.0.1:1/?serverSelectionTimeoutMS=300";

	private MongoClient client;

	private SqlToyContext sqlToyContext;

	@BeforeEach
	public void setUp() {
		// 仅构造客户端对象,不会建立网络连接
		client = MongoClients.create(FAST_FAIL_URI);
		sqlToyContext = new SqlToyContext();
	}

	@AfterEach
	public void tearDown() {
		System.clearProperty(SQLTOY_DATABASE_KEY);
		System.clearProperty(SQLTOY_CONNECTION_KEY);
		System.clearProperty(MONGODB_DATABASE_KEY);
		System.clearProperty(MONGODB_CONNECTION_KEY);
		client.close();
		// 清理本类可能登记的自建客户端,避免影响其他测试类
		SqlToyResourceRegistry.closeAll();
	}

	/**
	 * 最小化的容器替身:按类型登记 bean,未登记的类型返回 null(与 QuarkusAppContext 行为一致)
	 */
	private static AppContext context(Object... beans) {
		return new AppContext() {
			@Override
			public boolean containsBean(String beanName) {
				return false;
			}

			@Override
			public Object getBean(String beanName) {
				return null;
			}

			@Override
			public <T> T getBean(Class<T> requiredType) {
				for (Object bean : beans) {
					if (requiredType.isInstance(bean)) {
						return requiredType.cast(bean);
					}
				}
				return null;
			}

			@Override
			public <T> Map<String, T> getBeansOfType(Class<T> type) {
				return Collections.emptyMap();
			}
		};
	}

	private static SqlToyRuntimeConfig runtimeConfig(String... keyValues) {
		SmallRyeConfig config = new SmallRyeConfigBuilder().withMapping(SqlToyRuntimeConfig.class)
				.withSources(ConfigTestSupport.source(keyValues)).build();
		return config.getConfigMapping(SqlToyRuntimeConfig.class);
	}

	private static String databaseOf(QuarkusMongoQuery query) {
		// getCollection 仅构造句柄,不触发网络连接
		return query.getCollection("sqltoy_probe").getNamespace().getDatabaseName();
	}

	@Test
	public void missingDatabaseNameFailsWithGuidance() {
		QuarkusMongoQuery query = new QuarkusMongoQuery();
		IllegalStateException e = assertThrows(IllegalStateException.class, () -> query.initialize(null));
		assertTrue(e.getMessage().contains(SQLTOY_DATABASE_KEY), "提示应指向数据库名配置: " + e.getMessage());
		assertTrue(e.getMessage().contains(MONGODB_DATABASE_KEY), "提示应给出回退配置键: " + e.getMessage());
	}

	@Test
	public void selfManagedClientFromMicroProfileConfig() {
		// 脱离 Quarkus 运行时:容器内无配置根,按 MicroProfile Config 键读取
		System.setProperty(SQLTOY_CONNECTION_KEY, FAST_FAIL_URI);
		System.setProperty(SQLTOY_DATABASE_KEY, "sqltoy_mp_db");
		QuarkusMongoQuery query = new QuarkusMongoQuery();
		query.initialize(null);
		assertEquals("sqltoy_mp_db", databaseOf(query));
	}

	@Test
	public void quarkusMongodbConfigIsUsedAsFallback() {
		// 只配置 quarkus-mongodb-client 扩展自身的键(其 MongoClient bean 未被注册时)也能工作
		System.setProperty(MONGODB_CONNECTION_KEY, FAST_FAIL_URI);
		System.setProperty(MONGODB_DATABASE_KEY, "sqltoy_ext_db");
		QuarkusMongoQuery query = new QuarkusMongoQuery();
		query.initialize(null);
		assertEquals("sqltoy_ext_db", databaseOf(query));
	}

	@Test
	public void configRootTakesPrecedenceOverMicroProfileConfig() {
		System.setProperty(SQLTOY_DATABASE_KEY, "sqltoy_mp_db");
		System.setProperty(SQLTOY_CONNECTION_KEY, FAST_FAIL_URI);
		QuarkusMongoQuery query = new QuarkusMongoQuery();
		// 容器中有配置根:不再按 MicroProfile Config 键读取
		sqlToyContext.setAppContext(context(runtimeConfig("quarkus.sqltoy.mongo-database=sqltoy_config_db",
				"quarkus.sqltoy.mongo-connection-string=" + FAST_FAIL_URI)));
		query.initialize(sqlToyContext);
		assertEquals("sqltoy_config_db", databaseOf(query));
	}

	@Test
	public void mongoDatabaseBeanTakesPrecedenceOverClient() {
		MongoDatabase beanDatabase = client.getDatabase("sqltoy_bean_db");
		QuarkusMongoQuery query = new QuarkusMongoQuery();
		sqlToyContext.setAppContext(
				context(beanDatabase, client, runtimeConfig("quarkus.sqltoy.mongo-database=sqltoy_config_db")));
		query.initialize(sqlToyContext);
		assertEquals("sqltoy_bean_db", databaseOf(query));
	}

	@Test
	public void containerMongoClientIsUsedWithConfiguredDatabase() {
		QuarkusMongoQuery query = new QuarkusMongoQuery();
		sqlToyContext
				.setAppContext(context(client, runtimeConfig("quarkus.sqltoy.mongo-database=sqltoy_container_db")));
		query.initialize(sqlToyContext);
		assertEquals("sqltoy_container_db", databaseOf(query));
	}

	@Test
	public void throwingContainerLookupIsTreatedAsMissing() {
		// 部分容器实现查不到 bean 时抛异常而非返回 null:应降级到下一优先级
		AppContext throwingOnDatabase = new AppContext() {
			@Override
			public boolean containsBean(String beanName) {
				return false;
			}

			@Override
			public Object getBean(String beanName) {
				return null;
			}

			@Override
			public <T> T getBean(Class<T> requiredType) {
				if (requiredType == MongoDatabase.class) {
					throw new IllegalStateException("no such bean");
				}
				if (requiredType == MongoClient.class) {
					return requiredType.cast(client);
				}
				if (requiredType == SqlToyRuntimeConfig.class) {
					return requiredType.cast(runtimeConfig("quarkus.sqltoy.mongo-database=sqltoy_config_db"));
				}
				return null;
			}

			@Override
			public <T> Map<String, T> getBeansOfType(Class<T> type) {
				return Collections.emptyMap();
			}
		};
		QuarkusMongoQuery query = new QuarkusMongoQuery();
		sqlToyContext.setAppContext(throwingOnDatabase);
		query.initialize(sqlToyContext);
		assertEquals("sqltoy_config_db", databaseOf(query));
	}

	@Test
	public void initializeIsIdempotentWhileInitialized() {
		QuarkusMongoQuery query = new QuarkusMongoQuery();
		sqlToyContext.setAppContext(context(client.getDatabase("sqltoy_first_db")));
		query.initialize(sqlToyContext);
		// 已初始化后重复 initialize(即便容器提供了另一个库)不切换
		sqlToyContext.setAppContext(context(client.getDatabase("sqltoy_second_db")));
		query.initialize(sqlToyContext);
		assertEquals("sqltoy_first_db", databaseOf(query));
	}

	@Test
	public void useBeforeInitializeFails() {
		QuarkusMongoQuery query = new QuarkusMongoQuery();
		assertThrows(IllegalStateException.class, () -> query.getCollection("sqltoy_probe"));
		assertThrows(IllegalStateException.class, () -> query.find("{}", Document.class, "sqltoy_probe", null, null));
		assertThrows(IllegalStateException.class, () -> query.count("{}", "sqltoy_probe"));
	}

	@Test
	public void selfManagedClientIsReleasedAndCacheEntryRemovedOnClose() {
		System.setProperty(SQLTOY_CONNECTION_KEY, FAST_FAIL_URI);
		System.setProperty(SQLTOY_DATABASE_KEY, "sqltoy_registry_db");
		QuarkusMongoQuery first = new QuarkusMongoQuery();
		first.initialize(null);
		assertEquals("sqltoy_registry_db", databaseOf(first));
		// 应用关闭:登记表释放自建客户端并移除缓存项
		SqlToyResourceRegistry.closeAll();
		// 缓存项已移除:新实例重新创建客户端(仍因地址不可达而失败,但不是"客户端已关闭"异常)
		QuarkusMongoQuery second = new QuarkusMongoQuery();
		second.initialize(null);
		Exception e = assertThrows(Exception.class, () -> second.count("{}", "sqltoy_probe"));
		assertFalse(e instanceof IllegalStateException, "应重新创建客户端而非复用已关闭的: " + e);
	}

	@Test
	public void containerClientIsNotClosedByRegistry() {
		QuarkusMongoQuery query = new QuarkusMongoQuery();
		sqlToyContext
				.setAppContext(context(client, runtimeConfig("quarkus.sqltoy.mongo-database=sqltoy_container_db")));
		query.initialize(sqlToyContext);
		SqlToyResourceRegistry.closeAll();
		// 容器提供的客户端不随登记表关闭:仍可发起操作(因地址不可达而快速失败,但不是"客户端已关闭"异常)
		Exception e = assertThrows(Exception.class,
				() -> client.getDatabase("sqltoy_container_db").getCollection("sqltoy_probe").countDocuments());
		assertFalse(e instanceof IllegalStateException, "容器客户端不应被关闭,实际: " + e);
	}
}
