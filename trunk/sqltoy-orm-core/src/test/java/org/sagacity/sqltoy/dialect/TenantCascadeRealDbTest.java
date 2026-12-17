package org.sagacity.sqltoy.dialect;

import java.util.stream.Collectors;
import java.util.Arrays;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.InputStream;
import java.io.Serializable;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.annotation.OneToMany;
import org.sagacity.sqltoy.config.annotation.Tenant;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.TableCascadeModel;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.impl.DefaultLightDaoImpl;
import org.sagacity.sqltoy.dialect.TenantCascadeIsolationTest.CompositeChild;
import org.sagacity.sqltoy.dialect.TenantCascadeIsolationTest.CompositeParent;
import org.sagacity.sqltoy.model.EntityQuery;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.plugins.IUnifyFieldsHandler;
import org.sagacity.sqltoy.plugins.interceptors.TenantFilterInterceptor;
import org.sagacity.sqltoy.support.RealDbProbeSupport;

import com.alibaba.druid.pool.DruidDataSource;

import lombok.Data;

class TenantCascadeRealDbTest {

	@Test
	void mysqlCompositeTenantLoadAndCascadeDelete() throws Exception {
		verifyComposite("mysql");
	}

	@Test
	void postgresCompositeTenantLoadAndCascadeDelete() throws Exception {
		verifyComposite("pg");
	}

	@Test
	void sqlServerCompositeTenantLoadAndCascadeDelete() throws Exception {
		verifyComposite("sqlserver");
	}

	@Test
	void oracleCompositeTenantLoadAndCascadeDelete() throws Exception {
		verifyComposite("oracle");
	}

	private void verifyComposite(String database) throws Exception {
		try (DruidDataSource source = dataSource(database)) {
			SqlToyContext context = context(source);
			String suffix = Long.toHexString(System.nanoTime());
			String parent = "stx_parent_" + suffix;
			String child = "stx_child_" + suffix;
			try (Connection connection = source.getConnection(); Statement statement = connection.createStatement()) {
				statement.execute("create table " + parent
						+ "(id int,region_id int,tenant_id varchar(20),primary key(id,region_id))");
				try {
					statement.execute("create table " + child + "(id int primary key,parent_id int,region_id int,"
							+ "foreign key(parent_id,region_id) references " + parent + "(id,region_id))");
					try {
						statement.execute("insert into " + parent + " values(1,10,'T1')");
						statement.execute("insert into " + parent + " values(1,20,'T2')");
						statement.execute("insert into " + parent + " values(2,10,'T1')");
						statement.execute("insert into " + child + " values(100,1,10)");
						statement.execute("insert into " + child + " values(200,1,20)");
						statement.execute("insert into " + child + " values(300,2,10)");
						EntityMeta meta = context.getEntityMeta(CompositeParent.class);
						meta.setTableName(parent);
						meta.setLoadSql(meta.getLoadSql(null).replace("tenant_composite_parent", parent));
						meta.setLoadAllSql(meta.getLoadAllSql().replace("tenant_composite_parent", parent));
						context.getEntityMeta(CompositeChild.class).setTableName(child);
						TableCascadeModel cascade = meta.getCascadeModels().get(0);
						cascade.setDeleteSubTableSql("delete from " + child + " where parent_id=? and region_id=?");
						LightDao dao = new DefaultLightDaoImpl(context);
						List<CompositeParent> keys = Arrays.asList(parent(1, 10), parent(1, 20), parent(2, 10));
						List<CompositeParent> loaded = dao.loadAll(keys);
						assertEquals(2, loaded.size(), database);
						assertEquals(Arrays.asList("T1", "T1"), loaded.stream().map(CompositeParent::getTenantId).collect(Collectors.toList()));
						assertEquals(0L, dao.delete(parent(1, 20)), database);
						assertEquals(3, count(statement, child));
						assertEquals(1L, dao.delete(parent(1, 10)), database);
						assertEquals(2, count(statement, child));
						assertEquals(1L, dao.deleteAll(Arrays.asList(parent(1, 20), parent(2, 10))), database);
						assertEquals(1, count(statement, parent));
						assertEquals(1, count(statement, child));
					} finally {
						statement.execute("drop table " + child);
					}
				} finally {
					statement.execute("drop table " + parent);
				}
			} finally {
				context.destroy();
			}
		}
	}

