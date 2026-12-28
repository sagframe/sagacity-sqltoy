package org.sagacity.sqltoy.lambda;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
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

import com.alibaba.druid.pool.DruidDataSource;

/**
 * @description lambda可移植性真库验证:J8 select别名仅大小写不同在MySQL/PG/SQLServer的结果列标签碰撞;
 *              J9 SQLServer递归CTE递归成员禁止OUTER JOIN。连不上的库优雅跳过。
 */
@DisplayName("lambda可移植性真库验证")
public class LambdaPortabilityRealDbTest {

	private static final String MYSQL_URL = "jdbc:mysql://localhost:3306/sqltoy_verify?useSSL=false&allowPublicKeyRetrieval=true";
	private static final String PG_URL = "jdbc:postgresql://localhost:5433/sqltoy_verify";
	private static final String MSSQL_URL = "jdbc:sqlserver://localhost:1434;encrypt=false;trustServerCertificate=true";
	private static final String PWD = "Sqltoy@2026";

	@Entity(tableName = "lam_port_t")
	public static class PortT implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		@Column(name = "NAME")
		private String name;
		@Column(name = "STATUS")
		private Integer status;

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
	}

	@Entity(tableName = "lam_port_org")
	public static class PortOrg implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		@Column(name = "PID")
		private Integer pid;
		@Column(name = "NAME")
		private String name;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public Integer getPid() {
			return pid;
		}

		public void setPid(Integer pid) {
			this.pid = pid;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(tableName = "lam_port_tree_vo")
	public static class PortTreeVO implements Serializable {
		private static final long serialVersionUID = 1L;
		@Column(name = "ID")
		private Integer id;
		@Column(name = "PID")
		private Integer pid;
		@Column(name = "NAME")
		private String name;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public Integer getPid() {
			return pid;
		}

		public void setPid(Integer pid) {
			this.pid = pid;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	private static String[][] j8Probes() {
		return new String[][] { { "mysql", "com.mysql.cj.jdbc.Driver", MYSQL_URL, "root" },
				{ "postgresql", "org.postgresql.Driver", PG_URL, "postgres" },
				{ "sqlserver", "com.microsoft.sqlserver.jdbc.SQLServerDriver", MSSQL_URL, "sa" } };
	}

	private static Connection connect(String[] probe) throws Exception {
		Class.forName(probe[1]);
		DriverManager.setLoginTimeout(8);
		return DriverManager.getConnection(probe[2], probe[3], PWD);
	}

	private static LightDao dao(String[] probe) throws Exception {
		DruidDataSource ds = new DruidDataSource();
		ds.setDriverClassName(probe[1]);
		ds.setUrl(probe[2]);
		ds.setUsername(probe[3]);
		ds.setPassword(PWD);
		SqlToyContext context = new SqlToyContext();
		context.setDefaultDataSource(ds);
		context.initialize();
		return new DefaultLightDaoImpl(context);
	}

	private static void dropQuietly(Statement st, String table) {
		try {
			st.execute("drop table " + table);
		} catch (Exception ignore) {
			// 表不存在
		}
	}

	@Test
	@DisplayName("J8:别名仅大小写不同在三大库结果列标签碰撞,框架应大小写不敏感查重")
	public void verifyAliasCaseCollision() throws Exception {
		List<String> skipped = new ArrayList<>();
		for (String[] probe : j8Probes()) {
			String name = probe[0];
			try (Connection conn = connect(probe)) {
				try (Statement st = conn.createStatement()) {
					dropQuietly(st, "lam_port_t");
					st.execute("create table lam_port_t (id int primary key, name varchar(50), status int)");
					st.execute("insert into lam_port_t values (1,'alice',7)");
					// 原始JDBC:两个仅大小写不同的别名,结果列标签是否碰撞
					try (ResultSet rs = st.executeQuery("select name as Status, status as status from lam_port_t")) {
						ResultSetMetaData md = rs.getMetaData();
						String l1 = md.getColumnLabel(1);
						String l2 = md.getColumnLabel(2);
						System.out.println("[J8] " + name + " labels=[" + l1 + "," + l2 + "]");
						assertTrue(l1.equalsIgnoreCase(l2),
								name + " 别名Status/status结果列标签应大小写不敏感碰撞,实际[" + l1 + "," + l2 + "]");
					}
				}
				// 框架层:select两个仅大小写不同的别名应快速失败(修复后)
				LightDao lightDao = dao(probe);
				try {
					DataAccessException ex = assertThrows(DataAccessException.class,
							() -> lightDao.lambdaQuery(PortT.class)
									.select(JoinCol.of(PortT::getName).as("Status"), JoinCol.of(PortT::getStatus).as("status"))
									.find());
					System.out.println("[J8] " + name + " guard OK: " + ex.getMessage());
					assertTrue(ex.getMessage().contains("Duplicate select alias"),
							name + " 应命中别名查重守卫,实际: " + ex.getMessage());
				} finally {
					try (Statement st = conn.createStatement()) {
						dropQuietly(st, "lam_port_t");
					}
				}
			} catch (java.sql.SQLException e) {
				skipped.add(name + "(" + e.getMessage() + ")");
				System.out.println("[J8] " + name + " SKIP: " + e.getMessage());
			}
		}
		if (skipped.size() == j8Probes().length) {
			Assumptions.abort("三大库均不可达,优雅跳过(启动容器后执行): " + skipped);
		}
	}

	@Test
	@DisplayName("J9:SQLServer递归CTE递归成员禁止OUTER JOIN,框架应友好拦截")
	public void verifySqlServerRecursiveOuterJoin() throws Exception {
		String[] probe = { "sqlserver", "com.microsoft.sqlserver.jdbc.SQLServerDriver", MSSQL_URL, "sa" };
		Connection conn;
		try {
			conn = connect(probe);
		} catch (java.sql.SQLException e) {
			Assumptions.abort("SQLServer不可达,跳过: " + e.getMessage());
			return;
		}
		try (Statement st = conn.createStatement()) {
			dropQuietly(st, "lam_port_org");
			st.execute("create table lam_port_org (id int primary key, pid int, name varchar(50))");
			st.execute("insert into lam_port_org values (1,null,'root')");
			st.execute("insert into lam_port_org values (2,1,'a')");
			st.execute("insert into lam_port_org values (3,2,'a1')");
			// 原始SQL:递归成员含LEFT JOIN,SQLServer应拒绝
			String rawRec = "with rec(id,pid,name) as ("
					+ "select id,pid,name from lam_port_org where pid is null "
					+ "union all "
					+ "select o.id,o.pid,o.name from lam_port_org o left join rec r on o.pid=r.id"
					+ ") select * from rec";
			try {
				st.executeQuery(rawRec);
				throw new AssertionError("SQLServer应拒绝递归成员中的OUTER JOIN,但执行成功了");
			} catch (java.sql.SQLException e) {
				System.out.println("[J9] SQLServer raw error: " + e.getMessage());
				assertTrue(e.getMessage().toLowerCase().contains("outer join"),
						"SQLServer错误应指明outer join限制,实际: " + e.getMessage());
			}
		} finally {
			conn.close();
		}
		// 框架层:lambda递归CTE递归成员用leftJoin应友好拦截(修复后)
		LightDao lightDao = dao(probe);
		try {
			LambdaQuery<PortTreeVO> base = lightDao.lambdaQuery(PortTreeVO.class).from(PortOrg.class)
					.select(JoinCol.of(PortOrg::getId).as("id"), JoinCol.of(PortOrg::getPid).as("pid"),
							JoinCol.of(PortOrg::getName).as("name"))
					.isNull(PortOrg::getPid);
			LambdaQuery<PortTreeVO> rec = lightDao.lambdaQuery(PortTreeVO.class).fromCte("tree")
					.leftJoin(PortOrg.class).on(PortOrg::getPid, PortTreeVO::getId)
					.select(JoinCol.of(PortOrg::getId).as("id"), JoinCol.of(PortOrg::getPid).as("pid"),
							JoinCol.of(PortOrg::getName).as("name"));
			LambdaQuery<PortTreeVO> inner = base.unionAll(rec);
			DataAccessException ex = assertThrows(DataAccessException.class,
					() -> lightDao.lambdaQuery(PortTreeVO.class)
							.withRecursive("tree", inner, "id", "pid", "name").fromCte("tree").find());
			System.out.println("[J9] lambda guard OK: " + ex.getMessage());
			assertTrue(ex.getMessage().contains("SQL Server"), "拦截提示应指明SQL Server: " + ex.getMessage());
		} finally {
			try (Connection cleanup = connect(probe); Statement st = cleanup.createStatement()) {
				dropQuietly(st, "lam_port_org");
			}
		}
	}
}
