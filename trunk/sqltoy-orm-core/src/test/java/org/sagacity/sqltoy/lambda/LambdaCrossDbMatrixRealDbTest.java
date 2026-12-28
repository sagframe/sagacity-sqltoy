package org.sagacity.sqltoy.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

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
import org.sagacity.sqltoy.model.Page;

import com.alibaba.druid.pool.DruidDataSource;

/**
 * @description lambda跨库功能矩阵真库测试:同一组lambda用例(单表条件全家族/子查询/inSql/inb/分页/聚合终端/
 *              分组having/join/union/CTE/更新set·setNull·setExpr/join更新/删除/守卫/类型绑定)在
 *              MySQL/TiDB/PostgreSQL/openGauss/SQLServer/Oracle/DB2/达梦上逐库执行,断言全部为执行级结果(行数/落库值),
 *              补齐既有真库用例未覆盖的DB2/达梦/openGauss/TiDB。
 *              <p>
 *              建表类型按框架DDLUtils对byte[]/Boolean/LocalDateTime的目标库口径(BLOB·INTEGER·DATETIME等),
 *              每库独立建表清理;连接阶段的SQLException视为库不可达跳过,执行阶段失败逐项汇总断言。
 *              二进制列在BLOB承载库(Oracle/DB2/达梦)不支持=比较,只验写入读回。
 *              </p>
 * @author zhongxuchen
 */
@DisplayName("lambda跨库功能矩阵真库测试")
public class LambdaCrossDbMatrixRealDbTest {

	private static final String PWD = "Sqltoy@2026";

	/** 探针:[0]=库名 [1]=驱动 [2]=url [3]=用户 [4]=密码 */
	private static final String[][] PROBES = {
			{ "mysql", "com.mysql.cj.jdbc.Driver",
					"jdbc:mysql://localhost:3307/sqltoy?useSSL=false&allowPublicKeyRetrieval=true", "root", PWD },
			{ "tidb", "com.mysql.cj.jdbc.Driver",
					"jdbc:mysql://localhost:4001/test?useSSL=false&allowPublicKeyRetrieval=true", "root", "" },
			{ "postgresql", "org.postgresql.Driver", "jdbc:postgresql://localhost:5433/sqltoy_verify",
					"postgres", PWD },
			{ "opengauss", "org.opengauss.Driver", "jdbc:opengauss://localhost:5432/postgres", "gaussdb", PWD },
			{ "sqlserver", "com.microsoft.sqlserver.jdbc.SQLServerDriver",
					"jdbc:sqlserver://localhost:1434;encrypt=false;trustServerCertificate=true", "sa", PWD },
			{ "oracle", "oracle.jdbc.OracleDriver", "jdbc:oracle:thin:@//localhost:1521/FREEPDB1", "system", PWD },
			{ "db2", "com.ibm.db2.jcc.DB2Driver", "jdbc:db2://localhost:50000/SQLTOYDB", "db2inst1", PWD },
			{ "dm", "dm.jdbc.driver.DmDriver", "jdbc:dm://localhost:5236?schema=SYSDBA&compatibleMode=oracle",
					"SYSDBA", PWD } };

	private static final String EMP = "lam_x_emp";
	private static final String DEPT = "lam_x_dept";

	private static final String[] EMP_COLS = { "ID", "STAFF_NAME", "DEPT_ID", "STATE_CODE", "SALARY", "ENABLED",
			"GENDER", "BIRTH_DAY", "CREATE_TIME", "DATA" };

	public enum Gender {
		MALE, FEMALE
	}

	@Entity(tableName = "lam_x_emp")
	public static class XEmp implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID")
		private Integer id;

		@Column(name = "STAFF_NAME")
		private String staffName;

		@Column(name = "DEPT_ID")
		private Integer deptId;

		@Column(name = "STATE_CODE")
		private Integer stateCode;

		@Column(name = "SALARY")
		private BigDecimal salary;

		@Column(name = "ENABLED")
		private Boolean enabled;

		@Column(name = "GENDER")
		private String gender;

		@Column(name = "BIRTH_DAY")
		private LocalDate birthDay;

		@Column(name = "CREATE_TIME")
		private LocalDateTime createTime;

		@Column(name = "DATA")
		private byte[] data;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getStaffName() {
			return staffName;
		}

		public void setStaffName(String staffName) {
			this.staffName = staffName;
		}

		public Integer getDeptId() {
			return deptId;
		}

		public void setDeptId(Integer deptId) {
			this.deptId = deptId;
		}

		public Integer getStateCode() {
			return stateCode;
		}

		public void setStateCode(Integer stateCode) {
			this.stateCode = stateCode;
		}

		public BigDecimal getSalary() {
			return salary;
		}

		public void setSalary(BigDecimal salary) {
			this.salary = salary;
		}

		public Boolean getEnabled() {
			return enabled;
		}

		public void setEnabled(Boolean enabled) {
			this.enabled = enabled;
		}

		public String getGender() {
			return gender;
		}

		public void setGender(String gender) {
			this.gender = gender;
		}

		public LocalDate getBirthDay() {
			return birthDay;
		}

		public void setBirthDay(LocalDate birthDay) {
			this.birthDay = birthDay;
		}

		public LocalDateTime getCreateTime() {
			return createTime;
		}

		public void setCreateTime(LocalDateTime createTime) {
			this.createTime = createTime;
		}

