package org.sagacity.sqltoy.dialect;

import java.util.stream.Collectors;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.Serializable;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.annotation.OneToMany;
import org.sagacity.sqltoy.config.annotation.Tenant;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.model.EntityQuery;
import org.sagacity.sqltoy.plugins.IUnifyFieldsHandler;
import org.sagacity.sqltoy.plugins.interceptors.TenantFilterInterceptor;
import org.sagacity.sqltoy.utils.DataSourceUtils;
import org.sagacity.sqltoy.utils.DataSourceUtils.DBType;

import lombok.Data;

class TenantCascadeIsolationTest {

	private JdbcDataSource source;
	private SqlToyContext context;
	private LightDao dao;

	@BeforeEach
	void initialize() throws Exception {
		source = new JdbcDataSource();
		source.setURL("jdbc:h2:mem:tenant_cascade_" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
		source.setUser("sa");
		execute("create table tenant_parent(id int primary key, tenant_id varchar(20), status int)",
				"create table tenant_child(id int primary key, parent_id int references tenant_parent(id))",
				"create table tenant_scoped_child(id int primary key, parent_id int references tenant_parent(id), tenant_id varchar(20))",
				"insert into tenant_parent values(1,'T1',1),(2,'T2',2),(3,'T1',2)",
				"insert into tenant_child values(10,1),(20,2),(30,3)",
				"create table tenant_composite_parent(id int, region_id int, tenant_id varchar(20), primary key(id,region_id))",
				"create table tenant_composite_child(id int primary key, parent_id int, region_id int, foreign key(parent_id,region_id) references tenant_composite_parent(id,region_id))",
				"insert into tenant_composite_parent values(1,10,'T1'),(1,20,'T2'),(2,10,'T1')",
				"insert into tenant_composite_child values(100,1,10),(200,1,20),(300,2,10)");
		context = new SqlToyContext();
		context.setDefaultDataSource(source);
		context.setUnifyFieldsHandler(new IUnifyFieldsHandler() {
			@Override
			public String getUserTenantId() {
				return "T1";
			}
		});
		context.setSqlInterceptors(Arrays.asList(new TenantFilterInterceptor()));
		context.initialize();
		dao = new DefaultLightDaoImpl(context);
	}

	@AfterEach
	void close() throws Exception {
		if (context != null) {
			context.destroy();
		}
		if (source != null) {
			execute("shutdown");
		}
	}

	@Test
	void entityQueryOrStaysWithinAuthorizedTenant() {
		List<Parent> rows = dao.findEntity(Parent.class,
				EntityQuery.create().where("status=? or status=?").values(1, 2).orderBy("id"));
		assertEquals(Arrays.asList(1, 3), rows.stream().map(Parent::getId).collect(Collectors.toList()));
		assertTrue(rows.stream().allMatch(row -> "T1".equals(row.getTenantId())));
	}

	@Test
	void deleteByQueryOrStaysWithinAuthorizedTenant() throws Exception {
		execute("delete from tenant_child");
		assertEquals(2L, dao.deleteByQuery(Parent.class,
				EntityQuery.create().where("status=? or status=?").values(1, 2)));
		assertEquals(1, count("tenant_parent", "tenant_id='T2'"));
	}

	@Test
	void rejectedSingleParentDeletePreservesChildren() throws Exception {
		assertEquals(0L, dao.delete(parent(2)));
		assertEquals(1, count("tenant_child", "parent_id=2"));
		assertEquals(3, count("tenant_parent", "1=1"));
	}

	@Test
	void authorizedSingleParentDeleteRemovesChildrenBeforeParent() throws Exception {
		assertEquals(1L, dao.delete(parent(1)));
		assertEquals(0, count("tenant_child", "parent_id=1"));
		assertEquals(2, count("tenant_parent", "1=1"));
	}

	@Test
	void mixedBatchDeletesOnlyAuthorizedParentsAndTheirChildren() throws Exception {
		assertEquals(2L, dao.deleteAll(Arrays.asList(parent(1), parent(2), parent(3))));
		assertEquals(1, count("tenant_parent", "id=2"));
		assertEquals(1, count("tenant_child", "parent_id=2"));
		assertEquals(1, count("tenant_child", "1=1"));
	}

	@Test
	void compositeParentKeysBindToCorrespondingBatchRows() throws Exception {
		assertEquals(0L, dao.delete(composite(1, 20)));
		assertEquals(1, count("tenant_composite_child", "parent_id=1 and region_id=20"));
		assertEquals(2L, dao.deleteAll(Arrays.asList(composite(1, 10), composite(1, 20), composite(2, 10))));
		assertEquals(1, count("tenant_composite_parent", "1=1"));
		assertEquals(1, count("tenant_composite_child", "region_id=20"));
	}

	@Test
	void childTenantInterceptorStillExecutesWithParentCheck() throws Exception {
		execute("delete from tenant_child", "insert into tenant_scoped_child values(10,1,'T1'),(20,2,'T2'),(30,3,'T1')");
		TenantChildParent allowed = new TenantChildParent();
		allowed.setId(1);
		TenantChildParent rejected = new TenantChildParent();
		rejected.setId(2);
		assertEquals(0L, dao.delete(rejected));
		assertEquals(1L, dao.deleteAll(Arrays.asList(allowed, rejected)));
		assertEquals(1, count("tenant_scoped_child", "parent_id=2"));
		assertEquals(0, count("tenant_scoped_child", "parent_id=1"));
	}

	@Test
	void cascadeWithoutTenantRestrictionRetainsNormalDeleteBehavior() throws Exception {
		context.setUnifyFieldsHandler(null);
		assertEquals(1L, dao.delete(parent(2)));
		assertEquals(0, count("tenant_child", "parent_id=2"));
		assertEquals(2L, dao.deleteAll(Arrays.asList(parent(1), parent(3))));
		assertEquals(0, count("tenant_parent", "1=1"));
	}

	@Test
	void sqlServerUsesExistingCompositeKeyFallback() {
		assertFalse(DataSourceUtils.isSupportMultiFieldIn(DBType.SQLSERVER));
		assertTrue(DataSourceUtils.isSupportMultiFieldIn(DBType.POSTGRESQL));
		assertTrue(DataSourceUtils.isSupportMultiFieldIn(DBType.MYSQL));
	}

	private Parent parent(int id) {
		Parent parent = new Parent();
		parent.setId(id);
		return parent;
	}

	private CompositeParent composite(int id, int regionId) {
		CompositeParent parent = new CompositeParent();
		parent.setId(id);
		parent.setRegionId(regionId);
		return parent;
	}

	private void execute(String... statements) throws Exception {
		try (Connection connection = source.getConnection(); Statement statement = connection.createStatement()) {
			for (String sql : statements) {
				statement.execute(sql);
			}
		}
	}

	private int count(String table, String condition) throws Exception {
		try (Connection connection = source.getConnection(); Statement statement = connection.createStatement();
				ResultSet result = statement.executeQuery("select count(*) from " + table + " where " + condition)) {
			result.next();
			return result.getInt(1);
		}
	}

	@Data
	@Entity(tableName = "tenant_parent")
	@Tenant(field = "tenantId")
	public static class Parent implements Serializable {
		@Id(strategy = "assign")
		@Column(name = "id")
		private Integer id;
		@Column(name = "tenant_id")
		private String tenantId;
		@Column(name = "status")
		private Integer status;
		@OneToMany(fields = { "id" }, mappedFields = { "parentId" }, delete = true)
		private List<Child> children;
	}

	@Data
	@Entity(tableName = "tenant_child")
	public static class Child implements Serializable {
		@Id(strategy = "assign")
		@Column(name = "id")
		private Integer id;
		@Column(name = "parent_id")
		private Integer parentId;
	}

	@Data
	@Entity(tableName = "tenant_composite_parent")
	@Tenant(field = "tenantId")
	public static class CompositeParent implements Serializable {
		@Id(strategy = "assign")
		@Column(name = "id")
		private Integer id;
		@Id(strategy = "assign")
		@Column(name = "region_id")
		private Integer regionId;
		@Column(name = "tenant_id")
		private String tenantId;
		@OneToMany(fields = { "id", "regionId" }, mappedFields = { "parentId", "regionId" }, delete = true)
		private List<CompositeChild> children;
	}

	@Data
	@Entity(tableName = "tenant_composite_child")
	public static class CompositeChild implements Serializable {
		@Id(strategy = "assign")
		@Column(name = "id")
		private Integer id;
		@Column(name = "parent_id")
		private Integer parentId;
		@Column(name = "region_id")
		private Integer regionId;
	}

	@Data
	@Entity(tableName = "tenant_parent")
	@Tenant(field = "tenantId")
	public static class TenantChildParent implements Serializable {
		@Id(strategy = "assign")
		@Column(name = "id")
		private Integer id;
		@Column(name = "tenant_id")
		private String tenantId;
		@OneToMany(fields = { "id" }, mappedFields = { "parentId" }, delete = true)
		private List<TenantChild> children;
	}

	@Data
	@Entity(tableName = "tenant_scoped_child")
	@Tenant(field = "tenantId")
	public static class TenantChild implements Serializable {
		@Id(strategy = "assign")
		@Column(name = "id")
		private Integer id;
		@Column(name = "parent_id")
		private Integer parentId;
		@Column(name = "tenant_id")
		private String tenantId;
	}
}
