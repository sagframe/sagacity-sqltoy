package org.sagacity.sqltoy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Collections;
import java.util.TimeZone;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.ParamFilterModel;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.dialect.QueryExecutorBuilder;
import org.sagacity.sqltoy.dialect.utils.DialectUtils;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.TimeUnit;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DateUtil;

public class ReviewRound2ProbeTest {

	private static <T> T inZones(String jvmZone, String sqltoyZone, java.util.concurrent.Callable<T> action)
			throws Exception {
		TimeZone oldZone = TimeZone.getDefault();
		String oldProp = System.getProperty("sqltoy.default_zone");
		final Object[] result = new Object[1];
		final Throwable[] error = new Throwable[1];
		try {
			TimeZone.setDefault(TimeZone.getTimeZone(jvmZone));
			System.setProperty("sqltoy.default_zone", sqltoyZone);
			Thread worker = new Thread(() -> {
				try {
					result[0] = action.call();
				} catch (Throwable e) {
					error[0] = e;
				}
			});
			worker.start();
			worker.join();
			if (error[0] != null) {
				throw new RuntimeException(error[0]);
			}
			@SuppressWarnings("unchecked")
			T typed = (T) result[0];
			return typed;
		} finally {
			TimeZone.setDefault(oldZone);
			if (oldProp == null) {
				System.clearProperty("sqltoy.default_zone");
			} else {
				System.setProperty("sqltoy.default_zone", oldProp);
			}
		}
	}

	@Test
	public void previousWeekRegressionIsFixed() throws Exception {
		Object value = inZones("UTC", "Asia/Shanghai", () -> {
			ParamFilterModel f = new ParamFilterModel();
			f.setFilterType("to-date");
			f.setParams(new String[] { "d" });
			f.setFormat("FIRST_OF_WEEK");
			f.setType("localdate");
			return ParamFilterProcessor.filterValue(null, new String[] { "d" }, new Object[] { "2026-12-24" },
					Collections.singletonList(f))[0];
		});
		assertEquals("2026-12-21", value.toString());
	}

	@Test
	public void previousDateDiffTimezoneRegressionIsFixed() throws Exception {
		Object value = inZones("Asia/Shanghai", "UTC", () -> {
			ParamFilterModel f = new ParamFilterModel();
			f.setFilterType("date_diff");
			f.setParams(new String[] { "start", "end" });
			f.setParam("diff");
			f.setTimeUnit(TimeUnit.MONTHS);
			return ParamFilterProcessor.filterValue(null, new String[] { "start", "end", "diff" },
					new Object[] { "2026-01-31", "2026-03-01", null }, Collections.singletonList(f))[2];
		});
		assertEquals(2L, value);
	}

	@Test
	public void format2ChinaUsesInconsistentZone() throws Exception {
		String value = inZones("UTC", "Asia/Shanghai", () -> DateUtil.format2China("2026-12-24 00:30:00"));
		assertEquals("2026年12月24日0时30分0秒", value);
	}

	@Test
	public void sqlDateUsesInconsistentZone() throws Exception {
		String value = inZones("UTC", "Asia/Shanghai", () -> DateUtil.getSqlDate("2026-12-24").toString());
		assertEquals("2026-12-24", value);
	}

	@Test
	public void timestampUsesInconsistentZone() throws Exception {
		String value = inZones("UTC", "Asia/Shanghai", () -> DateUtil.getTimestamp("2026-12-24").toString());
		assertEquals("2026-12-24 00:00:00.0", value);
	}

	@Test
	public void kingbasePagingReparseStillMissing() throws Exception {
		FunctionUtils.setFunctionConverts(java.util.Arrays.asList("default"));
		String raw = "select dateadd(week, 1+0, create_time) from t where id=?";
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(raw, "mysql", SqlType.search);
		QueryExecutor query = new QueryExecutor(raw).values(1);
		SqlToyContext context = new SqlToyContext();
		QueryExecutorBuilder.initQueryExecutor(context, query.getInnerModel(), config, true);
		DBProfile old = SqlToyThreadDataHolder.getDBProfile();
		DBProfile profile = new DBProfile("jdbc:kingbase8://probe", "kingbase", DataSourceUtils.DBType.KINGBASE,
				"KingbaseES", 9, null, null, false).asEffective(DataSourceUtils.DBType.MYSQL, "mysql");
		try {
			SqlToyThreadDataHolder.setDBProfile(profile);
			SqlToyConfig unified = DialectUtils.getUnifyParamsNamedConfig(context, config, query, profile, true);
			String sql = unified.getSql("mysql");
			assertEquals(true, sql.contains("TIMESTAMPADD('WEEK'"), sql);
		} finally {
			if (old == null) {
				SqlToyThreadDataHolder.clearDBProfile();
			} else {
				SqlToyThreadDataHolder.setDBProfile(old);
			}
		}
	}

	@Test
	public void substrMixedBothStillFails() throws Exception {
		FunctionUtils.setFunctionConverts(java.util.Arrays.asList("default"));
		String sql = FunctionUtils.getDialectSql(
				"select substr(?, -2, ? + length(name)) from (select 'abcdef' as name) x", "h2");
		try (Connection conn = DriverManager.getConnection("jdbc:h2:mem:substr_probe2;DB_CLOSE_DELAY=-1", "sa", "");
				PreparedStatement ps = conn.prepareStatement(sql)) {
			ps.setString(1, "abcdef");
			ps.setInt(2, 1);
			try (ResultSet rs = ps.executeQuery()) {
				rs.next();
				assertEquals("ef", rs.getString(1));
			}
		}
	}
}
