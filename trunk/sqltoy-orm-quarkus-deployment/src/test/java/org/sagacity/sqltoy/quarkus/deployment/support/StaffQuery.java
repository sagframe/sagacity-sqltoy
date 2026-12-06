package org.sagacity.sqltoy.quarkus.deployment.support;

import java.io.Serializable;

/**
 * @project sagacity-sqltoy
 * @description 查询参数对象:lightDao.mongo()/elastic() 的 entity(...) 按参数名与属性名匹配提取条件值
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class StaffQuery implements Serializable {

	private static final long serialVersionUID = 1L;

	private String staffId;

	private String staffName;

	private Integer status;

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

	public Integer getAge() {
		return age;
	}

	public void setAge(Integer age) {
		this.age = age;
	}
}
