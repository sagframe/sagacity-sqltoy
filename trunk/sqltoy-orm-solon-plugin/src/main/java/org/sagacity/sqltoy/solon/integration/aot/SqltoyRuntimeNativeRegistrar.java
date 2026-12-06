package org.sagacity.sqltoy.solon.integration.aot;

import java.lang.invoke.SerializedLambda;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.noear.solon.aot.RuntimeNativeMetadata;
import org.noear.solon.aot.RuntimeNativeRegistrar;
import org.noear.solon.aot.hint.MemberCategory;
import org.noear.solon.core.AppContext;
import org.noear.solon.extend.impl.RuntimeServiceExt;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.EntityManager;
import org.sagacity.sqltoy.config.EntityScanner;
import org.sagacity.sqltoy.config.annotation.OneToMany;
import org.sagacity.sqltoy.config.annotation.OneToOne;
import org.sagacity.sqltoy.config.model.ColsChainRelativeModel;
import org.sagacity.sqltoy.config.model.ReverseModel;
import org.sagacity.sqltoy.config.model.RowsChainRelativeModel;
import org.sagacity.sqltoy.config.model.TreeSortModel;
import org.sagacity.sqltoy.config.model.UnpivotModel;
import org.sagacity.sqltoy.plugins.EntityResultSetProxy;
import org.sagacity.sqltoy.plugins.function.FunctionUtils;
import org.sagacity.sqltoy.plugins.id.impl.DefaultIdGenerator;
import org.sagacity.sqltoy.plugins.id.impl.NanoTimeIdGenerator;
import org.sagacity.sqltoy.plugins.id.impl.RedisIdGenerator;
import org.sagacity.sqltoy.plugins.id.impl.SnowflakeIdGenerator;
import org.sagacity.sqltoy.plugins.id.impl.ULIDGenerator;
import org.sagacity.sqltoy.plugins.id.impl.UUIDGenerator;
import org.sagacity.sqltoy.solon.configure.Elastic;
import org.sagacity.sqltoy.solon.configure.ElasticConfig;
import org.sagacity.sqltoy.solon.configure.SqlToyContextProperties;
import org.sagacity.sqltoy.solon.configure.SqlToyContextTaskPoolProperties;
import org.sagacity.sqltoy.translate.model.CheckerConfigModel;
import org.sagacity.sqltoy.translate.model.DefaultConfig;
import org.sagacity.sqltoy.translate.model.TranslateConfigModel;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * native注册类
 * <p>
 * update 2026-10-18 增强(6.0.8)：与 spring-starter 的
 * SqltoyBeanFactoryInitializationAotProcessor 对称， 按实际配置动态注册 sql
 * 文件、缓存翻译配置、加解密密钥的资源 pattern，为按类名配置的扩展类、
 * 条件依赖的集成实现类(SolonTranslateCacheManager/SolonMongoQuery/SolonRedisIdGenerator)
 * 及实际生效的 JsonProvider 实现类注册反射元数据。
 */
public class SqltoyRuntimeNativeRegistrar implements RuntimeNativeRegistrar {
	private static final Logger logger = LoggerFactory.getLogger(SqltoyRuntimeNativeRegistrar.class);

	/** 与 SqlToyContextBuilder.strSplitTrim 保持一致:多目录配置支持中英文逗号、分号分隔 */
	private static final String DIR_SPLIT_REGEX = "[,;，；]";

