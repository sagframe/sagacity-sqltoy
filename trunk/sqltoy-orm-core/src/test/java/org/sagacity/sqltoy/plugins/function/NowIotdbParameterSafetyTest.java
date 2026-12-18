package org.sagacity.sqltoy.plugins.function;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** IoTDB now() 无精度参数;只允许丢弃常量 fsp,占位符实参必须保留原 SQL。 */
class NowIotdbParameterSafetyTest {

	@BeforeAll
	static void registerFunctions() {
		FunctionUtils.setFunctionConverts(List.of("default"));
	}

	@Test
	void placeholderPrecisionArgumentKeepsOriginalFunction() {
		for (String source : List.of("select now(?) from t", "select now(:fsp) from t", "select now(#[fsp]) from t",
				"select now(?) from t where id=?", "select now(:fsp) from t where id=:id")) {
			assertEquals(source, FunctionUtils.getDialectSql(source, "iotdb"), source);
		}
	}

	@Test
	void constantPrecisionAndNoArgFormsStillConvert() {
		for (String source : List.of("select now(6) from t", "select now(0) from t", "select now() from t",
				"select now(6) from t where id=?", "select current_timestamp from t", "select sysdate from t")) {
			String converted = FunctionUtils.getDialectSql(source, "iotdb");
			assertEquals(source.replaceFirst("(?i)now\\(\\d*\\)|current_timestamp|sysdate", "now()"), converted,
					source);
		}
	}
}
