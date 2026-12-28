package org.sagacity.sqltoy.lambda;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import javax.sql.DataSource;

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
import org.sagacity.sqltoy.lambda.join.ExcludeCols;
import org.sagacity.sqltoy.lambda.join.JoinCol;
import org.sagacity.sqltoy.model.Page;

/**
 * @description lambda构建器复用残留 + 单表/join双通道parity系统化测试(H2内存库,@BeforeEach重置):
 *              与LambdaQueryTerminalReuseH2Test/LambdaDmlCoverageReuseH2Test/LambdaCrossReuseResidueH2Test/
 *              LambdaFullCoverageH2Test/LambdaCacheTranslateH2Test/LambdaDefectRegressionTest互补,只补其未覆盖的
 *              复用序列与双通道对照,不重复其用例。
 *              <p>
 *              A 复用矩阵:执行后追加or/in/like/nested条件、追加select(LambdaFn)、追加orderBy、
 *              切换strict()/typeCheck()/valueFilter()、notIn空数组、selectAll(ExcludeCols)追加,
 *              断言参数pN续号不撞号、SQL/参数快照稳定、结果正确、无limit/投影残留。
 *              B 双通道parity:distinct+count口径、count不携带翻译、setExpr字面量:name掩码、
 *              countSql单表拒绝/join承载、dataSource扩展终端路由、根级orderBy更新删除守卫时序对照。
 *              C 跨终端长链:max→findColumns→sum→find→count→exists→getOne(单表)与
 *              max→find→count→exists→getOne(join),findPage→find→findTop→findRandom→getFirst无limit残留。
 *              D 疑似缺陷探针(预期失败,暴露缺陷,详见回报):where条件装配失败无回滚致重试重复追加片段;
 *              单表更新根级orderBy首次装配守卫漏判(守卫先于assembler消费)。
 * @author zhongxuchen
 */
@DisplayName("lambda复用残留与单表join双通道parity系统化测试")
public class LambdaReuseParityH2Test {

	private static final String URL = "jdbc:h2:mem:lambdaparity;DB_CLOSE_DELAY=-1";

	/**
	 * 第二库:同名表不同数据,验证dataSource在两次执行间切换的扩展终端路由
	 */
	private static final String URL2 = "jdbc:h2:mem:lambdaparity2;DB_CLOSE_DELAY=-1";

	private static JdbcDataSource dataSource;
	private static DataSource secondDataSource;
	private static SqlToyContext context;
	private static LightDao lightDao;

	@Entity(tableName = "parity_emp")
	public static class ParityEmp implements Serializable {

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
		 * 非映射属性(无@Column),供列守卫对照
		 */
		private String helper;

		/**
		 * 非表字段:仅承接缓存翻译结果
		 */
		private String statusName;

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

		public String getStatusName() {
			return statusName;
		}

		public void setStatusName(String statusName) {
			this.statusName = statusName;
		}
	}

	@Entity(tableName = "parity_dept")
	public static class ParityDept implements Serializable {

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

	/**
	 * join投影结果VO:字段与员工实体不同,验证别名→属性映射
	 */
	public static class EmpDeptVO implements Serializable {

		private static final long serialVersionUID = 1L;

		private String empName;
		private String deptName;
		private BigDecimal salary;

		public String getEmpName() {
			return empName;
		}

		public void setEmpName(String empName) {
			this.empName = empName;
		}

		public String getDeptName() {
			return deptName;
		}

		public void setDeptName(String deptName) {
			this.deptName = deptName;
		}

		public BigDecimal getSalary() {
			return salary;
		}

		public void setSalary(BigDecimal salary) {
			this.salary = salary;
		}
	}

	@BeforeAll
	public static void init() throws Exception {
		createSchema(URL);
		createSchema(URL2);
		dataSource = new JdbcDataSource();
		dataSource.setURL(URL);
		dataSource.setUser("sa");
		JdbcDataSource second = new JdbcDataSource();
		second.setURL(URL2);
		second.setUser("sa");
		secondDataSource = second;
		context = new SqlToyContext();
		context.setDefaultDataSource(dataSource);
		context.setTranslateConfig("classpath:translate/lambda-cache-translate.xml");
		context.initialize();
		HashMap<String, Object[]> status = new HashMap<>();
		status.put("1", new Object[] { "1", "在职" });
		status.put("0", new Object[] { "0", "离职" });
		context.getTranslateManager().putCacheData("dict_staff_status", null, status);
		lightDao = new DefaultLightDaoImpl(context);
	}

