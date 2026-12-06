package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.model.JdbcTypes;

/**
 * @project sagacity-sqltoy
 * @description PostgreSQL 专项实体:jsonb 列(字段注解 type=JSONB,autoDDL 建为 jsonb,写入按 cast(? as jsonb),
 *              回读经驱动 PGobject 处理),用于验证扩展类型在 Quarkus 类加载环境下可用
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Entity(tableName = "sqltoy_pg_json")
public class PgJsonInfo implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id
	@Column(name = "id", length = 255)
	private String id;

	@Column(name = "name", length = 255)
	private String name;

	@Column(name = "payload", type = JdbcTypes.JSONB)
	private String payload;

	public PgJsonInfo() {
	}

	public PgJsonInfo(String id, String name, String payload) {
		this.id = id;
		this.name = name;
		this.payload = payload;
	}

	public String getId() {
		return id;
	}

	public void setId(String id) {
		this.id = id;
	}

	public String getName() {
		return name;
	}

	public void setName(String name) {
		this.name = name;
	}

	public String getPayload() {
		return payload;
	}

	public void setPayload(String payload) {
		this.payload = payload;
	}
}
