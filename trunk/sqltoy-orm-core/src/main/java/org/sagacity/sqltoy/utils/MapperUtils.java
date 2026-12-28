package org.sagacity.sqltoy.utils;

import java.io.Serializable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import org.sagacity.sqltoy.config.annotation.SqlToyFieldAlias;
import org.sagacity.sqltoy.config.model.DTOEntityMapModel;
import org.sagacity.sqltoy.config.model.DataType;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.model.JdbcTypes;
import org.sagacity.sqltoy.model.Page;
import org.sagacity.sqltoy.model.PropsMapperConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 提供针对sqltoy的DTO到POJO、POJO到DTO的映射工具
 * @author zhongxuchen
 * @version v1.0,Date:2020-08-08
 * @modify Date:2020-09-04 支持VO<->VO,DTO<->DTO,VO<->DTO 的互转
 * @modify Date:2022-10-19 支持对象的多级父类属性的映射
 * @modify Date:2023-05-01 支持多级子对象映射，代码全面改造完全工具类化，无需再依赖SqlToyContext
 * @modify Date:2024-03-15 支持DTO<-->POJO 双向映射中@SqlToyFieldAlias，由gleam反馈
 * @modify Date:2024-05-10 进一步强化对象间映射，增加指定属性映射fieldsMap参数
 */
@SuppressWarnings({ "rawtypes", "unchecked" })
public class MapperUtils {
	/**
	 * 定义日志
	 */
	protected final static Logger logger = LoggerFactory.getLogger(MapperUtils.class);

	/**
	 * 利用缓存来提升匹配效率 update 2026-11-10 由sourceClass的ClassValue承载(条目挂Class自身,类卸载即回收),
	 * 内层key仍含resultType Class以保持"类身份"判定,规避类重载场景命中旧加载器的映射
	 */
	private static final ClassValue<ConcurrentHashMap<List, DTOEntityMapModel>> dtoEntityMapperCache = new ClassValue<ConcurrentHashMap<List, DTOEntityMapModel>>() {
		@Override
		protected ConcurrentHashMap<List, DTOEntityMapModel> computeValue(Class<?> sourceClass) {
			return new ConcurrentHashMap<>();
		}
	};

	// update 2026-11-15 原静态Map<"class=类名;direct=方向",别名映射>:热部署/多classloader下同名类
	// 重新加载后仍命中旧类注解推导出的别名映射(字段别名变更不生效),且类名键常驻;
	// 改为ClassValue按Class承载,from/target两个方向各一个ClassValue,类卸载条目随之回收
	private static final ClassValue<HashMap<String, String>> classFieldAliasFromMap = new ClassValue<HashMap<String, String>>() {
		@Override
		protected HashMap<String, String> computeValue(Class<?> targetClass) {
			return buildClassAliasMap(targetClass, true);
		}
	};

	private static final ClassValue<HashMap<String, String>> classFieldAliasTargetMap = new ClassValue<HashMap<String, String>>() {
		@Override
		protected HashMap<String, String> computeValue(Class<?> targetClass) {
			return buildClassAliasMap(targetClass, false);
		}
	};

	// 递归最大层级
	private static int MAX_RECURSION = 3;

	private MapperUtils() {
	}

	/**
	 * DTO<-->POJO 双向映射
	 * 
	 * @param <T>
	 * @param source
	 * @param resultType
	 * @param ignoreProperties 忽略的属性
	 * @return
	 * @throws RuntimeException
	 */
	@Deprecated
	public static <T extends Serializable> T map(Serializable source, Class<T> resultType, String... ignoreProperties)
			throws RuntimeException {
		return map(source, resultType, new PropsMapperConfig(ignoreProperties).isIgnore(true));
	}

	/**
	 * DTO<-->POJO 双向映射
	 * 
	 * @param <T>
	 * @param source
	 * @param resultType
	 * @param propsMapperConfig 映射属性配置
	 * @return
	 * @throws RuntimeException
	 */
	public static <T extends Serializable> T map(Serializable source, Class<T> resultType,
			PropsMapperConfig propsMapperConfig) throws RuntimeException {
		if (source == null) {
			return null;
		}
		if (resultType == null || BeanUtil.isBaseDataType(resultType)) {
			throw new IllegalArgumentException("resultType can not be null and can not be a base data type!");
		}
		return map(source, resultType, 0, propsMapperConfig);
	}

	@Deprecated
	public static <T extends Serializable> List<T> mapList(List sourceList, Class<T> resultType,
			String... ignoreProperties) throws RuntimeException {
		return mapList(sourceList, resultType, new PropsMapperConfig(ignoreProperties).isIgnore(true));
	}

