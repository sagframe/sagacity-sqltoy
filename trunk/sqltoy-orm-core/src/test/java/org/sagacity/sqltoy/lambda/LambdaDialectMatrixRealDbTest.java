package org.sagacity.sqltoy.lambda;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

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
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.support.RealDbProbeSupport;

import com.alibaba.druid.pool.DruidDataSource;

/**
 * @description lambda方言敏感特性真库矩阵:在MySQL/PostgreSQL/SQLServer三真库上对照执行同一组
 *              方言敏感特性(递归CTE、union/unionAll、select别名大小写查重、join更新/删除EXISTS可移植改写、
 *              like转义、分页findPage/findTop、boolean/Integer 0-1与byte[]二进制绑定、fromFast分页下推/fromCte),
 *              全部以执行级断言(find().size()/getOne()/count()/update()/delete()落库)验证,而非仅SQL文本。
 *              <p>
 *              每库独立建表/清理,表名带库前缀(lam_dm_mysql_/lam_dm_pg_/lam_dm_mssql_)避免与既有用例冲突;
 *              实体用"基类持@Column字段+子类仅@Entity"复用,lambda按实例化类型解析到子类(已验证)。
 *              连不上的库用TCP探测+SQLException优雅跳过,三库均不可达整方法abort(参照RealDbProbeSupport)。
 *              SQLServer无databaseName默认master,建表落在master。本测试只跑三真库,不跑H2。
 *              </p>
 * @author zhongxuchen
 */
@DisplayName("lambda方言敏感特性真库矩阵(MySQL/PG/SQLServer)")
public class LambdaDialectMatrixRealDbTest {

	private static final String PWD = "Sqltoy@2026";

	/** 探针:[0]=库名 [1]=驱动 [2]=url [3]=用户 [4]=密码 */
	private static final String[][] PROBES = {
				{ "mysql", "com.mysql.cj.jdbc.Driver",
						"jdbc:mysql://localhost:3307/sqltoy?useSSL=false&allowPublicKeyRetrieval=true", "root", PWD },
			{ "postgresql", "org.postgresql.Driver", "jdbc:postgresql://localhost:5433/sqltoy_verify", "postgres", PWD },
			{ "sqlserver", "com.microsoft.sqlserver.jdbc.SQLServerDriver",
					"jdbc:sqlserver://localhost:1434;encrypt=false;trustServerCertificate=true", "sa", PWD } };

	// ==================== 实体基类(持@Column字段与getter/setter,子类仅@Entity定表名) ====================

	public static class RowBase implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		@Column(name = "NAME")
		private String name;
		@Column(name = "DEPT_ID")
		private Integer deptId;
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

		public Integer getDeptId() {
			return deptId;
		}

		public void setDeptId(Integer deptId) {
			this.deptId = deptId;
		}

		public Integer getStatus() {
			return status;
		}

