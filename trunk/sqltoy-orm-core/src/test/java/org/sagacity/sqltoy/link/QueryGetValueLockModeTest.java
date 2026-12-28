package org.sagacity.sqltoy.link;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.sql.DataSource;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.model.LockMode;

@DisplayName("Query.getValue锁模式传递测试")
public class QueryGetValueLockModeTest {

	private static final String URL = "jdbc:h2:mem:querygetvaluelock;DB_CLOSE_DELAY=-1";
	private static JdbcDataSource dataSource;
	private static SqlToyContext context;

	@BeforeAll
	public static void init() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists lambda_lock");
			st.execute("create table lambda_lock (id int primary key)");
			st.execute("insert into lambda_lock values (7)");
		}
		dataSource = new JdbcDataSource();
		dataSource.setURL(URL);
		dataSource.setUser("sa");
		context = new SqlToyContext();
		context.setDefaultDataSource(dataSource);
		context.setDialect("h2");
		context.initialize();
	}

	private static DataSource recordingDataSource(List<String> executedSql) {
		return (DataSource) Proxy.newProxyInstance(QueryGetValueLockModeTest.class.getClassLoader(),
				new Class<?>[] { DataSource.class }, (proxy, method, args) -> {
					Object result;
					try {
						result = method.invoke(dataSource, args);
					} catch (InvocationTargetException e) {
						throw e.getCause();
					}
					if ("getConnection".equals(method.getName()) && result instanceof Connection) {
						Connection target = (Connection) result;
						return Proxy.newProxyInstance(QueryGetValueLockModeTest.class.getClassLoader(),
								new Class<?>[] { Connection.class }, (connProxy, connMethod, connArgs) -> {
									if ("prepareStatement".equals(connMethod.getName()) && connArgs != null
											&& connArgs.length > 0 && connArgs[0] instanceof String) {
										executedSql.add((String) connArgs[0]);
									}
									try {
										return connMethod.invoke(target, connArgs);
									} catch (InvocationTargetException e) {
										throw e.getCause();
									}
								});
					}
					return result;
				});
	}

	@Test
	@DisplayName("getValue与getOne/find一致在SQL上追加锁模式")
	public void testGetValuePassesLockMode() {
		List<String> executedSql = new ArrayList<>();
		DataSource recording = recordingDataSource(executedSql);
		Query query = new Query(context, dataSource).dataSource(recording).sql("select id from lambda_lock where id = 7")
				.lock(LockMode.UPGRADE);
		assertEquals(7, ((Number) query.getValue()).intValue());
		assertEquals(7, query.getValue(Integer.class).intValue());
		assertEquals(2, executedSql.size());
		for (String sql : executedSql) {
			assertTrue(sql.toLowerCase(Locale.ROOT).contains("for update"), "getValue未传递lockMode,SQL为:" + sql);
		}
	}

	@Test
	@DisplayName("未设置lock时SQL不带锁后缀")
	public void testGetValueWithoutLockMode() {
		List<String> executedSql = new ArrayList<>();
		DataSource recording = recordingDataSource(executedSql);
		Query query = new Query(context, dataSource).dataSource(recording)
				.sql("select id from lambda_lock where id = 7");
		assertEquals(7, ((Number) query.getValue()).intValue());
		assertEquals(1, executedSql.size());
		assertFalse(executedSql.get(0).toLowerCase(Locale.ROOT).contains("for update"));
	}
}