	/**
	 * List<DTO> <--> List<POJO> 互相映射
	 * 
	 * @param <T>
	 * @param sourceList
	 * @param resultType
	 * @param propsMapperConfig
	 * @return
	 * @throws RuntimeException
	 */
	public static <T extends Serializable> List<T> mapList(List sourceList, Class<T> resultType,
			PropsMapperConfig propsMapperConfig) throws RuntimeException {
		if (sourceList == null) {
			return null;
		}
		if (resultType == null || BeanUtil.isBaseDataType(resultType)) {
			throw new IllegalArgumentException("resultType can not be null and can not be a base data type!");
		}
		// resultType不能是接口和抽象类
		if (Modifier.isAbstract(resultType.getModifiers()) || Modifier.isInterface(resultType.getModifiers())) {
			throw new IllegalArgumentException(
					"resultType [" + resultType.getName() + "] is an abstract class or interface, illegal argument!");
		}
		if (sourceList.isEmpty()) {
			return new ArrayList<>();
		}
		return mapList(sourceList, resultType, 0, propsMapperConfig);
	}

	/**
	 * 分页映射
	 * 
	 * @param <T>
	 * @param sourcePage
	 * @param resultType
	 * @param ignoreProperties 忽略的属性
	 * @return
	 */
	@Deprecated
	public static <T extends Serializable> Page<T> map(Page sourcePage, Class<T> resultType,
			String... ignoreProperties) {
		return map(sourcePage, resultType, new PropsMapperConfig(ignoreProperties).isIgnore(true));
	}

	/**
	 * 分页映射
	 * 
	 * @param <T>
	 * @param sourcePage
	 * @param resultType
	 * @param propsMapperConfig
	 * @return
	 */
	public static <T extends Serializable> Page<T> map(Page sourcePage, Class<T> resultType,
			PropsMapperConfig propsMapperConfig) {
		if (sourcePage == null) {
			return null;
		}
		if (resultType == null || BeanUtil.isBaseDataType(resultType)) {
			throw new IllegalArgumentException("resultType can not be null and can not be a base data type!");
		}
		Page<T> result = new Page<>();
		result.setPageNo(sourcePage.getPageNo());
		result.setPageSize(sourcePage.getPageSize());
		result.setRecordCount(sourcePage.getRecordCount());
		result.setSkipQueryCount(sourcePage.getSkipQueryCount());
		if (sourcePage.getRows() == null || sourcePage.getRows().isEmpty()) {
			return result;
		}
		result.setRows(mapList(sourcePage.getRows(), resultType, propsMapperConfig));
		return result;
	}

	/**
	 * 两个实体对象属性值复制
	 * 
	 * @param source
	 * @param target
	 * @param ignoreProperties 忽略的不参与复制的属性
	 * @throws RuntimeException
	 */
	@Deprecated
	public static void copyProperties(Serializable source, Serializable target, String... ignoreProperties)
			throws RuntimeException {
		copyProperties(source, target, new PropsMapperConfig(ignoreProperties).isIgnore(true));
	}

	/**
	 * 两个实体对象属性值复制
	 * 
	 * @param source
	 * @param target
	 * @param propsMapperConfig new
	 *                          PropsMapperConfig(String...properties).isIgnore(true|false)
	 *                          默认为false
	 * @throws RuntimeException
	 */
	public static void copyProperties(Serializable source, Serializable target, PropsMapperConfig propsMapperConfig)
			throws RuntimeException {
		if (source == null || target == null) {
			return;
		}
		if (BeanUtil.isBaseDataType(source.getClass()) || BeanUtil.isBaseDataType(target.getClass())) {
			throw new IllegalArgumentException(
					"copyProperties<DTO> does not support property mapping for base type objects!");
		}
		List<Serializable> sourceList = new ArrayList<Serializable>();
		sourceList.add(source);
		List<Serializable> targetList = new ArrayList<Serializable>();
		targetList.add(target);
		copyProperties(sourceList, targetList, propsMapperConfig);
	}

