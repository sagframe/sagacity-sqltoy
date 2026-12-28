package org.sagacity.sqltoy.integration.aot;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.sagacity.sqltoy.config.EntityManager;
import org.sagacity.sqltoy.config.EntityScanner;
import org.sagacity.sqltoy.config.annotation.OneToMany;
import org.sagacity.sqltoy.config.annotation.OneToOne;
import org.sagacity.sqltoy.configure.SqlToyContextProperties;
import org.sagacity.sqltoy.configure.SqltoyAutoConfiguration;
import org.sagacity.sqltoy.plugins.EntityResultSetProxy;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aot.generate.GeneratedFiles;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.ResourceHints;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.TypeReference;
import org.springframework.beans.factory.aot.BeanFactoryInitializationAotContribution;
import org.springframework.beans.factory.aot.BeanFactoryInitializationAotProcessor;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.Environment;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.core.io.support.ResourcePatternResolver;

/**
 * Spring AOT 处理器：构建期注册 sqltoy 运行所需的反射与资源 hints，保障 GraalVM Native Image 下 ORM 可用
 * <p>
 * update 2026-10-18 重写(6.0.8)：AOT 构建(refreshForAotProcessing)期间容器不注册
 * BeanPostProcessor、 不预实例化单例，此阶段 getBean 得到的 @ConfigurationProperties bean
 * 是未绑定的空实例，SqlToyContext 也会以空配置被初始化——原先依赖 getAllEntities() 快照的实现因此注册不到任何实体
 * hints。 现改为从 Environment(prepareBeanFactory 阶段已注册为单例)直接绑定配置，并按配置扫描实体： 1.实体反射
 * hints(与 EntityManager.initialize 的启动扫描语义一致;实体为即用即加载，native 场景必须 配置
 * spring.sqltoy.packagesToScan 或 annotatedClasses)； 2.按配置动态注册 sql
 * 文件、缓存翻译配置、加解密密钥的 classpath 资源 pattern(SqltoyRuntimeHintsRegistrar 内置的固定
 * pattern 只覆盖 sqltoy/**、translates/** 等约定目录，而 native 运行期 sql 文件按资源列表加载，
 * 文件必须先进镜像)； 3.为按类名配置的扩展类注册反射
 * hints(unifyFieldsHandler、typeHandler、sqlInterceptors 等运行期经 Class.forName
 * 反射实例化，约定同 SqltoyAutoConfiguration:含"."视为类名，否则为 bean 名称由 Spring AOT 覆盖)；
 * 4.条件注册运行期反射实例化的集成实现类(caffeine 翻译缓存管理器、mongo 查询、redis 分布式 ID)，
 * 并按与运行期相同的解析路径注册实际生效的 JsonProvider 实现类。
 *
 * @author limliu
 * @since 5.6
 */
class SqltoyBeanFactoryInitializationAotProcessor implements BeanFactoryInitializationAotProcessor {
	private static final Logger logger = LoggerFactory.getLogger(SqltoyBeanFactoryInitializationAotProcessor.class);

	/** 与 SqltoyAutoConfiguration.strSplitTrim 保持一致:多目录配置支持中英文逗号、分号分隔 */
	private static final String DIR_SPLIT_REGEX = "[,;，；]";

