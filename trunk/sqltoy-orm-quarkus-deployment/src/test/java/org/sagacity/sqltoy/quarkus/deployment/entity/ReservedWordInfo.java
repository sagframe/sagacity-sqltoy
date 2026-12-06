package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * @project sagacity-sqltoy
 * @description 保留字验证实体:remark 列经 reserved-words 配置声明为保留字,CRUD 生成 SQL 时应加引号引用
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@Entity(tableName = "sqltoy_reserved_word_info")
public class ReservedWordInfo implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id
	@Column(name = "id", length = 255)
	private String id;

	@Column(name = "remark", length = 255)
	private String remark;

	public ReservedWordInfo() {
	}

	public ReservedWordInfo(String id, String remark) {
		this.id = id;
		this.remark = remark;
	}

	public String getId() {
		return id;
	}

	public void setId(String id) {
		this.id = id;
	}

	public String getRemark() {
		return remark;
	}

	public void setRemark(String remark) {
		this.remark = remark;
	}
}
