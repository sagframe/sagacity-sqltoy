package org.sagacity.sqltoy.quarkus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.bson.BsonDocument;
import org.bson.Document;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.integration.MongoQuery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoCursor;
import com.mongodb.client.MongoDatabase;

/**
 * @project sagacity-sqltoy
 * @description Quarkus 环境下的 Mongo 查询实现(参照 SolonMongoQuery,基于原生同步驱动)。连接来源按优先级:
 *              <li>容器中的 MongoDatabase bean(应用自定义 producer)</li>
 *              <li>容器中的 MongoClient bean(quarkus-mongodb-client 扩展或应用
 *              producer)+ 数据库名</li>
 *              <li>以上皆无时按配置自建
 *              MongoClient:quarkus.sqltoy.mongo-connection-string →
 *              quarkus.mongodb.connection-string →
 *              mongodb://127.0.0.1:27017</li>
 *              数据库名:quarkus.sqltoy.mongo-database → quarkus.mongodb.database,使用
 *              MongoClient 时必填。
 *              <p>
 *              自建客户端按连接串缓存:core 的链式对象(lightDao.mongo())每次调用都会新建 MongoQuery 实现,
 *              而 MongoClient 线程安全且设计为共享,不应随之重复建池;缓存项在应用关闭时经
 *              {@link SqlToyResourceRegistry} 释放并移除(容器提供的连接不由本类关闭)。
 *              <p>
 *              注意 quarkus-mongodb-client 的 MongoClient 是合成 bean:应用中没有任何
 *              MongoClient 注入点且未配置 quarkus.mongodb.force-default-clients=true
 *              时该 bean 不会被注册,此时走第 3 条自建路径(功能不受影响, 只是不与扩展共用连接池);希望共用连接池时配置
 *              force-default-clients=true 或在应用中注入 MongoClient。
 *              <p>
 *              core 的链式查询始终以 Document 类型取数并自行按 mql fields 提取字段,不依赖 POJO Codec;
 *              直接以实体类型调用 find 时沿用驱动的 CodecRegistry(与 Solon 版一致)。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class QuarkusMongoQuery implements MongoQuery {

	private static final Logger logger = LoggerFactory.getLogger(QuarkusMongoQuery.class);

	private static final String SQLTOY_DATABASE_KEY = "quarkus.sqltoy.mongo-database";

	private static final String SQLTOY_CONNECTION_KEY = "quarkus.sqltoy.mongo-connection-string";

	private static final String MONGODB_DATABASE_KEY = "quarkus.mongodb.database";

	private static final String MONGODB_CONNECTION_KEY = "quarkus.mongodb.connection-string";

	private static final String DEFAULT_URI = "mongodb://127.0.0.1:27017";

	/**
	 * 自建客户端缓存(键为连接串):同一地址共享一个 MongoClient,应用关闭时释放并移除
	 */
	private static final Map<String, MongoClient> SELF_MANAGED_CLIENTS = new ConcurrentHashMap<>();

	private volatile MongoDatabase db;

	@Override
	public MongoCollection<Document> getCollection(String collectionName) {
		return getDatabase().getCollection(collectionName);
	}

	@Override
	public <T> List<T> find(String query, Class<T> entityClass, String collectionName, Long skip, Integer limit) {
		MongoCollection<Document> collection = getCollection(collectionName);
		FindIterable<T> findIterable = collection.find(BsonDocument.parse(query), entityClass);
		if (skip != null) {
			findIterable.skip(skip.intValue());
		}
		if (limit != null) {
			findIterable.limit(limit);
		}
		List<T> data = new ArrayList<>();
		try (MongoCursor<T> cur = findIterable.iterator()) {
			while (cur.hasNext()) {
				data.add(cur.next());
			}
		}
		return data;
	}

	@Override
	public long count(String query, String collectionName) {
		MongoCollection<Document> collection = getCollection(collectionName);
		return collection.countDocuments(BsonDocument.parse(query));
	}

	/**
	 * 懒初始化:首次使用时解析连接来源;重复调用幂等
	 */
	@Override
	public void initialize(SqlToyContext sqlToyContext) {
		if (db != null) {
			return;
		}
		synchronized (this) {
			if (db != null) {
				return;
			}
			AppContext appContext = (sqlToyContext == null) ? null : sqlToyContext.getAppContext();
			// 1、容器中的 MongoDatabase bean(应用自定义 producer,自行决定数据库与 CodecRegistry)
			MongoDatabase database = QuarkusConfigLookup.bean(appContext, MongoDatabase.class);
			if (database != null) {
				db = database;
				logger.debug("sqltoy quarkus mongo query initialized with the MongoDatabase bean from the container");
				return;
			}
			// 数据库名先解析:缺失时直接失败,不留下已创建的客户端
			String dbName = resolveDatabaseName(appContext);
			if (dbName == null) {
				throw new IllegalStateException(
						"QuarkusMongoQuery can not start: the database name is not configured; set "
								+ SQLTOY_DATABASE_KEY + " (or " + MONGODB_DATABASE_KEY
								+ "), or produce a MongoDatabase bean");
			}
			// 2、容器中的 MongoClient bean
			MongoClient client = QuarkusConfigLookup.bean(appContext, MongoClient.class);
			if (client != null) {
				db = client.getDatabase(dbName);
				logger.debug(
						"sqltoy quarkus mongo query initialized with the MongoClient bean from the container, database: {}",
						dbName);
				return;
			}
			// 3、按配置自建(按连接串缓存,应用关闭时释放)
			db = selfManagedClient(resolveConnectionString(appContext)).getDatabase(dbName);
			logger.debug("sqltoy quarkus mongo query initialized with a self-managed MongoClient, database: {}",
					dbName);
		}
	}

	private MongoDatabase getDatabase() {
		if (db == null) {
			throw new IllegalStateException("QuarkusMongoQuery has not been initialized!");
		}
		return db;
	}

	/**
	 * 取(或创建)指定连接串的自建客户端;创建时登记关闭任务,应用关闭时释放并移除缓存项
	 */
	private static MongoClient selfManagedClient(String uri) {
		return SELF_MANAGED_CLIENTS.computeIfAbsent(uri, key -> {
			MongoClient created = MongoClients.create(key);
			SqlToyResourceRegistry.register(() -> {
				SELF_MANAGED_CLIENTS.remove(key);
				created.close();
			});
			return created;
		});
	}

	/**
	 * 数据库名:sqltoy 配置优先(配置根 → MicroProfile Config 键),再回退 quarkus-mongodb-client 的配置
	 */
	private static String resolveDatabaseName(AppContext appContext) {
		SqlToyRuntimeConfig config = QuarkusConfigLookup.config(appContext);
		return firstNonBlank((config == null) ? null : config.mongoDatabase().orElse(null),
				QuarkusConfigLookup.value(SQLTOY_DATABASE_KEY), QuarkusConfigLookup.value(MONGODB_DATABASE_KEY));
	}

	/**
	 * 自建客户端的连接串:sqltoy 配置优先,再回退 quarkus-mongodb-client 的配置,最后取本地默认地址
	 */
	private static String resolveConnectionString(AppContext appContext) {
		SqlToyRuntimeConfig config = QuarkusConfigLookup.config(appContext);
		String uri = firstNonBlank((config == null) ? null : config.mongoConnectionString().orElse(null),
				QuarkusConfigLookup.value(SQLTOY_CONNECTION_KEY), QuarkusConfigLookup.value(MONGODB_CONNECTION_KEY));
		return (uri == null) ? DEFAULT_URI : uri;
	}

	/**
	 * @return 首个非空白值(去首尾空白);全为空白返回 null
	 */
	private static String firstNonBlank(String... values) {
		for (String value : values) {
			if (value != null && !value.isBlank()) {
				return value.trim();
			}
		}
		return null;
	}
}
