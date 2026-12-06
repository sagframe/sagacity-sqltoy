package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * @project sagacity-sqltoy
 * @description 带 @Entity 的抽象类:构建期发现时应被排除(与 EntityScanner.isSqlToyEntity 口径一致)
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Entity(tableName = "sqltoy_abstract_entity")
public abstract class AbstractStaffEntity implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id
	@Column(name = "id", length = 255)
	private String id;
}