	/**
	 * List集合属性映射
	 * 
	 * @param sourceList
	 * @param targetList
	 * @param copyPropsConfig
	 * @throws RuntimeException
	 */
	public static void copyProperties(List sourceList, List targetList, PropsMapperConfig propsMapperConfig)
			throws RuntimeException {
		if (sourceList == null || sourceList.isEmpty()) {
			throw new RuntimeException("copyProperties<List> sourceList is a null or empty object");
		}
		if (targetList == null || targetList.isEmpty()) {
			throw new RuntimeException("copyProperties<List> targetList is a null or empty object");
		}
		if (sourceList.size() != targetList.size()) {
			throw new RuntimeException("copyProperties<List> sourceList size does not equal targetList size, expect ["
					+ sourceList.size() + "] but found [" + targetList.size() + "]!");
		}
		// 容忍null行,提取首个非null元素的类型
		Class sourceClass = getFirstNotNullClass(sourceList);
		Class targetClass = getFirstNotNullClass(targetList);
		if (sourceClass == null || targetClass == null) {
			// 存在一侧全部为null行,无属性可复制
			return;
		}
		if (BeanUtil.isBaseDataType(sourceClass) || BeanUtil.isBaseDataType(targetClass)) {
			throw new IllegalArgumentException(
					"copyProperties<List> does not support property mapping for base type objects!");
		}
		PropsMapperConfig propConfig = (propsMapperConfig == null) ? new PropsMapperConfig() : propsMapperConfig;
		Method[] getMethods;
		Method[] setMethods;
		// 属性参数未定义即表示全部属性匹配
		if (propConfig.isIgnore() || propConfig.getProperties() == null) {
			Object[] getSetMethods = matchGetSetMethods(sourceClass, targetClass, propConfig.getFieldsMap(),
					propConfig.getProperties());
			if (getSetMethods == null) {
				return;
			}
			getMethods = (Method[]) getSetMethods[0];
			setMethods = (Method[]) getSetMethods[1];
		} else {
			// 指定属性映射
			getMethods = BeanUtil.matchGetMethods(sourceClass, propConfig.getProperties());
			HashMap<String, String> aliasMap = new HashMap<>();
			aliasMap.putAll(getClassAliasMap(sourceClass, true));
			aliasMap.putAll(getClassAliasMap(targetClass, false));
			aliasMap.putAll(propConfig.getFieldsMap());
			setMethods = BeanUtil.matchSetMethods(targetClass, getMappedProps(propConfig.getProperties(), aliasMap));
		}
		if (getMethods.length < 1 || setMethods.length < 1) {
			return;
		}
		try {
			List dataSets = invokeGetValues(sourceList, getMethods);
			listToList(dataSets, targetList, setMethods, propConfig.getSkipNull());
		} catch (Exception e) {
			throw new RuntimeException("copyProperties<List> mapping [" + sourceClass.getName() + "-->"
					+ targetClass.getName() + "] failed:" + e.getMessage());
		}
	}

	@Deprecated
	public static void copyProperties(List sourceList, List targetList, String... ignoreProperties)
			throws RuntimeException {
		copyProperties(sourceList, targetList, new PropsMapperConfig(ignoreProperties).isIgnore(true));
	}

	/**
	 * 实现POJO和VO单个对象之间的相互转换和赋值
	 * 
	 * @param <T>
	 * @param source
	 * @param resultType
	 * @param recursionLevel   避免循环递归，默认不能超过3层
	 * @param ignoreProperties
	 * @return
	 * @throws RuntimeException
	 */
	public static <T extends Serializable> T map(Serializable source, Class<T> resultType, int recursionLevel,
			PropsMapperConfig propsMapperConfig) throws RuntimeException {
		// 转成List做统一处理
		List<Serializable> sourceList = new ArrayList<Serializable>();
		sourceList.add(source);
		List<T> result = mapList(sourceList, resultType, recursionLevel, propsMapperConfig);
		if (result == null || result.isEmpty()) {
			return null;
		}
		return result.get(0);
	}

	/**
	 * 实现POJO和VO对象集合之间的相互转换和赋值
	 * 
	 * @param <T>
	 * @param sqlToyContext
	 * @param sourceList
	 * @param targetClass
	 * @param recursionLevel    避免循环递归，默认不能超过3层
	 * @param propsMapperConfig 设置映射属性的模型
	 * @return
	 * @throws RuntimeException
	 */
	public static <T extends Serializable> List<T> mapList(List sourceList, Class<T> targetClass, int recursionLevel,
			PropsMapperConfig propsMapperConfig) throws RuntimeException {
		if (sourceList == null) {
			return null;
		}
		if (sourceList.isEmpty()) {
			return new ArrayList<T>();
		}
		// 容忍null行,提取首个非null元素的类型
		Class sourceClass = getFirstNotNullClass(sourceList);
		if (sourceClass == null) {
			// 全部为null行,返回等长null列表保持下标对齐
			List<T> nullResult = new ArrayList<>(sourceList.size());
			for (int i = 0, n = sourceList.size(); i < n; i++) {
				nullResult.add(null);
			}
			return nullResult;
		}
		Method[] getMethods;
		Method[] setMethods;
		PropsMapperConfig propConfig = (propsMapperConfig == null) ? new PropsMapperConfig() : propsMapperConfig;
		// 属性参数未定义即表示全部属性匹配
		if (propConfig.isIgnore() || propConfig.getProperties() == null) {
			Object[] getSetMethods = matchGetSetMethods(sourceClass, targetClass, propConfig.getFieldsMap(),
					propConfig.getProperties());
			if (getSetMethods == null) {
				return null;
			}
			getMethods = (Method[]) getSetMethods[0];
			setMethods = (Method[]) getSetMethods[1];
		} else {
			// 指定属性映射
			getMethods = BeanUtil.matchGetMethods(sourceClass, propConfig.getProperties());
			HashMap<String, String> aliasMap = new HashMap<>();
			aliasMap.putAll(getClassAliasMap(sourceClass, true));
			aliasMap.putAll(getClassAliasMap(targetClass, false));
			aliasMap.putAll(propConfig.getFieldsMap());
			setMethods = BeanUtil.matchSetMethods(targetClass, getMappedProps(propConfig.getProperties(), aliasMap));
		}
		if (getMethods.length < 1 || setMethods.length < 1) {
			return null;
		}
		try {
			List dataSets = invokeGetValues(sourceList, getMethods);
			return reflectListToBean(dataSets, targetClass, setMethods, recursionLevel);
		} catch (Exception e) {
			logger.error("map/mapList, type:[{}-->{}] mapping operation failed", sourceClass.getName(),
					targetClass.getName(), e);
			throw new RuntimeException("map/mapList mapping [" + sourceClass.getName() + "-->" + targetClass.getName()
					+ "] failed:" + e.getMessage());
		}
	}

