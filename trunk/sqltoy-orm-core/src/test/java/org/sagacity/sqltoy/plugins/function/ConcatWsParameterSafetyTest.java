package org.sagacity.sqltoy.plugins.function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** ConcatWs 会多次引用参数,NULL 拼接模板不能改变位置占位符数量。 */
class ConcatWsParameterSafetyTest {

	@BeforeAll
	static void registerFunctions() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	private static int questionMarks(String sql) {
		return sql.length() - sql.replace("?", "").length();
	}

	@Test
	void positionalArgumentsThatWouldBeDuplicatedStayUnchanged() {
		for (String dialect : Arrays.asList("oracle", "oracle11", "oceanbase", "db2", "sqlite", "hana", "clickhouse",
				"iotdb")) {
			for (String source : Arrays.asList("select concat_ws('-', name, ?) from t",
					"select concat_ws('-', name, ?, age) from t",
					"select concat_ws(?, name, ?) from t")) {
				assertEquals(source, FunctionUtils.getDialectSql(source, dialect), dialect + " " + source);
			}
		}
	}

	@Test
	void singlePositionalSeparatorIsStillConvertedWithoutChangingPlaceholderCount() {
		String source = "select concat_ws(?, name, 'x') from t";
		for (String dialect : Arrays.asList("oracle", "oracle11", "oceanbase", "db2", "sqlite", "hana", "clickhouse",
				"iotdb")) {
			String converted = FunctionUtils.getDialectSql(source, dialect);
			assertNotEquals(source, converted, dialect);
			assertTrue(questionMarks(converted) == 1, dialect + " " + converted);
		}
	}

	@Test
	void namedArgumentsCanStillExpandToRepeatedNamedPlaceholders() {
		String source = "select concat_ws(:sep, name, :value) from t";
		for (String dialect : Arrays.asList("oracle", "db2", "sqlite", "iotdb")) {
			String converted = FunctionUtils.getDialectSql(source, dialect);
			assertNotEquals(source, converted, dialect);
			assertTrue(converted.contains(":value"), dialect + " " + converted);
		}
	}
}