	/**
	 * 扩展类型(json/jsonb/vector/geometry等)经反射访问的驱动专属类,仅在对应驱动位于classpath时注册:
	 * PG系PGobject同构类5个(写路径DataSourceUtils.resolvePGobjectHolder按URL scheme反射构造+读路径
	 * ResultUtils.extObjectPgType反射getType,PGobject不能跨驱动setObject故每驱动一个同构类):
	 * postgresql及stardb等PG系兜底/opengauss与mogdb/vastbase/gaussdb/kingbase(KBobject小写o);
	 * mssql-jdbc的Geometry(parse/serialize/deserialize/STAsText句柄)与13.x的Vector;
	 * oracle的OracleTypes类型常量与SDO几何四元组构造类4个(ArrayDescriptor/ARRAY/StructDescriptor/STRUCT)。
	 * 无需注册:oracle.sql.TIMESTAMP(BeanUtil直接强转调用timestampValue/dateValue)、
	 * oracle与mssql的vector/json对象(按类名识别后走toString)、JTS(静态引用可达)、
	 * postgis-jdbc的PGgeometry(JtsGeometryCodec全程instanceof/toString无反射)
	 */
	private static final String[] EXT_TYPE_DRIVER_CLASSES = { "org.postgresql.util.PGobject",
			"org.opengauss.util.PGobject", "cn.com.vastbase.util.PGobject", "com.huawei.gaussdb.jdbc.util.PGobject",
			"com.kingbase8.util.KBobject", "com.microsoft.sqlserver.jdbc.Geometry", "microsoft.sql.Vector",
			"microsoft.sql.Vector$VectorDimensionType", "oracle.jdbc.OracleTypes",
			// OracleSdoUtil.createHandles 经 Class.forName + getDeclaredConstructors 构造 SDO
			// 几何四元组,
			// 漏登记则 native 下 available=false 静默回退 setString,报 ORA-00932 类型不匹配
			"oracle.sql.ArrayDescriptor", "oracle.sql.ARRAY", "oracle.sql.StructDescriptor", "oracle.sql.STRUCT" };

	@Override
	public BeanFactoryInitializationAotContribution processAheadOfTime(ConfigurableListableBeanFactory beanFactory) {
		return (context, code) -> {
			RuntimeHints hints = context.getRuntimeHints();
			SqlToyContextProperties properties = bindProperties(beanFactory);
			Set<String> entityNames = registerEntities(hints, properties);
			// native 运行期类路径扫描失效:把构建期发现的实体类名写入资源,运行期按名加载(已登记反射),
			// 桥接方式与 Quarkus 扩展的构建期实体清单一致
			if (!entityNames.isEmpty()) {
				context.getGeneratedFiles().addResourceFile(SqlToyContextProperties.NATIVE_ENTITY_CLASSES_RESOURCE,
						String.join("\n", entityNames));
				hints.resources().registerPattern(SqlToyContextProperties.NATIVE_ENTITY_CLASSES_RESOURCE);
			}
			registerNativeReflectionClasses(hints, properties);
			registerNativeReflectionPackages(hints, properties);
			registerNativeEntityProxies(hints, context.getGeneratedFiles(), properties);
			registerConfiguredResources(hints.resources(), properties);
			bakeNativeResourceLists(hints, context.getGeneratedFiles(), properties, beanFactory);
			registerExtensionClasses(hints, properties);
			registerIntegrationClasses(hints, properties);
			registerJsonProvider(hints, properties);
		};
	}

	/**
	 * AOT 构建期 @ConfigurationProperties bean 不会被容器绑定,直接从 Environment 绑定(与运行期绑定结果一致)
	 */
	private SqlToyContextProperties bindProperties(ConfigurableListableBeanFactory beanFactory) {
		Environment environment = beanFactory.getBeanProvider(Environment.class).getIfAvailable();
		if (environment == null) {
			return new SqlToyContextProperties();
		}
		return Binder.get(environment).bind("spring.sqltoy", SqlToyContextProperties.class)
				.orElseGet(SqlToyContextProperties::new);
	}

