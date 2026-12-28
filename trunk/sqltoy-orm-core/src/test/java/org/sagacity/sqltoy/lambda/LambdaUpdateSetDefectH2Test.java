package org.sagacity.sqltoy.lambda;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.exception.DataAccessException;

/**
 * @description lambda更新缺陷回归:单表setExpr命名参数撞号(DEFAULT_VALUE/跨setExpr)、
 *              同列set+setExpr重复赋值、exists子查询嵌套条件内再嵌exists的OuterRef解析
 */
@DisplayName("lambda更新setExpr与嵌套exists回归")
public class LambdaUpdateSetDefectH2Test {

	private static final String URL = "jdbc:h2:mem:lambdaprobe2;DB_CLOSE_DELAY=-1";
	private static JdbcDataSource dataSource;
	private static SqlToyContext context;
	private static LightDao lightDao;

	@Entity(tableName = "probe2_user")
	public static class P2User implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		@Column(name = "STATUS")
		private Integer status;
		@Column(name = "SALARY")
		private BigDecimal salary;
		@Column(name = "NAME")
		private String name;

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

		public BigDecimal getSalary() {
			return salary;
		}

		public void setSalary(BigDecimal salary) {
			this.salary = salary;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(tableName = "probe2_dept")
	public static class P2Dept implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "DEPT_ID")
		private Integer deptId;
		@Column(name = "USER_ID")
		private Integer userId;

		public Integer getDeptId() {
			return deptId;
		}

		public void setDeptId(Integer deptId) {
			this.deptId = deptId;
		}

		public Integer getUserId() {
			return userId;
		}

