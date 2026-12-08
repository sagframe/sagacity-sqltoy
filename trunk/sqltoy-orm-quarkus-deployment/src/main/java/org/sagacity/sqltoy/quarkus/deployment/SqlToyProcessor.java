package org.sagacity.sqltoy.quarkus.deployment;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationTarget;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.FieldInfo;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.Type;
import org.sagacity.sqltoy.config.EntityManager;
import org.sagacity.sqltoy.config.EntityScanner;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.OneToMany;
import org.sagacity.sqltoy.config.annotation.OneToOne;
import org.sagacity.sqltoy.config.annotation.SqlToyEntity;
import org.sagacity.sqltoy.quarkus.QuarkusAppContext;
import org.sagacity.sqltoy.quarkus.QuarkusConnectionFactory;
import org.sagacity.sqltoy.quarkus.QuarkusDataSourceResolver;
import org.sagacity.sqltoy.quarkus.SqlToyBuildTimeConfig;
import org.sagacity.sqltoy.quarkus.SqlToyBuildTimeInfo;
import org.sagacity.sqltoy.dao.LightDao;
import org.sagacity.sqltoy.dao.SqlToyDao;
import org.sagacity.sqltoy.dao.SqlToyLazyDao;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.service.SqlToyCRUDService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import io.quarkus.arc.deployment.SyntheticBeanBuildItem;
import io.quarkus.arc.deployment.UnremovableBeanBuildItem;
import io.quarkus.core.deployment.service.ServiceRegistrar;
import io.quarkus.deployment.annotations.BuildProducer;
import io.quarkus.deployment.annotations.BuildStep;
import io.quarkus.deployment.builditem.CombinedIndexBuildItem;
import io.quarkus.deployment.builditem.FeatureBuildItem;
import io.quarkus.deployment.builditem.NativeImageEnableAllCharsetsBuildItem;
import jakarta.inject.Singleton;