		public byte[] getData() {
			return data;
		}

		public void setData(byte[] data) {
			this.data = data;
		}
	}

	@Entity(tableName = "lam_x_dept")
	public static class XDept implements Serializable {
		private static final long serialVersionUID = 1L;

		@Id
		@Column(name = "ID")
		private Integer id;

		@Column(name = "DEPT_NAME")
		private String deptName;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public String getDeptName() {
			return deptName;
		}

		public void setDeptName(String deptName) {
			this.deptName = deptName;
		}
	}

	@FunctionalInterface
	private interface Step {
		void run() throws Exception;
	}

	@Test
	@DisplayName("八库逐库执行lambda功能矩阵")
	public void verifyCrossDatabaseMatrix() {
		DriverManager.setLoginTimeout(6);
		List<String> skipped = new ArrayList<>();
		List<String> finished = new ArrayList<>();
		List<String> failures = new ArrayList<>();
		for (String[] probe : PROBES) {
			String name = probe[0];
			Connection conn = null;
			try {
				Class.forName(probe[1]);
				conn = DriverManager.getConnection(probe[2], probe[3], probe[4]);
			} catch (java.sql.SQLException e) {
				skipped.add(name + "(" + e.getMessage() + ")");
				System.out.println("[XMATRIX] " + name + " SKIP: " + e.getMessage());
				continue;
			} catch (Throwable e) {
				skipped.add(name + "(" + e + ")");
				System.out.println("[XMATRIX] " + name + " SKIP: " + e);
				continue;
			}
			try {
				runOne(probe, conn);
				finished.add(name);
			} catch (Throwable e) {
				failures.add(name + " -> " + e);
				System.out.println("[XMATRIX] " + name + " FAILED: " + e);
				e.printStackTrace(System.out);
			} finally {
				try {
					conn.close();
				} catch (Exception ignore) {
					// 连接关闭失败不影响结论
				}
			}
		}
		System.out.println("[XMATRIX] finished=" + finished + " skipped=" + skipped + " failed=" + failures.size());
		assertTrue(failures.isEmpty(), "跨库矩阵执行失败: " + failures);
	}

	private void runOne(String[] probe, Connection conn) throws Exception {
		String db = probe[0];
		String[] t = types(db);
		try (Statement st = conn.createStatement()) {
			dropQuietly(st, EMP);
			dropQuietly(st, DEPT);
			st.execute("create table " + DEPT + " (ID " + t[0] + " not null primary key, DEPT_NAME " + t[1] + ")");
			st.execute("create table " + EMP + " (ID " + t[0] + " not null primary key, STAFF_NAME " + t[1]
					+ ", DEPT_ID " + t[0] + ", STATE_CODE " + t[0] + ", SALARY " + t[2] + ", ENABLED " + t[3]
					+ ", GENDER " + t[1] + ", BIRTH_DAY " + t[4] + ", CREATE_TIME " + t[5] + ", DATA " + t[6] + ")");
		}
		DruidDataSource dataSource = new DruidDataSource();
		dataSource.setDriverClassName(probe[1]);
		dataSource.setUrl(probe[2]);
		dataSource.setUsername(probe[3]);
		dataSource.setPassword(probe[4]);
		SqlToyContext context = new SqlToyContext();
		context.setDefaultDataSource(dataSource);
		context.initialize();
		LightDao dao = new DefaultLightDaoImpl(context);
		List<String> failures = new ArrayList<>();
		int[] pass = { 0 };
		try {
			seed(conn);
			queries(db, dao, failures, pass);
			seed(conn);
			dml(db, dao, conn, failures, pass);
		} finally {
			try (Statement st = conn.createStatement()) {
				dropQuietly(st, EMP);
				dropQuietly(st, DEPT);
			} catch (Exception ignore) {
				// 清理失败不影响结论
			}
			dataSource.close();
		}
		System.out.println("[XMATRIX] " + db + " pass=" + pass[0] + " fail=" + failures.size() + " " + failures);
		assertTrue(failures.isEmpty(), db + " 失败" + failures.size() + "项: " + failures);
	}

	/** 列类型按库:[0]=整型 [1]=字符串 [2]=金额 [3]=布尔 [4]=日期 [5]=时间 [6]=二进制(与DDLUtils目标库口径一致) */
	private static String[] types(String db) {
		switch (db) {
		case "mysql":
		case "tidb":
			return new String[] { "int", "varchar(50)", "decimal(10,2)", "tinyint(1)", "date", "datetime", "blob" };
		case "postgresql":
		case "opengauss":
			return new String[] { "integer", "varchar(50)", "numeric(10,2)", "boolean", "date", "timestamp", "bytea" };
		case "sqlserver":
			return new String[] { "int", "nvarchar(50)", "decimal(10,2)", "bit", "date", "datetime2", "varbinary(200)" };
		case "oracle":
			return new String[] { "number(10)", "varchar2(50)", "number(10,2)", "integer", "date", "timestamp",
					"blob" };
		case "db2":
			return new String[] { "integer", "varchar(50)", "decimal(10,2)", "boolean", "date", "timestamp", "blob" };
		case "dm":
			return new String[] { "int", "varchar(50)", "decimal(10,2)", "bit", "date", "datetime", "blob" };
		default:
			throw new IllegalArgumentException("unknown db: " + db);
		}
	}

	private static boolean binaryComparable(String db) {
		return !(db.equals("oracle") || db.equals("db2") || db.equals("dm"));
	}

	/**
	 * 8行员工数据:1 Alice(dept10,状态1,1000.50,启用,女,1990-01-15) 2 Bob(dept20,1,2000,停用,男)
	 * 3 Carol(dept10,0,3000.25,启用,女) 4 Dave(部门null,1,1500,启用,男) 5 Eve(dept30,0,2500,其余全null)
	 * 6 Frank(dept10,2,500,停用,男) 7 "G%ray"(dept30,1,100,启用,女) 8 "H_i"(dept20,2,80,停用,男)
	 */
	private static void seed(Connection conn) throws Exception {
		try (Statement st = conn.createStatement()) {
			st.execute("delete from " + EMP);
			st.execute("delete from " + DEPT);
		}
		insert(conn, DEPT, new String[] { "ID", "DEPT_NAME" }, 10, "RD");
		insert(conn, DEPT, new String[] { "ID", "DEPT_NAME" }, 20, "MKT");
		insert(conn, DEPT, new String[] { "ID", "DEPT_NAME" }, 30, "HR");
		insert(conn, EMP, EMP_COLS, 1, "Alice", 10, 1, bd("1000.50"), true, "FEMALE", ld("1990-01-15"),
				ldt("2024-01-01T10:00:00"), new byte[] { 1, 2, 3 });
		insert(conn, EMP, EMP_COLS, 2, "Bob", 20, 1, bd("2000.00"), false, "MALE", ld("1985-05-20"),
				ldt("2024-02-01T10:00:00"), new byte[] { 4, 5 });
		insert(conn, EMP, EMP_COLS, 3, "Carol", 10, 0, bd("3000.25"), true, "FEMALE", ld("1995-09-10"),
				ldt("2024-03-01T10:00:00"), null);
		insert(conn, EMP, EMP_COLS, 4, "Dave", null, 1, bd("1500.00"), true, "MALE", ld("2000-12-31"),
				ldt("2024-04-01T10:00:00"), null);
		insert(conn, EMP, EMP_COLS, 5, "Eve", 30, 0, bd("2500.00"), null, null, null, null, null);
		insert(conn, EMP, EMP_COLS, 6, "Frank", 10, 2, bd("500.00"), false, "MALE", ld("1988-07-07"),
				ldt("2024-05-01T10:00:00"), new byte[] { 9 });
		insert(conn, EMP, EMP_COLS, 7, "G%ray", 30, 1, bd("100.00"), true, "FEMALE", ld("1999-11-11"),
				ldt("2024-06-01T10:00:00"), null);
		insert(conn, EMP, EMP_COLS, 8, "H_i", 20, 2, bd("80.00"), false, "MALE", ld("2001-01-01"),
				ldt("2024-07-01T10:00:00"), null);
	}

	private static BigDecimal bd(String v) {
		return new BigDecimal(v);
	}

	private static LocalDate ld(String v) {
		return LocalDate.parse(v);
	}

	private static LocalDateTime ldt(String v) {
		return LocalDateTime.parse(v);
	}

	/** null值直接落SQL字面量NULL(避开各库setNull的类型口径差异),非null按类型绑定 */
	private static void insert(Connection conn, String table, String[] columns, Object... values) throws Exception {
		StringBuilder cols = new StringBuilder();
		StringBuilder vals = new StringBuilder();
		List<Object> bind = new ArrayList<>();
		for (int i = 0; i < values.length; i++) {
			if (i > 0) {
				cols.append(',');
				vals.append(',');
			}
			cols.append(columns[i]);
			if (values[i] == null) {
				vals.append("NULL");
				continue;
			}
			vals.append('?');
			bind.add(values[i]);
		}
		try (PreparedStatement pst = conn.prepareStatement(
				"insert into " + table + " (" + cols + ") values (" + vals + ")")) {
			for (int i = 0; i < bind.size(); i++) {
				Object v = bind.get(i);
				int idx = i + 1;
				if (v instanceof Integer) {
					pst.setInt(idx, (Integer) v);
				} else if (v instanceof String) {
					pst.setString(idx, (String) v);
				} else if (v instanceof BigDecimal) {
					pst.setBigDecimal(idx, (BigDecimal) v);
				} else if (v instanceof Boolean) {
					pst.setBoolean(idx, (Boolean) v);
				} else if (v instanceof byte[]) {
					pst.setBytes(idx, (byte[]) v);
				} else if (v instanceof LocalDate) {
					pst.setDate(idx, java.sql.Date.valueOf((LocalDate) v));
				} else if (v instanceof LocalDateTime) {
					pst.setTimestamp(idx, java.sql.Timestamp.valueOf((LocalDateTime) v));
				} else {
					pst.setObject(idx, v);
				}
			}
			pst.executeUpdate();
		}
	}

	private static void step(String db, List<String> failures, int[] pass, String name, Step step) {
		try {
			step.run();
			pass[0]++;
		} catch (Throwable e) {
			Throwable root = e;
			while (root.getCause() != null && root.getCause() != root) {
				root = root.getCause();
			}
			String message = root.getMessage();
			failures.add(name + " -> " + root.getClass().getSimpleName() + ": "
					+ (message == null ? "" : message.replace('\n', ' ')));
			System.out.println("[XMATRIX] " + db + " FAIL " + failures.get(failures.size() - 1));
		}
	}

	private static List<Integer> ids(List<XEmp> rows) {
		List<Integer> result = new ArrayList<>();
		for (XEmp row : rows) {
			result.add(row.getId());
		}
		return result;
	}

	private static List<Integer> sorted(List<XEmp> rows) {
		List<Integer> result = ids(rows);
		java.util.Collections.sort(result);
		return result;
	}

	private static BigDecimal salaryOf(LightDao dao, int id) {
		return dao.lambdaQuery(XEmp.class).eq(XEmp::getId, id).getScalar(XEmp::getSalary);
	}

	// ==================== 查询矩阵(只读) ====================

	private void queries(String db, LightDao dao, List<String> failures, int[] pass) {
		Supplier<LambdaQuery<XEmp>> q = () -> dao.lambdaQuery(XEmp.class);
		step(db, failures, pass, "Q1 find全部", () -> assertEquals(8, q.get().find().size()));
		step(db, failures, pass, "Q2 eq/ne", () -> {
			assertEquals(4, q.get().eq(XEmp::getStateCode, 1).count());
			assertEquals(4, q.get().ne(XEmp::getStateCode, 1).count());
			assertEquals(1, q.get().eq(XEmp::getStaffName, "Alice").count());
			assertEquals(1, q.get().eq(XEmp::getDeptId, 20).ne(XEmp::getStateCode, 1).count());
			// eq(null):非严格模式跳过条件
			assertEquals(8, q.get().eq(XEmp::getDeptId, null).count());
		});
		step(db, failures, pass, "Q3 gt/ge/lt/le", () -> {
			assertEquals(2, q.get().gt(XEmp::getSalary, bd("2000")).count());
			assertEquals(3, q.get().ge(XEmp::getSalary, bd("2000")).count());
			assertEquals(1, q.get().lt(XEmp::getSalary, bd("100")).count());
			assertEquals(2, q.get().le(XEmp::getSalary, bd("100")).count());
			assertEquals(5, q.get().gt(XEmp::getSalary, bd("100")).le(XEmp::getSalary, bd("2500")).count());
		});
		step(db, failures, pass, "Q4 between/notBetween", () -> {
			assertEquals(3, q.get().between(XEmp::getSalary, bd("500"), bd("1500")).count());
			assertEquals(5, q.get().notBetween(XEmp::getSalary, bd("500"), bd("1500")).count());
		});
		step(db, failures, pass, "Q5 in/notIn", () -> {
			assertEquals(3, q.get().in(XEmp::getId, Arrays.asList(1, 2, 3)).count());
			assertEquals(2, q.get().in(XEmp::getId, 1, 2).count());
			assertEquals(1, q.get().notIn(XEmp::getId, Arrays.asList(1, 2, 3, 4, 5, 6, 7)).count());
			assertEquals(5, q.get().in(XEmp::getDeptId, Arrays.asList(10, 30)).count());
			// notIn遇null:部门null的Dave不命中(SQL三值逻辑,全库一致),只余部门20两人
			assertEquals(2, q.get().notIn(XEmp::getDeptId, Arrays.asList(10, 30)).count());
		});
		step(db, failures, pass, "Q6 in超1000项", () -> {
			List<Integer> big = new ArrayList<>();
			for (int i = 1; i <= 1500; i++) {
				big.add(i);
			}
			assertEquals(8, q.get().in(XEmp::getId, big).count());
		});
		step(db, failures, pass, "Q7 like家族", () -> {
			assertEquals(1, q.get().like(XEmp::getStaffName, "ob").count());
			assertEquals(6, q.get().notLike(XEmp::getStaffName, "o").count());
			assertEquals(1, q.get().likeLeft(XEmp::getStaffName, "ce").count());
			assertEquals(1, q.get().likeRight(XEmp::getStaffName, "Fr").count());
			assertEquals(1, q.get().likeExact(XEmp::getStaffName, "G%ray").count());
			assertEquals(1, q.get().likeExact(XEmp::getStaffName, "H_i").count());
		});
		step(db, failures, pass, "Q8 isNull/isNotNull", () -> {
			assertEquals(1, q.get().isNull(XEmp::getDeptId).count());
			assertEquals(7, q.get().isNotNull(XEmp::getDeptId).count());
			assertEquals(1, q.get().isNull(XEmp::getEnabled).count());
			assertEquals(7, q.get().isNotNull(XEmp::getEnabled).count());
			assertEquals(1, q.get().isNull(XEmp::getGender).count());
			assertEquals(1, q.get().isNull(XEmp::getBirthDay).count());
			assertEquals(1, q.get().isNull(XEmp::getCreateTime).count());
		});
		step(db, failures, pass, "Q9 and/or/nested", () -> {
			assertEquals(2, q.get().eq(XEmp::getStateCode, 1)
					.and(n -> n.eq(XEmp::getDeptId, 10).or().eq(XEmp::getDeptId, 20)).count());
			assertEquals(2, q.get().eq(XEmp::getId, 1).or().eq(XEmp::getId, 3).count());
			assertEquals(2, q.get().eq(XEmp::getStateCode, 1)
					.and(n -> n.nested(m -> m.eq(XEmp::getDeptId, 10).or().eq(XEmp::getDeptId, 30))).count());
			assertEquals(2, q.get().eq(XEmp::getId, 1).or(n -> n.eq(XEmp::getId, 3).eq(XEmp::getStateCode, 0)).count());
			assertEquals(4, q.get().not(n -> n.eq(XEmp::getStateCode, 1)).count());
		});
		step(db, failures, pass, "Q10 exists/notExists子查询", () -> {
			assertEquals(3, q.get().exists(XDept.class,
					s -> s.eq(XDept::getId, OuterRef.of(XEmp::getDeptId)).eq(XDept::getDeptName, "RD")).count());
			assertEquals(1, q.get().notExists(XDept.class,
					s -> s.eq(XDept::getId, OuterRef.of(XEmp::getDeptId))).count());
		});
		step(db, failures, pass, "Q11 inSql", () -> {
			assertEquals(2, q.get().inSql(XEmp::getDeptId, "select ID from lam_x_dept where DEPT_NAME = 'MKT'", null)
					.count());
			Map<String, Object> params = new HashMap<>();
			params.put("dn", "RD");
			assertEquals(3, q.get().inSql(XEmp::getDeptId, "select ID from lam_x_dept where DEPT_NAME = :dn", params)
					.count());
		});
		step(db, failures, pass, "Q12 inb", () -> {
			List<Object[]> pairs = new ArrayList<>();
			pairs.add(new Object[] { 10, 1 });
			pairs.add(new Object[] { 30, 1 });
			assertEquals(2, q.get().inb(XEmp::getDeptId, XEmp::getStateCode, pairs).count());
		});
		step(db, failures, pass, "Q13 排序/findTop/getFirst", () -> {
			assertEquals(Arrays.asList(1, 2, 3), ids(q.get().orderByAsc(XEmp::getId).findTop(3)));
			assertEquals(8, q.get().orderByDesc(XEmp::getId).getFirst().getId());
			assertEquals(8, q.get().orderByAsc(XEmp::getSalary).orderByDesc(XEmp::getId).getFirst().getId());
			assertEquals(Arrays.asList(3, 5, 2), ids(q.get().orderByDesc(XEmp::getSalary).findTop(3)));
		});
		step(db, failures, pass, "Q14 分页findPage", () -> {
			Page<XEmp> page = q.get().orderByAsc(XEmp::getId).findPage(new Page<>(3, 2));
			assertEquals(8L, page.getRecordCount());
			assertEquals(Arrays.asList(4, 5, 6), ids(page.getRows()));
			Page<XEmp> page2 = q.get().eq(XEmp::getDeptId, 10).orderByAsc(XEmp::getId).findPage(new Page<>(2, 2));
			assertEquals(3L, page2.getRecordCount());
			assertEquals(Arrays.asList(6), ids(page2.getRows()));
		});
		step(db, failures, pass, "Q15 count/exists", () -> {
			assertEquals(2L, q.get().eq(XEmp::getStateCode, 2).count());
			assertFalse(q.get().eq(XEmp::getId, 999).exists());
			assertTrue(q.get().eq(XEmp::getId, 1).exists());
		});
		step(db, failures, pass, "Q16 局部列select/findColumns/getScalar", () -> {
			assertEquals("Alice", q.get().select(XEmp::getStaffName).eq(XEmp::getId, 1).getOne().getStaffName());
			assertEquals(Arrays.asList("Alice", "Bob", "Carol", "Dave", "Eve", "Frank", "G%ray", "H_i"),
					q.get().orderByAsc(XEmp::getId).findColumns(XEmp::getStaffName));
			assertEquals(0, bd("1000.50").compareTo(q.get().eq(XEmp::getId, 1).getScalar(XEmp::getSalary)));
		});
		step(db, failures, pass, "Q17 distinct", () -> {
			List<XEmp> rows = q.get().select(XEmp::getDeptId).distinct().isNotNull(XEmp::getDeptId).find();
			assertEquals(3, rows.size());
			List<Integer> deptIds = new ArrayList<>();
			for (XEmp row : rows) {
				deptIds.add(row.getDeptId());
			}
			java.util.Collections.sort(deptIds);
			assertEquals(Arrays.asList(10, 20, 30), deptIds);
		});
		step(db, failures, pass, "Q18 groupBy/having", () -> {
			List<XEmp> groups = q.get()
					.select(JoinCol.count(XEmp::getId).as("id"), JoinCol.sum(XEmp::getSalary).as("salary"))
					.groupBy(XEmp::getDeptId).find();
			assertEquals(4, groups.size());
			BigDecimal total = BigDecimal.ZERO;
			BigDecimal dept10 = null;
			for (XEmp group : groups) {
				total = total.add(group.getSalary());
				if (group.getId() == 3) {
					dept10 = group.getSalary();
				}
			}
			assertEquals(0, bd("10680.75").compareTo(total));
			assertEquals(0, bd("4500.75").compareTo(dept10));
			Map<String, Object> params = new HashMap<>();
			params.put("total", bd("2000"));
			assertEquals(3, q.get().select(JoinCol.sum(XEmp::getSalary).as("salary")).groupBy(XEmp::getDeptId)
					.having("sum(SALARY) > :total", params).find().size());
		});
		step(db, failures, pass, "Q19 聚合终端max/min/sum/avg", () -> {
			assertEquals(Integer.valueOf(8), q.get().max(XEmp::getId));
			assertEquals(Integer.valueOf(1), q.get().min(XEmp::getId));
			assertEquals(0, bd("10680.75").compareTo(q.get().sum(XEmp::getSalary)));
			assertTrue(Math.abs(q.get().avg(XEmp::getSalary).doubleValue() - 1335.09375) < 0.001);
			assertEquals(Integer.valueOf(6), q.get().eq(XEmp::getDeptId, 10).max(XEmp::getId));
			assertEquals(0, bd("3000.50").compareTo(q.get().in(XEmp::getId, Arrays.asList(1, 2)).sum(XEmp::getSalary)));
			assertNull(q.get().eq(XEmp::getId, 999).max(XEmp::getId));
			assertNull(q.get().eq(XEmp::getId, 999).avg(XEmp::getSalary));
		});
		step(db, failures, pass, "Q20 聚合后复用构建器", () -> {
			LambdaQuery<XEmp> reuse = q.get().eq(XEmp::getDeptId, 10);
			assertEquals(Integer.valueOf(6), reuse.max(XEmp::getId));
			assertEquals(3L, reuse.count());
			List<XEmp> rows = reuse.find();
			assertEquals(Arrays.asList(1, 3, 6), sorted(rows));
			for (XEmp row : rows) {
				assertTrue(row.getStaffName() != null);
			}
			assertThrows(DataAccessException.class, () -> q.get().orderByAsc(XEmp::getId).max(XEmp::getId));
		});
		step(db, failures, pass, "Q21 join查询", () -> {
			assertEquals(3, q.get().leftJoin(XDept.class).on(XEmp::getDeptId, XDept::getId)
					.eq(XDept::getDeptName, "RD").find().size());
			assertEquals(2L, q.get().innerJoin(XDept.class).on(XEmp::getDeptId, XDept::getId)
					.eq(XDept::getDeptName, "MKT").count());
			assertEquals(Arrays.asList(4), sorted(q.get().leftJoin(XDept.class).on(XEmp::getDeptId, XDept::getId)
					.isNull(XDept::getId).find()));
			assertEquals(2L, q.get().leftJoin(XDept.class).on(XEmp::getDeptId, XDept::getId)
					.eq(XDept::getDeptName, "RD").gt(XEmp::getSalary, bd("600")).count());
			assertEquals("RD", q.get().leftJoin(XDept.class).on(XEmp::getDeptId, XDept::getId)
					.select(JoinCol.of(XEmp::getId).as("id"), JoinCol.of(XDept::getDeptName).as("staffName"))
					.eq(XEmp::getId, 1).getOne().getStaffName());
		});
		step(db, failures, pass, "Q22 join排序/分页/聚合", () -> {
			assertEquals(Arrays.asList(7, 5, 8, 2, 6, 3, 1),
					ids(q.get().innerJoin(XDept.class).on(XEmp::getDeptId, XDept::getId)
							.orderByAsc(XDept::getDeptName).orderByDesc(XEmp::getId).find()));
			Page<XEmp> page = q.get().innerJoin(XDept.class).on(XEmp::getDeptId, XDept::getId)
					.orderByAsc(XEmp::getId).findPage(new Page<>(2, 1));
			assertEquals(7L, page.getRecordCount());
			assertEquals(Arrays.asList(1, 2), ids(page.getRows()));
			assertEquals(Integer.valueOf(6), q.get().innerJoin(XDept.class).on(XEmp::getDeptId, XDept::getId)
					.eq(XDept::getDeptName, "RD").max(XEmp::getId));
		});
		step(db, failures, pass, "Q23 union/unionAll", () -> {
			assertEquals(1, branch(dao, 1).union(branch(dao, 1)).find().size());
			assertEquals(2, branch(dao, 1).unionAll(branch(dao, 1)).find().size());
			LambdaQuery<XEmp> distinct = branch(dao, 1).union(branch(dao, 3));
			assertEquals(2, distinct.count());
			assertEquals(Arrays.asList(1, 3), ids(distinct.orderByAsc(XEmp::getId).find()));
		});
		step(db, failures, pass, "Q24 CTE with/fromCte", () -> {
			LambdaQuery<XEmp> cte = dao.lambdaQuery(XEmp.class).from(XEmp.class).select(JoinCol.raw("*"))
					.eq(XEmp::getStateCode, 1);
			assertEquals(4, dao.lambdaQuery(XEmp.class).with("u", cte).fromCte("u").find().size());
			LambdaQuery<XEmp> cte2 = dao.lambdaQuery(XEmp.class).from(XEmp.class).select(JoinCol.raw("*"))
					.eq(XEmp::getStateCode, 1);
			assertEquals(1, dao.lambdaQuery(XEmp.class).with("u", cte2).fromCte("u").eq(XEmp::getId, 7).find().size());
			// CTE只出id列,外层显式只取该列
			LambdaQuery<XEmp> cte3 = dao.lambdaQuery(XEmp.class).from(XEmp.class)
					.select(JoinCol.of(XEmp::getId).as("id")).eq(XEmp::getStateCode, 1);
			assertEquals(Arrays.asList(1, 2, 4, 7), ids(dao.lambdaQuery(XEmp.class).with("u", cte3).fromCte("u")
					.select(JoinCol.of(XEmp::getId).as("id")).orderByAsc(XEmp::getId).find()));
		});
		step(db, failures, pass, "Q25 布尔绑定", () -> {
			assertEquals(Arrays.asList(1, 3, 4, 7), sorted(q.get().eq(XEmp::getEnabled, true).find()));
			assertEquals(Arrays.asList(2, 6, 8), sorted(q.get().eq(XEmp::getEnabled, false).find()));
			assertEquals(Arrays.asList(1, 3, 4, 7), sorted(q.get().eq(XEmp::getEnabled, 1).find()));
			assertEquals(Arrays.asList(2, 6, 8), sorted(q.get().eq(XEmp::getEnabled, 0).find()));
		});
		step(db, failures, pass, "Q26 日期时间条件", () -> {
			assertEquals(Arrays.asList(1, 3, 6), sorted(q.get().between(XEmp::getBirthDay, ld("1988-01-01"),
					ld("1995-12-31")).find()));
			assertEquals(5, q.get().ge(XEmp::getCreateTime, ldt("2024-03-01T00:00:00")).count());
			assertEquals(Arrays.asList(1), sorted(q.get().eq(XEmp::getBirthDay, ld("1990-01-15")).find()));
			assertEquals(Arrays.asList(2),
					sorted(q.get().eq(XEmp::getCreateTime, ldt("2024-02-01T10:00:00")).find()));
		});
		step(db, failures, pass, "Q27 枚举条件", () -> assertEquals(Arrays.asList(1, 3, 7),
				sorted(q.get().eq(XEmp::getGender, Gender.FEMALE).find())));
		step(db, failures, pass, "Q28 类型读回", () -> {
			XEmp row = q.get().eq(XEmp::getId, 1).getOne();
			assertEquals("Alice", row.getStaffName());
			assertEquals(Integer.valueOf(10), row.getDeptId());
			assertEquals(0, bd("1000.50").compareTo(row.getSalary()));
			assertEquals(Boolean.TRUE, row.getEnabled());
			assertEquals("FEMALE", row.getGender());
			assertEquals(ld("1990-01-15"), row.getBirthDay());
			assertEquals(ldt("2024-01-01T10:00:00"), row.getCreateTime());
			assertTrue(Arrays.equals(new byte[] { 1, 2, 3 }, row.getData()));
			XEmp eve = q.get().eq(XEmp::getId, 5).getOne();
			assertNull(eve.getEnabled());
			assertNull(eve.getBirthDay());
			assertNull(eve.getCreateTime());
			assertNull(eve.getData());
		});
		step(db, failures, pass, "Q29 二进制eq/in", () -> {
			if (!binaryComparable(db)) {
				return;
			}
			assertEquals(Arrays.asList(1), sorted(q.get().eq(XEmp::getData, new byte[] { 1, 2, 3 }).find()));
			List<byte[]> bins = new ArrayList<>();
			bins.add(new byte[] { 4, 5 });
			bins.add(new byte[] { 9 });
			assertEquals(Arrays.asList(2, 6), sorted(q.get().in(XEmp::getData, bins).find()));
		});
	}

	private static LambdaQuery<XEmp> branch(LightDao dao, int id) {
		return dao.lambdaQuery(XEmp.class).from(XEmp.class)
				.select(JoinCol.of(XEmp::getId).as("id"), JoinCol.of(XEmp::getStaffName).as("staffName"))
				.eq(XEmp::getId, id);
	}

	// ==================== 更新/删除矩阵(写) ====================

	private void dml(String db, LightDao dao, Connection conn, List<String> failures, int[] pass) {
		step(db, failures, pass, "U1 set单列", () -> {
			assertEquals(1L, dao.lambdaUpdate(XEmp.class).set(XEmp::getSalary, bd("1111.11")).eq(XEmp::getId, 1)
					.update());
			assertEquals(0, bd("1111.11").compareTo(salaryOf(dao, 1)));
		});
		step(db, failures, pass, "U2 set多列+setNull+in", () -> {
			assertEquals(2L, dao.lambdaUpdate(XEmp.class).set(XEmp::getStateCode, 9).setNull(XEmp::getDeptId)
					.in(XEmp::getId, Arrays.asList(3, 4)).update());
			assertEquals(Arrays.asList(3, 4), sorted(dao.lambdaQuery(XEmp.class).isNull(XEmp::getDeptId).find()));
			assertEquals(2L, dao.lambdaQuery(XEmp.class).eq(XEmp::getStateCode, 9).count());
		});
		step(db, failures, pass, "U3 setExpr(?与:name)", () -> {
			assertEquals(1L, dao.lambdaUpdate(XEmp.class).setExpr(XEmp::getSalary, "salary + ?", bd("100"))
					.eq(XEmp::getId, 6).update());
			assertEquals(0, bd("600.00").compareTo(salaryOf(dao, 6)));
			assertEquals(1L, dao.lambdaUpdate(XEmp.class).setExpr(XEmp::getSalary, "salary * :ratio", bd("1.10"))
					.eq(XEmp::getId, 6).update());
			assertEquals(0, bd("660.00").compareTo(salaryOf(dao, 6)));
			// 条件为false的set不渲染
			assertEquals(1L, dao.lambdaUpdate(XEmp.class).set(false, XEmp::getStateCode, 77)
					.set(XEmp::getStaffName, "Frank2").eq(XEmp::getId, 6).update());
			assertEquals("Frank2", dao.lambdaQuery(XEmp.class).eq(XEmp::getId, 6).getScalar(XEmp::getStaffName));
			assertEquals(2, dao.lambdaQuery(XEmp.class).eq(XEmp::getId, 6).getScalar(XEmp::getStateCode).intValue());
		});
		step(db, failures, pass, "U4 set布尔/日期/枚举", () -> {
			assertEquals(1L, dao.lambdaUpdate(XEmp.class).set(XEmp::getEnabled, false)
					.set(XEmp::getBirthDay, ld("1988-07-08")).set(XEmp::getGender, Gender.FEMALE).eq(XEmp::getId, 1)
					.update());
			XEmp row = dao.lambdaQuery(XEmp.class).eq(XEmp::getId, 1).getOne();
			assertEquals(Boolean.FALSE, row.getEnabled());
			assertEquals(ld("1988-07-08"), row.getBirthDay());
			assertEquals("FEMALE", row.getGender());
		});
		step(db, failures, pass, "U5 set二进制", () -> {
			assertEquals(1L, dao.lambdaUpdate(XEmp.class).set(XEmp::getData, new byte[] { 7, 8, 9 }).eq(XEmp::getId, 3)
					.update());
			assertTrue(Arrays.equals(new byte[] { 7, 8, 9 },
					dao.lambdaQuery(XEmp.class).eq(XEmp::getId, 3).getOne().getData()));
			assertEquals(1L, dao.lambdaUpdate(XEmp.class).setNull(XEmp::getData).eq(XEmp::getId, 2).update());
			assertNull(dao.lambdaQuery(XEmp.class).eq(XEmp::getId, 2).getOne().getData());
		});
		step(db, failures, pass, "U6 setNull字符串", () -> {
			assertEquals(1L, dao.lambdaUpdate(XEmp.class).setNull(XEmp::getStaffName).eq(XEmp::getId, 2).update());
			assertEquals(Arrays.asList(2), sorted(dao.lambdaQuery(XEmp.class).isNull(XEmp::getStaffName).find()));
		});
		step(db, failures, pass, "U7 join更新", () -> {
			assertEquals(2L, dao.lambdaUpdate(XEmp.class).innerJoin(XDept.class).on(XEmp::getDeptId, XDept::getId)
					.set(XEmp::getStateCode, 7).eq(XDept::getDeptName, "MKT").update());
			assertEquals(Arrays.asList(2, 8), sorted(dao.lambdaQuery(XEmp.class).eq(XEmp::getStateCode, 7).find()));
			assertEquals(1L, dao.lambdaUpdate(XEmp.class).innerJoin(XDept.class).on(XEmp::getDeptId, XDept::getId)
					.setExpr(XEmp::getSalary, "salary + ?", bd("1")).eq(XDept::getDeptName, "RD").eq(XEmp::getId, 1)
					.update());
			BigDecimal joined = salaryOf(dao, 1);
			// SQLServer引擎口径(非框架缺陷,裸JDBC同结果):mssql-jdbc把scale=0的BigDecimal按numeric(38,0)发送,
			// decimal(10,2)+numeric(38,0)结果精度超38被降scale→1112.00;setString/setInt或scale>0的参数则得1112.11
			BigDecimal expected = db.equals("sqlserver") ? bd("1112.00") : bd("1112.11");
			assertEquals(0, expected.compareTo(joined), "join setExpr后salary=" + joined);
		});
		step(db, failures, pass, "G1 守卫", () -> {
			assertThrows(DataAccessException.class,
					() -> dao.lambdaUpdate(XEmp.class).set(XEmp::getStateCode, 1).update());
			assertThrows(DataAccessException.class, () -> dao.lambdaDelete(XEmp.class).delete());
			assertThrows(DataAccessException.class,
					() -> dao.lambdaQuery(XEmp.class).strict().in(XEmp::getId, new ArrayList<Integer>()).find());
			assertThrows(DataAccessException.class,
					() -> dao.lambdaQuery(XEmp.class).strict().eq(XEmp::getDeptId, null).find());
			assertThrows(DataAccessException.class, () -> dao.lambdaQuery(XEmp.class).eq(XEmp::getEnabled, 2).find());
			assertThrows(DataAccessException.class, () -> dao.lambdaQuery(XEmp.class).eq(XEmp::getId, "abc").find());
		});
		step(db, failures, pass, "D1 单表删除", () -> {
			assertEquals(1L, dao.lambdaDelete(XEmp.class).eq(XEmp::getId, 8).delete());
			assertFalse(dao.lambdaQuery(XEmp.class).eq(XEmp::getId, 8).exists());
		});
		step(db, failures, pass, "D2 join删除主表", () -> {
			assertEquals(2L, dao.lambdaDelete(XEmp.class).innerJoin(XDept.class).on(XEmp::getDeptId, XDept::getId)
					.eq(XDept::getDeptName, "HR").delete());
			assertEquals(Arrays.asList(1, 2, 3, 4, 6), sorted(dao.lambdaQuery(XEmp.class).find()));
		});
		step(db, failures, pass, "D3 deleteTables删从表", () -> {
			assertEquals(1L, dao.lambdaDelete(XEmp.class).leftJoin(XDept.class).on(XEmp::getDeptId, XDept::getId)
					.deleteTables(XDept.class).eq(XDept::getDeptName, "MKT").delete());
			assertNull(dao.lambdaQuery(XDept.class).eq(XDept::getId, 20).getOne());
			assertTrue(dao.lambdaQuery(XEmp.class).eq(XEmp::getId, 2).exists());
		});
	}

	private static void dropQuietly(Statement st, String table) {
		try {
			st.execute("drop table " + table);
		} catch (Exception ignore) {
			// 表不存在
		}
	}
}
