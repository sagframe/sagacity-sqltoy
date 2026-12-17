package org.sagacity.sqltoy.plugins.function;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.utils.DataSourceUtils;

/**
 * 回归：concat 转 || 拼接时实参必须括号化,否则算术实参在 || 低优先级下被重新分组静默错值
 * (SQLite concat(1+2,'x') 修复前返回 3)。dialect=kingbase 为类PG形态,||即拼接,与oracle系同分支;
 * 产物不含函数名,@include 二次解析不会重复改写(MySQL/Oracle 兼容模式配 dialect=mysql/oracle)。
 */
public class ConcatPrecedenceRegressionTest {

	@BeforeAll
	static void initialize() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
	}

	private static String c(String sql, String dialect) {
		return FunctionUtils.getDialectSql(sql, dialect);
	}

	private static String query(Statement st, String sql) throws Exception {
		try (ResultSet rs = st.executeQuery(sql)) {
			return rs.next() ? String.valueOf(rs.getObject(1)) : null;
		}
	}

	@Test
	public void sqliteArithmeticArgumentsKeepGrouping() throws Exception {
		try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:"); Statement st = conn.createStatement()) {
			assertEquals("3x", query(st, c("select concat(1+2,'x')", "sqlite")));
			assertEquals("a6", query(st, c("select concat('a',2*3)", "sqlite")));
			assertEquals("ab-c", query(st, c("select concat(concat('a','b'),'-','c')", "sqlite")));
			assertEquals("null", query(st, c("select concat(null,'x')", "sqlite")));
		}
	}

	@Test
	public void oracleFamilyArgumentsAreParenthesized() {
		assertEquals("select ((a)||(1+2)||('x')) from t", c("select concat(a,1+2,'x') from t", "oracle"));
		assertEquals("select ((a)||(b)||(c)) from t", c("select concat(a,b,c) from t", "db2"));
		// 两参 oracle 系原生透传
		assertEquals("select concat(a,b) from t", c("select concat(a,b) from t", "oracle"));
	}

	@Test
	public void kingbaseVariadicUsesParenthesizedConcatenation() {
		// 类PG形态||即拼接;产物不含concat函数名,include二次解析安全
		assertEquals("select ((a)||(b)||(c)) from t", c("select concat(a,b,c) from t", "kingbase"));
		// 两参走原生
		assertEquals("select concat(a,b) from t", c("select concat(a,b) from t", "kingbase"));
	}

	@Test
	public void mysqlFamilyKeepsNativeConcat() {
		String sql = "select concat(a,1+2,'x') from t";
		assertEquals(sql, c(sql, "mysql"));
		assertEquals(DataSourceUtils.DBType.MYSQL, DataSourceUtils.getDBType("mysql"));
	}
}