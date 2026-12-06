package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * @project sagacity-sqltoy
 * @description 员工扩展信息(StaffInfo 的 @OneToOne 级联目标实体)
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Entity(tableName = "sqltoy_staff_detail")
public class StaffInfoDetail implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id
	@Column(name = "staff_id", length = 255)
	private String staffId;

	@Column(name = "email", length = 255)
	private String email;

	@Column(name = "address", length = 255)
	private String address;

	public StaffInfoDetail() {
	}

	public StaffInfoDetail(String staffId, String email, String address) {
		this.staffId = staffId;
		this.email = email;
		this.address = address;
	}

	public String getStaffId() {
		return staffId;
	}

	public void setStaffId(String staffId) {
		this.staffId = staffId;
	}

	public String getEmail() {
		return email;
	}

	public void setEmail(String email) {
		this.email = email;
	}

	public String getAddress() {
		return address;
	}

	public void setAddress(String address) {
		this.address = address;
	}
}
