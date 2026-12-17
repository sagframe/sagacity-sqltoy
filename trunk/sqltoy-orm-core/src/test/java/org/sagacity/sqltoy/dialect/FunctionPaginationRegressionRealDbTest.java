package org.sagacity.sqltoy.dialect;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;

/** 真库回归。缺少对应 Docker 数据库时，按单库假设跳过。 */
public class FunctionPaginationRegressionRealDbTest {
	private static Connection pg;
	private static Connection kingbase;
	private static Connection db2;
	private static Connection oracle;
	private static Connection opengauss;
	private static Connection oceanbase;

	@BeforeAll
	static void initialize() throws Exception {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
		pg = connect("org.postgresql.Driver", "jdbc:postgresql://localhost:5433/postgres", "postgres", "Sqltoy@2026");
		kingbase = connect("com.kingbase8.Driver", "jdbc:kingbase8://[::1]:54321/kingbase", "system", "Sqltoy@2026");
		db2 = connect("com.ibm.db2.jcc.DB2Driver", "jdbc:db2://localhost:50000/SQLTOYDB", "db2inst1",
				"Sqltoy@2026");
		oracle = connect("oracle.jdbc.OracleDriver", "jdbc:oracle:thin:@//localhost:1521/FREEPDB1", "system",
				"Sqltoy@2026");
		opengauss = connect("org.opengauss.Driver", "jdbc:opengauss://localhost:5432/postgres", "gaussdb",
				"Sqltoy@2026");
		oceanbase = connect("com.oceanbase.jdbc.Driver", "jdbc:oceanbase://localhost:2881/test", "root@test",
				"");
	}

	private static Connection connect(String driver, String url, String user, String password) {
		try {
			Class.forName(driver);
			return DriverManager.getConnection(url, user, password);
		} catch (Exception e) {
			return null;
		}
	}

	@AfterAll
	static void closeConnections() throws Exception {
		close(pg);
		close(kingbase);
		close(db2);
		close(oracle);
		close(opengauss);
		close(oceanbase);
	}

	private static void close(Connection connection) throws Exception {
		if (connection != null) {
			connection.close();
		}
	}

	@Test
	void decodeComparisonWorksInPostgresPaginationCount() throws Exception {
		verifyDecodeCount(pg, "postgresql");
	}

	@Test
	void decodeComparisonWorksInKingbasePaginationCount() throws Exception {
		verifyDecodeCount(kingbase, "kingbase");
	}

	@Test
	void decodeComparisonWorksInDb2PaginationCount() throws Exception {
		verifyDecodeCount(db2, "db2");
	}

	private static void verifyDecodeCount(Connection connection, String dialect) throws Exception {
		assumeTrue(connection != null, dialect + " probe absent");
		String source = "select count(*) from (select role_name from (values (cast('vip' as varchar(20))),"
				+ " (cast('user' as varchar(20)))) as roles(role_name)"
				+ " where decode(role_name,'vip',1,0)=1) page_rows";
		String sql = FunctionUtils.getDialectSql(source, dialect);
		assertTrue(sql.contains("(case "), dialect + ": " + sql);
		try (Statement statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
			assertTrue(rows.next(), dialect + " count query returned no row");
			assertEquals(1, rows.getInt(1), dialect + " count mismatch");
		}
	}

	@Test
	void oracleFamilyListParameterBindsOnceAndMatches() throws Exception {
		assumeTrue(oracle != null, "Oracle probe absent");
		for (String dialect : Arrays.asList("oracle", "oracle11", "oceanbase")) {
			String source = "select case when find_in_set('vip',?)>0 then 1 else 0 end from dual";
			String sql = FunctionUtils.getDialectSql(source, dialect);
			assertFalse(sql.contains("find_in_set("), dialect + ": " + sql);
			assertEquals(1, sql.chars().filter(character -> character == '?').count(), dialect + ": " + sql);
			try (PreparedStatement statement = oracle.prepareStatement(sql)) {
				statement.setString(1, "user,vip");
				try (ResultSet rows = statement.executeQuery()) {
					assertTrue(rows.next(), dialect + " returned no row");
					assertEquals(1, rows.getInt(1), dialect + " list membership mismatch");
				}
			}
		}
	}

	@Test
	void openGaussListParameterBindsOnceAndMatches() throws Exception {
		assumeTrue(opengauss != null, "openGauss probe absent");
		String source = "select case when find_in_set('vip',?)>0 then 1 else 0 end";
		String sql = FunctionUtils.getDialectSql(source, "opengauss");
		assertFalse(sql.contains("find_in_set("), sql);
		assertEquals(1, sql.chars().filter(character -> character == '?').count(), sql);
		try (PreparedStatement statement = opengauss.prepareStatement(sql)) {
			statement.setString(1, "user,vip");
			try (ResultSet rows = statement.executeQuery()) {
				assertTrue(rows.next(), "openGauss returned no row");
				assertEquals(1, rows.getInt(1), "openGauss list membership mismatch");
			}
		}
	}

	@Test
	void oceanBaseMysqlTenantExecutesNativeListParameter() throws Exception {
		assumeTrue(oceanbase != null, "OceanBase probe absent");
		String source = "select case when find_in_set('vip',?)>0 then 1 else 0 end";
		String sql = FunctionUtils.getDialectSql(source, "mysql");
		assertEquals(source, sql, "OceanBase CE probe uses its MySQL-mode tenant");
		assertEquals(1, sql.chars().filter(character -> character == '?').count(), sql);
		try (PreparedStatement statement = oceanbase.prepareStatement(sql)) {
			statement.setString(1, "user,vip");
			try (ResultSet rows = statement.executeQuery()) {
				assertTrue(rows.next(), "OceanBase returned no row");
				assertEquals(1, rows.getInt(1), "OceanBase list membership mismatch");
			}
		}
	}
}
