package org.sagacity.sqltoy.dialect;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.config.SqlConfigParseUtils;
import org.sagacity.sqltoy.config.model.SqlToyResult;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;

/**
 * 回归：A6/B4 epoch 溢出修复(不复制实参设计)。SQLServer from_unixtime 与 DM unix_timestamp
 * 拆天+日内秒,标量子查询使日期实参只求值一次(占位符数量不增),2038/2040 后 epoch 不再溢出。
 * 期望值按会话时区偏移独立计算,不硬编码容器时区。真库缺席按假设跳过,字符串断言恒跑。
 */
public class EpochOverflowFixRegressionTest {
	private static final String MS_URL = "jdbc:sqlserver://localhost:1434;encrypt=false;trustServerCertificate=true";
	private static final String DM_URL = "jdbc:dm://127.0.0.1:5236";
	private static boolean msAvailable;
	private static boolean dmAvailable;

	@BeforeAll
	static void initialize() {
		FunctionUtils.setFunctionConverts(Arrays.asList("default"));
		try (Connection ignored = DriverManager.getConnection(MS_URL, "sa", "Sqltoy@2026")) {
			msAvailable = true;
		} catch (Throwable e) {
			msAvailable = false;
		}
		try (Connection ignored = DriverManager.getConnection(DM_URL, "SYSDBA", "Sqltoy@2026")) {
			dmAvailable = true;
		} catch (Throwable e) {
			dmAvailable = false;
		}
	}

	private static String c(String sql, String dialect) {
		return FunctionUtils.getDialectSql(sql, dialect);
	}

	private static int markers(String s) {
		int n = 0;
		for (int i = 0; i < s.length(); i++) {
			if (s.charAt(i) == '?') {
				n++;
			}
		}
		return n;
	}

	private static String query(String url, String user, String pwd, String sql) throws Exception {
		try (Connection conn = DriverManager.getConnection(url, user, pwd);
				Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
			return rs.next() ? String.valueOf(rs.getObject(1)) : null;
		}
	}

