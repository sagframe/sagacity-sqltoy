package org.sagacity.sqltoy.quarkus.deployment;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationValue;
import org.jboss.jandex.DotName;
import org.sagacity.sqltoy.config.EntityScanner;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.quarkus.SqlToyBuildTimeConfig;
import org.sagacity.sqltoy.quarkus.cache.QuarkusTranslateCaffeineManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.quarkus.bootstrap.model.ApplicationModel;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.ApplicationArchivesBuildItem;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageAllowIncompleteClasspathBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageResourceBuildItem;
import io.quarkus.deployment.builditem.nativeimage.NativeImageResourcePatternsBuildItem;
import io.quarkus.deployment.builditem.nativeimage.ReflectiveClassBuildItem;
import io.quarkus.deployment.builditem.nativeimage.RuntimeInitializedClassBuildItem;
import io.quarkus.deployment.pkg.builditem.CurateOutcomeBuildItem;
import io.quarkus.maven.dependency.ResolvedDependency;
import io.quarkus.paths.PathCollection;

/**
 * @project sagacity-sqltoy
 * @description sqltoy 扩展的 native 支持:构建期登记 sqltoy 运行所需的反射(实体/级联类型/主键生成器/XML 解析
 *              模型/按类名配置的扩展点/条件集成类)与资源(sql.xml、缓存翻译配置、加解密密钥),登记清单与
 *              spring-starter 的
 *              SqltoyBeanFactoryInitializationAotProcessor、solon-plugin 的
 *              SqltoyRuntimeNativeRegistrar 对称。JVM 模式下这些登记无副作用(仅进入 native
 *              镜像配置)。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
class SqlToyNativeProcessor {

	private static final Logger LOGGER = LoggerFactory.getLogger(SqlToyNativeProcessor.class);

	/**
	 * 需要反射登记的理由标记(便于在 reachability 元数据中检索来源)
	 */
	static final String REFLECTION_REASON = "sqltoy-orm";

	private static final DotName NAMED = DotName.createSimple("jakarta.inject.Named");

	/**
	 * 框架固定反射:sql/翻译配置 XML 解析经 XMLUtil.setAttributes 反射赋值的模型类(缺失时
	 * unpivot/tree-sort/环比等标签属性静默丢失)
	 */
	private static final String[] XML_MODEL_CLASSES = { "org.sagacity.sqltoy.config.model.UnpivotModel",
			"org.sagacity.sqltoy.config.model.ColsChainRelativeModel",
			"org.sagacity.sqltoy.config.model.RowsChainRelativeModel", "org.sagacity.sqltoy.config.model.ReverseModel",
			"org.sagacity.sqltoy.config.model.TreeSortModel", "org.sagacity.sqltoy.translate.model.DefaultConfig",
			"org.sagacity.sqltoy.translate.model.TranslateConfigModel",
			"org.sagacity.sqltoy.translate.model.CheckerConfigModel" };

	/**
	 * lambda 条件体系(lambdaQuery/lambdaUpdate)经 writeReplace/SerializedLambda
	 * 序列化镜像提取属性元数据, native 下需要 java 序列化注册;镜像类
	 * org.sagacity.sqltoy.lambda.toolkit.SerializedLambda 是反序列化目标。
	 * 注:此处仅登记序列化镜像,lambda
	 * 代理类本身须应用按方法显式 @LambdaDescriptor(interfaces=LambdaFn.class) 注册(Quarkus 4.0.1
	 * 已废弃 class 级 lambdaCapturingTypes),否则代理类未注册致 writeReplace/序列化两路径均失败
	 */
	private static final String[] SERIALIZATION_CLASSES = { "java.lang.invoke.SerializedLambda",
			"org.sagacity.sqltoy.lambda.toolkit.SerializedLambda" };

	/**
	 * 扩展类型(json/jsonb/vector/geometry 等)经反射访问的驱动专属类,仅在对应驱动位于 classpath 时登记
	 */
	private static final String[] EXT_TYPE_DRIVER_CLASSES = { "org.postgresql.util.PGobject",
			"org.opengauss.util.PGobject", "cn.com.vastbase.util.PGobject", "com.huawei.gaussdb.jdbc.util.PGobject",
			"com.kingbase8.util.KBobject", "com.microsoft.sqlserver.jdbc.Geometry", "microsoft.sql.Vector",
			"microsoft.sql.Vector$VectorDimensionType", "oracle.jdbc.OracleTypes",
			// OracleSdoUtil.createHandles 经 Class.forName + getDeclaredConstructors 构造 SDO
			// 几何四元组,
			// 漏登记则 native 下 available=false 静默回退 setString,报 ORA-00932 类型不匹配
			"oracle.sql.ArrayDescriptor", "oracle.sql.ARRAY", "oracle.sql.StructDescriptor", "oracle.sql.STRUCT" };

	/**
	 * 按类名配置的扩展点(运行期经 Class.forName 实例化),与 spring-starter AOT 处理器清单一致
	 */
	private static final String[] EXTENSION_CLASS_KEYS = { "unify-fields-handler", "translate-cache-manager",
			"first-biz-code-trace", "type-handler", "data-source-selector", "connection-factory",
			"fields-secure-provider", "desensitize-provider", "custom-filter-handler", "over-time-sql-handler",
			"dialect-ddl-generator", "dynamic-cache-fetch", "dynamic-fecth-cache-manager",
			"distribute-id-generator-class", "mongo-query-class", "json-provider" };

	/**
	 * 缓存翻译配置的约定位置(与 sqltoy 默认 translateConfig 一致),任何模式下均登记进镜像
	 */
	private static final String[] DEFAULT_TRANSLATE_LOCATIONS = { "sqltoy-translate.xml", "translates/**",
			"sqltoy/**" };

	/**
	 * 内置主键生成器实现类(实体 @Id 以别名引用时运行期按类名实例化);与 spring-starter 登记器同口径
	 */
	private static final String[] BUILT_IN_ID_GENERATORS = { "org.sagacity.sqltoy.plugins.id.impl.DefaultIdGenerator",
			"org.sagacity.sqltoy.plugins.id.impl.NanoTimeIdGenerator",
			"org.sagacity.sqltoy.plugins.id.impl.RedisIdGenerator",
			"org.sagacity.sqltoy.plugins.id.impl.SnowflakeIdGenerator",
			"org.sagacity.sqltoy.plugins.id.impl.ULIDGenerator", "org.sagacity.sqltoy.plugins.id.impl.UUIDGenerator" };

	/**
	 * 内置 JsonProvider 候选 {marker 类, 实现类}(顺序即 core 运行期探测优先级)
	 */
	private static final String[][] JSON_PROVIDER_CANDIDATES = {
			{ "com.alibaba.fastjson2.JSON", "org.sagacity.sqltoy.plugins.json.FastjsonJsonProvider" },
			{ "tools.jackson.databind.ObjectMapper", "org.sagacity.sqltoy.plugins.json.Jackson3JsonProvider" },
			{ "com.fasterxml.jackson.databind.ObjectMapper",
					"org.sagacity.sqltoy.plugins.json.Jackson2JsonProvider" } };

	/**
	 * Caffeine native 反射清单(与 GraalVM reachability 元数据仓库 caffeine 条目同口径,Spring Boot
	 * native 经该仓库自动登记,Quarkus 不启用仓库故由扩展自行登记):LocalCacheFactory 运行期按配置 Class.forName
	 * 加载预生成缓存类(SSMSW 等),计数器/队列经 Unsafe.objectFieldOffset 反射取字段偏移,缺失则 native 运行期
	 * ClassNotFoundException/字段偏移失败。按 caffeine 在 classpath 条件登记,版本差异缺失类由
	 * addLoadable 跳过
	 */
	private static final String[] CAFFEINE_NATIVE_CLASSES = {
			"com.github.benmanes.caffeine.cache.BBHeader$ReadAndWriteCounterRef",
			"com.github.benmanes.caffeine.cache.BBHeader$ReadCounterRef",
			"com.github.benmanes.caffeine.cache.BLCHeader$DrainStatusRef",
			"com.github.benmanes.caffeine.cache.BaseMpscLinkedArrayQueueColdProducerFields",
			"com.github.benmanes.caffeine.cache.BaseMpscLinkedArrayQueueConsumerFields",
			"com.github.benmanes.caffeine.cache.BaseMpscLinkedArrayQueueProducerFields",
			"com.github.benmanes.caffeine.cache.BoundedLocalCache", "com.github.benmanes.caffeine.cache.CacheLoader",
			"com.github.benmanes.caffeine.cache.FS", "com.github.benmanes.caffeine.cache.FW",
			"com.github.benmanes.caffeine.cache.PD", "com.github.benmanes.caffeine.cache.PS",
			"com.github.benmanes.caffeine.cache.PSA", "com.github.benmanes.caffeine.cache.PSMS",
			"com.github.benmanes.caffeine.cache.PSMW", "com.github.benmanes.caffeine.cache.PSR",
			"com.github.benmanes.caffeine.cache.PSRMS", "com.github.benmanes.caffeine.cache.PSW",
			"com.github.benmanes.caffeine.cache.PSWMS", "com.github.benmanes.caffeine.cache.PSWMW",
			"com.github.benmanes.caffeine.cache.PW", "com.github.benmanes.caffeine.cache.SI",
			"com.github.benmanes.caffeine.cache.SSA", "com.github.benmanes.caffeine.cache.SSMS",
			"com.github.benmanes.caffeine.cache.SSMSR", "com.github.benmanes.caffeine.cache.SSMSW",
			"com.github.benmanes.caffeine.cache.SSMW", "com.github.benmanes.caffeine.cache.SSSMS",
			"com.github.benmanes.caffeine.cache.SSSMSW", "com.github.benmanes.caffeine.cache.SSSMWW",
			"com.github.benmanes.caffeine.cache.SSW", "com.github.benmanes.caffeine.cache.StripedBuffer",
			"com.github.benmanes.caffeine.cache.UnboundedLocalCache", "com.github.benmanes.caffeine.cache.WI",
			"com.github.benmanes.caffeine.cache.WS" };

	@BuildStep
	SqlToyNativeResourcesBuildItem collectResources(ApplicationArchivesBuildItem applicationArchives) {
		SqlToyResourceExpansion expansion = new SqlToyResourceExpansion(applicationArchives);
		List<String> sqlXml = expansion.expandSqlXmlResources(
				SqlToyBuildTimeSettings.value("sql-resources-dir").orElse(null),
				SqlToyBuildTimeSettings.list("sql-resources"));
		List<String> translate = expansion
				.expandTranslateConfigResources(SqlToyBuildTimeSettings.value("translate-config").orElse(null));
		LOGGER.info("sqltoy: {} sql.xml files and {} translate config files resolved at build time", sqlXml.size(),
				translate.size());
		return new SqlToyNativeResourcesBuildItem(sqlXml, translate);
	}

	@BuildStep
	void registerNativeResources(SqlToyNativeResourcesBuildItem resources,
			BuildProducer<NativeImageResourceBuildItem> nativeResources,
			BuildProducer<NativeImageResourcePatternsBuildItem> patterns) {
		patterns.produce(
				NativeImageResourcePatternsBuildItem.builder().includeGlobs(DEFAULT_TRANSLATE_LOCATIONS).build());
		List<String> explicit = new ArrayList<>(resources.getSqlXmlResources());
		explicit.addAll(resources.getTranslateConfigResources());
		// 字段加解密密钥:以 classpath: 形式配置时是 classpath 资源(其余形态为密钥内容或文件系统路径);
		// core 解析该配置时对前缀大小写不敏感并忽略起始"/",此处按同一口径归一,避免 native 下资源名对不上
		for (String key : new String[] { "secure-public-key", "secure-private-key" }) {
			SqlToyBuildTimeSettings.value(key).ifPresent(value -> {
				String resource = toClasspathResource(value);
				if (resource != null) {
					explicit.add(resource);
				}
			});
		}
		if (!explicit.isEmpty()) {
			// update 2026-12-06 登记项是 glob 模式:真实资源名里的 ? [ ] { } 是 Graal 的 glob 元字符,
			// 未转义会被判非法模式导致 native 构建失败;* 由 Quarkus 统一转义,此处不重复处理
			List<String> globs = new ArrayList<>(explicit.size());
			for (String resource : explicit) {
				globs.add(escapeResourceGlob(resource));
			}
			nativeResources.produce(new NativeImageResourceBuildItem(globs));
		}
	}

	/**
	 * core 中需推迟到运行期初始化的类(native-only,JVM 模式忽略,零功能影响):
	 * NumberUtil/StandardUUIDv7Generator 持有静态 SecureRandom,构建期初始化会把 Random 实例固化进镜像堆
	 * (种子不变,GraalVM 禁止);TranslateEhcacheManager/ULIDGenerator 硬引用 optional 的
	 * ehcache/ulid-creator, 推迟到运行期初始化避免未引入相应依赖的应用构建期初始化失败
	 */
	@BuildStep
	void runtimeInitCoreClasses(BuildProducer<RuntimeInitializedClassBuildItem> runtimeInit) {
		for (String className : new String[] { "org.sagacity.sqltoy.utils.NumberUtil",
				"org.sagacity.sqltoy.utils.StandardUUIDv7Generator",
				"org.sagacity.sqltoy.translate.cache.impl.TranslateEhcacheManager",
				"org.sagacity.sqltoy.plugins.id.impl.ULIDGenerator" }) {
			runtimeInit.produce(new RuntimeInitializedClassBuildItem(className));
		}
	}

	/**
	 * sqltoy 含大量 optional 集成(elastic/httpclient5、各 JDBC 驱动的扩展类型、ehcache/ulid
	 * 等),core 的 结果集/参数/方言处理对这些驱动类型有硬引用。Quarkus 默认 --link-at-build-time 会在构建期强制链接
	 * 所有可达类,未引入相应 optional 依赖的应用即构建失败。产出本构建项让 Quarkus 改用运行期链接 (跳过
	 * --link-at-build-time,与 Spring Boot native 的 --future-defaults 同效),缺失的
	 * optional 类 推迟到真正使用时才加载——用到才加依赖,无需解耦 core
	 */
	@BuildStep
	NativeImageAllowIncompleteClasspathBuildItem allowIncompleteClasspath() {
		return new NativeImageAllowIncompleteClasspathBuildItem(SqlToyProcessor.FEATURE_SQLTOY);
	}

	@BuildStep
	void registerReflection(SqlToyEntityBuildItem entities, SqlToyBuildTimeConfig buildTimeConfig,
			CombinedIndexBuildItem combinedIndex, CurateOutcomeBuildItem curateOutcome,
			BuildProducer<ReflectiveClassBuildItem> reflection) {
		LinkedHashSet<String> full = new LinkedHashSet<>(entities.allReflectiveTypes());
		addLoadable(full, entities.getIdGeneratorClassNames());
		addLoadable(full, List.of(XML_MODEL_CLASSES));
		// 条件集成类:按"应用运行期 classpath"判定,而非增强期 TCCL——后者含 Quarkus 自身构建工具链的
		// jackson 等类,会误登记应用并不具备的 JsonProvider 致 native 链接失败。用应用档案构建独立类加载器:
		// 既不依赖 Jandex 索引(避免未索引依赖漏报),也隔离构建工具类(避免误报)
		try (URLClassLoader appClassLoader = applicationClassLoader(curateOutcome)) {
			// 内置主键生成器:ULIDGenerator 硬引用 optional 的 ulid-creator,缺失时登记会致 native 解析失败,
			// 按应用 classpath 条件登记;其余生成器无 optional 硬引用,恒登记
			for (String generator : BUILT_IN_ID_GENERATORS) {
				if ("org.sagacity.sqltoy.plugins.id.impl.ULIDGenerator".equals(generator)
						&& !present(appClassLoader, "com.github.f4b6a3.ulid.UlidCreator")) {
					continue;
				}
				addLoadable(full, List.of(generator));
			}
			// 默认 ehcache 翻译管理器硬引用 optional 的 ehcache,仅在依赖具备时登记
			if (present(appClassLoader, "org.ehcache.CacheManager")) {
				addLoadable(full, List.of("org.sagacity.sqltoy.translate.cache.impl.TranslateEhcacheManager"));
			}
			// 集成实现类与其 marker 类一并登记:producer/core 在运行期经 Class.forName(marker) 判定是否
			// 改用扩展实现(isPresent/JsonProviders.present),native 下非常量 Class.forName 须反射登记,
			// 仅登记实现类而漏 marker 会致运行期探测恒 false、回落 core 默认 spring 实现而加载失败
			if (present(appClassLoader, "com.github.benmanes.caffeine.cache.Caffeine")) {
				addLoadable(full, List.of("com.github.benmanes.caffeine.cache.Caffeine",
						QuarkusTranslateCaffeineManager.class.getName()));
				addLoadable(full, List.of(CAFFEINE_NATIVE_CLASSES));
			}
			if (present(appClassLoader, "io.lettuce.core.RedisClient")) {
				addLoadable(full, List.of("io.lettuce.core.RedisClient",
						"org.sagacity.sqltoy.quarkus.QuarkusLettuceRedisIdGenerator"));
			}
			if (present(appClassLoader, "com.mongodb.client.MongoClient")) {
				addLoadable(full,
						List.of("com.mongodb.client.MongoClient", "org.sagacity.sqltoy.quarkus.QuarkusMongoQuery"));
			}
			// 内置 JsonProvider:marker 与实现均登记(支持运行期切换与探测降级,运行期按 marker 探测)
			for (String[] candidate : JSON_PROVIDER_CANDIDATES) {
				if (present(appClassLoader, candidate[0])) {
					addLoadable(full, List.of(candidate[0], candidate[1]));
				}
			}
			for (String driverClass : EXT_TYPE_DRIVER_CLASSES) {
				if (present(appClassLoader, driverClass)) {
					full.add(driverClass);
				}
			}
		} catch (Exception e) {
			LOGGER.warn("sqltoy: failed to probe application classpath for conditional integration classes", e);
		}
		addConfiguredExtensionClasses(full, collectNamedBeans(combinedIndex));
		// native 专项:非实体的 resultType DTO/VO 等按类名/按包登记
		addLoadable(full, buildTimeConfig.nativeReflectionClasses().orElse(List.of()));
		for (String pattern : buildTimeConfig.nativeReflectionPackages().orElse(List.of())) {
			try {
				for (Class<?> clazz : EntityScanner.scanClasses(pattern.trim(), true, "UTF-8")) {
					full.add(clazz.getName());
				}
			} catch (Exception e) {
				LOGGER.warn("sqltoy: native reflection package scan failed for [{}], classes may be incomplete!",
						pattern, e);
			}
		}
		// lambda 序列化镜像
		reflection.produce(ReflectiveClassBuildItem.builder(SERIALIZATION_CLASSES).serialization()
				.reason(REFLECTION_REASON).build());
		reflection.produce(ReflectiveClassBuildItem.builder(full).constructors().methods().fields()
				.reason(REFLECTION_REASON).build());
		LOGGER.info("sqltoy: {} classes registered for reflection", full.size());
	}

	/**
	 * 为按类名配置的扩展点登记反射:值为类名(含 ".")才登记,bean 名称形式由 CDI 容器保障; 构建期索引中 @Named 声明的名称视为 bean
	 * 名称跳过(含点的 bean 名不再误判为类名产生告警)
	 */
	private static void addConfiguredExtensionClasses(LinkedHashSet<String> out, Set<String> namedBeans) {
		for (String key : EXTENSION_CLASS_KEYS) {
			SqlToyBuildTimeSettings.value(key).filter(value -> !namedBeans.contains(value))
					.filter(SqlToyNativeProcessor::looksLikeClassName)
					.ifPresent(className -> addLoadable(out, List.of(className)));
		}
		for (String interceptor : SqlToyBuildTimeSettings.list("sql-interceptors")) {
			if (!namedBeans.contains(interceptor) && looksLikeClassName(interceptor)) {
				addLoadable(out, List.of(interceptor));
			}
		}
		// sqlFormater 支持简化别名,展开逻辑与 SqlToyContextProducer 保持一致
		SqlToyBuildTimeSettings.value("sql-formater").ifPresent(formater -> {
			if (formater.equalsIgnoreCase("default") || formater.equalsIgnoreCase("defaultFormater")
					|| formater.equalsIgnoreCase("defaultSqlFormater")) {
				addLoadable(out, List.of("org.sagacity.sqltoy.plugins.formater.impl.DefaultSqlFormater"));
			} else if (!namedBeans.contains(formater) && looksLikeClassName(formater)) {
				addLoadable(out, List.of(formater));
			}
		});
		// functionConverts:经与运行期同语义的解析(含 default 展开)得到将被 Class.forName 实例化的类名清单
		List<String> functionConverts = SqlToyBuildTimeSettings.list("function-converts");
		// close 是关闭函数转换的别名而非类名(运行期口径见 SqlToyContextProducer.normalizeFunctionConverts):
		// 交由解析会被当作类名加载失败,每次构建误告警 class [close] can not be loaded
		boolean closeOnly = functionConverts.size() == 1 && "close".equalsIgnoreCase(functionConverts.get(0).trim());
		if (!functionConverts.isEmpty() && !closeOnly) {
			addLoadable(out, FunctionUtils.resolveFunctionClassNames(functionConverts));
		}
	}

	/**
	 * 收集构建期索引中 @Named 声明的 bean 名称(类/生产者方法/字段均覆盖)
	 */
	private static Set<String> collectNamedBeans(CombinedIndexBuildItem combinedIndex) {
		Set<String> namedBeans = new HashSet<>();
		for (AnnotationInstance named : combinedIndex.getComputingIndex().getAnnotations(NAMED)) {
			AnnotationValue value = named.value();
			if (value != null && !value.asString().isBlank()) {
				namedBeans.add(value.asString());
			}
		}
		return namedBeans;
	}

	/**
	 * 以应用运行期依赖模型构建独立类加载器:仅含应用自身与其运行期/测试依赖,parent 取平台类加载器 (只暴露 JDK
	 * 平台类),从而隔离增强期类加载器里的 Quarkus 构建工具类(如 jackson),避免条件装配误判; 不依赖 Jandex
	 * 索引,未索引的可选依赖(lettuce/caffeine 等)也能正确探测
	 */
	private static URLClassLoader applicationClassLoader(CurateOutcomeBuildItem curateOutcome) {
		ApplicationModel model = curateOutcome.getApplicationModel();
		List<URL> urls = new ArrayList<>();
		addResolvedPaths(urls, model.getAppArtifact().getResolvedPaths());
		for (ResolvedDependency dependency : model.getDependencies()) {
			addResolvedPaths(urls, dependency.getResolvedPaths());
		}
		return new URLClassLoader(urls.toArray(new URL[0]), ClassLoader.getPlatformClassLoader());
	}

	private static void addResolvedPaths(List<URL> urls, PathCollection paths) {
		for (Path path : paths) {
			try {
				urls.add(path.toUri().toURL());
			} catch (Exception e) {
				LOGGER.debug("sqltoy: skip application classpath entry [{}]", path);
			}
		}
	}

	private static boolean present(ClassLoader loader, String className) {
		try {
			Class.forName(className, false, loader);
			return true;
		} catch (Throwable e) {
			return false;
		}
	}

	/**
	 * classpath: 前缀配置值归一为镜像资源名:前缀大小写不敏感、去掉前缀与可能的起始"/"(与 core 的 FileUtil 解析口径一致);非
	 * classpath: 形态返回 null(值为密钥内容或文件系统路径,不登记镜像资源)
	 */
	static String toClasspathResource(String value) {
		String trimmed = value.trim();
		if (!trimmed.toLowerCase(Locale.ROOT).startsWith("classpath:")) {
			return null;
		}
		String resource = trimmed.substring("classpath:".length()).trim();
		while (resource.startsWith("/")) {
			resource = resource.substring(1);
		}
		return resource.isEmpty() ? null : resource;
	}

	/**
	 * 资源名转只命中自身的 glob 字面模式:Graal 把 ? [ ] { } 视为 glob 元字符,未转义直接判非法模式 (native 构建报
	 * invalid glob patterns),须加 \ 转义;* 由 Quarkus 的 NativeImageResourceConfigStep
	 * 统一转义,此处不处理以免双重转义。转义只作用于镜像登记,运行期加载用的是未转义的真实资源名
	 * 
	 * @param resource 真实 classpath 资源名
	 * @return 只命中该资源名的 glob 模式
	 */
	static String escapeResourceGlob(String resource) {
		StringBuilder glob = new StringBuilder(resource.length() + 8);
		for (int i = 0; i < resource.length(); i++) {
			char c = resource.charAt(i);
			if (c == '?' || c == '[' || c == ']' || c == '{' || c == '}') {
				glob.append('\\');
			}
			glob.append(c);
		}
		return glob.toString();
	}

	private static boolean looksLikeClassName(String value) {
		return value.indexOf('.') > 0;
	}

	/**
	 * 仅登记增强期可加载的类:不可加载的类若进入反射配置会导致 native 构建失败,跳过并告警
	 */
	private static void addLoadable(LinkedHashSet<String> out, List<String> classNames) {
		for (String className : classNames) {
			if (className == null || className.isBlank()) {
				continue;
			}
			if (SqlToyProcessor.isClassPresent(className.trim())) {
				out.add(className.trim());
			} else {
				LOGGER.warn("sqltoy: class [{}] can not be loaded at build time, its reflection is not registered!",
						className);
			}
		}
	}
}
