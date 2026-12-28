package org.sagacity.sqltoy.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.lambda.join.JoinCol;

/**
 * @description lambda跨领域复用残留专项:执行终端后再修改构建器再执行,验证通道切换/参数序号/
 *              装配守卫/SQL与参数快照稳定性,重点覆盖单表执行后切join通道时已装配条件(含OuterRef)的形态一致性
 */
@DisplayName("lambda跨领域复用残留专项")
public class LambdaCrossReuseResidueH2Test {

	private static final String URL = "jdbc:h2:mem:lambdaxreuse;DB_CLOSE_DELAY=-1";
	private static JdbcDataSource dataSource;
	private static SqlToyContext context;
	private static LightDao lightDao;

	@Entity(tableName = "x_user")
	public static class XUser implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		@Column(name = "STATUS")
		private Integer status;
		@Column(name = "SALARY")
		private BigDecimal salary;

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
	}

	@Entity(tableName = "x_order")
	public static class XOrder implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		@Column(name = "USER_ID")
		private Integer userId;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public Integer getUserId() {
			return userId;
		}

		public void setUserId(Integer userId) {
			this.userId = userId;
		}
	}

	@Entity(tableName = "x_dept")
	public static class XDept implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "DEPT_ID")
		private Integer deptId;
		@Column(name = "DEPT_NAME")
		private String deptName;

		public Integer getDeptId() {
			return deptId;
		}

		public void setDeptId(Integer deptId) {
			this.deptId = deptId;
		}

		public String getDeptName() {
			return deptName;
		}

		public void setDeptName(String deptName) {
			this.deptName = deptName;
		}
	}

	@BeforeAll
	public static void init() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists x_user");
			st.execute("drop table if exists x_order");
			st.execute("drop table if exists x_dept");
			st.execute("create table x_user (id int primary key, status int, salary numeric(10,2))");
			st.execute("create table x_order (id int primary key, user_id int)");
			st.execute("create table x_dept (dept_id int primary key, dept_name varchar(50))");
			st.execute("insert into x_user values (1,1,1000)");
			st.execute("insert into x_user values (2,1,2000)");
			st.execute("insert into x_user values (3,0,3000)");
			st.execute("insert into x_order values (10,1)");
			st.execute("insert into x_order values (11,2)");
			st.execute("insert into x_dept values (100,'d1')");
		}
		dataSource = new JdbcDataSource();
		dataSource.setURL(URL);
		dataSource.setUser("sa");
		context = new SqlToyContext();
		context.setDefaultDataSource(dataSource);
		context.initialize();
		lightDao = new DefaultLightDaoImpl(context);
	}

	@Test
	@DisplayName("单表find后追加select(JoinCol)切join通道:普通条件仍正确")
	public void testChannelSwitchPlainCondition() {
		LambdaQuery<XUser> q = lightDao.lambdaQuery(XUser.class).eq(XUser::getStatus, 1);
		assertEquals(2, q.find().size());
		// 执行后追加聚合列定义,切换join通道再执行
		q.select(JoinCol.of(XUser::getSalary).as("salary"));
		List<XUser> rows = q.find();
		assertEquals(2, rows.size());
		assertEquals(0, new BigDecimal("1000").compareTo(rows.get(0).getSalary()));
	}

	@Test
	@DisplayName("单表find后追加select(JoinCol)切join通道:exists+OuterRef被守卫响亮拒绝")
	public void testChannelSwitchExistsOuterRef() {
		LambdaQuery<XUser> q = lightDao.lambdaQuery(XUser.class)
				.exists(XOrder.class, sub -> sub.eq(XOrder::getUserId, OuterRef.of(XUser::getId)));
		assertEquals(2, q.find().size());
		// 执行后切join通道:已装配的OuterRef为表名限定,别名FROM下会失效,select登记期前置守卫响亮拒绝
		DataAccessException ex = assertThrows(DataAccessException.class,
				() -> q.select(JoinCol.of(XUser::getSalary).as("salary")));
		assertTrue(ex.getMessage().contains("single-table form"), "应命中通道切换守卫: " + ex.getMessage());
		// 登记期拒绝(未注入select列),构建器保持单表可用,无sticky残留
		assertEquals(2, q.find().size());
	}

	@Test
	@DisplayName("单表find后selectAll切join通道:exists+OuterRef形态一致")
	public void testChannelSwitchSelectAllExistsOuterRef() {
		LambdaQuery<XUser> q = lightDao.lambdaQuery(XUser.class)
				.exists(XOrder.class, sub -> sub.eq(XOrder::getUserId, OuterRef.of(XUser::getId)));
		assertEquals(2, q.find().size());
		q.selectAll();
		assertEquals(2, q.find().size());
	}

	@Test
	@DisplayName("嵌套and内exists+OuterRef单表装配后切join通道:守卫同样触发(标记共享joinContext)")
	public void testNestedExistsOuterRefChannelSwitchGuard() {
		LambdaQuery<XUser> q = lightDao.lambdaQuery(XUser.class)
				.and(n -> n.exists(XOrder.class, sub -> sub.eq(XOrder::getUserId, OuterRef.of(XUser::getId))));
		assertEquals(2, q.find().size());
		// 嵌套内固化的单表形态OuterRef标记落在共享joinContext,外层select(JoinCol)守卫须可见
		DataAccessException ex = assertThrows(DataAccessException.class,
				() -> q.select(JoinCol.of(XUser::getSalary).as("salary")));
		assertTrue(ex.getMessage().contains("single-table form"), "嵌套OuterRef应触发通道切换守卫: " + ex.getMessage());
		// 拒绝后构建器保持单表可用
		assertEquals(2, q.find().size());
	}

	@Test
	@DisplayName("last()裸文本:pN不得静默错绑内部条件参数(与inSql/having同口径守卫)")
	public void testLastInternalParamGuard() {
		// join通道(select(JoinCol)强制);gt(id,0)→p1=0;last("limit :p1")若放行会错绑p1=0→limit 0→空集。
		// 守卫在last()链期触发(与inSql/having同口径),故对链构造断言
		DataAccessException ex = assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(XUser.class).select(JoinCol.of(XUser::getId).as("id"))
						.gt(XUser::getId, 0).last("limit :p1"));
		assertTrue(ex.getMessage().contains("internal condition parameter"), "last应命中:pN守卫: " + ex.getMessage());
	}

	@Test
	@DisplayName("JoinCol.raw裸文本:pN不得静默错绑内部条件参数(与inSql/having/last同口径)")
	public void testJoinColRawInternalParamGuard() {
		// 修复前:raw("salary + :p1")放行,执行期:p1错绑内部条件参数静默成功;修复后:工厂期守卫拒绝
		DataAccessException ex = assertThrows(DataAccessException.class, () -> JoinCol.raw("salary + :p1"));
		assertTrue(ex.getMessage().contains("internal condition parameter"), "JoinCol.raw应命中:pN守卫: " + ex.getMessage());
		// 字面量':p1'非占位符,不误拒
		assertNotNull(JoinCol.raw("replace(name, ':p1', '')"));
	}

	@Test
	@DisplayName("重复执行同一构建器:SQL与参数快照稳定")
	public void testRepeatedExecutionStableSnapshot() {
		LambdaQuery<XUser> q = lightDao.lambdaQuery(XUser.class).eq(XUser::getStatus, 1).orderByAsc(XUser::getId);
		q.find();
		String sql1 = q.getSql();
		Map<String, Object> params1 = q.getParams();
		q.find();
		assertEquals(sql1, q.getSql(), "重复执行SQL应稳定");
		assertEquals(params1, q.getParams(), "重复执行参数应稳定");
		assertEquals(2, q.find().size());
	}

	@Test
	@DisplayName("长链复用:跨多次执行追加条件参数名全局唯一不撞号")
	public void testLongChainParamUniqueness() {
		LambdaQuery<XUser> q = lightDao.lambdaQuery(XUser.class).eq(XUser::getStatus, 1);
		assertEquals(2, q.find().size());
		q.gt(XUser::getId, 1);
		assertEquals(1, q.find().size());
		q.lt(XUser::getSalary, new BigDecimal("2500"));
		assertEquals(1, q.find().size());
		Map<String, Object> params = q.getParams();
		assertEquals(3, params.size(), "三个条件参数p1/p2/p3应齐全且唯一");
		assertTrue(params.containsKey("p1") && params.containsKey("p2") && params.containsKey("p3"));
	}

	@Test
	@DisplayName("exists子查询重复执行别名稳定,追加新exists别名续号")
	public void testExistsAliasStability() {
		LambdaQuery<XUser> q = lightDao.lambdaQuery(XUser.class)
				.exists(XOrder.class, sub -> sub.eq(XOrder::getUserId, OuterRef.of(XUser::getId)));
		q.find();
		String sql1 = q.getSql();
		q.find();
		assertEquals(sql1, q.getSql(), "重复执行exists别名应稳定(sq1)");
		assertTrue(sql1.contains("sq1"));
	}

	@Test
	@DisplayName("执行后追加join被assembled守卫拒绝")
	public void testJoinAfterExecutionGuard() {
		LambdaQuery<XUser> q = lightDao.lambdaQuery(XUser.class).eq(XUser::getStatus, 1);
		q.find();
		assertThrows(DataAccessException.class, () -> q.leftJoin(XDept.class));
	}

	@Test
	@DisplayName("执行后from被assembled守卫拒绝")
	public void testFromAfterExecutionGuard() {
		LambdaQuery<XUser> q = lightDao.lambdaQuery(XUser.class).eq(XUser::getStatus, 1);
		q.find();
		assertThrows(DataAccessException.class, () -> q.from(XDept.class));
	}

	@Test
	@DisplayName("聚合守卫异常后构建器仍可正常find")
	public void testBuilderUsableAfterAggregateGuard() {
		LambdaQuery<XUser> q = lightDao.lambdaQuery(XUser.class).eq(XUser::getStatus, 1).orderByAsc(XUser::getId);
		assertThrows(DataAccessException.class, () -> q.max(XUser::getSalary));
		// 守卫拒绝后构建器条件/排序仍在,可正常查询
		assertEquals(2, q.find().size());
		assertEquals(2L, q.count());
	}

	@Test
	@DisplayName("混合终端交替:count/find/exists/getOne/max结果一致无残留")
	public void testMixedTerminalAlternation() {
		LambdaQuery<XUser> q = lightDao.lambdaQuery(XUser.class).eq(XUser::getId, 1);
		assertEquals(1L, q.count());
		assertEquals(1, q.find().size());
		assertTrue(q.exists());
		assertEquals(1, q.getOne().getId().intValue());
		assertEquals(0, new BigDecimal("1000").compareTo(q.max(XUser::getSalary)));
		assertEquals(1L, q.count());
		assertEquals(1, q.find().size());
	}

	@Test
	@DisplayName("更新复用:执行后追加条件范围正确缩小且参数稳定")
	public void testUpdateReuseConditionAccumulation() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("update x_user set status=1 where id in (1,2,3)");
		}
		LambdaUpdate<XUser> u = lightDao.lambdaUpdate(XUser.class).set(XUser::getStatus, 9).eq(XUser::getStatus, 1);
		assertEquals(3L, u.update());
		// 追加条件后再执行:此时status=9,原条件status=1已无命中,追加id=1
		u.eq(XUser::getId, 1);
		assertEquals(0L, u.update(), "status=1已无命中,更新0行");
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("update x_user set status=1 where id in (1,2,3)");
		}
	}
}
