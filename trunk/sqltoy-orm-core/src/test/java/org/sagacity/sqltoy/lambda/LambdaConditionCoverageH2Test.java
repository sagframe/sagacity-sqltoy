package org.sagacity.sqltoy.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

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
import org.sagacity.sqltoy.lambda.toolkit.ValueFilter;

/**
 * @description lambda条件API细粒度功能覆盖+复用残留专项(H2内存库,只读数据集,@BeforeAll一次性建表插数,各用例不改动数据):
 *              补齐既有测试未覆盖/覆盖不足的边界——BigDecimal/LocalDateTime typed比较、between边界相等与反向区间、
 *              like族%/_/\转义与方向(尤其likeExactLeft/Right含%、likeLeft/Right值含%的调用方通配符契约)、
 *              in/notIn含null元素的三值逻辑与去重、inSql跨表子查询、inb三列OR-of-ANDs与null行守卫、
 *              eqStrict执行级恒假、全部IfPresent语法糖null/空跳过与非空生效、condition=false全重载跳过且不污染、
 *              strict/valueFilter/typeCheck(false)执行级、以及同一构建器"执行后追加条件"的复用残留(参数续号/OR挂起衔接/混合终端)。
 * @author zhongxuchen
 */
@DisplayName("lambda条件API细粒度覆盖与复用残留(H2)")
public class LambdaConditionCoverageH2Test {

	private static final String URL = "jdbc:h2:mem:lambdacondcov;DB_CLOSE_DELAY=-1";
	private static LightDao lightDao;

	@Entity(tableName = "cc_emp")
	public static class Emp implements Serializable {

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

		@Column(name = "TYPE")
		private String type;

		@Column(name = "CREATE_TIME")
		private LocalDateTime createTime;

		@Column(name = "HASH")
		private byte[] hash;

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

		public String getType() {
			return type;
		}

		public void setType(String type) {
			this.type = type;
		}

		public LocalDateTime getCreateTime() {
			return createTime;
		}

		public void setCreateTime(LocalDateTime createTime) {
			this.createTime = createTime;
		}

		public byte[] getHash() {
			return hash;
		}

		public void setHash(byte[] hash) {
			this.hash = hash;
		}

		/**
		 * 非映射属性(无@Column),用于eqStrict null仍校验字段合法性的守卫测试
		 */
		public String getHelper() {
			return name;
		}
	}

	@Entity(tableName = "cc_dept")
	public static class Dept implements Serializable {

		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "DEPT_ID")
		private Integer deptId;

		@Column(name = "USER_ID")
		private Integer userId;

		@Column(name = "DEPT_STATUS")
		private Integer deptStatus;

		@Column(name = "DEPT_NAME")
		private String deptName;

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

		public Integer getDeptStatus() {
			return deptStatus;
		}

