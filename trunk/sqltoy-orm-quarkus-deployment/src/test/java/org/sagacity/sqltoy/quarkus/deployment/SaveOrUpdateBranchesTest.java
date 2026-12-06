package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfo;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description saveOrUpdate 双分支与 saveAll 正路径验证(H2 / -Prealdb PostgreSQL 双模式可跑):
 *              新行走 insert、存量行走 update,批量保存行数与落库内容一致。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
@QuarkusTest
public class SaveOrUpdateBranchesTest implements RealDbBackedTest {

	@Inject
	LightDao lightDao;

	@Test
	public void saveOrUpdateInsertBranchOnNewRow() {
		try {
			assertEquals(1L, lightDao.saveOrUpdate(new StaffInfo("SUO-1", "增量甲", 1)));
			StaffInfo loaded = lightDao.loadByIds(StaffInfo.class, "SUO-1").get(0);
			assertEquals("增量甲", loaded.getStaffName());
			assertEquals(Integer.valueOf(1), loaded.getStatus());
		} finally {
			lightDao.deleteByIds(StaffInfo.class, "SUO-1");
		}
	}

	@Test
	public void saveOrUpdateUpdateBranchOnExistingRow() {
		lightDao.save(new StaffInfo("SUO-2", "存量乙", 1));
		try {
			assertEquals(1L, lightDao.saveOrUpdate(new StaffInfo("SUO-2", "存量乙改", 2)));
			StaffInfo loaded = lightDao.loadByIds(StaffInfo.class, "SUO-2").get(0);
			assertEquals("存量乙改", loaded.getStaffName());
			assertEquals(Integer.valueOf(2), loaded.getStatus());
		} finally {
			lightDao.deleteByIds(StaffInfo.class, "SUO-2");
		}
	}

	@Test
	public void saveAllBatchPersistsAllRows() {
		try {
			assertEquals(3L, lightDao.saveAll(List.of(new StaffInfo("SUO-A", "批量A", 1),
					new StaffInfo("SUO-B", "批量B", 2), new StaffInfo("SUO-C", "批量C", 1))));
			Long cnt = lightDao.getValue("select count(1) from sqltoy_staff_info where staff_id like 'SUO-%'", null,
					Long.class);
			assertEquals(Long.valueOf(3), cnt, "批量保存应全部落库");
			assertEquals("批量B", lightDao.loadByIds(StaffInfo.class, "SUO-B").get(0).getStaffName());
		} finally {
			lightDao.deleteByIds(StaffInfo.class, "SUO-A", "SUO-B", "SUO-C");
		}
	}
}
