package org.sagacity.sqltoy.quarkus.deployment;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

import org.sagacity.sqltoy.quarkus.deployment.support.RealServiceProbe;

import io.quarkus.test.common.QuarkusTestResourceLifecycleManager;

/**
 * @project sagacity-sqltoy
 * @description 真库模式测试资源(mvn test -Prealdb / -Prealdb-oracle / -Prealdb-mssql 传入
 *              sqltoy.test.db):
 *              <li>连接信息取
 *              target/&lt;probe&gt;-probe.properties(docker/probe-properties
 *              模板复制而来);显式要求真库, 故服务不可达直接失败,不静默回退到 H2</li>
 *              <li>每次应用启动前清理默认库与命名库(second)当前 schema 下的表与序列,autoDDL 随后在启动期重建,
 *              使各 profile 启动都拿到干净库(与 H2 内存库随连接关闭而销毁的语义等价)。oracle/mssql 复用
 *              orm-core 容器但走专用用户/专用库,清库只动自己的对象,不影响 orm-core 栈</li>
 *              <li>以配置覆盖方式切换默认数据源与命名数据源 second(优先级高于
 *              application.properties)</li> 默认模式(未指定 sqltoy.test.db)下不做任何事情。经
 *              {@link RealDbBackedTest} 挂载。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class RealDbTestResource implements QuarkusTestResourceLifecycleManager {

	/**
	 * 真库模式开关(系统属性):postgresql / oracle / sqlserver 时启用对应真库
	 */
	static final String MODE_PROPERTY = "sqltoy.test.db";

	static final String POSTGRESQL = "postgresql";
	static final String ORACLE = "oracle";
	static final String SQLSERVER = "sqlserver";

	@Override
	public Map<String, String> start() {
		String mode = System.getProperty(MODE_PROPERTY);
		if (mode == null) {
			return Collections.emptyMap();
		}
		mode = mode.trim().toLowerCase(Locale.ROOT);
		String probePrefix;
		switch (mode) {
		case POSTGRESQL:
			probePrefix = "pg";
			break;
		case ORACLE:
			probePrefix = "oracle";
			break;
		case SQLSERVER:
			probePrefix = "mssql";
			break;
		default:
			return Collections.emptyMap();
		}
		Properties probe = RealServiceProbe.load(probePrefix);
		String url = (probe == null) ? null : probe.getProperty("url");
		if (url == null || url.isBlank()) {
			throw new IllegalStateException("realdb mode requires " + RealServiceProbe.PROBE_DIR + "/" + probePrefix
					+ "-probe.properties with a jdbc url (template: docker/probe-properties)");
		}
		url = url.trim();
		if (!RealServiceProbe.isReachable(url)) {
			throw new IllegalStateException("realdb mode: " + mode + " is not reachable at " + url
					+ ", start it via docker/docker-compose.yml or run tests without -Prealdb*");
		}
		String username = probe.getProperty("username", "postgres").trim();
		String password = probe.getProperty("password", "").trim();
		String secondUrl = probe.getProperty("secondUrl", url).trim();
		String secondUsername = probe.getProperty("secondUsername", username).trim();
		String secondPassword = probe.getProperty("secondPassword", password).trim();
		resetSchema(url, username, password, mode);
		// second 与默认不同库或不同用户(oracle 独立 schema)时同样清库
		if (!secondUrl.equals(url) || !secondUsername.equals(username)) {
			resetSchema(secondUrl, secondUsername, secondPassword, mode);
		}
		Map<String, String> config = new HashMap<>();
		// db-kind 是构建期属性,不能经测试资源(运行期)覆盖:由 -Prealdb* 的 surefire 系统属性在增强期设定
		config.put("quarkus.datasource.jdbc.url", url);
		config.put("quarkus.datasource.username", username);
		config.put("quarkus.datasource.password", password);
		config.put("quarkus.datasource.second.jdbc.url", secondUrl);
		config.put("quarkus.datasource.second.username", secondUsername);
		config.put("quarkus.datasource.second.password", secondPassword);
		return config;
	}

	@Override
	public void stop() {
	}

	/**
	 * 清理当前 schema/库下的全部表与序列(不动 schema/库本身)。按方言生成 drop 语句: postgresql
	 * 排除扩展所属对象(postgis spatial_ref_sys 等);oracle 走
	 * user_tables/user_sequences(专用用户); sqlserver
	 * 先删外键约束再删表/序列(专用库)。逐条执行容忍单条失败(对象可能已不存在),保证清理收敛。
	 */
	private static void resetSchema(String url, String username, String password, String dialect) {
		// Quarkus 测试资源的类加载器与驱动自动注册(ServiceLoader)所在加载器可能不一致,
		// 显式加载驱动类确保 DriverManager 能识别 url(pg 为基础依赖通常已注册,oracle/mssql 为 profile 依赖须显式加载)
		loadDriver(dialect);
		try (Connection conn = DriverManager.getConnection(url, username, password);
				Statement st = conn.createStatement()) {
			List<String> drops = new ArrayList<>();
			switch (dialect) {
			case POSTGRESQL:
				queryDrops(st, "select 'drop table if exists ' || quote_ident(t.tablename) || ' cascade'"
						+ " from pg_tables t where t.schemaname = current_schema()"
						+ " and not exists (select 1 from pg_depend d join pg_class c on c.oid = d.objid"
						+ " where d.deptype = 'e' and c.relname = t.tablename)"
						+ " union all select 'drop sequence if exists ' || quote_ident(sequencename) || ' cascade'"
						+ " from pg_sequences where schemaname = current_schema()", drops);
				break;
			case ORACLE:
				queryDrops(st, "select 'drop table \"' || table_name || '\" cascade constraints' from user_tables",
						drops);
				queryDrops(st, "select 'drop sequence \"' || sequence_name || '\"' from user_sequences", drops);
				break;
			case SQLSERVER:
				queryDrops(st, "select 'alter table [' + object_schema_name(parent_object_id) + '].['"
						+ " + object_name(parent_object_id) + '] drop constraint [' + name + ']' from sys.foreign_keys",
						drops);
				queryDrops(st,
						"select 'drop table if exists [' + schema_name(schema_id) + '].[' + name + ']' from sys.tables",
						drops);
				queryDrops(st,
						"select 'drop sequence if exists [' + schema_name(schema_id) + '].[' + name + ']' from sys.sequences",
						drops);
				break;
			default:
				return;
			}
			for (String drop : drops) {
				try {
					st.execute(drop);
				} catch (SQLException e) {
					// 单条对象可能已被级联删除或不存在,容忍以保证整体清理收敛
				}
			}
		} catch (SQLException e) {
			throw new IllegalStateException("realdb mode: failed to reset schema at " + url, e);
		}
	}

	private static void queryDrops(Statement st, String sql, List<String> drops) throws SQLException {
		try (ResultSet rs = st.executeQuery(sql)) {
			while (rs.next()) {
				String drop = rs.getString(1);
				// 拼接含 NULL 时整串为 NULL(如 schema 解析失败),跳过避免 execute(null) 触发驱动 NPE
				if (drop != null && !drop.isBlank()) {
					drops.add(drop);
				}
			}
		}
	}

	private static void loadDriver(String dialect) {
		String driverClass;
		switch (dialect) {
		case ORACLE:
			driverClass = "oracle.jdbc.OracleDriver";
			break;
		case SQLSERVER:
			driverClass = "com.microsoft.sqlserver.jdbc.SQLServerDriver";
			break;
		case POSTGRESQL:
			driverClass = "org.postgresql.Driver";
			break;
		default:
			return;
		}
		try {
			Class.forName(driverClass);
		} catch (ClassNotFoundException e) {
			throw new IllegalStateException("realdb mode: jdbc driver not on classpath: " + driverClass, e);
		}
	}
}