		public void setDeptStatus(Integer deptStatus) {
			this.deptStatus = deptStatus;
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
			st.execute("drop table if exists cc_emp");
			st.execute("drop table if exists cc_dept");
			st.execute("create table cc_emp (id int primary key, name varchar(100), status int, "
					+ "salary numeric(10,2), type varchar(20), create_time timestamp, hash varbinary(64))");
			st.execute("create table cc_dept (dept_id int primary key, user_id int, dept_status int, dept_name varchar(50))");
			// name含%/_/\特殊字符;status/salary/type/create_time/hash含null与边界值
			st.execute("insert into cc_emp values (1,'50%off',1,1000.00,'A','2024-01-01 10:00:00',X'0102')");
			st.execute("insert into cc_emp values (2,'off50%',1,2000.00,'B','2024-06-01 10:00:00',X'0304')");
			st.execute("insert into cc_emp values (3,'x50%y',0,3000.00,'A','2025-01-01 10:00:00',X'0506')");
			st.execute("insert into cc_emp values (4,'a_b',0,2000.00,'B','2024-06-01 10:00:00',null)");
			st.execute("insert into cc_emp values (5,'axb',null,null,null,null,null)");
			st.execute("insert into cc_emp values (6,'C:\\Users',1,4000.00,'A','2025-06-01 10:00:00',X'0708')");
			st.execute("insert into cc_emp values (7,'end:C:\\',0,5000.00,'C','2026-01-01 10:00:00',null)");
			st.execute("insert into cc_dept values (100,1,1,'d1')");
			st.execute("insert into cc_dept values (101,2,1,'d2')");
			st.execute("insert into cc_dept values (102,3,0,'d3')");
			st.execute("insert into cc_dept values (103,6,1,'d4')");
		}
		JdbcDataSource dataSource = new JdbcDataSource();
		dataSource.setURL(URL);
		dataSource.setUser("sa");
		SqlToyContext context = new SqlToyContext();
		context.setDefaultDataSource(dataSource);
		context.initialize();
		lightDao = new DefaultLightDaoImpl(context);
	}

	private static List<Integer> ids(List<Emp> rows) {
		return rows.stream().map(Emp::getId).sorted().collect(Collectors.toList());
	}

	// ==================== 比较条件族:typed值与边界 ====================

	@Test
	@DisplayName("eq:String/Integer/BigDecimal/LocalDateTime typed等值")
	public void testEqVariants() {
		assertEquals(Arrays.asList(4), ids(lightDao.lambdaQuery(Emp.class).eq(Emp::getName, "a_b").find()));
		assertEquals(Arrays.asList(1, 2, 6), ids(lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1).find()));
		assertEquals(Arrays.asList(2, 4),
				ids(lightDao.lambdaQuery(Emp.class).eq(Emp::getSalary, new BigDecimal("2000.00")).find()));
		assertEquals(Arrays.asList(1, 3, 6), ids(lightDao.lambdaQuery(Emp.class).eq(Emp::getType, "A").find()));
		assertEquals(Arrays.asList(2, 4), ids(lightDao.lambdaQuery(Emp.class)
				.eq(Emp::getCreateTime, LocalDateTime.of(2024, 6, 1, 10, 0, 0)).find()));
	}

	@Test
	@DisplayName("ne:不等值且null行按三值逻辑排除")
	public void testNeVariants() {
		assertEquals(Arrays.asList(3, 4, 7), ids(lightDao.lambdaQuery(Emp.class).ne(Emp::getStatus, 1).find()));
		assertEquals(Arrays.asList(1, 2, 3, 5, 6, 7),
				ids(lightDao.lambdaQuery(Emp.class).ne(Emp::getName, "a_b").find()));
		assertEquals(Arrays.asList(1, 3, 6, 7),
				ids(lightDao.lambdaQuery(Emp.class).ne(Emp::getSalary, new BigDecimal("2000")).find()));
	}

	@Test
	@DisplayName("gt/ge:BigDecimal与LocalDateTime大于/大于等于(含边界)")
	public void testGtGe() {
		assertEquals(Arrays.asList(3, 6, 7),
				ids(lightDao.lambdaQuery(Emp.class).gt(Emp::getSalary, new BigDecimal("2000")).find()));
		assertEquals(Arrays.asList(2, 3, 4, 6, 7),
				ids(lightDao.lambdaQuery(Emp.class).ge(Emp::getSalary, new BigDecimal("2000")).find()));
		assertEquals(Arrays.asList(7), ids(lightDao.lambdaQuery(Emp.class)
				.gt(Emp::getCreateTime, LocalDateTime.of(2025, 6, 1, 10, 0, 0)).find()));
		assertEquals(Arrays.asList(2, 3, 4, 6, 7), ids(lightDao.lambdaQuery(Emp.class)
				.ge(Emp::getCreateTime, LocalDateTime.of(2024, 6, 1, 10, 0, 0)).find()));
	}

	@Test
	@DisplayName("lt/le:BigDecimal与LocalDateTime小于/小于等于(含边界)")
	public void testLtLe() {
		assertEquals(Arrays.asList(1, 2, 4),
				ids(lightDao.lambdaQuery(Emp.class).lt(Emp::getSalary, new BigDecimal("3000")).find()));
		assertEquals(Arrays.asList(1, 2, 4),
				ids(lightDao.lambdaQuery(Emp.class).le(Emp::getSalary, new BigDecimal("2000")).find()));
		assertEquals(Arrays.asList(1, 2, 4), ids(lightDao.lambdaQuery(Emp.class)
				.lt(Emp::getCreateTime, LocalDateTime.of(2025, 1, 1, 10, 0, 0)).find()));
		assertEquals(Arrays.asList(1, 2, 4), ids(lightDao.lambdaQuery(Emp.class)
				.le(Emp::getCreateTime, LocalDateTime.of(2024, 6, 1, 10, 0, 0)).find()));
	}

	@Test
	@DisplayName("between/notBetween:边界相等、单点区间、反向区间、日期区间、null排除")
	public void testBetweenBoundary() {
		assertEquals(Arrays.asList(2, 3, 4),
				ids(lightDao.lambdaQuery(Emp.class).between(Emp::getSalary, 2000, 3000).find()));
		// 上下限相等:单点区间
		assertEquals(Arrays.asList(2, 4),
				ids(lightDao.lambdaQuery(Emp.class).between(Emp::getSalary, 2000, 2000).find()));
		// 反向区间(val1>val2):恒空
		assertTrue(lightDao.lambdaQuery(Emp.class).between(Emp::getSalary, 3000, 2000).find().isEmpty());
		// notBetween排除边界且null行被三值逻辑排除
		assertEquals(Arrays.asList(1, 6, 7),
				ids(lightDao.lambdaQuery(Emp.class).notBetween(Emp::getSalary, 2000, 3000).find()));
		assertEquals(Arrays.asList(1, 2, 4), ids(lightDao.lambdaQuery(Emp.class)
				.between(Emp::getCreateTime, LocalDateTime.of(2024, 1, 1, 10, 0, 0),
						LocalDateTime.of(2024, 6, 1, 10, 0, 0))
				.find()));
		assertEquals(Arrays.asList(6, 7), ids(lightDao.lambdaQuery(Emp.class)
				.notBetween(Emp::getCreateTime, LocalDateTime.of(2024, 1, 1, 10, 0, 0),
						LocalDateTime.of(2025, 1, 1, 10, 0, 0))
				.find()));
	}

	// ==================== like族:转义与方向(重点) ====================

	@Test
	@DisplayName("like族%字面量:likeExact/ExactRight/ExactLeft方向与字面%")
	public void testLikePercentDirection() {
		// 值含%:like按调用方通配符契约→前缀匹配
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(Emp.class).like(Emp::getName, "50%").find()));
		// likeExact:%按字面量,包含匹配
		assertEquals(Arrays.asList(1, 2, 3),
				ids(lightDao.lambdaQuery(Emp.class).likeExact(Emp::getName, "50%").find()));
		// likeExactRight:前缀+字面%
		assertEquals(Arrays.asList(1),
				ids(lightDao.lambdaQuery(Emp.class).likeExactRight(Emp::getName, "50%").find()));
		// likeExactLeft:后缀+字面%
		assertEquals(Arrays.asList(2),
				ids(lightDao.lambdaQuery(Emp.class).likeExactLeft(Emp::getName, "50%").find()));
	}

	@Test
	@DisplayName("like族_字面量:like/likeExact/notLike与_+%混合通配")
	public void testLikeUnderscore() {
		assertEquals(Arrays.asList(4), ids(lightDao.lambdaQuery(Emp.class).like(Emp::getName, "a_b").find()));
		assertEquals(Arrays.asList(4), ids(lightDao.lambdaQuery(Emp.class).likeExact(Emp::getName, "a_b").find()));
		// notLike取反:axb不被_通配误排除
		assertEquals(Arrays.asList(1, 2, 3, 5, 6, 7),
				ids(lightDao.lambdaQuery(Emp.class).notLike(Emp::getName, "a_b").find()));
		// 值含%时_仍按字面量、%按通配符:a_%→以a_开头
		assertEquals(Arrays.asList(4), ids(lightDao.lambdaQuery(Emp.class).like(Emp::getName, "a_%").find()));
	}

	@Test
	@DisplayName("like族反斜杠:likeRight/like/likeLeft方向不降级")
	public void testLikeBackslash() {
		assertEquals(Arrays.asList(6), ids(lightDao.lambdaQuery(Emp.class).likeRight(Emp::getName, "C:\\").find()));
		assertEquals(Arrays.asList(6, 7), ids(lightDao.lambdaQuery(Emp.class).like(Emp::getName, "C:\\").find()));
		assertEquals(Arrays.asList(7), ids(lightDao.lambdaQuery(Emp.class).likeLeft(Emp::getName, "C:\\").find()));
	}

	@Test
	@DisplayName("likeLeft/likeRight值含%:沿用调用方通配符契约不再二次包装")
	public void testLikeCallerWildcardDirection() {
		// 值已含%说明调用方自带通配符:likeRight("50%")→前缀;likeLeft("50%")不再补左%,沿用"50%"前缀模式
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(Emp.class).likeRight(Emp::getName, "50%").find()));
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(Emp.class).likeLeft(Emp::getName, "50%").find()));
		// 调用方双侧通配:包含50
		assertEquals(Arrays.asList(1, 2, 3), ids(lightDao.lambdaQuery(Emp.class).like(Emp::getName, "%50%").find()));
	}

	@Test
	@DisplayName("like空串:%%匹配全部非null名称")
	public void testLikeEmptyString() {
		assertEquals(7, lightDao.lambdaQuery(Emp.class).like(Emp::getName, "").count());
	}

	// ==================== in/notIn:集合/变参/null元素/去重 ====================

	@Test
	@DisplayName("in:集合/变参/单元素/String集合")
	public void testInFamily() {
		assertEquals(Arrays.asList(1, 2), ids(lightDao.lambdaQuery(Emp.class).in(Emp::getId, Arrays.asList(1, 2)).find()));
		assertEquals(Arrays.asList(3, 4), ids(lightDao.lambdaQuery(Emp.class).in(Emp::getId, 3, 4).find()));
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(Emp.class).in(Emp::getId, Arrays.asList(1)).find()));
		assertEquals(Arrays.asList(5), ids(lightDao.lambdaQuery(Emp.class).in(Emp::getId, 5).find()));
		assertEquals(Arrays.asList(1, 2, 3, 4, 6),
				ids(lightDao.lambdaQuery(Emp.class).in(Emp::getType, Arrays.asList("A", "B")).find()));
	}

	@Test
	@DisplayName("in含null元素:null不匹配任何行、重复元素去重")
	public void testInNullElements() {
		assertEquals(Arrays.asList(1),
				ids(lightDao.lambdaQuery(Emp.class).in(Emp::getId, Arrays.asList(1, null)).find()));
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(Emp.class).in(Emp::getId, 1, null).find()));
		assertTrue(lightDao.lambdaQuery(Emp.class).in(Emp::getId, Arrays.asList((Integer) null)).find().isEmpty());
		assertEquals(Arrays.asList(1, 2),
				ids(lightDao.lambdaQuery(Emp.class).in(Emp::getId, Arrays.asList(1, 1, 2)).find()));
	}

	@Test
	@DisplayName("notIn:集合/变参排除、null行排除")
	public void testNotInFamily() {
		assertEquals(Arrays.asList(7),
				ids(lightDao.lambdaQuery(Emp.class).notIn(Emp::getId, Arrays.asList(1, 2, 3, 4, 5, 6)).find()));
		assertEquals(Arrays.asList(7), ids(lightDao.lambdaQuery(Emp.class).notIn(Emp::getId, 1, 2, 3, 4, 5, 6).find()));
		assertEquals(Arrays.asList(3, 4, 7),
				ids(lightDao.lambdaQuery(Emp.class).notIn(Emp::getStatus, Arrays.asList(1)).find()));
	}

	@Test
	@DisplayName("notIn含null元素:NOT IN三值逻辑恒空")
	public void testNotInNullThreeValued() {
		assertTrue(lightDao.lambdaQuery(Emp.class).notIn(Emp::getId, Arrays.asList(1, null)).find().isEmpty());
		assertTrue(lightDao.lambdaQuery(Emp.class).notIn(Emp::getId, Arrays.asList((Integer) null)).find().isEmpty());
		assertTrue(lightDao.lambdaQuery(Emp.class).notIn(Emp::getId, 1, null).find().isEmpty());
	}

	@Test
	@DisplayName("inSql:跨表子查询带paramMap、与前后条件组合、字面量子查询")
	public void testInSql() {
		Map<String, Object> subParams = new HashMap<>();
		subParams.put("deptStatus", 1);
		assertEquals(Arrays.asList(1, 2, 6), ids(lightDao.lambdaQuery(Emp.class)
				.inSql(Emp::getId, "select user_id from cc_dept where dept_status = :deptStatus", subParams).find()));
		// 与前后条件组合:外部参数名与内部pN不撞号
		assertEquals(Arrays.asList(1, 2), ids(lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1)
				.inSql(Emp::getId, "select user_id from cc_dept where dept_status = :deptStatus", subParams)
				.lt(Emp::getId, 5).find()));
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(Emp.class)
				.inSql(Emp::getId, "select user_id from cc_dept where dept_id = 100").find()));
	}

	// ==================== inb:多列元组 ====================

	@Test
	@DisplayName("inb两列:OR-of-ANDs、重复元组、与eq组合续号")
	public void testInbTwoCol() {
		assertEquals(Arrays.asList(1, 3), ids(lightDao.lambdaQuery(Emp.class)
				.inb(Emp::getId, Emp::getStatus, Arrays.asList(new Object[] { 1, 1 }, new Object[] { 3, 0 })).find()));
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(Emp.class)
				.inb(Emp::getId, Emp::getStatus, Arrays.asList(new Object[] { 1, 1 }, new Object[] { 1, 1 })).find()));
		assertEquals(Arrays.asList(1, 2), ids(lightDao.lambdaQuery(Emp.class)
				.inb(Emp::getId, Emp::getStatus, Arrays.asList(new Object[] { 1, 1 }, new Object[] { 2, 1 }))
				.eq(Emp::getStatus, 1).find()));
	}

	@Test
	@DisplayName("inb三列:多列OR-of-ANDs执行")
	public void testInbThreeCol() {
		List<LambdaFn<Emp, ?>> cols = Arrays.asList(Emp::getId, Emp::getStatus, Emp::getType);
		List<Object[]> vals = Arrays.asList(new Object[] { 1, 1, "A" }, new Object[] { 4, 0, "B" });
		assertEquals(Arrays.asList(1, 4), ids(lightDao.lambdaQuery(Emp.class).inb(cols, vals).find()));
	}

	@Test
	@DisplayName("inb单列:退化为普通IN")
	public void testInbSingleCol() {
		List<LambdaFn<Emp, ?>> cols = Arrays.asList(Emp::getId);
		List<Object[]> vals = Arrays.asList(new Object[] { 1 }, new Object[] { 2 }, new Object[] { 3 });
		assertEquals(Arrays.asList(1, 2, 3), ids(lightDao.lambdaQuery(Emp.class).inb(cols, vals).find()));
	}

	@Test
	@DisplayName("inb守卫:null元组行装配期快速失败")
	public void testInbNullRowGuard() {
		List<Object[]> nullRow = new ArrayList<>();
		nullRow.add(null);
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).inb(Emp::getId, Emp::getStatus, nullRow);
		assertThrows(DataAccessException.class, q::find);
	}

	// ==================== eqStrict ====================

	@Test
	@DisplayName("eqStrict执行级:null恒假1=0、非null等价eq、or衔接、condition=false跳过")
	public void testEqStrict() {
		assertTrue(lightDao.lambdaQuery(Emp.class).eqStrict(Emp::getName, null).find().isEmpty());
		assertEquals(Arrays.asList(1, 2, 6),
				ids(lightDao.lambdaQuery(Emp.class).eqStrict(Emp::getName, null).or().eq(Emp::getStatus, 1).find()));
		assertEquals(Arrays.asList(4), ids(lightDao.lambdaQuery(Emp.class).eqStrict(Emp::getName, "a_b").find()));
		assertEquals(Arrays.asList(1, 2, 6), ids(lightDao.lambdaQuery(Emp.class)
				.eqStrict(false, Emp::getName, null).eq(Emp::getStatus, 1).find()));
	}

	@Test
	@DisplayName("eqStrict null仍校验字段合法性:非映射属性不被1=0掩盖")
	public void testEqStrictUnmappedGuard() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eqStrict(Emp::getHelper, null);
		assertThrows(DataAccessException.class, q::find);
	}

	// ==================== IfPresent语法糖 ====================

	@Test
	@DisplayName("eqIfPresent:null跳过、0非空生效")
	public void testEqIfPresent() {
		assertEquals(7, lightDao.lambdaQuery(Emp.class).eqIfPresent(Emp::getStatus, null).count());
		assertEquals(Arrays.asList(3, 4, 7), ids(lightDao.lambdaQuery(Emp.class).eqIfPresent(Emp::getStatus, 0).find()));
	}

	@Test
	@DisplayName("neIfPresent:null跳过、非空生效")
	public void testNeIfPresent() {
		assertEquals(7, lightDao.lambdaQuery(Emp.class).neIfPresent(Emp::getStatus, null).count());
		assertEquals(Arrays.asList(3, 4, 7), ids(lightDao.lambdaQuery(Emp.class).neIfPresent(Emp::getStatus, 1).find()));
	}

	@Test
	@DisplayName("gtIfPresent:null跳过、非空生效")
	public void testGtIfPresent() {
		assertEquals(7, lightDao.lambdaQuery(Emp.class).gtIfPresent(Emp::getSalary, null).count());
		assertEquals(Arrays.asList(3, 6, 7),
				ids(lightDao.lambdaQuery(Emp.class).gtIfPresent(Emp::getSalary, 2000).find()));
	}

	@Test
	@DisplayName("geIfPresent:null跳过、非空生效")
	public void testGeIfPresent() {
		assertEquals(7, lightDao.lambdaQuery(Emp.class).geIfPresent(Emp::getSalary, null).count());
		assertEquals(Arrays.asList(2, 3, 4, 6, 7),
				ids(lightDao.lambdaQuery(Emp.class).geIfPresent(Emp::getSalary, 2000).find()));
	}

	@Test
	@DisplayName("ltIfPresent:null跳过、非空生效")
	public void testLtIfPresent() {
		assertEquals(7, lightDao.lambdaQuery(Emp.class).ltIfPresent(Emp::getSalary, null).count());
		assertEquals(Arrays.asList(1, 2, 4),
				ids(lightDao.lambdaQuery(Emp.class).ltIfPresent(Emp::getSalary, 3000).find()));
	}

	@Test
	@DisplayName("leIfPresent:null跳过、非空生效")
	public void testLeIfPresent() {
		assertEquals(7, lightDao.lambdaQuery(Emp.class).leIfPresent(Emp::getSalary, null).count());
		assertEquals(Arrays.asList(1, 2, 4),
				ids(lightDao.lambdaQuery(Emp.class).leIfPresent(Emp::getSalary, 2000).find()));
	}

	@Test
	@DisplayName("likeIfPresent:null/空串/空白跳过、非空白生效")
	public void testLikeIfPresent() {
		assertEquals(7, lightDao.lambdaQuery(Emp.class).likeIfPresent(Emp::getName, null).count());
		assertEquals(7, lightDao.lambdaQuery(Emp.class).likeIfPresent(Emp::getName, "").count());
		assertEquals(7, lightDao.lambdaQuery(Emp.class).likeIfPresent(Emp::getName, "  ").count());
		assertEquals(Arrays.asList(1), ids(lightDao.lambdaQuery(Emp.class).likeIfPresent(Emp::getName, "50%").find()));
	}

	@Test
	@DisplayName("inIfPresent(Collection):null/空集合跳过、非空生效")
	public void testInIfPresentCollection() {
		assertEquals(7, lightDao.lambdaQuery(Emp.class).inIfPresent(Emp::getId, (Collection<?>) null).count());
		assertEquals(7, lightDao.lambdaQuery(Emp.class).inIfPresent(Emp::getId, Collections.emptyList()).count());
		assertEquals(Arrays.asList(1, 2),
				ids(lightDao.lambdaQuery(Emp.class).inIfPresent(Emp::getId, Arrays.asList(1, 2)).find()));
	}

	@Test
	@DisplayName("inIfPresent(varargs):null数组/空数组跳过、非空生效")
	public void testInIfPresentVarargs() {
		Object[] nullArr = null;
		assertEquals(7, lightDao.lambdaQuery(Emp.class).inIfPresent(Emp::getId, nullArr).count());
		assertEquals(7, lightDao.lambdaQuery(Emp.class).inIfPresent(Emp::getId, new Object[0]).count());
		assertEquals(Arrays.asList(1, 2), ids(lightDao.lambdaQuery(Emp.class).inIfPresent(Emp::getId, 1, 2).find()));
	}

	@Test
	@DisplayName("notInIfPresent(Collection):null/空集合跳过、非空生效")
	public void testNotInIfPresentCollection() {
		assertEquals(7, lightDao.lambdaQuery(Emp.class).notInIfPresent(Emp::getId, (Collection<?>) null).count());
		assertEquals(7, lightDao.lambdaQuery(Emp.class).notInIfPresent(Emp::getId, Collections.emptyList()).count());
		assertEquals(Arrays.asList(7), ids(lightDao.lambdaQuery(Emp.class)
				.notInIfPresent(Emp::getId, Arrays.asList(1, 2, 3, 4, 5, 6)).find()));
	}

	@Test
	@DisplayName("notInIfPresent(varargs):null数组/空数组跳过、非空生效")
	public void testNotInIfPresentVarargs() {
		Object[] nullArr = null;
		assertEquals(7, lightDao.lambdaQuery(Emp.class).notInIfPresent(Emp::getId, nullArr).count());
		assertEquals(7, lightDao.lambdaQuery(Emp.class).notInIfPresent(Emp::getId, new Object[0]).count());
		assertEquals(Arrays.asList(7),
				ids(lightDao.lambdaQuery(Emp.class).notInIfPresent(Emp::getId, 1, 2, 3, 4, 5, 6).find()));
	}

	@Test
	@DisplayName("betweenIfPresent(两参):双null跳过、仅下限ge、仅上限le、双边界between")
	public void testBetweenIfPresentTwoParams() {
		assertEquals(7, lightDao.lambdaQuery(Emp.class).betweenIfPresent(Emp::getSalary, null, null).count());
		assertEquals(Arrays.asList(3, 6, 7),
				ids(lightDao.lambdaQuery(Emp.class).betweenIfPresent(Emp::getSalary, 2500, null).find()));
		assertEquals(Arrays.asList(1, 2, 4),
				ids(lightDao.lambdaQuery(Emp.class).betweenIfPresent(Emp::getSalary, null, 2000).find()));
		assertEquals(Arrays.asList(2, 3, 4),
				ids(lightDao.lambdaQuery(Emp.class).betweenIfPresent(Emp::getSalary, 2000, 3000).find()));
	}

	@Test
	@DisplayName("betweenIfPresent(数组):null/空/单元素/含null/双边界全形态")
	public void testBetweenIfPresentArray() {
		assertEquals(7, lightDao.lambdaQuery(Emp.class).betweenIfPresent(Emp::getSalary, (Object[]) null).count());
		assertEquals(7, lightDao.lambdaQuery(Emp.class).betweenIfPresent(Emp::getSalary, new Object[0]).count());
		assertEquals(Arrays.asList(3, 6, 7),
				ids(lightDao.lambdaQuery(Emp.class).betweenIfPresent(Emp::getSalary, new Object[] { 2500 }).find()));
		assertEquals(Arrays.asList(3, 6, 7), ids(lightDao.lambdaQuery(Emp.class)
				.betweenIfPresent(Emp::getSalary, new Object[] { 2500, null }).find()));
		assertEquals(Arrays.asList(1, 2, 4), ids(lightDao.lambdaQuery(Emp.class)
				.betweenIfPresent(Emp::getSalary, new Object[] { null, 2000 }).find()));
		assertEquals(Arrays.asList(2, 3, 4), ids(lightDao.lambdaQuery(Emp.class)
				.betweenIfPresent(Emp::getSalary, new Object[] { 2000, 3000 }).find()));
		assertEquals(7, lightDao.lambdaQuery(Emp.class)
				.betweenIfPresent(Emp::getSalary, new Object[] { null, null }).count());
	}

	// ==================== condition=false全重载 ====================

	@Test
	@DisplayName("condition=false全重载跳过且不污染:嵌套/消费函数不被调用")
	public void testConditionFalseAllOverloads() {
		AtomicBoolean nestedCalled = new AtomicBoolean(false);
		AtomicBoolean acceptCalled = new AtomicBoolean(false);
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class)
				.eq(false, Emp::getStatus, 0)
				.ne(false, Emp::getStatus, 0)
				.gt(false, Emp::getSalary, 0)
				.ge(false, Emp::getSalary, 0)
				.lt(false, Emp::getSalary, 99999)
				.le(false, Emp::getSalary, 99999)
				.between(false, Emp::getSalary, 0, 99999)
				.notBetween(false, Emp::getSalary, 0, 99999)
				.like(false, Emp::getName, "x")
				.notLike(false, Emp::getName, "x")
				.likeLeft(false, Emp::getName, "x")
				.likeRight(false, Emp::getName, "x")
				.likeExact(false, Emp::getName, "x")
				.likeExactLeft(false, Emp::getName, "x")
				.likeExactRight(false, Emp::getName, "x")
				.isNull(false, Emp::getStatus)
				.isNotNull(false, Emp::getStatus)
				.in(false, Emp::getId, (Collection<?>) null)
				.in(false, Emp::getId, new Object[0])
				.notIn(false, Emp::getId, (Collection<?>) null)
				.notIn(false, Emp::getId, new Object[0])
				.inSql(false, Emp::getId, null, null)
				.inb(false, Emp::getId, Emp::getStatus, Collections.<Object[]>emptyList())
				.eqStrict(false, Emp::getName, null)
				.and(false)
				.or(false)
				.and(false, n -> n.eq(Emp::getId, 1))
				.or(false, n -> n.eq(Emp::getId, 1))
				.nested(false, n -> {
					nestedCalled.set(true);
					return n.eq(Emp::getId, 1);
				})
				.not(false, n -> n.eq(Emp::getId, 1))
				.accept(false, n -> acceptCalled.set(true))
				.last(false, "limit 1")
				.groupBy(false, Emp::getStatus)
				.orderByAsc(false, Emp::getId)
				.having(false, "count(*) > 1", null)
				.eq(Emp::getStatus, 1);
		assertEquals(Arrays.asList(1, 2, 6), ids(q.find()));
		assertFalse(nestedCalled.get(), "condition=false的嵌套函数不应被调用");
		assertFalse(acceptCalled.get(), "condition=false的消费函数不应被调用");
	}

	@Test
	@DisplayName("显式or()后接condition=false/IfPresent空条件:OR清理不扩大结果(执行级)")
	public void testOrCleanupAfterSkippedExecution() {
		// 多个被跳过条件依次取消挂起OR,最终eq1 AND eq0恒空
		assertTrue(lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1).or()
				.eq(false, Emp::getName, "x").or()
				.inIfPresent(Emp::getId, Collections.emptyList()).or()
				.between(false, Emp::getSalary, 1, 2).eq(Emp::getStatus, 0).find().isEmpty());
		// 被跳过条件取消OR后,后续条件按AND衔接
		assertEquals(Arrays.asList(1, 2, 6), ids(lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1).or()
				.eqIfPresent(Emp::getName, null).eq(Emp::getStatus, 1).find()));
	}

	// ==================== 逻辑连接/嵌套/accept/last ====================

	@Test
	@DisplayName("显式and()/or()连接符与前导连接符剔除(执行级)")
	public void testExplicitConnectors() {
		assertEquals(Arrays.asList(1),
				ids(lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1).and().eq(Emp::getId, 1).find()));
		assertEquals(Arrays.asList(1, 2, 6), ids(lightDao.lambdaQuery(Emp.class).or().eq(Emp::getStatus, 1).find()));
		assertEquals(Arrays.asList(1, 2, 6), ids(lightDao.lambdaQuery(Emp.class).and().eq(Emp::getStatus, 1).find()));
	}

	@Test
	@DisplayName("accept:内联追加条件、内部or()、condition=false不调用")
	public void testAccept() {
		assertEquals(Arrays.asList(1),
				ids(lightDao.lambdaQuery(Emp.class).accept(q -> q.eq(Emp::getId, 1)).eq(Emp::getStatus, 1).find()));
		AtomicBoolean called = new AtomicBoolean(false);
		assertEquals(Arrays.asList(1, 2, 6), ids(lightDao.lambdaQuery(Emp.class)
				.accept(false, q -> called.set(true)).eq(Emp::getStatus, 1).find()));
		assertFalse(called.get());
		// accept内部or():status=0 OR status=1
		assertEquals(Arrays.asList(1, 2, 3, 4, 6, 7), ids(lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 0)
				.accept(q -> q.or().eq(Emp::getStatus, 1)).find()));
	}

	@Test
	@DisplayName("嵌套内groupBy/orderBy/last守卫:执行期快速失败")
	public void testNestedGuardsExecution() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(Emp.class).nested(n -> n.groupBy(Emp::getId)).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(Emp.class).nested(n -> n.orderByAsc(Emp::getId)).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(Emp.class).nested(n -> n.last("limit 1")).find());
	}

	@Test
	@DisplayName("last():join通道真实执行、condition=false跳过、多次调用以最后一次为准")
	public void testLastJoinChannel() {
		assertEquals(2, lightDao.lambdaQuery(Emp.class).leftJoin(Dept.class)
				.on(Emp::getId, Dept::getUserId).eq(Emp::getStatus, 1).last("limit 2").find().size());
		assertEquals(3, lightDao.lambdaQuery(Emp.class).leftJoin(Dept.class)
				.on(Emp::getId, Dept::getUserId).eq(Emp::getStatus, 1).last(false, "limit 1").find().size());
		assertEquals(2, lightDao.lambdaQuery(Emp.class).leftJoin(Dept.class)
				.on(Emp::getId, Dept::getUserId).eq(Emp::getStatus, 1).last("limit 1").last("limit 2").find().size());
	}

	// ==================== strict/valueFilter/typeCheck ====================

	@Test
	@DisplayName("strict执行级:null/空IN/嵌套继承快速失败,IfPresent与eqStrict不受影响")
	public void testStrictExecution() {
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(Emp.class).strict().eq(Emp::getName, null).find());
		assertEquals(7, lightDao.lambdaQuery(Emp.class).strict().eqIfPresent(Emp::getName, null).count());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(Emp.class).strict().nested(n -> n.eq(Emp::getName, null)).find());
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(Emp.class).strict().between(Emp::getSalary, null, 100));
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(Emp.class).strict().in(Emp::getId, Collections.emptyList()));
		// strict优先于自定义valueFilter:即便放行null仍快速失败
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(Emp.class).valueFilter(v -> true).strict().eq(Emp::getName, null));
		// eqStrict自行处理null→1=0,绕过strict,不抛异常
		assertTrue(lightDao.lambdaQuery(Emp.class).strict().eqStrict(Emp::getName, null).find().isEmpty());
		assertEquals(Arrays.asList(1, 2, 6), ids(lightDao.lambdaQuery(Emp.class).strict().eq(Emp::getStatus, 1).find()));
	}

	@Test
	@DisplayName("valueFilter执行级:ignore哨兵、放行null的=null恒不匹配、嵌套继承")
	public void testValueFilterExecution() {
		assertEquals(Arrays.asList(1, 2, 6), ids(lightDao.lambdaQuery(Emp.class).valueFilter(ValueFilter.ignore(-1))
				.eq(Emp::getStatus, -1).eq(Emp::getStatus, 1).find()));
		// 放行null:eq渲染name=:p(null)→恒不匹配
		assertEquals(0L, lightDao.lambdaQuery(Emp.class).valueFilter(v -> true).eq(Emp::getName, null).count());
		assertEquals(0L,
				lightDao.lambdaQuery(Emp.class).valueFilter(v -> true).between(Emp::getSalary, null, null).count());
		// 嵌套继承ignore:-1被跳过,仅status=1生效
		assertEquals(Arrays.asList(1, 2, 6), ids(lightDao.lambdaQuery(Emp.class).valueFilter(ValueFilter.ignore(-1))
				.nested(n -> n.eq(Emp::getStatus, -1).or().eq(Emp::getStatus, 1)).find()));
	}

	@Test
	@DisplayName("typeCheck:默认拦截String绑Integer,typeCheck(false)放行隐式转换真实执行")
	public void testTypeCheckExecution() {
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, "1").find());
		// H2隐式转换'1'→1,真实命中
		assertEquals(Arrays.asList(1, 2, 6),
				ids(lightDao.lambdaQuery(Emp.class).typeCheck(false).eq(Emp::getStatus, "1").find()));
		assertEquals(3L, lightDao.lambdaQuery(Emp.class).typeCheck(false).eq(Emp::getStatus, "1").count());
		// between不接受集合值
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(Emp.class).between(Emp::getSalary, Arrays.asList(1, 2), 3).find());
	}

	// ==================== 复用残留专项 ====================

	@Test
	@DisplayName("复用:find后追加eq条件正确累积、参数名续号不撞号")
	public void testReuseAccumulateAndParams() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1);
		assertEquals(3, q.find().size());
		q.eq(Emp::getId, 2);
		assertEquals(Arrays.asList(2), ids(q.find()));
		assertEquals(1, q.getParams().get("p1"));
		assertEquals(2, q.getParams().get("p2"));
		assertEquals(2, q.getParams().size());
	}

	@Test
	@DisplayName("复用:count/find/exists混合终端后再追加条件")
	public void testReuseMixedTerminals() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1);
		assertEquals(3L, q.count());
		assertEquals(3, q.find().size());
		assertTrue(q.exists());
		q.eq(Emp::getId, 1);
		assertEquals(1L, q.count());
		assertEquals(Arrays.asList(1), ids(q.find()));
		assertTrue(q.exists());
	}

	@Test
	@DisplayName("复用:or()挂起后经count中间渲染再追加条件,OR意图保留")
	public void testReuseOrPendingAcrossCount() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1).or();
		assertEquals(3L, q.count());
		q.eq(Emp::getId, 5);
		// status=1 OR id=5 → {1,2,5,6}
		assertEquals(Arrays.asList(1, 2, 5, 6), ids(q.find()));
	}

	@Test
	@DisplayName("复用:or()挂起后经exists中间渲染再追加条件,OR意图保留")
	public void testReuseOrPendingAcrossExists() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1).or();
		assertTrue(q.exists());
		q.eq(Emp::getId, 5);
		assertEquals(Arrays.asList(1, 2, 5, 6), ids(q.find()));
	}

	@Test
	@DisplayName("复用:find后追加or()+条件,OR正确衔接")
	public void testReuseOrAppendedAfterRender() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1);
		assertEquals(3, q.find().size());
		q.or().eq(Emp::getId, 5);
		assertEquals(Arrays.asList(1, 2, 5, 6), ids(q.find()));
	}

	@Test
	@DisplayName("复用:find后追加or()+被跳过条件,挂起OR被清理不扩大结果")
	public void testReuseSkippedOrCleanupAfterRender() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1);
		assertEquals(3, q.find().size());
		q.or().eqIfPresent(Emp::getName, null);
		q.eq(Emp::getId, 5);
		// OR被清理→status=1 AND id=5,id5的status为null→恒空
		assertTrue(q.find().isEmpty());
	}

	@Test
	@DisplayName("复用:find后追加in/like,参数续号不撞号、结果正确")
	public void testReuseParamContinuationInLike() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1);
		assertEquals(3, q.find().size());
		q.in(Emp::getId, Arrays.asList(1, 2));
		assertEquals(Arrays.asList(1, 2), ids(q.find()));
		q.like(Emp::getName, "50%");
		assertEquals(Arrays.asList(1), ids(q.find()));
		assertEquals(1, q.getParams().get("p1"));
		assertEquals(Arrays.asList(1, 2), q.getParams().get("p2"));
		assertEquals("50%", q.getParams().get("p3"));
		assertEquals(3, q.getParams().size());
	}

	@Test
	@DisplayName("复用:find后追加nested分组,括号与参数正确")
	public void testReuseNestedAfterRender() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1);
		assertEquals(3, q.find().size());
		q.nested(n -> n.eq(Emp::getId, 1).or().eq(Emp::getId, 2));
		assertEquals(Arrays.asList(1, 2), ids(q.find()));
	}

	@Test
	@DisplayName("复用:getOne多匹配失败后追加条件可恢复,无残留")
	public void testReuseGetOneFailureRecover() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1);
		assertThrows(DataAccessException.class, q::getOne);
		q.eq(Emp::getId, 1);
		Emp one = q.getOne();
		assertNotNull(one);
		assertEquals(1, one.getId().intValue());
	}

	@Test
	@DisplayName("复用:getFirst/findTop后find不残留top限制")
	public void testReuseTopNoResidue() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1).orderByAsc(Emp::getId);
		assertEquals(1, q.getFirst().getId().intValue());
		assertEquals(1, q.findTop(1).size());
		assertEquals(3, q.find().size());
	}

	@Test
	@DisplayName("复用:find后追加orderBy,排序生效")
	public void testReuseOrderByAfterRender() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1);
		assertEquals(3, q.find().size());
		q.orderByDesc(Emp::getId);
		List<Emp> rows = q.find();
		assertEquals(Arrays.asList(6, 2, 1), rows.stream().map(Emp::getId).collect(Collectors.toList()));
	}

	@Test
	@DisplayName("复用:find后追加inSql外部参数,与内部pN共存不撞号")
	public void testReuseInSqlExternalParamAfterRender() {
		LambdaQuery<Emp> q = lightDao.lambdaQuery(Emp.class).eq(Emp::getStatus, 1);
		assertEquals(3, q.find().size());
		Map<String, Object> subParams = new HashMap<>();
		subParams.put("deptStatus", 1);
		q.inSql(Emp::getId, "select user_id from cc_dept where dept_status = :deptStatus", subParams);
		assertEquals(Arrays.asList(1, 2, 6), ids(q.find()));
		assertEquals(1, q.getParams().get("p1"));
		assertEquals(1, q.getParams().get("deptStatus"));
	}
}