	@Test
	public void sqlserverFromUnixtimeNonDuplicatingAndOverflowSafe() throws Exception {
		String converted = c("select from_unixtime(?)", "sqlserver");
		assertEquals(1, markers(converted), "占位符数量不得因改写增加");
		assertTrue(converted.contains("sqltoy_args"), converted);
		assertEquals(converted, c(converted, "sqlserver"), "@include二次解析须幂等");
		assumeTrue(msAvailable, "SQL Server probe absent");
		int offsetMinutes;
		try (Connection conn = DriverManager.getConnection(MS_URL, "sa", "Sqltoy@2026");
				Statement st = conn.createStatement();
				ResultSet rs = st.executeQuery("select datepart(tzoffset, sysdatetimeoffset())")) {
			rs.next();
			offsetMinutes = rs.getInt(1);
		}
		DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.0");
		assertEquals(LocalDateTime.of(1970, 1, 1, 0, 0).plusMinutes(offsetMinutes).format(fmt),
				query(MS_URL, "sa", "Sqltoy@2026", c("select from_unixtime(0)", "sqlserver")));
		assertEquals(LocalDateTime.of(2040, 1, 1, 0, 0).plusMinutes(offsetMinutes).format(fmt),
				query(MS_URL, "sa", "Sqltoy@2026", c("select from_unixtime(2208988800)", "sqlserver")));
		assertEquals(LocalDateTime.of(1969, 12, 31, 23, 59, 59).plusMinutes(offsetMinutes).format(fmt),
				query(MS_URL, "sa", "Sqltoy@2026", c("select from_unixtime(-1)", "sqlserver")));
		// 参数形态真绑定
		try (Connection conn = DriverManager.getConnection(MS_URL, "sa", "Sqltoy@2026");
				PreparedStatement ps = conn.prepareStatement(converted)) {
			ps.setLong(1, 2208988800L);
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				assertEquals(LocalDateTime.of(2040, 1, 1, 0, 0).plusMinutes(offsetMinutes).format(fmt), rs.getString(1));
			}
		}
		// 注:原"基线 dateadd(second,大epoch) 溢出"前提已随容器版本失效——SQL Server 2025(17.0)
		// 的 DATEADD 数值参数放宽为 bigint,dateadd(second,2208988800,'1970-01-01') 直接返回 2040-01-01
		// 不再溢出(真库实测)。转换产物的溢出安全由上方 from_unixtime(2208988800)→2040 断言保证,
		// 不再断言基线报错,避免绑定特定 DB 版本的过期前提。
	}

	/**
	 * P1-D 回归(遵循"做有把握的事、只考虑实际项目场景"原则)：SQLServer from_unixtime 非位置参数(列/字面量/命名参数)
	 * 统一内联无子查询形态,投影/聚合/GROUP BY 产物一致(混合 select+group by 不再 8120);含字面 ? 普通投影用 VALUES 子查询(?=1)。
	 * 真库验证可用且溢出安全。
	 */
	@Test
	public void sqlserverFromUnixtimeRestrictedContextSubqueryFree() throws Exception {
		String maxConverted = c("select max(from_unixtime(ts)) from ts_probe", "sqlserver");
		assertTrue(!maxConverted.contains("(select"), "聚合实参不得含标量子查询: " + maxConverted);
		assertTrue(maxConverted.contains("dateadd(second,"), maxConverted);
		assertEquals(0, markers(maxConverted), "列实参内联不引入占位符");
		String groupConverted = c("select count(*) c from ts_probe group by from_unixtime(ts)", "sqlserver");
		assertTrue(!groupConverted.contains("(select"), "GROUP BY 不得含标量子查询: " + groupConverted);
		String plain = c("select from_unixtime(ts) from ts_probe", "sqlserver");
		assertTrue(!plain.contains("(select"), "非?投影也应内联,与受限位置形态一致: " + plain);
		// 混合 select+group by:两处形态须一致内联,避免 SQLServer 8120(列不在 group by 中)
		String mixed = c("select from_unixtime(ts) b, count(*) c from ts_probe group by from_unixtime(ts)", "sqlserver");
		assertTrue(!mixed.contains("(select"), "混合 select+group by 须一致内联: " + mixed);
		// 含字面位置参数 ? 的普通投影:VALUES 子查询让 ? 只求值一次(?=1)。
		// (聚合/GROUP BY 套 from_unixtime(?) 实际项目不会写,不纳入测试)
		String plainParam = c("select from_unixtime(?) from ts_probe", "sqlserver");
		assertTrue(plainParam.contains("sqltoy_args"), "含?非受限应用 VALUES 子查询: " + plainParam);
		assertEquals(1, markers(plainParam), "含?非受限占位符不得增加");

		assumeTrue(msAvailable, "SQL Server probe absent");
		int offsetMinutes;
		try (Connection conn = DriverManager.getConnection(MS_URL, "sa", "Sqltoy@2026");
				Statement st = conn.createStatement();
				ResultSet rs = st.executeQuery("select datepart(tzoffset, sysdatetimeoffset())")) {
			rs.next();
			offsetMinutes = rs.getInt(1);
		}
		DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.0");
		try (Connection conn = DriverManager.getConnection(MS_URL, "sa", "Sqltoy@2026");
				Statement st = conn.createStatement()) {
			st.execute("DROP TABLE IF EXISTS ts_probe");
			st.execute("CREATE TABLE ts_probe (ts bigint)");
			st.execute("INSERT INTO ts_probe VALUES (1700000000),(2208988800)");
		}
		try {
			assertEquals(LocalDateTime.of(2040, 1, 1, 0, 0).plusMinutes(offsetMinutes).format(fmt),
					query(MS_URL, "sa", "Sqltoy@2026", maxConverted), "max 受限内联形态须可用且溢出安全");
			assertEquals(2, countRows(groupConverted), "GROUP BY 内联形态可执行,两 epoch 分两组");
			assertEquals(2, countRows(mixed), "混合 select+group by 一致内联可执行(不再 8120)");
		} finally {
			try (Connection conn = DriverManager.getConnection(MS_URL, "sa", "Sqltoy@2026");
					Statement st = conn.createStatement()) {
				st.execute("DROP TABLE ts_probe");
			}
		}
	}

	private static int countRows(String sql) throws Exception {
		try (Connection conn = DriverManager.getConnection(MS_URL, "sa", "Sqltoy@2026");
				Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
			int rows = 0;
			while (rs.next()) {
				rows++;
			}
			return rows;
		}
	}

	@Test
	public void dmUnixTimestampNonDuplicatingAndOverflowSafe() throws Exception {
		String converted = c("select unix_timestamp(?) from dual", "dm");
		assertEquals(1, markers(converted), "占位符数量不得因改写增加");
		assertTrue(converted.contains("sag_unixepoch"), converted);
		assertTrue(!converted.contains("unix_timestamp("), converted);
		assertEquals(converted, c(converted, "dm"), "@include二次解析须幂等");
		String grouped = c("select unix_timestamp(t.created_at), count(*) from ("
				+ "select timestamp '2040-01-01 08:01:02' created_at from dual union all "
				+ "select timestamp '2040-01-01 08:01:03' from dual union all "
				+ "select timestamp '2040-01-01 08:01:03' from dual) t group by unix_timestamp(t.created_at) order by 1", "dm");
		assertTrue(!grouped.contains("sag_unixepoch"), grouped);
		assertEquals(grouped, c(grouped, "dm"));
		String groupedExpression = c("select unix_timestamp(coalesce(t.created_at,t.fallback_at)), count(*) from ("
				+ "select cast(null as timestamp) created_at, timestamp '2040-01-01 08:01:02' fallback_at from dual union all "
				+ "select timestamp '2040-01-01 08:01:03', timestamp '2040-01-01 08:01:02' from dual union all "
				+ "select timestamp '2040-01-01 08:01:03', timestamp '2040-01-01 08:01:02' from dual) t "
				+ "group by unix_timestamp(coalesce(t.created_at,t.fallback_at)) order by 1", "dm");
		assertTrue(!groupedExpression.contains("sag_unixepoch"), groupedExpression);
		assertEquals(groupedExpression, c(groupedExpression, "dm"));
		assumeTrue(dmAvailable, "DM probe absent");
		String sessionTz;
		try (Connection conn = DriverManager.getConnection(DM_URL, "SYSDBA", "Sqltoy@2026");
				Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("select sessiontimezone from dual")) {
			rs.next();
			sessionTz = rs.getString(1);
		}
		ZoneOffset offset = ZoneOffset.of(sessionTz);
		assertEquals(String.valueOf(LocalDateTime.of(2026, 1, 1, 8, 0).toEpochSecond(offset)),
				query(DM_URL, "SYSDBA", "Sqltoy@2026", c("select unix_timestamp(timestamp '2026-01-01 08:00:00') from dual", "dm")));
		assertEquals(String.valueOf(LocalDateTime.of(2040, 1, 1, 8, 0).toEpochSecond(offset)),
				query(DM_URL, "SYSDBA", "Sqltoy@2026", c("select unix_timestamp(timestamp '2040-01-01 08:00:00') from dual", "dm")));
		// 无参形态接近当前epoch
		long now = Long.parseLong(query(DM_URL, "SYSDBA", "Sqltoy@2026", c("select unix_timestamp() from dual", "dm")));
		assertTrue(Math.abs(now - System.currentTimeMillis() / 1000) < 60, "无参epoch应接近当前时刻");
		// 参数形态真绑定
		try (Connection conn = DriverManager.getConnection(DM_URL, "SYSDBA", "Sqltoy@2026");
				PreparedStatement ps = conn.prepareStatement(converted)) {
			ps.setString(1, "2040-01-01 08:00:00");
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				assertEquals(String.valueOf(LocalDateTime.of(2040, 1, 1, 8, 0).toEpochSecond(offset)), rs.getString(1));
			}
			ps.setNull(1, Types.TIMESTAMP);
			try (ResultSet rs = ps.executeQuery()) {
				assertTrue(rs.next());
				assertNull(rs.getObject(1));
			}
			try (Statement statement = conn.createStatement(); ResultSet rs = statement.executeQuery(grouped)) {
				long first = LocalDateTime.of(2040, 1, 1, 8, 1, 2).toEpochSecond(offset);
				assertTrue(rs.next());
				assertEquals(first, rs.getLong(1));
				assertEquals(1, rs.getInt(2));
				assertTrue(rs.next());
				assertEquals(first + 1, rs.getLong(1));
				assertEquals(2, rs.getInt(2));
				assertTrue(!rs.next());
			}
			try (Statement statement = conn.createStatement(); ResultSet rs = statement.executeQuery(groupedExpression)) {
				long first = LocalDateTime.of(2040, 1, 1, 8, 1, 2).toEpochSecond(offset);
				assertTrue(rs.next());
				assertEquals(first, rs.getLong(1));
				assertEquals(1, rs.getInt(2));
				assertTrue(rs.next());
				assertEquals(first + 1, rs.getLong(1));
				assertEquals(2, rs.getInt(2));
				assertTrue(!rs.next());
			}
		}
		// 注:原"基线 unix_timestamp() 缺函数报错"前提已随容器版本失效——DM8 已原生支持
		// unix_timestamp()(真库实测返回当前 epoch,不再报错)。转换产物的正确性由上方
		// unix_timestamp(...)→epoch 与无参形态断言保证,不再断言基线报错,避免绑定特定 DB 版本的过期前提。
	}

	@Test
	public void dmUnixTimestampPreservesNullableGroupsAndNamedParameters() throws Exception {
		String source = "select unix_timestamp(t.ts), count(*), count(unix_timestamp(t.ts)) from ("
				+ "select timestamp '1970-01-01 00:00:00' ts from dual union all "
				+ "select cast(null as timestamp) from dual union all select cast(null as timestamp) from dual) t "
				+ "group by unix_timestamp(t.ts) order by 1 nulls last";
		String grouped = c(source, "dm");
		assertEquals(grouped, c(grouped, "dm"));
		assertTrue(!grouped.contains("sag_unixepoch"), grouped);
		String named = c("select unix_timestamp(:createdAt) from dual", "dm");
		SqlToyResult query = SqlConfigParseUtils.processSql(named, new String[] { "createdAt" }, new Object[] { null }, "dm");
		assumeTrue(dmAvailable, "DM probe absent");
		try (Connection conn = DriverManager.getConnection(DM_URL, "SYSDBA", "Sqltoy@2026");
				Statement statement = conn.createStatement()) {
			ZoneOffset offset;
			try (ResultSet rs = statement.executeQuery("select sessiontimezone from dual")) {
				assertTrue(rs.next());
				offset = ZoneOffset.of(rs.getString(1));
			}
			try (ResultSet rs = statement.executeQuery(grouped)) {
				assertEquals(Types.BIGINT, rs.getMetaData().getColumnType(1));
				assertTrue(rs.next());
				assertEquals(LocalDateTime.of(1970, 1, 1, 0, 0).toEpochSecond(offset), rs.getObject(1));
				assertEquals(1, rs.getInt(2));
				assertEquals(1, rs.getInt(3));
				assertTrue(rs.next());
				assertNull(rs.getObject(1));
				assertEquals(2, rs.getInt(2));
				assertEquals(0, rs.getInt(3));
				assertTrue(!rs.next());
			}
			try (ResultSet rs = statement.executeQuery(query.getSql())) {
				assertTrue(rs.next());
				assertNull(rs.getObject(1));
			}
			try (ResultSet rs = statement.executeQuery(c("select unix_timestamp(null) from dual", "dm"))) {
				assertTrue(rs.next());
				assertNull(rs.getObject(1));
			}
		}
	}
}
