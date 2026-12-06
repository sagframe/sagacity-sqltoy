package org.sagacity.sqltoy.integration.aot.cascade;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * AOT 测试夹具:级联子表实体,刻意放在 packagesToScan(...aot.entity) 之外的包,
 * 只能经父实体 @OneToMany 级联发现;其 @Id 自定义生成器须随级联登记一并注册反射
 */
@Entity(tableName = "sqltoy_aot_cascade_child")
public class AotCascadeChildEntity implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id(generator = "org.sagacity.sqltoy.integration.aot.cascade.AotCascadeChildGenerator")
	private String id;

	@Column(name = "PARENT_ID")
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