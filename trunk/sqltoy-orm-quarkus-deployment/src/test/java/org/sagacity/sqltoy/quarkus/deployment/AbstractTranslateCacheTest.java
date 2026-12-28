package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfo;
import org.sagacity.sqltoy.quarkus.deployment.support.TestDataSet;
import org.sagacity.sqltoy.quarkus.deployment.vo.StaffInfoVO;
import org.sagacity.sqltoy.translate.TranslateHandler;
import org.sagacity.sqltoy.translate.cache.TranslateCacheManager;

import jakarta.inject.Inject;

/**
 * @project sagacity-sqltoy
 * @description 缓存翻译验证(基类):sql.xml 中的 &lt;translate&gt; 经 translate
 *              配置(sqltoy-translate.xml)加载字典 到翻译缓存并完成列翻译;缓存实现由
 *              quarkus.sqltoy.cache-type 决定(默认 ehcache,可选 caffeine), 分别由
 *              {@link EhcacheTranslateCacheTest} 与
 *              {@link CaffeineTranslateCacheTest} 以不同 profile 启动验证。
 */
public abstract class AbstractTranslateCacheTest implements RealDbBackedTest {

	@Inject
	LightDao lightDao;

	@Inject
	SqlToyContext sqlToyContext;

	/**
	 * @return 当前 profile 下期望生效的翻译缓存管理器实现
	 */
	protected abstract Class<? extends TranslateCacheManager> expectedCacheManager();

	@Test
	public void translateCacheManagerIsTheConfiguredImplementation() {
		TranslateCacheManager manager = sqlToyContext.getTranslateManager().getTranslateCacheManager();
		assertNotNull(manager, "存在 translate 配置时缓存管理器应完成初始化");
		assertTrue(expectedCacheManager().isInstance(manager),
				"期望缓存管理器为 " + expectedCacheManager().getName() + ",实际为 " + manager.getClass().getName());
	}

	@Test
	public void sqlXmlQueryTranslatesStatusThroughCache() {
		TestDataSet.seedStatusDict(lightDao);
		// 故意倒序插入:结果顺序由 sql 中的 order by staff_id 保证,而非物理插入顺序
		lightDao.save(new StaffInfo("TRANS-2", "翻译乙", 2));
		lightDao.save(new StaffInfo("TRANS-1", "翻译甲", 1));
		// 名称不匹配过滤条件的记录,用于证明 #[and staff_name like :staffName] 真实生效
		lightDao.save(new StaffInfo("OTHER-9", "其他人员", 1));
		try {
			Map<String, Object> params = new HashMap<>();
			params.put("staffName", "翻译%");
			List<StaffInfoVO> rows = lightDao.find("quarkus_find_by_name", params, StaffInfoVO.class);
			// 仅命中名称匹配的 2 条(OTHER-9 被过滤),且按 staff_id 排序
			assertEquals(2, rows.size());
			assertEquals("TRANS-1", rows.get(0).getStaffId());
			assertEquals("TRANS-2", rows.get(1).getStaffId());
			// status 列值(字典 key)被翻译为字典名称填充到 statusName
			assertEquals(1, rows.get(0).getStatus());
			assertEquals("在职", rows.get(0).getStatusName());
			assertEquals("离职", rows.get(1).getStatusName());

			// 多条件叠加:名称 + 状态等值过滤
			params.put("status", 2);
			List<StaffInfoVO> onlyResigned = lightDao.find("quarkus_find_by_name", params, StaffInfoVO.class);
			assertEquals(1, onlyResigned.size());
			assertEquals("TRANS-2", onlyResigned.get(0).getStaffId());

			// 参数全部为空时 #[...] 片段整体剔除,不做过滤
			Map<String, Object> noFilter = new HashMap<>();
			List<StaffInfoVO> all = lightDao.find("quarkus_find_by_name", noFilter, StaffInfoVO.class);
			assertTrue(all.stream().anyMatch(row -> "OTHER-9".equals(row.getStaffId())), "无条件查询应能查到 OTHER-9");
		} finally {
			lightDao.deleteByIds(StaffInfo.class, "TRANS-1", "TRANS-2", "OTHER-9");
		}
	}

	@Test
	public void translateConfigIsParsedIntoNamedCaches() {
		TestDataSet.seedStatusDict(lightDao);
		// sqltoy-translate.xml 位于 core 默认位置 classpath:sqltoy-translate.xml(未显式配置
		// translate-config)
		assertTrue(sqlToyContext.getTranslateManager().existCache(TestDataSet.CACHE_STATUS), "默认位置的翻译配置应被加载");
		assertNotNull(sqlToyContext.getTranslateManager().getCacheConfig(TestDataSet.CACHE_STATUS));
		// 首次使用后缓存数据来自字典表 sql(数组含 key 本身,index 1 为名称)
		Map<String, Object[]> cacheData = sqlToyContext.getTranslateManager().getCacheData(TestDataSet.CACHE_STATUS,
				"STATUS");
		assertNotNull(cacheData, "缓存数据应已加载");
		assertEquals("在职", cacheData.get("1")[1]);
		assertEquals("离职", cacheData.get("2")[1]);
	}

	@Test
	public void programmaticTranslateUsesTheSameCache() {
		TestDataSet.seedStatusDict(lightDao);
		// 单行源用 count 子查询(恒返 1 行)而非 (values ...) 表值构造器:oracle 不支持 values 构造器(ORA-63814),
		// count 子查询带别名在 oracle/pg/H2/mssql 均可
		List<StaffInfoVO> rows = lightDao.find(
				"select 2 as status from (select count(1) as c from sqltoy_dict_detail) t", (Map<String, Object>) null,
				StaffInfoVO.class);
		assertEquals(1, rows.size());
		// lightDao.translate(dataSet, cacheName, cacheType, cacheNameIndex, handler)
		// 直接走翻译缓存
		lightDao.translate(rows, TestDataSet.CACHE_STATUS, "STATUS", 1, new TranslateHandler() {
			@Override
			public Object getKey(Object row) {
				return ((StaffInfoVO) row).getStatus();
			}

			@Override
			public void setName(Object row, String name) {
				((StaffInfoVO) row).setStatusName(name);
			}
		});
		assertEquals("离职", rows.get(0).getStatusName());
	}
}