	/**
	 * 容忍null行,提取集合中首个非null元素的类型(与invokeGetValues的null行占位约定一致)
	 * 
	 * @param list 对象集合
	 * @return 首个非null元素的Class，集合元素全为null时返回null
	 */
	private static Class getFirstNotNullClass(List list) {
		for (Object item : list) {
			if (item != null) {
				return item.getClass();
			}
		}
		return null;
	}

	/**
	 * 通过映射关系，提取最终的映射属性名称
	 * 
	 * @param sourceProps
	 * @param sourceTargetMap
	 * @return
	 */
	private static String[] getMappedProps(String[] sourceProps, Map<String, String> sourceTargetMap) {
		if (sourceTargetMap == null || sourceTargetMap.isEmpty()) {
			return sourceProps;
		}
		IgnoreKeyCaseMap<String, String> ignoreKeyCaseMap = new IgnoreKeyCaseMap<>(sourceTargetMap);
		int aryLength = sourceProps.length;
		String[] resultProps = new String[aryLength];
		String key;
		for (int i = 0; i < aryLength; i++) {
			key = sourceProps[i];
			if (ignoreKeyCaseMap.containsKey(key)) {
				resultProps[i] = ignoreKeyCaseMap.get(key);
			} else {
				resultProps[i] = key;
			}
		}
		return resultProps;
	}

	/**
	 * 通过get方法获取对象的值放入List中
	 * 
	 * @param sourceList
	 * @param getMethods
	 * @return
	 * @throws Exception
	 */
	private static List invokeGetValues(List sourceList, Method[] getMethods) throws Exception {
		List result = new ArrayList();
		Object row;
		for (int i = 0, n = sourceList.size(); i < n; i++) {
			row = sourceList.get(i);
			if (row != null) {
				List rowData = new ArrayList();
				for (Method method : getMethods) {
					if (method == null) {
						rowData.add(null);
					} else {
						rowData.add(method.invoke(row));
					}
				}
				result.add(rowData);
			} else {
				// null行必须占位,保持结果与sourceList下标对齐,否则后续行的属性值会拷贝到错误的目标对象上
				result.add(null);
			}
		}
		return result;
	}

	/**
	 * 组织构造dto和pojo的映射模型放入缓存，并通过get和set方法调用完成复制过程(比BeanUtils.copyProperties效率高)
	 * 
	 * @param sourceClass
	 * @param resultType
	 * @param fieldsNameMap
	 * @return
	 */
	private static DTOEntityMapModel getDTOEntityMap(Class sourceClass, Class resultType,
			Map<String, String> fieldsNameMap) {
		// 使用TreeMap保证equals的确定性，避免HashMap因hash桶分布不同导致缓存key不一致
		String mapKey = (fieldsNameMap == null || fieldsNameMap.isEmpty()) ? ""
				: new TreeMap<>(fieldsNameMap).toString();
		// update 2026-11-10 key以Class对象为身份组件(List的equals/hashCode逐元素):
		// 类名拼接键在devtools/OSGi等类重载场景会命中旧加载器构建的字段映射且不自愈;
		// 缓存改为按sourceClass的ClassValue承载,条目随sourceClass卸载回收,静态结构不再强引用应用类
		ConcurrentHashMap<List, DTOEntityMapModel> cache = dtoEntityMapperCache.get(sourceClass);
		List key = Arrays.asList(resultType, mapKey);
		DTOEntityMapModel result = cache.get(key);
		if (result == null) {
			result = sourceMapTarget(sourceClass, resultType, fieldsNameMap);
			if (result != null) {
				cache.putIfAbsent(key, result);
			}
		}
		return result;
	}