	/**
	 * 扩展类型(json/jsonb/vector/geometry等)经反射访问的驱动专属类,仅在对应驱动位于classpath时注册,
	 * 清单与spring侧SqltoyBeanFactoryInitializationAotProcessor.EXT_TYPE_DRIVER_CLASSES一致:
	 * PG系PGobject同构类5个(postgresql及stardb等兜底/opengauss与mogdb/vastbase/gaussdb/kingbase
	 * KBobject)、 mssql-jdbc的Geometry与13.x Vector、oracle的OracleTypes与SDO几何构造类4个
	 */
	private static final String[] EXT_TYPE_DRIVER_CLASSES = { "org.postgresql.util.PGobject",
			"org.opengauss.util.PGobject", "cn.com.vastbase.util.PGobject", "com.huawei.gaussdb.jdbc.util.PGobject",
			"com.kingbase8.util.KBobject", "com.microsoft.sqlserver.jdbc.Geometry", "microsoft.sql.Vector",
			"microsoft.sql.Vector$VectorDimensionType", "oracle.jdbc.OracleTypes",
			// OracleSdoUtil.createHandles 经 Class.forName + getDeclaredConstructors 构造 SDO 几何四元组,
			// 漏登记则 native 下 available=false 静默回退 setString,报 ORA-00932 类型不匹配
			"oracle.sql.ArrayDescriptor", "oracle.sql.ARRAY", "oracle.sql.StructDescriptor", "oracle.sql.STRUCT" };

	@Override
	public void register(AppContext context, RuntimeNativeMetadata metadata) {
		// 静态资源
		Stream.of("sqltoy-translate.xml", "translates/.*", "sqltoy/.*").forEach(metadata::registerResourceInclude);
		// 通用逻辑
		Stream.of(SqlToyContextProperties.class, SqlToyContextTaskPoolProperties.class, Elastic.class,
				ElasticConfig.class, DefaultIdGenerator.class, NanoTimeIdGenerator.class, RedisIdGenerator.class,
				SnowflakeIdGenerator.class, ULIDGenerator.class, UUIDGenerator.class)
				.forEach(x -> metadata.registerReflection(x, MemberCategory.values()));
		// XMLUtil.setAttributes 反射赋值的 xml 解析模型类(sql 结果处理器 + 缓存翻译配置)
		Stream.of(UnpivotModel.class, ColsChainRelativeModel.class, RowsChainRelativeModel.class, ReverseModel.class,
				TreeSortModel.class, DefaultConfig.class, TranslateConfigModel.class, CheckerConfigModel.class)
				.forEach(x -> metadata.registerReflection(x, MemberCategory.values()));
		// lambda 条件体系(6.0.8)经 writeReplace/SerializedLambda 序列化镜像提取属性元数据,
		// native 下 SerializedLambda 需要 java 序列化注册,否则 lambdaQuery/lambdaUpdate 全部不可用;
		// 镜像类 org.sagacity.sqltoy.lambda.toolkit.SerializedLambda 是反序列化(resolveClass
		// 重定向)的目标,同样需注册
		metadata.registerSerialization(SerializedLambda.class);
		metadata.registerSerialization(org.sagacity.sqltoy.lambda.toolkit.SerializedLambda.class);
		// sqltoy entity集合
		context.getBeanAsync(SqlToyContext.class, bean -> {
			List<String> entityNames = new ArrayList<>();
			bean.getEntityManager().getAllEntities().entrySet().forEach(entry -> {
				Class<?> entityClass = entry.getValue().getEntityClass();
				entityNames.add(entityClass.getName());
				metadata.registerReflection(entityClass, MemberCategory.values());
				// 父类链与级联属性类型同样经反射读写,native 需逐类登记(否则继承字段静默丢失、级联加载失败)
				registerEntityHierarchy(metadata, entityClass);
				// update 2026-10-20 @Id(generator/strategy) 运行期 Class.forName 实例化,
				// 自定义生成器类不注册则 native 启动/首次写入失败
				for (String generatorClass : EntityManager.getIdGeneratorClassNames(entityClass)) {
					registerClassByName(metadata, generatorClass);
				}
			});
			// native 运行期类路径扫描失效:写入构建期实体类名清单供运行期按名加载(与 Quarkus/Spring 桥接同口径)
			writeNativeEntityClasses(metadata, entityNames);
		});
		// 按实际配置动态注册资源pattern与扩展类反射
		context.getBeanAsync(SqlToyContextProperties.class, properties -> {
			registerConfiguredResources(metadata, properties);
			registerExtensionClasses(metadata, properties);
			registerIntegrationClasses(metadata, properties);
			registerJsonProvider(metadata);
			registerNativeReflectionClasses(metadata, properties);
			registerNativeReflectionPackages(metadata, properties);
			registerNativeEntityProxies(metadata, properties);
		});
	}