	private static void createSchema(String url) throws Exception {
		try (Connection conn = DriverManager.getConnection(url, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists parity_emp");
			st.execute("drop table if exists parity_dept");
			st.execute("create table parity_emp (id int primary key, name varchar(50), status int, "
					+ "salary numeric(10,2), dept_id int, login_count int)");
			st.execute("create table parity_dept (dept_id int primary key, dept_name varchar(50))");
		}
	}

	@BeforeEach
	public void resetData() throws Exception {
		resetDb(URL);
		resetDb(URL2);
	}

	private static void resetDb(String url) throws Exception {
		try (Connection conn = DriverManager.getConnection(url, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("delete from parity_emp");
			st.execute("delete from parity_dept");
			st.execute("insert into parity_dept values (10,'研发部')");
			st.execute("insert into parity_dept values (20,'市场部')");
			st.execute("insert into parity_dept values (30,'人事部')");
			if (URL.equals(url)) {
				// 主库6行:status=1四条(1,2,4,6);赵六salary为null;周八deptId为null
				st.execute("insert into parity_emp values (1,'张三',1,1000,10,0)");
				st.execute("insert into parity_emp values (2,'李四',1,2000,10,1)");
				st.execute("insert into parity_emp values (3,'王五',0,3000,20,2)");
				st.execute("insert into parity_emp values (4,'赵六',1,null,20,3)");
				st.execute("insert into parity_emp values (5,'孙七',0,5000,30,4)");
				st.execute("insert into parity_emp values (6,'周八',1,6000,null,5)");
			} else {
				// 第二库:status=1两条,与主库可区分
				st.execute("insert into parity_emp values (101,'二号甲',1,111,10,0)");
				st.execute("insert into parity_emp values (102,'二号乙',1,222,10,1)");
			}
		}
	}

	private ParityEmp emp(int id) {
		return lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getId, id).getOne();
	}

	private static List<Integer> ids(List<ParityEmp> rows) {
		return rows.stream().map(ParityEmp::getId).sorted().collect(Collectors.toList());
	}

	private static String norm(String sql) {
		return sql == null ? "" : sql.replaceAll("\\s+", " ").trim();
	}

	private static int count(String text, String sub) {
		int c = 0;
		int i = 0;
		while ((i = text.indexOf(sub, i)) >= 0) {
			c++;
			i += sub.length();
		}
		return c;
	}

	// ==================== A 复用矩阵:条件追加 ====================

	@Test
	@DisplayName("复用A1-单表find后追加or再find:OR正确串联、参数续号、快照稳定")
	public void reuseAppendOrSingle() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getStatus, 1);
		assertEquals(Arrays.asList(1, 2, 4, 6), ids(q.find()));
		// 执行后追加 or() + eq:status=1 OR status=0 → 全量6行
		q.or().eq(ParityEmp::getStatus, 0);
		assertEquals(6, q.find().size());
		Map<String, Object> params = q.getParams();
		assertEquals(1, params.get("p1"));
		assertEquals(0, params.get("p2"), "追加条件续号p2不撞号");
		String sql1 = norm(q.getSql());
		q.find();
		assertEquals(sql1, norm(q.getSql()), "重复执行SQL快照稳定");
		assertEquals(params, q.getParams(), "重复执行参数快照稳定");
		assertTrue(sql1.contains(" OR "), sql1);
	}