	/**
	 * 解析2个类之间属性名称相同的方法，建立getXXX 和 setXXX 的映射关系
	 * 
	 * @param fromClass
	 * @param targetClass
	 * @return
	 */
	private static DTOEntityMapModel sourceMapTarget(Class fromClass, Class targetClass,
			Map<String, String> fieldsNameMap) {
		// 不支持基本类型
		if (BeanUtil.isBaseDataType(fromClass) || BeanUtil.isBaseDataType(targetClass)) {
			return null;
		}
		// 是否要匹配别名(两个不同对象之间，属性名称不一致，通过注解提供别名模式进行映射)
		boolean checkAlias = !fromClass.equals(targetClass);
		DTOEntityMapModel result = new DTOEntityMapModel();
		String fieldName;
		SqlToyFieldAlias alias;
		IgnoreKeyCaseMap<String, String> targetPropsMap = new IgnoreKeyCaseMap<String, String>();
		// targetClass类型属性
		Class parentClass = targetClass;
		IgnoreKeyCaseMap<String, String> aliasMap = new IgnoreKeyCaseMap<String, String>();
		// update 2026-11-24 接口的getSuperclass()为null,加null守卫避免遍历到接口时NPE
		while (parentClass != null && !parentClass.equals(Object.class)) {
			for (Field field : parentClass.getDeclaredFields()) {
				fieldName = field.getName();
				// 不同对象，检查是否有别名
				if (checkAlias) {
					alias = field.getAnnotation(SqlToyFieldAlias.class);
					if (alias != null) {
						aliasMap.put(alias.value(), fieldName);
					}
				}
				targetPropsMap.put(fieldName, fieldName);
			}
			parentClass = parentClass.getSuperclass();
		}
		// 将指定的属性名称映射最后放入其中
		if (fieldsNameMap != null && !fieldsNameMap.isEmpty()) {
			aliasMap.putAll(fieldsNameMap);
		}
		// fromClass
		List<String> fromClassProps = new ArrayList<String>();
		List<String> targetProps = new ArrayList<String>();
		// dto以及其所有父类
		parentClass = fromClass;
		String aliasName;
		// update 2026-11-24 接口的getSuperclass()为null,加null守卫避免遍历到接口时NPE
		while (parentClass != null && !parentClass.equals(Object.class)) {
			for (Field field : parentClass.getDeclaredFields()) {
				fieldName = field.getName();
				aliasName = fieldName;
				// 不同对象，检查是否有别名
				if (checkAlias) {
					alias = field.getAnnotation(SqlToyFieldAlias.class);
					if (alias != null) {
						aliasName = alias.value();
					}
				}
				if (!fromClassProps.contains(fieldName)) {
					if (targetPropsMap.containsKey(fieldName)) {
						fromClassProps.add(fieldName);
						targetProps.add(targetPropsMap.get(fieldName));
					} else if (targetPropsMap.containsKey(aliasName)) {
						fromClassProps.add(fieldName);
						targetProps.add(targetPropsMap.get(aliasName));
					} else if (aliasMap.containsKey(fieldName)) {
						fromClassProps.add(fieldName);
						targetProps.add(aliasMap.get(fieldName));
					}
				}
			}
			parentClass = parentClass.getSuperclass();
		}
		// 模型赋值
		result.fromClassName = fromClass.getName();
		result.fromProps = fromClassProps.toArray(new String[0]);
		result.targetClassName = targetClass.getName();
		result.targetProps = targetProps.toArray(new String[0]);
		// 没有匹配的属性
		if (fromClassProps.isEmpty()) {
			return result;
		}
		result.fromGetMethods = BeanUtil.matchGetMethods(fromClass, result.fromProps);
		result.targetSetMethods = BeanUtil.matchSetMethods(targetClass, result.targetProps);
		return result;
	}

	/**
	 * setter元数据缓存：按目标类归属的ClassValue，内层以"setter方法列表"为键(Method.equals按声明类+签名比较)
	 */
	private static final ClassValue<ConcurrentHashMap<List<Method>, Object[]>> SETTER_META = new ClassValue<ConcurrentHashMap<List<Method>, Object[]>>() {
		@Override
		protected ConcurrentHashMap<List<Method>, Object[]> computeValue(Class<?> type) {
			return new ConcurrentHashMap<List<Method>, Object[]>();
		}
	};

	/**
	 * 取setter元数据(方法参数类型名、类型分类、泛型目标类型等)，同一组setter方法只计算一次
	 * 
	 * @param voClass     目标类(仅用于缓存归属)
	 * @param realMethods setter方法数组
	 * @return [参数类型名数组, 类型分类数组, 泛型目标类型数组, 是否List数组, List<T>中T是否非基本类型数组,
	 *         setter原始参数类型数组]
	 */
	private static Object[] getSetterMeta(Class voClass, Method[] realMethods) {
		ConcurrentHashMap<List<Method>, Object[]> cache = SETTER_META.get(voClass);
		List<Method> key = Arrays.asList(realMethods);
		Object[] meta = cache.get(key);
		if (meta == null) {
			meta = buildSetterMeta(realMethods);
			cache.putIfAbsent(key, meta);
		}
		return meta;
	}

