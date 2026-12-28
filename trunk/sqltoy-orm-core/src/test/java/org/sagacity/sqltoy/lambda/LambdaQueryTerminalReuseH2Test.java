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
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import org.sagacity.sqltoy.config.model.PageOptimize;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.lambda.join.ExcludeCols;
import org.sagacity.sqltoy.lambda.join.JoinCol;
import org.sagacity.sqltoy.model.Page;

/**
 * @description lambda查询终端方法+select投影+构建器复用残留细粒度H2端到端测试:
 *              覆盖find/getOne/getFirst/findColumns/getScalar/max/min/sum/avg/
 *              findPage/findTop/findRandom/count/exists全部终端的实际结果与边界,
 *              select(LambdaFn)/select(JoinCol)/selectAll/selectAll(Class)/
 *              selectAll(ExcludeCols)/distinct投影与VO别名映射;
 *              复用残留专项:同一构建器执行终端后再修改再执行,断言条件累积参数续号、
 *              聚合/单列注入还原、分页/top/random无limit残留、单表→join通道切换
 *              (普通条件正确、exists(OuterRef)单表形态被守卫响亮拒绝)、装配后leftJoin拒绝、
 *              dataSource两次执行间切换路由、被守卫拒绝后构建器仍可用。
 *              每个用例@BeforeEach重置独立数据,互不依赖执行顺序
 * @author zhongxuchen
 */
@DisplayName("lambda查询终端与构建器复用残留H2测试")
public class LambdaQueryTerminalReuseH2Test {

	private static final String URL = "jdbc:h2:mem:lambdaqreuse;DB_CLOSE_DELAY=-1";

	/**
	 * 第二个H2库:同名表装不同数据,验证dataSource在两次执行间切换的路由
	 */
	private static final String URL_SECOND = "jdbc:h2:mem:lambdaqreuse2;DB_CLOSE_DELAY=-1";

	private static JdbcDataSource dataSource;
	private static DataSource secondDataSource;
	private static SqlToyContext context;
	private static LightDao lightDao;

	@Entity(tableName = "reuse_emp")
	public static class ReuseEmp implements Serializable {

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

	@Entity(tableName = "reuse_dept")
	public static class ReuseDept implements Serializable {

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

	/**
	 * 分组聚合结果VO:count/sum别名映射
	 */
	public static class DeptStatVO implements Serializable {

		private static final long serialVersionUID = 1L;

		private Integer deptId;
		private Long empCount;
		private BigDecimal totalSalary;

		public Integer getDeptId() {
			return deptId;
		}

		public void setDeptId(Integer deptId) {
			this.deptId = deptId;
		}

		public Long getEmpCount() {
			return empCount;
		}

		public void setEmpCount(Long empCount) {
			this.empCount = empCount;
		}

		public BigDecimal getTotalSalary() {
			return totalSalary;
		}

		public void setTotalSalary(BigDecimal totalSalary) {
			this.totalSalary = totalSalary;
		}
	}

	@BeforeAll
	public static void init() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists reuse_emp");
			st.execute("drop table if exists reuse_dept");
			st.execute("create table reuse_emp (id int primary key, name varchar(50), status int, "
					+ "salary numeric(10,2), dept_id int)");
			st.execute("create table reuse_dept (dept_id int primary key, dept_name varchar(50))");
		}
		// 第二库:同名表不同数据(status=1两条,与主库4条可区分)
		try (Connection conn = DriverManager.getConnection(URL_SECOND, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists reuse_emp");
			st.execute("drop table if exists reuse_dept");
			st.execute("create table reuse_emp (id int primary key, name varchar(50), status int, "
					+ "salary numeric(10,2), dept_id int)");
			st.execute("create table reuse_dept (dept_id int primary key, dept_name varchar(50))");
			st.execute("insert into reuse_dept values (10,'二号部门')");
			st.execute("insert into reuse_emp values (101,'二号甲',1,111,10)");
			st.execute("insert into reuse_emp values (102,'二号乙',1,222,10)");
		}
		dataSource = new JdbcDataSource();
		dataSource.setURL(URL);
		dataSource.setUser("sa");
		JdbcDataSource second = new JdbcDataSource();
		second.setURL(URL_SECOND);
		second.setUser("sa");
		secondDataSource = second;
		context = new SqlToyContext();
		context.setDefaultDataSource(dataSource);
		context.initialize();
		lightDao = new DefaultLightDaoImpl(context);
	}

	/**
	 * 主库基准数据6行:status=1四条(1,2,4,6)供getOne多条守卫;赵六salary为null供聚合跳过null;
	 * 周八deptId为null供LEFT JOIN空值;status有重复值
	 */
	@BeforeEach
	public void resetData() throws Exception {
		resetRows();
	}

