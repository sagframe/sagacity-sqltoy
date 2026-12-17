package org.sagacity.sqltoy.dialect;

import java.sql.Connection;
import java.sql.PreparedStatement;

import org.junit.jupiter.api.Test;

/**
 * @Author junhua
 * @Description 增加对h2数据库的支持，h2与pg类似
 * @Date 2022/08/29 下午17:32
 **/
public class H2DialectTest {

	private static final String LEGACY_DB = legacyDbPath();

	// 地址统一由不入库的 target/h2-probe.properties 的path键提供,缺省落项目内target,不再指向原作者本机家目录
	private static String legacyDbPath() {
		java.util.Properties probe = org.sagacity.sqltoy.support.RealDbProbeSupport.load("h2");
		String fallback = "target/h2dialect/jztools";
		return probe != null ? probe.getProperty("path", fallback) : fallback;
	}

	// H2 file模式连不上会自建空库:既在项目外留游离文件,又让用例因表不存在被catch吞掉而假绿。
	// IFEXISTS=TRUE禁止自建,并校验legacy schema确实存在(仅文件存在不够,空库也会让用例假绿)
	@org.junit.jupiter.api.BeforeAll
	public static void requireLegacyDb() {
		boolean hasSchema = false;
		try (Connection conn = java.sql.DriverManager.getConnection(
				"jdbc:h2:file:" + LEGACY_DB + ";IFEXISTS=TRUE;ACCESS_MODE_DATA=r", "root", "root");
				java.sql.ResultSet rs = conn.getMetaData().getTables(null, null, "TABLE1", null)) {
			hasSchema = rs.next();
		} catch (Exception e) {
			hasSchema = false;
		}
		org.junit.jupiter.api.Assumptions.assumeTrue(hasSchema, "jztools库不可用或无TABLE1,跳过h2方言验证");
	}

	@Test
	public void testValidateQuery() {
		try {
			String validateQuerySql = "SELECT 1";
			Connection conn = DBUtilsTest.getConnection(DBUtilsTest.DRIVER_H2,
					"jdbc:h2:file:" + LEGACY_DB, "root", "root");

			PreparedStatement pst = null;
			try {
				pst = conn.prepareStatement(validateQuerySql);
				pst.executeQuery();
			} catch (Exception e) {
				e.printStackTrace();
			} finally {
				if (pst != null)
					pst.close();
				if (conn != null)
					conn.close();
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	@Test
	public void testLock() {
		try {
			String query = "SELECT * FROM table1 FOR UPDATE nowait";
			Connection conn = DBUtilsTest.getConnection(DBUtilsTest.DRIVER_H2,
					"jdbc:h2:file:" + LEGACY_DB, "root", "root");

			PreparedStatement pst = null;
			try {
				pst = conn.prepareStatement(query);
				pst.executeQuery();
			} catch (Exception e) {
				e.printStackTrace();
			} finally {
				if (pst != null)
					pst.close();
				if (conn != null)
					conn.close();
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	@Test
	public void testRandom() {
		try {
			String random = "SELECT * FROM TABLE1 ORDER BY random() LIMIT 2";
			Connection conn = DBUtilsTest.getConnection(DBUtilsTest.DRIVER_H2,
					"jdbc:h2:file:" + LEGACY_DB, "root", "root");

			PreparedStatement pst = null;
			try {
				pst = conn.prepareStatement(random);
				pst.executeQuery();
			} catch (Exception e) {
				e.printStackTrace();
			} finally {
				if (pst != null)
					pst.close();
				if (conn != null)
					conn.close();
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	@Test
	public void testSeq() {
		try {
			String seq = "INSERT INTO TABLE1 VALUES ( nextval('test') )";
			Connection conn = DBUtilsTest.getConnection(DBUtilsTest.DRIVER_H2,
					"jdbc:h2:file:" + LEGACY_DB, "root", "root");

			PreparedStatement pst = null;
			try {
				pst = conn.prepareStatement(seq);
				pst.execute();
			} catch (Exception e) {
				e.printStackTrace();
			} finally {
				if (pst != null)
					pst.close();
				if (conn != null)
					conn.close();
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	@Test
	public void testPage() {
		try {
			String pageSql = "SELECT * FROM TABLE1  LIMIT 1 OFFSET 1";
			Connection conn = DBUtilsTest.getConnection(DBUtilsTest.DRIVER_H2,
					"jdbc:h2:file:" + LEGACY_DB, "root", "root");

			PreparedStatement pst = null;
			try {
				pst = conn.prepareStatement(pageSql);
				pst.executeQuery();
			} catch (Exception e) {
				e.printStackTrace();
			} finally {
				if (pst != null)
					pst.close();
				if (conn != null)
					conn.close();
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	@Test
	public void testNvl() {
		try {
			String nvlsql = "SELECT COALESCE(id,100) FROM TABLE1";
			Connection conn = DBUtilsTest.getConnection(DBUtilsTest.DRIVER_H2,
					"jdbc:h2:file:" + LEGACY_DB, "root", "root");

			PreparedStatement pst = null;
			try {
				pst = conn.prepareStatement(nvlsql);
				pst.executeQuery();
			} catch (Exception e) {
				e.printStackTrace();
			} finally {
				if (pst != null)
					pst.close();
				if (conn != null)
					conn.close();
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

	@Test
	public void testMerge() {
		try {
			String nvlsql = "MERGE INTO TABLE1 AS T USING TABLE12 AS S" + "    ON T.ID = S.ID"
					+ "    WHEN MATCHED AND T.COL2 <> 'FINAL' THEN" + "        UPDATE SET T.COL1 = S.COL1"
					+ "    WHEN MATCHED AND T.COL2 = 'FINAL' THEN" + "        DELETE" + "    WHEN NOT MATCHED THEN"
					+ "        INSERT (ID, COL1, COL2) VALUES(S.ID, S.COL1, S.COL2)";
			Connection conn = DBUtilsTest.getConnection(DBUtilsTest.DRIVER_H2,
					"jdbc:h2:file:" + LEGACY_DB, "root", "root");

			PreparedStatement pst = null;
			try {
				pst = conn.prepareStatement(nvlsql);
				pst.execute();
			} catch (Exception e) {
				e.printStackTrace();
			} finally {
				if (pst != null)
					pst.close();
				if (conn != null)
					conn.close();
			}
		} catch (Exception e) {
			e.printStackTrace();
		}
	}

}
