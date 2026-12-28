package org.sagacity.sqltoy.quarkus.deployment;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import io.quarkus.arc.deployment.UnremovableBeanBuildItem;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.GeneratedClassBuildItem;
import io.quarkus.deployment.builditem.GeneratedResourceBuildItem;
import io.quarkus.deployment.builditem.NativeImageEnableAllCharsetsBuildItem;
import io.quarkus.deployment.builditem.RuntimeApplicationShutdownBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageResourceBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageResourcePatternsBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;

/**
 * @project sagacity-sqltoy
 * @description 测试探针(仅测试类路径):把增强期产出的 native 相关注册结果(反射/资源/模式/序列化/特性/生成类)
 *              作为生成资源放进应用归档,供 JVM 模式下的测试断言——相当于 Spring 侧对 AOT 生成元数据的校验。 本机无
 *              GraalVM 时,这是对"native 登记是否齐备"最接近真实构建的验证层。
 *              <p>
 *              用生成资源而非临时文件:多 profile 的增强会交错发生,共享临时文件会被其他 profile 的增强覆盖,
 *              导致断言读到别的 profile 的登记结果;生成资源随各自应用归档隔离,测试经 classpath
 *              读到的必然是本次启动的结果。
 *              <p>
 *              调度说明:Quarkus 构建链只纳入"从终态 build item 可达"的步骤。只消费不产出的步骤会被剪枝;
 *              {@code @Produce} 属弱产出,同样不会让步骤被执行(实测 ArtifactResultBuildItem
 *              亦无效)。 dev/test 模式下 {@link RuntimeApplicationShutdownBuildItem}
 *              被注册为终态 item, 故本步骤真实产出它(携带空关闭任务)以保证必然进入构建链。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
class SqlToyRegistrationProbe {

	static final String RESOURCE = "sqltoy-registration-probe.txt";

	@BuildStep
	RuntimeApplicationShutdownBuildItem probe(List<ReflectiveClassBuildItem> reflectiveClasses,
			List<NativeImageResourceBuildItem> resources, List<NativeImageResourcePatternsBuildItem> patterns,
			List<FeatureBuildItem> features, List<NativeImageEnableAllCharsetsBuildItem> charsets,
			// 消费 unremovable 仅为取得构建顺序:确保在 Arc bean 注册/移除阶段之后读取登记结果
			List<UnremovableBeanBuildItem> unremovable, List<GeneratedClassBuildItem> generatedClasses,
			BuildProducer<GeneratedResourceBuildItem> generatedResources) {
		List<String> lines = new ArrayList<>();
		for (FeatureBuildItem feature : features) {
			lines.add("feature:" + feature.getName());
		}
		for (GeneratedClassBuildItem generated : generatedClasses) {
			lines.add("generated:" + generated.binaryName());
		}
		for (ReflectiveClassBuildItem item : reflectiveClasses) {
			for (String className : item.getClassNames()) {
				lines.add("reflect:" + className + "|fields=" + item.isFields() + "|methods=" + item.isMethods()
						+ "|constructors=" + item.isConstructors() + "|serialization=" + item.isSerialization()
						+ "|reason=" + item.getReason());
			}
		}
		for (NativeImageResourceBuildItem item : resources) {
			for (String resource : item.getResources()) {
				lines.add("resource:" + resource);
			}
		}
		for (NativeImageResourcePatternsBuildItem item : patterns) {
			for (String glob : item.getIncludeGlobs()) {
				lines.add("pattern:" + glob);
			}
		}
		lines.add("charsets-all:" + !charsets.isEmpty());
		generatedResources.produce(
				new GeneratedResourceBuildItem(RESOURCE, String.join("\n", lines).getBytes(StandardCharsets.UTF_8)));
		// 空关闭任务:仅为取得调度资格,应用关闭时无任何副作用
		return new RuntimeApplicationShutdownBuildItem(() -> {
		});
	}

	/**
	 * @return 本次应用启动的登记结果(从应用归档的 classpath 资源读取)
	 */
	static List<String> readLines() throws IOException {
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		if (loader == null) {
			loader = SqlToyRegistrationProbe.class.getClassLoader();
		}
		try (InputStream in = loader.getResourceAsStream(RESOURCE)) {
			if (in == null) {
				throw new IOException("registration probe resource not found on the classpath: " + RESOURCE);
			}
			return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().toList();
		}
	}

	/**
	 * @return 完整反射登记(fields/methods/constructors)的期望行,供各测试类共用同一格式
	 */
	static String fullReflectionLine(String className) {
		return "reflect:" + className + "|fields=true|methods=true|constructors=true|serialization=false|reason="
				+ SqlToyNativeProcessor.REFLECTION_REASON;
	}

	/**
	 * @return java 序列化登记(含无参构造,不放开字段/方法反射)的期望行
	 */
	static String serializationLine(String className) {
		return "reflect:" + className + "|fields=false|methods=false|constructors=true|serialization=true|reason="
				+ SqlToyNativeProcessor.REFLECTION_REASON;
	}
}
