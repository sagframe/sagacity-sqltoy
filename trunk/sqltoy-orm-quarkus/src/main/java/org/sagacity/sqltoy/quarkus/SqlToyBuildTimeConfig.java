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
	 * 是否在构建期自动发现实体:扫描 Jandex 索引中带 @Entity/@SqlToyEntity 的类,启动期注册并登记反射(零配置,
	 * JVM 与 native 行为一致)。关闭后需通过 packages-to-scan / annotated-classes 指定实体
	 */
	@WithDefault("true")
	boolean entityDiscoveryEnabled();

	/**
	 * native 专项:按全限定类名登记反射的非实体类(sql 查询的 resultType DTO/VO、被 SQL 按名引用的类等)
	 */
	Optional<List<String>> nativeReflectionClasses();

	/**
	 * native 专项:按包递归登记反射的非实体类(VO/DTO 较多时按包批量登记)
	 */
	Optional<List<String>> nativeReflectionPackages();

	/**
	 * 为使用 updateSaveFetch(entity, EntityUpdateCallback, ...) 的实体在构建期预生成 EntityResultSetProxy
	 * 子类(&lt;实体&gt;$$SqltoyEntityProxy,与 Spring/Solon 的 native-entity-proxies 同能力):native 不能运行期
	 * 动态生成类,未预生成的实体在 native 下调用会抛 IllegalStateException。值为实体类全限定名列表
	 */
	Optional<List<String>> nativeEntityProxies();
}
