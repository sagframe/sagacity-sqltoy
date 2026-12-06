package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * @project sagacity-sqltoy
 * @description PostgreSQL 专项实体:sequence 主键策略(insert 取 nextval 并回写实体主键),
 *              序列本身由用例创建(autoDDL 只建表)
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Entity(tableName = "sqltoy_pg_seq")
public class PgSeqInfo implements Serializable {

	private static final long serialVersionUID = 1L;

	public static final String SEQUENCE = "sqltoy_quarkus_seq";

	@Id(strategy = "sequence", sequence = SEQUENCE)
	@Column(name = "id")
	private Long id;

	@Column(name = "name", length = 255)
	private String name;

	public PgSeqInfo() {
	}

	public PgSeqInfo(Long id, String name) {
		this.id = id;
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
