package org.sagacity.sqltoy.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.Serializable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.model.EntityUpdate;
import org.sagacity.sqltoy.model.JdbcTypes;
import org.sagacity.sqltoy.plugins.TypeHandler;

/**
 * updateByQuery 直接 set 字段应带目标字段的 JDBC 类型(历史实现会构造后传入,后因 IN 数组
 * 展开导致数组长度不一致被整体注释); where 参数和 field=field+? 表达式保留 OTHER 自动推断。
 */
public class SqlToyDaoSupportUpdateByQueryParamTypesTest {

	private static final String URL = "jdbc:h2:mem:updatebyqueryparamtypes;DB_CLOSE_DELAY=-1";
	private static final List<String> BINDINGS = new ArrayList<>();
	private static LightDao lightDao;

	@Entity(tableName = "sqltoy_update_param_probe")
	public static class Probe implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID", type = JdbcTypes.INTEGER)
		private Integer id;

		@Column(name = "STATUS", type = JdbcTypes.INTEGER)
		private Integer status;

		@Column(name = "LOCKED", type = JdbcTypes.BOOLEAN)
		private Boolean locked;

		@Column(name = "NAME", type = JdbcTypes.VARCHAR)
		private String name;

		@Column(name = "CREATED_AT", type = JdbcTypes.TIMESTAMP)
		private Timestamp createdAt;

		@Column(name = "REMARK", type = JdbcTypes.CLOB)
		private String remark;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public Integer getStatus() {
			return status;
		}

		public void setStatus(Integer status) {
			this.status = status;
		}

		public Boolean getLocked() {
			return locked;
		}

		public void setLocked(Boolean locked) {
			this.locked = locked;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public Timestamp getCreatedAt() {
			return createdAt;
		}

		public void setCreatedAt(Timestamp createdAt) {
			this.createdAt = createdAt;
		}

		public String getRemark() {
			return remark;
		}

		public void setRemark(String remark) {
			this.remark = remark;
		}
	}

	public static class RecordingTypeHandler extends TypeHandler {
		@Override
		public boolean setValue(Integer dbType, PreparedStatement pst, int paramIndex, int jdbcType, Object value) {
			BINDINGS.add("value:" + jdbcType);
			return false;
		}

		@Override
		public boolean setNull(Integer dbType, PreparedStatement pst, int paramIndex, int jdbcType) {
			BINDINGS.add("null:" + jdbcType);
			return false;
		}
	}

