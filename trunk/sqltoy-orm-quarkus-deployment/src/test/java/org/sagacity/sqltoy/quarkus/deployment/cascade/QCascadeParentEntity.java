package org.sagacity.sqltoy.quarkus.deployment.cascade;

import java.io.Serializable;
import java.util.List;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.annotation.OneToMany;

/**
 * AOT 测试夹具:被 Jandex 索引发现的父实体,经 @OneToMany 指向级联子表实体,
 * 用于验证 collectEntities 沿级联收集子表类型及其自定义主键生成器
 */
@Entity(tableName = "sqltoy_q_cascade_parent")
public class QCascadeParentEntity implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id
	@Column(name = "ID", length = 255)
	private String id;

	@OneToMany(fields = { "id" }, mappedFields = { "parentId" })
	private List<QCascadeChildEntity> children;

	public String getId() {
		return id;
	}

	public void setId(String id) {
		this.id = id;
	}

	public List<QCascadeChildEntity> getChildren() {
		return children;
	}

	public void setChildren(List<QCascadeChildEntity> children) {
		this.children = children;
	}
}