package org.sagacity.sqltoy.solon.integration.aot;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.noear.solon.aot.RuntimeNativeMetadata;
import org.noear.solon.aot.hint.ResourceHint;
import org.sagacity.sqltoy.solon.configure.SqlToyContextProperties;

/**
 * Solon AOT 密钥资源登记口径:运行期 FieldsRSASecureProvider 以 classpath: 前缀判别路径与内联文本,
 * 构建期须同口径——内联 base64 密钥不是资源路径,登记为 pattern 会污染清单,含正则元字符时还会断 native 构建
 */
public class SqltoyRuntimeNativeRegistrarKeyTest {

	private static Set<String> patternsFor(String privateKey, String publicKey) throws Exception {
		SqlToyContextProperties properties = new SqlToyContextProperties();
		properties.setSecurePrivateKey(privateKey);
		properties.setSecurePublicKey(publicKey);
		RuntimeNativeMetadata metadata = new RuntimeNativeMetadata();
		Method method = SqltoyRuntimeNativeRegistrar.class.getDeclaredMethod("registerConfiguredResources",
				RuntimeNativeMetadata.class, SqlToyContextProperties.class);
		method.setAccessible(true);
		method.invoke(new SqltoyRuntimeNativeRegistrar(), metadata, properties);
		return metadata.getIncludes().stream().map(ResourceHint::getPattern).collect(Collectors.toSet());
	}

	@Test
	public void inlineKeyIsNotRegisteredAsResourcePattern() throws Exception {
		String inlinePrivate = "+MIIBVQIBADANBgkqhkiG9w0BAQEFAASC";
		String inlinePublic = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8A";
		Set<String> patterns = patternsFor(inlinePrivate, inlinePublic);
		assertFalse(patterns.contains(inlinePrivate), "内联私钥不得登记为资源 pattern: " + patterns);
		assertFalse(patterns.contains(inlinePublic), "内联公钥不得登记为资源 pattern: " + patterns);
	}

	@Test
	public void classpathKeyIsStillRegistered() throws Exception {
		Set<String> patterns = patternsFor("classpath:mock/aot_private.key", "classpath:mock/aot_public.key");
		assertTrue(patterns.contains("mock/aot_private\\.key"), "classpath: 私钥仍须登记: " + patterns);
		assertTrue(patterns.contains("mock/aot_public\\.key"), "classpath: 公钥仍须登记: " + patterns);
	}
}