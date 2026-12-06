package org.sagacity.sqltoy.quarkus.deployment.cascade;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * AOT 测试夹具:级联目标实体,继承声明了映射字段的父类。单元测试中不放入 Jandex 索引、也不经 annotated-classes
 * 指定,只能经父实体 @OneToMany 级联到达
 */
@Entity(tableName = "sqltoy_q_hierarchy_child")
public class QHierarchyChildEntity extends QHierarchyChildBase {

	@Id
	@Column(name = "ID", length = 255)
	private String id;

	@Column(name = "PARENT_ID", length = 255)
	private String parentId;

	public String getId() {
		return id;
	}

	public void setId(String id) {
		this.id = id;
	}

	public String getParentId() {
		return parentId;
	}

	public void setParentId(String parentId) {
		this.parentId = parentId;
	}
}
