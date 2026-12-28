package org.sagacity.sqltoy.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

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
 * @description lambda更新/删除全功能补盲+构建器复用残留专项(H2内存库,每方法@BeforeEach重置数据):
 *              set/setNull/setExpr各形态与跨列表达式、left/inner/right三种join更新的可移植EXISTS改写执行级、
 *              join更新set目标守卫、deleteTables从表删除、strict空值防护、dataSource路由切换,
 *              以及同一构建器"执行后再修改再执行"的set/条件累积、同列去重、参数续号不撞号、幂等重执行、
 *              装配后join结构守卫与守卫失败后的可恢复性。与LambdaExecuteH2Test/LambdaFullCoverageH2Test/
 *              LambdaQueryJoinH2Test/LambdaUpdateSetDefectH2Test/LambdaDefectRegressionTest互补,不重复其用例
 * @author zhongxuchen
 */
@DisplayName("lambda更新删除全功能与复用残留覆盖(H2)")
public class LambdaDmlCoverageReuseH2Test {

	private static final String URL = "jdbc:h2:mem:lambdadmlcov;DB_CLOSE_DELAY=-1";
	private static final String URL2 = "jdbc:h2:mem:lambdadmlcov2;DB_CLOSE_DELAY=-1";
	private static JdbcDataSource dataSource;
	private static JdbcDataSource dataSource2;
	private static SqlToyContext context;
	private static LightDao lightDao;

	@Entity(tableName = "dmlcov_emp")
	public static class DmlEmp implements Serializable {

		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID")
		private Integer id;

		@Column(name = "NAME")
		private String name;

		@Column(name = "STATUS")
		private Integer status;

		@Column(name = "SALARY")
		private BigDecimal salary;

		@Column(name = "DEPT_ID")
		private Integer deptId;

		@Column(name = "LOGIN_COUNT")
		private Integer loginCount;

		/**
		 * 非映射属性(无@Column),用于单表set列守卫测试
		 */
		private String helper;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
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

		public Integer getDeptId() {
			return deptId;
		}

		public void setDeptId(Integer deptId) {
			this.deptId = deptId;
		}

		public Integer getLoginCount() {
			return loginCount;
		}

		public void setLoginCount(Integer loginCount) {
			this.loginCount = loginCount;
		}

		public String getHelper() {
			return helper;
		}

		public void setHelper(String helper) {
			this.helper = helper;
		}
	}

	@Entity(tableName = "dmlcov_dept")
	public static class DmlDept implements Serializable {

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
		createSchema(URL);
		createSchema(URL2);
		dataSource = new JdbcDataSource();
		dataSource.setURL(URL);
		dataSource.setUser("sa");
		dataSource2 = new JdbcDataSource();
		dataSource2.setURL(URL2);
		dataSource2.setUser("sa");
		context = new SqlToyContext();
		context.setDefaultDataSource(dataSource);
		context.initialize();
		lightDao = new DefaultLightDaoImpl(context);
	}

	private static void createSchema(String url) throws Exception {
		try (Connection conn = DriverManager.getConnection(url, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists dmlcov_emp");
			st.execute("drop table if exists dmlcov_dept");
			st.execute("create table dmlcov_emp (id int primary key, name varchar(50), status int, "
					+ "salary numeric(10,2), dept_id int, login_count int)");
			st.execute("create table dmlcov_dept (dept_id int primary key, dept_name varchar(50))");
		}
	}

	@BeforeEach
	public void resetData() throws Exception {
		resetDb(URL);
		resetDb(URL2);
	}

	private static void resetDb(String url) throws Exception {
		try (Connection conn = DriverManager.getConnection(url, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("delete from dmlcov_emp");
			st.execute("delete from dmlcov_dept");
			st.execute("insert into dmlcov_dept values (10,'研发部')");
			st.execute("insert into dmlcov_dept values (20,'市场部')");
			st.execute("insert into dmlcov_dept values (30,'人事部')");
			// 无员工的部门:rightJoin保留其行,派生表主键为null
			st.execute("insert into dmlcov_dept values (40,'财务部')");
			st.execute("insert into dmlcov_emp values (1,'张三',1,1000,10,0)");
			st.execute("insert into dmlcov_emp values (2,'李四',1,2000,10,1)");
			st.execute("insert into dmlcov_emp values (3,'王五',0,3000,20,2)");
			st.execute("insert into dmlcov_emp values (4,'赵六',1,4000,20,3)");
			st.execute("insert into dmlcov_emp values (5,'孙七',1,5000,30,4)");
			st.execute("insert into dmlcov_emp values (6,'周八',0,6000,null,5)");
		}
	}

	private static void exec(String sql) throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute(sql);
		}
	}

	private DmlEmp emp(int id) {
		return lightDao.lambdaQuery(DmlEmp.class).eq(DmlEmp::getId, id).getOne();
	}

	private DmlDept dept(int id) {
		return lightDao.lambdaQuery(DmlDept.class).eq(DmlDept::getDeptId, id).getOne();
	}

	private long empCount() {
		return lightDao.lambdaQuery(DmlEmp.class).count();
	}

	private long deptCount() {
		return lightDao.lambdaQuery(DmlDept.class).count();
	}

	// ==================== 全功能补盲 ====================