	/**
	 * 实体反射 hints:与 EntityManager.initialize 的扫描语义一致;实体为即用即加载， native 场景需配置
	 * spring.sqltoy.packagesToScan(或 annotatedClasses)供构建期扫描
	 */
	private Set<String> registerEntities(RuntimeHints hints, SqlToyContextProperties properties) {
		Set<Class<?>> entities = new LinkedHashSet<>();
		if (properties.getPackagesToScan() != null) {
			for (String pkg : properties.getPackagesToScan()) {
				if (StringUtil.isBlank(pkg)) {
					continue;
				}
				try {
					List<Class<?>> scanned = EntityScanner.scanEntityClasses(pkg.trim(), true, "UTF-8");
					if (scanned != null) {
						entities.addAll(scanned);
					}
				} catch (Throwable e) {
					logger.warn("sqltoy aot: entity scan failed for package [{}], entities may be incomplete!", pkg, e);
				}
			}
		}
		if (properties.getAnnotatedClasses() != null) {
			for (String className : properties.getAnnotatedClasses()) {
				if (StringUtil.isBlank(className)) {
					continue;
				}
				try {
					Class<?> entityClass = Class.forName(className.trim());
					if (EntityScanner.isSqlToyEntity(entityClass)) {
						entities.add(entityClass);
					}
				} catch (Throwable e) {
					logger.warn("sqltoy aot: annotated class [{}] can not be loaded!", className);
				}
			}
		}
		for (Class<?> entityClass : entities) {
			hints.reflection().registerType(entityClass, MemberCategory.values());
			// 父类链与级联属性类型同样经反射读写,native 需逐类登记(否则继承字段静默丢失、级联加载失败)
			registerEntityHierarchy(hints, entityClass);
			// update 2026-10-20 @Id(generator/strategy) 为运行期 Class.forName 实例化,
			// 自定义生成器类(如 com.x.CustomIdGenerator)不注册则 native 启动/首次写入失败
			for (String generatorClass : EntityManager.getIdGeneratorClassNames(entityClass)) {
				registerClassByName(hints, generatorClass);
			}
		}
		Set<String> names = new LinkedHashSet<>();
		for (Class<?> entityClass : entities) {
			names.add(entityClass.getName());
		}
		return names;
	}

	/**
	 * 登记实体的父类链与 @OneToOne/@OneToMany 级联属性类型(与 Quarkus deployment 实体收集同口径): sqltoy
	 * 解析实体沿父类链反射读写字段、级联加载反射读写目标类型,native 下未登记则继承字段静默丢失
	 */
	private void registerEntityHierarchy(RuntimeHints hints, Class<?> entityClass) {
		Class<?> superClass = entityClass.getSuperclass();
		while (superClass != null && superClass != Object.class) {
			hints.reflection().registerType(superClass, MemberCategory.values());
			superClass = superClass.getSuperclass();
		}
		collectCascadeTypes(hints, entityClass, new HashSet<>());
	}

	private void collectCascadeTypes(RuntimeHints hints, Class<?> clazz, Set<Class<?>> visited) {
		Class<?> current = clazz;
		while (current != null && current != Object.class) {
			for (Field field : current.getDeclaredFields()) {
				if (!field.isAnnotationPresent(OneToOne.class) && !field.isAnnotationPresent(OneToMany.class)) {
					continue;
				}
				Class<?> target = cascadeTargetType(field);
				if (target != null && visited.add(target)) {
					hints.reflection().registerType(target, MemberCategory.values());
					Class<?> targetSuper = target.getSuperclass();
					while (targetSuper != null && targetSuper != Object.class) {
						hints.reflection().registerType(targetSuper, MemberCategory.values());
						targetSuper = targetSuper.getSuperclass();
					}
					// 级联子表实体可能不在构建期扫描集内,其 @Id 自定义生成器同样运行期按名实例化,漏登记则 native 首次写入失败
					for (String generatorClass : EntityManager.getIdGeneratorClassNames(target)) {
						registerClassByName(hints, generatorClass);
					}
					collectCascadeTypes(hints, target, visited);
				}
			}
			current = current.getSuperclass();
		}
	}

	/**
	 * 级联属性目标类型:集合取元素泛型,普通类型取自身;java 标准库类型不作为级联目标
	 */
	private Class<?> cascadeTargetType(Field field) {
		Class<?> type = field.getType();
		if (Collection.class.isAssignableFrom(type)) {
			Type generic = field.getGenericType();
			if (!(generic instanceof ParameterizedType parameterized)) {
				return null;
			}
			Type[] args = parameterized.getActualTypeArguments();
			if (args.length != 1 || !(args[0] instanceof Class<?> element)) {
				return null;
			}
			type = element;
		}
		String name = type.getName();
		if (name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jakarta.")) {
			return null;
		}
		return type;
	}

