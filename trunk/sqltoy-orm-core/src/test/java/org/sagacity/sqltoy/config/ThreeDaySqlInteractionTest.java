package org.sagacity.sqltoy.config;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.SqlUtil;

class ThreeDaySqlInteractionTest {

	@BeforeAll
	static void registerFunctions() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	@Test
	void dialectQuotedTextSurvivesCommentCleaningAndConfigurationLoading() {
		String[][] cases = {
				{ "postgresql", "E'can\\'t -- remove /* text */'" },
				{ "postgresql", "$body$it's -- a literal /* keep */$body$" },
				{ "oracle", "q'[it's -- a literal /* keep */]'" },
				{ "sqlserver", "[order--detail]" },
				{ "sqlserver", "[order/*detail*/]" } };
		for (String[] item : cases) {
			String sql = "select " + item[1] + " as label from orders where id=:id";
			boolean backslash = SqlConfigParseUtils.isBackslashEscape(item[0]);
			assertEquals(sql, SqlUtil.clearMark(sql, backslash, DataSourceUtils.getDBType(item[0])), item[0]);
			assertEquals(sql.length(), SqlUtil.maskSqlComments(sql, backslash,
					DataSourceUtils.getDBType(item[0])).length());
			SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(sql, item[0], SqlType.search);
			assertTrue(config.getSql().contains(item[1]), config.getSql());
			assertArrayEquals(new String[] { "id" }, config.getParamsName(), config.getSql());
		}
	}

	@Test
	void functionConversionSkipsQuotedIdentifiersAndPreservesFollowingFunctions() {
		String sql = "select [nvl(a,b)--column], nvl(status,0) from orders where id=:id";
		String converted = FunctionUtils.getDialectSql(sql, "sqlserver");
		assertTrue(converted.contains("[nvl(a,b)--column]"), converted);
		assertTrue(converted.contains("isnull(status,0)"), converted);
		assertEquals("select isnull([price]],),amount],0)",
				FunctionUtils.getDialectSql("select nvl([price]],),amount],0)", "sqlserver"));
		for (String literal : Arrays.asList("E'can\\'t nvl(a,b), )'", "$body$it's nvl(a,b), )$body$",
				"q'[it's nvl(a,b), )]'")) {
			String function = "select nvl(" + literal + ", 'fallback'), nvl(status,0) from orders";
			String output = FunctionUtils.getDialectSql(function, "sqlserver");
			assertTrue(output.contains("isnull(" + literal + ", 'fallback')"), output);
			assertTrue(output.contains("isnull(status,0)"), output);
		}
	}

	@Test
	void mysqlHashCommentsDoNotConsumeDynamicSegmentsOrCodeOnFollowingLine() {
		String sql = "select id from orders where 1=1 #[and status=:status] # comment (:ignored)\n and id=:id";
		SqlToyConfig config = SqlConfigParseUtils.parseSqlToyConfig(sql, "mysql", SqlType.search);
		assertArrayEquals(new String[] { "status", "id" }, config.getParamsName(), config.getSql());
		assertTrue(config.getSql().contains("#[and status=:status]"), config.getSql());
		assertEquals("select 3", SqlUtil.clearMark("select 3--说明", true, DataSourceUtils.DBType.MYSQL));
	}

	@Test
	void postgresArrayArgumentsKeepTheirCommasAndSubscripts() {
		String arrays = "array[[1,2],[3,4]],array[[5,6],[7,8]]";
		assertEquals("select coalesce(" + arrays + ")",
				FunctionUtils.getDialectSql("select nvl(" + arrays + ")", "postgresql"));
		assertEquals("select coalesce((array[[1,2],[3,4]])[1][2],0)",
				FunctionUtils.getDialectSql("select nvl((array[[1,2],[3,4]])[1][2],0)", "postgresql"));
	}
}