	/**
	 * 按配置动态注册 classpath 资源 pattern:sql 文件目录、显式 sql 文件列表、缓存翻译配置、字段加解密密钥
	 */
	private void registerConfiguredResources(RuntimeNativeMetadata metadata, SqlToyContextProperties properties) {
		if (StringUtil.isNotBlank(properties.getSqlResourcesDir())) {
			for (String dir : properties.getSqlResourcesDir().split(DIR_SPLIT_REGEX)) {
				// 与 core SqlResourceScanner 同口径:以 .sql.xml 结尾的是单文件,补通配会漏登记该文件
				registerClasspathResource(metadata, dir, !dir.trim().toLowerCase(Locale.ROOT).endsWith(".sql.xml"));
			}
		}
		if (properties.getSqlResources() != null) {
			for (String sqlResource : properties.getSqlResources()) {
				registerClasspathResource(metadata, sqlResource, false);
			}
		}
		if (StringUtil.isNotBlank(properties.getTranslateConfig())) {
			for (String item : properties.getTranslateConfig().split(DIR_SPLIT_REGEX)) {
				// 与 SqlToyContextBuilder 的翻译配置解析规则一致:.xml 结尾视为文件,否则视为目录
				registerClasspathResource(metadata, item, !item.trim().endsWith(".xml"));
			}
		}
		// 密钥有内联文本与 classpath: 路径两种形态,运行期 FieldsRSASecureProvider 以 classpath: 前缀判别;
		// 内联文本不是资源路径,当 pattern 登记会污染清单,含正则元字符(如 base64 的 +)时还会断构建
		registerKeyResource(metadata, properties.getSecurePrivateKey());
		registerKeyResource(metadata, properties.getSecurePublicKey());
	}

	/**
	 * 密钥仅在 classpath: 前缀形态下才是资源路径(与 FieldsRSASecureProvider 判别口径一致),内联文本跳过
	 */
	private void registerKeyResource(RuntimeNativeMetadata metadata, String key) {
		if (StringUtil.isBlank(key)) {
			return;
		}
		if (key.trim().toLowerCase(Locale.ROOT).startsWith("classpath:")) {
			registerClasspathResource(metadata, key, false);
		}
	}