	/**
	 * 非 @Entity 的反射类:resultType DTO/VO、SQL按名引用的类等,由应用按全限定类名人工登记; 逐个注册
	 * MemberCategory.values(),避免 native 运行期反射字段/方法时
	 * MissingReflectionRegistrationError
	 */
	private void registerNativeReflectionClasses(RuntimeHints hints, SqlToyContextProperties properties) {
		if (properties.getNativeReflectionClasses() == null) {
			return;
		}
		for (String className : properties.getNativeReflectionClasses()) {
			if (StringUtil.isBlank(className)) {
				continue;
			}
			registerClassByName(hints, className.trim());
		}
	}

	/**
	 * 非 @Entity 的反射类包路径:VO/DTO 较多时按包批量扫描,包下全部类注册 MemberCategory.values(),避免 native
	 * 运行期反射字段/方法时 MissingReflectionRegistrationError
	 */
	private void registerNativeReflectionPackages(RuntimeHints hints, SqlToyContextProperties properties) {
		if (properties.getNativeReflectionPackages() == null) {
			return;
		}
		for (String pkg : properties.getNativeReflectionPackages()) {
			if (StringUtil.isBlank(pkg)) {
				continue;
			}
			try {
				List<Class<?>> classes = EntityScanner.scanClasses(pkg.trim(), true, "UTF-8");
				if (classes != null) {
					for (Class<?> clazz : classes) {
						hints.reflection().registerType(clazz, MemberCategory.values());
					}
				}
			} catch (Throwable e) {
				logger.warn("sqltoy aot: native reflection package scan failed for [{}], classes may be incomplete!",
						pkg, e);
			}
		}
	}

	/**
	 * native-entity-proxies:为使用 updateSaveFetch(EntityUpdateCallback) 的实体在构建期预生成
	 * EntityResultSetProxy 子类,写入镜像并注册反射;运行期 EntityResultSetProxy 直接按类名加载, 不再做
	 * ByteBuddy 动态类生成
	 */
	private void registerNativeEntityProxies(RuntimeHints hints, GeneratedFiles code,
			SqlToyContextProperties properties) {
		if (properties.getNativeEntityProxies() == null || code == null) {
			return;
		}
		if (!present("net.bytebuddy.ByteBuddy")) {
			logger.warn("sqltoy aot: native-entity-proxies is configured but ByteBuddy is not on the build classpath; "
					+ "add net.bytebuddy:byte-buddy if updateSaveFetch(EntityUpdateCallback) is used, "
					+ "otherwise no entity proxy will be generated");
			return;
		}
		for (String className : properties.getNativeEntityProxies()) {
			if (StringUtil.isBlank(className)) {
				continue;
			}
			try {
				Class<?> entityClass = Class.forName(className.trim());
				Map<String, byte[]> proxyTypes = EntityResultSetProxy.buildProxyTypes(entityClass);
				for (Map.Entry<String, byte[]> entry : proxyTypes.entrySet()) {
					String proxyName = entry.getKey();
					byte[] proxyBytes = entry.getValue();
					String path = proxyName.replace('.', '/') + ".class";
					code.addClassFile(path, () -> new ByteArrayInputStream(proxyBytes));
					hints.reflection().registerType(TypeReference.of(proxyName), MemberCategory.values());
				}
			} catch (Throwable e) {
				logger.warn("sqltoy aot: failed to generate EntityResultSetProxy for [{}], native updateSaveFetch "
						+ "callback for this entity will not work; check final/constructor/byte-buddy dependency!",
						className, e);
			}
		}
	}

