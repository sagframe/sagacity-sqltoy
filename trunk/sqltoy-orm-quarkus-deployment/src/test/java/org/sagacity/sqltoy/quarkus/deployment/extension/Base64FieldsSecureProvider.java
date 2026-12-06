package org.sagacity.sqltoy.quarkus.deployment.extension;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.sagacity.sqltoy.plugins.secure.FieldsSecureProvider;

/**
 * @project sagacity-sqltoy
 * @description 测试用自定义字段加解密提供者(Base64 可逆),验证 fields-secure-provider 按类名装配并接管加解密
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
public class Base64FieldsSecureProvider implements FieldsSecureProvider {

	@Override
	public void initialize(String charset, String privateKey, String publicKey) {
		// 本实现不依赖密钥,忽略入参
	}

	@Override
	public String encrypt(String contents) {
		return Base64.getEncoder().encodeToString(contents.getBytes(StandardCharsets.UTF_8));
	}

	@Override
	public String decrypt(String secureContents) {
		return new String(Base64.getDecoder().decode(secureContents), StandardCharsets.UTF_8);
	}
}
