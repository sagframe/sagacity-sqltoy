package org.sagacity.sqltoy.quarkus.deployment.vo;

import java.io.Serializable;

/**
 * @project sagacity-sqltoy
 * @description MongoDB / Elasticsearch 文档查询返回的 VO(非实体):status 字段经缓存翻译填充
 *              statusName
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class StaffDocVO implements Serializable {

	private static final long serialVersionUID = 1L;

	private String staffId;

	private String staffName;

	private Integer status;

	private String statusName;

	private Integer age;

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

	public String getStatusName() {
		return statusName;
	}

	public void setStatusName(String statusName) {
		this.statusName = statusName;
	}

	public Integer getAge() {
		return age;
	}

	public void setAge(Integer age) {
		this.age = age;
	}
}
