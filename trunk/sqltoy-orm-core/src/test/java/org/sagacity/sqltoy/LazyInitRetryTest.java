package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.integration.AppContext;
import org.sagacity.sqltoy.integration.DistributeIdGenerator;
import org.sagacity.sqltoy.integration.MongoQuery;
import org.sagacity.sqltoy.link.Mongo;
import org.sagacity.sqltoy.plugins.id.impl.RedisIdGenerator;
import org.sagacity.sqltoy.support.SqlToyDaoSupport;

import com.mongodb.client.MongoCollection;

/** 懒初始化失败后不得残留半初始化实例，下一次调用应能重试成功。 */
public class LazyInitRetryTest {

	public static class FailingOnceDistributeIdGenerator implements DistributeIdGenerator {
		public static final AtomicInteger INIT_CALLS = new AtomicInteger();
		public static final AtomicBoolean FAIL_NEXT = new AtomicBoolean(true);

		@Override
		public void initialize(AppContext appContext) {
			INIT_CALLS.incrementAndGet();
			if (FAIL_NEXT.getAndSet(false)) {
				throw new IllegalStateException("simulated distribute id generator init failure");
			}
		}

		@Override
		public long generateId(String key, int increment, Date expireTime) {
			return 123L;
		}
	}

	public static class FailingOnceMongoQuery implements MongoQuery {
		public static final AtomicInteger INIT_CALLS = new AtomicInteger();
		public static final AtomicBoolean FAIL_NEXT = new AtomicBoolean(true);

		@Override
		public MongoCollection<Document> getCollection(String collectionName) {
			return null;
		}

		@Override
		public <T> List<T> find(String query, Class<T> entityClass, String collectionName, Long skip, Integer limit) {
			return Collections.emptyList();
		}

		@Override
		public long count(String query, String collectionName) {
			return 0L;
		}

		@Override
		public void initialize(SqlToyContext sqlToyContext) {
			INIT_CALLS.incrementAndGet();
			if (FAIL_NEXT.getAndSet(false)) {
				throw new IllegalStateException("simulated mongo query init failure");
			}
		}
	}

	@BeforeEach
	public void resetFailures() {
		FailingOnceDistributeIdGenerator.INIT_CALLS.set(0);
		FailingOnceDistributeIdGenerator.FAIL_NEXT.set(true);
		FailingOnceMongoQuery.INIT_CALLS.set(0);
		FailingOnceMongoQuery.FAIL_NEXT.set(true);
	}

	@Test
	public void daoSupportDistributeIdGeneratorCanRetryAfterInitFailure() throws Exception {
		SqlToyContext context = new SqlToyContext();
		context.setDistributeIdGeneratorClass(FailingOnceDistributeIdGenerator.class.getName());
		SqlToyDaoSupport dao = new SqlToyDaoSupport();
		dao.setSqlToyContext(context);
		Method method = SqlToyDaoSupport.class.getDeclaredMethod("getDistributeIdGenerator");
		method.setAccessible(true);
		assertThrows(Exception.class, () -> method.invoke(dao));
		assertEquals(1, FailingOnceDistributeIdGenerator.INIT_CALLS.get());
		DistributeIdGenerator generator = (DistributeIdGenerator) method.invoke(dao);
		assertNotNull(generator);
		assertEquals(2, FailingOnceDistributeIdGenerator.INIT_CALLS.get());
		assertEquals(123L, generator.generateId("k", 1, null));
	}

	@Test
	public void redisIdGeneratorCanRetryAfterInitFailure() {
		SqlToyContext context = new SqlToyContext();
		context.setDistributeIdGeneratorClass(FailingOnceDistributeIdGenerator.class.getName());
		RedisIdGenerator generator = new RedisIdGenerator();
		assertThrows(Exception.class, () -> generator.initialize(context));
		assertEquals(1, FailingOnceDistributeIdGenerator.INIT_CALLS.get());
		try {
			generator.initialize(context);
		} catch (Exception e) {
			throw new AssertionError("second initialize should succeed", e);
		}
		assertEquals(2, FailingOnceDistributeIdGenerator.INIT_CALLS.get());
	}

	@Test
	public void mongoQueryCanRetryAfterInitFailure() throws Exception {
		SqlToyContext context = new SqlToyContext();
		context.setMongoQueryClass(FailingOnceMongoQuery.class.getName());
		Mongo mongo = new Mongo(context, null);
		Method method = Mongo.class.getDeclaredMethod("getMongoQuery");
		method.setAccessible(true);
		assertThrows(Exception.class, () -> method.invoke(mongo));
		assertEquals(1, FailingOnceMongoQuery.INIT_CALLS.get());
		MongoQuery query = (MongoQuery) method.invoke(mongo);
		assertNotNull(query);
		assertEquals(2, FailingOnceMongoQuery.INIT_CALLS.get());
		assertEquals(0L, query.count("{}", "c"));
	}
}