	/**
	 * 构建期把 sql 与翻译配置展开成具体 classpath 资源名清单并烤成资源:native 运行期直接读清单, 不再依赖 Spring
	 * resolver 枚举目录。GraalVM 各版本给运行期的 resource: URL 形态不同 (CE 25.0.5.1 为
	 * resource:/N!/path 且百分号编码、Oracle 25.0.4 为 resource:/path), Spring 的 jar
	 * 根判定在前者下会漏掉依赖 jar 中的 sql 资源;构建期在 JVM 上枚举可绕开该差异
	 */
	private void bakeNativeResourceLists(RuntimeHints hints, GeneratedFiles files, SqlToyContextProperties properties,
			ConfigurableListableBeanFactory beanFactory) {
		ClassLoader classLoader = beanFactory.getBeanClassLoader();
		PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver(classLoader);
		List<String> sqlNames = new ArrayList<>();
		if (StringUtil.isNotBlank(properties.getSqlResourcesDir())) {
			for (String dir : properties.getSqlResourcesDir().split(DIR_SPLIT_REGEX)) {
				sqlNames.addAll(expandToClasspathNames(resolver, classLoader, dir, ".sql.xml"));
			}
		}
		List<String> translateNames = new ArrayList<>();
		if (StringUtil.isNotBlank(properties.getTranslateConfig())) {
			for (String item : properties.getTranslateConfig().split(DIR_SPLIT_REGEX)) {
				translateNames.addAll(expandToClasspathNames(resolver, classLoader, item, ".xml"));
			}
		}
		if (!sqlNames.isEmpty()) {
			files.addResourceFile(SqlToyContextProperties.NATIVE_SQL_RESOURCES_RESOURCE, String.join("\n", sqlNames));
			hints.resources().registerPattern(SqlToyContextProperties.NATIVE_SQL_RESOURCES_RESOURCE);
		}
		if (!translateNames.isEmpty()) {
			files.addResourceFile(SqlToyContextProperties.NATIVE_TRANSLATE_RESOURCES_RESOURCE,
					String.join("\n", translateNames));
			hints.resources().registerPattern(SqlToyContextProperties.NATIVE_TRANSLATE_RESOURCES_RESOURCE);
		}
	}

	/**
	 * 构建期展开单个配置路径为 classpath 相对资源名(native 镜像内资源名是 classpath 相对名,不是绝对文件路径):
	 * 具体文件直接用配置名;jar 资源取 entry 名;classes 目录资源对该目录的 file 形态根做 relativize
	 */
	private List<String> expandToClasspathNames(PathMatchingResourcePatternResolver resolver, ClassLoader classLoader,
			String dir, String literalSuffix) {
		List<String> names = new ArrayList<>();
		String trimmed = dir.trim();
		if (trimmed.isEmpty()) {
			return names;
		}
		String relative = SqltoyAutoConfiguration.stripClasspathPrefix(trimmed);
		String location = trimmed.replaceFirst("classpath:", ResourcePatternResolver.CLASSPATH_ALL_URL_PREFIX);
		boolean concrete = relative.toLowerCase(Locale.ROOT).endsWith(literalSuffix);
		try {
			if (concrete && relative.indexOf('*') < 0) {
				int found = resolver.getResources(location).length;
				for (int i = 0; i < found; i++) {
					names.add(relative);
				}
				return names;
			}
			// 通配前缀(第一个 * 之前的部分)既是枚举根,也是还原相对名时的前缀
			int star = relative.indexOf('*');
			String prefix = star < 0 ? relative : relative.substring(0, star);
			while (prefix.endsWith("/")) {
				prefix = prefix.substring(0, prefix.length() - 1);
			}
			String base = prefix.endsWith("/") ? prefix : prefix + "/";
			// 保留用户配置的完整 pattern:通配符之后的路径段不能丢,否则 xxx/*/deep 被放大成 xxx/**,
			// 会载入未配置的 sql、可能触发 sqlId 重复。补后缀规则与运行期 scanResources 一致,
			// xxx/** 同样递归匹配子目录,不得退化成只匹配一层
			String pattern = relative;
			if (!pattern.toLowerCase(Locale.ROOT).endsWith(literalSuffix)) {
				if (pattern.endsWith("/**/")) {
					pattern = pattern + "*" + literalSuffix;
				} else {
					pattern = pattern + (pattern.endsWith("/") ? "**/" : "/**/") + "*" + literalSuffix;
				}
			}
			List<File> fileRoots = new ArrayList<>();
			for (Resource root : resolver.getResources(ResourcePatternResolver.CLASSPATH_ALL_URL_PREFIX + base)) {
				if ("file".equals(root.getURL().getProtocol())) {
					fileRoots.add(new File(root.getURL().toURI()));
				}
			}
			for (Resource resource : resolver
					.getResources(ResourcePatternResolver.CLASSPATH_ALL_URL_PREFIX + pattern)) {
				URL url = resource.getURL();
				if ("jar".equals(url.getProtocol())) {
					names.add(SqltoyAutoConfiguration.jarEntryName(url.getFile(), classLoader));
					continue;
				}
				File file = new File(url.toURI());
				String filePath = file.getAbsolutePath();
				String name = null;
				for (File root : fileRoots) {
					String rootPath = root.getAbsolutePath();
					if (!rootPath.endsWith(File.separator)) {
						rootPath = rootPath + File.separator;
					}
					if (filePath.startsWith(rootPath)) {
						name = base + filePath.substring(rootPath.length()).replace('\\', '/');
						break;
					}
				}
				if (name == null) {
					logger.warn("sqltoy: resource [{}] is not under a classpath directory, skipped for native", file);
				} else {
					names.add(name);
				}
			}
		} catch (Exception e) {
			logger.warn("sqltoy: expand resources for native failed, dir=" + trimmed, e);
		}
		return names;
	}

