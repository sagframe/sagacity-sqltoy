package org.sagacity.sqltoy.quarkus.deployment.entity;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;

/**
 * @project sagacity-sqltoy
 * @description 主键定义在父类上的实体:自身只声明普通字段
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Entity(tableName = "sqltoy_child_pk")
public class ChildPkEntity extends AbstractPkEntity {

	private static final long serialVersionUID = 1L;

	@Column(name = "name", length = 255)
	private String name;

	public ChildPkEntity() {
	}

	public ChildPkEntity(String name) {
		this.name = name;
	}

	public String getName() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
	}
}