		public void setUserId(Integer userId) {
			this.userId = userId;
		}
	}

	@Entity(tableName = "probe2_staff")
	public static class P2Staff implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "STAFF_ID")
		private Integer staffId;
		@Column(name = "DEPT_ID")
		private Integer deptId;

		public Integer getStaffId() {
			return staffId;
		}

		public void setStaffId(Integer staffId) {
			this.staffId = staffId;
		}

		public Integer getDeptId() {
			return deptId;
		}

		public void setDeptId(Integer deptId) {
			this.deptId = deptId;
		}
	}

	@BeforeAll
	public static void init() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists probe2_user");
			st.execute("drop table if exists probe2_dept");
			st.execute("drop table if exists probe2_staff");
			st.execute("create table probe2_user (id int primary key, status int, salary numeric(10,2), name varchar(50))");
			st.execute("create table probe2_dept (dept_id int primary key, user_id int)");
			st.execute("create table probe2_staff (staff_id int primary key, dept_id int)");
			st.execute("insert into probe2_dept values (100,1)");
			st.execute("insert into probe2_staff values (1000,100)");
		}
		dataSource = new JdbcDataSource();
		dataSource.setURL(URL);
		dataSource.setUser("sa");
		context = new SqlToyContext();
		context.setDefaultDataSource(dataSource);
		context.initialize();
		lightDao = new DefaultLightDaoImpl(context);
	}

	@BeforeEach
	public void resetRow() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("delete from probe2_user");
			st.execute("insert into probe2_user values (1,1,1000,'zhang')");
		}
	}

	private P2User reload() {
		return lightDao.lambdaQuery(P2User.class).eq(P2User::getId, 1).getOne();
	}

	@Test
	@DisplayName("探针9:两个setExpr共用同一:name应各自绑定各自的值")
	public void probeSharedNamedParam() {
		lightDao.lambdaUpdate(P2User.class)
				.setExpr(P2User::getSalary, "salary + :inc", new BigDecimal("100"))
				.setExpr(P2User::getStatus, "status + :inc", 1)
				.eq(P2User::getId, 1).update();
		P2User u = reload();
		assertEquals(0, new BigDecimal("1100").compareTo(u.getSalary()), "salary应+100");
		assertEquals(2, u.getStatus().intValue(), "status应+1");
	}

	@Test
	@DisplayName("探针10:setExpr的:name与框架注入DEFAULT_VALUE撞号")
	public void probeDefaultValueCollision() {
		lightDao.lambdaUpdate(P2User.class)
				.setExpr(P2User::getSalary, "salary + :DEFAULT_VALUE", new BigDecimal("5"))
				.isNull(P2User::getName).update();
		// name非null,条件不命中,不应更新任何行
		P2User u = reload();
		assertEquals(0, new BigDecimal("1000").compareTo(u.getSalary()), "条件不命中不应更新");
	}

	@Test
	@DisplayName("探针10b:setExpr的:name与matchAll注入DEFAULT_VALUE撞号(命中场景)")
	public void probeDefaultValueCollisionMatchAll() {
		lightDao.lambdaUpdate(P2User.class)
				.setExpr(P2User::getSalary, "salary + :DEFAULT_VALUE", new BigDecimal("5"))
				.matchAll().update();
		P2User u = reload();
		assertEquals(0, new BigDecimal("1005").compareTo(u.getSalary()), "salary应+5而非+1");
	}

	@Test
	@DisplayName("探针11:单表同列set+setExpr应保留最后一次(与join一致)")
	public void probeDuplicateSetSameColumn() {
		lightDao.lambdaUpdate(P2User.class)
				.set(P2User::getSalary, new BigDecimal("100"))
				.setExpr(P2User::getSalary, "salary * 2")
				.eq(P2User::getId, 1).update();
		P2User u = reload();
		assertEquals(0, new BigDecimal("2000").compareTo(u.getSalary()), "同列保留最后一次:setExpr生效");
	}

	@Test
	@DisplayName("探针12:exists子查询嵌套条件内再嵌exists+OuterRef")
	public void probeNestedExistsInSubQuery() {
		long count = lightDao.lambdaQuery(P2User.class)
				.exists(P2Dept.class, sub -> sub.and(w -> w.exists(P2Staff.class,
						s2 -> s2.eq(P2Staff::getDeptId, OuterRef.of(P2Dept::getDeptId)))))
				.count();
		assertEquals(1L, count);
	}

	@Test
	@DisplayName("D1:PG系::cast不被误判为命名参数(链期校验放行)")
	public void testSetExprPgCastNotNamedParam() {
		// ?::numeric — ?是唯一占位符,::numeric是cast不是:name(修复前namedCount误计1→?与:name混用拒绝)
		assertDoesNotThrow(() -> lightDao.lambdaUpdate(P2User.class)
				.setExpr(P2User::getSalary, "salary + ?::numeric", new BigDecimal("50")));
		// :amount::numeric — :amount唯一命名参数,尾随::numeric不被误计(修复前namedCount=2→多命名拒绝)
		assertDoesNotThrow(() -> lightDao.lambdaUpdate(P2User.class)
				.setExpr(P2User::getSalary, "salary + :amount::numeric", new BigDecimal("25")));
		// 常量cast无值无占位符(修复前:text误计命名参数→"有占位符无值"拒绝)
		assertDoesNotThrow(() -> lightDao.lambdaUpdate(P2User.class).setExpr(P2User::getName, "name::text", null));
		assertDoesNotThrow(() -> lightDao.lambdaUpdate(P2User.class).setExpr(P2User::getSalary, "salary::numeric", null));
	}

	@Test
	@DisplayName("D1:常量cast传值/占位符无值仍fail-closed响亮拒绝")
	public void testSetExprPgCastFailClosed() {
		// name::text是常量cast无绑定槽,传值应拒绝(修复前:text误计命名参数→静默接受并归一损坏为name:?)
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaUpdate(P2User.class).setExpr(P2User::getName, "name::text", "x"));
		// ?::numeric有占位符但无值→拒绝(::修复不影响该守卫)
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaUpdate(P2User.class).setExpr(P2User::getSalary, "salary + ?::numeric", null));
	}

	@Test
	@DisplayName("D1:::修复不得掩盖真实第二命名参数或?与:name混用")
	public void testSetExprPgCastGuardsIntact() {
		// ?::numeric + :x — ::numeric非参数,但:x是真实命名参数→仍属?与:name混用拒绝
		assertThrows(DataAccessException.class, () -> lightDao.lambdaUpdate(P2User.class)
				.setExpr(P2User::getSalary, "salary + ?::numeric + :x", BigDecimal.ONE));
		// :a::numeric + :b — 两个真实命名参数(cast不计)→多命名拒绝
		assertThrows(DataAccessException.class, () -> lightDao.lambdaUpdate(P2User.class)
				.setExpr(P2User::getSalary, "salary + :a::numeric + :b", BigDecimal.ONE));
	}

	@Test
	@DisplayName("D1:join通道setExpr的::cast归一渲染保留cast与内部:pN绑定")
	public void testJoinSetExprPgCastRendering() {
		// ?::numeric — ?绑定为内部:pN,::numeric原样保留(修复前链期即误判混用拒绝,无法渲染)
		LambdaUpdate<P2User> u1 = lightDao.lambdaUpdate(P2User.class).innerJoin(P2Dept.class)
				.on(P2User::getId, P2Dept::getUserId).setExpr(P2User::getSalary, "salary + ?::numeric", new BigDecimal("50"))
				.eq(P2User::getId, 1);
		u1.assemble(lightDao::getEntityMeta); // DB-free注入metaLoader,不执行update
		String sql1 = u1.getSql();
		assertTrue(sql1.contains("::numeric"), "join渲染应保留PG cast: " + sql1);
		assertTrue(sql1.matches("(?s).*:p\\d+::numeric.*"), "?应绑定为内部:pN且cast紧随其后: " + sql1);

		// :amount::numeric — 用户命名:amount归一消除,尾随::numeric不被误计为第二命名参数
		LambdaUpdate<P2User> u2 = lightDao.lambdaUpdate(P2User.class).innerJoin(P2Dept.class)
				.on(P2User::getId, P2Dept::getUserId)
				.setExpr(P2User::getSalary, "salary + :amount::numeric", new BigDecimal("25")).eq(P2User::getId, 1);
		u2.assemble(lightDao::getEntityMeta);
		String sql2 = u2.getSql();
		assertTrue(sql2.matches("(?s).*:p\\d+::numeric.*"), ":amount应归一为内部:pN,cast保留: " + sql2);
		assertFalse(sql2.contains(":amount"), "用户命名:amount应被归一消除: " + sql2);

		// name::text常量cast(无值)— 原样渲染,不产生绑定参数
		LambdaUpdate<P2User> u3 = lightDao.lambdaUpdate(P2User.class).innerJoin(P2Dept.class)
				.on(P2User::getId, P2Dept::getUserId).setExpr(P2User::getName, "name::text", null).eq(P2User::getId, 1);
		u3.assemble(lightDao::getEntityMeta);
		String sql3 = u3.getSql();
		assertTrue(sql3.contains("name::text"), "常量cast应原样渲染: " + sql3);
	}
}