	/**
	 * 只登记 classpath 资源:剥离 classpath:/resource: 前缀,目录补 /.* 通配(solon 的资源 pattern
	 * 为正则形式); 文件系统路径在 native 运行期可直接读取、无需进镜像,跳过
	 */
	private void registerClasspathResource(RuntimeNativeMetadata metadata, String path, boolean directory) {
		if (StringUtil.isBlank(path)) {
			return;
		}
		String trimmed = path.trim();
		// update 2026-12-06 前缀剥离与运行期同口径:core 对 classpath:/classpath*: 大小写不敏感
		// (SqlResourceScanner/TranslateConfigParse/FieldsRSASecureProvider 均 toLowerCase 后判别),
		// 任意大小写的前缀都按 classpath: 剥离,避免 CLASSPATH:foo 连前缀整串落成 pattern、
		// 真实资源反而在镜像内缺失;resource: 例外——solon 运行期(SqlToyContextBuilder 的
		// replaceFirst("resource:/"))本身大小写敏感,保持同口径;资源名本体保持原样
		String lower = trimmed.toLowerCase(Locale.ROOT);
		if (lower.startsWith("classpath*:")) {
			trimmed = trimmed.substring("classpath*:".length());
		} else if (lower.startsWith("classpath:")) {
			trimmed = trimmed.substring("classpath:".length());
		} else if (trimmed.startsWith("resource:")) {
			trimmed = trimmed.substring("resource:".length());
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
		// solon 的资源 pattern 是正则形态:字面路径(不含 *)须转义正则元字符,否则真实资源名里的
		// [ ] { } ? + 等被当正则元字符——x[y] 成字符类静默匹配错名、brace{a} 是非法量词致构建失败。
		// 不能用 Pattern.quote 的 \Q...\E:SolonAotProcessor 按首个 '/' 切分"目录 + 尾部正则"再分别
		// 处理,\E 会脱离 \Q 触发 PatternSyntaxException 致 AOT 资产整体生成失败。含 * 的按配置原样登记
		if (!trimmed.contains("*")) {
			String literal = escapeRegex(trimmed);
			trimmed = directory ? (trimmed.endsWith("/") ? literal + ".*" : literal + "/.*") : literal;
		}
		metadata.registerResourceInclude(trimmed);
	}

	/**
	 * 字面路径转正则片段:逐个转义正则元字符(不用 \Q...\E,理由见上)
	 */
	private static String escapeRegex(String literal) {
		StringBuilder escaped = new StringBuilder(literal.length() + 8);
		for (int i = 0; i < literal.length(); i++) {
			char c = literal.charAt(i);
			if ("\\^$.|?*+()[]{}".indexOf(c) >= 0) {
				escaped.append('\\');
			}
			escaped.append(c);
		}
		return escaped.toString();
	}

	/**
	 * 为按类名配置的扩展点注册反射元数据,清单与 SqlToyContextBuilder 中 Class.forName 实例化的属性一一对应
	 */
	private void registerExtensionClasses(RuntimeNativeMetadata metadata, SqlToyContextProperties properties) {
		List<String> candidates = new ArrayList<>(Arrays.asList(properties.getUnifyFieldsHandler(),
				properties.getTranslateCacheManager(), properties.getFirstBizCodeTrace(), properties.getTypeHandler(),
				properties.getDataSourceSelector(), properties.getConnectionFactory(),
				properties.getFieldsSecureProvider(), properties.getDesensitizeProvider(),
				properties.getCustomFilterHandler(), properties.getOverTimeSqlHandler(),
				properties.getDialectDDLGenerator(), properties.getDynamicCacheFetch(),
				properties.getDynamicFecthCacheManager()));
		// sqlFormater 支持简化别名,展开逻辑与 SqlToyContextBuilder 保持一致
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
			// 运行期约定:含"."才视为类名反射实例化,否则为 bean 名称(由 solon aot 自行保障)
			if (StringUtil.isNotBlank(candidate) && candidate.contains(".")) {
				registerClassByName(metadata, candidate.trim());
			}
		}
		// functionConverts:bean 创建期 FunctionUtils 对解析出的每个函数类(含 default 展开的内置集)
		// Class.forName 实例化,与运行期同语义解析后逐个注册,否则配置了 functionConverts 的应用 native 启动即失败
		if (properties.getFunctionConverts() != null) {
			for (String functionName : FunctionUtils.resolveFunctionClassNames(properties.getFunctionConverts())) {
				registerClassByName(metadata, functionName);
			}
		}
	}

	/**
	 * 条件注册集成实现类:注册跟随 classpath 而非构建期配置——cacheType/jsonProvider 均支持运行期切换, native
	 * 镜像构建期冻结,按构建期配置注册会让"运行期切到另一实现"因未注册而 Class.forName 失败;
	 * SolonTranslateCacheManager 为本插件类且 solon-data 恒在 classpath(有无参构造供
	 * cacheType=caffeine 路径反射实例化),无条件注册;mongo/redis 集成实现在对应依赖在 classpath 上时注册,
	 * 避免依赖缺失时 native 构建因类型不可解析而失败
	 */
	private void registerIntegrationClasses(RuntimeNativeMetadata metadata, SqlToyContextProperties properties) {
		registerClassByName(metadata, "org.sagacity.sqltoy.solon.translate.cache.impl.SolonTranslateCacheManager");
		if (present("com.mongodb.client.MongoClient")) {
			registerClassByName(metadata, "org.sagacity.sqltoy.solon.integration.SolonMongoQuery");
		}
		if (present("org.noear.redisx.RedisClient")) {
			registerClassByName(metadata, "org.sagacity.sqltoy.solon.integration.SolonRedisIdGenerator");
		}
		// 扩展类型反射访问的驱动专属类(PG系含vastbase/opengauss/mogdb/gaussdb/kingbase衍生品,非仅org.postgresql)
		for (String driverClass : EXT_TYPE_DRIVER_CLASSES) {
			if (present(driverClass)) {
				registerClassByName(metadata, driverClass);
			}
		}
	}

