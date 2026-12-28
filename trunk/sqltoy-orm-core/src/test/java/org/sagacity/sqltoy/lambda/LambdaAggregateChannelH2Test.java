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
import java.util.Arrays;
import java.util.Collections;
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

/**
 * @description lambda聚合终端回归:单表聚合不切换通道(OuterRef表名限定形态保持有效)、
 *              聚合后构建器复用、strict空IN快速失败、聚合拒绝orderBy等边界
 */
@DisplayName("lambda聚合终端通道与复用回归")
public class LambdaAggregateChannelH2Test {

	private static final String URL = "jdbc:h2:mem:lambdaprobe;DB_CLOSE_DELAY=-1";
	private static JdbcDataSource dataSource;
	private static SqlToyContext context;
	private static LightDao lightDao;

	@Entity(tableName = "probe_user")
	public static class PUser implements Serializable {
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

	@Entity(tableName = "probe_order")
	public static class POrder implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		@Column(name = "USER_ID")
		private Integer userId;
		@Column(name = "AMOUNT")
		private BigDecimal amount;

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

		public BigDecimal getAmount() {
			return amount;
		}

		public void setAmount(BigDecimal amount) {
			this.amount = amount;
		}
	}

	@BeforeAll
	public static void init() throws Exception {
		try (Connection conn = DriverManager.getConnection(URL, "sa", ""); Statement st = conn.createStatement()) {
			st.execute("drop table if exists probe_user");
			st.execute("drop table if exists probe_order");
			st.execute("create table probe_user (id int primary key, status int, salary numeric(10,2))");
			st.execute("create table probe_order (id int primary key, user_id int, amount numeric(10,2))");
			st.execute("insert into probe_user values (1,1,1000)");
			st.execute("insert into probe_user values (2,1,2000)");
			st.execute("insert into probe_user values (3,0,3000)");
			st.execute("insert into probe_order values (10,1,50)");
			st.execute("insert into probe_order values (11,2,60)");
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
	@DisplayName("探针1:单表exists+OuterRef普通find(对照组)")
	public void probeExistsFind() {
		List<PUser> users = lightDao.lambdaQuery(PUser.class)
				.exists(POrder.class, sub -> sub.eq(POrder::getUserId, OuterRef.of(PUser::getId))).find();
		assertEquals(2, users.size());
	}

	@Test
	@DisplayName("探针2:单表exists+OuterRef后接max聚合终端")
	public void probeExistsAggregate() {
		BigDecimal max = lightDao.lambdaQuery(PUser.class)
				.exists(POrder.class, sub -> sub.eq(POrder::getUserId, OuterRef.of(PUser::getId)))
				.max(PUser::getSalary);
		assertNotNull(max);
		assertEquals(0, new BigDecimal("2000").compareTo(max));
	}

	@Test
	@DisplayName("探针3:join通道exists+OuterRef后接max(对照组)")
	public void probeJoinExistsAggregate() {
		BigDecimal max = lightDao.lambdaQuery(PUser.class).leftJoin(POrder.class)
				.on(PUser::getId, POrder::getUserId)
				.exists(POrder.class, sub -> sub.eq(POrder::getUserId, OuterRef.of(PUser::getId)))
				.max(PUser::getSalary);
		assertNotNull(max);
	}

	@Test
	@DisplayName("探针4:聚合终端后复用构建器find/count/exists/再次max")
	public void probeAggregateReuse() {
		LambdaQuery<PUser> q = lightDao.lambdaQuery(PUser.class).eq(PUser::getStatus, 1);
		BigDecimal max = q.max(PUser::getSalary);
		assertEquals(0, new BigDecimal("2000").compareTo(max));
		assertEquals(2, q.find().size());
		assertEquals(2L, q.count());
		assertTrue(q.exists());
		BigDecimal max2 = q.max(PUser::getSalary);
		assertEquals(0, new BigDecimal("2000").compareTo(max2));
		assertEquals(2, q.find().size());
	}

	@Test
	@DisplayName("探针5:strict模式空IN族快速失败")
	public void probeStrictEmptyIn() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(PUser.class).strict().in(PUser::getId, Collections.emptyList()));
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(PUser.class).strict().notIn(PUser::getId, new Object[0]));
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(PUser.class).strict().inSql(PUser::getId, "  "));
		List<LambdaFn<PUser, ?>> cols = Arrays.asList(PUser::getId, PUser::getStatus);
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(PUser.class).strict().inb(cols, Collections.emptyList()));
		// IfPresent不受strict影响
		assertEquals(3, lightDao.lambdaQuery(PUser.class).strict()
				.inIfPresent(PUser::getId, Collections.emptyList()).count());
	}

	@Test
	@DisplayName("探针6:strict模式IN集合含null元素的行为")
	public void probeStrictInNullElement() {
		long count = lightDao.lambdaQuery(PUser.class).strict().in(PUser::getId, Arrays.asList(1, null)).count();
		assertEquals(1L, count);
	}

	@Test
	@DisplayName("探针7:聚合终端拒绝orderBy")
	public void probeAggregateOrderBy() {
		assertThrows(DataAccessException.class,
				() -> lightDao.lambdaQuery(PUser.class).orderByAsc(PUser::getId).max(PUser::getSalary));
	}

	@Test
	@DisplayName("探针8:先find再max(装配幂等跨终端)")
	public void probeFindThenAggregate() {
		LambdaQuery<PUser> q = lightDao.lambdaQuery(PUser.class).eq(PUser::getStatus, 1);
		assertEquals(2, q.find().size());
		BigDecimal max = q.max(PUser::getSalary);
		assertEquals(0, new BigDecimal("2000").compareTo(max));
		assertEquals(2, q.find().size());
	}
}
