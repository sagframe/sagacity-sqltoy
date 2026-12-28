package org.sagacity.sqltoy.quarkus.deployment;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import org.sagacity.sqltoy.plugins.EntityResultSetProxy;
import org.sagacity.sqltoy.quarkus.SqlToyBuildTimeConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.GeneratedClassBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;

/**
 * @project sagacity-sqltoy
 * @description updateSaveFetch(entity, EntityUpdateCallback, ...) 的实体代理预生成:core
 *              运行期用 ByteBuddy 动态生成 &lt;实体&gt;$$SqltoyEntityProxy 子类(get 取
 *              ResultSet 当前行、set 回写当前行),native 镜像不能运行期 定义新类,须在构建期生成并打入镜像,运行期
 *              EntityResultSetProxy 按类名直接加载。与 spring-starter 的
 *              native-entity-proxies(AOT 处理器)同能力;JVM 模式下预生成类同样优先生效(不再走动态生成)。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
class SqlToyEntityProxyProcessor {

	private static final Logger LOGGER = LoggerFactory.getLogger(SqlToyEntityProxyProcessor.class);

	@BuildStep
	void generateEntityProxies(SqlToyBuildTimeConfig buildTimeConfig,
			BuildProducer<GeneratedClassBuildItem> generatedClasses,
			BuildProducer<ReflectiveClassBuildItem> reflection) {
		List<String> entityNames = buildTimeConfig.nativeEntityProxies().orElse(List.of());
		if (entityNames.isEmpty()) {
			return;
		}
		if (!SqlToyProcessor.isClassPresent("net.bytebuddy.ByteBuddy")) {
			LOGGER.warn("sqltoy: native-entity-proxies is configured but ByteBuddy is not on the build classpath; "
					+ "no entity proxy will be generated");
			return;
		}
		LinkedHashSet<String> proxyNames = new LinkedHashSet<>();
		for (String className : entityNames) {
			if (className == null || className.isBlank()) {
				continue;
			}
			Class<?> entityClass = SqlToyProcessor.loadClassForBuild(className.trim());
			if (entityClass == null) {
				LOGGER.warn("sqltoy: entity [{}] in native-entity-proxies can not be loaded, skip!", className);
				continue;
			}
			try {
				// 主类 + auxiliary 类全部生成(与 spring-starter AOT 处理器一致)
				Map<String, byte[]> proxyTypes = EntityResultSetProxy.buildProxyTypes(entityClass);
				for (Map.Entry<String, byte[]> entry : proxyTypes.entrySet()) {
					generatedClasses.produce(new GeneratedClassBuildItem(true, entry.getKey(), entry.getValue()));
					proxyNames.add(entry.getKey());
				}
			} catch (Throwable e) {
				LOGGER.warn("sqltoy: failed to generate EntityResultSetProxy for [{}], native updateSaveFetch "
						+ "callback for this entity will not work; check final/constructor/byte-buddy dependency!",
						className, e);
			}
		}
		if (!proxyNames.isEmpty()) {
			// 运行期经 getDeclaredConstructor().newInstance() 实例化,方法被委托拦截器以 @Origin Method 引用
			reflection.produce(ReflectiveClassBuildItem.builder(proxyNames).constructors().methods().fields()
					.reason(SqlToyNativeProcessor.REFLECTION_REASON).build());
		}
	}
}