	/**
	 * 按配置动态注册 classpath 资源 pattern:sql 文件目录、显式 sql 文件列表、缓存翻译配置、字段加解密密钥
	 */
	private void registerConfiguredResources(ResourceHints resources, SqlToyContextProperties properties) {
		if (StringUtil.isNotBlank(properties.getSqlResourcesDir())) {
			for (String dir : properties.getSqlResourcesDir().split(DIR_SPLIT_REGEX)) {
				// 与 core SqlResourceScanner 同口径:以 .sql.xml 结尾的是单文件,补 /** 会漏登记该文件
				registerClasspathResource(resources, dir, !dir.trim().toLowerCase(Locale.ROOT).endsWith(".sql.xml"));
			}
		}
		if (properties.getSqlResources() != null) {
			for (String sqlResource : properties.getSqlResources()) {
				registerClasspathResource(resources, sqlResource, false);
			}
		}
		if (StringUtil.isNotBlank(properties.getTranslateConfig())) {
			for (String item : properties.getTranslateConfig().split(DIR_SPLIT_REGEX)) {
				// 与 SqltoyAutoConfiguration 的翻译配置解析规则一致:.xml 结尾视为文件,否则视为目录
				registerClasspathResource(resources, item, !item.trim().endsWith(".xml"));
			}
		}
		// 密钥有内联文本与 classpath: 路径两种形态,运行期 FieldsRSASecureProvider 以 classpath: 前缀判别;
		// 内联文本不是资源路径,当 pattern 登记会污染清单,含正则元字符(如 base64 的 +)时还会断构建
		registerKeyResource(resources, properties.getSecurePrivateKey());
		registerKeyResource(resources, properties.getSecurePublicKey());
	}

	/**
	 * 密钥仅在 classpath: 前缀形态下才是资源路径(与 FieldsRSASecureProvider 判别口径一致),内联文本跳过
	 */
	private void registerKeyResource(ResourceHints resources, String key) {
		if (StringUtil.isBlank(key)) {
			return;
		}
		if (key.trim().toLowerCase(Locale.ROOT).startsWith("classpath:")) {
			registerClasspathResource(resources, key, false);
		}
	}

