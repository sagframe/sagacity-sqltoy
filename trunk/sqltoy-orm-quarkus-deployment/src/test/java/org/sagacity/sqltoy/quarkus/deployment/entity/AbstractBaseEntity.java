package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;
import java.time.LocalDateTime;

import org.sagacity.sqltoy.config.annotation.Column;

/**
 * @project sagacity-sqltoy
 * @description 实体公共父类(不带 @Entity 的普通抽象类):验证实体的继承字段参与 CRUD 与反射登记
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public abstract class AbstractBaseEntity implements Serializable {

	private static final long serialVersionUID = 1L;

	@Column(name = "create_by", length = 255)
	private String createBy;

	@Column(name = "create_time")
	private LocalDateTime createTime;

	@Column(name = "update_by", length = 255)
	private String updateBy;

	@Column(name = "update_time")
	private LocalDateTime updateTime;

	public String getCreateBy() {
		return createBy;
	}

	public void setCreateBy(String createBy) {
		this.createBy = createBy;
	}

	public LocalDateTime getCreateTime() {
		return createTime;
	}

	public void setCreateTime(LocalDateTime createTime) {
		this.createTime = createTime;
	}

	public String getUpdateBy() {
		return updateBy;
	}

	public void setUpdateBy(String updateBy) {
		this.updateBy = updateBy;
	}

	public LocalDateTime getUpdateTime() {
		return updateTime;
	}

	public void setUpdateTime(LocalDateTime updateTime) {
		this.updateTime = updateTime;
	}
}
