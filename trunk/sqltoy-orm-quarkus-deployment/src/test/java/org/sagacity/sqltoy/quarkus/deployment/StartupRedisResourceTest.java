package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;

import io.quarkus.arc.properties.IfBuildProperty;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

@QuarkusTest
@TestProfile(StartupRedisResourceTest.WarmupProfile.class)
@QuarkusTestResource(EmbeddedRedisResource.class)
public class StartupRedisResourceTest implements RealDbBackedTest {

	public static class WarmupProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("sqltoy.test.redis-startup-warmup", "true", "quarkus.sqltoy.auto-ddl", "false");
		}
	}

	@ApplicationScoped
	@IfBuildProperty(name = "sqltoy.test.redis-startup-warmup", stringValue = "true")
	public static class Warmup {
		private long firstId;

		void initialize(@Observes @Priority(1) StartupEvent event, LightDao dao) {
			firstId = dao.generateBizId("startup_resource_regression", 1);
		}

		public long firstId() {
			return firstId;
		}
	}

	@Inject
	Warmup warmup;

	@Inject
	LightDao dao;

	@Test
	public void startupWarmupGeneratorRemainsUsableAfterApplicationStarts() {
		assertEquals(1L, warmup.firstId());
		assertEquals(2L, dao.generateBizId("startup_resource_regression", 1));
		assertEquals(3L, dao.generateBizId("startup_resource_regression", 1));
	}
}
