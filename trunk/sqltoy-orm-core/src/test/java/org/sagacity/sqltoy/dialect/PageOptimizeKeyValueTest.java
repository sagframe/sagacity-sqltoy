package org.sagacity.sqltoy.dialect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.sql.Connection;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.PageOptimize;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;

class PageOptimizeKeyValueTest {

	private String key(Object... values) throws Exception {
		QueryExecutor query = new QueryExecutor("select * from page_key_values where a=? and b=?",
				new String[] { "a", "b" }, values);
		return PageOptimizeUtils.generateOptimizeKey(new SqlToyContext(), new SqlToyConfig("h2"), query,
				new PageOptimize().aliveMax(100).aliveSeconds(60));
	}

	@Test
	void dateMillisecondsAndTimestampNanosecondsParticipateInKey() throws Exception {
		long second = 1_800_000_000_000L;
		assertNotEquals(key(new Date(second)), key(new Date(second + 500)));
		Timestamp first = Timestamp.valueOf("2026-12-01 00:00:00.123456");
		Timestamp secondValue = Timestamp.valueOf("2026-12-01 00:00:00.123457");
		assertEquals(first.getTime(), secondValue.getTime());
		assertNotEquals(key(first), key(secondValue));
		assertEquals(key(new Date(second)), key(new Date(second)));
	}

	@Test
	void scalarParameterBoundariesAndNullsAreUnambiguous() throws Exception {
		assertNotEquals(key("left,b=middle", "right"), key("left", "middle,b=right"));
		assertNotEquals(key((Object) null), key("null"));
		assertNotEquals(key(1), key("1"));
		assertNotEquals(key(""), key((Object) null));
	}

	@Test
	void collectionItemsAndNestedArraysRetainBoundaries() throws Exception {
		assertNotEquals(key((Object) new String[] { "a,b", "c" }),
				key((Object) new String[] { "a", "b,c" }));
		assertNotEquals(key((Object) new Object[] { null }), key((Object) new String[] { "null" }));
		assertEquals(key((Object) new int[] { 1, 2 }), key(Arrays.asList(1, 2)));
		assertEquals(key((Object) new Object[] { new int[] { 1, 2 }, Arrays.asList("x", null) }),
				key((Object) new Object[] { new Integer[] { 1, 2 }, Arrays.asList("x", null) }));
	}

	@Test
	void daoPaginationUsesDifferentCountsForDatesWithinTheSameSecond() throws Exception {
		JdbcDataSource source = new JdbcDataSource();
		source.setURL("jdbc:h2:mem:page_key_dates_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
		source.setUser("sa");
		SqlToyContext context = new SqlToyContext();
		context.setDefaultDataSource(source);
		try {
			try (Connection connection = source.getConnection(); Statement statement = connection.createStatement()) {
				statement.execute("create table page_key_dates(id int, created_at timestamp)");
				statement.execute("insert into page_key_dates values(1,timestamp '2026-12-01 10:00:00.100'),"
						+ "(2,timestamp '2026-12-01 10:00:00.400'),(3,timestamp '2026-12-01 10:00:00.800')");
			}
			context.initialize();
			LightDao dao = new DefaultLightDaoImpl(context);
			PageOptimize optimize = new PageOptimize().aliveMax(100).aliveSeconds(60);
			String sql = "select id from page_key_dates where created_at>=:startTime order by id";
			long second = Timestamp.valueOf("2026-12-01 10:00:00").getTime();
			QueryResult first = dao.findPageByQuery(new Page(1, 1), new QueryExecutor(sql).names("startTime")
					.values(new Date(second)).pageOptimize(optimize));
			QueryResult secondPage = dao.findPageByQuery(new Page(1, 1), new QueryExecutor(sql).names("startTime")
					.values(new Date(second + 500)).pageOptimize(optimize));
			QueryResult repeated = dao.findPageByQuery(new Page(1, 1), new QueryExecutor(sql).names("startTime")
					.values(new Date(second + 500)).pageOptimize(optimize));
			assertEquals(3L, first.getRecordCount());
			assertEquals(1L, secondPage.getRecordCount());
			assertEquals(1, secondPage.getRows().size());
			assertEquals(1L, repeated.getRecordCount());
		} finally {
			context.destroy();
			try (Connection connection = source.getConnection(); Statement statement = connection.createStatement()) {
				statement.execute("shutdown");
			}
		}
	}
}