	/**
	 * JsonProvider 注册跟随 classpath:三个内置实现凡对应 JSON 库 marker 在 classpath 即全部注册 (marker
	 * 与 JsonProviders.CANDIDATES 一致)——solon 侧无 jsonProvider 配置项,运行期纯靠探测,
	 * 探测/降级目标必须已注册;注册使实现类及其引用的 JSON 库进入镜像,native 运行期 Class.forName 才可用
	 */
	private void registerJsonProvider(RuntimeNativeMetadata metadata) {
		if (present("com.alibaba.fastjson2.JSON")) {
			registerClassByName(metadata, "org.sagacity.sqltoy.plugins.json.FastjsonJsonProvider");
		}
		if (present("tools.jackson.databind.ObjectMapper")) {
			registerClassByName(metadata, "org.sagacity.sqltoy.plugins.json.Jackson3JsonProvider");
		}
		if (present("com.fasterxml.jackson.databind.ObjectMapper")) {
			registerClassByName(metadata, "org.sagacity.sqltoy.plugins.json.Jackson2JsonProvider");
		}
	}

	/**
	 * 非 @Entity 的反射类:resultType DTO/VO、SQL按名引用的类等,由应用按全限定类名人工登记;
	 * 逐个注册 MemberCategory.values(),避免 native 运行期反射字段/方法时
	 * MissingReflectionRegistrationError
	 */
	private void registerNativeReflectionClasses(RuntimeNativeMetadata metadata, SqlToyContextProperties properties) {
		if (properties.getNativeReflectionClasses() == null) {
			return;
		}
		for (String className : properties.getNativeReflectionClasses()) {
			if (StringUtil.isBlank(className)) {
				continue;
			}
			registerClassByName(metadata, className.trim());
		}
	}