	@Test
	@DisplayName("set普通值生效:null值被默认过滤跳过,condition=false跳过")
	public void testSetPlainValueNullFilteredAndConditionFalse() {
		long updated = lightDao.lambdaUpdate(DmlEmp.class).set(DmlEmp::getName, "新名")
				.set(DmlEmp::getSalary, null).set(false, DmlEmp::getLoginCount, 99)
				.eq(DmlEmp::getId, 1).update();
		assertEquals(1L, updated);
		DmlEmp one = emp(1);
		assertEquals("新名", one.getName());
		assertEquals(0, new BigDecimal("1000").compareTo(one.getSalary()), "set(col,null)应被默认值过滤跳过");
		assertEquals(0, one.getLoginCount().intValue(), "condition=false的set应跳过");
	}

	@Test
	@DisplayName("setExpr四形态:?绑值/:name绑值/无占位自增/表达式引用本表其他列并绑值")
	public void testSetExprAllForms() {
		// ?占位绑值
		assertEquals(1L, lightDao.lambdaUpdate(DmlEmp.class)
				.setExpr(DmlEmp::getSalary, "salary * ?", new BigDecimal("1.1"))
				.eq(DmlEmp::getId, 1).update());
		assertEquals(0, new BigDecimal("1100").compareTo(emp(1).getSalary()));
		// :name占位绑值
		assertEquals(1L, lightDao.lambdaUpdate(DmlEmp.class)
				.setExpr(DmlEmp::getLoginCount, "loginCount + :inc", 5)
				.eq(DmlEmp::getId, 2).update());
		assertEquals(6, emp(2).getLoginCount().intValue());
		// 无占位符自增
		assertEquals(1L, lightDao.lambdaUpdate(DmlEmp.class)
				.setExpr(DmlEmp::getLoginCount, "loginCount + 1")
				.eq(DmlEmp::getId, 3).update());
		assertEquals(3, emp(3).getLoginCount().intValue());
		// 表达式引用本表其他列(loginCount)并绑定?值:4000+3*100=4300
		assertEquals(1L, lightDao.lambdaUpdate(DmlEmp.class)
				.setExpr(DmlEmp::getSalary, "salary + loginCount * ?", new BigDecimal("100"))
				.eq(DmlEmp::getId, 4).update());
		assertEquals(0, new BigDecimal("4300").compareTo(emp(4).getSalary()));
	}

	@Test
	@DisplayName("join更新innerJoin:只更新命中行,无部门与未命中行不变")
	public void testInnerJoinUpdateHitsOnlyMatchedRows() {
		long updated = lightDao.lambdaUpdate(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId).set(DmlEmp::getStatus, 7)
				.eq(DmlDept::getDeptName, "市场部").update();
		assertEquals(2L, updated);
		assertEquals(7, emp(3).getStatus().intValue());
		assertEquals(7, emp(4).getStatus().intValue());
		assertEquals(1, emp(1).getStatus().intValue(), "研发部行不应被更新");
		assertEquals(0, emp(6).getStatus().intValue(), "无部门行innerJoin不命中,不应被更新");
		assertEquals(2L, lightDao.lambdaQuery(DmlEmp.class).eq(DmlEmp::getStatus, 7).count());
	}

