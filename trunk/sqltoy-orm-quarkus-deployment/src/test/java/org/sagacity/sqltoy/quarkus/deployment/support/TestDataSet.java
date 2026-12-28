package org.sagacity.sqltoy.quarkus.deployment.support;

import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.DictDetail;

/**
 * @project sagacity-sqltoy
 * @description 集成测试共用数据:缓存翻译的数据字典。翻译缓存在首次使用时整体加载,多个测试类会用到
 *              quarkus_find_by_name(带 &lt;translate&gt;),故凡是执行该 sql
 *              的测试都先确保字典已就位(幂等)
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public final class TestDataSet {

	public static final String CACHE_STATUS = "dictKeyNameCache";

	private TestDataSet() {
	}

	/**
	 * 写入 STATUS 字典(1=在职、2=离职),已存在则不重复写
	 */
	public static void seedStatusDict(LightDao lightDao) {
		Long exists = lightDao.getValue("select count(1) from sqltoy_dict_detail where dict_type = 'STATUS'", null,
				Long.class);
		if (exists != null && exists > 0) {
			return;
		}
		lightDao.save(new DictDetail("STATUS", "1", "在职", 1));
		lightDao.save(new DictDetail("STATUS", "2", "离职", 2));
	}
}
