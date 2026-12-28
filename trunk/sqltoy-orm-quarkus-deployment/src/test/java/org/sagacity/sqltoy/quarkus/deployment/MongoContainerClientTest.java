package org.sagacity.sqltoy.quarkus.deployment;

import java.util.Map;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * @project sagacity-sqltoy
 * @description MongoDB 连接来源路径二:应用引入 quarkus-mongodb-client 扩展并配置连接与默认库。 该扩展的
 *              MongoClient 是合成 bean,无注入点时需
 *              quarkus.mongodb.force-default-clients=true 才会注册; 注册后内置
 *              QuarkusMongoQuery 复用容器客户端(共用连接池),数据库名取 quarkus.mongodb.database。
 *              全部功能用例继承自 {@link AbstractMongoQueryTest}。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(MongoContainerClientTest.ContainerClientProfile.class)
public class MongoContainerClientTest extends AbstractMongoQueryTest {

	public static class ContainerClientProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("quarkus.mongodb.connection-string", connectionString(), "quarkus.mongodb.database",
					databaseName(), "quarkus.mongodb.force-default-clients", "true");
		}
	}

	@Override
	protected MongoWiring expectedWiring() {
		return MongoWiring.CLIENT_BEAN;
	}
}
