package org.sagacity.sqltoy.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.config.model.SqlToyConfig;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

/**
 * IoTDB 2.0 表模型 JDBC 兼容口径单测:
 * 1. SQL 签名注释会使 IoTDBTablePreparedStatement 把查询误判为非查询,故 IoTDB 不生成签名;
 * 2. IoTDB executeBatch 返回 TSStatusCode 而非影响行数,saveAll 行数按批内语句数计。
 */
public class IoTDBCompatTest {

	@Test
	public void sqlSignatureIsSkippedForIoTDB() {
		org.junit.jupiter.api.Assumptions.assumeTrue(SqlToyConstants.openSqlSign(),
				"SQL签名关闭时跳过对照断言");
		String sql = "select 1";
		SqlToyConfig config = new SqlToyConfig("iotdb_sig_probe", sql);
		assertEquals(sql, SqlUtilsExt.signSql(sql, DBType.IOTDB, config), "IoTDB 不追加签名注释");
		assertTrue(SqlUtilsExt.signSql(sql, DBType.MYSQL, config).contains("/* id=iotdb_sig_probe"),
				"对照:其他数据库仍生成签名");
	}

	@Test
	public void batchStatusCodeCountsAsRowsForIoTDB() {
		DBProfile iotdb = new DBProfile("jdbc:iotdb://127.0.0.1:6667/db?sql_dialect=table", "iotdb", DBType.IOTDB,
				"IoTDB", 2, null, null, false);
		// IoTDB executeBatch 每条语句返回 TSStatusCode.SUCCESS_STATUS(200)
		assertEquals(3L, SqlUtil.sumBatchUpdateCounts(new int[] { 200, 200, 200 }, iotdb),
				"IoTDB 批量成功状态码应按每批1行计");
		assertEquals(3L, SqlUtil.sumBatchUpdateCounts(new int[] { 1, 2 }, null), "其他数据库口径不变");
	}
}