	@Test
	@DisplayName("join更新rightJoin:命中行更新;无员工部门的null主键行不得误更新任何行")
	public void testRightJoinUpdateAndNullPrimaryKeyRow() {
		long updated = lightDao.lambdaUpdate(DmlEmp.class).rightJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId).set(DmlEmp::getStatus, 7)
				.eq(DmlDept::getDeptName, "研发部").update();
		assertEquals(2L, updated);
		assertEquals(7, emp(1).getStatus().intValue());
		assertEquals(7, emp(2).getStatus().intValue());
		assertEquals(1, emp(5).getStatus().intValue(), "人事部行未命中不应更新");
		assertEquals(0, emp(6).getStatus().intValue(), "无部门行rightJoin不保留,不应更新");
		// 财务部无员工:rightJoin派生表产生主键为null的行,EXISTS关联null=ID恒不成立,更新0行
		long none = lightDao.lambdaUpdate(DmlEmp.class).rightJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId).set(DmlEmp::getStatus, 8)
				.isNull(DmlEmp::getId).update();
		assertEquals(0L, none, "null主键派生行不得关联到任何真实行");
		assertEquals(0L, lightDao.lambdaQuery(DmlEmp.class).eq(DmlEmp::getStatus, 8).count());
	}

	@Test
	@DisplayName("join更新leftJoin+从表列isNull:只命中无部门员工")
	public void testLeftJoinUpdateIsNullOnJoinedColumn() {
		long updated = lightDao.lambdaUpdate(DmlEmp.class).leftJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId).set(DmlEmp::getStatus, 7)
				.isNull(DmlDept::getDeptName).update();
		assertEquals(1L, updated);
		assertEquals(7, emp(6).getStatus().intValue(), "leftJoin保留无部门行,从表列isNull应命中");
		assertEquals(1, emp(1).getStatus().intValue(), "有部门行不应被更新");
		assertEquals(1L, lightDao.lambdaQuery(DmlEmp.class).eq(DmlEmp::getStatus, 7).count());
	}

	@Test
	@DisplayName("join更新matchAll:显式无条件更新全部行(含无部门行)")
	public void testJoinUpdateMatchAllUpdatesEveryRow() {
		long updated = lightDao.lambdaUpdate(DmlEmp.class).leftJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId).set(DmlEmp::getStatus, 9)
				.matchAll().update();
		assertEquals(6L, updated);
		assertEquals(6L, lightDao.lambdaQuery(DmlEmp.class).eq(DmlEmp::getStatus, 9).count());
		assertEquals(9, emp(6).getStatus().intValue(), "leftJoin下无部门行也应被matchAll更新");
	}

	@Test
	@DisplayName("join更新setExpr绑值执行:命中行按当前值计算,未命中行不变")
	public void testJoinUpdateSetExprExecution() {
		long updated = lightDao.lambdaUpdate(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId)
				.setExpr(DmlEmp::getLoginCount, "LOGIN_COUNT + ?", 10)
				.eq(DmlDept::getDeptName, "研发部").update();
		assertEquals(2L, updated);
		assertEquals(10, emp(1).getLoginCount().intValue());
		assertEquals(11, emp(2).getLoginCount().intValue());
		assertEquals(2, emp(3).getLoginCount().intValue(), "市场部行不应被更新");
	}

	@Test
	@DisplayName("join更新守卫:只能set主表列,set从表列响亮失败且不改数")
	@SuppressWarnings({ "rawtypes", "unchecked" })
	public void testJoinUpdateCanOnlySetTargetEntityColumns() {
		// 类型化API的set已限定主表实体LambdaFn<T,?>,此处以原生类型局部变量绕过泛型约束,
		// 验证JoinContext.assemble对set从表列的兜底守卫(防raw/擦除调用静默改错目标表)
		LambdaUpdate<DmlEmp> u = lightDao.lambdaUpdate(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId);
		LambdaFn<DmlDept, String> deptCol = DmlDept::getDeptName;
		u.set((LambdaFn) deptCol, "改名");
		u.eq(DmlEmp::getId, 1);
		DataAccessException error = assertThrows(DataAccessException.class, u::update);
		assertTrue(error.getMessage().contains("only set columns"), error.getMessage());
		assertEquals("研发部", dept(10).getDeptName(), "从表列不得被join更新修改");
		assertEquals(1, emp(1).getStatus().intValue());
	}

	@Test
	@DisplayName("单表set非@Column属性:装配期统一DataAccessException拒绝,不改数且构建器可恢复")
	public void testSingleTableSetUnmappedPropertyRejected() {
		// update 2026-12-28 单表通道与join通道J5同口径:装配期校验列映射,统一DataAccessException(此前执行期IllegalArgumentException)
		LambdaUpdate<DmlEmp> u = lightDao.lambdaUpdate(DmlEmp.class).set(DmlEmp::getHelper, "x").eq(DmlEmp::getId, 1);
		DataAccessException error = assertThrows(DataAccessException.class, u::update);
		assertTrue(error.getMessage().contains("not a mapped database column"), error.getMessage());
		assertEquals("张三", emp(1).getName(), "拒绝后不得有任何落库");
		assertEquals(6L, empCount());
		// 守卫失败后构建器可恢复:非法op已清空(setOps finally),追加合法set正常执行
		u.set(DmlEmp::getName, "改名");
		assertEquals(1L, u.update());
		assertEquals("改名", emp(1).getName());
	}

	@Test
	@DisplayName("D3:join更新装配失败(设从表列)回滚setItems,构建器可恢复")
	@SuppressWarnings({ "rawtypes", "unchecked" })
	public void testJoinUpdateAssembleFailureRecoverable() {
		LambdaUpdate<DmlEmp> u = lightDao.lambdaUpdate(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId);
		LambdaFn<DmlDept, String> deptCol = DmlDept::getDeptName;
		u.set((LambdaFn) deptCol, "改名"); // 从表列 → joinContext.assemble装配期拒绝
		u.eq(DmlEmp::getId, 1);
		assertThrows(DataAccessException.class, u::update);
		assertEquals("研发部", dept(10).getDeptName(), "拒绝后不得改数");
		// 装配失败已回滚非法SetItem,追加合法主表set后构建器可恢复执行
		u.set(DmlEmp::getStatus, 9);
		assertEquals(1L, u.update());
		assertEquals(9, emp(1).getStatus().intValue());
	}

	@Test
	@DisplayName("D3同族:deleteTables未join实体登记期拒绝不残留,重试合法目标可恢复")
	public void testDeleteTablesUnjoinedRecoverable() {
		LambdaDelete<DmlEmp> d = lightDao.lambdaDelete(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId);
		// 未参与join的实体 → 写入deleteClasses前拒绝(失败原子),不残留致构建器永久不可用
		assertThrows(DataAccessException.class, () -> d.deleteTables(String.class));
		// 重试合法目标(从表)可恢复执行:status=0的id3(dept20)命中,id6无部门innerJoin不命中
		d.deleteTables(DmlDept.class).eq(DmlEmp::getStatus, 0);
		assertEquals(1L, d.delete());
		assertNull(dept(20), "命中部门被删");
		assertEquals(6L, empCount(), "deleteTables(从表)不波及员工");
	}

	@Test
	@DisplayName("D1残留:单表更新装配失败回滚setFields,重试不得静默应用前半部分set")
	public void testSingleTableUpdateAssembleFailureRollback() {
		LambdaUpdate<DmlEmp> u = lightDao.lambdaUpdate(DmlEmp.class)
				.set(DmlEmp::getSalary, new BigDecimal("999"))
				.set(DmlEmp::getStatus, "bad-string") // 类型校验失败(String绑Integer)
				.eq(DmlEmp::getId, 1);
		assertThrows(DataAccessException.class, u::update);
		assertEquals(0, new BigDecimal("1000").compareTo(emp(1).getSalary()), "首次失败salary不变");
		// 重试:setOps已清空+setFields应回滚 → 无set响亮拒绝,不得静默只应用前半部分salary=999
		DataAccessException retry = assertThrows(DataAccessException.class, u::update);
		assertTrue(retry.getMessage().contains("at least one field"), retry.getMessage());
		assertEquals(0, new BigDecimal("1000").compareTo(emp(1).getSalary()), "重试不得改数");
	}

	@Test
	@DisplayName("join删除deleteTables从表:只删命中部门,员工全保留;多目标拒绝")
	public void testJoinDeleteTablesJoinedEntity() {
		long deleted = lightDao.lambdaDelete(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId).deleteTables(DmlDept.class)
				.eq(DmlEmp::getStatus, 0).delete();
		// status=0的员工:id3(dept20)、id6(无部门,innerJoin不命中)→仅市场部被定位删除
		assertEquals(1L, deleted);
		assertNull(dept(20), "命中部门应被删除");
		assertNotNull(dept(10), "未命中部门应保留");
		assertNotNull(dept(40), "无员工部门不应被删除");
		assertEquals(3L, deptCount());
		assertEquals(6L, empCount(), "deleteTables(从表)不得波及主表员工");
		// 多目标拒绝:两条DELETE会逐表重评join,必须分次删除
		assertThrows(DataAccessException.class, () -> lightDao.lambdaDelete(DmlEmp.class)
				.innerJoin(DmlDept.class).on(DmlEmp::getDeptId, DmlDept::getDeptId)
				.deleteTables(DmlEmp.class, DmlDept.class));
		assertEquals(6L, empCount());
		assertEquals(3L, deptCount());
	}

	@Test
	@DisplayName("strict防护:更新null条件值/空IN拒绝,删除null条件值拒绝,均不扩大DML范围")
	public void testStrictModeBlocksNullConditionAndEmptyIn() {
		assertThrows(DataAccessException.class, () -> lightDao.lambdaUpdate(DmlEmp.class).strict()
				.set(DmlEmp::getStatus, 9).eq(DmlEmp::getStatus, null));
		assertThrows(DataAccessException.class, () -> lightDao.lambdaUpdate(DmlEmp.class).strict()
				.set(DmlEmp::getStatus, 9).eq(DmlEmp::getDeptId, 10)
				.in(DmlEmp::getId, Collections.emptyList()));
		assertThrows(DataAccessException.class, () -> lightDao.lambdaDelete(DmlEmp.class).strict()
				.eq(DmlEmp::getName, null));
		assertEquals(6L, empCount(), "被拒绝的DML不得执行");
		assertEquals(4L, lightDao.lambdaQuery(DmlEmp.class).eq(DmlEmp::getStatus, 1).count());
		// strict下正常值不受影响
		assertEquals(1L, lightDao.lambdaUpdate(DmlEmp.class).strict()
				.set(DmlEmp::getStatus, 9).eq(DmlEmp::getId, 1).update());
		assertEquals(9, emp(1).getStatus().intValue());
	}

	// ==================== 复用残留专项 ====================

	@Test
	@DisplayName("复用1:update后追加另一列set再update,set累积且where参数不重新取号")
	public void testReuseUpdateAppendSetAccumulates() {
		LambdaUpdate<DmlEmp> update = lightDao.lambdaUpdate(DmlEmp.class)
				.set(DmlEmp::getStatus, 9).eq(DmlEmp::getId, 1);
		assertEquals(1L, update.update());
		assertEquals(9, emp(1).getStatus().intValue());
		Map<String, Object> expectedParams = new HashMap<>();
		expectedParams.put("p1", 1);
		assertEquals(expectedParams, update.getParams(), "首次执行后where参数应稳定");
		// 追加另一列set:单表set不占用命名参数序号
		update.set(DmlEmp::getName, "复用语");
		assertEquals(1L, update.update());
		DmlEmp one = emp(1);
		assertEquals(9, one.getStatus().intValue(), "首次set的字段应累积保留");
		assertEquals("复用语", one.getName(), "追加的set应生效");
		assertEquals(2, update.getSetFields().size(), "两次set应累积为2个字段");
		assertTrue(update.getSetFields().containsKey("status"));
		assertTrue(update.getSetFields().containsKey("name"));
		assertEquals(expectedParams, update.getParams(), "追加set不得让where参数重新取号");
		assertEquals("李四", emp(2).getName(), "其他行不受影响");
	}

	@Test
	@DisplayName("复用1j:joinUpdate后追加set再update,新set参数续号且落库正确")
	public void testReuseJoinUpdateAppendSetParamContinues() {
		LambdaUpdate<DmlEmp> update = lightDao.lambdaUpdate(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId).set(DmlEmp::getStatus, 9)
				.eq(DmlDept::getDeptName, "研发部");
		assertEquals(2L, update.update());
		Map<String, Object> firstParams = update.getParams();
		assertEquals(9, firstParams.get("p1"), "join通道set先取号p1");
		assertEquals("研发部", firstParams.get("p2"), "where条件续号p2");
		// 追加另一列set:新参数续号p3,不与既有p1/p2撞号
		update.set(DmlEmp::getSalary, new BigDecimal("8888"));
		assertEquals(2L, update.update());
		assertEquals(0, new BigDecimal("8888").compareTo(emp(1).getSalary()));
		assertEquals(0, new BigDecimal("8888").compareTo(emp(2).getSalary()));
		assertEquals(9, emp(1).getStatus().intValue(), "首次set的字段应累积保留");
		assertEquals(0, new BigDecimal("3000").compareTo(emp(3).getSalary()), "未命中行不变");
		Map<String, Object> secondParams = update.getParams();
		assertEquals(new BigDecimal("8888"), secondParams.get("p3"), "追加set应续号p3");
		assertEquals(9, secondParams.get("p1"));
		assertEquals("研发部", secondParams.get("p2"));
		assertTrue(update.getSql().contains("SALARY = :p3"), update.getSql());
	}

	@Test
	@DisplayName("复用2:update后追加eq条件再update,条件累积范围正确缩小")
	public void testReuseUpdateAppendConditionNarrowsScope() {
		LambdaUpdate<DmlEmp> update = lightDao.lambdaUpdate(DmlEmp.class)
				.set(DmlEmp::getStatus, 5).eq(DmlEmp::getDeptId, 10);
		assertEquals(2L, update.update(), "首次更新dept10两行");
		assertEquals(5, emp(1).getStatus().intValue());
		assertEquals(5, emp(2).getStatus().intValue());
		// 追加eq:条件累积为 dept_id=10 AND id=1,范围缩小到1行
		update.eq(DmlEmp::getId, 1);
		assertEquals(1L, update.update(), "追加条件后只应更新1行");
		assertTrue(update.getSqlSegment().contains(" AND "), update.getSqlSegment());
		Map<String, Object> params = update.getParams();
		assertEquals(10, params.get("p1"), "原条件参数保持p1");
		assertEquals(1, params.get("p2"), "追加条件续号p2");
		assertEquals(5, emp(2).getStatus().intValue());
		assertEquals(0, emp(3).getStatus().intValue(), "范围外行不变");
	}

	@Test
	@DisplayName("复用3:同列setExpr跨两次update去重保留最后一次(单表与join两通道)")
	public void testReuseSameColumnSetExprKeepsLastAcrossExecutions() throws Exception {
		// 单表通道:首次salary+100,再setExpr(salary*2)应清除旧表达式键,不得重复赋值
		LambdaUpdate<DmlEmp> update = lightDao.lambdaUpdate(DmlEmp.class)
				.setExpr(DmlEmp::getSalary, "salary + ?", new BigDecimal("100"))
				.eq(DmlEmp::getId, 1);
		assertEquals(1L, update.update());
		assertEquals(0, new BigDecimal("1100").compareTo(emp(1).getSalary()));
		update.setExpr(DmlEmp::getSalary, "salary * ?", 2);
		assertEquals(1L, update.update());
		assertEquals(0, new BigDecimal("2200").compareTo(emp(1).getSalary()), "应基于1100*2而非重复赋值");
		assertEquals(1, update.getSetFields().size(), "同列跨执行去重后只保留一个set键");
		assertTrue(update.getSetFields().containsKey("salary=salary * ?"),
				"保留的应是最后一次表达式: " + update.getSetFields().keySet());
		// join通道:同样去重,SET片段唯一(重置数据,避免单表段已改薪资干扰join段初始值断言)
		resetData();
		LambdaUpdate<DmlEmp> joinUpdate = lightDao.lambdaUpdate(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId)
				.setExpr(DmlEmp::getSalary, "SALARY + ?", new BigDecimal("100"))
				.eq(DmlDept::getDeptName, "研发部");
		assertEquals(2L, joinUpdate.update());
		assertEquals(0, new BigDecimal("1100").compareTo(emp(1).getSalary()));
		assertEquals(0, new BigDecimal("2100").compareTo(emp(2).getSalary()));
		joinUpdate.setExpr(DmlEmp::getSalary, "SALARY * ?", 2);
		assertEquals(2L, joinUpdate.update());
		assertEquals(0, new BigDecimal("2200").compareTo(emp(1).getSalary()));
		assertEquals(0, new BigDecimal("4200").compareTo(emp(2).getSalary()));
		assertEquals(0, new BigDecimal("3000").compareTo(emp(3).getSalary()), "未命中行不变");
		String sql = joinUpdate.getSql();
		assertEquals(sql.indexOf("SALARY ="), sql.lastIndexOf("SALARY ="),
				"同列跨执行去重后SET片段必须唯一: " + sql);
	}

	@Test
	@DisplayName("复用3b:set(col,null)被过滤致无set拒绝后,追加setNull恢复执行,再set覆盖生效")
	public void testReuseSetNullRecoveryAfterFilteredSetRejected() {
		LambdaUpdate<DmlEmp> update = lightDao.lambdaUpdate(DmlEmp.class)
				.set(DmlEmp::getSalary, null).eq(DmlEmp::getId, 1);
		DataAccessException error = assertThrows(DataAccessException.class, update::update);
		assertTrue(error.getMessage().contains("at least one field"), error.getMessage());
		assertEquals(0, new BigDecimal("1000").compareTo(emp(1).getSalary()), "拒绝后不得落库");
		// 守卫失败后构建器可恢复:setNull绕过默认值过滤
		update.setNull(DmlEmp::getSalary);
		assertEquals(1L, update.update());
		assertNull(emp(1).getSalary(), "setNull应显式置null");
		// 再次复用:普通set覆盖setNull(同列保留最后一次)
		update.set(DmlEmp::getSalary, new BigDecimal("777"));
		assertEquals(1L, update.update());
		assertEquals(0, new BigDecimal("777").compareTo(emp(1).getSalary()));
		assertEquals(1, update.getSetFields().size(), "setNull→set同列覆盖后只保留一个键");
	}

	@Test
	@DisplayName("复用4:delete后追加eq再delete,条件累积且参数续号(重插数据验证范围)")
	public void testReuseDeleteAppendConditionAccumulates() throws Exception {
		LambdaDelete<DmlEmp> delete = lightDao.lambdaDelete(DmlEmp.class).eq(DmlEmp::getStatus, 0);
		assertEquals(2L, delete.delete(), "首次删除status=0两行(id3/id6)");
		assertNull(emp(3));
		assertNull(emp(6));
		// 追加eq(deptId,20):累积条件为 status=0 AND dept_id=20
		delete.eq(DmlEmp::getDeptId, 20);
		// 重插id3(同时满足两条件)与id4(仅满足新条件):第二次删除只应命中id3
		exec("insert into dmlcov_emp values (3,'王五',0,3000,20,2)");
		assertEquals(1L, delete.delete(), "累积条件只应删除同时满足新旧条件的行");
		assertNull(emp(3), "同时满足status=0与dept20的行应被删除");
		assertNotNull(emp(4), "仅满足新条件的status=1行不得被删除");
		assertEquals(4L, empCount());
		Map<String, Object> params = delete.getParams();
		assertEquals(0, params.get("p1"), "原条件参数保持p1");
		assertEquals(20, params.get("p2"), "追加条件续号p2");
	}

	@Test
	@DisplayName("复用4j:joinDelete后追加eq再delete,条件累积只删交集行")
	public void testReuseJoinDeleteAppendConditionAccumulates() throws Exception {
		LambdaDelete<DmlEmp> delete = lightDao.lambdaDelete(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId).eq(DmlDept::getDeptName, "市场部");
		assertEquals(2L, delete.delete(), "首次删除市场部两行(id3/id4)");
		delete.eq(DmlEmp::getStatus, 0);
		// 重插两行:第二次删除只应命中市场部且status=0的id3
		exec("insert into dmlcov_emp values (3,'王五',0,3000,20,2)");
		exec("insert into dmlcov_emp values (4,'赵六',1,4000,20,3)");
		assertEquals(1L, delete.delete());
		assertNull(emp(3));
		assertNotNull(emp(4), "市场部status=1行不满足累积条件,应保留");
		assertEquals(5L, empCount());
		Map<String, Object> params = delete.getParams();
		assertEquals("市场部", params.get("p1"));
		assertEquals(0, params.get("p2"), "追加条件续号p2");
	}

	@Test
	@DisplayName("复用5:执行后leftJoin被assembled守卫拒绝,合法复用不受影响")
	public void testReuseJoinAfterExecutionRejectedByAssembledGuard() {
		// 单表update执行后不得再切换join通道
		LambdaUpdate<DmlEmp> update = lightDao.lambdaUpdate(DmlEmp.class)
				.set(DmlEmp::getStatus, 9).eq(DmlEmp::getId, 1);
		assertEquals(1L, update.update());
		assertThrows(DataAccessException.class, () -> update.leftJoin(DmlDept.class));
		// 守卫拒绝后单表通道仍可继续复用
		update.set(DmlEmp::getName, "守卫后");
		assertEquals(1L, update.update());
		assertEquals("守卫后", emp(1).getName());
		// join更新执行后不得再追加join
		LambdaUpdate<DmlEmp> joinUpdate = lightDao.lambdaUpdate(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId).set(DmlEmp::getStatus, 9)
				.eq(DmlDept::getDeptName, "研发部");
		assertEquals(2L, joinUpdate.update());
		assertThrows(DataAccessException.class, () -> joinUpdate.leftJoin(DmlDept.class));
		joinUpdate.set(DmlEmp::getName, "join复用");
		assertEquals(2L, joinUpdate.update(), "join通道追加set的合法复用不受守卫影响");
		assertEquals("join复用", emp(1).getName());
		assertEquals("join复用", emp(2).getName());
		// 单表delete执行后同样不得再切换join通道
		LambdaDelete<DmlEmp> delete = lightDao.lambdaDelete(DmlEmp.class).eq(DmlEmp::getId, 6);
		assertEquals(1L, delete.delete());
		assertThrows(DataAccessException.class, () -> delete.leftJoin(DmlDept.class));
		delete.eq(DmlEmp::getStatus, 0);
		assertEquals(0L, delete.delete(), "id6已删除,追加条件后删除0行");
		assertEquals(5L, empCount());
	}

	@Test
	@DisplayName("复用6:重复执行同一update/delete幂等,SQL文本与参数稳定不重复取号")
	public void testReuseRepeatedExecutionIsIdempotentAndStable() {
		// 单表setExpr重复执行:SQL与参数不变,表达式按当前值重新计算
		LambdaUpdate<DmlEmp> update = lightDao.lambdaUpdate(DmlEmp.class)
				.setExpr(DmlEmp::getLoginCount, "loginCount + 1").eq(DmlEmp::getId, 1);
		assertEquals(1L, update.update());
		assertEquals(1, emp(1).getLoginCount().intValue());
		String sql = update.getSqlSegment();
		Map<String, Object> params = update.getParams();
		assertEquals(1L, update.update());
		assertEquals(2, emp(1).getLoginCount().intValue(), "重复执行按当前值再自增");
		assertEquals(sql, update.getSqlSegment(), "重复执行SQL文本必须稳定");
		assertEquals(params, update.getParams(), "重复执行不得重复取号或撞号");
		// join更新重复执行
		LambdaUpdate<DmlEmp> joinUpdate = lightDao.lambdaUpdate(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId).set(DmlEmp::getStatus, 9)
				.eq(DmlDept::getDeptName, "研发部");
		assertEquals(2L, joinUpdate.update());
		String joinSql = joinUpdate.getSql();
		Map<String, Object> joinParams = joinUpdate.getParams();
		assertEquals(2L, joinUpdate.update());
		assertEquals(joinSql, joinUpdate.getSql(), "join更新重复执行SQL必须稳定");
		assertEquals(joinParams, joinUpdate.getParams(), "join更新重复执行参数必须稳定");
		assertEquals(2, joinParams.size(), "set与where各占一个参数,不得增长");
		// join删除重复执行:第二次0行,SQL与参数仍稳定
		LambdaDelete<DmlEmp> joinDelete = lightDao.lambdaDelete(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId).eq(DmlDept::getDeptName, "市场部");
		assertEquals(2L, joinDelete.delete());
		String deleteSql = joinDelete.getDeleteSqls().get(0);
		Map<String, Object> deleteParams = joinDelete.getParams();
		assertEquals(0L, joinDelete.delete(), "行已删除,重复执行删除0行");
		assertEquals(deleteSql, joinDelete.getDeleteSqls().get(0));
		assertEquals(deleteParams, joinDelete.getParams());
		assertEquals(4L, empCount());
	}

	@Test
	@DisplayName("复用7:matchAll全表更新后追加条件更新,DEFAULT_VALUE兜底参数不残留")
	public void testReuseMatchAllThenConditionalUpdateNoDefaultValueResidue() {
		LambdaUpdate<DmlEmp> update = lightDao.lambdaUpdate(DmlEmp.class)
				.set(DmlEmp::getStatus, 9).matchAll();
		assertEquals(6L, update.update(), "matchAll应更新全表");
		assertEquals(6L, lightDao.lambdaQuery(DmlEmp.class).eq(DmlEmp::getStatus, 9).count());
		// 追加set与条件:范围缩小到1行,兜底注入的DEFAULT_VALUE不得残留在构建器参数中
		update.set(DmlEmp::getStatus, 5).eq(DmlEmp::getId, 1);
		assertEquals(1L, update.update());
		assertEquals(5, emp(1).getStatus().intValue());
		assertEquals(9, emp(2).getStatus().intValue(), "其余行保持首次matchAll的值");
		Map<String, Object> params = update.getParams();
		assertFalse(params.containsKey("DEFAULT_VALUE"),
				"matchAll兜底参数只应注入本次执行的参数副本,不得残留: " + params);
		assertEquals(1, params.size(), "有真实条件后只应有条件参数");
		assertEquals(1, params.get("p1"));
	}

	@Test
	@DisplayName("复用8:setExpr的:name与where外部参数/inSql参数共存不撞号,两通道各执行两次")
	public void testReuseSetExprNamedParamCoexistsWithExternalParams() throws Exception {
		// 单表通道::inc归一为?走内部扩展参数,与inSql外部参数deptId、条件参数p1共存
		Map<String, Object> subParams = new HashMap<>();
		subParams.put("deptId", 10);
		LambdaUpdate<DmlEmp> update = lightDao.lambdaUpdate(DmlEmp.class)
				.setExpr(DmlEmp::getSalary, "salary + :inc", new BigDecimal("100"))
				.inSql(DmlEmp::getId, "select id from dmlcov_emp where dept_id = :deptId", subParams)
				.eq(DmlEmp::getStatus, 1);
		assertEquals(2L, update.update(), "dept10且status=1的id1/id2命中");
		assertEquals(0, new BigDecimal("1100").compareTo(emp(1).getSalary()));
		assertEquals(0, new BigDecimal("2100").compareTo(emp(2).getSalary()));
		assertEquals(0, new BigDecimal("3000").compareTo(emp(3).getSalary()), "dept20行不受影响");
		Map<String, Object> params = update.getParams();
		assertEquals(10, params.get("deptId"), "inSql外部参数应原样保留");
		assertEquals(1, params.get("p1"), "eq条件参数独立取号");
		assertTrue(update.getSetFields().containsKey("salary=salary + ?"),
				":name应归一为?形态: " + update.getSetFields().keySet());
		// 复用再执行:参数不撞号,表达式再+100
		assertEquals(2L, update.update());
		assertEquals(0, new BigDecimal("1200").compareTo(emp(1).getSalary()));
		assertEquals(0, new BigDecimal("2200").compareTo(emp(2).getSalary()));
		assertEquals(params, update.getParams(), "复用执行参数必须稳定");
		// join通道::inc改写为内部:pN,与inSql外部参数deptId、条件参数共存(重置数据隔离单表段)
		resetData();
		Map<String, Object> joinSubParams = new HashMap<>();
		joinSubParams.put("deptId", 20);
		LambdaUpdate<DmlEmp> joinUpdate = lightDao.lambdaUpdate(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId)
				.setExpr(DmlEmp::getSalary, "SALARY + :inc", new BigDecimal("100"))
				.inSql(DmlEmp::getId, "select id from dmlcov_emp where dept_id = :deptId", joinSubParams)
				.eq(DmlDept::getDeptName, "市场部");
		assertEquals(2L, joinUpdate.update());
		assertEquals(0, new BigDecimal("3100").compareTo(emp(3).getSalary()));
		assertEquals(0, new BigDecimal("4100").compareTo(emp(4).getSalary()));
		assertEquals(0, new BigDecimal("1000").compareTo(emp(1).getSalary()), "dept10行不受影响");
		Map<String, Object> joinParams = joinUpdate.getParams();
		assertEquals(new BigDecimal("100"), joinParams.get("p1"), "setExpr的:name应改写为内部p1并绑值");
		assertEquals("市场部", joinParams.get("p2"));
		assertEquals(20, joinParams.get("deptId"), "外部参数不得与内部参数撞号");
		assertEquals(2L, joinUpdate.update(), "join通道复用再执行");
		assertEquals(0, new BigDecimal("3200").compareTo(emp(3).getSalary()));
		assertEquals(0, new BigDecimal("4200").compareTo(emp(4).getSalary()));
		assertEquals(joinParams, joinUpdate.getParams());
	}

	@Test
	@DisplayName("复用+路由:同一构建器先默认库执行,再dataSource(ds2)执行,两库各自落库互不波及")
	public void testReuseBuilderDataSourceRoutingSwitch() {
		// 单表更新:同一构建器第二次执行路由到ds2
		LambdaUpdate<DmlEmp> update = lightDao.lambdaUpdate(DmlEmp.class)
				.set(DmlEmp::getStatus, 9).eq(DmlEmp::getId, 1);
		assertEquals(1L, update.update());
		assertEquals(9, emp(1).getStatus().intValue());
		update.dataSource(dataSource2);
		assertEquals(1L, update.update());
		assertEquals(9, lightDao.lambdaQuery(DmlEmp.class).dataSource(dataSource2)
				.eq(DmlEmp::getId, 1).getOne().getStatus().intValue(), "第二次执行应落到ds2");
		assertEquals(1, emp(2).getStatus().intValue(), "默认库其他行不受影响");
		// join更新:同一构建器切换数据源后仍走EXISTS改写落到ds2
		LambdaUpdate<DmlEmp> joinUpdate = lightDao.lambdaUpdate(DmlEmp.class).innerJoin(DmlDept.class)
				.on(DmlEmp::getDeptId, DmlDept::getDeptId).set(DmlEmp::getStatus, 7)
				.eq(DmlDept::getDeptName, "研发部");
		assertEquals(2L, joinUpdate.update());
		joinUpdate.dataSource(dataSource2);
		assertEquals(2L, joinUpdate.update());
		assertEquals(2L, lightDao.lambdaQuery(DmlEmp.class).dataSource(dataSource2)
				.eq(DmlEmp::getStatus, 7).count(), "ds2应有2行status=7");
		assertEquals(0, lightDao.lambdaQuery(DmlEmp.class).dataSource(dataSource2)
				.eq(DmlEmp::getId, 3).getOne().getStatus().intValue(), "ds2未命中行不变");
		assertEquals(2L, lightDao.lambdaQuery(DmlEmp.class).eq(DmlEmp::getStatus, 7).count());
		// 单表删除:同一构建器切换数据源后只删ds2的行
		LambdaDelete<DmlEmp> delete = lightDao.lambdaDelete(DmlEmp.class).eq(DmlEmp::getId, 6);
		assertEquals(1L, delete.delete());
		assertEquals(5L, empCount());
		delete.dataSource(dataSource2);
		assertEquals(1L, delete.delete());
		assertNull(lightDao.lambdaQuery(DmlEmp.class).dataSource(dataSource2)
				.eq(DmlEmp::getId, 6).getOne(), "ds2的id6应被删除");
		assertEquals(5L, lightDao.lambdaQuery(DmlEmp.class).dataSource(dataSource2).count());
		assertEquals(5L, empCount(), "默认库不得被第二次删除波及");
	}
}
