package org.sagacity.sqltoy.quarkus.deployment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;
import io.smallrye.config.common.MapBackedConfigSource;

/**
 * @project sagacity-sqltoy
 * @description 构建期列表读取与 SmallRye 运行期绑定同口径回归:存在任一索引形态时逗号形态整体失效、
 *              按索引升序收集(容忍任意空洞与任意大索引)。实现直接委托 SmallRye 集合绑定,
 *              与运行期 @ConfigMapping 的 List 走同一套代码,不自行扫描索引。
 *              <p>
 *              配置按用例构造后再读取:SmallRye 的索引发现基于配置构建期的键名快照,
 *              在配置初始化之后才写入的系统属性对索引发现不可见(取值却可见),
 *              故不能用"先建配置再改系统属性"的方式验证索引形态
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-05
 */
public class SqlToyBuildTimeSettingsTest {

	private static final String PREFIX = "quarkus.sqltoy.sql-resources";

	private static List<String> list(String... keyValues) {
		Map<String, String> map = new HashMap<>();
		for (String keyValue : keyValues) {
			int eq = keyValue.indexOf('=');
			map.put(PREFIX + keyValue.substring(0, eq), keyValue.substring(eq + 1));
		}
		SmallRyeConfig config = new SmallRyeConfigBuilder()
				.withSources(new MapBackedConfigSource("sqltoy-build-time-test", map, 1_000) {
					private static final long serialVersionUID = 1L;
				}).build();
		return SqlToyBuildTimeSettings.list(config, "sql-resources");
	}

	@Test
	public void commaFormOnly() {
		assertEquals(List.of("a", "b"), list("=a,b"));
	}

	@Test
	public void indexedFormOnly() {
		assertEquals(List.of("a", "b"), list("[0]=a", "[1]=b"));
	}

	@Test
	public void indexedFormWinsOverCommaForm() {
		assertEquals(List.of("c"), list("=a,b", "[0]=c"));
		assertEquals(List.of("c"), list("=a,b", "[1]=c"));
	}

	@Test
	public void indexedFormToleratesGaps() {
		assertEquals(List.of("c", "e"), list("=a,b", "[0]=c", "[2]=e"));
	}

	@Test
	public void indexedFormHasNoIndexCeiling() {
		// 原实现按 0..511 逐个试读,索引 512 起静默丢弃,而运行期绑定无此上限
		assertEquals(List.of("a", "far", "farther"), list("[0]=a", "[512]=far", "[1000]=farther"));
	}

	@Test
	public void indexedFormKeepsIndexOrderAndDeduplicatesSameValue() {
		// 按索引升序(非字典序),同值去重
		assertEquals(List.of("a", "b"), list("[10]=b", "[2]=a", "[3]=a"));
	}

	@Test
	public void nonNumericIndexIsNotCollected() {
		// foo[bar] 不是索引形态,不得被当作集合元素;此时逗号形态仍生效
		assertEquals(List.of("a", "b"), list("=a,b", "[bar]=x"));
	}

	@Test
	public void contiguousLongListIsFullyCollected() {
		// 真实缺陷场景:连续索引的大列表(如逐个列出的 sql 文件)超过 512 项时被静默截断
		String[] keyValues = new String[600];
		List<String> expected = new ArrayList<>(600);
		for (int i = 0; i < 600; i++) {
			keyValues[i] = "[" + i + "]=f" + i;
			expected.add("f" + i);
		}
		assertEquals(expected, list(keyValues));
	}
}