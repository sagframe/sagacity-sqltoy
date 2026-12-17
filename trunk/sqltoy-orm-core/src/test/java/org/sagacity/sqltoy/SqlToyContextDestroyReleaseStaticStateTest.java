package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Set;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.plugins.id.impl.SnowflakeIdGenerator;
import org.sagacity.sqltoy.utils.ReservedWordsUtil;
import org.sagacity.sqltoy.utils.SqlUtil;

/**
 * 第二刀回归:持有者 destroy 释放 JVM 静态首占并还原默认;非持有者 destroy 不误伤。
 */
public class SqlToyContextDestroyReleaseStaticStateTest {

	@SuppressWarnings("unchecked")
	private static Set<String> owners() throws Exception {
		Field field = SqlToyContext.class.getDeclaredField("STATIC_STATE_OWNERS");
		field.setAccessible(true);
		return (Set<String>) field.get(null);
	}

	@BeforeEach
	@AfterEach
	public void resetStaticGuards() throws Exception {
		owners().clear();
		ReservedWordsUtil.clear();
		SqlUtil.restoreDefaultSqlInjectionKeyWords();
		SqlToyConstants.restoreDefaultWorkerAndDataCenterId();
		SnowflakeIdGenerator.resetWorker();
		SqlToyConstants.FETCH_SIZE = -1;
		SqlToyConstants.keywordSign = "'";
	}

	private static SqlToyContext bareContext(String memName) {
		SqlToyContext context = new SqlToyContext();
		JdbcDataSource dataSource = new JdbcDataSource();
		dataSource.setURL("jdbc:h2:mem:" + memName + ";DB_CLOSE_DELAY=-1");
		dataSource.setUser("sa");
		context.setDefaultDataSource(dataSource);
		return context;
	}

	@Test
	public void ownerDestroyReleasesAndAllowsLaterClaim() throws Exception {
		SqlToyContext first = bareContext("destroy_release_first");
		first.setReservedWords("rank");
		first.setFetchSize(64);
		first.setWorkerId(11);
		first.setDataCenterId(2);
		first.initialize();
		assertTrue(owners().contains("reservedWords"));
		assertTrue(owners().contains("runtimeConstants"));
		assertTrue(owners().contains("workerAndDataCenterId"));
		assertEquals(64, SqlToyConstants.FETCH_SIZE);
		assertEquals(11, SqlToyConstants.WORKER_ID);

		first.destroy();
		assertFalse(owners().contains("reservedWords"));
		assertFalse(owners().contains("runtimeConstants"));
		assertFalse(owners().contains("workerAndDataCenterId"));
		assertEquals(-1, SqlToyConstants.FETCH_SIZE);
		assertEquals(0, SqlToyConstants.WORKER_ID);
		assertFalse(ReservedWordsUtil.isKeyWord("rank"));

		SqlToyContext second = bareContext("destroy_release_second");
		second.setReservedWords("level");
		second.setFetchSize(256);
		second.setWorkerId(21);
		second.setDataCenterId(4);
		second.initialize();
		try {
			assertTrue(owners().contains("reservedWords"));
			assertEquals(256, SqlToyConstants.FETCH_SIZE);
			assertEquals(21, SqlToyConstants.WORKER_ID);
			assertTrue(ReservedWordsUtil.isKeyWord("level"));
		} finally {
			second.destroy();
		}
	}

	@Test
	public void nonOwnerDestroyDoesNotTouchOwnerStatics() throws Exception {
		SqlToyContext owner = bareContext("destroy_nonowner_owner");
		owner.setFetchSize(99);
		owner.setKeywordSign("`");
		owner.initialize();

		SqlToyContext other = bareContext("destroy_nonowner_other");
		other.setFetchSize(1);
		other.setKeywordSign("\"");
		other.initialize();
		other.destroy();

		try {
			assertTrue(owners().contains("runtimeConstants"));
			assertEquals(99, SqlToyConstants.FETCH_SIZE);
			assertEquals("`", SqlToyConstants.keywordSign);
		} finally {
			owner.destroy();
		}
	}

	@Test
	public void snowflakeWorkerResetsWithOwnerDestroy() throws Exception {
		SqlToyContext first = bareContext("destroy_snowflake_first");
		first.setWorkerId(9);
		first.setDataCenterId(1);
		first.initialize();
		Object idBefore = SnowflakeIdGenerator.getInstance().getId("t", null, null, null, null, "Long", 19, 0);
		assertTrue(idBefore != null);
		first.destroy();

		SqlToyContext second = bareContext("destroy_snowflake_second");
		second.setWorkerId(15);
		second.setDataCenterId(5);
		second.initialize();
		try {
			assertEquals(15, SqlToyConstants.WORKER_ID);
			assertEquals(5, SqlToyConstants.DATA_CENTER_ID);
			Object idAfter = SnowflakeIdGenerator.getInstance().getId("t", null, null, null, null, "Long", 19, 0);
			assertTrue(idAfter != null);
			assertNotEquals(0, SqlToyConstants.WORKER_ID);
		} finally {
			second.destroy();
		}
	}
}
