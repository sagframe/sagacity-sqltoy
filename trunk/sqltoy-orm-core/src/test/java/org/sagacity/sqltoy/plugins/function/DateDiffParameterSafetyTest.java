package org.sagacity.sqltoy.plugins.function;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.plugins.function.impl.DateDiff;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

class DateDiffParameterSafetyTest {

	private final DateDiff function = new DateDiff();

	@BeforeAll
	static void registerFunctions() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	@Test
	void duplicatedPositionalParametersPreserveSourceFunction() {
		int[] dialects = { DBType.MYSQL, DBType.POSTGRESQL, DBType.KINGBASE, DBType.DB2, DBType.SQLITE,
				DBType.CLICKHOUSE, DBType.HANA, DBType.OPENGAUSS };
		for (int dialect : dialects) {
			assertNull(function.wrap(dialect, "timestampdiff", true, "month", "?", "current_date"),
					"dialect=" + dialect);
		}
		String sql = "select timestampdiff(month, ?, current_date)";
		assertEquals(sql, FunctionUtils.getDialectSql(sql, "postgresql"));
	}

	@Test
	void twoPositionalArgumentsKeepTheirOrder() {
		assertNull(function.wrap(DBType.POSTGRESQL, "timestampdiff", true, "day", "?", "?"));
		assertNull(function.wrap(DBType.ORACLE, "timestampdiff", true, "year", "?", "?"));
		assertNull(function.wrap(DBType.MYSQL, "timestampdiff", true, "day", "?", "?"));
		assertEquals("DATEDIFF(DAY,?,?)",
				function.wrap(DBType.SQLSERVER, "timestampdiff", true, "day", "?", "?"));
		assertNotNull(function.wrap(DBType.MYSQL, "timestampdiff", true, "hour", "?", "?"));
	}

	@Test
	void namedParametersStillExpandAndBindAllOccurrences() {
		String sql = FunctionUtils.getDialectSql("select timestampdiff(month,:beginDate,current_date)", "postgresql");
		Timestamp start = Timestamp.valueOf("2025-11-01 00:00:00");
		SqlToyResult result = SqlConfigParseUtils.processSql(sql, new String[] { "beginDate" },
				new Object[] { start }, "postgresql");
		assertEquals(2, result.getParamsValue().length);
		assertEquals(start, result.getParamsValue()[0]);
		assertEquals(start, result.getParamsValue()[1]);
	}

	@Test
	void literalsColumnsCommentsAndQuestionMarkEscapesRemainConvertible() {
		assertNotNull(function.wrap(DBType.POSTGRESQL, "timestampdiff", true, "month", "created_at", "current_date"));
		assertNotNull(function.wrap(DBType.POSTGRESQL, "timestampdiff", true, "month", "'2025-01-01'",
				"'2026-01-01'"));
		assertNotNull(function.wrap(DBType.POSTGRESQL, "timestampdiff", true, "month", "created_at /* ? */",
				"current_date"));
		assertNotNull(function.wrap(DBType.POSTGRESQL, "timestampdiff", true, "month",
				"case when json_value ?? 'key?' then created_at else current_date end", "current_date"));
		assertNotNull(function.wrap(DBType.POSTGRESQL, "timestampdiff", true, "day", "?", "current_date"));
	}

	@Test
	void h2SafePositionParametersCalculateBothDayDiffDirections() throws Exception {
		try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:datediff_parameter_safety")) {
			String[] sources = { "select datediff(?,?)", "select timestampdiff(day,?,?)" };
			int[] expected = { -2, 2 };
			for (int i = 0; i < sources.length; i++) {
				String sql = FunctionUtils.getDialectSql(sources[i], "h2");
				try (PreparedStatement statement = connection.prepareStatement(sql)) {
					statement.setTimestamp(1, Timestamp.valueOf("2026-12-01 00:00:00"));
					statement.setTimestamp(2, Timestamp.valueOf("2026-12-03 00:00:00"));
					try (ResultSet result = statement.executeQuery()) {
						assertTrue(result.next());
						assertEquals(expected[i], result.getInt(1), sql);
					}
				}
			}
		}
	}
}
