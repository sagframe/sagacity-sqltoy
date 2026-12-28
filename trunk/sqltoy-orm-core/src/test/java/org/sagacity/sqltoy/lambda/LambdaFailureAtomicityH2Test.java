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
import java.util.List;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.model.Translate;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.lambda.join.JoinCol;

/**
 * @description lambda注册/装配期守卫的失败原子性系统化审计测试(H2内存库,每方法@BeforeEach重置数据)。
 *              方法论「三段式」:①assertThrows触发守卫 ②断言状态不变(数据未改/SQL未变/参数未变/可继续合法操作)
 *              ③恢复(追加合法操作可执行,或重试响亮拒绝且不改数)。
 *              <p>
 *              已原子守卫(回归锁定,预期全绿):registerOn先校验后提交、registerJoin自连接/缺on守卫、
 *              deleteTables多目标/空目标登记前拒绝、with/withRecursive/union自引用与重复名守卫、
 *              fromFast别名命名域守卫、fromCte重复登记、LambdaUpdate单表/join set物化快照回滚(D3/D1)、
 *              setExpr占位符链期守卫、单表条件异实体列响亮拒绝。
 *              <p>
 *              已修复回归:G1 join删除deleteTables登记未join实体——addDeleteClass已加登记期守卫
 *              (已注册join时先校验后写入,2026-12-28),本套件锁定其零残留与可恢复性;
 *              缺口锁定(修复前预期红,修复后应转绿,编号G2~G10):
 *              G2 单表deleteTables残留→delete()装配后守卫抛错,deleteClasses也永久残留;
 *              G3 fromFast的fastInner赋值先于registerFrom,第二次fromFast响亮失败却静默 swapping @fast内层;
 *              G4 select(JoinCol)循环内逐个add,null元素失败时前列已注入selectColumns,部分投影残留;
 *              G5 select(LambdaFn)同族,selectFields部分残留;
 *              G6 select未join实体列登记期不校验,assemble期抛错且selectColumns无回滚;
 *              G7 selectAll(未join实体)登记期不校验,渲染期抛错且selectAllClasses无回滚;
 *              G8 join更新尺寸式trimSetItemsTo无法恢复被removeExistingSet覆盖的旧值,失败批次的合法前缀在重试时静默落库;
 *              G9 translates循环内逐个clone添加,null元素失败时前项残留且无移除API;
 *              G10 deleteTables先于join登记(保留调用顺序的延迟校验路径),目标最终未join时assemble期抛错,
 *              deleteClasses残留无回滚,构建器永久不可用(G1同族的延迟校验分支)。
 * @author zhongxuchen
 */
@DisplayName("lambda注册装配守卫失败原子性审计(H2)")
public class LambdaFailureAtomicityH2Test {

	private static final String URL = "jdbc:h2:mem:lambdaatomic;DB_CLOSE_DELAY=-1";
	private static JdbcDataSource dataSource;
	private static SqlToyContext context;
	private static LightDao lightDao;

	@Entity(tableName = "atomic_emp")
	public static class AtomicEmp implements Serializable {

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

		/**
		 * 非映射属性(无@Column),用于set列映射守卫测试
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

		public String getHelper() {
			return helper;
		}

		public void setHelper(String helper) {
			this.helper = helper;
		}
	}

	@Entity(tableName = "atomic_dept")
	public static class AtomicDept implements Serializable {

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

	@Entity(tableName = "atomic_proj")
	public static class AtomicProj implements Serializable {

		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "PROJ_ID")
		private Integer projId;

		@Column(name = "PROJ_NAME")
		private String projName;

		public Integer getProjId() {
			return projId;
		}

		public void setProjId(Integer projId) {
			this.projId = projId;
		}

		public String getProjName() {
			return projName;
		}

		public void setProjName(String projName) {
			this.projName = projName;
		}
	}

	/**
	 * CTE/@fast派生表消费VO:内层缺省投影输出"列 AS 属性名",H2将未加引号的别名折叠为大写
	 * (deptId→DEPTID),故VO列名按折叠形态映射(参照LambdaCompositionH2Test.CteDeptVO约定),
	 * 使外层缺省投影的别名限定列与派生表输出列对齐
	 */
	@Entity(tableName = "atomic_emp")
	public static class AtomicEmpVO implements Serializable {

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

		@Column(name = "DEPTID")
		private Integer deptId;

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
	}

