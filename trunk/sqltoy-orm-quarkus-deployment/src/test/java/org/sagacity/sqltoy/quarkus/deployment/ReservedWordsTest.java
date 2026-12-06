package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.ReservedWordInfo;
import org.sagacity.sqltoy.quarkus.deployment.extension.AuditInterceptor;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description reserved-words 配置验证:remark 列声明为保留字后,CRUD 生成 SQL 应对其加引号引用并正常读写
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@QuarkusTest
@TestProfile(ReservedWordsTest.ReservedWordsProfile.class)
public class ReservedWordsTest implements RealDbBackedTest {

	public static class ReservedWordsProfile implements QuarkusTestProfile {
		@Override
		public Map<String, String> getConfigOverrides() {
			return Map.of("quarkus.sqltoy.reserved-words", "remark");
		}
	}

	@Inject
	LightDao lightDao;

	@Inject
	AuditInterceptor auditInterceptor;

	@Test
	public void reservedColumnIsQuotedAndRoundTrips() {
		lightDao.save(new ReservedWordInfo("RW-1", "保留字备注"));
		// 生成的 CRUD SQL 应对保留字列加引号引用,引号形态按方言(与 DML/DDL 同口径):
		// mssql/sqlite 用 [],mysql 系用 ``,oracle/pg/H2 等用双引号
		String dbKind = System.getProperty("quarkus.datasource.db-kind", "h2").toLowerCase(java.util.Locale.ROOT);
		String quotedRemark;
		if ("mssql".equals(dbKind) || "sqlite".equals(dbKind)) {
			quotedRemark = "[remark]";
		} else if (dbKind.startsWith("mysql") || "mariadb".equals(dbKind) || "tidb".equals(dbKind)) {
			quotedRemark = "`remark`";
		} else {
			quotedRemark = "\"remark\"";
		}
		assertTrue(auditInterceptor.hasExecuted(quotedRemark), "生成的 SQL 应对保留字列加引号引用: " + quotedRemark);
		assertEquals("保留字备注", lightDao.loadByIds(ReservedWordInfo.class, "RW-1").get(0).getRemark());
		lightDao.deleteByIds(ReservedWordInfo.class, "RW-1");
	}
}
