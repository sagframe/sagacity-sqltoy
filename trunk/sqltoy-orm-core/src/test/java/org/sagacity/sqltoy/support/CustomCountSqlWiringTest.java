package org.sagacity.sqltoy.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.config.model.SqlType;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.QueryExecutor;
import org.sagacity.sqltoy.model.QueryResult;

/**
 * 回归：findPageByQuery 在挂载自定义 countSql 前按方言清理注释，避免 `--`/块注释进入
 * prepareCountSql 的 processSql（该阶段不做注释剔除）。
 */
public class CustomCountSqlWiringTest {

	private static final class CapturingContext extends SqlToyContext {
		private SqlToyConfig captured;

		@Override
		public SqlToyConfig getSqlToyConfig(QueryExecutor queryExecutor, SqlType sqlType, String dialect) {
			captured = new SqlToyConfig(dialect);
			captured.setSql("select * from t_order t where 1=1");
			captured.setParamsName(new String[0]);
			return captured;
		}
	}

	private static final class TestDao extends SqlToyDaoSupport {
		@Override
		protected String getDialect(DataSource dataSource) {
			return "mysql";
		}

		QueryResult page(Page page, QueryExecutor queryExecutor) {
			return findPageByQuery(page, queryExecutor);
		}
	}

	@Test
	public void customCountSqlIsCleanedBeforeUse() {
		CapturingContext context = new CapturingContext();
		TestDao dao = new TestDao();
		dao.setSqlToyContext(context);
		QueryExecutor queryExecutor = new QueryExecutor("select * from t_order t where 1=1")
				.countSql("select count(1) from t_order t where 1=1 -- tail comment");
		try {
			// 只验证countSql挂载前的清理;后续真正执行需要数据源,预期异常被忽略
			dao.page(new Page(10, 1), queryExecutor);
		} catch (Throwable ignore) {
			// ignore
		}
		assertNotNull(context.captured, "getSqlToyConfig 应被调用");
		String countSql = context.captured.getCountSql("mysql");
		assertNotNull(countSql);
		assertEquals("select count(1) from t_order t where 1=1", countSql.trim());
	}
}