	@BeforeAll
	public static void init() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists sqltoy_update_param_probe");
			st.execute(
					"create table sqltoy_update_param_probe (id int primary key, status int, locked boolean, name varchar(50), created_at timestamp, remark clob)");
			st.execute(
					"insert into sqltoy_update_param_probe (id,status,locked,name,created_at) values (1,1,false,'a',timestamp '2026-01-01 00:00:00')");
			st.execute(
					"insert into sqltoy_update_param_probe (id,status,locked,name,created_at) values (2,2,false,'b',timestamp '2026-01-02 00:00:00')");
		}
		JdbcDataSource dataSource = new JdbcDataSource();
		dataSource.setURL(URL);
		dataSource.setUser("sa");
		dataSource.setPassword("");
		SqlToyContext context = new SqlToyContext();
		context.setDefaultDataSource(dataSource);
		context.setTypeHandler(new RecordingTypeHandler());
		context.initialize();
		lightDao = new DefaultLightDaoImpl(context);
	}

	@BeforeEach
	public void resetData() throws Exception {
		BINDINGS.clear();
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("update sqltoy_update_param_probe set status=1,locked=false,name='a',created_at=timestamp '2026-01-01 00:00:00' where id=1");
			st.execute("update sqltoy_update_param_probe set status=2,locked=false,name='b',created_at=timestamp '2026-01-02 00:00:00' where id=2");
		}
	}

	@Test
	public void directSetUsesFieldJdbcTypesForNullAndTypedTextValues() throws Exception {
		Long rows = lightDao.updateByQuery(Probe.class, EntityUpdate.create().set("status", null)
				.set("createdAt", null).where("id=?").values(1));
		assertEquals(1L, rows);
		// update 字段为 null 时 Sqltoy 已把 set 值内联为 NULL(占位符只剩 where 的 1 个),
		// 长度不一致由 DialectFactory 回退为自动推断,不能错误地按下标硬配 paramsTypes。
		assertEquals(Arrays.asList("value:" + JdbcTypes.OTHER), BINDINGS);
		try (Connection conn = DriverManager.getConnection(URL, "sa", "");
				PreparedStatement pst = conn.prepareStatement(
						"select status, created_at from sqltoy_update_param_probe where id=1");
				ResultSet rs = pst.executeQuery()) {
			rs.next();
			assertNull(rs.getObject(1));
			assertNull(rs.getObject(2));
		}

		BINDINGS.clear();
		rows = lightDao.updateByQuery(Probe.class, EntityUpdate.create().set("status", "3")
				.set("createdAt", "2026-02-01 12:34:56").where("id=?").values(2));
		assertEquals(1L, rows);
		assertEquals(Arrays.asList("value:" + JdbcTypes.INTEGER, "value:" + JdbcTypes.TIMESTAMP,
				"value:" + JdbcTypes.OTHER), BINDINGS);
		try (Connection conn = DriverManager.getConnection(URL, "sa", "");
				PreparedStatement pst = conn.prepareStatement(
						"select status, created_at from sqltoy_update_param_probe where id=2");
				ResultSet rs = pst.executeQuery()) {
			rs.next();
			assertEquals(3, rs.getInt(1));
			assertEquals(Timestamp.valueOf("2026-02-01 12:34:56"), rs.getTimestamp(2));
		}
	}

	@Test
	public void expressionRhsAndWhereParametersStayOther() throws Exception {
		Long rows = lightDao.updateByQuery(Probe.class,
				EntityUpdate.create().set("status=status+?", 1).where("id=?").values(2));
		assertEquals(1L, rows);
		assertEquals(Arrays.asList("value:" + JdbcTypes.OTHER, "value:" + JdbcTypes.OTHER), BINDINGS);
		try (Connection conn = DriverManager.getConnection(URL, "sa", "");
				PreparedStatement pst = conn.prepareStatement(
						"select status from sqltoy_update_param_probe where id=2");
				ResultSet rs = pst.executeQuery()) {
			rs.next();
			assertEquals(3, rs.getInt(1));
		}
	}

	@Test
	public void directSetClobUsesClobJdbcType() throws Exception {
		StringBuilder text = new StringBuilder();
		for (int i = 0; i < 800; i++) {
			text.append("oracle11g-clob-");
		}
		String value = text.toString();
		Long rows = lightDao.updateByQuery(Probe.class,
				EntityUpdate.create().set("remark", value).where("id=?").values(1));
		assertEquals(1L, rows);
		// Oracle 11g 的 CLOB 不能按 OTHER 走 setString(会报 ORA-01461),须保留字段的 CLOB 类型。
		assertEquals(Arrays.asList("value:" + JdbcTypes.CLOB, "value:" + JdbcTypes.OTHER), BINDINGS);
		try (Connection conn = DriverManager.getConnection(URL, "sa", "");
				PreparedStatement pst = conn.prepareStatement(
						"select remark from sqltoy_update_param_probe where id=1");
				ResultSet rs = pst.executeQuery()) {
			rs.next();
			assertEquals(value, rs.getString(1));
		}
	}

	@Test
	public void nullSetAndInExpansionDoNotShiftRemainingSetJdbcTypes() throws Exception {
		Long rows = lightDao.updateByQuery(Probe.class, EntityUpdate.create().set("locked", null)
				.set("status", 5).where("id in (?)").values(Arrays.asList(1, 2)));
		assertEquals(2L, rows);
		// null set 值内联使 SET 参数减少 1 个，IN 展开使 WHERE 参数增加 1 个；最终只剩 SET 的 status
		// 需要带 INTEGER 类型，IN 展开出来的两个 id 参数按 OTHER 自动推断，不能整体错位成 BOOLEAN。
		assertEquals(Arrays.asList("value:" + JdbcTypes.INTEGER, "value:" + JdbcTypes.OTHER,
				"value:" + JdbcTypes.OTHER), BINDINGS);
		try (Connection conn = DriverManager.getConnection(URL, "sa", "");
				PreparedStatement pst = conn.prepareStatement(
						"select status, locked from sqltoy_update_param_probe where id in (1,2) order by id");
				ResultSet rs = pst.executeQuery()) {
			rs.next();
			assertEquals(5, rs.getInt(1));
			assertNull(rs.getObject(2));
			rs.next();
			assertEquals(5, rs.getInt(1));
			assertNull(rs.getObject(2));
		}
	}

	@Test
	public void inArrayExpansionStillExecutesAfterTypesRestore() throws Exception {
		Long rows = lightDao.updateByQuery(Probe.class, EntityUpdate.create().set("name", "bulk")
				.where("id in (?)").values(Arrays.asList(1, 2)));
		assertEquals(2L, rows);
		try (Connection conn = DriverManager.getConnection(URL, "sa", "");
				PreparedStatement pst = conn.prepareStatement(
						"select count(1) from sqltoy_update_param_probe where name='bulk'");
				ResultSet rs = pst.executeQuery()) {
			rs.next();
			assertEquals(2, rs.getInt(1));
		}
	}

	@Test
	public void blankStringSetDoesNotShiftFollowingSetJdbcTypes() throws Exception {
		Long rows = lightDao.updateByQuery(Probe.class, EntityUpdate.create().set("name", "")
				.set("createdAt", "2026-02-01 12:34:56").where("id=?").values(2));
		assertEquals(1L, rows);
		// 空串 name 在 blankToNull=true(默认)下被下游转 null 并移除参数,其 VARCHAR 类型须一并剔除;
		// 否则 createdAt 误按 VARCHAR、where 的 id 误按 TIMESTAMP 绑定(整体错位)。
		assertEquals(Arrays.asList("value:" + JdbcTypes.TIMESTAMP, "value:" + JdbcTypes.OTHER), BINDINGS);
		try (Connection conn = DriverManager.getConnection(URL, "sa", "");
				PreparedStatement pst = conn.prepareStatement(
						"select name, created_at from sqltoy_update_param_probe where id=2");
				ResultSet rs = pst.executeQuery()) {
			rs.next();
			assertNull(rs.getObject(1));
			assertEquals(Timestamp.valueOf("2026-02-01 12:34:56"), rs.getTimestamp(2));
		}
	}

	@Test
	public void blankStringKeptWhenBlankToNullDisabled() throws Exception {
		Long rows = lightDao.updateByQuery(Probe.class, EntityUpdate.create().blankToNull(false)
				.set("name", "").set("createdAt", "2026-02-01 12:34:56").where("id=?").values(2));
		assertEquals(1L, rows);
		// blankToNull=false 时空串不转 null、参数保留: name→VARCHAR, createdAt→TIMESTAMP, id→OTHER。
		assertEquals(Arrays.asList("value:" + JdbcTypes.VARCHAR, "value:" + JdbcTypes.TIMESTAMP,
				"value:" + JdbcTypes.OTHER), BINDINGS);
		try (Connection conn = DriverManager.getConnection(URL, "sa", "");
				PreparedStatement pst = conn.prepareStatement(
						"select name, created_at from sqltoy_update_param_probe where id=2");
				ResultSet rs = pst.executeQuery()) {
			rs.next();
			assertEquals("", rs.getString(1));
			assertEquals(Timestamp.valueOf("2026-02-01 12:34:56"), rs.getTimestamp(2));
		}
	}
}