	/**
	 * 只登记 classpath 资源:剥离 classpath: 前缀,目录补 /** 通配; 文件系统路径在 native
	 * 运行期可直接读取、无需进镜像,跳过
	 */
	private void registerClasspathResource(ResourceHints resources, String path, boolean directory) {
		if (StringUtil.isBlank(path)) {
			return;
		}
		String trimmed = path.trim();
		// update 2026-12-06 前缀剥离与运行期同口径:core 对 classpath:/classpath*: 大小写不敏感
		// (SqlResourceScanner/TranslateConfigParse/FieldsRSASecureProvider 均
		// toLowerCase 后判别),
		// 任意大小写的前缀都按 classpath: 剥离,避免 CLASSPATH:foo 连前缀整串落成 pattern、
		// 真实资源反而在镜像内缺失;资源名本体保持原样
		String lower = trimmed.toLowerCase(Locale.ROOT);
		if (lower.startsWith("classpath*:")) {
			trimmed = trimmed.substring("classpath*:".length());
		} else if (lower.startsWith("classpath:")) {
			trimmed = trimmed.substring("classpath:".length());
		} else if (trimmed.startsWith("file:") || trimmed.startsWith("/") || trimmed.startsWith("\\")
				|| (trimmed.length() > 1 && trimmed.charAt(1) == ':')) {
			// file: 前缀、unix 绝对路径、windows 盘符路径均为文件系统资源
			return;
		}
		while (trimmed.startsWith("/")) {
			trimmed = trimmed.substring(1);
		}
		if (trimmed.isEmpty()) {
			return;
		}
		if (directory && !trimmed.contains("*")) {
			trimmed = (trimmed.endsWith("/") ? trimmed : trimmed + "/") + "**";
		}
		resources.registerPattern(escapeResourceGlob(trimmed));
	}

	/**
	 * 资源名里的 ? [ ] { } 是 Graal 的 glob 元字符,未转义会被判非法模式致 native 构建失败 (invalid glob
	 * patterns),须加 \ 转义;* 是配置里有意的通配(目录 /** 与 Ant 形态),保留不转义。
	 * 转义只作用于镜像登记,运行期加载用的是未转义的真实资源名。与 Quarkus 部署模块同口径
	 */
	private static String escapeResourceGlob(String pattern) {
		StringBuilder glob = new StringBuilder(pattern.length() + 8);
		for (int i = 0; i < pattern.length(); i++) {
			char c = pattern.charAt(i);
			if (c == '?' || c == '[' || c == ']' || c == '{' || c == '}') {
				glob.append('\\');
			}
			glob.append(c);
		}
		return glob.toString();
	}

	/**
	 * 为按类名配置的扩展点注册反射 hints,清单与 SqltoyAutoConfiguration 中 Class.forName 实例化的属性一一对应
	 */
	private void registerExtensionClasses(RuntimeHints hints, SqlToyContextProperties properties) {
		List<String> candidates = new ArrayList<>(Arrays.asList(properties.getUnifyFieldsHandler(),
				properties.getTranslateCacheManager(), properties.getFirstBizCodeTrace(), properties.getTypeHandler(),
				properties.getDataSourceSelector(), properties.getConnectionFactory(),
				properties.getFieldsSecureProvider(), properties.getDesensitizeProvider(),
				properties.getCustomFilterHandler(), properties.getOverTimeSqlHandler(),
				properties.getDialectDDLGenerator(), properties.getDynamicCacheFetch(),
				properties.getDynamicFecthCacheManager()));
		// sqlFormater 支持简化别名,展开逻辑与 SqltoyAutoConfiguration 保持一致
		String sqlFormater = properties.getSqlFormater();
		if (StringUtil.isNotBlank(sqlFormater)) {
			if (sqlFormater.equalsIgnoreCase("default") || sqlFormater.equalsIgnoreCase("defaultFormater")
					|| sqlFormater.equalsIgnoreCase("defaultSqlFormater")) {
				candidates.add("org.sagacity.sqltoy.plugins.formater.impl.DefaultSqlFormater");
			} else {
				candidates.add(sqlFormater);
			}
		}
		if (properties.getSqlInterceptors() != null) {
			candidates.addAll(Arrays.asList(properties.getSqlInterceptors()));
		}
		for (String candidate : candidates) {
			// 运行期约定:含"."才视为类名反射实例化,否则为 spring bean 名称(由 Spring AOT 自行保障)
			if (StringUtil.isNotBlank(candidate) && candidate.contains(".")) {
				registerClassByName(hints, candidate.trim());
			}
		}
		// functionConverts:bean 创建期 FunctionUtils 对解析出的每个函数类(含 default 展开的内置集)
		// Class.forName 实例化,与运行期同语义解析后逐个注册,否则配置了 functionConverts 的应用 native 启动即失败
		if (properties.getFunctionConverts() != null) {
			for (String functionName : FunctionUtils.resolveFunctionClassNames(properties.getFunctionConverts())) {
				registerClassByName(hints, functionName);
			}
		}
	}

