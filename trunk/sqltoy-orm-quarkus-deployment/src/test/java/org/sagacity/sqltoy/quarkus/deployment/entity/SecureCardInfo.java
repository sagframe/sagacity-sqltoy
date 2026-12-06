package org.sagacity.sqltoy.quarkus.deployment.entity;

import java.io.Serializable;

import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.annotation.Secure;
import org.sagacity.sqltoy.config.annotation.SecureConfig;
import org.sagacity.sqltoy.model.SecureType;

/**
 * @project sagacity-sqltoy
 * @description 字段加解密实体:bankCard 经 @SecureConfig/ENCRYPT 声明为加密字段,
 *              写入时经 RSA 公钥加密落库、加载时私钥解密(密钥由 FieldSecureTest 注入)
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@SecureConfig(secures = @Secure(field = "bankCard", secureType = SecureType.ENCRYPT))
@Entity(tableName = "sqltoy_secure_card_info")
public class SecureCardInfo implements Serializable {

	private static final long serialVersionUID = 1L;

	@Id
	@Column(name = "id", length = 255)
	private String id;

	@Column(name = "owner_name", length = 255)
	private String ownerName;

	@Column(name = "bank_card", length = 255)
	private String bankCard;

	public SecureCardInfo() {
	}

	public SecureCardInfo(String id, String ownerName, String bankCard) {
		this.id = id;
		this.ownerName = ownerName;
		this.bankCard = bankCard;
	}

	public String getId() {
		return id;
	}

	public void setId(String id) {
		this.id = id;
	}

	public String getOwnerName() {
		return ownerName;
	}

	public void setOwnerName(String ownerName) {
		this.ownerName = ownerName;
	}

	public String getBankCard() {
		return bankCard;
	}

	public void setBankCard(String bankCard) {
		this.bankCard = bankCard;
	}
}