	@Test
	void mysqlSelfReferencingTenantCascadeRemainsUsable() throws Exception {
		try (DruidDataSource source = dataSource("mysql")) {
			SqlToyContext context = context(source);
			String table = "stx_tree_" + Long.toHexString(System.nanoTime());
			try (Connection connection = source.getConnection(); Statement statement = connection.createStatement()) {
				statement.execute("create table " + table + "(id int primary key,parent_id int,tenant_id varchar(20))");
				try {
					statement.execute("insert into " + table + " values(1,null,'T1'),(2,1,'T1'),(3,null,'T2'),(4,3,'T2')");
					EntityMeta meta = context.getEntityMeta(TreeNode.class);
					meta.setTableName(table);
					meta.getCascadeModels().get(0).setDeleteSubTableSql("delete from " + table + " where parent_id=?");
					LightDao dao = new DefaultLightDaoImpl(context);
					TreeNode rejected = new TreeNode();
					rejected.setId(3);
					assertEquals(0L, dao.delete(rejected));
					assertEquals(4, count(statement, table));
					TreeNode allowed = new TreeNode();
					allowed.setId(1);
					assertEquals(1L, dao.delete(allowed));
					assertEquals(2, count(statement, table));
					statement.execute("insert into " + table + " values(5,null,'T1'),(6,5,'T1')");
					TreeNode batchAllowed = new TreeNode();
					batchAllowed.setId(5);
					assertEquals(1L, dao.deleteAll(Arrays.asList(rejected, batchAllowed)));
					assertEquals(2, count(statement, table));
				} finally {
					statement.execute("drop table " + table);
				}
			} finally {
				context.destroy();
			}
		}
	}

	@Test
	void oracle11EntityPagingFiltersTenantBeforeRownum() throws Exception {
		try (DruidDataSource source = dataSource("oracle")) {
			SqlToyContext context = new SqlToyContext();
			context.setDialect("oracle11");
			context.setDefaultDataSource(source);
			context.setUnifyFieldsHandler(new IUnifyFieldsHandler() {
				@Override
				public String getUserTenantId() {
					return "T1";
				}
			});
			context.setSqlInterceptors(Arrays.asList(new TenantFilterInterceptor()));
			context.initialize();
			String table = "stx_page_" + Long.toHexString(System.nanoTime());
			try (Connection connection = source.getConnection(); Statement statement = connection.createStatement()) {
				statement.execute("create table " + table + "(id int primary key,parent_id int,tenant_id varchar(20))");
				try {
					statement.execute("insert into " + table + " values(1,null,'T2')");
					statement.execute("insert into " + table + " values(2,null,'T1')");
					statement.execute("insert into " + table + " values(3,null,'T2')");
					statement.execute("insert into " + table + " values(4,null,'T1')");
					context.getEntityMeta(TreeNode.class).setTableName(table);
					LightDao dao = new DefaultLightDaoImpl(context);
					for (int pageNo = 1; pageNo <= 2; pageNo++) {
						Page<TreeNode> page = dao.findPageEntity(new Page(1, pageNo), TreeNode.class,
								EntityQuery.create().select("id").where("id>0").orderBy("id"));
						assertEquals(2L, page.getRecordCount());
						assertEquals(Arrays.asList(pageNo * 2), page.getRows().stream().map(TreeNode::getId).collect(Collectors.toList()));
					}
				} finally {
					statement.execute("drop table " + table);
				}
			} finally {
				context.destroy();
			}
		}
	}

	private DruidDataSource dataSource(String database) throws Exception {
		Properties properties = RealDbProbeSupport.load(database);
		if (properties == null) {
			Path template = Paths.get("docker", "probe-properties", database + "-probe.properties");
			assumeTrue(Files.isRegularFile(template), database + " probe configuration absent");
			properties = new Properties();
			try (InputStream input = Files.newInputStream(template)) {
				properties.load(input);
			}
		}
		assumeTrue(RealDbProbeSupport.isReachable(properties.getProperty("url")), database + " probe unavailable");
		DruidDataSource source = new DruidDataSource();
		source.setUrl(properties.getProperty("url"));
		source.setUsername(properties.getProperty("username"));
		source.setPassword(properties.getProperty("password"));
		source.setMaxActive(3);
		source.setMaxWait(5000);
		return source;
	}

	private SqlToyContext context(DruidDataSource source) throws Exception {
		SqlToyContext context = new SqlToyContext();
		context.setDefaultDataSource(source);
		context.setUnifyFieldsHandler(new IUnifyFieldsHandler() {
			@Override
			public String getUserTenantId() {
				return "T1";
			}
		});
		context.setSqlInterceptors(Arrays.asList(new TenantFilterInterceptor()));
		context.initialize();
		return context;
	}

	private CompositeParent parent(int id, int regionId) {
		CompositeParent parent = new CompositeParent();
		parent.setId(id);
		parent.setRegionId(regionId);
		return parent;
	}

	private int count(Statement statement, String table) throws Exception {
		try (ResultSet result = statement.executeQuery("select count(*) from " + table)) {
			result.next();
			return result.getInt(1);
		}
	}

	@Data
	@Entity(tableName = "tenant_tree_node")
	@Tenant(field = "tenantId")
	public static class TreeNode implements Serializable {
		@Id(strategy = "assign")
		@Column(name = "id")
		private Integer id;
		@Column(name = "parent_id")
		private Integer parentId;
		@Column(name = "tenant_id")
		private String tenantId;
		@OneToMany(fields = { "id" }, mappedFields = { "parentId" }, delete = true)
		private List<TreeNode> children;
	}
}
