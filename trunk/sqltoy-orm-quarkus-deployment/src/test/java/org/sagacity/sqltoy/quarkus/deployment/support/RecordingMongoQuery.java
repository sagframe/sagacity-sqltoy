package org.sagacity.sqltoy.quarkus.deployment.support;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.bson.Document;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.integration.MongoQuery;

import com.mongodb.client.MongoCollection;

/**
 * @project sagacity-sqltoy
 * @description 测试用 MongoQuery 实现:验证 quarkus.sqltoy.mongo-query-class 显式覆盖时,
 *              sqltoy 使用配置指定的实现而非按 classpath 探测的内置实现
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class RecordingMongoQuery implements MongoQuery {

	private static final AtomicLong FIND_CALLS = new AtomicLong();

	private static volatile boolean initialized;

	@Override
	public void initialize(SqlToyContext sqlToyContext) {
		initialized = true;
	}

	@Override
	public MongoCollection<Document> getCollection(String collectionName) {
		throw new UnsupportedOperationException("not used by this test");
	}

	@Override
	public <T> List<T> find(String query, Class<T> entityClass, String collectionName, Long skip, Integer limit) {
		FIND_CALLS.incrementAndGet();
		return List.of();
	}

	@Override
	public long count(String query, String collectionName) {
		return 0;
	}

	public static long findCalls() {
		return FIND_CALLS.get();
	}

	public static boolean isInitialized() {
		return initialized;
	}
}