	private static void resetRows() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("delete from reuse_emp");
			st.execute("delete from reuse_dept");
			st.execute("insert into reuse_dept values (10,'研发部')");
			st.execute("insert into reuse_dept values (20,'市场部')");
			st.execute("insert into reuse_dept values (30,'人事部')");
			st.execute("insert into reuse_emp values (1,'张三',1,1000,10)");
			st.execute("insert into reuse_emp values (2,'李四',1,2000,10)");
			st.execute("insert into reuse_emp values (3,'王五',0,3000,20)");
			st.execute("insert into reuse_emp values (4,'赵六',1,null,20)");
			st.execute("insert into reuse_emp values (5,'孙七',0,5000,30)");
			st.execute("insert into reuse_emp values (6,'周八',1,6000,null)");
		}
	}

	private static List<Integer> ids(List<ReuseEmp> rows) {
		return rows.stream().map(ReuseEmp::getId).sorted().collect(Collectors.toList());
	}

	// ==================== 终端方法基础语义 ====================

	@Test
	@DisplayName("终端-find:全量与条件查询返回完整实体")
	public void testFindFullAndConditional() {
		List<ReuseEmp> all = lightDao.lambdaQuery(ReuseEmp.class).find();
		assertEquals(6, all.size());
		Map<Integer, ReuseEmp> byId = new HashMap<>();
		for (ReuseEmp emp : all) {
			byId.put(emp.getId(), emp);
		}
		assertEquals("张三", byId.get(1).getName());
		assertEquals(0, new BigDecimal("1000").compareTo(byId.get(1).getSalary()));
		assertEquals(Integer.valueOf(10), byId.get(1).getDeptId());
		assertNull(byId.get(4).getSalary());
		assertNull(byId.get(6).getDeptId());

		LambdaQuery<ReuseEmp> statusQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 1);
		assertEquals(Arrays.asList(1, 2, 4, 6), ids(statusQuery.find()));
		LambdaQuery<ReuseEmp> nullSalaryQuery = lightDao.lambdaQuery(ReuseEmp.class).isNull(ReuseEmp::getSalary);
		assertEquals(Arrays.asList(4), ids(nullSalaryQuery.find()));
		LambdaQuery<ReuseEmp> gtQuery = lightDao.lambdaQuery(ReuseEmp.class).gt(ReuseEmp::getSalary, 2500);
		assertEquals(Arrays.asList(3, 5, 6), ids(gtQuery.find()));
		LambdaQuery<ReuseEmp> comboQuery = lightDao.lambdaQuery(ReuseEmp.class)
				.eq(ReuseEmp::getStatus, 1).eq(ReuseEmp::getDeptId, 10);
		assertEquals(Arrays.asList(1, 2), ids(comboQuery.find()));
	}

	@Test
	@DisplayName("终端-getOne:0条返回null、1条返回实体、多条抛DataAccessException")
	public void testGetOneZeroOneMultiple() {
		LambdaQuery<ReuseEmp> noneQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getId, 999);
		assertNull(noneQuery.getOne());

		LambdaQuery<ReuseEmp> oneQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getId, 3);
		ReuseEmp one = oneQuery.getOne();
		assertNotNull(one);
		assertEquals("王五", one.getName());
		assertEquals(0, new BigDecimal("3000").compareTo(one.getSalary()));

		// status=1命中4条:条件唯一性缺陷必须响亮失败
		LambdaQuery<ReuseEmp> multiQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 1);
		DataAccessException error = assertThrows(DataAccessException.class, multiQuery::getOne);
		assertTrue(error.getMessage().contains("matched 4"), error.getMessage());
	}

	@Test
	@DisplayName("终端-getFirst:按orderBy取首条、无匹配返回null、不校验多条")
	public void testGetFirstOrderedAndNoMatch() {
		LambdaQuery<ReuseEmp> descQuery = lightDao.lambdaQuery(ReuseEmp.class)
				.eq(ReuseEmp::getStatus, 1).orderByDesc(ReuseEmp::getSalary);
		ReuseEmp first = descQuery.getFirst();
		assertNotNull(first);
		assertEquals(Integer.valueOf(6), first.getId());

		LambdaQuery<ReuseEmp> ascQuery = lightDao.lambdaQuery(ReuseEmp.class)
				.eq(ReuseEmp::getStatus, 0).orderByAsc(ReuseEmp::getId);
		assertEquals(Integer.valueOf(3), ascQuery.getFirst().getId());

		LambdaQuery<ReuseEmp> noneQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getId, 999);
		assertNull(noneQuery.getFirst());

		// 无orderBy时多条匹配不报错(getOne才校验唯一性)
		LambdaQuery<ReuseEmp> unorderedQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 1);
		assertNotNull(unorderedQuery.getFirst());
	}

	@Test
	@DisplayName("终端-findColumns:单列列表按排序返回、含null值、无匹配空列表")
	public void testFindColumnsSingleColumnOrdered() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class)
				.eq(ReuseEmp::getStatus, 1).orderByAsc(ReuseEmp::getId);
		List<String> names = query.findColumns(ReuseEmp::getName);
		assertEquals(Arrays.asList("张三", "李四", "赵六", "周八"), names);

		List<BigDecimal> salaries = query.findColumns(ReuseEmp::getSalary);
		assertEquals(4, salaries.size());
		assertEquals(0, new BigDecimal("1000").compareTo(salaries.get(0)));
		assertEquals(0, new BigDecimal("2000").compareTo(salaries.get(1)));
		assertNull(salaries.get(2));
		assertEquals(0, new BigDecimal("6000").compareTo(salaries.get(3)));

		LambdaQuery<ReuseEmp> noneQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getId, 999);
		List<Integer> empty = noneQuery.findColumns(ReuseEmp::getId);
		assertNotNull(empty);
		assertTrue(empty.isEmpty());
	}

	@Test
	@DisplayName("终端-findColumns守卫:select冲突/join通道/translate均快速失败")
	public void testFindColumnsGuards() {
		// 与显式select(LambdaFn)冲突
		LambdaQuery<ReuseEmp> selectConflict = lightDao.lambdaQuery(ReuseEmp.class).select(ReuseEmp::getName);
		DataAccessException conflictError = assertThrows(DataAccessException.class,
				() -> selectConflict.findColumns(ReuseEmp::getStatus));
		assertTrue(conflictError.getMessage().contains("explicit select"), conflictError.getMessage());

		// leftJoin通道
		LambdaQuery<ReuseEmp> joinChannel = lightDao.lambdaQuery(ReuseEmp.class)
				.leftJoin(ReuseDept.class).on(ReuseEmp::getDeptId, ReuseDept::getDeptId);
		assertThrows(DataAccessException.class, () -> joinChannel.findColumns(ReuseEmp::getName));

		// select(JoinCol)同样切join通道(无实际join表)
		LambdaQuery<ReuseEmp> joinColChannel = lightDao.lambdaQuery(ReuseEmp.class)
				.select(JoinCol.count(ReuseEmp::getId).as("cnt"));
		DataAccessException channelError = assertThrows(DataAccessException.class,
				() -> joinColChannel.findColumns(ReuseEmp::getStatus));
		assertTrue(channelError.getMessage().contains("single-table"), channelError.getMessage());

		// translate守卫:单列终端不做VO映射,不支持缓存翻译(无需真实缓存即拒绝)
		LambdaQuery<ReuseEmp> translateQuery = lightDao.lambdaQuery(ReuseEmp.class)
				.translate("lambdaqreuse_no_cache", ReuseEmp::getStatus, ReuseEmp::getName);
		DataAccessException translateError = assertThrows(DataAccessException.class,
				() -> translateQuery.findColumns(ReuseEmp::getStatus));
		assertTrue(translateError.getMessage().contains("cache translate"), translateError.getMessage());

		// null列引用快速失败
		LambdaQuery<ReuseEmp> nullColumnQuery = lightDao.lambdaQuery(ReuseEmp.class);
		assertThrows(DataAccessException.class, () -> nullColumnQuery.findColumns(null));
	}

	@Test
	@DisplayName("终端-getScalar:0条null、1条单值、多条抛异常且构建器仍可复用")
	public void testGetScalarZeroOneMultiple() {
		LambdaQuery<ReuseEmp> noneQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getId, 999);
		assertNull(noneQuery.getScalar(ReuseEmp::getName));

		LambdaQuery<ReuseEmp> oneQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getId, 3);
		assertEquals("王五", oneQuery.getScalar(ReuseEmp::getName));

		LambdaQuery<ReuseEmp> multiQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 1);
		DataAccessException error = assertThrows(DataAccessException.class,
				() -> multiQuery.getScalar(ReuseEmp::getName));
		assertTrue(error.getMessage().contains("matched 4"), error.getMessage());
		// 被拒绝后select注入已还原,构建器仍可正常find
		assertEquals(4, multiQuery.find().size());
	}

	@Test
	@DisplayName("终端-max/min:按属性类型返回、带条件、null值跳过")
	public void testMaxMinTypedAndConditional() {
		Integer maxId = lightDao.lambdaQuery(ReuseEmp.class).max(ReuseEmp::getId);
		assertEquals(Integer.valueOf(6), maxId);
		Integer minId = lightDao.lambdaQuery(ReuseEmp.class).min(ReuseEmp::getId);
		assertEquals(Integer.valueOf(1), minId);

		BigDecimal maxSalary = lightDao.lambdaQuery(ReuseEmp.class).max(ReuseEmp::getSalary);
		assertEquals(0, new BigDecimal("6000").compareTo(maxSalary));
		BigDecimal minSalary = lightDao.lambdaQuery(ReuseEmp.class).min(ReuseEmp::getSalary);
		assertEquals(0, new BigDecimal("1000").compareTo(minSalary));

		// 带条件:dept10最高2000;dept20含null salary,min跳过null取3000
		LambdaQuery<ReuseEmp> dept10Query = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getDeptId, 10);
		assertEquals(0, new BigDecimal("2000").compareTo(dept10Query.max(ReuseEmp::getSalary)));
		LambdaQuery<ReuseEmp> dept20Query = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getDeptId, 20);
		assertEquals(0, new BigDecimal("3000").compareTo(dept20Query.min(ReuseEmp::getSalary)));
		// deptId含null(周八),max/min跳过null
		Integer maxDeptId = lightDao.lambdaQuery(ReuseEmp.class).max(ReuseEmp::getDeptId);
		assertEquals(Integer.valueOf(30), maxDeptId);
		Integer minDeptId = lightDao.lambdaQuery(ReuseEmp.class).min(ReuseEmp::getDeptId);
		assertEquals(Integer.valueOf(10), minDeptId);
	}

	@Test
	@DisplayName("终端-sum/avg:统一BigDecimal、带条件、null值跳过")
	public void testSumAvgBigDecimalAndNullSkip() {
		// 全量:1000+2000+3000+5000+6000=17000,null跳过;avg=17000/5=3400
		BigDecimal total = lightDao.lambdaQuery(ReuseEmp.class).sum(ReuseEmp::getSalary);
		assertEquals(0, new BigDecimal("17000").compareTo(total));
		BigDecimal average = lightDao.lambdaQuery(ReuseEmp.class).avg(ReuseEmp::getSalary);
		assertEquals(0, new BigDecimal("3400").compareTo(average));

		// status=1:1000+2000+6000=9000(赵六null跳过),avg=9000/3=3000
		LambdaQuery<ReuseEmp> statusQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 1);
		assertEquals(0, new BigDecimal("9000").compareTo(statusQuery.sum(ReuseEmp::getSalary)));
		assertEquals(0, new BigDecimal("3000").compareTo(statusQuery.avg(ReuseEmp::getSalary)));

		// Integer列sum同样返回BigDecimal:1+2+3+4+5+6=21
		BigDecimal idSum = lightDao.lambdaQuery(ReuseEmp.class).sum(ReuseEmp::getId);
		assertEquals(0, new BigDecimal("21").compareTo(idSum));
	}

	@Test
	@DisplayName("终端-聚合空表:max/min/sum/avg均返回null")
	public void testAggregateEmptyTableReturnsNull() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("delete from reuse_emp");
		}
		try {
			LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class);
			assertNull(query.max(ReuseEmp::getSalary));
			assertNull(query.min(ReuseEmp::getId));
			assertNull(query.sum(ReuseEmp::getSalary));
			assertNull(query.avg(ReuseEmp::getSalary));
			assertEquals(0L, query.count());
			assertTrue(query.find().isEmpty());
			assertFalse(query.exists());
			assertNull(query.getOne());
		} finally {
			resetRows();
		}
	}

	@Test
	@DisplayName("终端-findPage:pageNo/pageSize/recordCount/rows与超页")
	public void testFindPageBasicAndBeyond() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class).orderByAsc(ReuseEmp::getId);
		Page<ReuseEmp> page1 = query.findPage(new Page(2, 1));
		assertEquals(6L, page1.getRecordCount());
		assertEquals(3L, page1.getTotalPage());
		assertEquals(2, page1.getRows().size());
		assertEquals(Arrays.asList(1, 2), ids(page1.getRows()));

		Page<ReuseEmp> page3 = query.findPage(new Page(2, 3));
		assertEquals(6L, page3.getRecordCount());
		assertEquals(Arrays.asList(5, 6), ids(page3.getRows()));

		// 超出末页:rows为空但recordCount保持真实总数
		Page<ReuseEmp> beyond = query.findPage(new Page(2, 99));
		assertEquals(6L, beyond.getRecordCount());
		assertTrue(beyond.getRows().isEmpty());

		// 条件分页:status=1共4条,第2页取id 4、6
		LambdaQuery<ReuseEmp> statusQuery = lightDao.lambdaQuery(ReuseEmp.class)
				.eq(ReuseEmp::getStatus, 1).orderByAsc(ReuseEmp::getId);
		Page<ReuseEmp> statusPage = statusQuery.findPage(new Page(2, 2));
		assertEquals(4L, statusPage.getRecordCount());
		assertEquals(Arrays.asList(4, 6), ids(statusPage.getRows()));
	}

	@Test
	@DisplayName("终端-findPage带pageOptimize:并行count+keep-alive,复用无残留")
	public void testFindPageOptimizeReuse() {
		PageOptimize optimize = new PageOptimize().parallel(true).aliveSeconds(60);
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class)
				.orderByAsc(ReuseEmp::getId).pageOptimize(optimize);
		Page<ReuseEmp> page2 = query.findPage(new Page(2, 2));
		assertEquals(6L, page2.getRecordCount());
		assertEquals(2, page2.getRows().size());
		assertEquals(Integer.valueOf(3), page2.getRows().get(0).getId());

		// 分页终端不改构建器:find仍全量
		assertEquals(6, query.find().size());

		// 同一构建器换pageSize再分页:recordCount不受上一次分页影响
		Page<ReuseEmp> page3 = query.findPage(new Page(3, 2));
		assertEquals(6L, page3.getRecordCount());
		assertEquals(2L, page3.getTotalPage());
		assertEquals(3, page3.getRows().size());
		assertEquals(Integer.valueOf(4), page3.getRows().get(0).getId());
	}

	@Test
	@DisplayName("终端-findTop:整数条、比例0.2、<=0守卫")
	public void testFindTopIntegerRatioGuards() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class).orderByAsc(ReuseEmp::getId);
		List<ReuseEmp> top2 = query.findTop(2);
		assertEquals(Arrays.asList(1, 2), ids(top2));

		// 比例0.2:6条取20%=1.2向下取整1条,按orderBy取首条
		List<ReuseEmp> ratio = query.findTop(0.2);
		assertEquals(Arrays.asList(1), ids(ratio));

		// 0.5*4=2:条件集上按比例
		LambdaQuery<ReuseEmp> statusQuery = lightDao.lambdaQuery(ReuseEmp.class)
				.eq(ReuseEmp::getStatus, 1).orderByAsc(ReuseEmp::getId);
		assertEquals(Arrays.asList(1, 2), ids(statusQuery.findTop(0.5)));
		// 比例取整语义:0.2*4=0.8向下取整为0条(小结果集按比例可能取空)
		assertTrue(statusQuery.findTop(0.2).isEmpty());

		LambdaQuery<ReuseEmp> zeroQuery = lightDao.lambdaQuery(ReuseEmp.class);
		assertThrows(DataAccessException.class, () -> zeroQuery.findTop(0));
		assertThrows(DataAccessException.class, () -> zeroQuery.findTop(-1));
	}

	@Test
	@DisplayName("终端-findRandom:整数条、比例、<=0守卫")
	public void testFindRandomIntegerRatioGuards() {
		LambdaQuery<ReuseEmp> statusQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 1);
		List<ReuseEmp> random2 = statusQuery.findRandom(2);
		assertEquals(2, random2.size());
		Set<Integer> allowed = new HashSet<>(Arrays.asList(1, 2, 4, 6));
		assertTrue(allowed.containsAll(ids(random2)));
		assertEquals(2, random2.stream().map(ReuseEmp::getId).distinct().count());

		// 比例0.5:6条取3条且不重复
		List<ReuseEmp> ratio = lightDao.lambdaQuery(ReuseEmp.class).findRandom(0.5);
		assertEquals(3, ratio.size());
		assertEquals(3, ratio.stream().map(ReuseEmp::getId).distinct().count());

		LambdaQuery<ReuseEmp> zeroQuery = lightDao.lambdaQuery(ReuseEmp.class);
		assertThrows(DataAccessException.class, () -> zeroQuery.findRandom(0));
		assertThrows(DataAccessException.class, () -> zeroQuery.findRandom(-0.5));
	}

	@Test
	@DisplayName("终端-count/exists:条件与无条件、命中与不命中")
	public void testCountAndExists() {
		assertEquals(6L, lightDao.lambdaQuery(ReuseEmp.class).count());
		assertEquals(4L, lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 1).count());
		assertEquals(2L, lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 0).count());
		assertEquals(1L, lightDao.lambdaQuery(ReuseEmp.class).isNull(ReuseEmp::getSalary).count());
		assertEquals(0L, lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getId, 999).count());

		assertTrue(lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 0).exists());
		assertFalse(lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getName, "不存在").exists());
		assertFalse(lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getId, 999).exists());
	}

	// ==================== select投影 ====================

	@Test
	@DisplayName("投影-select(LambdaFn):单表只查指定属性,未选字段为null")
	public void testSelectLambdaFnProjection() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class)
				.select(ReuseEmp::getId, ReuseEmp::getName).eq(ReuseEmp::getId, 1);
		List<ReuseEmp> rows = query.find();
		assertEquals(1, rows.size());
		ReuseEmp row = rows.get(0);
		assertEquals(Integer.valueOf(1), row.getId());
		assertEquals("张三", row.getName());
		assertNull(row.getStatus());
		assertNull(row.getSalary());
		assertNull(row.getDeptId());
	}

	@Test
	@DisplayName("投影-select(JoinCol.of/as):别名映射到VO,LEFT JOIN空值保留")
	public void testSelectJoinColAliasToVo() {
		LambdaQuery<EmpDeptVO> query = lightDao.lambdaQuery(EmpDeptVO.class)
				.select(JoinCol.of(ReuseEmp::getName).as("empName"),
						JoinCol.of(ReuseDept::getDeptName).as("deptName"),
						JoinCol.of(ReuseEmp::getSalary).as("salary"))
				.from(ReuseEmp.class).leftJoin(ReuseDept.class)
				.on(ReuseEmp::getDeptId, ReuseDept::getDeptId)
				.eq(ReuseEmp::getStatus, 1).orderByAsc(ReuseEmp::getId);
		List<EmpDeptVO> rows = query.find();
		assertEquals(4, rows.size());
		assertEquals("张三", rows.get(0).getEmpName());
		assertEquals("研发部", rows.get(0).getDeptName());
		assertEquals(0, new BigDecimal("1000").compareTo(rows.get(0).getSalary()));
		assertEquals("李四", rows.get(1).getEmpName());
		assertEquals("研发部", rows.get(1).getDeptName());
		// 赵六salary为null、周八无部门:LEFT JOIN下空值保留
		assertEquals("赵六", rows.get(2).getEmpName());
		assertEquals("市场部", rows.get(2).getDeptName());
		assertNull(rows.get(2).getSalary());
		assertEquals("周八", rows.get(3).getEmpName());
		assertNull(rows.get(3).getDeptName());
		assertEquals(0, new BigDecimal("6000").compareTo(rows.get(3).getSalary()));
	}

	@Test
	@DisplayName("投影-select(JoinCol.count/sum/as)+groupBy:聚合别名映射VO")
	public void testSelectJoinColGroupAggregateToVo() {
		LambdaQuery<DeptStatVO> query = lightDao.lambdaQuery(DeptStatVO.class)
				.select(JoinCol.of(ReuseDept::getDeptId).as("deptId"),
						JoinCol.count(ReuseEmp::getId).as("empCount"),
						JoinCol.sum(ReuseEmp::getSalary).as("totalSalary"))
				.from(ReuseEmp.class).leftJoin(ReuseDept.class)
				.on(ReuseEmp::getDeptId, ReuseDept::getDeptId)
				.groupBy(ReuseDept::getDeptId).orderByAsc("deptId");
		List<DeptStatVO> stats = query.find();
		assertEquals(4, stats.size());
		Map<Integer, DeptStatVO> byDept = new HashMap<>();
		for (DeptStatVO stat : stats) {
			byDept.put(stat.getDeptId(), stat);
		}
		assertEquals(2L, byDept.get(10).getEmpCount().longValue());
		assertEquals(0, new BigDecimal("3000").compareTo(byDept.get(10).getTotalSalary()));
		// dept20:3000+null,sum跳过null仍3000,count按行计2
		assertEquals(2L, byDept.get(20).getEmpCount().longValue());
		assertEquals(0, new BigDecimal("3000").compareTo(byDept.get(20).getTotalSalary()));
		assertEquals(1L, byDept.get(30).getEmpCount().longValue());
		assertEquals(0, new BigDecimal("5000").compareTo(byDept.get(30).getTotalSalary()));
		// 无部门分组(null键)同样聚合
		DeptStatVO noDept = byDept.get(null);
		assertNotNull(noDept);
		assertEquals(1L, noDept.getEmpCount().longValue());
		assertEquals(0, new BigDecimal("6000").compareTo(noDept.getTotalSalary()));
	}

	@Test
	@DisplayName("投影-selectAll():单表全字段;join通道dump主表字段并叠加JoinCol")
	public void testSelectAllSingleAndJoin() {
		// 单表selectAll:全字段返回
		LambdaQuery<ReuseEmp> singleQuery = lightDao.lambdaQuery(ReuseEmp.class)
				.selectAll().eq(ReuseEmp::getId, 1);
		List<ReuseEmp> single = singleQuery.find();
		assertEquals(1, single.size());
		assertEquals("张三", single.get(0).getName());
		assertEquals(0, new BigDecimal("1000").compareTo(single.get(0).getSalary()));

		// join通道selectAll():主表字段以别名.列 AS 属性输出,VO仅映射同名属性(salary),
		// 叠加JoinCol.deptName;empName未投影为null
		LambdaQuery<EmpDeptVO> joinQuery = lightDao.lambdaQuery(EmpDeptVO.class).selectAll()
				.select(JoinCol.of(ReuseDept::getDeptName).as("deptName"))
				.from(ReuseEmp.class).leftJoin(ReuseDept.class)
				.on(ReuseEmp::getDeptId, ReuseDept::getDeptId)
				.eq(ReuseEmp::getId, 1);
		List<EmpDeptVO> rows = joinQuery.find();
		assertEquals(1, rows.size());
		assertNull(rows.get(0).getEmpName());
		assertEquals("研发部", rows.get(0).getDeptName());
		assertEquals(0, new BigDecimal("1000").compareTo(rows.get(0).getSalary()));
	}

	@Test
	@DisplayName("投影-selectAll(Class):dump被join实体全部字段")
	public void testSelectAllJoinedEntity() {
		LambdaQuery<EmpDeptVO> query = lightDao.lambdaQuery(EmpDeptVO.class)
				.selectAll(ReuseDept.class)
				.from(ReuseEmp.class).leftJoin(ReuseDept.class)
				.on(ReuseEmp::getDeptId, ReuseDept::getDeptId)
				.eq(ReuseEmp::getId, 1);
		List<EmpDeptVO> rows = query.find();
		assertEquals(1, rows.size());
		assertEquals("研发部", rows.get(0).getDeptName());
		// 未dump主表字段:VO其余属性为null
		assertNull(rows.get(0).getEmpName());
		assertNull(rows.get(0).getSalary());

		// 未参与join的实体dump快速失败
		LambdaQuery<EmpDeptVO> badQuery = lightDao.lambdaQuery(EmpDeptVO.class)
				.selectAll(ReuseDept.class).from(ReuseEmp.class);
		assertThrows(DataAccessException.class, badQuery::find);
	}

	@Test
	@DisplayName("投影-selectAll(ExcludeCols):单表转unselect、join通道排除主表字段")
	public void testSelectAllExcludeColsSingleAndJoin() {
		// 单表通道:排除salary转EntityQuery.unselect
		LambdaQuery<ReuseEmp> singleQuery = lightDao.lambdaQuery(ReuseEmp.class)
				.selectAll(ExcludeCols.of(ReuseEmp::getSalary)).eq(ReuseEmp::getId, 1);
		List<ReuseEmp> single = singleQuery.find();
		assertEquals(1, single.size());
		assertEquals("张三", single.get(0).getName());
		assertEquals(Integer.valueOf(1), single.get(0).getStatus());
		assertNull(single.get(0).getSalary());

		// join通道:排除status/salary/deptId,保留id/name
		LambdaQuery<ReuseEmp> joinQuery = lightDao.lambdaQuery(ReuseEmp.class)
				.selectAll(ExcludeCols.of(ReuseEmp::getStatus, ReuseEmp::getSalary, ReuseEmp::getDeptId))
				.leftJoin(ReuseDept.class).on(ReuseEmp::getDeptId, ReuseDept::getDeptId)
				.eq(ReuseEmp::getId, 1);
		List<ReuseEmp> rows = joinQuery.find();
		assertEquals(1, rows.size());
		assertEquals(Integer.valueOf(1), rows.get(0).getId());
		assertEquals("张三", rows.get(0).getName());
		assertNull(rows.get(0).getStatus());
		assertNull(rows.get(0).getSalary());
		assertNull(rows.get(0).getDeptId());
	}

	@Test
	@DisplayName("投影-distinct:单表通道与join通道去重")
	public void testDistinctSingleAndJoin() {
		// 单表:select(status)+distinct,两个状态值
		LambdaQuery<ReuseEmp> singleQuery = lightDao.lambdaQuery(ReuseEmp.class)
				.select(ReuseEmp::getStatus).distinct();
		List<ReuseEmp> statuses = singleQuery.find();
		assertEquals(2, statuses.size());
		assertEquals(Arrays.asList(0, 1),
				statuses.stream().map(ReuseEmp::getStatus).sorted().collect(Collectors.toList()));
		assertNull(statuses.get(0).getId());

		// join:部门名去重,研发/市场/人事/null共4个
		LambdaQuery<EmpDeptVO> joinQuery = lightDao.lambdaQuery(EmpDeptVO.class).distinct()
				.select(JoinCol.of(ReuseDept::getDeptName).as("deptName"))
				.from(ReuseEmp.class).leftJoin(ReuseDept.class)
				.on(ReuseEmp::getDeptId, ReuseDept::getDeptId);
		List<EmpDeptVO> names = joinQuery.find();
		assertEquals(4, names.size());
		Set<String> values = names.stream().map(EmpDeptVO::getDeptName).collect(Collectors.toSet());
		assertTrue(values.contains("研发部"));
		assertTrue(values.contains("市场部"));
		assertTrue(values.contains("人事部"));
		assertTrue(values.contains(null));
	}

	// ==================== 复用残留专项 ====================

	@Test
	@DisplayName("复用1-find后追加eq再find:条件累积、参数pN递增不撞号")
	public void testReuseFindThenEqParamSequence() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class);
		assertEquals(6, query.find().size());

		query.eq(ReuseEmp::getStatus, 1);
		assertEquals(4, query.find().size());

		query.eq(ReuseEmp::getDeptId, 10);
		assertEquals(Arrays.asList(1, 2), ids(query.find()));

		query.eq(ReuseEmp::getId, 2);
		assertEquals(Arrays.asList(2), ids(query.find()));

		// 三次追加条件续号p1/p2/p3,值与条件一一对应,无撞号覆盖
		Map<String, Object> params = query.getParams();
		assertEquals(3, params.size());
		assertEquals(1, params.get("p1"));
		assertEquals(10, params.get("p2"));
		assertEquals(2, params.get("p3"));
	}

	@Test
	@DisplayName("复用2-count/find/exists/getOne混合终端交替执行")
	public void testReuseMixedTerminalsAlternate() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 1);
		assertEquals(4L, query.count());
		assertEquals(4, query.find().size());
		assertTrue(query.exists());

		// 追加条件收窄后各终端口径一致
		query.eq(ReuseEmp::getId, 1);
		ReuseEmp one = query.getOne();
		assertNotNull(one);
		assertEquals("张三", one.getName());
		assertEquals(1L, query.count());
		assertEquals(1, query.find().size());
		assertTrue(query.exists());
		assertEquals("张三", query.getOne().getName());

		// 继续收窄到空集:终端全部回到空语义,无上一轮残留
		query.eq(ReuseEmp::getId, 999);
		assertNull(query.getOne());
		assertEquals(0L, query.count());
		assertFalse(query.exists());
		assertTrue(query.find().isEmpty());
	}

	@Test
	@DisplayName("复用3-max后find/count再max:聚合注入还原、单表通道不被污染")
	public void testReuseMaxFindCountMax() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 1);
		assertEquals(0, new BigDecimal("6000").compareTo(query.max(ReuseEmp::getSalary)));

		// 聚合后find必须返回完整实体而非单行单列空壳
		List<ReuseEmp> rows = query.find();
		assertEquals(4, rows.size());
		assertTrue(rows.stream().allMatch(row -> row.getId() != null && row.getName() != null));
		assertEquals(4L, query.count());
		assertTrue(query.exists());

		// 再次聚合仍正确,且min同样不污染
		assertEquals(0, new BigDecimal("6000").compareTo(query.max(ReuseEmp::getSalary)));
		assertEquals(0, new BigDecimal("1000").compareTo(query.min(ReuseEmp::getSalary)));
		assertEquals(4, query.find().size());
		assertEquals(4L, query.count());
	}

	@Test
	@DisplayName("复用4-findColumns(A)后find再findColumns(B);getScalar后find")
	public void testReuseFindColumnsFindFindColumns() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class)
				.eq(ReuseEmp::getStatus, 1).orderByAsc(ReuseEmp::getId);
		assertEquals(Arrays.asList("张三", "李四", "赵六", "周八"), query.findColumns(ReuseEmp::getName));

		// 单列注入已还原:find返回完整实体
		List<ReuseEmp> rows = query.find();
		assertEquals(4, rows.size());
		assertEquals(Integer.valueOf(1), rows.get(0).getId());
		assertEquals("张三", rows.get(0).getName());
		assertEquals(0, new BigDecimal("1000").compareTo(rows.get(0).getSalary()));

		// 换列再取:不受上一次注入影响
		assertEquals(Arrays.asList(1, 2, 4, 6), query.findColumns(ReuseEmp::getId));
		List<BigDecimal> salaries = query.findColumns(ReuseEmp::getSalary);
		assertEquals(4, salaries.size());
		assertNull(salaries.get(2));
		assertEquals(4, query.find().size());

		// getScalar同样还原注入
		LambdaQuery<ReuseEmp> scalarQuery = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getId, 3);
		assertEquals("王五", scalarQuery.getScalar(ReuseEmp::getName));
		List<ReuseEmp> scalarRows = scalarQuery.find();
		assertEquals(1, scalarRows.size());
		assertEquals(0, new BigDecimal("3000").compareTo(scalarRows.get(0).getSalary()));
		assertEquals(Integer.valueOf(20), scalarRows.get(0).getDeptId());
	}

	@Test
	@DisplayName("复用5-findPage/findTop/findRandom/getFirst后find无limit残留")
	public void testReusePageTopRandomGetFirstThenFind() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class)
				.eq(ReuseEmp::getStatus, 1).orderByAsc(ReuseEmp::getId);

		Page<ReuseEmp> page = query.findPage(new Page(2, 1));
		assertEquals(4L, page.getRecordCount());
		assertEquals(2, page.getRows().size());
		assertEquals(4, query.find().size());

		assertEquals(Arrays.asList(1, 2), ids(query.findTop(2)));
		assertEquals(4, query.find().size());

		assertEquals(2, query.findRandom(2).size());
		assertEquals(4, query.find().size());

		assertEquals(Integer.valueOf(1), query.getFirst().getId());
		assertEquals(4, query.find().size());
	}

	@Test
	@DisplayName("复用6a-单表find后追加select(JoinCol)再find:普通条件在别名FROM下仍正确")
	public void testReuseSingleFindThenJoinColSwitchPlainConditions() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class)
				.eq(ReuseEmp::getStatus, 1).eq(ReuseEmp::getDeptId, 10);
		assertEquals(Arrays.asList(1, 2), ids(query.find()));

		// 执行中途切join通道:已装配的单表形态普通条件(无别名)在别名FROM下仍可解析
		query.select(JoinCol.of(ReuseEmp::getName).as("name"), JoinCol.of(ReuseEmp::getSalary).as("salary"));
		List<ReuseEmp> rows = query.find();
		assertEquals(2, rows.size());
		assertEquals("张三", rows.get(0).getName());
		assertEquals(0, new BigDecimal("1000").compareTo(rows.get(0).getSalary()));
		assertEquals("李四", rows.get(1).getName());
		assertEquals(0, new BigDecimal("2000").compareTo(rows.get(1).getSalary()));
		// 投影只含name/salary:未选字段为null
		assertNull(rows.get(0).getId());
		assertEquals(2L, query.count());
		assertTrue(query.exists());

		// 切换后新追加条件按别名形态装配,与旧条件混排仍正确
		query.eq(ReuseEmp::getId, 2);
		List<ReuseEmp> narrowed = query.find();
		assertEquals(1, narrowed.size());
		assertEquals("李四", narrowed.get(0).getName());
		String sql = query.getSql().replaceAll("\\s+", " ");
		assertTrue(sql.contains("FROM reuse_emp r1"), sql);
		assertTrue(sql.contains("STATUS = :p1"), sql);
		assertTrue(sql.contains("r1.ID = :p3"), sql);

		Page<ReuseEmp> page = query.findPage(new Page(2, 1));
		assertEquals(1L, page.getRecordCount());
		assertEquals(1, page.getRows().size());
	}

	@Test
	@DisplayName("复用6b-单表find(exists+OuterRef)后select(JoinCol)登记期拒绝,构建器保持单表可用")
	public void testReuseSingleFindThenJoinColSwitchOuterRefGuard() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class)
				.exists(ReuseDept.class, sub -> sub.eq(ReuseDept::getDeptName, "研发部")
						.eq(ReuseDept::getDeptId, OuterRef.of(ReuseEmp::getDeptId)));
		assertEquals(Arrays.asList(1, 2), ids(query.find()));

		// 单表形态OuterRef已固化为表名限定,select(JoinCol)切join通道会使其失效:
		// 登记期前置守卫在注入前拒绝,不污染构建器
		DataAccessException error = assertThrows(DataAccessException.class,
				() -> query.select(JoinCol.of(ReuseEmp::getName).as("name")));
		assertTrue(error.getMessage().contains("cannot switch to the join/SQL channel"), error.getMessage());

		// 拒绝后构建器未被污染,单表终端仍正常(无sticky残留)
		assertEquals(Arrays.asList(1, 2), ids(query.find()));
		assertEquals(2L, query.count());
		assertTrue(query.exists());
	}

	@Test
	@DisplayName("复用6c-notExists+OuterRef单表装配后切join通道同样被守卫拒绝")
	public void testReuseNotExistsOuterRefSwitchGuard() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class)
				.notExists(ReuseDept.class, sub -> sub.eq(ReuseDept::getDeptId, OuterRef.of(ReuseEmp::getDeptId)));
		assertEquals(Arrays.asList(6), ids(query.find()));

		DataAccessException error = assertThrows(DataAccessException.class,
				() -> query.select(JoinCol.of(ReuseEmp::getName).as("name")));
		assertTrue(error.getMessage().contains("cannot switch to the join/SQL channel"), error.getMessage());
		// 登记期拒绝后构建器保持单表可用
		assertEquals(Arrays.asList(6), ids(query.find()));
	}

	@Test
	@DisplayName("复用6d-单表exists装配后unionAll强制切通道:守卫拒绝而非坏SQL")
	public void testReuseOuterRefThenUnionForcesChannelGuard() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class)
				.exists(ReuseDept.class, sub -> sub.eq(ReuseDept::getDeptId, OuterRef.of(ReuseEmp::getDeptId)));
		assertEquals(Arrays.asList(1, 2, 3, 4, 5), ids(query.find()));

		// union强制两侧切join/SQL通道,单表形态OuterRef同样触发守卫
		LambdaQuery<ReuseEmp> branch = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 0);
		query.unionAll(branch);
		DataAccessException error = assertThrows(DataAccessException.class, query::find);
		assertTrue(error.getMessage().contains("cannot switch to the join/SQL channel"), error.getMessage());
	}

	@Test
	@DisplayName("复用7-find后leftJoin被assembled守卫拒绝")
	public void testReuseFindThenLeftJoinRejected() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 1);
		assertEquals(4, query.find().size());
		DataAccessException error = assertThrows(DataAccessException.class,
				() -> query.leftJoin(ReuseDept.class));
		assertTrue(error.getMessage().contains("after assemble"), error.getMessage());
		assertThrows(DataAccessException.class, () -> query.innerJoin(ReuseDept.class));
		assertThrows(DataAccessException.class, () -> query.from(ReuseEmp.class));
		// 拒绝后原单表查询不受影响
		assertEquals(4, query.find().size());
	}

	@Test
	@DisplayName("复用8-dataSource两次执行间切换:单表与join通道路由到第二库并可切回")
	public void testReuseDataSourceSwitchBetweenExecutions() {
		// 单表通道:主库4条→第二库2条→切回主库
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 1);
		assertEquals(4, query.find().size());

		query.dataSource(secondDataSource);
		List<ReuseEmp> secondRows = query.find();
		assertEquals(2, secondRows.size());
		Set<String> secondNames = secondRows.stream().map(ReuseEmp::getName).collect(Collectors.toSet());
		assertEquals(new HashSet<>(Arrays.asList("二号甲", "二号乙")), secondNames);
		assertEquals(2L, query.count());
		assertEquals(0, new BigDecimal("222").compareTo(query.max(ReuseEmp::getSalary)));

		query.dataSource(null);
		assertEquals(4, query.find().size());
		assertEquals(4L, query.count());

		// join通道同样路由
		LambdaQuery<ReuseEmp> joinQuery = lightDao.lambdaQuery(ReuseEmp.class)
				.leftJoin(ReuseDept.class).on(ReuseEmp::getDeptId, ReuseDept::getDeptId)
				.eq(ReuseEmp::getStatus, 1);
		assertEquals(4, joinQuery.find().size());
		joinQuery.dataSource(secondDataSource);
		List<ReuseEmp> joinSecond = joinQuery.find();
		assertEquals(2, joinSecond.size());
		assertEquals(2L, joinQuery.count());
		joinQuery.dataSource(null);
		assertEquals(4, joinQuery.find().size());
	}

	@Test
	@DisplayName("复用9a-聚合终端与findColumns交替:注入互不残留")
	public void testReuseAggregateFindColumnsAlternate() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getStatus, 1);
		assertEquals(0, new BigDecimal("6000").compareTo(query.max(ReuseEmp::getSalary)));
		assertEquals(Arrays.asList(1, 2, 4, 6), query.findColumns(ReuseEmp::getId));
		assertEquals(0, new BigDecimal("9000").compareTo(query.sum(ReuseEmp::getSalary)));
		assertEquals(Arrays.asList("张三", "李四", "赵六", "周八"), query.findColumns(ReuseEmp::getName));
		assertEquals(0, new BigDecimal("3000").compareTo(query.avg(ReuseEmp::getSalary)));
		assertEquals(4, query.find().size());
		assertEquals(4L, query.count());
	}

	@Test
	@DisplayName("复用9b-max被orderBy守卫拒绝后构建器仍可find/findColumns/count")
	public void testReuseRejectedMaxOrderByThenFind() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class)
				.eq(ReuseEmp::getStatus, 1).orderByAsc(ReuseEmp::getId);
		DataAccessException error = assertThrows(DataAccessException.class,
				() -> query.max(ReuseEmp::getSalary));
		assertTrue(error.getMessage().contains("orderBy"), error.getMessage());

		// 守卫在注入聚合列之前:被拒绝路径零残留
		assertEquals(4, query.find().size());
		assertEquals(Arrays.asList(1, 2, 4, 6), query.findColumns(ReuseEmp::getId));
		assertEquals(4L, query.count());
	}

	@Test
	@DisplayName("复用9c-空匹配聚合后exists/count/getOne不被污染成true/1/非null")
	public void testReuseEmptyMatchAggregateNoPollution() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getId, 999);
		assertNull(query.max(ReuseEmp::getSalary));
		assertNull(query.sum(ReuseEmp::getSalary));
		// 标量聚合恒返回一行(null),不得把构建器切成SQL通道使exists恒true、count恒1
		assertFalse(query.exists());
		assertEquals(0L, query.count());
		assertNull(query.getOne());
		assertTrue(query.find().isEmpty());
		assertNull(query.getFirst());
	}

	@Test
	@DisplayName("复用9d-exists+OuterRef单表find后聚合/单列终端保持单表形态")
	public void testReuseExistsOuterRefAggregateSingleTable() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class)
				.exists(ReuseDept.class, sub -> sub.eq(ReuseDept::getDeptName, "研发部")
						.eq(ReuseDept::getDeptId, OuterRef.of(ReuseEmp::getDeptId)));
		assertEquals(Arrays.asList(1, 2), ids(query.find()));

		// 单表聚合不切通道:表名限定OuterRef形态保持有效
		assertEquals(0, new BigDecimal("2000").compareTo(query.max(ReuseEmp::getSalary)));
		assertEquals(0, new BigDecimal("3000").compareTo(query.sum(ReuseEmp::getSalary)));
		assertEquals(0, new BigDecimal("1000").compareTo(query.min(ReuseEmp::getSalary)));
		assertEquals(Arrays.asList(1, 2), ids(query.find()));
		assertEquals(2L, query.count());
		assertEquals(Arrays.asList(1, 2), query.findColumns(ReuseEmp::getId));
		assertTrue(query.exists());
	}

	@Test
	@DisplayName("复用9e-单表find后selectAll()不切通道,仍返回完整实体")
	public void testReuseSelectAllStaysSingleTable() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class).eq(ReuseEmp::getId, 1);
		assertEquals(1, query.find().size());
		query.selectAll();
		assertFalse(query.isJoinMode());
		List<ReuseEmp> rows = query.find();
		assertEquals(1, rows.size());
		assertEquals("张三", rows.get(0).getName());
		assertEquals(0, new BigDecimal("1000").compareTo(rows.get(0).getSalary()));
		assertEquals(Integer.valueOf(10), rows.get(0).getDeptId());
		assertEquals(1L, query.count());
	}

	@Test
	@DisplayName("复用9f-join通道find/count/findPage/findTop/findRandom/exists交替无残留")
	public void testReuseJoinChannelTerminalsAlternate() {
		LambdaQuery<ReuseEmp> query = lightDao.lambdaQuery(ReuseEmp.class)
				.leftJoin(ReuseDept.class).on(ReuseEmp::getDeptId, ReuseDept::getDeptId)
				.eq(ReuseEmp::getStatus, 1).orderByAsc(ReuseEmp::getId);
		assertEquals(4, query.find().size());
		assertEquals(4L, query.count());

		Page<ReuseEmp> page = query.findPage(new Page(2, 1));
		assertEquals(4L, page.getRecordCount());
		assertEquals(2, page.getRows().size());
		assertEquals(Arrays.asList(1, 2), ids(page.getRows()));

		assertEquals(Arrays.asList(1, 2), ids(query.findTop(2)));
		assertEquals(2, query.findRandom(2).size());
		assertTrue(query.exists());
		// 各终端交替后find仍全量,无limit/投影残留
		List<ReuseEmp> rows = query.find();
		assertEquals(4, rows.size());
		assertTrue(rows.stream().allMatch(row -> row.getId() != null && row.getName() != null));
	}
}