	/**
	 * 计算setter元数据(逻辑与原实现逐字一致，只是改为按方法列表只执行一次)
	 */
	private static Object[] buildSetterMeta(Method[] realMethods) {
		int indexSize = realMethods.length;
		String[] methodTypes = new String[indexSize];
		int[] methodTypeValues = new int[indexSize];
		Class[] methodGenTypes = new Class[indexSize];
		Boolean[] isList = new Boolean[indexSize];
		// 判断List<T> 场景泛型是否是基本类型
		Boolean[] notListBaseType = new Boolean[indexSize];
		// update 2026-11-24
		// 缓存setter原始参数类型,热路径直接读数组,避免每单元格多次getParameterTypes()clone整个数组
		Class[] methodParamTypes = new Class[indexSize];
		Class methodType;
		// 自动适配属性的数据类型
		for (int i = 0; i < indexSize; i++) {
			isList[i] = Boolean.FALSE;
			notListBaseType[i] = Boolean.TRUE;
			if (null != realMethods[i]) {
				methodType = realMethods[i].getParameterTypes()[0];
				methodParamTypes[i] = methodType;
				methodTypes[i] = methodType.getTypeName();
				methodTypeValues[i] = DataType.getType(methodType);
				// 非普通类型、非枚举、非Map(DTO)
				if ((methodTypeValues[i] == DataType.objectType || methodTypeValues[i] == DataType.listType
						|| methodTypeValues[i] == DataType.setType) && !methodType.isEnum()
						&& !Map.class.isAssignableFrom(methodType)) {
					methodGenTypes[i] = methodType;
				}
				// 泛型
				if (realMethods[i].getGenericParameterTypes()[0] instanceof ParameterizedType) {
					methodType = (Class) ((ParameterizedType) realMethods[i].getGenericParameterTypes()[0])
							.getActualTypeArguments()[0];
					methodGenTypes[i] = methodType;
					// 非基本类型、非List、非Map、非枚举、非数组
					if (!BeanUtil.isBaseDataType(methodType) && !List.class.equals(methodType)
							&& !ArrayList.class.equals(methodType) && !methodType.isEnum()
							&& !Map.class.isAssignableFrom(methodType) && !methodType.isArray()) {
						notListBaseType[i] = Boolean.FALSE;
					}
					if (methodParamTypes[i].equals(List.class) || methodParamTypes[i].equals(ArrayList.class)) {
						isList[i] = Boolean.TRUE;
					}
				}
			}
		}
		return new Object[] { methodTypes, methodTypeValues, methodGenTypes, isList, notListBaseType,
				methodParamTypes };
	}

