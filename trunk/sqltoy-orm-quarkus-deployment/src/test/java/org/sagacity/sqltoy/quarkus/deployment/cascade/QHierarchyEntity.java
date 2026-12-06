package org.sagacity.sqltoy.quarkus.deployment.cascade;

import java.util.List;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.annotation.OneToMany;

/**
 * AOT 测试夹具:继承声明了映射字段的父类,并经 @OneToMany 级联到同样带父类的子表实体,
 * 用于验证 collectEntities 的父类链/级联类型收集在"实体不在 Jandex 索引中"时经反射兜底
 */
@Entity(tableName = "sqltoy_q_hierarchy")
public class QHierarchyEntity extends QHierarchyBase {

	@Id
	@Column(name = "ID", length = 255)
	private String id;

	@OneToMany(fields = { "id" }, mappedFields = { "parentId" })
	private List<QHierarchyChildEntity> children;

	public String getId() {
		return id;
	}

	public void setId(String id) {
		this.id = id;
	}

	public List<QHierarchyChildEntity> getChildren() {
		return children;
	}

	public void setChildren(List<QHierarchyChildEntity> children) {
		this.children = children;
	}
}
