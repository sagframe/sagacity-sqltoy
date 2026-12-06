package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.DataVersion;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;

/**
 * @project sagacity-sqltoy
 * @description 乐观锁验证实体:类级 @DataVersion 指向 version 属性,update 时框架先按 id+version
 *              锁查,版本失配抛 DataAccessException 且行不被覆盖,匹配则版本号 +1;版本号为 null 直接拒绝。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
@Entity(tableName = "sqltoy_versioned_info")
@DataVersion(field = "version")
public class VersionedInfo implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id
	@Column(name = "info_id")
	private Long infoId;

	@Column(name = "info_name", length = 255)
	private String infoName;

	@Column(name = "ver_col")
	private Long version;

	public VersionedInfo() {
	}

	public VersionedInfo(Long infoId, String infoName, Long version) {
		this.infoId = infoId;
		this.infoName = infoName;
		this.version = version;
	}

	public Long getInfoId() {
		return infoId;
	}

	public void setInfoId(Long infoId) {
		this.infoId = infoId;
	}

	public String getInfoName() {
		return infoName;
	}

	public void setInfoName(String infoName) {
		this.infoName = infoName;
	}

	public Long getVersion() {
		return version;
	}

	public void setVersion(Long version) {
		this.version = version;
	}
}
