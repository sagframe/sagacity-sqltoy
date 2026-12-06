package org.sagacity.sqltoy.quarkus.deployment.entity;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.annotation.OneToOne;

/**
 * @project sagacity-sqltoy
 * @description 集成测试主实体:主键、普通字段、@OneToOne 级联(验证级联属性类型在构建期被收集)、
 *              继承自 AbstractBaseEntity 的公共字段
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Entity(tableName = "sqltoy_staff_info")
public class StaffInfo extends AbstractBaseEntity {

	private static final long serialVersionUID = 1L;

	@Id
	@Column(name = "staff_id", length = 255)
	private String staffId;

	@Column(name = "staff_name", length = 255)
	private String staffName;

	@Column(name = "status")
	private Integer status;

	@OneToOne(fields = { "staffId" }, mappedFields = { "staffId" })
	private StaffInfoDetail detail;

	public StaffInfo() {
	}

	public StaffInfo(String staffId, String staffName, Integer status) {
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

	public StaffInfoDetail getDetail() {
		return detail;
	}

	public void setDetail(StaffInfoDetail detail) {
		this.detail = detail;
	}
}
