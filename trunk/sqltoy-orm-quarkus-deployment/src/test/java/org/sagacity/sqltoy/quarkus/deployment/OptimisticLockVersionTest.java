package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.exception.DataAccessException;
import org.sagacity.sqltoy.quarkus.deployment.entity.VersionedInfo;

import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description 乐观锁(@DataVersion)端到端验证(H2 / -Prealdb PostgreSQL 双模式可跑):
 *              正常更新版本号 +1、过期版本冲突抛 DataAccessException 且行不被覆盖、版本号为 null 直接拒绝。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
@QuarkusTest
public class OptimisticLockVersionTest implements RealDbBackedTest {

	@Inject
	LightDao lightDao;

	@Test
	public void versionIncrementsOnUpdate() {
		lightDao.save(new VersionedInfo(77101L, "锁甲", 1L));
		try {
			VersionedInfo upd = new VersionedInfo(77101L, "锁甲改", 1L);
			assertEquals(1L, lightDao.update(upd));
			VersionedInfo loaded = lightDao.loadByIds(VersionedInfo.class, 77101L).get(0);
			assertEquals(Long.valueOf(2L), loaded.getVersion(), "更新成功版本号应 +1");
			assertEquals("锁甲改", loaded.getInfoName());
		} finally {
			lightDao.deleteByIds(VersionedInfo.class, 77101L);
		}
	}

	@Test
	public void staleVersionRejectedAndRowUntouched() {
		lightDao.save(new VersionedInfo(77102L, "锁乙", 1L));
		try {
			// 模拟并发事务:持正确版本 1 先行更新,版本推进到 2
			assertEquals(1L, lightDao.update(new VersionedInfo(77102L, "锁乙并发", 1L)));
			// 本事务仍持过期版本 1:拒绝且行保持并发事务结果
			DataAccessException ex = assertThrows(DataAccessException.class,
					() -> lightDao.update(new VersionedInfo(77102L, "锁乙过期", 1L)), "过期版本应被拒绝");
			assertTrue(ex.getMessage().contains("version"), "异常信息应指明版本冲突: " + ex.getMessage());
			VersionedInfo loaded = lightDao.loadByIds(VersionedInfo.class, 77102L).get(0);
			assertEquals(Long.valueOf(2L), loaded.getVersion(), "版本应保持并发事务推进后的 2");
			assertEquals("锁乙并发", loaded.getInfoName(), "过期更新不得覆盖行");
		} finally {
			lightDao.deleteByIds(VersionedInfo.class, 77102L);
		}
	}

	@Test
	public void nullVersionIsRejected() {
		lightDao.save(new VersionedInfo(77103L, "锁丙", 1L));
		try {
			VersionedInfo upd = new VersionedInfo(77103L, "锁丙改", null);
			assertThrows(IllegalArgumentException.class, () -> lightDao.update(upd), "版本号为 null 应直接拒绝");
		} finally {
			lightDao.deleteByIds(VersionedInfo.class, 77103L);
		}
	}
}