/**
 * @project sagacity-sqltoy
 * @description sqltoy 扩展构建步骤:特性标记、实体收集(Jandex 构建期发现)、构建期信息 bean 录制、
 *              扩展 bean 防移除与 native 字符集支持。反射与资源登记见 {@link SqlToyNativeProcessor}。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
class SqlToyProcessor {

	private static final Logger LOGGER = LoggerFactory.getLogger(SqlToyProcessor.class);

	static final String FEATURE_SQLTOY = "sqltoy";

	private static final DotName OBJECT = DotName.createSimple(Object.class);

	private static final DotName SQLTOY_ENTITY = DotName.createSimple(SqlToyEntity.class);

	private static final DotName ENTITY = DotName.createSimple(Entity.class);

	private static final DotName ONE_TO_ONE = DotName.createSimple(OneToOne.class);

	private static final DotName ONE_TO_MANY = DotName.createSimple(OneToMany.class);

	/**
	 * native 镜像默认内置的字符集,超出范围的 encoding 配置需启用全部字符集
	 */
	private static final Set<String> DEFAULT_CHARSETS = Set.of("UTF-8", "UTF-16", "UTF-16BE", "UTF-16LE", "US-ASCII",
			"ISO-8859-1");

	@BuildStep
	FeatureBuildItem feature() {
		return new FeatureBuildItem(FEATURE_SQLTOY);
	}

	/**
	 * 构建期实体收集:1、Jandex 索引中带 @Entity/@SqlToyEntity 的类(应用类始终有索引,依赖 jar 需自带索引或
	 * 配置 quarkus.index-dependency);2、packages-to-scan 指定包经 core 类路径扫描补充(覆盖未建索引的 jar);
	 * 3、annotated-classes 显式指定。同时收集实体的父类链与 @OneToOne/@OneToMany 级联属性类型(运行期均经反射
	 * 访问;先经 Jandex 收集,再按反射兜底补全索引覆盖不到的部分),以及 @Id/@BusinessId 引用的主键生成器类
	 * (native 下必须登记)
	 */
	@BuildStep
	SqlToyEntityBuildItem collectEntities(CombinedIndexBuildItem combinedIndex, SqlToyBuildTimeConfig buildTimeConfig) {
		IndexView index = combinedIndex.getComputingIndex();
		Set<String> entities = new TreeSet<>();
		if (buildTimeConfig.entityDiscoveryEnabled()) {
			collectAnnotated(index, SQLTOY_ENTITY, true, entities);
			collectAnnotated(index, ENTITY, false, entities);
		}
		for (String pattern : SqlToyBuildTimeSettings.list("packages-to-scan")) {
			try {
				for (Class<?> entityClass : EntityScanner.scanEntityClasses(pattern, true, "UTF-8")) {
					entities.add(entityClass.getName());
				}
			} catch (Exception e) {
				LOGGER.warn("sqltoy: entity scan failed for packages-to-scan pattern [{}], entities may be incomplete!",
						pattern, e);
			}
		}
		for (String className : SqlToyBuildTimeSettings.list("annotated-classes")) {
			Class<?> candidate = loadClassForBuild(className);
			if (candidate != null && EntityScanner.isSqlToyEntity(candidate)) {
				entities.add(candidate.getName());
			}
		}
		Set<String> relatedTypes = new TreeSet<>();
		Set<String> idGenerators = new TreeSet<>();
		// 反射兜底收集的去重集(防级联循环引用)
		Set<String> hierarchyVisited = new HashSet<>();
		for (String entity : entities) {
			// 实体的父类链:sqltoy 解析实体时会反射读写父类中声明的字段,native 下父类同样需要登记
			ClassInfo classInfo = index.getClassByName(DotName.createSimple(entity));
			while (classInfo != null && classInfo.superClassType() != null
					&& !OBJECT.equals(classInfo.superClassType().name())) {
				DotName superName = classInfo.superClassType().name();
				if (!relatedTypes.add(superName.toString())) {
					break;
				}
				classInfo = index.getClassByName(superName);
			}
			collectCascadeTypes(index, DotName.createSimple(entity), relatedTypes);
			// update 2026-12-05 反射兜底(与 Spring/Solon 登记器同口径):Jandex 只看得见已建索引的类——未建索引 jar 里经
			// packages-to-scan/annotated-classes 发现的实体,上面两步的父类链与级联类型全收集不到;级联目标自身的父类链
			// 索引路径也从不遍历。native 下运行期反射读写这些类型,漏登记即继承字段/级联静默失效。结果只增不减
			collectHierarchyByReflection(entity, relatedTypes, hierarchyVisited);
			Class<?> entityClass = loadClassForBuild(entity);
			if (entityClass != null) {
				idGenerators.addAll(EntityManager.getIdGeneratorClassNames(entityClass));
			}
		}
		// 级联目标/父类等相关类型可能不在扫描实体集内(如关闭实体发现时),其 @Id 自定义生成器同样需登记,
		// 否则 native 运行期级联保存子表时按名实例化生成器失败
		for (String related : relatedTypes) {
			Class<?> relatedClass = loadClassForBuild(related);
			if (relatedClass != null) {
				idGenerators.addAll(EntityManager.getIdGeneratorClassNames(relatedClass));
			}
		}
		LOGGER.info("sqltoy: {} entities discovered at build time, {} related types and {} id generators collected",
				entities.size(), relatedTypes.size(), idGenerators.size());
		return new SqlToyEntityBuildItem(new ArrayList<>(entities), new ArrayList<>(relatedTypes),
				new ArrayList<>(idGenerators));
	}

	/**
	 * 把构建期收集结果产出为运行期 CDI bean(SqlToyContext 构建时注入使用)。
	 * 采用 Quarkus 4.0 起的 ServiceRegistrar 服务模型(替代已弃用的 @Recorder/RuntimeValue):
	 * onStart lambda 捕获构建期 String 清单并录制进运行期字节码,serviceValue 直接由服务产出 bean。
	 */
	@BuildStep
	SyntheticBeanBuildItem buildTimeInfoBean(ServiceRegistrar reg, SqlToyEntityBuildItem entities,
			SqlToyNativeResourcesBuildItem resources) {
		List<String> entityClassNames = entities.getEntityClassNames();
		List<String> sqlXmlResources = resources.getSqlXmlResources();
		List<String> translateConfigResources = resources.getTranslateConfigResources();
		reg.forService(SqlToyBuildTimeInfo.class)
				.onStart(ctx -> new SqlToyBuildTimeInfo(entityClassNames, sqlXmlResources, translateConfigResources));
		return SyntheticBeanBuildItem.configure(SqlToyBuildTimeInfo.class)
				.types(SqlToyBuildTimeInfo.class)
				.scope(Singleton.class)
				.setRuntimeInit()
				.serviceValue(SqlToyBuildTimeInfo.class)
				.done();
	}

	/**
	 * 扩展产出的 bean 可能仅经 Arc.container().instance(...) 或 sqltoy 内部按名获取(无注入点),
	 * 标记为不可移除以免被 Arc 的未使用 bean 清理误删
	 */
	@BuildStep
	UnremovableBeanBuildItem keepRuntimeBeans() {
		return UnremovableBeanBuildItem.beanTypes(SqlToyContext.class, LightDao.class, SqlToyDao.class,
				SqlToyLazyDao.class, SqlToyCRUDService.class, QuarkusAppContext.class, QuarkusConnectionFactory.class,
				QuarkusDataSourceResolver.class, SqlToyBuildTimeInfo.class);
	}

	/**
	 * sql.xml/翻译配置的解析编码非 native 内置字符集时(如 GBK),启用镜像内全部字符集
	 */
	@BuildStep
	void enableCharsetsIfNeeded(BuildProducer<NativeImageEnableAllCharsetsBuildItem> charsets) {
		SqlToyBuildTimeSettings.value("encoding").ifPresent(encoding -> {
			if (!DEFAULT_CHARSETS.contains(encoding.toUpperCase(Locale.ROOT))) {
				charsets.produce(new NativeImageEnableAllCharsetsBuildItem());
			}
		});
	}

	private static void collectAnnotated(IndexView index, DotName annotation, boolean allowAbstract,
			Set<String> entities) {
		Collection<AnnotationInstance> instances = index.getAnnotations(annotation);
		if (instances == null) {
			return;
		}
		for (AnnotationInstance instance : instances) {
			if (instance.target().kind() != AnnotationTarget.Kind.CLASS) {
				continue;
			}
			ClassInfo classInfo = instance.target().asClass();
			// 与 EntityScanner.isSqlToyEntity 一致:@SqlToyEntity 对抽象类同样生效,@Entity 排除抽象类
			if (allowAbstract || !Modifier.isAbstract(classInfo.flags())) {
				entities.add(classInfo.name().toString());
			}
		}
	}

	/**
	 * 递归收集实体(含父类)上 @OneToOne/@OneToMany 属性指向的类型:级联加载时这些类型的属性经反射读写
	 */
	private static void collectCascadeTypes(IndexView index, DotName className, Set<String> cascadeTypes) {
		ClassInfo classInfo = index.getClassByName(className);
		while (classInfo != null && !OBJECT.equals(classInfo.name())) {
			for (FieldInfo field : classInfo.fields()) {
				if (field.hasDeclaredAnnotation(ONE_TO_ONE) || field.hasDeclaredAnnotation(ONE_TO_MANY)) {
					DotName targetType = cascadeTargetType(field.type());
					if (targetType != null && cascadeTypes.add(targetType.toString())) {
						collectCascadeTypes(index, targetType, cascadeTypes);
					}
				}
			}
			Type superType = classInfo.superClassType();
			classInfo = (superType != null && superType.name() != null) ? index.getClassByName(superType.name()) : null;
		}
	}

	/**
	 * update 2026-12-05 按反射收集父类链与 @OneToOne/@OneToMany 级联类型(与 Spring/Solon 登记器同口径),作为
	 * {@link #collectCascadeTypes(IndexView, DotName, Set)} 索引路径的兜底:索引只覆盖已建索引的类,未建索引 jar
	 * 里经 packages-to-scan/annotated-classes 发现的实体,其父类链与级联类型在索引路径下收集不到;级联目标自身的
	 * 父类链索引路径也从不遍历。运行期 sqltoy 沿父类链反射读写字段、级联加载反射读写目标类型,native 下未登记
	 * 即继承字段静默丢失。结果只增不减:索引路径已收集到的类型此处重复命中被 Set 去重
	 *
	 * @param className     起点实体类全限定名(级联目标经递归处理,不单独调用本方法)
	 * @param relatedTypes  关联类型收集集(父类链+级联目标)
	 * @param visited       已处理类,防级联循环引用
	 */
	private static void collectHierarchyByReflection(String className, Set<String> relatedTypes, Set<String> visited) {
		if (!visited.add(className)) {
			return;
		}
		Class<?> clazz = loadClassForBuild(className);
		if (clazz != null) {
			collectHierarchy(clazz, relatedTypes, visited);
		}
	}

	/**
	 * 收集单个类的父类链与级联类型(调用方已做 visited 去重)
	 */
	private static void collectHierarchy(Class<?> clazz, Set<String> relatedTypes, Set<String> visited) {
		try {
			// 本类父类链(含多级继承)
			Class<?> superClass = clazz.getSuperclass();
			while (superClass != null && superClass != Object.class) {
				relatedTypes.add(superClass.getName());
				superClass = superClass.getSuperclass();
			}
			// 沿父类链找级联属性(与运行期 parseCascade 一致:级联属性可声明在父类上)
			for (Class<?> current = clazz; current != null && current != Object.class; current = current
					.getSuperclass()) {
				for (Field field : current.getDeclaredFields()) {
					if (!field.isAnnotationPresent(OneToOne.class) && !field.isAnnotationPresent(OneToMany.class)) {
						continue;
					}
					Class<?> target = cascadeTargetType(field);
					// 级联目标自身可能不在实体发现集内:其父类链经递归一并收集。去重只看 visited——目标类型即使已被
					// 索引路径加进 relatedTypes,其父类链索引路径也从未收集,不能因此跳过
					if (target != null && visited.add(target.getName())) {
						relatedTypes.add(target.getName());
						collectHierarchy(target, relatedTypes, visited);
					}
				}
			}
		} catch (Throwable e) {
			// 反射失败(如字段类型所属可选依赖缺失)不阻断构建:索引路径已收集到的结果仍然有效
			LOGGER.warn("sqltoy: failed to collect super classes/cascade types of [{}] at build time, "
					+ "native reflection registration may be incomplete!", clazz.getName(), e);
		}
	}

	/**
	 * 级联属性的目标类型(反射版,口径同 {@link #cascadeTargetType(Type)}):集合类型取元素类型,普通类型取自身;
	 * 数组/基本类型与 java 标准库类型不作为级联目标
	 */
	private static Class<?> cascadeTargetType(Field field) {
		Class<?> type = field.getType();
		if (Collection.class.isAssignableFrom(type)) {
			// 反射 Type 与 jandex Type 同名,此处用全限定名(文件内 import 的是 jandex 的)
			java.lang.reflect.Type generic = field.getGenericType();
			if (!(generic instanceof ParameterizedType parameterized)) {
				return null;
			}
			java.lang.reflect.Type[] arguments = parameterized.getActualTypeArguments();
			if (arguments.length != 1 || !(arguments[0] instanceof Class<?> element)) {
				return null;
			}
			type = element;
		}
		if (type.isArray() || type.isPrimitive()) {
			return null;
		}
		String name = type.getName();
		if (name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jakarta.")) {
			return null;
		}
		return type;
	}

	/**
	 * 级联属性的目标类型:集合类型(List/Set/Collection)取元素类型,普通类型取自身;java 标准库类型不作为级联目标
	 */
	private static DotName cascadeTargetType(Type fieldType) {
		Type target = null;
		if (fieldType.kind() == Type.Kind.PARAMETERIZED_TYPE) {
			if (fieldType.asParameterizedType().arguments().size() == 1) {
				target = fieldType.asParameterizedType().arguments().get(0);
			}
		} else if (fieldType.kind() == Type.Kind.CLASS) {
			target = fieldType;
		}
		if (target == null || (target.kind() != Type.Kind.CLASS && target.kind() != Type.Kind.PARAMETERIZED_TYPE)) {
			return null;
		}
		String name = target.name().toString();
		if (name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jakarta.")) {
			return null;
		}
		return target.name();
	}

	/**
	 * 增强期加载类(不触发静态初始化),失败返回 null;可选集成的探测会频繁走此路径,仅记 debug 日志
	 */
	static Class<?> loadClassForBuild(String className) {
		ClassLoader loader = Thread.currentThread().getContextClassLoader();
		if (loader == null) {
			loader = SqlToyProcessor.class.getClassLoader();
		}
		try {
			return Class.forName(className.trim(), false, loader);
		} catch (Throwable e) {
			LOGGER.debug("sqltoy: class [{}] is not present at build time", className);
			return null;
		}
	}

	static boolean isClassPresent(String className) {
		return loadClassForBuild(className) != null;
	}
}
