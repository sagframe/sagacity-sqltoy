package org.sagacity.sqltoy.config;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.utils.SqlUtil;

/**
 * @description 不完整SQL由数据库报告语法错误，完整注释按框架规则清理。
 * @author zhongxuchen
 */
public class SqlIncompleteLiteralTest {

	@Test
	public void malformedSqlStillReportsAnError() throws Exception {
		try (Connection connection = DriverManager.getConnection("jdbc:h2:mem:");
				Statement statement = connection.createStatement()) {
			for (String sql : Arrays.asList("select 'unclosed -- comment", "select 1 /* unclosed", "select 1 <!-- unclosed",
					"select 1 #[and id=:id")) {
				String cleaned = SqlUtil.clearMark(sql);
				assertThrows(SQLException.class, () -> statement.execute(cleaned), sql);
			}
		}
	}

	@Test
	public void completeCommentsBeforeMalformedSqlAreRemoved() {
		String cleared = SqlUtil.clearMark(
				"select a, /* c1 */ b from t -- c2\nwhere x='v' -- c3\nand y='unclosed -- c4");
		assertFalse(cleared.contains("c1"), "块注释须剔除: " + cleared);
		assertFalse(cleared.contains("c2"), "行注释须剔除: " + cleared);
		assertFalse(cleared.contains("c3"), "行注释须剔除: " + cleared);
	}
}
