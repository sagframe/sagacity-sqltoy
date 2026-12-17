package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.sql.Connection;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.callback.DataSourceCallbackHandler;
import org.sagacity.sqltoy.integration.impl.SimpleConnectionFactory;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/** processDataSource 嵌套调用必须恢复外层 DBProfile。 */
public class DataSourceUtilsNestedProfileTest {

	@Test
	public void nestedProcessDataSourceRestoresOuterProfile() {
		JdbcDataSource dataSource = new JdbcDataSource();
		dataSource.setURL("jdbc:h2:mem:nested_profile_test;DB_CLOSE_DELAY=-1");
		dataSource.setUser("sa");
		SqlToyContext context = new SqlToyContext();
		context.setConnectionFactory(new SimpleConnectionFactory());
		DataSourceCallbackHandler inner = new DataSourceCallbackHandler() {
			@Override
			public void doConnection(Connection conn, DBProfile profile) {
				assertSame(profile, SqlToyThreadDataHolder.getDBProfile());
			}
		};
		DataSourceCallbackHandler outer = new DataSourceCallbackHandler() {
			@Override
			public void doConnection(Connection conn, DBProfile profile) {
				assertSame(profile, SqlToyThreadDataHolder.getDBProfile());
				DataSourceUtils.processDataSource(context, dataSource, inner);
				assertSame(profile, SqlToyThreadDataHolder.getDBProfile(),
						"嵌套processDataSource结束后必须恢复外层DBProfile");
			}
		};
		DataSourceUtils.processDataSource(context, dataSource, outer);
		assertNull(SqlToyThreadDataHolder.getDBProfile(), "最外层结束后线程档案应清除");
	}

	@Test
	public void processDataSourceRestoresPreexistingProfile() {
		JdbcDataSource dataSource = new JdbcDataSource();
		dataSource.setURL("jdbc:h2:mem:preexisting_profile_test;DB_CLOSE_DELAY=-1");
		dataSource.setUser("sa");
		SqlToyContext context = new SqlToyContext();
		context.setConnectionFactory(new SimpleConnectionFactory());
		DBProfile existing = new DBProfile("jdbc:probe", "h2", DBType.H2, null, 0, null, null, false);
		SqlToyThreadDataHolder.setDBProfile(existing);
		try {
			DataSourceCallbackHandler handler = new DataSourceCallbackHandler() {
				@Override
				public void doConnection(Connection conn, DBProfile profile) {
					assertSame(profile, SqlToyThreadDataHolder.getDBProfile());
				}
			};
			DataSourceUtils.processDataSource(context, dataSource, handler);
			assertSame(existing, SqlToyThreadDataHolder.getDBProfile(),
					"嵌套/外层调用结束后应恢复调用前已有的DBProfile");
		} finally {
			SqlToyThreadDataHolder.clearDBProfile();
		}
	}
}
