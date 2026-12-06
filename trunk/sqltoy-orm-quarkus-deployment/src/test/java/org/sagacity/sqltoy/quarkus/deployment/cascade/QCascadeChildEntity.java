package org.sagacity.sqltoy.quarkus.deployment.cascade;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * AOT 测试夹具:级联子表实体,@Id 引用自定义生成器。单元测试中刻意不放入 Jandex 索引,
 * 使其只能经父实体 @OneToMany 级联被发现,以隔离验证关联类型的生成器收集
 */
@Entity(tableName = "sqltoy_q_cascade_child")
public class QCascadeChildEntity implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id(generator = "org.sagacity.sqltoy.quarkus.deployment.cascade.QCascadeChildGenerator")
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