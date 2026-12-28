package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Map;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.QuarkusDataSourceResolver;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfo;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description 全局开关型配置的覆盖验证:
 *              <li>ignore-entity-schema=true → 写入 SqlToyContext,实体 CRUD
 *              按裸表名执行</li>
 *              <li>default-data-source=second → 默认数据源被指名数据源替换,无路由标注的读写落在 second
 *              上</li>
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(GlobalFlagsOverrideTest.FlagsProfile.class)
public class GlobalFlagsOverrideTest implements RealDbBackedTest {

	public static class FlagsProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("quarkus.sqltoy.ignore-entity-schema", "true", "quarkus.sqltoy.default-data-source",
					"second");
		}
	}

	@Inject
	SqlToyContext sqlToyContext;

	@Inject
	LightDao lightDao;

	@Inject
	QuarkusDataSourceResolver dataSourceResolver;

	@Test
	public void ignoreEntitySchemaFlagIsAppliedAndCrudWorks() {
		assertEquals(Boolean.TRUE, sqlToyContext.getIgnoreEntitySchema(), "ignore-entity-schema 应生效");
		StaffInfo staff = new StaffInfo("FLAG-1", "开关校验", 1);
		lightDao.save(staff);
		assertEquals("开关校验", lightDao.loadByIds(StaffInfo.class, "FLAG-1").get(0).getStaffName());
		lightDao.deleteByIds(StaffInfo.class, "FLAG-1");
	}

	@Test
	public void defaultDataSourceIsReplacedByNamedSecond() throws Exception {
		DataSource main = dataSourceResolver.getDefault();
		DataSource second = dataSourceResolver.getByName("second");
		assertNotNull(main);
		assertNotNull(second);
		assertNotEquals(main, second);
		// 无路由标注的读写经默认数据源(已被指名替换为 second)
		lightDao.save(new StaffInfo("DDS-1", "默认源校验", 1));
		try {
			assertEquals(1, countRows(second, "DDS-1"), "写入应落在 second 数据源");
			// main 上"表不存在"或"0 行"均证明记录未泄漏到 main(该 boot 的 autoDDL 只作用于默认数据源 second)
			int mainCount = countRows(main, "DDS-1");
			assertTrue(mainCount <= 0, "main 数据源不应有该记录, 实际行数: " + mainCount);
		} finally {
			lightDao.deleteByIds(StaffInfo.class, "DDS-1");
		}
	}

	/**
	 * @return 行数;表在该数据源上不存在返回 -1(该数据源未获得任何写入的最强证明)
	 */
	private static int countRows(DataSource dataSource, String staffId) throws Exception {
		try (Connection conn = dataSource.getConnection();
				Statement st = conn.createStatement();
				ResultSet rs = st
						.executeQuery("select count(1) from sqltoy_staff_info where staff_id = '" + staffId + "'")) {
			rs.next();
			return rs.getInt(1);
		} catch (java.sql.SQLException e) {
			// 表不存在按方言识别:pg 42P01 / H2 42S02 / oracle ORA-00942(errorCode 942) / mssql
			// 208(Invalid object name);
			// 消息文本因 locale 而异(oracle 中文"不存在"),故以 SQLState/errorCode 为主、消息为辅
			String state = e.getSQLState();
			int code = e.getErrorCode();
			String msg = e.getMessage() == null ? "" : e.getMessage();
			if ("42P01".equals(state) || "42S02".equals(state) || code == 942 || code == 208
					|| msg.contains("not found") || msg.contains("does not exist") || msg.contains("不存在")
					|| msg.contains("Invalid object name")) {
				return -1;
			}
			throw e;
		}
	}
}