	// 提取映射对应的methods
	/**
	 * 利用java.lang.reflect并结合页面的property， 从对象中取出对应方法的值，组成一个List
	 * 
	 * @param dataSet
	 * @param voClass
	 * @param realMethods
	 * @param recursionLevel 递归层级
	 * @return
	 * @throws Exception
	 */
	private static List reflectListToBean(List dataSet, Class voClass, Method[] realMethods, int recursionLevel)
			throws Exception {
		List result = new ArrayList();
		// update 2026-11-24 setter元数据按"方法列表"缓存一次(原先每次调用重算:嵌套映射时每个父行都要重算一遍,
		// 实测12个属性约0.9µs/次,10万父行×1子对象由215ms降到137ms)。元数据只依赖方法列表,是只读常量;
		// 缓存挂ClassValue(按目标类归属)避免静态Map钉住应用类,方法列表作为键(Method.equals按声明类+签名比较,可跨调用复用)
		Object[] meta = getSetterMeta(voClass, realMethods);
		String[] methodTypes = (String[]) meta[0];
		int[] methodTypeValues = (int[]) meta[1];
		Class[] methodGenTypes = (Class[]) meta[2];
		Boolean[] isList = (Boolean[]) meta[3];
		Boolean[] notListBaseType = (Boolean[]) meta[4];
		Class[] methodParamTypes = (Class[]) meta[5];
		int size;
		Object bean;
		List row;
		List cellList;
		Object cellData = null;
		Object convertData = null;
		PropsMapperConfig emptyConfig = new PropsMapperConfig();
		for (int i = 0, end = dataSet.size(); i < end; i++) {
			row = (List) dataSet.get(i);
			if (row != null) {
				// update 2026-9-14 走BeanUtil.newBean的无参构造器缓存(原逐行getDeclaredConstructor)
				bean = BeanUtil.newBean(voClass);
				size = row.size();
				for (int j = 0; j < size; j++) {
					cellData = row.get(j);
					if (cellData != null && realMethods[j] != null) {
						// 基本类型
						if (methodTypeValues[j] != DataType.objectType && methodTypeValues[j] != DataType.listType
								&& methodTypeValues[j] != DataType.setType) {
							realMethods[j].invoke(bean, BeanUtil.convertType(cellData, JdbcTypes.OTHER,
									methodTypeValues[j], methodTypes[j]));
						} // List<DTO>
						else if (methodGenTypes[j] != null && (cellData instanceof List) && isList[j]) {
							cellList = (List) cellData;
							if (!cellList.isEmpty()) {
								if (!notListBaseType[j] && recursionLevel < MAX_RECURSION) {
									// 类型映射
									List subItems = mapList((List) cellData, methodGenTypes[j], recursionLevel + 1,
											emptyConfig);
									if (subItems != null && !subItems.isEmpty()) {
										realMethods[j].invoke(bean, subItems);
									}
								}
								// 基本类型或特殊类型
								else if (cellList.get(0) != null
										&& cellList.get(0).getClass().equals(methodGenTypes[j])) {
									realMethods[j].invoke(bean, cellList);
								}
							}
						} // update 2026-11-24 值已是字段类型的子类/实现(IS-A)时直接赋值,保留子类实例;
							// 修复Map<-HashMap、Number<-Integer、Object<-String、raw
							// List<-ArrayList等被静默丢弃或递归映射接口NPE。
							// 值的类型与字段类型相同时不在这里赋值,仍走下面的DTO->DTO递归映射产生副本(保持原有行为:
							// 映射结果不与源对象共用嵌套对象)；但字段类型没有无参构造(如不可变对象、非静态内部类)时递归映射
							// 必然失败(原先整个映射抛异常或属性被丢弃),同样直接赋值
						else if (methodParamTypes[j].isAssignableFrom(cellData.getClass())
								&& (!methodParamTypes[j].equals(cellData.getClass())
										|| BeanUtil.cachedNoArgConstructor(methodParamTypes[j]) == null)) {
							realMethods[j].invoke(bean, cellData);
						} // DTO->DTO 对象之间转换
						else if (recursionLevel < MAX_RECURSION && methodGenTypes[j] != null
								&& (cellData instanceof Serializable)) {
							convertData = map((Serializable) cellData, methodGenTypes[j], recursionLevel + 1,
									emptyConfig);
							if (convertData != null) {
								realMethods[j].invoke(bean, convertData);
							} // update 2026-11-24 递归映射不出结果(如集合类、Locale等没有成对get/set属性的类,原先属性被静默丢弃),
								// 而值本身可以赋给字段类型时,直接赋值
							else if (methodParamTypes[j].isAssignableFrom(cellData.getClass())) {
								realMethods[j].invoke(bean, cellData);
							}
						} // 类型相同直接赋值
						else if (cellData.getClass().getTypeName().equals(methodTypes[j])) {
							realMethods[j].invoke(bean, cellData);
						}
					}
				}
				result.add(bean);
			} else {
				// null行占位,保持结果与sourceList下标对齐(与invokeGetValues约定一致)
				result.add(null);
			}
		}
		return result;
	}

	/**
	 * List和List属性映射，只支持基本类型和类型相同的属性映射
	 * 
	 * @param dataSet
	 * @param targetList
	 * @param realMethods
	 * @param skipNull
	 * @throws Exception
	 */
	private static void listToList(List dataSet, List targetList, Method[] realMethods, boolean skipNull)
			throws Exception {
		int indexSize = realMethods.length;
		String[] methodTypes = new String[indexSize];
		int[] methodTypeValues = new int[indexSize];
		// update 2026-11-24 缓存setter原始参数类型,热路径直接读数组,避免每单元格getParameterTypes()clone数组
		Class[] methodParamTypes = new Class[indexSize];
		Class methodType;
		// 自动适配属性的数据类型
		for (int i = 0; i < indexSize; i++) {
			if (null != realMethods[i]) {
				methodType = realMethods[i].getParameterTypes()[0];
				methodParamTypes[i] = methodType;
				methodTypes[i] = methodType.getTypeName();
				methodTypeValues[i] = DataType.getType(methodType);
			}
		}
		int size;
		Object bean;
		List row;
		Object cellData = null;
		for (int i = 0, end = dataSet.size(); i < end; i++) {
			row = (List) dataSet.get(i);
			if (row != null) {
				bean = targetList.get(i);
				size = row.size();
				for (int j = 0; j < size; j++) {
					cellData = row.get(j);
					if (realMethods[j] != null) {
						if (cellData != null) {
							// 基本类型
							if (methodTypeValues[j] != DataType.objectType && methodTypeValues[j] != DataType.listType
									&& methodTypeValues[j] != DataType.setType) {
								realMethods[j].invoke(bean, BeanUtil.convertType(cellData, JdbcTypes.OTHER,
										methodTypeValues[j], methodTypes[j]));
							} // update 2026-11-24 值可赋值给字段类型(含子类/实现)即直接赋值,修复Map/Number/Object/List子类丢失
							else if (methodParamTypes[j].isAssignableFrom(cellData.getClass())) {
								realMethods[j].invoke(bean, cellData);
							}
						} else if (!skipNull) {
							realMethods[j].invoke(bean, BeanUtil.convertType(cellData, JdbcTypes.OTHER,
									methodTypeValues[j], methodTypes[j]));
						}
					}
				}
			}
		}
	}

