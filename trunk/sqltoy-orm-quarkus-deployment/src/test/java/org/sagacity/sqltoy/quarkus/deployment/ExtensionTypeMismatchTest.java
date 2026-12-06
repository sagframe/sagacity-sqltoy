package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;

/**
 * @project sagacity-sqltoy
 * @description 扩展点类型不匹配(QuarkusExtensionTest):类名型扩展点配置了存在但类型不符的类时,启动应失败
 *              并给出 "is not an instance of" 的明确提示。
 */
public class ExtensionTypeMismatchTest {

	@RegisterExtension
	static final QuarkusExtensionTest config = new QuarkusExtensionTest()
			.withEmptyApplication()
			.overrideConfigKey("quarkus.datasource.db-kind", "h2")
			.overrideConfigKey("quarkus.datasource.username", "sa")
			.overrideConfigKey("quarkus.datasource.jdbc.url", "jdbc:h2:mem:sqltoy_exttm;DB_CLOSE_DELAY=-1")
			.overrideConfigKey("quarkus.sqltoy.unify-fields-handler", "java.lang.String")
			.assertException(throwable -> {
				String messages = causeChainMessages(throwable);
				assertTrue(messages.contains("is not an instance of"),
						"启动失败信息应提示类型不匹配,实际: " + messages);
			});

	@Test
	public void wrongTypeExtensionClassFailsStartup() {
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
