package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.PgJsonInfo;
import org.sagacity.sqltoy.quarkus.deployment.entity.PgSeqInfo;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description PostgreSQL 专项验证(仅 mvn test -Prealdb 下执行,容器由
 *              docker/docker-compose.yml 提供): jsonb 列的 autoDDL
 *              类型/写入/路径取值/条件查询/更新回读、sequence 主键策略生成并回写、 批量保存与 saveOrUpdate 的
 *              insert/update 分支、updateSaveFetch 回读数据库当前行, 以及镜像带 pgvector /
 *              postgis 时扩展类型(vector / geometry)在 Quarkus 类加载下的取值。 这些路径依赖真实
 *              PostgreSQL 方言,H2 下无法等价验证。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
public class PostgresDialectTest implements RealDbBackedTest {

	@BeforeAll
	public static void assumeRealPostgres() {
		Assumptions.assumeTrue("postgresql".equalsIgnoreCase(System.getProperty("sqltoy.test.db")),
				"PostgreSQL 专项用例仅在 mvn test -Prealdb 下执行");
	}

	@Inject
	LightDao lightDao;

	@Inject
	DataSource dataSource;

	/**
	 * DDL 走原生 JDBC:不经 sqltoy 的 sql 解析/校验
	 */
	private void ddl(String sql) {
		try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
			st.execute(sql);
		} catch (SQLException e) {
			throw new IllegalStateException("ddl failed: " + sql, e);
		}
	}

	private boolean extensionAvailable(String name) {
		Map<String, Object> params = new HashMap<>();
		params.put("name", name);
		Long count = lightDao.getValue("select count(1) from pg_available_extensions where name = :name", params,
				Long.class);
		return count != null && count > 0;
	}

	@Test
	public void jsonbColumnIsCreatedAsJsonbAndRoundTrips() {
		// autoDDL 建出的列类型确实是 jsonb(而非 text)
		assertEquals("jsonb", lightDao.getValue(
				"select data_type from information_schema.columns where table_name = 'sqltoy_pg_json' and column_name = 'payload'",
				null, String.class));
		lightDao.save(new PgJsonInfo("PGJ-1", "jsonb测试", "{\"k\":\"v1\",\"n\":42}"));
		try {
			// jsonb 路径取值:证明按 jsonb 存储而非字符串
			assertEquals("v1", lightDao.getValue("select payload->>'k' from sqltoy_pg_json where id = 'PGJ-1'", null,
					String.class));
			assertEquals(42, lightDao
					.getValue("select (payload->>'n')::int from sqltoy_pg_json where id = 'PGJ-1'", null, Integer.class)
					.intValue());
			// 实体回读(jsonb 经驱动 PGobject 转字符串)
			PgJsonInfo loaded = lightDao.loadByIds(PgJsonInfo.class, "PGJ-1").get(0);
			assertTrue(loaded.getPayload().contains("v1"), "回读的 jsonb: " + loaded.getPayload());
			// 更新 jsonb 列
			loaded.setPayload("{\"k\":\"v2\",\"n\":7}");
			assertEquals(1L, lightDao.update(loaded));
			assertEquals("v2", lightDao.getValue("select payload->>'k' from sqltoy_pg_json where id = 'PGJ-1'", null,
					String.class));
		} finally {
			lightDao.deleteByIds(PgJsonInfo.class, "PGJ-1");
		}
	}

	@Test
	public void jsonbPathCanBeUsedAsQueryCondition() {
		lightDao.save(new PgJsonInfo("PGJ-A", "甲", "{\"k\":\"alpha\"}"));
		lightDao.save(new PgJsonInfo("PGJ-B", "乙", "{\"k\":\"beta\"}"));
		try {
			Map<String, Object> params = new HashMap<>();
			params.put("k", "beta");
			List<String> ids = lightDao.find("select id from sqltoy_pg_json where payload->>'k' = :k order by id",
					params, String.class);
			assertEquals(List.of("PGJ-B"), ids);
		} finally {
			lightDao.deleteByIds(PgJsonInfo.class, "PGJ-A", "PGJ-B");
		}
	}

	@Test
	public void sequencePrimaryKeyIsGeneratedAndWrittenBack() {
		ddl("create sequence if not exists " + PgSeqInfo.SEQUENCE + " start with 100 increment by 1");
		PgSeqInfo first = new PgSeqInfo(null, "序列主键甲");
		lightDao.save(first);
		assertNotNull(first.getId(), "sequence 策略应回写主键");
		assertTrue(first.getId() >= 100, "主键应取自序列: " + first.getId());
		PgSeqInfo second = new PgSeqInfo(null, "序列主键乙");
		lightDao.save(second);
		assertEquals(first.getId() + 1, second.getId().longValue(), "序列应连续递增");
		// 回读确认落库
		assertEquals("序列主键乙", lightDao.loadByIds(PgSeqInfo.class, second.getId()).get(0).getName());
		lightDao.deleteByIds(PgSeqInfo.class, first.getId(), second.getId());
	}

	@Test
	public void batchSaveAndSaveOrUpdateBranches() {
		List<PgJsonInfo> batch = new ArrayList<>();
		batch.add(new PgJsonInfo("PGB-1", "批量1", "{\"k\":\"b1\"}"));
		batch.add(new PgJsonInfo("PGB-2", "批量2", "{\"k\":\"b2\"}"));
		batch.add(new PgJsonInfo("PGB-3", "批量3", "{\"k\":\"b3\"}"));
		try {
			assertEquals(3L, lightDao.saveAll(batch));
			// 存量:saveOrUpdate 走 update 分支
			PgJsonInfo exist = new PgJsonInfo("PGB-1", "批量1改", "{\"k\":\"b1x\"}");
			assertEquals(1L, lightDao.saveOrUpdate(exist));
			assertEquals("批量1改", lightDao.loadByIds(PgJsonInfo.class, "PGB-1").get(0).getName());
			assertEquals("b1x", lightDao.getValue("select payload->>'k' from sqltoy_pg_json where id = 'PGB-1'", null,
					String.class));
			// 新增:saveOrUpdate 走 insert 分支
			assertEquals(1L, lightDao.saveOrUpdate(new PgJsonInfo("PGB-4", "批量4", "{\"k\":\"b4\"}")));
			assertEquals(4,
					lightDao.getValue("select count(1) from sqltoy_pg_json where id like 'PGB-%'", null, Long.class)
							.intValue());
			// 重复主键的批量忽略插入不报错(PG on conflict do nothing)
			lightDao.saveAllIgnoreExist(List.of(new PgJsonInfo("PGB-1", "重复", "{\"k\":\"dup\"}")));
			assertEquals("批量1改", lightDao.loadByIds(PgJsonInfo.class, "PGB-1").get(0).getName());
		} finally {
			lightDao.deleteByIds(PgJsonInfo.class, "PGB-1", "PGB-2", "PGB-3", "PGB-4");
		}
	}

	@Test
	public void updateSaveFetchReadsBackDatabaseRow() {
		lightDao.save(new PgJsonInfo("PGF-1", "回读", "{\"k\":\"before\",\"n\":1}"));
		try {
			PgJsonInfo query = new PgJsonInfo();
			query.setId("PGF-1");
			PgJsonInfo result = lightDao.updateSaveFetch(query, (entity, rowIndex) -> {
				// 回调拿到的是数据库当前行
				assertTrue(entity.getPayload().contains("before"), "回调应读到库中当前值: " + entity.getPayload());
				entity.setPayload("{\"k\":\"after\",\"n\":2}");
			});
			assertNotNull(result);
			assertTrue(result.getPayload().contains("after"), "返回实体应为更新后的行: " + result.getPayload());
			assertEquals("after", lightDao.getValue("select payload->>'k' from sqltoy_pg_json where id = 'PGF-1'", null,
					String.class));
		} finally {
			lightDao.deleteByIds(PgJsonInfo.class, "PGF-1");
		}
	}

	@Test
	public void vectorTypeRoundTripsWhenPgvectorAvailable() {
		Assumptions.assumeTrue(extensionAvailable("vector"), "镜像未提供 pgvector,跳过");
		ddl("create extension if not exists vector");
		ddl("create table if not exists sqltoy_pg_vec (id varchar(20) primary key, v vector(3))");
		try {
			ddl("insert into sqltoy_pg_vec(id, v) values ('V-1', '[1,2,3]')");
			// 经 sqltoy 取值:驱动专属类型(org.postgresql.util.PGobject)在 Quarkus 类加载下可正常处理
			String vector = lightDao.getValue("select v from sqltoy_pg_vec where id = 'V-1'", null, String.class);
			assertNotNull(vector);
			assertTrue(vector.contains("[1,2,3]"), "vector 取值: " + vector);
		} finally {
			ddl("drop table if exists sqltoy_pg_vec");
		}
	}

	@Test
	public void geometryTypeRoundTripsWhenPostgisAvailable() {
		Assumptions.assumeTrue(extensionAvailable("postgis"), "镜像未提供 postgis,跳过");
		ddl("create extension if not exists postgis");
		ddl("create table if not exists sqltoy_pg_geo (id varchar(20) primary key, g geometry(Point, 4326))");
		try {
			ddl("insert into sqltoy_pg_geo(id, g) values ('G-1', ST_GeomFromText('POINT(1 2)', 4326))");
			String geometry = lightDao.getValue("select g from sqltoy_pg_geo where id = 'G-1'", null, String.class);
			assertNotNull(geometry);
			// 驱动返回 WKB 十六进制或文本,经 st_astext 复核几何内容
			assertEquals("POINT(1 2)",
					lightDao.getValue("select st_astext(g) from sqltoy_pg_geo where id = 'G-1'", null, String.class));
		} finally {
			ddl("drop table if exists sqltoy_pg_geo");
		}
	}
}