	@Test
	@DisplayName("复用A2-单表find后追加in/like再find:条件累积范围正确缩小")
	public void reuseAppendInLikeSingle() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getStatus, 1);
		assertEquals(4, q.find().size());
		q.in(ParityEmp::getId, Arrays.asList(1, 2, 4));
		assertEquals(Arrays.asList(1, 2, 4), ids(q.find()));
		q.like(ParityEmp::getName, "张");
		assertEquals(Arrays.asList(1), ids(q.find()));
		Map<String, Object> params = q.getParams();
		assertEquals(1, params.get("p1"));
		assertEquals(Arrays.asList(1, 2, 4), params.get("p2"));
		assertEquals("%张%", params.get("p3"), "like值补通配符且续号p3");
		assertEquals(3, params.size());
	}

	@Test
	@DisplayName("复用A3-单表find后追加nested再find:嵌套共享paramSeq续号不撞号")
	public void reuseAppendNestedParamSequenceSingle() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getStatus, 1);
		assertEquals(4, q.find().size());
		// 执行后追加嵌套分组:status=1 AND (dept=10 OR dept=20)
		q.nested(n -> n.eq(ParityEmp::getDeptId, 10).or().eq(ParityEmp::getDeptId, 20));
		assertEquals(Arrays.asList(1, 2, 4), ids(q.find()));
		Map<String, Object> params = q.getParams();
		assertEquals(1, params.get("p1"));
		assertEquals(10, params.get("p2"), "嵌套内条件续号p2");
		assertEquals(20, params.get("p3"), "嵌套内条件续号p3");
		// 嵌套外再追加条件继续续号
		q.eq(ParityEmp::getId, 2);
		assertEquals(Arrays.asList(2), ids(q.find()));
		assertEquals(2, q.getParams().get("p4"), "嵌套后续号p4不撞号");
	}

	@Test
	@DisplayName("复用A4-join find后追加nested(OR)/in/like:别名限定混排正确且参数全局唯一")
	public void reuseAppendConditionsJoin() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class)
				.leftJoin(ParityDept.class).on(ParityEmp::getDeptId, ParityDept::getDeptId)
				.eq(ParityEmp::getStatus, 1);
		assertEquals(Arrays.asList(1, 2, 4, 6), ids(q.find()));
		// 追加nested(OR分组):status=1 AND (dept=10 OR dept=20),括号保证后续AND作用于整体
		q.nested(n -> n.eq(ParityEmp::getDeptId, 10).or().eq(ParityEmp::getDeptId, 20));
		assertEquals(Arrays.asList(1, 2, 4), ids(q.find()));
		// 追加 in 收窄
		q.in(ParityEmp::getId, Arrays.asList(1, 2));
		assertEquals(Arrays.asList(1, 2), ids(q.find()));
		// 追加 like
		q.like(ParityEmp::getName, "李");
		assertEquals(Arrays.asList(2), ids(q.find()));
		Map<String, Object> params = q.getParams();
		assertEquals(1, params.get("p1"));
		assertEquals(10, params.get("p2"));
		assertEquals(20, params.get("p3"));
		assertEquals(Arrays.asList(1, 2), params.get("p4"));
		assertEquals("%李%", params.get("p5"));
		String sql = norm(q.getSql());
		// join通道条件均别名限定,FROM带别名,新追加条件续号不撞号
		assertTrue(sql.contains("FROM parity_emp p1"), sql);
		assertTrue(sql.contains("p1.NAME LIKE :p5"), sql);
		assertTrue(sql.contains("p1.STATUS = :p1"), sql);
		// join顶层or追加(无后续AND,避免优先级歧义):status=1 OR deptName=人事部 → 1,2,4,5,6
		LambdaQuery<ParityEmp> orJoin = lightDao.lambdaQuery(ParityEmp.class)
				.leftJoin(ParityDept.class).on(ParityEmp::getDeptId, ParityDept::getDeptId)
				.eq(ParityEmp::getStatus, 1).or().eq(ParityDept::getDeptName, "人事部");
		assertEquals(Arrays.asList(1, 2, 4, 5, 6), ids(orJoin.find()));
		assertTrue(norm(orJoin.getSql()).contains(" OR "), orJoin.getSql());
	}

	// ==================== A 复用矩阵:投影/排序追加 ====================

	@Test
	@DisplayName("复用A5-单表find后追加select(LambdaFn):投影逐步收窄、未选字段null、参数稳定")
	public void reuseAppendSelectLambdaFnSingle() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getId, 1);
		ParityEmp full = q.find().get(0);
		assertEquals("张三", full.getName());
		assertEquals(0, new BigDecimal("1000").compareTo(full.getSalary()));
		assertNotNull(full.getStatus());
		// 执行后追加select(name):只查name
		q.select(ParityEmp::getName);
		ParityEmp onlyName = q.find().get(0);
		assertEquals("张三", onlyName.getName());
		assertNull(onlyName.getSalary(), "未选字段应为null");
		assertNull(onlyName.getStatus());
		// 再追加select(status):name+status
		q.select(ParityEmp::getStatus);
		ParityEmp nameStatus = q.find().get(0);
		assertEquals("张三", nameStatus.getName());
		assertEquals(Integer.valueOf(1), nameStatus.getStatus());
		assertNull(nameStatus.getSalary());
		assertEquals(Arrays.asList("name", "status"), q.getSelectFields());
		assertEquals(1, q.getParams().get("p1"), "投影追加不得让条件参数重新取号");
		assertEquals(1, q.getParams().size());
	}

	@Test
	@DisplayName("复用A6-单表find后追加orderBy:合并为单一ORDER BY、排序生效、参数稳定")
	public void reuseAppendOrderBySingle() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getStatus, 1);
		assertEquals(4, q.find().size());
		q.orderByAsc(ParityEmp::getId);
		assertEquals(Arrays.asList(1, 2, 4, 6), ids(q.find()));
		// 执行后再追加orderByDesc:仍只有一个ORDER BY子句
		q.orderByDesc(ParityEmp::getSalary);
		List<ParityEmp> rows = q.find();
		assertEquals(Arrays.asList(1, 2, 4, 6), ids(rows), "id升序主导排序");
		String sql = norm(q.getSqlSegment());
		assertEquals(1, count(sql, "ORDER BY"), "多次追加orderBy应合并为一个ORDER BY: " + sql);
		assertTrue(sql.contains("ID ASC"), sql);
		assertTrue(sql.contains("SALARY DESC"), sql);
		assertEquals(1, q.getParams().size(), "排序追加不产生新参数");
	}

	@Test
	@DisplayName("复用A7-join find后追加orderBy:单一ORDER BY且别名限定列正确")
	public void reuseAppendOrderByJoin() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class)
				.leftJoin(ParityDept.class).on(ParityEmp::getDeptId, ParityDept::getDeptId)
				.eq(ParityEmp::getStatus, 1);
		assertEquals(4, q.find().size());
		q.orderByAsc(ParityEmp::getId);
		assertEquals(Arrays.asList(1, 2, 4, 6), ids(q.find()));
		q.orderByDesc(ParityDept::getDeptName);
		// getSql不触发装配,须先find()消费pending的orderBy assembler再检视SQL
		assertEquals(Arrays.asList(1, 2, 4, 6), ids(q.find()));
		String sql = norm(q.getSql());
		assertEquals(1, count(sql, "ORDER BY"), "join多次追加orderBy应合并为一个ORDER BY: " + sql);
		assertTrue(sql.contains("p1.ID ASC"), sql);
		assertTrue(sql.contains("p2.DEPT_NAME DESC"), sql);
	}

	// ==================== A 复用矩阵:策略切换 ====================

	@Test
	@DisplayName("复用A8-执行后切换strict():新追加null条件快速失败,既有条件不受影响")
	public void reuseToggleStrictAfterExecution() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getStatus, 1);
		assertEquals(4, q.find().size());
		// 执行后开启strict:此前已装配的条件不受影响,新追加的null值条件快速失败
		q.strict();
		assertThrows(DataAccessException.class, () -> q.eq(ParityEmp::getDeptId, null));
		// strict下显式可空语法糖不受影响:跳过null条件,既有条件仍生效
		q.eqIfPresent(ParityEmp::getDeptId, null);
		assertEquals(4, q.find().size());
		// 正常值条件继续续号
		q.eq(ParityEmp::getId, 1);
		assertEquals(Arrays.asList(1), ids(q.find()));
		assertEquals(1, q.getParams().get("p2"));
	}

	@Test
	@DisplayName("复用A9-执行后切换typeCheck(false):新追加异型条件放行且参数续号")
	public void reuseToggleTypeCheckAfterExecution() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getId, 1);
		assertEquals(1, q.find().size());
		// 默认typeCheck:String绑Integer字段装配期拒绝
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(ParityEmp.class)
				.eq(ParityEmp::getStatus, "1").find());
		// 执行后关闭typeCheck:新追加String值条件放行(H2隐式转换),参数续号p2
		q.typeCheck(false);
		q.eq(ParityEmp::getStatus, "1");
		assertEquals(Arrays.asList(1), ids(q.find()));
		assertEquals("1", q.getParams().get("p2"), "关闭校验后异型值原样绑定且续号");
		assertEquals(1, q.getParams().get("p1"));
	}

	@Test
	@DisplayName("复用A10-执行后切换valueFilter:仅过滤新追加条件,既有条件保持")
	public void reuseToggleValueFilterAfterExecution() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getStatus, 1);
		assertEquals(4, q.find().size());
		// 执行后切换过滤策略:过滤掉值为0的条件(对已装配的status=1无追溯影响)
		q.valueFilter(v -> v != null && !Integer.valueOf(0).equals(v));
		q.eq(ParityEmp::getStatus, 0); // 被过滤跳过
		q.eq(ParityEmp::getDeptId, 10); // 放行
		assertEquals(Arrays.asList(1, 2), ids(q.find()), "被过滤的status=0不参与,dept=10生效");
		Map<String, Object> params = q.getParams();
		assertEquals(1, params.get("p1"));
		assertEquals(10, params.get("p2"), "被跳过条件不取号,放行条件续号p2");
		assertEquals(2, params.size());
	}

	@Test
	@DisplayName("复用A11-notIn空数组:非strict两通道静默跳过,strict快速失败")
	public void reuseNotInEmptyArrayBothChannels() {
		// 单表非strict:空数组跳过,结果不变
		LambdaQuery<ParityEmp> single = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getStatus, 1);
		assertEquals(4, single.find().size());
		single.notIn(ParityEmp::getId, new Object[0]);
		assertEquals(4, single.find().size(), "非strict空notIn应跳过");
		// join非strict:同样跳过
		LambdaQuery<ParityEmp> join = lightDao.lambdaQuery(ParityEmp.class)
				.leftJoin(ParityDept.class).on(ParityEmp::getDeptId, ParityDept::getDeptId)
				.eq(ParityEmp::getStatus, 1);
		assertEquals(4, join.find().size());
		join.notIn(ParityEmp::getId, new Object[0]);
		assertEquals(4, join.find().size());
		// strict:空notIn快速失败(链期),不扩大范围
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(ParityEmp.class).strict()
				.eq(ParityEmp::getStatus, 1).notIn(ParityEmp::getId, new Object[0]));
		assertThrows(DataAccessException.class, () -> lightDao.lambdaDelete(ParityEmp.class).strict()
				.eq(ParityEmp::getStatus, 1).notIn(ParityEmp::getId, new Object[0]));
		assertEquals(6L, lightDao.lambdaQuery(ParityEmp.class).count());
	}

	@Test
	@DisplayName("复用A12-find后追加selectAll(ExcludeCols):两通道排除字段生效且登记累积")
	public void reuseAppendSelectAllExcludeColsBothChannels() throws Exception {
		// 单表:执行后追加排除salary
		LambdaQuery<ParityEmp> single = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getId, 1);
		assertEquals(0, new BigDecimal("1000").compareTo(single.find().get(0).getSalary()));
		single.selectAll(ExcludeCols.of(ParityEmp::getSalary));
		ParityEmp row = single.find().get(0);
		assertEquals("张三", row.getName());
		assertNull(row.getSalary(), "排除字段应为null");
		assertTrue(single.getExcludeFields().contains("salary"));
		// join:执行后追加排除salary(重置数据隔离单表段)
		resetData();
		LambdaQuery<ParityEmp> join = lightDao.lambdaQuery(ParityEmp.class)
				.leftJoin(ParityDept.class).on(ParityEmp::getDeptId, ParityDept::getDeptId)
				.eq(ParityEmp::getId, 1);
		assertEquals(0, new BigDecimal("1000").compareTo(join.find().get(0).getSalary()));
		join.selectAll(ExcludeCols.of(ParityEmp::getSalary));
		ParityEmp joinRow = join.find().get(0);
		assertEquals("张三", joinRow.getName());
		assertNull(joinRow.getSalary(), "join通道排除字段应为null");
		assertEquals(Integer.valueOf(1), joinRow.getId());
	}

	// ==================== B 双通道parity ====================

	@Test
	@DisplayName("parityB1-distinct+count口径:单表与join去重计数一致")
	public void parityDistinctCountBothChannels() {
		// 单表:select(status)+distinct,两个状态值;count按去重口径
		LambdaQuery<ParityEmp> single = lightDao.lambdaQuery(ParityEmp.class)
				.select(ParityEmp::getStatus).distinct();
		assertEquals(2, single.find().size());
		assertEquals(2L, single.count(), "单表distinct count应按去重行口径");
		// join/SQL通道:select(JoinCol.of(status))+distinct,同口径
		LambdaQuery<ParityEmp> join = lightDao.lambdaQuery(ParityEmp.class)
				.select(JoinCol.of(ParityEmp::getStatus).as("status")).distinct();
		assertEquals(2, join.find().size());
		assertEquals(2L, join.count(), "join distinct count应与单表同口径");
		// 不去重对照:两通道count均为6
		assertEquals(6L, lightDao.lambdaQuery(ParityEmp.class).count());
		assertEquals(6L, lightDao.lambdaQuery(ParityEmp.class)
				.select(JoinCol.of(ParityEmp::getStatus).as("status")).count());
	}

	@Test
	@DisplayName("parityB2-count不携带翻译:单表与join计数一致,find各自原地/补列翻译")
	public void parityCountIgnoresTranslateBothChannels() {
		// 单表:补列式翻译key→target,count不带翻译仍按行计数
		LambdaQuery<ParityEmp> single = lightDao.lambdaQuery(ParityEmp.class)
				.translate("dict_staff_status", ParityEmp::getStatus, ParityEmp::getStatusName)
				.eq(ParityEmp::getStatus, 1).orderByAsc(ParityEmp::getId);
		assertEquals(4L, single.count(), "单表count不携带翻译");
		List<ParityEmp> singleRows = single.find();
		assertEquals(4, singleRows.size());
		assertTrue(singleRows.stream().allMatch(r -> "在职".equals(r.getStatusName())), "单表补列翻译生效");
		// join:原地翻译(statusName列原始值即缓存key),count同样不带翻译
		LambdaQuery<ParityEmp> join = lightDao.lambdaQuery(ParityEmp.class)
				.select(JoinCol.of(ParityEmp::getStatus).as("statusName"))
				.translates(new Translate("dict_staff_status").setColumn("statusName"))
				.eq(ParityEmp::getStatus, 1);
		assertEquals(4L, join.count(), "join count不携带翻译");
		List<ParityEmp> joinRows = join.find();
		assertEquals(4, joinRows.size());
		assertTrue(joinRows.stream().allMatch(r -> "在职".equals(r.getStatusName())), "join原地翻译生效");
	}

	@Test
	@DisplayName("parityB3-setExpr字面量:name掩码:两通道均不误判为占位符,真实执行")
	public void paritySetExprLiteralNamedMaskingBothChannels() throws Exception {
		// 单表:表达式含字面量':x'(引号内),无值无真实占位符,应原样执行不改名
		LambdaUpdate<ParityEmp> single = lightDao.lambdaUpdate(ParityEmp.class)
				.setExpr(ParityEmp::getName, "replace(name, ':x', '')").eq(ParityEmp::getId, 1);
		assertEquals(1L, single.update());
		assertEquals("张三", emp(1).getName(), "字面量':x'非占位符,replace不命中,名不变");
		assertTrue(single.getSetFields().containsKey("name=replace(name, ':x', '')"),
				"单表setExpr键应保留字面量原文: " + single.getSetFields().keySet());
		// join:同样掩码放行(重置数据隔离单表段)
		resetData();
		LambdaUpdate<ParityEmp> join = lightDao.lambdaUpdate(ParityEmp.class)
				.innerJoin(ParityDept.class).on(ParityEmp::getDeptId, ParityDept::getDeptId)
				.setExpr(ParityEmp::getName, "replace(NAME, ':x', '')")
				.eq(ParityDept::getDeptName, "研发部");
		assertEquals(2L, join.update());
		assertEquals("张三", emp(1).getName());
		assertEquals("李四", emp(2).getName());
		String sql = join.getSql();
		assertTrue(sql.contains("replace(NAME, ':x', '')"), "join应原样输出字面量表达式: " + sql);
	}

	@Test
	@DisplayName("parityB4-countSql:单表findPage快速失败,join findPage承载自定义count")
	public void parityCountSqlSingleRejectsJoinAccepts() {
		// 单表通道无法承载countSql:findPage快速失败
		LambdaQuery<ParityEmp> single = lightDao.lambdaQuery(ParityEmp.class)
				.eq(ParityEmp::getStatus, 1).countSql("select count(1) from parity_emp where status = 1");
		assertThrows(DataAccessException.class, () -> single.findPage(new Page(2, 1)));
		// join/SQL通道:countSql生效,recordCount取自定义count
		LambdaQuery<ParityEmp> join = lightDao.lambdaQuery(ParityEmp.class)
				.select(JoinCol.of(ParityEmp::getId).as("id"))
				.eq(ParityEmp::getStatus, 1).orderByAsc(ParityEmp::getId)
				.countSql("select count(1) from parity_emp where status = 1");
		Page<ParityEmp> page = join.findPage(new Page(2, 1));
		assertEquals(4L, page.getRecordCount(), "join countSql应提供总数");
		assertEquals(2, page.getRows().size());
		assertEquals(Arrays.asList(1, 2), ids(page.getRows()));
	}

	@Test
	@DisplayName("parityB5-dataSource扩展终端路由:findPage/findTop/exists/getOne/max两通道切库")
	public void parityDataSourceRoutingExtendedTerminals() {
		// 单表:主库→第二库,扩展终端均路由
		LambdaQuery<ParityEmp> single = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getStatus, 1);
		assertEquals(4, single.find().size());
		single.dataSource(secondDataSource);
		assertEquals(2, single.find().size());
		assertEquals(2L, single.count());
		assertEquals(2L, single.findPage(new Page(2, 1)).getRecordCount());
		assertEquals(1, single.findTop(1).size());
		assertTrue(single.exists());
		assertEquals(0, new BigDecimal("222").compareTo(single.max(ParityEmp::getSalary)));
		single.dataSource(null);
		assertEquals(4, single.find().size());
		// getOne路由到第二库唯一行
		assertEquals("二号甲", lightDao.lambdaQuery(ParityEmp.class).dataSource(secondDataSource)
				.eq(ParityEmp::getId, 101).getOne().getName());
		// join:同样路由
		LambdaQuery<ParityEmp> join = lightDao.lambdaQuery(ParityEmp.class)
				.leftJoin(ParityDept.class).on(ParityEmp::getDeptId, ParityDept::getDeptId)
				.eq(ParityEmp::getStatus, 1);
		assertEquals(4, join.find().size());
		join.dataSource(secondDataSource);
		assertEquals(2, join.find().size());
		assertEquals(2L, join.count());
		assertEquals(2L, join.findPage(new Page(2, 1)).getRecordCount());
		assertEquals(1, join.findTop(1).size());
		assertTrue(join.exists());
		join.dataSource(null);
		assertEquals(4, join.find().size());
	}

	@Test
	@DisplayName("parityB6-根级orderBy更新删除守卫:单表与join首次装配均即拒绝(已修复对称)")
	public void parityRootOrderByUpdateDeleteGuardTiming() {
		// 单表更新:守卫移至super.assemble之后,首次装配即消费pending orderBy并响亮拒绝(修复后与join对齐)
		LambdaUpdate<ParityEmp> single = lightDao.lambdaUpdate(ParityEmp.class)
				.set(ParityEmp::getStatus, 9).eq(ParityEmp::getId, 1).orderByAsc(ParityEmp::getId);
		DataAccessException singleEx = assertThrows(DataAccessException.class,
				() -> single.assemble(lightDao::getEntityMeta));
		assertTrue(singleEx.getMessage().contains("only supported by LambdaQuery"), singleEx.getMessage());
		// join更新:首次装配即经hasAggregatePartitions守卫拒绝(不再等到getSql)
		LambdaUpdate<ParityEmp> join = lightDao.lambdaUpdate(ParityEmp.class)
				.innerJoin(ParityDept.class).on(ParityEmp::getDeptId, ParityDept::getDeptId)
				.set(ParityEmp::getStatus, 9).orderByAsc(ParityEmp::getId)
				.eq(ParityDept::getDeptName, "研发部");
		DataAccessException joinEx = assertThrows(DataAccessException.class,
				() -> join.assemble(lightDao::getEntityMeta));
		assertTrue(joinEx.getMessage().contains("only supported by LambdaQuery"), joinEx.getMessage());
		// 删除通道同口径:单表首次装配即拒绝
		LambdaDelete<ParityEmp> del = lightDao.lambdaDelete(ParityEmp.class)
				.eq(ParityEmp::getId, 1).orderByAsc(ParityEmp::getId);
		DataAccessException delEx = assertThrows(DataAccessException.class,
				() -> del.assemble(lightDao::getEntityMeta));
		assertTrue(delEx.getMessage().contains("only supported by LambdaQuery"), delEx.getMessage());
	}

	// ==================== C 跨终端长链 ====================

	@Test
	@DisplayName("跨终端C1-单表长链:max→findColumns→sum→find→count→exists→getOne无残留")
	public void crossTerminalLongChainSingle() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getId, 1);
		assertEquals(0, new BigDecimal("1000").compareTo(q.max(ParityEmp::getSalary)));
		assertEquals(Arrays.asList("张三"), q.findColumns(ParityEmp::getName));
		assertEquals(0, new BigDecimal("1000").compareTo(q.sum(ParityEmp::getSalary)));
		List<ParityEmp> rows = q.find();
		assertEquals(1, rows.size());
		assertEquals("张三", rows.get(0).getName());
		assertEquals(0, new BigDecimal("1000").compareTo(rows.get(0).getSalary()), "find返回完整实体,无单列残留");
		assertEquals(1L, q.count());
		assertTrue(q.exists());
		assertEquals("张三", q.getOne().getName());
		// 链后投影注入已还原:selectFields为空
		assertTrue(q.getSelectFields().isEmpty(), "findColumns注入的select应已还原");
		// 再跑一轮长链结果稳定,参数不增长
		Map<String, Object> params = q.getParams();
		assertEquals(0, new BigDecimal("1000").compareTo(q.max(ParityEmp::getSalary)));
		assertEquals(Arrays.asList("张三"), q.findColumns(ParityEmp::getName));
		assertEquals(1L, q.count());
		assertEquals("张三", q.getOne().getName());
		assertEquals(params, q.getParams(), "长链复用参数快照稳定");
		// 追加条件后续号,终端口径一致
		q.eq(ParityEmp::getStatus, 1);
		assertEquals(1L, q.count());
		assertEquals("张三", q.getOne().getName());
		assertEquals(1, q.getParams().get("p2"));
	}

	@Test
	@DisplayName("跨终端C2-join长链:max→find→count→exists→getOne无残留,findColumns快速失败")
	public void crossTerminalLongChainJoin() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class)
				.leftJoin(ParityDept.class).on(ParityEmp::getDeptId, ParityDept::getDeptId)
				.eq(ParityEmp::getId, 1);
		assertEquals(0, new BigDecimal("1000").compareTo(q.max(ParityEmp::getSalary)));
		// 聚合后find返回完整实体而非空壳, count不被污染成1以外的值
		List<ParityEmp> rows = q.find();
		assertEquals(1, rows.size());
		assertEquals("张三", rows.get(0).getName());
		assertNotNull(rows.get(0).getId());
		assertEquals(1L, q.count());
		assertTrue(q.exists());
		assertEquals("张三", q.getOne().getName());
		// join通道不支持单列终端:快速失败且不留残留
		assertThrows(DataAccessException.class, () -> q.findColumns(ParityEmp::getName));
		assertThrows(DataAccessException.class, () -> q.getScalar(ParityEmp::getName));
		// 拒绝后仍可正常复用
		assertEquals(0, new BigDecimal("1000").compareTo(q.max(ParityEmp::getSalary)));
		assertEquals(1L, q.count());
		assertEquals(1, q.find().size());
	}

	@Test
	@DisplayName("跨终端C3-join分页/top/random/getFirst后find无limit残留,追加条件续号")
	public void crossTerminalPageTopRandomGetFirstJoin() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class)
				.leftJoin(ParityDept.class).on(ParityEmp::getDeptId, ParityDept::getDeptId)
				.eq(ParityEmp::getStatus, 1).orderByAsc(ParityEmp::getId);
		Page<ParityEmp> page = q.findPage(new Page(2, 1));
		assertEquals(4L, page.getRecordCount());
		assertEquals(Arrays.asList(1, 2), ids(page.getRows()));
		assertEquals(4, q.find().size(), "分页后find无limit残留");
		assertEquals(Arrays.asList(1, 2), ids(q.findTop(2)));
		assertEquals(4, q.find().size());
		assertEquals(2, q.findRandom(2).size());
		assertEquals(4, q.find().size());
		assertEquals(Integer.valueOf(1), q.getFirst().getId());
		assertEquals(4, q.find().size());
		// 追加条件收窄:终端口径一致且参数续号
		q.eq(ParityEmp::getDeptId, 10);
		assertEquals(Arrays.asList(1, 2), ids(q.find()));
		assertEquals(2L, q.count());
		assertEquals(Integer.valueOf(1), q.getFirst().getId());
		assertEquals(1, q.getParams().get("p1"));
		assertEquals(10, q.getParams().get("p2"));
	}

	@Test
	@DisplayName("跨终端C4-getOne/getScalar多条匹配抛出后构建器仍可复用")
	public void reuseGetOneMultiMatchThenReuse() {
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class).eq(ParityEmp::getStatus, 1);
		DataAccessException oneError = assertThrows(DataAccessException.class, q::getOne);
		assertTrue(oneError.getMessage().contains("matched 4"), oneError.getMessage());
		DataAccessException scalarError = assertThrows(DataAccessException.class,
				() -> q.getScalar(ParityEmp::getName));
		assertTrue(scalarError.getMessage().contains("matched 4"), scalarError.getMessage());
		// 抛出后select注入已还原,构建器仍可正常find/count/findColumns/getFirst
		assertEquals(4, q.find().size());
		assertEquals(4L, q.count());
		assertEquals(Arrays.asList(1, 2, 4, 6), q.findColumns(ParityEmp::getId));
		assertNotNull(q.getFirst());
		assertTrue(q.getSelectFields().isEmpty());
		// 收窄到唯一后getOne/getScalar恢复
		q.eq(ParityEmp::getId, 2);
		assertEquals("李四", q.getOne().getName());
		assertEquals("李四", q.getScalar(ParityEmp::getName));
	}

	// ==================== D 疑似缺陷探针(预期失败,暴露缺陷) ====================

	@Test
	@DisplayName("探针D1-where条件装配失败无回滚:重试不得重复追加已消费片段(疑似缺陷,预期失败)")
	public void probeWhereAssembleFailureResidueNoRollback() {
		// status=1先装配成功并固化片段;id="1"类型校验失败中断assemble,assemblers未清空且无回滚
		LambdaQuery<ParityEmp> q = lightDao.lambdaQuery(ParityEmp.class)
				.eq(ParityEmp::getStatus, 1).eq(ParityEmp::getId, "1");
		assertThrows(DataAccessException.class, () -> q.assemble(lightDao::getEntityMeta),
				"String绑Integer字段应装配期类型校验失败");
		// 关闭类型校验后重试:期望每个条件只出现一次(set通道有D1/D3回滚,where通道应同口径)
		q.typeCheck(false);
		q.assemble(lightDao::getEntityMeta);
		String sql = norm(q.getSqlSegment());
		assertEquals(1, count(sql, "STATUS ="),
				"疑似缺陷:AbstractWhere.assemble无回滚,重试重复追加已消费的status片段(单表/join共用引擎均受影响): " + sql);
	}

	@Test
	@DisplayName("探针D2-单表更新根级orderBy首次装配应即被守卫拒绝(疑似缺陷,预期失败)")
	public void probeRootOrderBySingleTableFirstAssembleGuardMiss() {
		// 期望:根级orderBy在首次装配即被守卫响亮拒绝(与join通道首次getSql即拒绝同口径)
		LambdaUpdate<ParityEmp> u = lightDao.lambdaUpdate(ParityEmp.class)
				.set(ParityEmp::getStatus, 9).eq(ParityEmp::getId, 1).orderByAsc(ParityEmp::getId);
		DataAccessException ex = assertThrows(DataAccessException.class,
				() -> u.assemble(lightDao::getEntityMeta),
				"疑似缺陷:守卫先于assembler消费检查hasAggregatePartitions,首次装配漏判pending的orderBy,"
						+ "致首次执行生成含ORDER BY的非法UPDATE WHERE(单表侧;join侧经rejectDmlGrouping首次即拒绝)");
		assertTrue(ex.getMessage().contains("only supported by LambdaQuery"), ex.getMessage());
	}
}
