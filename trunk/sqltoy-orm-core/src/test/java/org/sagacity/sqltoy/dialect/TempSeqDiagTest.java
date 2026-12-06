package org.sagacity.sqltoy.dialect;

import java.sql.Connection;

import org.junit.jupiter.api.Test;

public class TempSeqDiagTest {
	@Test
	public void probe() throws Exception {
		try (Connection conn = DBUtilsTest.probeConnection("sqlserver", DBUtilsTest.DRIVER_SQLSERVER)) {
			System.out.println("[DIAG] conn ok");
		}
	}
}
