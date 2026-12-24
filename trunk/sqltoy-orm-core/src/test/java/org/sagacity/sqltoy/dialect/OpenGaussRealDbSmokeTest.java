package org.sagacity.sqltoy.dialect;

import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.Serializable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.dialect.impl.OpenGaussDialect;
import org.sagacity.sqltoy.model.DBProfile;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils;

/**
 * openGauss真实库冒烟:验证PG系国产库(openGauss 5.0.0)的函数转换与字面量安全。
 * 覆盖:nvl→coalesce、to_date原生、lengthb(字节语义)、datediff转换形态(date_part/epoch,
 * openGauss的date-date返回interval与vanilla PG不同且无原生datediff)、字面量安全、
 * vector能力边界(5.0.0无vector类型)。
 * 连接配置从target/opengauss-probe.properties读取(不入库);探针表测完即删。
 */
public class OpenGaussRealDbSmokeTest {

	private static Connection conn;

	private static boolean available = false;

	@Entity(tableName = "sqltoy_probe_bool")
	public static class BoolProbeVO implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = java.sql.Types.INTEGER)
		private Integer id;

		@Column(name = "FLAG", type = java.sql.Types.BOOLEAN)
		private Boolean flag;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public Boolean getFlag() {
			return flag;
		}

		public void setFlag(Boolean flag) {
			this.flag = flag;
		}
	}

	@BeforeAll
	public static void init() throws Exception {
		File cfg = new File("target/opengauss-probe.properties");
		if (!cfg.exists()) {
			return;
		}
		Properties p = new Properties();
		try (InputStream in = new FileInputStream(cfg)) {
			p.load(in);
		}
		Class.forName("org.opengauss.Driver");
		conn = DriverManager.getConnection(p.getProperty("url"), p.getProperty("username"), p.getProperty("password"));
		try (Statement st = conn.createStatement()) {
			st.execute("drop table if exists sqltoy_probe_t1");
			st.execute("create table sqltoy_probe_t1 (id int primary key, name varchar(100), score numeric(10,2))");
			st.execute("insert into sqltoy_probe_t1 values (1,'admin',88.5)");
			st.execute("insert into sqltoy_probe_t1 values (2,'user',72.0)");
		}
		FunctionUtils.setFunctionConverts(java.util.Arrays.asList("default"));
		available = true;
	}

	@AfterAll
	public static void destroy() throws Exception {
		if (conn != null) {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table if exists sqltoy_probe_t1");
			} catch (Exception e) {
				// ignore
			}
			conn.close();
		}
	}

	private String convert(String sql, String dialect) {
		return FunctionUtils.getDialectSql(sql, dialect);
	}

	private Object querySingle(String sql) throws Exception {
		try (PreparedStatement pst = conn.prepareStatement(sql); ResultSet rs = pst.executeQuery()) {
			rs.next();
			return rs.getObject(1);
		}
	}

	@Test
	public void ogAvailable() {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "opengauss探针环境不可用,跳过");
	}

	/** 函数矩阵:nvl/to_date/lengthb/concat/substr等在真实openGauss上执行(走opengauss首选方言) */
	@Test
	public void functionExecutionMatrix() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "opengauss探针环境不可用,跳过");
		// nvl→coalesce
		assertEquals("admin", querySingle(convert("select nvl(name,'none') from sqltoy_probe_t1 where id=1",
				"opengauss")).toString());
		// to_date两参原生
		Object td = querySingle(convert("select to_date('2024-01-01','yyyy-MM-dd') from sqltoy_probe_t1 where id=1",
				"opengauss"));
		assertNotNull(td, "to_date原生执行");
		// lengthb字节语义(utf8中文3字节)
		assertEquals(3, ((Number) querySingle(convert("select lengthb('中') from sqltoy_probe_t1 where id=1",
				"opengauss"))).intValue(), "lengthb应为字节语义");
		assertEquals(3, ((Number) querySingle(convert("select octet_length('中') from sqltoy_probe_t1 where id=1",
				"opengauss"))).intValue(), "octet_length应为字节语义");
		// concat/substr
		assertEquals("ab", querySingle(convert("select concat('a','b') from sqltoy_probe_t1 where id=1",
				"opengauss")).toString());
		assertEquals("adm", querySingle(convert("select substr(name,1,3) from sqltoy_probe_t1 where id=1",
				"opengauss")).toString());
	}

	/**
	 * update 2026-12-23 openGauss系Boolean字段弹性更新:裸?按smallint(setBoolean)/varchar(setString)
	 * 定型报COALESCE types smallint and boolean cannot be matched,update须cast(? as boolean)定型
	 */
	@Test
	public void booleanUpdateUsesBooleanCastRealDb() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "opengauss探针环境不可用,跳过");
		try (Statement st = conn.createStatement()) {
			st.execute("drop table if exists sqltoy_probe_bool");
			st.execute("create table sqltoy_probe_bool (id int primary key, flag boolean)");
			st.execute("insert into sqltoy_probe_bool values(1,true)");
		}
		try {
			SqlToyContext ctx = new SqlToyContext();
			DBProfile profile = DataSourceUtils.getDBProfile(conn);
			OpenGaussDialect dialect = new OpenGaussDialect();
			// null字段弹性修改保留原值
			BoolProbeVO keep = new BoolProbeVO();
			keep.setId(1);
			assertEquals(Long.valueOf(1), dialect.update(ctx, keep, null, false, null, null, conn, profile, null));
			assertEquals(Boolean.TRUE, querySingle("select flag from sqltoy_probe_bool where id=1"));
			// 非null更新生效
			BoolProbeVO flip = new BoolProbeVO();
			flip.setId(1);
			flip.setFlag(false);
			assertEquals(Long.valueOf(1), dialect.update(ctx, flip, null, false, null, null, conn, profile, null));
			assertEquals(Boolean.FALSE, querySingle("select flag from sqltoy_probe_bool where id=1"));
		} finally {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table if exists sqltoy_probe_bool");
			} catch (Exception e) {
				// ignore
			}
		}
	}

	/**
	 * update 2026-12-23 openGauss系Boolean字段INSERT无需cast(? as boolean):INSERT values(?)与直赋
	 * set flag=?属赋值,openGauss做smallint→boolean赋值隐式转换,裸?+setBoolean(发smallint)即可;
	 * 只有coalesce/nvl(?,flag)要求两端类型归一才拒smallint↔boolean(故仅UPDATE弹性需cast)。
	 * 注意:不能用openGauss驱动连vanilla PostgreSQL做旁证——PG无smallint→boolean转换,会误判INSERT也需cast。
	 */
	@Test
	public void booleanInsertNeedsNoCastRealDb() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "opengauss探针环境不可用,跳过");
		try (Statement st = conn.createStatement()) {
			st.execute("drop table if exists sqltoy_probe_bool");
			st.execute("create table sqltoy_probe_bool (id int primary key, flag boolean)");
		}
		try {
			SqlToyContext ctx = new SqlToyContext();
			DBProfile profile = DataSourceUtils.getDBProfile(conn);
			OpenGaussDialect dialect = new OpenGaussDialect();
			// INSERT 裸? + setBoolean(smallint):true/false/null 均成功(赋值转换,无需cast)
			int id = 1;
			for (Boolean v : new Boolean[] { true, false, null }) {
				BoolProbeVO vo = new BoolProbeVO();
				vo.setId(id);
				vo.setFlag(v);
				dialect.save(ctx, vo, conn, profile, null);
				assertEquals(v, querySingle("select flag from sqltoy_probe_bool where id=" + id));
				id++;
			}
			// 驱动setBoolean发smallint的裸INSERT旁证(赋值转换成立)
			try (PreparedStatement ps = conn.prepareStatement("insert into sqltoy_probe_bool values(9,?)")) {
				ps.setBoolean(1, true);
				ps.executeUpdate();
			}
			assertEquals(Boolean.TRUE, querySingle("select flag from sqltoy_probe_bool where id=9"));
			// saveOrUpdate(merge) boolean:insert分支与matched分支均正常(using-select已cast(? as boolean))
			BoolProbeVO ins = new BoolProbeVO();
			ins.setId(20);
			ins.setFlag(true);
			dialect.saveOrUpdate(ctx, ins, null, conn, profile, null, null);
			assertEquals(Boolean.TRUE, querySingle("select flag from sqltoy_probe_bool where id=20"));
			BoolProbeVO upd = new BoolProbeVO();
			upd.setId(20);
			upd.setFlag(false);
			dialect.saveOrUpdate(ctx, upd, null, conn, profile, null, null);
			assertEquals(Boolean.FALSE, querySingle("select flag from sqltoy_probe_bool where id=20"));
		} finally {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table if exists sqltoy_probe_bool");
			} catch (Exception e) {
				// ignore
			}
		}
	}

	/**
	 * update 2026-12-23 openGauss系Boolean字段批量弹性修改(updateAll)同样须cast(? as boolean):
	 * null字段保留原值、非null字段更新生效(coalesce类型归一拒smallint,与单条update同因)
	 */
	@Test
	public void booleanUpdateAllUsesBooleanCastRealDb() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "opengauss探针环境不可用,跳过");
		try (Statement st = conn.createStatement()) {
			st.execute("drop table if exists sqltoy_probe_bool");
			st.execute("create table sqltoy_probe_bool (id int primary key, flag boolean)");
			st.execute("insert into sqltoy_probe_bool values(1,true)");
			st.execute("insert into sqltoy_probe_bool values(2,true)");
		}
		try {
			SqlToyContext ctx = new SqlToyContext();
			DBProfile profile = DataSourceUtils.getDBProfile(conn);
			OpenGaussDialect dialect = new OpenGaussDialect();
			List<BoolProbeVO> list = new ArrayList<BoolProbeVO>();
			BoolProbeVO keep = new BoolProbeVO();
			keep.setId(1);
			BoolProbeVO flip = new BoolProbeVO();
			flip.setId(2);
			flip.setFlag(false);
			list.add(keep);
			list.add(flip);
			assertEquals(Long.valueOf(2),
					dialect.updateAll(ctx, list, 200, null, null, null, conn, profile, null, null));
			assertEquals(Boolean.TRUE, querySingle("select flag from sqltoy_probe_bool where id=1"));
			assertEquals(Boolean.FALSE, querySingle("select flag from sqltoy_probe_bool where id=2"));
		} finally {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table if exists sqltoy_probe_bool");
			} catch (Exception e) {
				// ignore
			}
		}
	}

	/**
	 * datediff转换形态在真实openGauss上执行:openGauss的date-date返回interval(vanilla PG为整数天)
	 * 且无原生datediff,转换走date_part('day',interval)取整天天差与epoch换算形态(实测5.0.0)。
	 * DateDiff未默认注册,用例内显式启用
	 */
	@Test
	public void dateDiffConvertedForm() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "opengauss探针环境不可用,跳过");
		FunctionUtils.setFunctionConverts(java.util.Arrays
				.asList("org.sagacity.sqltoy.plugins.function.impl.DateDiff"));
		try {
			// 两参:d1-d2整数天
			String two = convert("select datediff('2026-01-20','2026-01-15') from sqltoy_probe_t1 where id=1",
					"opengauss");
			assertTrue(two.contains("date_part('day'"), "openGauss两参应转date_part天差: " + two);
			assertEquals(5, ((Number) querySingle(two)).intValue(), "两参自然天差应为5");
			// 三参day:d2-d1
			String threeDay = convert("select datediff(day,'2026-01-15','2026-01-20') from sqltoy_probe_t1 where id=1",
					"opengauss");
			assertEquals(5, ((Number) querySingle(threeDay)).intValue(), "三参day差应为5");
			String threeDayTime = convert(
					"select datediff(day,'2026-01-15 10:30:00','2026-01-20 09:00:00') from sqltoy_probe_t1 where id=1",
					"opengauss");
			assertEquals(5, ((Number) querySingle(threeDayTime)).intValue(), "带时分的时间戳自然天差应为5");
			String twoDayTime = convert(
					"select datediff('2026-01-20 09:00:00','2026-01-15 10:30:00') from sqltoy_probe_t1 where id=1",
					"opengauss");
			assertEquals(5, ((Number) querySingle(twoDayTime)).intValue(), "两参带时分的时间戳自然天差应为5");
			// 三参hour:完整小时截断(5天2.5小时=122,口径统一后不再保留小数)
			String threeHour = convert(
					"select datediff(hour,'2026-01-15 08:00:00','2026-01-20 10:30:00') from sqltoy_probe_t1 where id=1",
					"opengauss");
			assertEquals(122, ((Number) querySingle(threeHour)).intValue(), "三参hour差应为122");
			// 三参month:date_part年月重组(2025-01→2026-03=14,年月分量差跨库同值)
			String threeMonth = convert(
					"select datediff(month,'2025-01-15','2026-03-20') from sqltoy_probe_t1 where id=1",
					"opengauss");
			assertEquals(14, ((Number) querySingle(threeMonth)).intValue(), "三参month差应为14");
			// 字面量安全在openGauss上
			assertEquals("select name from sqltoy_probe_t1 where name='nvl(a,b)'",
					convert("select name from sqltoy_probe_t1 where name='nvl(a,b)'", "opengauss"), "字面量安全");
		} finally {
			FunctionUtils.setFunctionConverts(java.util.Arrays.asList("default"));
		}
	}

	/** vector能力边界:openGauss 5.0.0无vector类型(文档化) */
	@Test
	public void vectorNotSupportedIn50() throws Exception {
		org.junit.jupiter.api.Assumptions.assumeTrue(available, "opengauss探针环境不可用,跳过");
		org.junit.jupiter.api.Assumptions.assumeTrue(conn.getMetaData().getDatabaseProductVersion().startsWith("5.0"),
				"此用例验证 openGauss 5.0 的 vector 能力边界");
		boolean created = false;
		try (Statement st = conn.createStatement()) {
			st.execute("create table sqltoy_probe_vec (id int, embedding vector(3))");
			created = true;
		} catch (Exception e) {
			// openGauss 5.0.0无vector类型
		}
		assertTrue(!created, "openGauss 5.0.0不应支持vector类型(文档化边界)");
		if (created) {
			try (Statement st = conn.createStatement()) {
				st.execute("drop table sqltoy_probe_vec");
			} catch (Exception e) {
				// ignore
			}
		}
	}
}
