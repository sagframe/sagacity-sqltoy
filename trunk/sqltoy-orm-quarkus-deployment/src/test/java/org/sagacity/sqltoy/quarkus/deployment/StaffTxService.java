package org.sagacity.sqltoy.quarkus.deployment;

import java.util.HashMap;
import java.util.Map;

import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.quarkus.deployment.entity.StaffInfo;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

/**
 * @project sagacity-sqltoy
 * @description 事务链路验证服务:同一事务内连续多次 sqltoy 操作,若 QuarkusConnectionFactory 未在事务内复用
 *              同一连接,回滚用例将无法回滚已提交的语句
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@ApplicationScoped
public class StaffTxService {

	@Inject
	LightDao lightDao;

	@Transactional
	public void saveInTx(String staffId) {
		lightDao.save(staff(staffId));
	}

	/**
	 * 同一事务内保存两条记录后抛出异常,验证整体回滚
	 */
	@Transactional
	public void saveTwoThenRollback(String firstId, String secondId) {
		lightDao.save(staff(firstId));
		lightDao.save(staff(secondId));
		throw new IllegalStateException("rollback on purpose");
	}

	/**
	 * 同一事务内先保存实体、再执行 sql.xml 变更语句后抛出异常,验证对象操作与 xml sql 走同一事务连接
	 */
	@Transactional
	public void saveAndUpdateSqlThenRollback(String staffId) {
		lightDao.save(staff(staffId));
		Map<String, Object> params = new HashMap<>();
		params.put("staffId", staffId);
		params.put("status", 9);
		lightDao.executeSql("quarkus_update_status", params);
		throw new IllegalStateException("rollback on purpose");
	}

	private static StaffInfo staff(String staffId) {
		return new StaffInfo(staffId, "tx-" + staffId, 1);
	}
}