	/**
	 * 条件注册集成实现类:翻译缓存管理器与 mongo/redis 集成实体的注册跟随 classpath 而非构建期配置——
	 * cacheType/jsonProvider 均支持运行期参数切换,native 镜像构建期冻结,按构建期配置注册会让 "运行期切到另一实现"因未注册而
	 * Class.forName 失败(ehcache 管理器为运行期直接 new,静态引用恒可达无需注册); 依赖不在 classpath 时不注册,避免
	 * native 构建因类型不可解析而失败
	 */
	private void registerIntegrationClasses(RuntimeHints hints, SqlToyContextProperties properties) {
		if (present("com.github.benmanes.caffeine.cache.Caffeine")) {
			registerClassByName(hints, "org.sagacity.sqltoy.translate.cache.impl.TranslateCaffeineManager");
		}
		if (present("com.mongodb.client.MongoClient")) {
			registerClassByName(hints, "org.sagacity.sqltoy.integration.impl.SpringMongoQuery");
		}
		if (present("org.springframework.data.redis.core.RedisTemplate")) {
			registerClassByName(hints, "org.sagacity.sqltoy.integration.impl.SpringRedisIdGenerator");
		}
		// 扩展类型反射访问的驱动专属类(PG系含vastbase/opengauss/mogdb/gaussdb/kingbase衍生品,非仅org.postgresql)
		for (String driverClass : EXT_TYPE_DRIVER_CLASSES) {
			if (present(driverClass)) {
				registerClassByName(hints, driverClass);
			}
		}
	}

	/**
	 * JsonProvider 注册跟随 classpath:三个内置实现凡对应 JSON 库 marker 在 classpath 即全部注册 (marker
	 * 与 JsonProviders.CANDIDATES 一致),显式配置的自定义实现类按类名注册—— jsonProvider
	 * 支持运行期参数切换与探测降级,只注册"构建期生效者"会让切换/降级目标未注册; 注册使实现类及其引用的 JSON 库进入镜像,native 运行期的
	 * Class.forName 探测/实例化才可用
	 */
	private void registerJsonProvider(RuntimeHints hints, SqlToyContextProperties properties) {
		String configured = properties.getJsonProvider();
		// 显式配置的自定义实现类(含"."视为类名,约定同其他扩展点;别名对应的内置实现由 marker 循环覆盖)
		if (StringUtil.isNotBlank(configured) && configured.contains(".")) {
			registerClassByName(hints, configured.trim());
		}
		if (present("com.alibaba.fastjson2.JSON")) {
			registerClassByName(hints, "org.sagacity.sqltoy.plugins.json.FastjsonJsonProvider");
		}
		if (present("tools.jackson.databind.ObjectMapper")) {
			registerClassByName(hints, "org.sagacity.sqltoy.plugins.json.Jackson3JsonProvider");
		}
		if (present("com.fasterxml.jackson.databind.ObjectMapper")) {
			registerClassByName(hints, "org.sagacity.sqltoy.plugins.json.Jackson2JsonProvider");
		}
	}

	private void registerClassByName(RuntimeHints hints, String className) {
		try {
			hints.reflection().registerType(Class.forName(className), MemberCategory.values());
		} catch (Throwable e) {
			logger.warn("sqltoy aot: class [{}] can not be loaded, its reflection hints are not registered!",
					className);
		}
	}

	private static boolean present(String className) {
		try {
			Class.forName(className);
			return true;
		} catch (Throwable e) {
			return false;
		}
	}
}