	/**
	 * 非 @Entity 的反射类包路径:VO/DTO 较多时按包批量扫描,包下全部类注册
	 * MemberCategory.values(),避免 native 运行期反射字段/方法时 MissingReflectionRegistrationError
	 */
	private void registerNativeReflectionPackages(RuntimeNativeMetadata metadata, SqlToyContextProperties properties) {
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
						metadata.registerReflection(clazz, MemberCategory.values());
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
	 * EntityResultSetProxy 子类并写入 Solon AOT class output;运行期只加载,不再动态生成类
	 */
	private void registerNativeEntityProxies(RuntimeNativeMetadata metadata, SqlToyContextProperties properties) {
		if (properties.getNativeEntityProxies() == null) {
			return;
		}
		if (!present("net.bytebuddy.ByteBuddy")) {
			logger.warn("sqltoy aot: native-entity-proxies is configured but ByteBuddy is not on the build classpath; "
					+ "add net.bytebuddy:byte-buddy if updateSaveFetch(EntityUpdateCallback) is used, "
					+ "otherwise no entity proxy will be generated");
			return;
		}
		Path classOutput = (RuntimeServiceExt.settings != null ? RuntimeServiceExt.settings.getClassOutput()
				: Paths.get("target", "classes"));
		for (String className : properties.getNativeEntityProxies()) {
			if (StringUtil.isBlank(className)) {
				continue;
			}
			try {
				Class<?> entityClass = Class.forName(className.trim());
				Map<String, byte[]> proxyTypes = EntityResultSetProxy.buildProxyTypes(entityClass);
				for (Map.Entry<String, byte[]> entry : proxyTypes.entrySet()) {
					String proxyName = entry.getKey();
					Path classFile = classOutput.resolve(proxyName.replace('.', '/') + ".class");
					Files.createDirectories(classFile.getParent());
					Files.write(classFile, entry.getValue());
					metadata.registerReflection(proxyName, MemberCategory.values());
				}
			} catch (Throwable e) {
				logger.warn("sqltoy aot: failed to generate EntityResultSetProxy for [{}], native updateSaveFetch "
						+ "callback for this entity will not work; check final/constructor/byte-buddy dependency!", className,
						e);
			}
		}
	}

	/**
	 * 把构建期发现的实体类名写入 classpath 资源并登记 native 资源包含:运行期类路径扫描在 native 失效,
	 * SqlToyContextBuilder 据此清单按名 Class.forName 加载实体(反射已登记)
	 */
	private void writeNativeEntityClasses(RuntimeNativeMetadata metadata, List<String> entityNames) {
		if (entityNames.isEmpty()) {
			return;
		}
		try {
			Path classOutput = (RuntimeServiceExt.settings != null ? RuntimeServiceExt.settings.getClassOutput()
					: Paths.get("target", "classes"));
			Path resourceFile = classOutput.resolve(SqlToyContextProperties.NATIVE_ENTITY_CLASSES_RESOURCE);
			Files.createDirectories(resourceFile.getParent());
			Files.write(resourceFile, String.join("\n", entityNames).getBytes(StandardCharsets.UTF_8));
			metadata.registerResourceInclude(SqlToyContextProperties.NATIVE_ENTITY_CLASSES_RESOURCE);
		} catch (Throwable e) {
			logger.warn("sqltoy aot: write native entity classes resource failed, native entity discovery may fail!", e);
		}
	}

	/**
	 * 登记实体的父类链与 @OneToOne/@OneToMany 级联属性类型(与 Quarkus deployment 实体收集同口径):
	 * sqltoy 沿父类链反射读写字段、级联加载反射读写目标类型,native 下未登记则继承字段静默丢失
	 */
	private void registerEntityHierarchy(RuntimeNativeMetadata metadata, Class<?> entityClass) {
		Class<?> superClass = entityClass.getSuperclass();
		while (superClass != null && superClass != Object.class) {
			metadata.registerReflection(superClass, MemberCategory.values());
			superClass = superClass.getSuperclass();
		}
		collectCascadeTypes(metadata, entityClass, new HashSet<>());
	}

	private void collectCascadeTypes(RuntimeNativeMetadata metadata, Class<?> clazz, Set<Class<?>> visited) {
		Class<?> current = clazz;
		while (current != null && current != Object.class) {
			for (Field field : current.getDeclaredFields()) {
				if (!field.isAnnotationPresent(OneToOne.class) && !field.isAnnotationPresent(OneToMany.class)) {
					continue;
				}
				Class<?> target = cascadeTargetType(field);
				if (target != null && visited.add(target)) {
					metadata.registerReflection(target, MemberCategory.values());
					Class<?> targetSuper = target.getSuperclass();
					while (targetSuper != null && targetSuper != Object.class) {
						metadata.registerReflection(targetSuper, MemberCategory.values());
						targetSuper = targetSuper.getSuperclass();
					}
					// 级联子表实体可能不在构建期扫描集内,其 @Id 自定义生成器同样运行期按名实例化,漏登记则 native 首次写入失败
					for (String generatorClass : EntityManager.getIdGeneratorClassNames(target)) {
						registerClassByName(metadata, generatorClass);
					}
					collectCascadeTypes(metadata, target, visited);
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

	private void registerClassByName(RuntimeNativeMetadata metadata, String className) {
		try {
			metadata.registerReflection(Class.forName(className), MemberCategory.values());
		} catch (Throwable e) {
			logger.warn("sqltoy aot: class [{}] can not be loaded, its reflection metadata is not registered!",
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
