package org.sagacity.sqltoy.integration.aot.entity;

import java.io.Serializable;
import java.util.List;

import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.annotation.OneToMany;
import org.sagacity.sqltoy.integration.aot.cascade.AotCascadeChildEntity;

/**
 * AOT 测试夹具:被 packagesToScan 扫描的父实体,经 @OneToMany 指向未扫描包内的级联子表实体,
 * 用于验证级联目标类型及其自定义主键生成器的 native 反射登记
 */
@Entity(tableName = "sqltoy_aot_cascade_parent")
public class AotCascadeParentEntity implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id
	private String id;

	@OneToMany(fields = { "id" }, mappedFields = { "parentId" })
	private List<AotCascadeChildEntity> children;

	public String getId() {
		return id;
	}

	public void setId(String id) {
		this.id = id;
	}

	public List<AotCascadeChildEntity> getChildren() {
		return children;
	}

	public void setChildren(List<AotCascadeChildEntity> children) {
		this.children = children;
	}
}