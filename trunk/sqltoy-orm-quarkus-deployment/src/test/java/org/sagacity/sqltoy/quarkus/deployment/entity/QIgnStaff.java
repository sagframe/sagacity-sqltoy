package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * @project sagacity-sqltoy
 * @description ignoreEntitySchema 特性验证实体:tableName 形如 "schema.table" 的隐含 schema,
 *              且 schema(sqltoy_q_ignx)在 H2 / PostgreSQL 测试库中都不存在——
 *              flag 关闭时 autoDDL 建表必然失败(core 仅告警不阻断启动)、运行期 CRUD 必然失败;
 *              flag 开启时解析期剥离前缀,建表与 CRUD 都落在连接默认 schema。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
@Entity(tableName = "sqltoy_q_ignx.sqltoy_q_ign_staff")
public class QIgnStaff implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id
	@Column(name = "staff_id", length = 255)
	private String staffId;

	@Column(name = "staff_name", length = 255)
	private String staffName;

	@Column(name = "status")
	private Integer status;

	public QIgnStaff() {
	}

	public QIgnStaff(String staffId, String staffName, Integer status) {
		this.staffId = staffId;
		this.staffName = staffName;
		this.status = status;
	}

	public String getStaffId() {
		return staffId;
	}

	public void setStaffId(String staffId) {
		this.staffId = staffId;
	}

	public String getStaffName() {
		return staffName;
	}

	public void setStaffName(String staffName) {
		this.staffName = staffName;
	}

	public Integer getStatus() {
		return status;
	}

	public void setStatus(Integer status) {
		this.status = status;
	}
}
