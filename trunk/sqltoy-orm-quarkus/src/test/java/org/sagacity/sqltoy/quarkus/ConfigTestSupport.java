package org.sagacity.sqltoy.quarkus;

import java.util.LinkedHashMap;
import java.util.Map;

import org.eclipse.microprofile.config.spi.ConfigSource;

import io.smallrye.config.common.MapBackedConfigSource;

/**
 * @project sagacity-sqltoy
 * @description 单测辅助:以 key=value 字符串对构造高优先级的 Map 型配置源(取值不经 properties 转义,
 *              字面即最终值),供 SmallRyeConfigBuilder 直接挂载。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
final class ConfigTestSupport {

	private ConfigTestSupport() {
	}

	static ConfigSource source(String... keyValues) {
		Map<String, String> map = new LinkedHashMap<>();
		for (String keyValue : keyValues) {
			int index = keyValue.indexOf('=');
			if (index < 0) {
				throw new IllegalArgumentException("key=value expected: " + keyValue);
			}
			map.put(keyValue.substring(0, index).trim(), keyValue.substring(index + 1));
		}
		// MapBackedConfigSource 为抽象类,默认实现已满足读取需要,匿名子类即可
		return new MapBackedConfigSource("sqltoy-unit-test", map, 1_000) {
			private static final long serialVersionUID = 1L;
		};
	}
}