		public void setStatus(Integer status) {
			this.status = status;
		}
	}

	public static class DeptBase implements Serializable {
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

	public static class OrgBase implements Serializable {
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

	public static class MixBase implements Serializable {
		private static final long serialVersionUID = 1L;
		@Id
		@Column(name = "ID")
		private Integer id;
		@Column(name = "FLAG")
		private Boolean flag;
		@Column(name = "CODE")
		private Integer code;
		@Column(name = "PAYLOAD")
		private byte[] payload;

		public Integer getId() {
			return id;
		}

		public void setId(Integer id) {
			this.id = id;
		}

		public Boolean getFlag() {
			return flag;
		}

		public void setFlag(Boolean flag) {
			this.flag = flag;
		}

		public Integer getCode() {
			return code;
		}

		public void setCode(Integer code) {
			this.code = code;
		}

		public byte[] getPayload() {
			return payload;
		}

		public void setPayload(byte[] payload) {
			this.payload = payload;
		}
	}

	// ---- MySQL 子类 ----
	@Entity(tableName = "lam_dm_mysql_row")
	public static class MxRow extends RowBase {
		private static final long serialVersionUID = 1L;
	}

	@Entity(tableName = "lam_dm_mysql_dept")
	public static class MxDept extends DeptBase {
		private static final long serialVersionUID = 1L;
	}

	@Entity(tableName = "lam_dm_mysql_org")
	public static class MxOrg extends OrgBase {
		private static final long serialVersionUID = 1L;
	}

	@Entity(tableName = "lam_dm_mysql_mix")
	public static class MxMix extends MixBase {
		private static final long serialVersionUID = 1L;
	}

	// ---- PostgreSQL 子类 ----
	@Entity(tableName = "lam_dm_pg_row")
	public static class PgRow extends RowBase {
		private static final long serialVersionUID = 1L;
	}

	@Entity(tableName = "lam_dm_pg_dept")
	public static class PgDept extends DeptBase {
		private static final long serialVersionUID = 1L;
	}

	@Entity(tableName = "lam_dm_pg_org")
	public static class PgOrg extends OrgBase {
		private static final long serialVersionUID = 1L;
	}

	@Entity(tableName = "lam_dm_pg_mix")
	public static class PgMix extends MixBase {
		private static final long serialVersionUID = 1L;
	}

	// ---- SQLServer 子类 ----
	@Entity(tableName = "lam_dm_mssql_row")
	public static class MsRow extends RowBase {
		private static final long serialVersionUID = 1L;
	}

	@Entity(tableName = "lam_dm_mssql_dept")
	public static class MsDept extends DeptBase {
		private static final long serialVersionUID = 1L;
	}

	@Entity(tableName = "lam_dm_mssql_org")
	public static class MsOrg extends OrgBase {
		private static final long serialVersionUID = 1L;
	}

	@Entity(tableName = "lam_dm_mssql_mix")
	public static class MsMix extends MixBase {
		private static final long serialVersionUID = 1L;
	}

	/**
	 * 递归CTE结果VO:列与CTE输出别名id/pid/name对齐;仅经fromCte引用,表名不参与实际查询,三库共用
	 */
	@Entity(tableName = "lam_dm_tree_vo")
	public static class TreeVO implements Serializable {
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

	// ==================== 方言套件(每库一套实体类+列引用+表名+方言DDL/limit) ====================

	/** 行+部门套件:union/别名查重/join DML/like/分页/fromFast-fromCte 共用 */
	private static final class RowKit<T, D> {
		final Class<T> row;
		final Class<D> dept;
		final LambdaFn<T, Integer> id;
		final LambdaFn<T, String> name;
		final LambdaFn<T, Integer> deptId;
		final LambdaFn<T, Integer> status;
		final LambdaFn<D, Integer> deptPk;
		final LambdaFn<D, String> deptName;
		final String rowTable;
		final String deptTable;
		final String lastLimit2;

		RowKit(Class<T> row, Class<D> dept, LambdaFn<T, Integer> id, LambdaFn<T, String> name,
				LambdaFn<T, Integer> deptId, LambdaFn<T, Integer> status, LambdaFn<D, Integer> deptPk,
				LambdaFn<D, String> deptName, String rowTable, String deptTable, String lastLimit2) {
			this.row = row;
			this.dept = dept;
			this.id = id;
			this.name = name;
			this.deptId = deptId;
			this.status = status;
			this.deptPk = deptPk;
			this.deptName = deptName;
			this.rowTable = rowTable;
			this.deptTable = deptTable;
			this.lastLimit2 = lastLimit2;
		}
	}

	/** 组织树套件:递归CTE */
	private static final class OrgKit<T> {
		final Class<T> org;
		final LambdaFn<T, Integer> id;
		final LambdaFn<T, Integer> pid;
		final LambdaFn<T, String> name;
		final String orgTable;

		OrgKit(Class<T> org, LambdaFn<T, Integer> id, LambdaFn<T, Integer> pid, LambdaFn<T, String> name,
				String orgTable) {
			this.org = org;
			this.id = id;
			this.pid = pid;
			this.name = name;
			this.orgTable = orgTable;
		}
	}

	/** 布尔/整型0-1/二进制套件 */
	private static final class MixKit<T> {
		final Class<T> mix;
		final LambdaFn<T, Integer> id;
		final LambdaFn<T, Boolean> flag;
		final LambdaFn<T, Integer> code;
		final LambdaFn<T, byte[]> payload;
		final String mixTable;
		final String flagType;
		final String payloadType;

		MixKit(Class<T> mix, LambdaFn<T, Integer> id, LambdaFn<T, Boolean> flag, LambdaFn<T, Integer> code,
				LambdaFn<T, byte[]> payload, String mixTable, String flagType, String payloadType) {
			this.mix = mix;
			this.id = id;
			this.flag = flag;
			this.code = code;
			this.payload = payload;
			this.mixTable = mixTable;
			this.flagType = flagType;
			this.payloadType = payloadType;
		}
	}

	private static final RowKit<MxRow, MxDept> MYSQL_ROW = new RowKit<>(MxRow.class, MxDept.class, MxRow::getId,
			MxRow::getName, MxRow::getDeptId, MxRow::getStatus, MxDept::getDeptId, MxDept::getDeptName,
			"lam_dm_mysql_row", "lam_dm_mysql_dept", "limit 2");
	private static final RowKit<PgRow, PgDept> PG_ROW = new RowKit<>(PgRow.class, PgDept.class, PgRow::getId,
			PgRow::getName, PgRow::getDeptId, PgRow::getStatus, PgDept::getDeptId, PgDept::getDeptName,
			"lam_dm_pg_row", "lam_dm_pg_dept", "limit 2");
	private static final RowKit<MsRow, MsDept> MSSQL_ROW = new RowKit<>(MsRow.class, MsDept.class, MsRow::getId,
			MsRow::getName, MsRow::getDeptId, MsRow::getStatus, MsDept::getDeptId, MsDept::getDeptName,
			"lam_dm_mssql_row", "lam_dm_mssql_dept", "offset 0 rows fetch next 2 rows only");

	private static final OrgKit<MxOrg> MYSQL_ORG = new OrgKit<>(MxOrg.class, MxOrg::getId, MxOrg::getPid,
			MxOrg::getName, "lam_dm_mysql_org");
	private static final OrgKit<PgOrg> PG_ORG = new OrgKit<>(PgOrg.class, PgOrg::getId, PgOrg::getPid, PgOrg::getName,
			"lam_dm_pg_org");
	private static final OrgKit<MsOrg> MSSQL_ORG = new OrgKit<>(MsOrg.class, MsOrg::getId, MsOrg::getPid,
			MsOrg::getName, "lam_dm_mssql_org");

	private static final MixKit<MxMix> MYSQL_MIX = new MixKit<>(MxMix.class, MxMix::getId, MxMix::getFlag,
			MxMix::getCode, MxMix::getPayload, "lam_dm_mysql_mix", "tinyint(1)", "varbinary(64)");
	private static final MixKit<PgMix> PG_MIX = new MixKit<>(PgMix.class, PgMix::getId, PgMix::getFlag, PgMix::getCode,
			PgMix::getPayload, "lam_dm_pg_mix", "boolean", "bytea");
	private static final MixKit<MsMix> MSSQL_MIX = new MixKit<>(MsMix.class, MsMix::getId, MsMix::getFlag,
			MsMix::getCode, MsMix::getPayload, "lam_dm_mssql_mix", "bit", "varbinary(64)");

	private static RowKit<?, ?> rowKit(String db) {
		if ("mysql".equals(db)) {
			return MYSQL_ROW;
		}
		if ("postgresql".equals(db)) {
			return PG_ROW;
		}
		return MSSQL_ROW;
	}

	private static OrgKit<?> orgKit(String db) {
		if ("mysql".equals(db)) {
			return MYSQL_ORG;
		}
		if ("postgresql".equals(db)) {
			return PG_ORG;
		}
		return MSSQL_ORG;
	}

	private static MixKit<?> mixKit(String db) {
		if ("mysql".equals(db)) {
			return MYSQL_MIX;
		}
		if ("postgresql".equals(db)) {
			return PG_MIX;
		}
		return MSSQL_MIX;
	}

	// ==================== 矩阵驱动与连接/清理支撑 ====================

	private interface MatrixBody {
		void run(String db, Connection ddl, LightDao dao) throws Exception;
	}

	private static Connection connect(String[] probe) throws Exception {
		Class.forName(probe[1]);
		DriverManager.setLoginTimeout(8);
		return DriverManager.getConnection(probe[2], probe[3], probe[4]);
	}

	private static void dropQuietly(Statement st, String table) {
		try {
			st.execute("drop table " + table);
		} catch (Exception ignore) {
			// 表不存在
		}
	}

	/**
	 * 逐库执行矩阵:TCP不可达或连接SQLException优雅跳过;断言/执行异常记为失败;三库全跳过则abort
	 */
	private void runMatrix(String feature, MatrixBody body) {
		List<String> skipped = new ArrayList<>();
		List<String> finished = new ArrayList<>();
		List<String> failures = new ArrayList<>();
		for (String[] probe : PROBES) {
			String db = probe[0];
			if (!RealDbProbeSupport.isReachable(probe[2])) {
				skipped.add(db + "(tcp-unreachable)");
				System.out.println("[" + feature + "] " + db + " SKIP: tcp unreachable");
				continue;
			}
			DruidDataSource ds = null;
			try (Connection ddl = connect(probe)) {
				ds = new DruidDataSource();
				ds.setDriverClassName(probe[1]);
				ds.setUrl(probe[2]);
				ds.setUsername(probe[3]);
				ds.setPassword(probe[4]);
				SqlToyContext context = new SqlToyContext();
				context.setDefaultDataSource(ds);
				context.initialize();
				LightDao dao = new DefaultLightDaoImpl(context);
				body.run(db, ddl, dao);
				finished.add(db);
				System.out.println("[" + feature + "] " + db + " OK");
			} catch (java.sql.SQLException e) {
				skipped.add(db + "(" + e.getMessage() + ")");
				System.out.println("[" + feature + "] " + db + " SKIP: " + e.getMessage());
			} catch (Throwable e) {
				failures.add(db + " -> " + e);
				System.out.println("[" + feature + "] " + db + " FAILED: " + e);
				e.printStackTrace(System.out);
			} finally {
				if (ds != null) {
					ds.close();
				}
			}
		}
		System.out.println("[" + feature + "] finished=" + finished + " skipped=" + skipped + " failed=" + failures.size());
		if (finished.isEmpty() && !skipped.isEmpty()) {
			Assumptions.abort(feature + ": 三库均不可达,优雅跳过(启动容器后执行) " + skipped);
		}
		assertTrue(failures.isEmpty(), feature + " 真库执行失败: " + failures);
	}

	private static <T, R> List<R> pluck(List<T> rows, Function<T, R> fn) {
		List<R> out = new ArrayList<>(rows.size());
		for (T row : rows) {
			out.add(fn.apply(row));
		}
		return out;
	}

	private static List<Integer> sortedIds(List<Integer> ids) {
		List<Integer> copy = new ArrayList<>(ids);
		java.util.Collections.sort(copy);
		return copy;
	}

	// ==================== 建表/种子数据 ====================

	private static <T, D> void seedRowDept(Connection ddl, RowKit<T, D> kit) throws Exception {
		try (Statement st = ddl.createStatement()) {
			dropQuietly(st, kit.rowTable);
			dropQuietly(st, kit.deptTable);
			st.execute("create table " + kit.rowTable + " (id int primary key, name varchar(100), dept_id int, status int)");
			st.execute("create table " + kit.deptTable + " (dept_id int primary key, dept_name varchar(50))");
			st.execute("insert into " + kit.deptTable + " values (10,'RD')");
			st.execute("insert into " + kit.deptTable + " values (20,'MKT')");
			st.execute("insert into " + kit.deptTable + " values (30,'EMPTY')");
			st.execute("insert into " + kit.rowTable + " values (1,'alice',10,1)");
			st.execute("insert into " + kit.rowTable + " values (2,'bob',10,1)");
			st.execute("insert into " + kit.rowTable + " values (3,'carol',20,1)");
			st.execute("insert into " + kit.rowTable + " values (4,'alice',20,1)");
			st.execute("insert into " + kit.rowTable + " values (5,'dave',30,0)");
		}
	}

	private static <T, D> void dropRowDept(Connection ddl, RowKit<T, D> kit) {
		try (Statement st = ddl.createStatement()) {
			dropQuietly(st, kit.rowTable);
			dropQuietly(st, kit.deptTable);
		} catch (Exception ignore) {
			// 清理失败不影响断言结论
		}
	}

	/** like夹具:含反斜杠/百分号/下划线,用PreparedStatement绑定避免各库字面量转义差异 */
	private static <T, D> void seedLike(Connection ddl, RowKit<T, D> kit) throws Exception {
		String[][] data = { { "1", "C:\\Users" }, { "2", "C:\\Windows" }, { "3", "C:\\Users\\_x" },
				{ "4", "D:\\Users" }, { "5", "end:C:\\" }, { "6", "50%off" }, { "7", "50Xoff" }, { "8", "a_b" },
				{ "9", "axb" }, { "10", "a\\%b" } };
		try (Statement st = ddl.createStatement()) {
			dropQuietly(st, kit.rowTable);
			st.execute("create table " + kit.rowTable + " (id int primary key, name varchar(100), dept_id int, status int)");
		}
		try (PreparedStatement ps = ddl.prepareStatement("insert into " + kit.rowTable + " values (?,?,null,0)")) {
			for (String[] row : data) {
				ps.setInt(1, Integer.parseInt(row[0]));
				ps.setString(2, row[1]);
				ps.addBatch();
			}
			ps.executeBatch();
		}
	}

	private static <T> void seedOrg(Connection ddl, OrgKit<T> kit) throws Exception {
		try (Statement st = ddl.createStatement()) {
			dropQuietly(st, kit.orgTable);
			st.execute("create table " + kit.orgTable + " (id int primary key, pid int, name varchar(50))");
			st.execute("insert into " + kit.orgTable + " values (1,null,'root')");
			st.execute("insert into " + kit.orgTable + " values (2,1,'a')");
			st.execute("insert into " + kit.orgTable + " values (3,1,'b')");
			st.execute("insert into " + kit.orgTable + " values (4,2,'a1')");
		}
	}

	private static <T> void seedMix(Connection ddl, MixKit<T> kit) throws Exception {
		try (Statement st = ddl.createStatement()) {
			dropQuietly(st, kit.mixTable);
			st.execute("create table " + kit.mixTable + " (id int primary key, flag " + kit.flagType + ", code int, payload "
					+ kit.payloadType + ")");
		}
		try (PreparedStatement ps = ddl.prepareStatement("insert into " + kit.mixTable + " values (?,?,?,?)")) {
			Object[][] data = { { 1, true, 1, new byte[] { 1, 2 } }, { 2, false, 0, new byte[] { 3, 4 } },
					{ 3, true, 1, new byte[] { 5, 6 } } };
			for (Object[] row : data) {
				ps.setInt(1, (Integer) row[0]);
				ps.setBoolean(2, (Boolean) row[1]);
				ps.setInt(3, (Integer) row[2]);
				ps.setBytes(4, (byte[]) row[3]);
				ps.addBatch();
			}
			ps.executeBatch();
		}
	}

	// ==================== 特性矩阵(每特性写一次,三库套件复用) ====================

	/** M1 递归CTE:列清单+组织树遍历+递归成员innerJoin;SQLServer递归成员outerJoin守卫拒绝 */
	private <T> void orgRecursive(OrgKit<T> kit, String db, Connection ddl, LightDao dao) throws Exception {
		try {
			seedOrg(ddl, kit);
			LambdaQuery<TreeVO> base = dao.lambdaQuery(TreeVO.class).from(kit.org)
					.select(JoinCol.of(kit.id).as("id"), JoinCol.of(kit.pid).as("pid"), JoinCol.of(kit.name).as("name"))
					.isNull(kit.pid);
			// 递归分支必须innerJoin(leftJoin无子也产行致递归不终止)
			LambdaQuery<TreeVO> rec = dao.lambdaQuery(TreeVO.class).fromCte("tree").innerJoin(kit.org)
					.on(kit.pid, TreeVO::getId)
					.select(JoinCol.of(kit.id).as("id"), JoinCol.of(kit.pid).as("pid"), JoinCol.of(kit.name).as("name"));
			LambdaQuery<TreeVO> inner = base.unionAll(rec);
			List<TreeVO> tree = dao.lambdaQuery(TreeVO.class).withRecursive("tree", inner, "id", "pid", "name")
					.fromCte("tree").find();
			assertEquals(4, tree.size(), db + " 递归CTE应遍历root/a/b/a1全4节点");
			assertEquals(List.of(1, 2, 3, 4), sortedIds(pluck(tree, TreeVO::getId)), db + " 递归CTE节点集合");
			// 递归CTE之上count同样成立
			LambdaQuery<TreeVO> base2 = dao.lambdaQuery(TreeVO.class).from(kit.org)
					.select(JoinCol.of(kit.id).as("id"), JoinCol.of(kit.pid).as("pid"), JoinCol.of(kit.name).as("name"))
					.isNull(kit.pid);
			LambdaQuery<TreeVO> rec2 = dao.lambdaQuery(TreeVO.class).fromCte("tree").innerJoin(kit.org)
					.on(kit.pid, TreeVO::getId)
					.select(JoinCol.of(kit.id).as("id"), JoinCol.of(kit.pid).as("pid"), JoinCol.of(kit.name).as("name"));
			assertEquals(4L, dao.lambdaQuery(TreeVO.class).withRecursive("tree", base2.unionAll(rec2), "id", "pid", "name")
					.fromCte("tree").count(), db + " 递归CTE count");

			// SQLServer递归成员禁止OUTER JOIN:框架硬守卫友好拦截(真库该语法本身非法)
			if ("sqlserver".equals(db)) {
				LambdaQuery<TreeVO> baseG = dao.lambdaQuery(TreeVO.class).from(kit.org)
						.select(JoinCol.of(kit.id).as("id"), JoinCol.of(kit.pid).as("pid"), JoinCol.of(kit.name).as("name"))
						.isNull(kit.pid);
				LambdaQuery<TreeVO> recG = dao.lambdaQuery(TreeVO.class).fromCte("tree").leftJoin(kit.org)
						.on(kit.pid, TreeVO::getId)
						.select(JoinCol.of(kit.id).as("id"), JoinCol.of(kit.pid).as("pid"), JoinCol.of(kit.name).as("name"));
				LambdaQuery<TreeVO> innerG = baseG.unionAll(recG);
				DataAccessException ex = assertThrows(DataAccessException.class,
						() -> dao.lambdaQuery(TreeVO.class).withRecursive("tree", innerG, "id", "pid", "name")
								.fromCte("tree").find());
				assertTrue(ex.getMessage().contains("SQL Server"), db + " 递归外连接守卫应指明SQL Server: " + ex.getMessage());
				System.out.println("[M1递归] sqlserver outer-join guard OK: " + ex.getMessage());
			}
		} finally {
			try (Statement st = ddl.createStatement()) {
				dropQuietly(st, kit.orgTable);
			}
		}
	}

	/** M2 union/unionAll:去重/不去重、count、根orderBy/last、分支自带orderBy包裹、findPage */
	private <T, D> void rowUnion(RowKit<T, D> kit, Connection ddl, LightDao dao) throws Exception {
		try {
			seedRowDept(ddl, kit);
			// unionAll不去重:dept10{alice,bob}+dept20{carol,alice}=4
			LambdaQuery<T> a1 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.of(kit.name).as("name"))
					.eq(kit.deptId, 10);
			LambdaQuery<T> a2 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.of(kit.name).as("name"))
					.eq(kit.deptId, 20);
			assertEquals(4, a1.unionAll(a2).find().size(), kit.rowTable + " unionAll应4行");
			// union去重:alice跨分支重复→{alice,bob,carol}=3
			LambdaQuery<T> d1 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.of(kit.name).as("name"))
					.eq(kit.deptId, 10);
			LambdaQuery<T> d2 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.of(kit.name).as("name"))
					.eq(kit.deptId, 20);
			LambdaQuery<T> distinct = d1.union(d2);
			assertEquals(3, distinct.find().size(), kit.rowTable + " union去重应3行");
			assertEquals(3L, distinct.count(), kit.rowTable + " union count应3");
			// union findPage:recordCount=3,页2行
			LambdaQuery<T> p1 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.of(kit.name).as("name"))
					.eq(kit.deptId, 10);
			LambdaQuery<T> p2 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.of(kit.name).as("name"))
					.eq(kit.deptId, 20);
			Page<T> page = p1.union(p2).findPage(new Page<>(2, 1));
			assertEquals(3L, page.getRecordCount(), kit.rowTable + " union findPage recordCount");
			assertEquals(2, page.getRows().size(), kit.rowTable + " union findPage页行数");

			// 根orderBy作用于整个union结果(输出列name),升序首alice
			LambdaQuery<T> o1 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.of(kit.name).as("name"))
					.eq(kit.deptId, 10);
			LambdaQuery<T> o2 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.of(kit.name).as("name"))
					.eq(kit.deptId, 20);
			List<T> ordered = o1.unionAll(o2).orderByAsc(kit.name).find();
			assertEquals(4, ordered.size(), kit.rowTable + " 根orderBy unionAll行数");
			assertEquals("alice", kit.name.apply(ordered.get(0)), kit.rowTable + " 根orderBy升序首行");
			assertEquals("carol", kit.name.apply(ordered.get(3)), kit.rowTable + " 根orderBy升序末行");

			// 根orderBy+last(方言limit)取前2:MySQL/PG limit 2,SQLServer offset/fetch
			LambdaQuery<T> l1 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.of(kit.name).as("name"))
					.eq(kit.deptId, 10);
			LambdaQuery<T> l2 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.of(kit.name).as("name"))
					.eq(kit.deptId, 20);
			List<T> limited = l1.unionAll(l2).orderByAsc(kit.name).last(kit.lastLimit2).find();
			assertEquals(2, limited.size(), kit.rowTable + " 根last应取2行");
			assertEquals("alice", kit.name.apply(limited.get(0)), kit.rowTable + " 根last首行");

			// 分支自带orderBy:SQLServer派生表包裹+legalizeDerivedInnerSql补offset 0 rows,其余库括号包裹
			LambdaQuery<T> b1 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.of(kit.name).as("name"))
					.eq(kit.deptId, 10);
			LambdaQuery<T> b2 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.of(kit.name).as("name"))
					.eq(kit.deptId, 20).orderByDesc(kit.name);
			assertEquals(4, b1.unionAll(b2).find().size(), kit.rowTable + " 分支orderBy包裹后unionAll应4行");
		} finally {
			dropRowDept(ddl, kit);
		}
	}

	/** M3 select别名仅大小写不同:三库结果列标签均碰撞,框架大小写不敏感查重拒绝 */
	private <T, D> void rowAliasCollision(RowKit<T, D> kit, Connection ddl, LightDao dao) throws Exception {
		try {
			seedRowDept(ddl, kit);
			DataAccessException ex = assertThrows(DataAccessException.class,
					() -> dao.lambdaQuery(kit.row)
							.select(JoinCol.of(kit.name).as("Status"), JoinCol.of(kit.status).as("status")).find());
			assertTrue(ex.getMessage().contains("Duplicate select alias"),
					kit.rowTable + " 应命中别名大小写查重守卫: " + ex.getMessage());
			System.out.println("[M3别名查重] " + kit.rowTable + " guard OK: " + ex.getMessage());
		} finally {
			dropRowDept(ddl, kit);
		}
	}

	/** M4 join更新/删除EXISTS可移植改写:三库落库正确且只命中行 */
	private <T, D> void rowJoinDml(RowKit<T, D> kit, Connection ddl, LightDao dao) throws Exception {
		try {
			seedRowDept(ddl, kit);
			// join更新:dept=RD(dept10)的row置status=9,命中id1,2共2行
			long updated = dao.lambdaUpdate(kit.row).innerJoin(kit.dept).on(kit.deptId, kit.deptPk)
					.set(kit.status, 9).eq(kit.deptName, "RD").update();
			assertEquals(2L, updated, kit.rowTable + " join更新应命中2行");
			assertEquals(2L, dao.lambdaQuery(kit.row).eq(kit.status, 9).count(), kit.rowTable + " status=9应2行");
			// 只命中行:非RD部门row不受影响
			assertEquals(1, dao.lambdaQuery(kit.row).eq(kit.id, 3).getScalar(kit.status).intValue(),
					kit.rowTable + " id3(MKT)不应被更新");
			assertEquals(0, dao.lambdaQuery(kit.row).eq(kit.id, 5).getScalar(kit.status).intValue(),
					kit.rowTable + " id5(EMPTY)不应被更新");

			// join删除主表:dept=MKT(dept20)的row删除,命中id3,4共2行
			long deleted = dao.lambdaDelete(kit.row).innerJoin(kit.dept).on(kit.deptId, kit.deptPk)
					.eq(kit.deptName, "MKT").delete();
			assertEquals(2L, deleted, kit.rowTable + " join删除主表应2行");
			assertNull(dao.lambdaQuery(kit.row).eq(kit.id, 3).getOne(), kit.rowTable + " id3应已删除");
			assertNull(dao.lambdaQuery(kit.row).eq(kit.id, 4).getOne(), kit.rowTable + " id4应已删除");
			assertEquals(3L, dao.lambdaQuery(kit.row).count(), kit.rowTable + " 删除后剩3行");

			// join删除被join的从表(deleteTables):dept=EMPTY(dept30)删除,命中1行
			long deptDeleted = dao.lambdaDelete(kit.row).leftJoin(kit.dept).on(kit.deptId, kit.deptPk)
					.deleteTables(kit.dept).eq(kit.deptName, "EMPTY").delete();
			assertEquals(1L, deptDeleted, kit.deptTable + " deleteTables应删1行");
			assertNull(dao.lambdaQuery(kit.dept).eq(kit.deptPk, 30).getOne(), kit.deptTable + " dept30应已删除");
		} finally {
			dropRowDept(ddl, kit);
		}
	}

	/** M5 like转义:%/_/反斜杠 三库匹配集与H2基准一致 */
	private <T, D> void rowLike(RowKit<T, D> kit, Connection ddl, LightDao dao) throws Exception {
		try {
			seedLike(ddl, kit);
			assertEquals(List.of(1, 2, 3), sortedIds(pluck(dao.lambdaQuery(kit.row).likeRight(kit.name, "C:\\").find(), kit.id)),
					kit.rowTable + " likeRight尾部反斜杠前缀匹配");
			assertEquals(List.of(1, 2, 3, 5), sortedIds(pluck(dao.lambdaQuery(kit.row).like(kit.name, "C:\\").find(), kit.id)),
					kit.rowTable + " like尾部反斜杠包含匹配");
			assertEquals(List.of(5), sortedIds(pluck(dao.lambdaQuery(kit.row).likeLeft(kit.name, "C:\\").find(), kit.id)),
					kit.rowTable + " likeLeft尾部反斜杠后缀匹配");
			assertEquals(List.of(4, 6, 7, 8, 9, 10),
					sortedIds(pluck(dao.lambdaQuery(kit.row).notLike(kit.name, "C:\\").find(), kit.id)),
					kit.rowTable + " notLike尾部反斜杠包含取反");
			assertEquals(List.of(8), sortedIds(pluck(dao.lambdaQuery(kit.row).likeRight(kit.name, "a_b").find(), kit.id)),
					kit.rowTable + " likeRight下划线字面量");
			assertEquals(List.of(6, 7), sortedIds(pluck(dao.lambdaQuery(kit.row).like(kit.name, "50%").find(), kit.id)),
					kit.rowTable + " like值自带%调用方通配符");
			assertEquals(List.of(6), sortedIds(pluck(dao.lambdaQuery(kit.row).likeExact(kit.name, "50%").find(), kit.id)),
					kit.rowTable + " likeExact百分号字面量");
			assertEquals(List.of(1, 2, 3),
					sortedIds(pluck(dao.lambdaQuery(kit.row).likeExactRight(kit.name, "C:\\").find(), kit.id)),
					kit.rowTable + " likeExactRight尾部反斜杠前缀字面量");
			assertEquals(List.of(5),
					sortedIds(pluck(dao.lambdaQuery(kit.row).likeExactLeft(kit.name, "C:\\").find(), kit.id)),
					kit.rowTable + " likeExactLeft尾部反斜杠后缀字面量");
			assertEquals(List.of(10), sortedIds(pluck(dao.lambdaQuery(kit.row).likeExact(kit.name, "a\\%b").find(), kit.id)),
					kit.rowTable + " likeExact反斜杠+百分号均字面量");
		} finally {
			try (Statement st = ddl.createStatement()) {
				dropQuietly(st, kit.rowTable);
			}
		}
	}

	/** M6 分页findPage/findTop:单表与join通道三库recordCount/rows */
	private <T, D> void rowPagination(RowKit<T, D> kit, Connection ddl, LightDao dao) throws Exception {
		try {
			seedRowDept(ddl, kit);
			// 单表findPage:5行,页大小2第1页→recordCount5,rows2(id1,2)
			Page<T> p1 = dao.lambdaQuery(kit.row).orderByAsc(kit.id).findPage(new Page<>(2, 1));
			assertEquals(5L, p1.getRecordCount(), kit.rowTable + " 单表findPage recordCount");
			assertEquals(2, p1.getRows().size(), kit.rowTable + " 单表findPage页行数");
			assertEquals(List.of(1, 2), pluck(p1.getRows(), kit.id), kit.rowTable + " 单表findPage第1页id");
			// 单表findPage第2页→id3,4
			Page<T> p2 = dao.lambdaQuery(kit.row).orderByAsc(kit.id).findPage(new Page<>(2, 2));
			assertEquals(List.of(3, 4), pluck(p2.getRows(), kit.id), kit.rowTable + " 单表findPage第2页id");
			// 单表findTop(2)→id1,2
			assertEquals(List.of(1, 2), pluck(dao.lambdaQuery(kit.row).orderByAsc(kit.id).findTop(2), kit.id),
					kit.rowTable + " 单表findTop");
			// join通道findPage:5行均匹配dept→recordCount5,rows2
			Page<T> jp = dao.lambdaQuery(kit.row).innerJoin(kit.dept).on(kit.deptId, kit.deptPk).orderByAsc(kit.id)
					.findPage(new Page<>(2, 1));
			assertEquals(5L, jp.getRecordCount(), kit.rowTable + " join findPage recordCount");
			assertEquals(2, jp.getRows().size(), kit.rowTable + " join findPage页行数");
			// join通道findTop(3)
			assertEquals(3, dao.lambdaQuery(kit.row).innerJoin(kit.dept).on(kit.deptId, kit.deptPk).orderByAsc(kit.id)
					.findTop(3).size(), kit.rowTable + " join findTop");
		} finally {
			dropRowDept(ddl, kit);
		}
	}

	/** M7 boolean/Integer 0-1绑定与byte[]二进制eq:三库匹配集与落库 */
	private <T> void mixTypes(MixKit<T> kit, Connection ddl, LightDao dao) throws Exception {
		try {
			seedMix(ddl, kit);
			// Boolean值绑定(三库均应通过)
			assertEquals(List.of(1, 3), sortedIds(pluck(dao.lambdaQuery(kit.mix).eq(kit.flag, true).find(), kit.id)),
					kit.mixTable + " eq(flag,true)");
			assertEquals(List.of(2), sortedIds(pluck(dao.lambdaQuery(kit.mix).eq(kit.flag, false).find(), kit.id)),
					kit.mixTable + " eq(flag,false)");
			// Integer列0/1
			assertEquals(List.of(1, 3), sortedIds(pluck(dao.lambdaQuery(kit.mix).eq(kit.code, 1).find(), kit.id)),
					kit.mixTable + " eq(code,1)");
			assertEquals(List.of(2), sortedIds(pluck(dao.lambdaQuery(kit.mix).eq(kit.code, 0).find(), kit.id)),
					kit.mixTable + " eq(code,0)");
			// byte[]二进制eq(三库均应通过)
			assertEquals(List.of(1), sortedIds(pluck(dao.lambdaQuery(kit.mix).eq(kit.payload, new byte[] { 1, 2 }).find(), kit.id)),
					kit.mixTable + " eq(payload,{1,2})");
			assertEquals(List.of(3), sortedIds(pluck(dao.lambdaQuery(kit.mix).eq(kit.payload, new byte[] { 5, 6 }).find(), kit.id)),
					kit.mixTable + " eq(payload,{5,6})");
			// 二进制读回逐字节一致
			T row1 = dao.lambdaQuery(kit.mix).eq(kit.id, 1).getOne();
			assertTrue(java.util.Arrays.equals(new byte[] { 1, 2 }, kit.payload.apply(row1)),
					kit.mixTable + " payload读回应为{1,2}");
			// Integer 0/1绑定到Boolean列(LambdaTypeChecker放行,契约:中央setNumberParam int→boolean)。
			// 在未改动数据上断言以隔离触发点:MySQL tinyint(1)/SQLServer bit隐式int比较可通过;
			// PostgreSQL严格类型,单表实体通道按值类型绑定Integer→setInt,报boolean=integer(方言缺口,见回报)。
			assertEquals(List.of(1, 3), sortedIds(pluck(dao.lambdaQuery(kit.mix).eq(kit.flag, 1).find(), kit.id)),
					kit.mixTable + " eq(flag,1)整型绑布尔");
			assertEquals(List.of(2), sortedIds(pluck(dao.lambdaQuery(kit.mix).eq(kit.flag, 0).find(), kit.id)),
					kit.mixTable + " eq(flag,0)整型绑布尔");
			// Boolean更新落库(置于最后,避免改动flag影响上面的整型绑布尔断言):id1置false后eq(flag,true)仅剩id3
			long upd = dao.lambdaUpdate(kit.mix).set(kit.flag, false).eq(kit.id, 1).update();
			assertEquals(1L, upd, kit.mixTable + " 布尔更新应1行");
			assertEquals(List.of(3), sortedIds(pluck(dao.lambdaQuery(kit.mix).eq(kit.flag, true).find(), kit.id)),
					kit.mixTable + " 布尔更新后eq(flag,true)");
		} finally {
			try (Statement st = ddl.createStatement()) {
				dropQuietly(st, kit.mixTable);
			}
		}
	}

	/** M8 fromFast分页下推与fromCte:三库recordCount/rows/count */
	private <T, D> void rowFastCte(RowKit<T, D> kit, Connection ddl, LightDao dao) throws Exception {
		try {
			seedRowDept(ddl, kit);
			// fromFast分页下推:内层status=1共4行,findPage页大小2→recordCount4,rows2
			LambdaQuery<T> fastInner = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.raw("*"))
					.eq(kit.status, 1).orderByDesc(kit.id);
			Page<T> fastPage = dao.lambdaQuery(kit.row).fromFast(fastInner, "t1").findPage(new Page<>(2, 1));
			assertEquals(4L, fastPage.getRecordCount(), kit.rowTable + " fromFast findPage recordCount");
			assertEquals(2, fastPage.getRows().size(), kit.rowTable + " fromFast findPage页行数");
			// fromFast count用内层简化SQL
			LambdaQuery<T> fastInner2 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.raw("*")).eq(kit.status, 1);
			assertEquals(4L, dao.lambdaQuery(kit.row).fromFast(fastInner2, "t1").count(), kit.rowTable + " fromFast count");

			// fromCte:外层引用CTE结果,status=1共4行
			LambdaQuery<T> cteInner = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.raw("*")).eq(kit.status, 1);
			assertEquals(4, dao.lambdaQuery(kit.row).with("u", cteInner).fromCte("u").find().size(),
					kit.rowTable + " fromCte find");
			LambdaQuery<T> cteInner2 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.raw("*")).eq(kit.status, 1);
			assertEquals(4L, dao.lambdaQuery(kit.row).with("u", cteInner2).fromCte("u").count(),
					kit.rowTable + " fromCte count");
			// fromCte之上再过滤:dept10且status1→id1,2
			LambdaQuery<T> cteInner3 = dao.lambdaQuery(kit.row).from(kit.row).select(JoinCol.raw("*")).eq(kit.status, 1);
			assertEquals(2, dao.lambdaQuery(kit.row).with("u", cteInner3).fromCte("u").eq(kit.deptId, 10).find().size(),
					kit.rowTable + " fromCte外层过滤");
		} finally {
			dropRowDept(ddl, kit);
		}
	}

	// ==================== 测试入口(每特性一个@Test,三库矩阵驱动) ====================

	@Test
	@DisplayName("M1:递归CTE列清单+组织树遍历+递归innerJoin;SQLServer递归外连接守卫")
	public void recursiveCteMatrix() {
		runMatrix("M1递归", (db, ddl, dao) -> orgRecursive(orgKit(db), db, ddl, dao));
	}

	@Test
	@DisplayName("M2:union/unionAll去重/count/根orderBy与last/分支orderBy包裹/findPage")
	public void unionMatrix() {
		runMatrix("M2union", (db, ddl, dao) -> rowUnion(rowKit(db), ddl, dao));
	}

	@Test
	@DisplayName("M3:select别名仅大小写不同三库均查重拒绝")
	public void aliasCaseCollisionMatrix() {
		runMatrix("M3别名查重", (db, ddl, dao) -> rowAliasCollision(rowKit(db), ddl, dao));
	}

	@Test
	@DisplayName("M4:join更新/删除EXISTS可移植改写三库落库正确且只命中行")
	public void joinDmlMatrix() {
		runMatrix("M4joinDML", (db, ddl, dao) -> rowJoinDml(rowKit(db), ddl, dao));
	}

	@Test
	@DisplayName("M5:like转义%/_/反斜杠三库匹配集一致")
	public void likeEscapeMatrix() {
		runMatrix("M5like", (db, ddl, dao) -> rowLike(rowKit(db), ddl, dao));
	}

	@Test
	@DisplayName("M6:分页findPage/findTop单表与join三库recordCount/rows")
	public void paginationMatrix() {
		runMatrix("M6分页", (db, ddl, dao) -> rowPagination(rowKit(db), ddl, dao));
	}

	@Test
	@DisplayName("M7:boolean/Integer 0-1绑定与byte[]二进制eq三库")
	public void booleanBinaryMatrix() {
		runMatrix("M7布尔二进制", (db, ddl, dao) -> mixTypes(mixKit(db), ddl, dao));
	}

	@Test
	@DisplayName("M8:fromFast分页下推与fromCte三库recordCount/rows/count")
	public void fastCteMatrix() {
		runMatrix("M8fastCte", (db, ddl, dao) -> rowFastCte(rowKit(db), ddl, dao));
	}
}
