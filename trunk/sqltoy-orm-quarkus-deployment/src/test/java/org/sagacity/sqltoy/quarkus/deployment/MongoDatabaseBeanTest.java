package org.sagacity.sqltoy.quarkus.deployment;

import java.util.Map;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;

/**
 * @project sagacity-sqltoy
 * @description MongoDB 连接来源路径一:应用自行 producer 了 MongoDatabase bean,内置
 *              QuarkusMongoQuery 直接复用它 (不需要任何 quarkus.sqltoy.mongo-*
 *              配置)。全部功能用例继承自 {@link AbstractMongoQueryTest}。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(MongoDatabaseBeanTest.MongoDatabaseProfile.class)
public class MongoDatabaseBeanTest extends AbstractMongoQueryTest {

	/**
	 * 仅启用测试用 MongoDatabase producer(见 TestMongoDatabaseProducer)
	 */
	public static class MongoDatabaseProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("sqltoy.test.mongo-database-bean", "true");
		}
	}

	@Override
	protected MongoWiring expectedWiring() {
		return MongoWiring.DATABASE_BEAN;
	}
}
