package org.sagacity.sqltoy.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Types;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.List;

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
 * @description lambda类型校验与join守卫回归:二进制byte[]/枚举值类型校验、渲染后追加保留OR、
 *              on笛卡尔积守卫、from异表强制join通道、selectAll(Class)投影翻译校验、fromFast别名守卫、join set列映射校验
 */
@DisplayName("lambda类型校验与join守卫回归")
public class LambdaTypeCheckJoinGuardH2Test {

	private static final String URL = "jdbc:h2:mem:lambdaprobe3;DB_CLOSE_DELAY=-1";
	private static JdbcDataSource dataSource;
	private static SqlToyContext context;
	private static LightDao lightDao;

	public enum P3Status {
		ACTIVE, INACTIVE
	}

	@Entity(tableName = "probe3_user")
	public static class P3User implements Serializable {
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
		@Column(name = "HASH")
		private byte[] hash;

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

		public byte[] getHash() {
			return hash;
		}

		public void setHash(byte[] hash) {
			this.hash = hash;
		}

		// 非@Column辅助属性,join set应快速失败
		public String getHelper() {
			return name;
		}
	}

	@Entity(tableName = "probe3_dept")
	public static class P3Dept implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "DEPT_ID")
		private Integer deptId;
		@Column(name = "USER_ID")
		private Integer userId;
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

		public String getDeptName() {
			return deptName;
		}

		public void setDeptName(String deptName) {
			this.deptName = deptName;
		}
	}

	@Entity(tableName = "probe3_flag")
	public static class P3Flag implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		// Boolean字段缺省推断BOOLEAN
		@Column(name = "ACTIVE")
		private Boolean active;
		// Integer字段显式BIT(MySQL tinyint(1)常见映射)
		@Column(name = "FLAG", type = Types.BIT)
		private Integer flag;
		// Integer字段显式BOOLEAN
		@Column(name = "ENABLED", type = Types.BOOLEAN)
		private Integer enabled;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public Boolean getActive() {
			return active;
		}

		public void setActive(Boolean active) {
			this.active = active;
		}

		public Integer getFlag() {
			return flag;
		}

		public void setFlag(Integer flag) {
			this.flag = flag;
		}

		public Integer getEnabled() {
			return enabled;
		}

		public void setEnabled(Integer enabled) {
			this.enabled = enabled;
		}
	}

	@BeforeAll
	public static void init() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists probe3_user");
			st.execute("drop table if exists probe3_dept");
			st.execute("create table probe3_user (id int primary key, status int, salary numeric(10,2), name varchar(50), hash varbinary(64))");
			st.execute("create table probe3_dept (dept_id int primary key, user_id int, dept_name varchar(50))");
			st.execute("insert into probe3_user values (1,1,1000,'ACTIVE',X'0102')");
			st.execute("insert into probe3_user values (2,0,2000,'zhang',X'0304')");
			st.execute("insert into probe3_user values (3,1,3000,'li',X'0506')");
			st.execute("insert into probe3_dept values (100,1,'d1')");
			st.execute("insert into probe3_dept values (101,1,'d2')");
			st.execute("insert into probe3_dept values (102,2,'d3')");
			st.execute("drop table if exists probe3_flag");
			st.execute("create table probe3_flag (id int primary key, active boolean, flag tinyint, enabled boolean)");
			st.execute("insert into probe3_flag values (1,true,1,true)");
			st.execute("insert into probe3_flag values (2,false,0,false)");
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
	@DisplayName("E1:二进制byte[]字段eq单值比较可用")
	public void testBinaryEq() {
		List<P3User> users = lightDao.lambdaQuery(P3User.class).eq(P3User::getHash, new byte[] { 1, 2 }).find();
		assertEquals(1, users.size());
		assertEquals(1, users.get(0).getId().intValue());
	}

	@Test
	@DisplayName("E2:String字段绑定枚举值可用(中央绑定Enum→VARCHAR)")
	public void testStringFieldEnumValue() {
		List<P3User> users = lightDao.lambdaQuery(P3User.class).eq(P3User::getName, P3Status.ACTIVE).find();
		assertEquals(1, users.size());
		assertEquals(1, users.get(0).getId().intValue());
	}

	@Test
	@DisplayName("E3:渲染后追加条件保留挂起的显式OR")
	public void testOrSurvivesIntermediateRender() {
		LambdaQuery<P3User> q = lightDao.lambdaQuery(P3User.class).eq(P3User::getStatus, 1).or();
		assertEquals(2, q.find().size()); // 中间渲染:status=1 → {1,3}
		q.eq(P3User::getId, 2);
		// OR意图保留:status=1 OR id=2 → {1,2,3}
		assertEquals(3, q.find().size());
	}

	@Test
	@DisplayName("J1:on()两侧均不引用新join实体时拒绝(笛卡尔积守卫)")
	public void testOnCartesianGuard() {
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(P3User.class).leftJoin(P3Dept.class)
				.on(P3User::getStatus, P3User::getStatus).find());
	}

	@Test
	@DisplayName("J2:from(异于结果类型)强制join通道,不再静默查错表")
	public void testFromDifferentEntityChannel() {
		long count = lightDao.lambdaQuery(P3User.class).from(P3Dept.class).eq(P3Dept::getUserId, 1).count();
		assertEquals(2L, count); // 查dept表user_id=1的两行
	}

	@Test
	@DisplayName("J3:仅selectAll(Class)时未投影列的翻译快速失败")
	public void testTranslateProjectionGuard() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(P3User.class).leftJoin(P3Dept.class)
						.on(P3User::getId, P3Dept::getUserId).selectAll(P3Dept.class)
						.translate("dict_level", P3User::getName).find());
	}

	@Test
	@DisplayName("J4:fromFast别名占用sqN命名域时拒绝")
	public void testFromFastAliasGuard() {
		LambdaQuery<P3Dept> inner = lightDao.lambdaQuery(P3Dept.class).eq(P3Dept::getUserId, 1);
		assertThrows(DataAccessException.class, () -> lightDao.lambdaQuery(P3User.class).fromFast(inner, "sq1"));
	}

	@Test
	@DisplayName("J5:join update set非@Column属性快速失败")
	public void testJoinSetUnmappedColumn() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaUpdate(P3User.class).leftJoin(P3Dept.class)
						.on(P3User::getId, P3Dept::getUserId).set(P3User::getHelper, "x")
						.eq(P3Dept::getDeptName, "d1").update());
	}

	@Test
	@DisplayName("D1补充:setExpr拒绝?与:name混用、多个:name")
	public void testSetExprPlaceholderGuards() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaUpdate(P3User.class).setExpr(P3User::getSalary, "salary + ? + :x", BigDecimal.ONE));
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaUpdate(P3User.class).setExpr(P3User::getSalary, "salary + :x + :y", BigDecimal.ONE));
	}

	@Test
	@DisplayName("D1补充:setExpr字面量内:name不误判,真实:name唯一绑定")
	public void testSetExprLiteralAware() {
		lightDao.lambdaUpdate(P3User.class)
				.setExpr(P3User::getName, "concat(name, ':x') || :suffix", "!")
				.eq(P3User::getId, 2).update();
		P3User u = lightDao.lambdaQuery(P3User.class).eq(P3User::getId, 2).getOne();
		assertTrue(u.getName().endsWith("!"), "真实:name应绑定suffix值");
		assertTrue(u.getName().contains(":x"), "字面量':x'应原样保留");
	}

	@Test
	@DisplayName("S1:Boolean字段绑Integer 0/1可用(中央绑定int→boolean)")
	public void testBooleanFieldIntegerValue() {
		assertEquals(1, lightDao.lambdaQuery(P3Flag.class).eq(P3Flag::getActive, 1).find().size());
		assertEquals(2, lightDao.lambdaQuery(P3Flag.class).eq(P3Flag::getActive, 0).find().get(0).getId().intValue());
		// Boolean值仍可用
		assertEquals(1, lightDao.lambdaQuery(P3Flag.class).eq(P3Flag::getActive, true).find().size());
	}

	@Test
	@DisplayName("S1:Integer字段显式@Column(type=BIT)绑0/1可用(MySQL tinyint(1))")
	public void testIntegerFieldBitType() {
		assertEquals(1, lightDao.lambdaQuery(P3Flag.class).eq(P3Flag::getFlag, 1).find().size());
		assertEquals(2, lightDao.lambdaQuery(P3Flag.class).eq(P3Flag::getFlag, 0).find().get(0).getId().intValue());
	}

	@Test
	@DisplayName("S1:Integer字段显式@Column(type=BOOLEAN)绑0/1可用")
	public void testIntegerFieldBooleanType() {
		assertEquals(1, lightDao.lambdaQuery(P3Flag.class).eq(P3Flag::getEnabled, 1).find().size());
		assertEquals(2, lightDao.lambdaQuery(P3Flag.class).eq(P3Flag::getEnabled, 0).find().get(0).getId().intValue());
	}

	@Test
	@DisplayName("J8:select别名仅大小写不同应查重拒绝(三大真库结果列标签均碰撞)")
	public void testAliasCaseInsensitiveDedup() {
		DataAccessException ex = assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(P3User.class)
						.select(JoinCol.of(P3User::getName).as("Name"), JoinCol.of(P3User::getStatus).as("name"))
						.find());
		assertTrue(ex.getMessage().contains("Duplicate select alias"), "应命中别名查重: " + ex.getMessage());
	}

	@Test
	@DisplayName("API对称:notInIfPresent varargs空数组跳过、非空生效")
	public void testNotInIfPresentVarargs() {
		assertEquals(3, lightDao.lambdaQuery(P3User.class).notInIfPresent(P3User::getId, new Object[0]).count());
		assertEquals(2, lightDao.lambdaQuery(P3User.class).notInIfPresent(P3User::getId, 1).count());
	}

	@Test
	@DisplayName("外部子查询/having文本裸写:pN守卫拒绝(防静默错绑内部参数)")
	public void testExternalSqlInternalParamGuard() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(P3User.class).eq(P3User::getStatus, 1)
						.inSql(P3User::getId, "select id from probe3_user where status = :p1"));
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(P3User.class).groupBy(P3User::getStatus).having("count(*) > :p2", null));
		// 外部paramMap的key占用内部命名同样拒绝
		java.util.Map<String, Object> bad = new java.util.HashMap<>();
		bad.put("p1", 1);
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(P3User.class).inSql(P3User::getId, "select id from probe3_user", bad));
	}

	@Test
	@DisplayName("J1残留:on()守卫失败不得污染tableSteps,重试正确on()后渲染无坏谓词")
	public void testOnGuardFailureNoResidue() {
		LambdaQuery<P3User> q = lightDao.lambdaQuery(P3User.class);
		LambdaQuery<P3User>.JoinOn jo = q.innerJoin(P3Dept.class);
		// 坏on:两侧均主表列且非恒真(status=id),不涉及新join实体P3Dept → 守卫拒绝
		assertThrows(DataAccessException.class, () -> jo.on(P3User::getStatus, P3User::getId));
		// 重试正确on()关联新实体 → 应干净成功,不残留坏谓词
		jo.on(P3User::getId, P3Dept::getUserId);
		// 干净innerJoin: user1命中dept100/101(2行)+user2命中dept102(1行)=3行(user3无部门不命中);
		// innerJoin的ON过滤行,若残留坏谓词u.STATUS=u.ID会额外过滤掉user2 → 仅2行(缺陷)
		assertEquals(3L, q.count(), "守卫失败后重试不得残留坏ON谓词");
		assertFalse(q.getSql().contains("STATUS ="), "重试后SQL不得残留坏ON谓词: " + q.getSql());
	}

	@Test
	@DisplayName("外部子查询字面量':p1'不误拒,外部参数*SqlToyExtParam后缀拒绝")
	public void testExternalSqlLiteralAndExtParamGuard() {
		// 字面量':p1'非占位符,守卫不误拒,查询正常执行
		long count = lightDao.lambdaQuery(P3User.class)
				.inSql(P3User::getId, "select id from probe3_user where name <> ':p1'").count();
		assertTrue(count >= 0);
		// 外部参数名占用SET内部扩展参数后缀 → 拒绝
		java.util.Map<String, Object> ext = new java.util.HashMap<>();
		ext.put("salarySqlToyExtParam", 5);
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(P3User.class).inSql(P3User::getId, "select id from probe3_user", ext));
	}
}
