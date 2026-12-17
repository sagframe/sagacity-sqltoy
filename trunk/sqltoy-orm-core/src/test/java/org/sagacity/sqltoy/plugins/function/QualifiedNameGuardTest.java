package org.sagacity.sqltoy.plugins.function;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * 回归：限定名守卫(B1第一步)。schema.func(显式限定调用整体跳过,改写会产生悬空前缀非法SQL;
 * 跳过后续搜必须从匹配末尾分隔符起,保证同一适配器紧邻嵌套与裸关键字紧邻不漏转换。
 * 表名/CTE/别名守卫按SQL结构后续补入,不在本批。
 */
public class QualifiedNameGuardTest {

	@BeforeAll
	static void initialize() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	private static String c(String sql, String dialect) {
		return FunctionUtils.getDialectSql(sql, dialect);
	}

	@Test
	public void qualifiedCallPassesThrough() {
		String sql = "select pg_catalog.concat(a,b,c) from t";
		assertEquals(sql, c(sql, "kingbase"));
		assertEquals(sql, c(sql, "sqlite"));
		// 点号后带空白同样识别
		String spaced = "select pg_catalog. concat(a,b,c) from t";
		assertEquals(spaced, c(spaced, "kingbase"));
		// 其他适配器的限定调用同样保护(此前dbo.substr错误限定)
		String dbo = "select dbo.substr(name,1,2) from t";
		assertEquals(dbo, c(dbo, "sqlite"));
	}

	@Test
	public void sameAdapterNestedInsideQualifiedStillConverts() {
		String converted = c("select pg_catalog.concat(concat('a','b','c'),'d','e') from t", "kingbase");
		assertEquals("select pg_catalog.concat((('a')||('b')||('c')),'d','e') from t", converted);
	}

	@Test
	public void crossAdapterNestedInsideQualifiedStillConverts() {
		String converted = c("select pg_catalog.concat(nvl(a,b),c) from t", "kingbase");
		assertTrue(converted.startsWith("select pg_catalog.concat(coalesce("), converted);
	}

	@Test
	public void bareKeywordAfterQualifiedStillConverts() {
		String converted = c("select t.sysdate,current_timestamp from t", "sqlite");
		assertTrue(converted.contains("t.sysdate,"), converted);
		assertTrue(converted.contains("datetime('now','localtime')"), converted);
	}

	@Test
	public void qualifiedAndPlainMixConvertsOnlyPlain() {
		String converted = c("select pg_catalog.concat(a,b,c), concat(x,y,z) from t", "kingbase");
		assertEquals("select pg_catalog.concat(a,b,c), ((x)||(y)||(z)) from t", converted);
	}

	@Test
	public void plainConversionUnaffected() {
		assertEquals("select ((a)||(b)||(c)) from t", c("select concat(a,b,c) from t", "kingbase"));
		assertEquals("select coalesce(a,b) from t", c("select nvl(a,b) from t", "postgresql"));
	}
}