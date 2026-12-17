package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Set;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 回归:distributeIdKeyNamespace 归一化为空(纯冒号/纯空白)时不得认领JVM级首占权,
 * 否则同JVM后续真正配置命名空间的上下文会被永久挡住。
 */
public class SqlToyContextDistributeIdKeyNamespaceTest {

	@SuppressWarnings("unchecked")
	private static Set<String> owners() throws Exception {
		Field field = SqlToyContext.class.getDeclaredField("STATIC_STATE_OWNERS");
		field.setAccessible(true);
		return (Set<String>) field.get(null);
	}

	private static SqlToyContext newContext(String dbName) {
		SqlToyContext context = new SqlToyContext();
		JdbcDataSource dataSource = new JdbcDataSource();
		dataSource.setURL("jdbc:h2:mem:" + dbName + ";DB_CLOSE_DELAY=-1");
		dataSource.setUser("sa");
		context.setDefaultDataSource(dataSource);
		return context;
	}

	@BeforeEach
	@AfterEach
	public void resetStaticState() throws Exception {
		owners().clear();
		SqlToyConstants.distributeIdKeyNamespace = null;
	}

	@Test
	public void colonOnlyNamespaceDoesNotClaimOrSet() throws Exception {
		SqlToyContext context = newContext("distribute_ns_colon_only");
		context.setDistributeIdKeyNamespace(":");
		context.initialize();
		try {
			assertEquals("", SqlToyConstants.getDistributeIdKeyNamespace());
			assertFalse(owners().contains("distributeIdKeyNamespace"),
					"归一化为空的命名空间不应认领JVM级首占权");
		} finally {
			context.destroy();
		}
	}

	@Test
	public void colonOnlyNamespaceDoesNotBlockLaterRealNamespace() throws Exception {
		SqlToyContext colonOnly = newContext("distribute_ns_colon_first");
		colonOnly.setDistributeIdKeyNamespace(":");
		colonOnly.initialize();
		try {
			SqlToyContext real = newContext("distribute_ns_real_later");
			real.setDistributeIdKeyNamespace("app1");
			real.initialize();
			try {
				assertEquals("app1:", SqlToyConstants.getDistributeIdKeyNamespace());
				assertTrue(owners().contains("distributeIdKeyNamespace"));
			} finally {
				real.destroy();
			}
		} finally {
			colonOnly.destroy();
		}
	}

	@Test
	public void firstNonEmptyNamespaceWins() throws Exception {
		SqlToyContext first = newContext("distribute_ns_first");
		first.setDistributeIdKeyNamespace("app1");
		first.initialize();
		try {
			SqlToyContext second = newContext("distribute_ns_second");
			second.setDistributeIdKeyNamespace("app2");
			second.initialize();
			try {
				assertEquals("app1:", SqlToyConstants.getDistributeIdKeyNamespace(),
						"JVM级静态配置首占生效,后配置的命名空间应被忽略");
			} finally {
				second.destroy();
			}
		} finally {
			first.destroy();
		}
	}
}