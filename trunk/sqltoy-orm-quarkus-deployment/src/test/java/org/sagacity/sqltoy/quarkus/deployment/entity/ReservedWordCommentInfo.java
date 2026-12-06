package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.annotation.Index;
import org.sagacity.sqltoy.config.annotation.Indexes;

/**
 * @project sagacity-sqltoy
 * @description 保留字验证实体(autoDDL 场景):remark 列声明为保留字,同时带列注释与索引。autoDDL 须按方言给保留字列
 *              加引号引用,并让列注释、索引随建表一并落地——sqlserver 列注释经 sp_addextendedproperty 写入,
 *              列名参数带引用符时报 Object is invalid 且整批 DDL 在此中止,其后的索引不再创建
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
@Entity(tableName = "sqltoy_reserved_word_comment_info")
@Indexes(indexes = { @Index(name = "idx_sqltoy_rwc_remark", columns = { "remark" }) })
public class ReservedWordCommentInfo implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id
	@Column(name = "id", length = 255)
	private String id;

	@Column(name = "remark", length = 255, comment = "保留字备注")
	private String remark;

	public ReservedWordCommentInfo() {
	}

	public ReservedWordCommentInfo(String id, String remark) {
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
