package org.sagacity.sqltoy.quarkus.deployment;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;
import org.sagacity.sqltoy.quarkus.SqlToyRuntimeConfig;

import io.smallrye.config.SmallRyeConfig;

/**
 * @project sagacity-sqltoy
 * @description 增强期读取 quarkus.sqltoy 运行期配置的辅助类。native 镜像的反射/资源登记必须在构建期决定,
 *              而 sql-resources-dir、各扩展点类名等属于运行期配置(与 Spring AOT 处理器读 Environment 同一模型:
 *              以构建期可见的取值登记,运行期改到未登记的值在 native 下不生效)。统一经 MicroProfile Config
 *              读取(可正确处理 profile、环境变量与配置源优先级),读取失败按未配置处理,不阻断构建。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
final class SqlToyBuildTimeSettings {

	private static final String PREFIX = "quarkus.sqltoy.";

	private SqlToyBuildTimeSettings() {
	}

	/**
	 * @return 单值配置(去首尾空白,空串视为未配置)
	 */
	static Optional<String> value(String key) {
		try {
			return ConfigProvider.getConfig().getOptionalValue(PREFIX + key, String.class).map(String::trim)
					.filter(value -> !value.isEmpty());
		} catch (Exception e) {
			return Optional.empty();
		}
	}

	/**
	 * @return 列表配置,直接委托 SmallRye 的集合绑定(运行期 @ConfigMapping 的 List 走同一套代码):
	 *         存在任一索引形态(key[i])时逗号形态整体失效、按索引升序收集且容忍任意空洞与任意大索引,
	 *         否则按逗号分隔。不自行扫描索引——手工试读会引入索引上限或空档启发式,与运行期口径漂移
	 */
	static List<String> list(String key) {
		return list(ConfigProvider.getConfig(), key);
	}

	/**
	 * 供单测传入按用例构造的配置(键必须在配置构建时就存在:SmallRye 的索引发现基于构建期键名快照)
	 */
	static List<String> list(Config config, String key) {
		LinkedHashSet<String> result = new LinkedHashSet<>();
		try {
			for (String item : ((SmallRyeConfig) config).getValues(PREFIX + key, String.class)) {
				if (item != null && !item.trim().isEmpty()) {
					result.add(item.trim());
				}
			}
		} catch (Exception e) {
			// 未配置(getValues 对缺失键抛 NoSuchElementException)或读取失败:按空清单处理,不阻断构建
			return Collections.emptyList();
		}
		return Collections.unmodifiableList(new ArrayList<>(result));
	}

	/**
	 * 含中英文逗号/分号的路径串拆分(与运行期 SqlToyRuntimeConfig.paths 共用同一实现)
	 */
	static List<String> paths(String value) {
		return SqlToyRuntimeConfig.paths(value);
	}
}
