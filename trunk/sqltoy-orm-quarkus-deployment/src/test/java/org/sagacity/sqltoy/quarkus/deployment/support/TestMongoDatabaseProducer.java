package org.sagacity.sqltoy.quarkus.deployment.support;

import org.sagacity.sqltoy.quarkus.deployment.AbstractMongoQueryTest;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;

import io.quarkus.arc.properties.IfBuildProperty;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;
import jakarta.inject.Singleton;

/**
 * @project sagacity-sqltoy
 * @description 测试用 MongoDatabase producer:模拟"应用自行 producer 了 MongoDatabase
 *              bean"的场景, 内置 QuarkusMongoQuery 应优先复用它。仅在
 *              sqltoy.test.mongo-database-bean=true 的 profile 下启用
 *              (测试类会进入所有 @QuarkusTest 的应用归档,故用条件注解避免影响其他 profile)。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@ApplicationScoped
@IfBuildProperty(name = "sqltoy.test.mongo-database-bean", stringValue = "true")
public class TestMongoDatabaseProducer {

	private MongoClient client;

	@Produces
	@Singleton
	public MongoDatabase mongoDatabase() {
		client = MongoClients.create(AbstractMongoQueryTest.connectionString());
		return client.getDatabase(AbstractMongoQueryTest.databaseName());
	}

	@PreDestroy
	void close() {
		if (client != null) {
			client.close();
			client = null;
		}
	}
}
