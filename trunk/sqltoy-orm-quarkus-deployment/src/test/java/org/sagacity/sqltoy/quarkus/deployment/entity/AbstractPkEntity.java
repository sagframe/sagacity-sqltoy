package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * @project sagacity-sqltoy
 * @description 实体公共父类(不带 @Entity):主键及其自定义生成器声明在父类上,
 *              验证构建期收集与运行期字段解析都沿父类链进行
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public abstract class AbstractPkEntity implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id(generator = "org.sagacity.sqltoy.quarkus.deployment.support.InheritedIdGenerator")
	@Column(name = "id")
	private Long id;

	public Long getId() {
		return id;
	}

	public void setId(Long id) {
		this.id = id;
	}
}
