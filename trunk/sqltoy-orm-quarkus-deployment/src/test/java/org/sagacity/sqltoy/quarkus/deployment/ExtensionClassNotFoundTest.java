package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;

/**
 * @project sagacity-sqltoy
 * @description 扩展点配置错误(QuarkusExtensionTest):类名型扩展点配置了不存在的类时,启动应失败并给出
 *              "does not exist" 的明确提示(与 spring starter 的 ClassNotFoundException 处理口径一致)。
 */
public class ExtensionClassNotFoundTest {

	@RegisterExtension
	static final QuarkusExtensionTest config = new QuarkusExtensionTest()
			.withEmptyApplication()
			.overrideConfigKey("quarkus.datasource.db-kind", "h2")
			.overrideConfigKey("quarkus.datasource.username", "sa")
			.overrideConfigKey("quarkus.datasource.jdbc.url", "jdbc:h2:mem:sqltoy_extnf;DB_CLOSE_DELAY=-1")
			.overrideConfigKey("quarkus.sqltoy.unify-fields-handler", "com.not.exists.FakeHandler")
			.assertException(throwable -> {
				String messages = causeChainMessages(throwable);
				assertTrue(messages.contains("does not exist"),
						"启动失败信息应提示类不存在,实际: " + messages);
				assertTrue(messages.contains("com.not.exists.FakeHandler"),
						"启动失败信息应包含配置的类名,实际: " + messages);
			});

	@Test
	public void nonExistentExtensionClassFailsStartup() {
		// 断言在扩展初始化式的 assertException 中完成
	}

	private static String causeChainMessages(Throwable throwable) {
		StringBuilder sb = new StringBuilder();
		Throwable current = throwable;
		while (current != null) {
			if (current.getMessage() != null) {
				sb.append(current.getMessage()).append('\n');
			}
			current = current.getCause();
		}
		return sb.toString();
	}
}
