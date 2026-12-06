package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * @project sagacity-sqltoy
 * @description 主键生成器以 @bean(beanName) 形式引用容器 bean 的实体
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Entity(tableName = "sqltoy_bean_pk")
public class BeanPkEntity implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id(generator = "@bean(namedIdGenerator)")
	@Column(name = "id")
	private Long id;

	@Column(name = "name", length = 255)
	private String name;

	public BeanPkEntity() {
	}

	public BeanPkEntity(String name) {
		this.name = name;
	}

	public Long getId() {
		return id;
	}

	public void setId(Long id) {
		this.id = id;
	}

	public String getName() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
	}
}
