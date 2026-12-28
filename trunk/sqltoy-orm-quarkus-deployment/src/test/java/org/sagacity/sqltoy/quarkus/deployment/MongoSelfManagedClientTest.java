package org.sagacity.sqltoy.quarkus.deployment;

import java.util.Map;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * @project sagacity-sqltoy
 * @description MongoDB 连接来源路径三:容器中没有任何 Mongo 连接 bean(未引入
 *              quarkus-mongodb-client,或引入了但 无注入点且未配置 force-default-clients),内置
 *              QuarkusMongoQuery 按 quarkus.sqltoy.mongo-connection-string 与
 *              quarkus.sqltoy.mongo-database 自建客户端,并登记到资源登记表随应用关闭释放。 全部功能用例继承自
 *              {@link AbstractMongoQueryTest}。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(MongoSelfManagedClientTest.SelfManagedProfile.class)
public class MongoSelfManagedClientTest extends AbstractMongoQueryTest {

	public static class SelfManagedProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("quarkus.sqltoy.mongo-connection-string", connectionString(), "quarkus.sqltoy.mongo-database",
					databaseName());
		}
	}

	@Override
	protected MongoWiring expectedWiring() {
		return MongoWiring.SELF_MANAGED;
	}
}
