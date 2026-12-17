package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyThreadDataHolder;
import org.sagacity.sqltoy.model.DBProfile;

/**
 * 回归测试：executeBatchSql剔除注释时，字面量反斜杠转义口径须跟随实际连接的数据库
 * 修复前固定传false：MySQL系脚本只要含\'(如'it\'s')，其后引号配对整体翻转——后续注释不再剔除、
 * 字符串里的--反被当成注释，最终提交的语句残缺(6.0.7的clearMark一律按\'转义，无此问题)
 */
public class SqlUtilExecuteBatchSqlDialectTest {
	private Boolean jvmEscaping;
	private DBProfile threadProfile;

	@BeforeEach
	public void isolateBackslashConvention() {
		// isBackslashEscapeDialect分层为全局开关 > 线程连接档案 > 方言，清空前两层以单测方言这一层
		jvmEscaping = SqlToyConstants.backslashEscaping;
		threadProfile = SqlToyThreadDataHolder.getDBProfile();
		SqlToyConstants.backslashEscaping = null;
		SqlToyThreadDataHolder.clearDBProfile();
	}

	@AfterEach
	public void restoreBackslashConvention() {
		SqlToyConstants.backslashEscaping = jvmEscaping;
		SqlToyThreadDataHolder.setDBProfile(threadProfile);
	}

	@Test
	public void mysqlEscapedQuoteKeepsLaterCommentStripped() throws Exception {
		// 修复前:'it\'s'按标准口径配对,其后注释落进"幻影字符串"未被剔除,注释里的分号被当成了语句分隔符
		String script = "insert into t values('it\\'s'); -- note; with semicolon in comment\ninsert into t values('a;b');";
		BatchRecorder recorder = new BatchRecorder();
		SqlUtil.executeBatchSql(recorder.connection("MySQL"), script, 100, false);
		assertEquals(2, recorder.statements.size(), "实际提交:" + recorder.statements);
		assertEquals("insert into t values('it\\'s')", normalized(recorder.statements.get(0)));
		assertEquals("insert into t values('a;b')", normalized(recorder.statements.get(1)));
	}

	@Test
	public void mysqlLiteralWithDashesAfterEscapedQuoteStaysIntact() throws Exception {
		// 修复前:配对翻转后'a--b'的内容暴露在外,--b');被当成行注释,后一条语句被吞进前一条
		String script = "insert into t values('it\\'s');\ninsert into t values('a--b');\ninsert into t values('c');";
		BatchRecorder recorder = new BatchRecorder();
		SqlUtil.executeBatchSql(recorder.connection("MySQL"), script, 100, false);
		assertEquals(3, recorder.statements.size(), "实际提交:" + recorder.statements);
		assertEquals("insert into t values('a--b')", normalized(recorder.statements.get(1)));
		assertEquals("insert into t values('c')", normalized(recorder.statements.get(2)));
	}

	@Test
	public void mysqlHashCommentStripped() throws Exception {
		String script = "insert into t values(1); # hash comment\ninsert into t values(2);";
		BatchRecorder recorder = new BatchRecorder();
		SqlUtil.executeBatchSql(recorder.connection("MySQL"), script, 100, false);
		assertEquals(2, recorder.statements.size(), "实际提交:" + recorder.statements);
		assertEquals("insert into t values(1)", normalized(recorder.statements.get(0)));
		assertEquals("insert into t values(2)", normalized(recorder.statements.get(1)));
	}

	@Test
	public void standardSqlKeepsBackslashAsOrdinaryChar() throws Exception {
		// 标准SQL口径(Oracle/PostgreSQL/SQL Server等)不变:'C:\dir\'是完整字符串,同行其后的--仍是注释
		String script = "select 'C:\\dir\\' as p, 'x' as q -- comment";
		BatchRecorder recorder = new BatchRecorder();
		SqlUtil.executeBatchSql(recorder.connection("Oracle"), script, 100, false);
		assertEquals(1, recorder.statements.size(), "实际提交:" + recorder.statements);
		assertEquals("select 'C:\\dir\\' as p, 'x' as q", normalized(recorder.statements.get(0)));
	}

	@Test
	public void dialectDetectionFailureFallsBackToStandard() throws Exception {
		// 识别不出方言(无元数据的连接):不中断执行,分割符退化为分号,注释按标准SQL口径清理
		String script = "insert into t values(1); -- comment\ninsert into t values(2);";
		BatchRecorder recorder = new BatchRecorder();
		SqlUtil.executeBatchSql(recorder.connection(null), script, 100, false);
		assertEquals(2, recorder.statements.size(), "实际提交:" + recorder.statements);
		assertEquals("insert into t values(1)", normalized(recorder.statements.get(0)));
		assertEquals("insert into t values(2)", normalized(recorder.statements.get(1)));
	}

	private static String normalized(String sql) {
		return SqlUtil.clearMistyChars(sql, " ").trim();
	}

	/**
	 * 仅支持方言识别与批处理方法的Connection mock，记录addBatch的语句
	 */
	private static final class BatchRecorder {
		final List<String> statements = new ArrayList<String>();

		/**
		 * @param productName 驱动上报的产品名，null模拟取不到元数据的连接
		 */
		Connection connection(final String productName) {
			// 每个用例独立URL：连接档案按URL进程级缓存，避免命中其他用例的识别结果
			final String url = "jdbc:sqltoy-mock-" + UUID.randomUUID() + "://localhost/db";
			DatabaseMetaData metaData = (DatabaseMetaData) Proxy.newProxyInstance(
					BatchRecorder.class.getClassLoader(), new Class<?>[] { DatabaseMetaData.class },
					(proxy, method, args) -> {
						if ("getURL".equals(method.getName())) {
							return url;
						}
						if ("getDatabaseProductName".equals(method.getName())) {
							return productName;
						}
						if ("getDatabaseMajorVersion".equals(method.getName())) {
							return Integer.valueOf(8);
						}
						return defaultReturn(method.getReturnType());
					});
			Statement statement = (Statement) Proxy.newProxyInstance(BatchRecorder.class.getClassLoader(),
					new Class<?>[] { Statement.class }, (proxy, method, args) -> {
						if ("addBatch".equals(method.getName())) {
							statements.add((String) args[0]);
							return null;
						}
						if ("executeBatch".equals(method.getName())) {
							return new int[0];
						}
						return defaultReturn(method.getReturnType());
					});
			return (Connection) Proxy.newProxyInstance(BatchRecorder.class.getClassLoader(),
					new Class<?>[] { Connection.class }, (proxy, method, args) -> {
						if ("getMetaData".equals(method.getName())) {
							return productName == null ? null : metaData;
						}
						if ("createStatement".equals(method.getName())) {
							return statement;
						}
						return defaultReturn(method.getReturnType());
					});
		}

		private static Object defaultReturn(Class<?> type) {
			if (type == boolean.class) {
				return false;
			}
			if (type == int.class) {
				return 0;
			}
			if (type == long.class) {
				return 0L;
			}
			return null;
		}
	}
}