	@BeforeAll
	public static void init() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists atomic_emp");
			st.execute("drop table if exists atomic_dept");
			st.execute("drop table if exists atomic_proj");
			st.execute("create table atomic_emp (id int primary key, name varchar(50), status int, "
					+ "salary numeric(10,2), dept_id int)");
			st.execute("create table atomic_dept (dept_id int primary key, dept_name varchar(50))");
			st.execute("create table atomic_proj (proj_id int primary key, proj_name varchar(50))");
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
	public void resetData() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("delete from atomic_emp");
			st.execute("delete from atomic_dept");
			st.execute("delete from atomic_proj");
			st.execute("insert into atomic_dept values (10,'研发部')");
			st.execute("insert into atomic_dept values (20,'市场部')");
			st.execute("insert into atomic_dept values (40,'无员工部')");
			st.execute("insert into atomic_emp values (1,'张三',1,1000,10)");
			st.execute("insert into atomic_emp values (2,'李四',1,2000,10)");
			st.execute("insert into atomic_emp values (3,'王五',0,3000,20)");
			st.execute("insert into atomic_emp values (4,'赵六',0,4000,20)");
			st.execute("insert into atomic_emp values (5,'钱七',1,5000,40)");
			st.execute("insert into atomic_emp values (6,'孙八',0,6000,null)");
			st.execute("insert into atomic_proj values (100,'项目A')");
		}
	}

	private AtomicEmp emp(int id) {
		return lightDao.lambdaQuery(AtomicEmp.class).eq(AtomicEmp::getId, id).getOne();
	}

	private AtomicDept dept(int id) {
		return lightDao.lambdaQuery(AtomicDept.class).eq(AtomicDept::getDeptId, id).getOne();
	}

	private long empCount() {
		return lightDao.lambdaQuery(AtomicEmp.class).count();
	}

	private long deptCount() {
		return lightDao.lambdaQuery(AtomicDept.class).count();
	}

	// ==================== 已原子守卫:三段式回归锁定(预期全绿) ====================

	@Test
	@DisplayName("registerOn守卫族(笛卡尔/null元素/未注册实体列)失败零残留,重试正确on可执行")
	@SuppressWarnings({ "rawtypes", "unchecked" })
	public void testRegisterOnGuardFamilyFailureThenRetry() {
		LambdaQuery<AtomicEmp> q = lightDao.lambdaQuery(AtomicEmp.class);
		var joinOn = q.innerJoin(AtomicDept.class);
		// ①笛卡尔守卫:两侧均只引用主表,新join实体未关联
		DataAccessException cartesian = assertThrows(DataAccessException.class,
				() -> joinOn.on(AtomicEmp::getDeptId, AtomicEmp::getId));
		assertTrue(cartesian.getMessage().contains("cartesian"), cartesian.getMessage());
		// ①null元素守卫
		assertThrows(DataAccessException.class, () -> joinOn.on(AtomicEmp::getDeptId, null));
		// ①未注册实体列守卫
		LambdaFn<AtomicProj, Integer> projCol = AtomicProj::getProjId;
		assertThrows(DataAccessException.class, () -> joinOn.on(AtomicEmp::getDeptId, (LambdaFn) projCol));
		// ②③失败零残留:pending未被清除,重试正确on立即恢复,SQL只有一个ON谓词(无坏谓词残留)
		LambdaQuery<AtomicEmp> resumed = joinOn.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		List<AtomicEmp> rows = resumed.eq(AtomicEmp::getStatus, 1).find();
		assertEquals(3, rows.size(), "innerJoin命中status=1的id1/2/5");
		String sql = resumed.getSql();
		assertEquals(sql.indexOf(" ON "), sql.lastIndexOf(" ON "), "失败尝试不得残留OnStep: " + sql);
	}

	@Test
	@DisplayName("registerJoin自连接失败不污染join结构,改join异实体可恢复")
	public void testRegisterJoinSelfJoinFailureRecovery() {
		LambdaQuery<AtomicEmp> q = lightDao.lambdaQuery(AtomicEmp.class);
		// ①自连接守卫:结果类型已隐式注册为主表
		DataAccessException self = assertThrows(DataAccessException.class, () -> q.innerJoin(AtomicEmp.class));
		assertTrue(self.getMessage().contains("Self-join"), self.getMessage());
		// ②③无JoinStep/pending残留:合法join+on正常执行
		var joinOn = q.innerJoin(AtomicDept.class);
		LambdaQuery<AtomicEmp> resumed = joinOn.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		assertEquals(5, resumed.find().size(), "innerJoin排除无部门的id6");
	}

	@Test
	@DisplayName("缺on时追加新join被拒,前一join保持pending,补on可恢复")
	public void testRegisterJoinMissingOnBlocksSecondJoin() {
		LambdaQuery<AtomicEmp> q = lightDao.lambdaQuery(AtomicEmp.class);
		var joinOn = q.innerJoin(AtomicDept.class);
		// ①前一join缺on,追加新join响亮拒绝
		DataAccessException error = assertThrows(DataAccessException.class, () -> q.innerJoin(AtomicProj.class));
		assertTrue(error.getMessage().contains("missing on"), error.getMessage());
		// ②③Proj未注册、pending仍是Dept:补on后正常执行
		LambdaQuery<AtomicEmp> resumed = joinOn.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		assertEquals(5, resumed.find().size());
	}

	@Test
	@DisplayName("assemble期缺on校验失败后,on不受装配锁限制仍可补关联恢复执行")
	public void testAssembleMissingOnFailureThenOnRecovery() {
		LambdaQuery<AtomicEmp> q = lightDao.lambdaQuery(AtomicEmp.class);
		var joinOn = q.innerJoin(AtomicDept.class);
		q.eq(AtomicEmp::getStatus, 1);
		// ①装配期缺on守卫
		DataAccessException error = assertThrows(DataAccessException.class, q::find);
		assertTrue(error.getMessage().contains("without on"), error.getMessage());
		// ②③条件未落库、join结构可补全:registerOn不检查assembled,补on后重试成功
		joinOn.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		assertEquals(3, q.find().size());
	}

	@Test
	@DisplayName("deleteTables空目标/同时多目标/追加多目标均在写入前拒绝,既有合法登记不受影响")
	public void testDeleteTablesMultiTargetAndNullAtomic() {
		LambdaDelete<AtomicEmp> d = lightDao.lambdaDelete(AtomicEmp.class).innerJoin(AtomicDept.class)
				.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		// ①空目标:写入前拒绝
		assertThrows(DataAccessException.class, () -> d.deleteTables(new Class<?>[] { null }));
		// ①同时多目标:写入前拒绝,零残留
		assertThrows(DataAccessException.class, () -> d.deleteTables(AtomicEmp.class, AtomicDept.class));
		// ②合法单目标登记成功
		d.deleteTables(AtomicEmp.class);
		// ①追加第二目标:拒绝且不改动既有登记
		assertThrows(DataAccessException.class, () -> d.deleteTables(AtomicDept.class));
		// ③首个合法目标仍可执行:status=0命中id3/4(id6无部门innerJoin不命中)
		d.eq(AtomicEmp::getStatus, 0);
		assertEquals(2L, d.delete());
		assertEquals(4L, empCount());
		assertEquals(3L, deptCount(), "删除目标为员工表,部门不受波及");
	}

	@Test
	@DisplayName("with重复名(大小写不敏感)/自引用/null内层失败零残留,CTE组合仍可恢复")
	public void testWithDuplicateNameAndSelfReferenceAtomic() {
		LambdaQuery<AtomicEmpVO> q = lightDao.lambdaQuery(AtomicEmpVO.class);
		LambdaQuery<AtomicEmp> inner = lightDao.lambdaQuery(AtomicEmp.class).eq(AtomicEmp::getStatus, 1);
		q.with("t", inner);
		// ①重复名(大小写不敏感)/自引用/null内层:全部在forceJoinChannel/composed/ctes.add之前拒绝
		assertThrows(DataAccessException.class, () -> q.with("T", lightDao.lambdaQuery(AtomicEmp.class)));
		assertThrows(DataAccessException.class, () -> q.with("u", q));
		assertThrows(DataAccessException.class, () -> q.with("v", null));
		// ②③ctes仍只有t:fromCte消费正常,SQL不含被拒绝的CTE
		q.fromCte("t");
		List<AtomicEmpVO> rows = q.find();
		assertEquals(3, rows.size());
		String sql = q.getSql();
		assertTrue(sql.startsWith("WITH t AS"), sql);
		assertFalse(sql.contains(", u AS"), sql);
		assertFalse(sql.contains(", v AS"), sql);
	}

	@Test
	@DisplayName("withRecursive非法列名在强制通道前拒绝,构建器保持单表形态可继续查询")
	public void testWithRecursiveInvalidColumnAtomic() {
		LambdaQuery<AtomicEmp> q = lightDao.lambdaQuery(AtomicEmp.class).eq(AtomicEmp::getStatus, 1);
		LambdaQuery<AtomicEmp> anchor = lightDao.lambdaQuery(AtomicEmp.class).eq(AtomicEmp::getId, 1);
		// ①列清单标识符守卫:先于forceJoinChannel/composed
		assertThrows(DataAccessException.class, () -> q.withRecursive("r", anchor, "id", "bad-col"));
		// ②外层与内层均未被强制切通道
		assertFalse(q.isComposed(), "失败的withRecursive不得置composed");
		assertFalse(anchor.isJoinMode(), "失败的withRecursive不得强制内层join通道");
		// ③单表查询照常
		assertEquals(3, q.find().size());
	}

	@Test
	@DisplayName("union自引用/null分支失败零残留,不强制切通道,合法union可恢复")
	public void testUnionSelfReferenceAtomic() {
		LambdaQuery<AtomicEmp> q = lightDao.lambdaQuery(AtomicEmp.class).eq(AtomicEmp::getStatus, 1);
		// ①自引用/null:先于forceJoinChannel/unions.add/composed
		assertThrows(DataAccessException.class, () -> q.union(q));
		assertThrows(DataAccessException.class, () -> q.unionAll(null));
		// ②通道与组合标记未被污染
		assertFalse(q.isComposed());
		assertFalse(q.isJoinMode());
		// ③合法union恢复执行:status1(3)+status0(3)=6
		LambdaQuery<AtomicEmp> other = lightDao.lambdaQuery(AtomicEmp.class).eq(AtomicEmp::getStatus, 0);
		q.unionAll(other);
		assertEquals(6, q.find().size());
	}

	@Test
	@DisplayName("fromFast别名守卫族(sqN/sqd/非法标识符/自引用/null)失败零残留,合法fromFast可恢复")
	public void testFromFastAliasGuardsAtomic() {
		LambdaQuery<AtomicEmp> inner = lightDao.lambdaQuery(AtomicEmp.class).eq(AtomicEmp::getStatus, 1);
		LambdaQuery<AtomicEmpVO> q = lightDao.lambdaQuery(AtomicEmpVO.class);
		// ①别名命名域/标识符/自引用/null守卫:全部在fastInner赋值与forceJoinChannel之前
		assertThrows(DataAccessException.class, () -> q.fromFast(inner, "sq1"));
		assertThrows(DataAccessException.class, () -> q.fromFast(inner, "SQD"));
		assertThrows(DataAccessException.class, () -> q.fromFast(inner, "bad alias"));
		assertThrows(DataAccessException.class, () -> q.fromFast(q, "f"));
		assertThrows(DataAccessException.class, () -> q.fromFast(null, "f"));
		// ②外层未组合、内层未被强制切通道
		assertFalse(q.isComposed());
		assertFalse(inner.isJoinMode(), "被拒绝的fromFast不得强制内层join通道");
		// ③合法fromFast恢复:@fast内层为status=1的3行
		q.fromFast(inner, "f1");
		List<AtomicEmpVO> rows = q.find();
		assertEquals(3, rows.size());
		assertTrue(rows.stream().allMatch(e -> e.getStatus() == 1));
	}

	@Test
	@DisplayName("fromCte重复登记在setFromRawSource前拒绝,FROM源保持首个CTE")
	public void testFromCteSecondCallAtomic() {
		LambdaQuery<AtomicEmp> inner = lightDao.lambdaQuery(AtomicEmp.class).eq(AtomicEmp::getStatus, 1);
		LambdaQuery<AtomicEmpVO> q = lightDao.lambdaQuery(AtomicEmpVO.class).with("t", inner).fromCte("t");
		// ①from已登记:第二次fromCte在registerFrom处拒绝,未触碰fromRawSource/composed
		assertThrows(DataAccessException.class, () -> q.fromCte("t2"));
		// ②③FROM源仍为t,查询正常
		List<AtomicEmpVO> rows = q.find();
		assertEquals(3, rows.size());
		String sql = q.getSql();
		assertTrue(sql.contains("FROM t "), sql);
		assertFalse(sql.contains("t2"), sql);
	}

	@Test
	@DisplayName("单表set异实体列装配期拒绝,重试响亮拒绝不改数,追加合法set可恢复")
	@SuppressWarnings({ "rawtypes", "unchecked" })
	public void testSingleTableSetForeignColumnRecovery() {
		LambdaUpdate<AtomicEmp> u = lightDao.lambdaUpdate(AtomicEmp.class);
		LambdaFn<AtomicDept, String> deptCol = AtomicDept::getDeptName;
		u.set((LambdaFn) deptCol, "x");
		u.eq(AtomicEmp::getId, 1);
		// ①set列必须属于更新实体
		DataAccessException error = assertThrows(DataAccessException.class, u::update);
		assertTrue(error.getMessage().contains("must belong to the update entity"), error.getMessage());
		// ②无任何落库
		assertEquals("张三", emp(1).getName());
		assertEquals(1, emp(1).getStatus().intValue());
		// ③重试:setOps已清空+setFields已回滚→无set响亮拒绝,不得静默应用非法op
		DataAccessException retry = assertThrows(DataAccessException.class, u::update);
		assertTrue(retry.getMessage().contains("at least one field"), retry.getMessage());
		assertEquals(6L, empCount());
		// ③追加合法set恢复执行
		u.set(AtomicEmp::getStatus, 9);
		assertEquals(1L, u.update());
		assertEquals(9, emp(1).getStatus().intValue());
	}

	@Test
	@DisplayName("join set非@Column属性装配失败回滚setItems,不改数且追加合法set可恢复")
	public void testJoinSetUnmappedPropertyRecovery() {
		LambdaUpdate<AtomicEmp> u = lightDao.lambdaUpdate(AtomicEmp.class).innerJoin(AtomicDept.class)
				.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		u.set(AtomicEmp::getHelper, "x");
		u.eq(AtomicEmp::getId, 1);
		// ①装配期列映射守卫
		DataAccessException error = assertThrows(DataAccessException.class, u::update);
		assertTrue(error.getMessage().contains("not a mapped database column"), error.getMessage());
		// ②数据未改
		assertEquals("张三", emp(1).getName());
		assertEquals(1, emp(1).getStatus().intValue());
		assertEquals(0, new BigDecimal("1000").compareTo(emp(1).getSalary()));
		// ③非法SetItem已回滚,追加合法主表set恢复执行
		u.set(AtomicEmp::getStatus, 9);
		assertEquals(1L, u.update());
		assertEquals(9, emp(1).getStatus().intValue());
	}

	@Test
	@DisplayName("join setExpr设从表列装配失败回滚setItems,不改数且追加合法set可恢复")
	@SuppressWarnings({ "rawtypes", "unchecked" })
	public void testJoinSetExprForeignColumnRollbackRecovery() {
		LambdaUpdate<AtomicEmp> u = lightDao.lambdaUpdate(AtomicEmp.class).innerJoin(AtomicDept.class)
				.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		LambdaFn<AtomicDept, String> deptCol = AtomicDept::getDeptName;
		u.setExpr((LambdaFn) deptCol, "dept_name || ?", "x");
		u.eq(AtomicEmp::getId, 1);
		// ①单目标join更新只能set主表列
		DataAccessException error = assertThrows(DataAccessException.class, u::update);
		assertTrue(error.getMessage().contains("can only set columns of the target entity"), error.getMessage());
		// ②从表与主表数据均未改
		assertEquals("研发部", dept(10).getDeptName());
		assertEquals(1, emp(1).getStatus().intValue());
		// ③非法SetItem已回滚,追加合法set恢复执行
		u.set(AtomicEmp::getStatus, 9);
		assertEquals(1L, u.update());
		assertEquals(9, emp(1).getStatus().intValue());
	}

	@Test
	@DisplayName("setExpr占位符守卫族链期拒绝零残留,单表与join均可追加合法操作恢复")
	public void testSetExprPlaceholderGuardsAtomicSingleAndJoin() {
		LambdaUpdate<AtomicEmp> u = lightDao.lambdaUpdate(AtomicEmp.class).eq(AtomicEmp::getId, 1);
		// ①守卫族:两个?/两个:name/?与:name混用/占位符无值/有值无占位符/字面量'?'/内部参数名
		assertThrows(DataAccessException.class,
				() -> u.setExpr(AtomicEmp::getSalary, "salary + ? + ?", BigDecimal.ONE));
		assertThrows(DataAccessException.class,
				() -> u.setExpr(AtomicEmp::getSalary, "salary + :a + :b", BigDecimal.ONE));
		assertThrows(DataAccessException.class,
				() -> u.setExpr(AtomicEmp::getSalary, "salary + ? + :x", BigDecimal.ONE));
		assertThrows(DataAccessException.class, () -> u.setExpr(AtomicEmp::getSalary, "salary + ?", null));
		assertThrows(DataAccessException.class,
				() -> u.setExpr(AtomicEmp::getSalary, "salary + 1", BigDecimal.ONE));
		assertThrows(DataAccessException.class,
				() -> u.setExpr(AtomicEmp::getName, "replace(name, '?', '')", "x"));
		assertThrows(DataAccessException.class,
				() -> u.setExpr(AtomicEmp::getSalary, "salary + :p1", BigDecimal.ONE));
		// ②③链期拒绝不记录setOp:合法set正常执行,salary未被任何失败表达式触碰
		u.set(AtomicEmp::getStatus, 9);
		assertEquals(1L, u.update());
		assertEquals(9, emp(1).getStatus().intValue());
		assertEquals(0, new BigDecimal("1000").compareTo(emp(1).getSalary()));
		// join通道同口径:守卫失败零残留,合法setExpr恢复执行
		LambdaUpdate<AtomicEmp> uj = lightDao.lambdaUpdate(AtomicEmp.class).innerJoin(AtomicDept.class)
				.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		assertThrows(DataAccessException.class,
				() -> uj.setExpr(AtomicEmp::getSalary, "salary + ? + ?", BigDecimal.ONE));
		uj.setExpr(AtomicEmp::getSalary, "salary + ?", new BigDecimal("100")).eq(AtomicEmp::getId, 1);
		assertEquals(1L, uj.update());
		assertEquals(0, new BigDecimal("1100").compareTo(emp(1).getSalary()));
	}

	@Test
	@DisplayName("单表条件引用异实体列:装配失败不改数,重试持续响亮拒绝")
	@SuppressWarnings({ "rawtypes", "unchecked" })
	public void testForeignConditionColumnLoudRetryNoDataChange() {
		LambdaUpdate<AtomicEmp> u = lightDao.lambdaUpdate(AtomicEmp.class).set(AtomicEmp::getStatus, 9);
		LambdaFn<AtomicDept, Integer> deptIdCol = AtomicDept::getDeptId;
		u.eq((LambdaFn) deptIdCol, 10);
		// ①单表条件字段必须属于查询实体
		assertThrows(DataAccessException.class, u::update);
		// ②无任何落库
		assertEquals(6L, empCount());
		assertEquals(1, emp(1).getStatus().intValue());
		// ③重试响亮拒绝且不改数(非法条件组装器不可移除,不得静默放行)
		assertThrows(DataAccessException.class, u::update);
		assertEquals(6L, empCount());
		assertEquals(1, emp(1).getStatus().intValue());
	}

	// ==================== 已修复回归与缺口锁定(G2~G10修复前预期红,修复后应转绿) ====================

	@Test
	@DisplayName("已修复回归G1:join删除deleteTables未join实体登记期拒绝零残留,重试合法目标可恢复")
	public void testDeleteTablesUnjoinedJoinDeleteRecovery() {
		LambdaDelete<AtomicEmp> d = lightDao.lambdaDelete(AtomicEmp.class).innerJoin(AtomicDept.class)
				.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		d.eq(AtomicEmp::getStatus, 0);
		// ①未参与join的实体:登记期守卫拒绝(addDeleteClass已注册join时先校验后写入,2026-12-28修复)
		assertThrows(DataAccessException.class, () -> {
			d.deleteTables(AtomicProj.class);
			d.delete();
		});
		// ②拒绝不得改数
		assertEquals(6L, empCount());
		assertEquals(3L, deptCount());
		// ③恢复:失败登记零残留,重试合法目标(已join从表)可执行
		d.deleteTables(AtomicDept.class);
		assertEquals(1L, d.delete(), "status=0命中id3/4同属dept20,删除该部门一次");
		assertNull(dept(20));
		assertEquals(6L, empCount(), "删除目标为从表,员工不受波及");
		assertEquals(2L, deptCount());
	}

	@Test
	@DisplayName("缺口G2:单表deleteTables失败后必须可恢复(当前deleteClasses残留致单表删除永久被拒)")
	public void testDeleteTablesSingleTableRecovery() {
		LambdaDelete<AtomicEmp> d = lightDao.lambdaDelete(AtomicEmp.class).eq(AtomicEmp::getId, 6);
		// ①单表删除不支持deleteTables:登记期或执行期必须响亮拒绝
		assertThrows(DataAccessException.class, () -> {
			d.deleteTables(AtomicDept.class);
			d.delete();
		});
		// ②拒绝不得改数
		assertEquals(6L, empCount());
		// ③恢复:失败登记不得残留,同一构建器撤回deleteTables意图后单表删除仍可用。
		// 当前实现:delete()在assemble之后才校验deleteClasses,残留无移除API→重试恒抛
		assertEquals(1L, d.delete());
		assertFalse(lightDao.lambdaQuery(AtomicEmp.class).eq(AtomicEmp::getId, 6).exists());
		assertEquals(5L, empCount());
	}

	@Test
	@DisplayName("缺口G10:deleteTables先于join登记未join实体,装配失败必须回滚(当前deleteClasses残留致永久不可用)")
	public void testDeleteTablesBeforeJoinUnjoinedRecovery() {
		LambdaDelete<AtomicEmp> d = lightDao.lambdaDelete(AtomicEmp.class);
		// 保留deleteTables先于join的调用顺序:登记期尚无join,延迟到装配校验
		d.deleteTables(AtomicProj.class);
		d.innerJoin(AtomicDept.class).on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		d.eq(AtomicEmp::getStatus, 0);
		// ①目标最终未参与join:装配期响亮拒绝
		assertThrows(DataAccessException.class, d::delete);
		// ②拒绝不得改数
		assertEquals(6L, empCount());
		assertEquals(3L, deptCount());
		// ③恢复:装配失败须回滚非法目标,重试合法目标可执行。
		// 当前实现:assemble期requireJoined抛错无回滚→deleteTables(Dept)触发{Proj,Dept}多目标误拒,构建器永久不可用
		d.deleteTables(AtomicDept.class);
		assertEquals(1L, d.delete());
		assertNull(dept(20));
		assertEquals(6L, empCount());
		assertEquals(2L, deptCount());
	}

	@Test
	@DisplayName("缺口G3:第二次fromFast响亮失败不得静默替换@fast内层(当前fastInner赋值先于registerFrom)")
	public void testFromFastSecondCallSwapsInnerResidue() {
		LambdaQuery<AtomicEmp> inner1 = LambdaQuery.create(AtomicEmp.class).bind(lightDao)
				.eq(AtomicEmp::getStatus, 1);
		LambdaQuery<AtomicEmp> inner2 = LambdaQuery.create(AtomicEmp.class).bind(lightDao)
				.eq(AtomicEmp::getStatus, 0);
		LambdaQuery<AtomicEmpVO> q = lightDao.lambdaQuery(AtomicEmpVO.class);
		q.fromFast(inner1, "f1");
		// ①from已登记:第二次fromFast在registerFrom处响亮拒绝
		assertThrows(DataAccessException.class, () -> q.fromFast(inner2, "f2"));
		// ②失败不得触碰任何状态:inner2未被强制切通道,fastInner应仍为inner1。
		// 当前实现:this.fastInner=inner先于registerFrom执行→内层被静默替换
		assertFalse(inner2.isJoinMode(), "失败的fromFast不得强制inner2走join通道");
		List<AtomicEmpVO> rows = q.find();
		assertEquals(3, rows.size());
		assertTrue(rows.stream().allMatch(e -> e.getStatus() == 1),
				"重试必须仍渲染inner1(status=1),不得静默改用失败批次的inner2(status=0)");
	}

	@Test
	@DisplayName("缺口G4:select(JoinCol)含null元素失败不得残留部分投影(当前循环内先add后校验)")
	public void testSelectJoinColNullPartialResidue() {
		LambdaQuery<AtomicEmp> q = lightDao.lambdaQuery(AtomicEmp.class).innerJoin(AtomicDept.class)
				.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		// ①null元素守卫
		assertThrows(DataAccessException.class, () -> q.select(JoinCol.of(AtomicEmp::getName), null));
		// ②③失败登记零残留:缺省全字段投影仍可完整映射。
		// 当前实现:首列已注入selectColumns→SELECT只剩name,salary等属性静默落空
		List<AtomicEmp> rows = q.eq(AtomicEmp::getId, 1).find();
		assertEquals(1, rows.size());
		assertEquals("张三", rows.get(0).getName());
		assertNotNull(rows.get(0).getSalary(), "失败的select不得残留部分投影");
		assertNotNull(rows.get(0).getDeptId(), "失败的select不得残留部分投影");
	}

	@Test
	@DisplayName("缺口G5:select(LambdaFn)含null元素失败不得残留部分投影(当前循环内先add后校验)")
	public void testSelectLambdaFnNullPartialResidue() {
		LambdaQuery<AtomicEmp> q = lightDao.lambdaQuery(AtomicEmp.class);
		// ①null元素守卫
		assertThrows(DataAccessException.class, () -> q.select(AtomicEmp::getName, null));
		// ②失败登记零残留:selectFields应为空。当前实现:首列已add→残留[name]
		assertEquals(0, q.getSelectFields().size(), "失败的select不得残留部分查询列");
		// ③缺省全字段查询仍可完整映射
		List<AtomicEmp> rows = q.eq(AtomicEmp::getId, 1).find();
		assertEquals(1, rows.size());
		assertNotNull(rows.get(0).getSalary(), "失败的select不得残留部分投影");
	}

	@Test
	@DisplayName("缺口G6:select未join实体列装配失败必须回滚(当前selectColumns残留致构建器永久不可用)")
	public void testSelectUnjoinedColumnAssembleNoRollback() {
		LambdaQuery<AtomicEmp> q = lightDao.lambdaQuery(AtomicEmp.class).leftJoin(AtomicDept.class)
				.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		// ①未join实体列:登记期或装配期必须响亮拒绝
		assertThrows(DataAccessException.class, () -> {
			q.select(JoinCol.of(AtomicProj::getProjName));
			q.find();
		});
		// ②③失败登记零残留:缺省投影查询仍可用。
		// 当前实现:addSelectColumn不校验,assemble期requireJoined抛错且selectColumns无回滚API,
		// markAssembled已置位亦锁死补join恢复路径→重试恒抛
		assertEquals(6, q.find().size(), "leftJoin保留无部门的id6");
	}

	@Test
	@DisplayName("缺口G7:selectAll未join实体渲染失败必须回滚(当前selectAllClasses残留致构建器永久不可用)")
	public void testSelectAllUnjoinedRenderNoRollback() {
		LambdaQuery<AtomicEmp> q = lightDao.lambdaQuery(AtomicEmp.class).leftJoin(AtomicDept.class)
				.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		// ①未join实体selectAll:登记期或渲染期必须响亮拒绝
		assertThrows(DataAccessException.class, () -> {
			q.selectAll(AtomicProj.class);
			q.find();
		});
		// ②③失败登记零残留:缺省投影查询仍可用。
		// 当前实现:markSelectAll(Class)不校验,渲染期requireJoined抛错且selectAllClasses无移除API→重试恒抛
		assertEquals(6, q.find().size());
	}

	@Test
	@DisplayName("缺口G8:join更新失败批次覆盖既有set后,尺寸式回滚不得让失败批次值在重试时静默落库")
	@SuppressWarnings({ "rawtypes", "unchecked" })
	public void testJoinSetOverwriteTrimLosesSnapshot() {
		LambdaUpdate<AtomicEmp> u = lightDao.lambdaUpdate(AtomicEmp.class).innerJoin(AtomicDept.class)
				.on(AtomicEmp::getDeptId, AtomicDept::getDeptId);
		u.set(AtomicEmp::getStatus, 2).eq(AtomicEmp::getId, 1);
		assertEquals(1L, u.update(), "首批合法更新落库status=2");
		assertEquals(2, emp(1).getStatus().intValue());
		// 失败批次:覆盖同列status=9 + 非法从表列
		u.set(AtomicEmp::getStatus, 9);
		LambdaFn<AtomicDept, String> deptCol = AtomicDept::getDeptName;
		u.set((LambdaFn) deptCol, "x");
		// ①装配期从表列守卫拒绝
		assertThrows(DataAccessException.class, u::update);
		assertEquals("研发部", dept(10).getDeptName(), "非法从表set不得落库");
		// ②重试不得静默应用失败批次的值:恢复失败前快照(status=2)重执行或响亮拒绝均可,但数据不得变成9。
		// 当前实现:addSetColumn的removeExistingSet已删除旧status=2项,trimSetItemsTo按尺寸回滚
		// 只移除非法项、留下失败批次的status=9→重试静默落库9
		try {
			u.update();
		} catch (DataAccessException loudRetry) {
			// 响亮拒绝亦属合法恢复形态
		}
		assertEquals(2, emp(1).getStatus().intValue(), "失败批次的status=9不得在重试时静默生效");
		// ③追加合法set恢复执行
		u.set(AtomicEmp::getStatus, 5);
		assertEquals(1L, u.update());
		assertEquals(5, emp(1).getStatus().intValue());
	}

	@Test
	@DisplayName("缺口G9:translates含null元素失败不得残留部分翻译(当前循环内先clone添加后校验)")
	public void testTranslatesPartialResidue() {
		LambdaQuery<AtomicEmp> q = lightDao.lambdaQuery(AtomicEmp.class);
		Translate valid = new Translate("atomicDict").setColumn("status");
		// ①null元素守卫
		assertThrows(DataAccessException.class, () -> q.translates(valid, null));
		// ②失败登记零残留:translates应为空。当前实现:首项已clone添加→残留1项且无移除API
		assertEquals(0, q.getTranslates().size(), "失败的translates不得残留部分翻译定义");
		// ③无翻译的常规查询仍可执行
		assertEquals(6, q.find().size());
	}
}
