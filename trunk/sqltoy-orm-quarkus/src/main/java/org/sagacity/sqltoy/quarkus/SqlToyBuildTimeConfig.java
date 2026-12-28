package org.sagacity.sqltoy.quarkus;

import java.util.List;
import java.util.Optional;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * @project sagacity-sqltoy
 * @description quarkus.sqltoy 构建期配置根:仅在增强期(augmentation)读取,影响实体收集与 native 镜像的
 *              反射/资源登记,运行期不可变更。与运行期配置根共用 quarkus.sqltoy 前缀(键互不重叠)。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@ConfigRoot(phase = ConfigPhase.BUILD_TIME)
@ConfigMapping(prefix = "quarkus.sqltoy")
public interface SqlToyBuildTimeConfig {

	/**
	 * auto-discover entities at build time: scans the Jandex index for classes
	 * annotated with @Entity/@SqlToyEntity, registers them at startup and registers
	 * reflection (zero config, identical JVM and native behavior). When disabled,
	 * entities must be listed via packages-to-scan / annotated-classes
	 */
	@WithDefault("true")
	boolean entityDiscoveryEnabled();

	/**
	 * native specific: non-entity classes registered for reflection by
	 * fully-qualified name (resultType DTO/VOs of sql queries, classes referenced
	 * by name in SQL, etc.)
	 */
	Optional<List<String>> nativeReflectionClasses();

	/**
	 * native specific: non-entity classes registered for reflection recursively by
	 * package (bulk-register by package when there are many VO/DTOs)
	 */
	Optional<List<String>> nativeReflectionPackages();

	/**
	 * pre-generates EntityResultSetProxy subclasses at build time for entities used
	 * with updateSaveFetch(entity, EntityUpdateCallback, ...)
	 * (&lt;entity&gt;$$SqltoyEntityProxy, same capability as Spring/Solon
	 * native-entity-proxies): native cannot generate classes at runtime, calling an
	 * entity without a pre-generated proxy throws IllegalStateException under
	 * native. Value is a list of entity class fully-qualified names
	 */
	Optional<List<String>> nativeEntityProxies();
}
