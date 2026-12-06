package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.annotation.SqlToyEntity;

/**
 * @project sagacity-sqltoy
 * @description 同时标注 @SqlToyEntity 与 @Entity 的实体(验证两条注解发现路径合并去重)
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Entity(tableName = "sqltoy_dept_info")
@SqlToyEntity
public class DeptInfo implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id
	@Column(name = "dept_id", length = 255)
	private String deptId;

	@Column(name = "dept_name", length = 255)
	private String deptName;

	public DeptInfo() {
	}

	public DeptInfo(String deptId, String deptName) {
		this.deptId = deptId;
		this.deptName = deptName;
	}

	public String getDeptId() {
		return deptId;
	}

	public void setDeptId(String deptId) {
		this.deptId = deptId;
	}

	public String getDeptName() {
		return deptName;
	}

	public void setDeptName(String deptName) {
		this.deptName = deptName;
	}
}