	/**
	 * 两个类属性匹配，获取对应的getMehtod和setMethod
	 * 
	 * @param sourceClass
	 * @param targetClass
	 * @param fieldsNameMap
	 * @param ignoreProperties
	 * @return
	 */
	private static Object[] matchGetSetMethods(Class sourceClass, Class targetClass, Map<String, String> fieldsNameMap,
			String... ignoreProperties) {
		DTOEntityMapModel mapModel = getDTOEntityMap(sourceClass, targetClass, fieldsNameMap);
		if (mapModel == null || mapModel.fromGetMethods == null || mapModel.targetSetMethods == null) {
			return null;
		}
		Method[] getMethods = mapModel.fromGetMethods;
		Method[] setMethods = mapModel.targetSetMethods;
		// 判断get方法和set方法是否都是null，都是null无需进行后续操作
		boolean getAllNull = true;
		boolean setAllNull = true;
		for (int i = 0, n = getMethods.length; i < n; i++) {
			if (getMethods[i] != null) {
				getAllNull = false;
			}
			if (setMethods[i] != null) {
				setAllNull = false;
			}
		}
		// get方法或set方法都为null,表示是一些类似serialVersionUID类的公共属性，直接返回null
		if (getAllNull || setAllNull) {
			return null;
		}
		// 不做映射处理的属性，针对targetClass
		if (ignoreProperties != null && ignoreProperties.length > 0) {
			List<Method> getRealMethods = new ArrayList<Method>();
			List<Method> setRealMethods = new ArrayList<Method>();
			String methodName;
			String ignorePropLow;
			Class paramType;
			boolean skip;
			List<String> ignoreProps = new ArrayList<String>();
			for (String ignoreProp : ignoreProperties) {
				ignoreProps.add(ignoreProp.toLowerCase(Locale.ROOT));
			}
			// 以set方法为映射主体
			for (int i = 0, n = setMethods.length; i < n; i++) {
				if (setMethods[i] != null) {
					methodName = setMethods[i].getName().toLowerCase(Locale.ROOT);
					paramType = setMethods[i].getParameterTypes()[0];
					skip = false;
					for (int j = 0; j < ignoreProps.size(); j++) {
						ignorePropLow = ignoreProps.get(j);
						// boolean 类型去除is
						if (methodName.equals("set".concat(ignorePropLow))
								|| (ignorePropLow.startsWith("is") && paramType.equals(boolean.class)
										&& methodName.equals("set".concat(ignorePropLow.substring(2))))) {
							skip = true;
							// 移除匹配上的属性，避免下次继续匹配
							ignoreProps.remove(j);
							j--;
							break;
						}
					}
					if (!skip) {
						getRealMethods.add(getMethods[i]);
						setRealMethods.add(setMethods[i]);
					}
				}
			}
			if (setRealMethods.size() == 0) {
				logger.warn(
						"the count of finally mapped properties is zero, all matched properties are filtered, please check whether ignoreProperties is correct!");
				return null;
			}
			getMethods = new Method[setRealMethods.size()];
			setMethods = new Method[setRealMethods.size()];
			getRealMethods.toArray(getMethods);
			setRealMethods.toArray(setMethods);
		}
		Object[] result = new Object[2];
		result[0] = getMethods;
		result[1] = setMethods;
		return result;
	}

	/**
	 * 提取对象中@SqlToyFieldAlias 属性跟其他对象映射关系
	 * 
	 * @param targetClass
	 * @param doFrom
	 * @return
	 */
	private static HashMap<String, String> getClassAliasMap(Class targetClass, boolean doFrom) {
		return doFrom ? classFieldAliasFromMap.get(targetClass) : classFieldAliasTargetMap.get(targetClass);
	}

	/**
	 * 解析类(含父类)字段上的@SqlToyFieldAlias注解生成别名映射
	 * 
	 * @param targetClass
	 * @param doFrom      true:字段名->别名; false:别名->字段名
	 * @return
	 */
	private static HashMap<String, String> buildClassAliasMap(Class targetClass, boolean doFrom) {
		HashMap<String, String> aliasMap = new HashMap<String, String>();
		Class parentClass = targetClass;
		SqlToyFieldAlias alias;
		// update 2026-11-24 接口的getSuperclass()为null,加null守卫避免遍历到接口时NPE
		while (parentClass != null && !parentClass.equals(Object.class)) {
			for (Field field : parentClass.getDeclaredFields()) {
				// 不同对象，检查是否有别名
				alias = field.getAnnotation(SqlToyFieldAlias.class);
				if (alias != null) {
					if (doFrom) {
						aliasMap.put(field.getName(), alias.value());
					} else {
						aliasMap.put(alias.value(), field.getName());
					}
				}
			}
			parentClass = parentClass.getSuperclass();
		}
		return aliasMap;
	}
}