package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import io.quarkus.test.QuarkusExtensionTest;

/**
 * @project sagacity-sqltoy
 * @description 配置类型校验(QuarkusExtensionTest):运行期配置根中数值型属性写入非法值时,应用启动应失败并
 *              给出包含属性名的明确错误(而非静默忽略或运行期才暴露)。
 */
public class ConfigTypeValidationTest {

	@RegisterExtension
	static final QuarkusExtensionTest config = new QuarkusExtensionTest()
			.withEmptyApplication()
			.overrideConfigKey("quarkus.datasource.db-kind", "h2")
			.overrideConfigKey("quarkus.datasource.username", "sa")
			.overrideConfigKey("quarkus.datasource.jdbc.url", "jdbc:h2:mem:sqltoy_cfgval;DB_CLOSE_DELAY=-1")
			.overrideConfigKey("quarkus.sqltoy.batch-size", "not-a-number")
			.assertException(throwable -> {
				String messages = causeChainMessages(throwable);
				assertTrue(messages.contains("quarkus.sqltoy.batch-size"),
						"启动失败信息应包含出错的配置属性名,实际: " + messages);
			});

	@Test
	public void invalidNumericValueFailsStartupWithClearMessage() {
		// 断言在扩展初始化式的 assertException 中完成;部署失败时本方法不会被执行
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
