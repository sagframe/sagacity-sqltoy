package org.sagacity.sqltoy.config;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.sagacity.sqltoy.SqlToyConstants;
import org.sagacity.sqltoy.SqlToyContext;
import org.sagacity.sqltoy.config.annotation.BusinessId;
import org.sagacity.sqltoy.config.annotation.Column;
import org.sagacity.sqltoy.config.annotation.DataVersion;
import org.sagacity.sqltoy.config.annotation.Entity;
import org.sagacity.sqltoy.config.annotation.Foreign;
import org.sagacity.sqltoy.config.annotation.Id;
import org.sagacity.sqltoy.config.annotation.Index;
import org.sagacity.sqltoy.config.annotation.Indexes;
import org.sagacity.sqltoy.config.annotation.MppTable;
import org.sagacity.sqltoy.config.annotation.OneToMany;
import org.sagacity.sqltoy.config.annotation.OneToOne;
import org.sagacity.sqltoy.config.annotation.Partition;
import org.sagacity.sqltoy.config.annotation.PartitionDef;
import org.sagacity.sqltoy.config.annotation.PartitionKey;
import org.sagacity.sqltoy.config.annotation.Secure;
import org.sagacity.sqltoy.config.annotation.SecureConfig;
import org.sagacity.sqltoy.config.annotation.Sharding;
import org.sagacity.sqltoy.config.annotation.Strategy;
import org.sagacity.sqltoy.config.annotation.Tenant;
import org.sagacity.sqltoy.config.model.DataVersionConfig;
import org.sagacity.sqltoy.config.model.EntityMeta;
import org.sagacity.sqltoy.config.model.FieldMeta;
import org.sagacity.sqltoy.config.model.FieldSecureConfig;
import org.sagacity.sqltoy.config.model.ForeignModel;
import org.sagacity.sqltoy.config.model.GeneratedType;
import org.sagacity.sqltoy.config.model.IndexModel;
import org.sagacity.sqltoy.config.model.MppTableMeta;
import org.sagacity.sqltoy.config.model.NotGeneratedColMeta;
import org.sagacity.sqltoy.config.model.PKStrategy;
import org.sagacity.sqltoy.config.model.PartitionMeta;
import org.sagacity.sqltoy.config.model.ShardingConfig;
import org.sagacity.sqltoy.config.model.ShardingStrategyConfig;
import org.sagacity.sqltoy.config.model.TableCascadeModel;
import org.sagacity.sqltoy.model.IgnoreCaseSet;
import org.sagacity.sqltoy.model.IgnoreKeyCaseMap;
import org.sagacity.sqltoy.model.SecureType;
import org.sagacity.sqltoy.plugins.id.IdGenerator;
import org.sagacity.sqltoy.utils.BeanUtil;
import org.sagacity.sqltoy.utils.NativeTypeUtils;
import org.sagacity.sqltoy.utils.ReservedWordsUtil;
import org.sagacity.sqltoy.utils.SqlUtil;
import org.sagacity.sqltoy.utils.StringUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * @project sagacity-sqltoy
 * @description 通过注解解析实体对象,得到其跟数据库表的对应关系,并形成相应表增删改查的语句
 * @author zhongxuchen
 * @version v1.0,Date:2012-06-01
 * @modify Date:2017-10-13 分解之前的parseEntityMeta大方法,进行代码优化
 * @modify Date:2018-01-22 增加业务主键配置策略
 * @modify Date:2018-09-06 优化增强业务主键配置策略
 * @modify Date:2019-08-10 优化字段的解析,避免在子类中定义属性覆盖了父类导致数据库字段失效现象,同时优化部分代码
 * @modify Date:2020-07-29 修复OneToMany解析时编写错误,由智客软件反馈
 * @modify Date:2022-09-23 增加@DataVersion数据版本功能
 * @modify Date:2022-10-12 修复cascade解析存在的两个对象相互级联死循环问题以及支持一个对象级联多次相同对象，由俊华反馈
 * @modify Date:2024-07-18 增加对4.x早期版本主键策略被修改包路径的兼容处理
 */
@SuppressWarnings({ "rawtypes", "unchecked" })
public class EntityManager {
	/**
	 * 定义全局日志
	 */
	protected final static Logger logger = LoggerFactory.getLogger(EntityManager.class);

	/**
	 * 存放主键生成策略实例 update 2026-11-15 static改为实例字段:原JVM级共享导致首个解析实体的上下文独占初始化生成器
	 * (RedisIdGenerator经initialize绑定该上下文的redisTemplate),后续上下文containsKey短路跳过
	 * 初始化而串用首个上下文的连接工厂(quickstart CI实测:Lesson01的嵌入式redis被无视,save走了
	 * 主上下文无redis的STOPPED工厂报"LettuceConnectionFactory has been
	 * STOPPED");EntityManager 本为每SqlToyContext一份,元数据缓存entitysMetaMap亦为实例级,生成器随上下文走;
	 * 与cascadeModels改ClassValue同族的"静态结构持有上下文资源"治理;无状态生成器行为不变
	 */
	private IgnoreKeyCaseMap<String, IdGenerator> IdGeneratorsInstance = new IgnoreKeyCaseMap<String, IdGenerator>();

	/**
	 * 定义常用的主键生成方式类名称
	 */
	private static HashMap<String, String> IdGeneratorsMap = new HashMap<String, String>() {
		private static final long serialVersionUID = 3964534243191167226L;
		{
			// 13位当前毫秒+6位纳秒+3位主机ID 构成的22位不重复且有序的ID
			put("default", "DefaultIdGenerator");
			// 32位uuid(2025-12-24 改进为uuid v7版本)
			put("uuid", "UUIDGenerator");
			put("ulid", "ULIDGenerator");
			put("redis", "RedisIdGenerator");
			// 26位
			put("nanotime", "NanoTimeIdGenerator");
			// 19位雪花算法
			put("snowflake", "SnowflakeIdGenerator");
			// default的命名容错
			put("defaultidgenerator", "DefaultIdGenerator");
			put("defaultgenerator", "DefaultIdGenerator");
			put("nanotimeidgenerator", "NanoTimeIdGenerator");
			// 雪花算法命名容错
			put("snowflakeidgenerator", "SnowflakeIdGenerator");
			put("uuidgenerator", "UUIDGenerator");
			put("ulidgenerator", "ULIDGenerator");
			put("redisidgenerator", "RedisIdGenerator");
		}
	};

	/**
	 * id产生器的包路径(针对类名补充包路径，直接包含了包路径的除外)
	 */
	private static final String IdGeneratorPackage = "org.sagacity.sqltoy.plugins.id.impl.";
	// 历史id主键策略的包路径，5.x版本开始剔除了兼容处理，2024-7-16日增加了兼容处理
	private static final String IdGeneratorOldPackage = "org.sagacity.sqltoy.plugin.id.";
	private static final String IdGeneratorOldPackage_v1 = "org.sagacity.sqltoy.plugins.id.";

	/**
	 * 扫描的包(非必要配置项，sqltoy采取即用即载)
	 */
	private String[] packagesToScan;

	/**
	 * 是否循环迭代下级包目录
	 */
	private boolean recursive = true;

	/**
	 * 指定的entity class(非必要配置项，sqltoy采取即用即载)
	 */
	private String[] annotatedClasses;

	/**
	 * 存放每个对象跟数据库表的关系信息
	 */
	private ConcurrentHashMap<String, EntityMeta> entitysMetaMap = new ConcurrentHashMap<String, EntityMeta>();

	/**
	 * 存放表名称对应实体对象类名称，再结合entitysMetaMap获取对象的entityMeta
	 */
	private ConcurrentHashMap<String, String> tableEntityNameMap = new ConcurrentHashMap<String, String>();

	/**
	 * 非sqltoy entity类,一般指仅用于查询作为返回结果的VO
	 */
	private ConcurrentHashMap<String, String> notEntityMap = new ConcurrentHashMap<String, String>();

	/**
	 * 判断是否是实体对象
	 * 
	 * @param sqlToyContext
	 * @param voClass
	 * @return
	 */
	public boolean isEntity(SqlToyContext sqlToyContext, Class voClass) {
		if (voClass == null || voClass.equals(Object.class)) {
			return false;
		}
		Class entityClass = BeanUtil.getEntityClass(voClass);
		String className = entityClass.getName();
		if (notEntityMap.containsKey(className)) {
			return false;
		}
		if (entitysMetaMap.containsKey(className)) {
			return true;
		}
		// update 2026-9-14 非实体负缓存改由 parseEntityMeta 在“确定无@Entity注解”时写入:原形态在此处无条件写入,
		// 而 parseEntityMeta 解析抛异常时(isWarn=false)同样返回null,导致启动早期bean未就绪
		// 等瞬时故障被当成“非实体”永久缓存(直到重启都无法纠正)
		EntityMeta entityMeta = parseEntityMeta(sqlToyContext, entityClass, false, false);
		return entityMeta != null;
	}

	/**
	 * 获取Entity类的对应数据库表信息，如：查询、修改、插入sql、对象属性跟表字段之间的关系等信息
	 * 
	 * @param sqlToyContext
	 * @param voClass
	 * @return
	 */
	public EntityMeta getEntityMeta(SqlToyContext sqlToyContext, Class voClass) {
		if (voClass == null || voClass.equals(Object.class)) {
			return null;
		}
		Class entityClass = BeanUtil.getEntityClass(voClass);
		String className = entityClass.getName();
		EntityMeta entityMeta = entitysMetaMap.get(className);
		// update 2017-11-27 增加在使用对象时动态解析的功能,因此可以不用配置packagesToScan和annotatedClasses
		if (entityMeta == null) {
			entityMeta = parseEntityMeta(sqlToyContext, entityClass, true, false);
			if (entityMeta == null) {
				throw new IllegalArgumentException("The object:[".concat(className).concat(
						" ] is not an @Entity entity POJO, sqltoy entity must be annotated with @Entity/@Id, please check!"));
			} // update 2022-10-24 加强提示，避免一些手工编写pojo情景遇到问题不知所措(手工编写是因为根本不了解quickvo的特性)
			else if (entityMeta.getFieldsArray(false) == null || entityMeta.getFieldsArray(false).length == 0) {
				throw new RuntimeException("The object:[".concat(className).concat(
						" ] has no @Column configuration, unable to map POJO fields to database columns, please generate the POJO with quickvo!"));
			}
		}
		return entityMeta;
	}

	/**
	 * 初始化加载扫描entity类，解析实体类跟数据库之间的关系，并生成相应的数据库操作信息
	 * 
	 * @param sqlToyContext
	 * @throws Exception
	 */
	public void initialize(SqlToyContext sqlToyContext) throws Exception {
		Set<Class<?>> entities = new LinkedHashSet<Class<?>>();
		// 扫描并获取包以及包下层包中的sqltoy entity对象
		if (packagesToScan != null && packagesToScan.length > 0) {
			for (String pkg : this.packagesToScan) {
				List entitys = EntityScanner.scanEntityClasses(pkg.trim(), recursive, "UTF-8");
				if (entitys != null && !entitys.isEmpty()) {
					entities.addAll(entitys);
				} else {
					logger.warn(
							"no entity classes annotated with @Entity or @SqlToyEntity were matched in the sqltoy pojo scan path:{}!",
							pkg);
				}
			}
		}
		// 加载直接指定的sqltoy entity对象
		if (annotatedClasses != null && annotatedClasses.length > 0) {
			Class entityClass;
			for (String annotationClass : annotatedClasses) {
				try {
					entityClass = Thread.currentThread().getContextClassLoader().loadClass(annotationClass);
					if (EntityScanner.isSqlToyEntity(entityClass)) {
						entities.add(entityClass);
					}
				} catch (ClassNotFoundException e) {
					logger.error("initialize method execution failed", e);
				}
			}
		}
		// 解析entity对象的注解并放入缓存
		for (Class entityClass : entities) {
			parseEntityMeta(sqlToyContext, entityClass, true, false);
		}
	}

	/**
	 * 解析sqltoy entity对象获取其跟数据库相关的配置信息
	 * 
	 * @param sqlToyContext
	 * @param entityClass
	 * @param isWarn        当不是entity实体bean时是否进行日志提示
	 * @param forCascade    针对级联内部解析
	 * @return
	 */
	public synchronized EntityMeta parseEntityMeta(SqlToyContext sqlToyContext, Class entityClass, boolean isWarn,
			boolean forCascade) {
		if (entityClass == null || entityClass.equals(Object.class) || entityClass.equals(Map.class)) {
			return null;
		}
		String className = entityClass.getName();
		// 避免重复解析
		if (entitysMetaMap.containsKey(className)) {
			return entitysMetaMap.get(className);
		}
		EntityMeta entityMeta = null;
		try {
			Class realEntityClass = entityClass;
			Entity entity = null;
			// 数据版本
			DataVersion dataVersion = null;
			// 租户
			Tenant tenant = null;
			while (!realEntityClass.equals(Object.class)) {
				entity = (Entity) realEntityClass.getAnnotation(Entity.class);
				if (dataVersion == null) {
					dataVersion = (DataVersion) realEntityClass.getAnnotation(DataVersion.class);
				}
				if (tenant == null) {
					tenant = (Tenant) realEntityClass.getAnnotation(Tenant.class);
				}
				if (entity != null) {
					break;
				}
				realEntityClass = realEntityClass.getSuperclass();
			}
			// 是实体类则开始解析类上的其它注解配置
			if (entity != null) {
				entityMeta = new EntityMeta();
				entityMeta.setEntityClass(realEntityClass);
				// 表名
				// update 2026-11-29 支持ignoreEntitySchema:切库部署时忽略实体配置的schema(含tableName
				// 形如"schema.table"的隐含schema),统一依赖连接默认schema;解析期直接短路,
				// 使CRUD、级联、分表、ddl存在性检查、外键排序等所有下游自然走无schema路径
				if (isIgnoreEntitySchema(sqlToyContext)) {
					entityMeta.setTableName(stripSchemaPrefix(entity.tableName()));
				} else {
					entityMeta.setTableName(entity.tableName());
					if (StringUtil.isNotBlank(entity.schema())) {
						entityMeta.setSchema(entity.schema());
					}
				}
				entityMeta.setTableComment(entity.comment());
				// 主键约束(已经废弃)
				if (StringUtil.isNotBlank(entity.pk_constraint())) {
					entityMeta.setPkConstraint(entity.pk_constraint());
				}
				if (tenant != null && !"".equals(tenant.field())) {
					entityMeta.setTenantField(tenant.field());
				}
				// 解析Entity包含的字段信息
				Field[] allFields = parseAllFields(entityClass);
				// 排除主键的字段信息
				List<String> rejectIdFieldList = new ArrayList<String>();
				// 表的所有字段
				List<String> fieldList = new ArrayList<String>();
				// 主键
				List<String> idList = new ArrayList<String>();
				// 解析主键
				parseIdFileds(idList, allFields);
				// 构造按照主键获取单条记录的sql,以:named形式
				StringBuilder loadNamedWhereSql = new StringBuilder("");
				// where 主键字段=? 形式，用于构建delete功能操作的sql
				StringBuilder loadArgWhereSql = new StringBuilder("");
				List<String> allColumnNames = new ArrayList<String>();
				String dataVersionField = null;
				for (Field field : allFields) {
					// 解析对象字段属性跟数据库表字段的对应关系
					parseFieldMeta(sqlToyContext, entityMeta, field, rejectIdFieldList, allColumnNames,
							loadNamedWhereSql, loadArgWhereSql);
					if (dataVersion == null) {
						dataVersion = (DataVersion) field.getAnnotation(DataVersion.class);
						if (dataVersion != null) {
							dataVersionField = field.getName();
						}
					}
					// 字段上判断租户
					if (tenant == null) {
						tenant = (Tenant) field.getAnnotation(Tenant.class);
						if (tenant != null) {
							entityMeta.setTenantField(field.getName());
						}
					}
				}
				// 设置数据库表所有字段信息
				StringBuilder allColNames = new StringBuilder();
				for (int i = 0; i < allColumnNames.size(); i++) {
					if (i > 0) {
						allColNames.append(",");
					}
					allColNames.append(ReservedWordsUtil.convertWord(allColumnNames.get(i), null));
				}
				entityMeta.setAllColumnNames(allColNames.toString());
				// update 2019-12-9 表全量查询语句:将原先 select * 改成 select 具体字段
				entityMeta.setLoadAllSql("select ".concat(entityMeta.getAllColumnNames()).concat(" from ")
						.concat(entityMeta.getSchemaTable(null, null)));
				entityMeta.setIdArgWhereSql(loadArgWhereSql.toString());
				entityMeta.setIdNameWhereSql(loadNamedWhereSql.toString());
				// 排除主键外的字段
				if (rejectIdFieldList.size() > 0) {
					entityMeta.setRejectIdFieldArray(rejectIdFieldList.toArray(new String[0]));
					fieldList.addAll(rejectIdFieldList);
				}
				// 计算列放在开始位置、主键必须放在fieldList最后面，
				// 影响到insert，update等语句
				if (idList.size() > 0) {
					entityMeta.setIdArray(idList.toArray(new String[0]));
					fieldList.addAll(idList);
					// 注解未定义load sql则提供主键为条件的查询为loadsql
					if (StringUtil.isBlank(entityMeta.getLoadSql(null))) {
						entityMeta.setLoadSql(entityMeta.getLoadAllSql().concat(loadNamedWhereSql.toString()));
					}
				}
				// 内部存在逻辑设置allFields
				entityMeta.setFieldsArray(fieldList.toArray(new String[0]));
				// 设置字段类型和默认值
				parseFieldTypeAndDefault(entityMeta);
				// 解析sharding策略
				parseSharding(entityMeta, entityClass);
				// 解析加解密配置
				parseSecureConfig(entityMeta, entityClass);
				// 解析索引
				parseIndexes(entityMeta, entityClass);
				// 解析分区策略
				parsePartition(entityMeta, entityClass);
				// 解析MPP表引擎元数据
				parseMppTable(entityMeta, entityClass);
				// 过滤计算列 add 2026-4-30
				processNotGeneratedColMeta(entityMeta);
				// 数据版本
				if (dataVersion != null) {
					if (dataVersionField == null) {
						dataVersionField = dataVersion.field();
					}
					FieldMeta fieldMeta = entityMeta.getFieldMeta(dataVersionField);
					if (fieldMeta != null) {
						DataVersionConfig dataVersionConfig = new DataVersionConfig();
						dataVersionConfig.setField(dataVersionField);
						// 202209181至少9位数字(yyyyMMdd+流水号)才能作为数据版本号)
						if (dataVersion.startDate() && fieldMeta.getLength() > 8) {
							dataVersionConfig.setStartDate(true);
						}
						entityMeta.setDataVersion(dataVersionConfig);
					} else {
						throw new RuntimeException("@DataVersion(field=" + dataVersionField
								+ ") has no corresponding property in POJO class:" + className + ", please check!");
					}
				}
				// 校验@Tenant(field="fieldName") 配置的正确性
				if (entityMeta.getTenantField() != null
						&& entityMeta.getFieldMeta(entityMeta.getTenantField()) == null) {
					throw new RuntimeException("@Tenant(field=" + entityMeta.getTenantField()
							+ ") has no corresponding property in POJO class:" + className + ", please check!");
				}
				// 判断是否为级联解析,级联解析无需再进行下级级联解析
				if (!forCascade) {
					// oneToMany和oneToOne解析
					for (Field field : allFields) {
						parseCascade(sqlToyContext, entityMeta, field, idList);
					}
					// 设置级联关联对象类型
					if (!entityMeta.getCascadeModels().isEmpty()) {
						Class[] cascadeTypes = new Class[entityMeta.getCascadeModels().size()];
						for (int i = 0; i < entityMeta.getCascadeModels().size(); i++) {
							cascadeTypes[i] = entityMeta.getCascadeModels().get(i).getMappedType();
						}
						entityMeta.setCascadeTypes(cascadeTypes);
					}
				}
			}
		} catch (Exception e) {
			if (isWarn) {
				logger.error(
						"error occurred while parsing entity:[{}], please check whether its annotations are correct! error message:{}",
						className, e.getMessage(), e);
				throw e;
			} else {
				return null;
			}
		}
		// 非内部级联解析，放入map缓存
		if (!forCascade) {
			if (entityMeta != null) {
				entitysMetaMap.put(className, entityMeta);
				tableEntityNameMap.put(entityMeta.getTableName().toLowerCase(java.util.Locale.ROOT), className);
			} else {
				// update 2026-9-14 能走到此处说明解析正常结束、只是类(含父类)没有@Entity注解,属确定性的“非实体”,
				// 才落负缓存;解析过程抛异常的场景在catch中直接return null,不得落负缓存,
				// 否则瞬时故障(如启动早期主键生成器bean未就绪)会被永久判定为非实体
				notEntityMap.put(className, "1");
				if (isWarn) {
					logger.warn(
							"sqltoy entity:{} is not annotated with @Entity, which indicates it is not an entity class, please check!",
							className);
				}
			}
		}
		return entityMeta;
	}

	/**
	 * 解析分库分表策略
	 * 
	 * @param entityMeta
	 * @param entityClass
	 */
	private void parseSharding(EntityMeta entityMeta, Class entityClass) {
		Class classType = entityClass;
		Sharding sharding = null;
		// 增加递归对父类检测
		while (classType != null && !classType.equals(Object.class)) {
			sharding = (Sharding) classType.getAnnotation(Sharding.class);
			if (sharding != null) {
				break;
			}
			classType = classType.getSuperclass();
		}
		// 不存在分库策略
		if (sharding == null) {
			return;
		}
		// 分库策略
		ShardingConfig shardingConfig = new ShardingConfig();
		// 最大并行数量
		shardingConfig.setMaxConcurrents(sharding.maxConcurrents());
		// 最大执行时长(秒)
		shardingConfig.setMaxWaitSeconds(sharding.maxWaitSeconds());
		// 异常处理策略(是否全局回滚)
		shardingConfig.setGlobalRollback(sharding.is_global_rollback());
		Strategy shardingDB = sharding.db();
		String strategy = shardingDB.name();
		// 分库策略
		if (StringUtil.isNotBlank(strategy)) {
			ShardingStrategyConfig config = new ShardingStrategyConfig(0);
			config.setFields(shardingDB.fields());
			// 别名,如果没有设置则将fields作为默认别名,别名的目的在于共用sharding策略中的参数名称
			String[] aliasNames = new String[shardingDB.fields().length];
			System.arraycopy(shardingDB.fields(), 0, aliasNames, 0, aliasNames.length);
			if (shardingDB.aliasNames() != null) {
				System.arraycopy(shardingDB.aliasNames(), 0, aliasNames, 0, shardingDB.aliasNames().length);
			}
			config.setAliasNames(aliasNames);
			config.setDecisionType(shardingDB.decisionType());
			config.setStrategy(strategy);
			shardingConfig.setShardingDBStrategy(config);
		}
		// 分表策略
		Strategy shardingTable = sharding.table();
		strategy = shardingTable.name();
		if (StringUtil.isNotBlank(strategy)) {
			ShardingStrategyConfig config = new ShardingStrategyConfig(1);
			config.setFields(shardingTable.fields());
			// 别名,如果没有设置则将fields作为默认别名,别名的目的在于共用sharding策略中的参数名称
			String[] aliasNames = new String[shardingTable.fields().length];
			System.arraycopy(shardingTable.fields(), 0, aliasNames, 0, aliasNames.length);
			if (shardingTable.aliasNames() != null) {
				System.arraycopy(shardingTable.aliasNames(), 0, aliasNames, 0, shardingTable.aliasNames().length);
			}
			config.setTables(new String[] { entityMeta.getTableName() });
			config.setAliasNames(aliasNames);
			config.setDecisionType(shardingTable.decisionType());
			config.setStrategy(strategy);
			shardingConfig.setShardingTableStrategy(config);
		}
		// 必须有一个策略是存在的
		if (shardingConfig.getShardingDBStrategy() != null || shardingConfig.getShardingTableStrategy() != null) {
			entityMeta.setShardingConfig(shardingConfig);
		}
	}

	/**
	 * 解析加解密配置
	 * 
	 * @param entityMeta
	 * @param entityClass
	 */
	private void parseSecureConfig(EntityMeta entityMeta, Class entityClass) {
		Class classType = entityClass;
		SecureConfig secureConfig = null;
		// 增加递归对父类检测
		while (classType != null && !classType.equals(Object.class)) {
			secureConfig = (SecureConfig) classType.getAnnotation(SecureConfig.class);
			if (secureConfig != null) {
				break;
			}
			classType = classType.getSuperclass();
		}
		// 不存在加解密配置
		if (secureConfig == null) {
			return;
		}
		Secure[] secures = secureConfig.secures();
		if (secures != null && secures.length > 0) {
			IgnoreCaseSet secureColumns = new IgnoreCaseSet();
			String field;
			FieldMeta fieldMeta;
			for (Secure secure : secures) {
				field = secure.field();
				fieldMeta = entityMeta.getFieldMeta(field);
				if (fieldMeta != null) {
					// 加密
					if (secure.secureType().equals(SecureType.ENCRYPT)) {
						secureColumns.add(fieldMeta.getColumnName());
						entityMeta
								.addSecureField(new FieldSecureConfig(field, SecureType.ENCRYPT, null, null, 0, 0, 0));
					} else {
						// 依据加密字段进行脱敏保存
						entityMeta
								.addSecureField(new FieldSecureConfig(field, secure.secureType(), secure.sourceField(),
										secure.maskCode(), secure.headSize(), secure.tailSize(), secure.maskRate()));
					}
				}
			}
			// 加密字段
			if (!secureColumns.isEmpty()) {
				entityMeta.setSecureColumns(secureColumns);
			}
		}
	}

	/**
	 * 解析表索引信息
	 * 
	 * @param entityMeta
	 * @param entityClass
	 */
	/**
	 * 解析MPP分析库表引擎元数据(@MppTable,quickvo依据ClickHouse/Doris/StarRocks表定义自动生成)
	 *
	 * @param entityMeta
	 * @param entityClass
	 */
	private void parseMppTable(EntityMeta entityMeta, Class entityClass) {
		Class classType = entityClass;
		MppTable mppTable = null;
		// 增加递归对父类检测
		while (classType != null && !classType.equals(Object.class)) {
			mppTable = (MppTable) classType.getAnnotation(MppTable.class);
			if (mppTable != null) {
				break;
			}
			classType = classType.getSuperclass();
		}
		if (mppTable == null || StringUtil.isBlank(mppTable.engine())) {
			return;
		}
		entityMeta.setMppTableMeta(new MppTableMeta(mppTable.engine(), mppTable.engineArgs(), mppTable.keyModel(),
				mppTable.orderBy(), mppTable.distributedBy(), mppTable.buckets(), mppTable.properties()));
	}

	/**
	 * 解析表分区策略(@Partition,quickvo依据数据库分区定义自动生成)
	 *
	 * @param entityMeta
	 * @param entityClass
	 */
	private void parsePartition(EntityMeta entityMeta, Class entityClass) {
		Class classType = entityClass;
		Partition partition = null;
		// 增加递归对父类检测
		while (classType != null && !classType.equals(Object.class)) {
			partition = (Partition) classType.getAnnotation(Partition.class);
			if (partition != null) {
				break;
			}
			classType = classType.getSuperclass();
		}
		if (partition == null) {
			return;
		}
		// 与字段级@PartitionKey双向联动:
		// 1)@Partition.columns反向标记对应字段的partitionKey(类注解自足,ClickHouse/StarRocks
		// 等依赖字段级标记的DML逻辑无需额外配置);
		// 2)@Partition.columns未配置时自动收集@PartitionKey标记的字段(字段注解自足)
		java.util.List<String> partitionColumns = new java.util.ArrayList<>(
				java.util.Arrays.asList(partition.columns()));
		java.util.List<String> markedFields = new java.util.ArrayList<>();
		if (entityMeta.getFieldsMeta() != null) {
			for (java.util.Map.Entry<String, FieldMeta> entry : entityMeta.getFieldsMeta().entrySet()) {
				if (entry.getValue().isPartitionKey()) {
					markedFields.add(entry.getKey());
				}
			}
		}
		if (partitionColumns.isEmpty()) {
			partitionColumns.addAll(markedFields);
		} else {
			for (String column : partitionColumns) {
				FieldMeta fieldMeta = entityMeta.getFieldMeta(column);
				if (fieldMeta != null && !fieldMeta.isPartitionKey()) {
					fieldMeta.setPartitionKey(true);
				}
			}
			for (String marked : markedFields) {
				if (!partitionColumns.contains(marked)) {
					logger.warn(
							"entity {}: field {} is annotated with @PartitionKey but missing from @Partition columns; please check configuration consistency!",
							entityClass.getName(), marked);
				}
			}
		}
		PartitionDef[] defs = partition.partitions();
		PartitionMeta partitionMeta = new PartitionMeta(partition.strategy(), partitionColumns.toArray(new String[0]),
				partition.expression());
		if (defs != null && defs.length > 0) {
			String[] names = new String[defs.length];
			String[] values = new String[defs.length];
			// update 2026-10-13 DB2表分区为STARTING..ENDING双边界区间,补充上界与包含性解析
			String[] endValues = new String[defs.length];
			boolean[] endInclusives = new boolean[defs.length];
			boolean hasEndValue = false;
			for (int i = 0; i < defs.length; i++) {
				names[i] = defs[i].name();
				values[i] = defs[i].value();
				endValues[i] = defs[i].endValue();
				endInclusives[i] = defs[i].endInclusive();
				if (StringUtil.isNotBlank(endValues[i])) {
					hasEndValue = true;
				}
			}
			partitionMeta.setPartitionNames(names);
			partitionMeta.setPartitionValues(values);
			if (hasEndValue) {
				partitionMeta.setPartitionEndValues(endValues);
				partitionMeta.setPartitionEndInclusives(endInclusives);
			}
		}
		entityMeta.setPartitionMeta(partitionMeta);
	}

	private void parseIndexes(EntityMeta entityMeta, Class entityClass) {
		Class classType = entityClass;
		Indexes indexes = null;
		// 增加递归对父类检测
		while (classType != null && !classType.equals(Object.class)) {
			indexes = (Indexes) classType.getAnnotation(Indexes.class);
			if (indexes != null) {
				break;
			}
			classType = classType.getSuperclass();
		}
		// 不存在索引信息
		if (indexes == null || indexes.indexes() == null || indexes.indexes().length == 0) {
			return;
		}
		Index[] indexs = indexes.indexes();
		IndexModel[] indexModels = new IndexModel[indexs.length];
		for (int i = 0; i < indexs.length; i++) {
			indexModels[i] = new IndexModel(indexs[i].name(), indexs[i].isUnique(), indexs[i].columns(),
					(indexs[i].sortTypes().length == 0) ? new String[indexs[i].columns().length]
							: indexs[i].sortTypes());
		}
		entityMeta.setIndexModels(indexModels);
	}

	/**
	 * 解析主键字段
	 * 
	 * @param idList
	 * @param allFields
	 */
	private void parseIdFileds(List<String> idList, Field[] allFields) {
		// 优先提取id集合,有利于统一主键在子表操作中的顺序
		Id id;
		for (Field field : allFields) {
			id = field.getAnnotation(Id.class);
			// 判断字段是否为主键
			if (id != null && !id.isAssist()) {
				idList.add(field.getName());
			}
		}
	}

	/**
	 * 解析获取entity对象的全部字段属性
	 * 
	 * @param entityClass
	 * @return
	 */
	private Field[] parseAllFields(Class entityClass) {
		Set<String> fieldSet = new HashSet<String>();
		List<Field> allFields = new ArrayList<Field>();
		Class classType = entityClass;
		String fieldName;
		while (classType != null && !classType.equals(Object.class)) {
			for (Field field : classType.getDeclaredFields()) {
				fieldName = field.getName().toLowerCase(Locale.ROOT);
				if (!fieldSet.contains(fieldName)
						&& (field.getAnnotation(Column.class) != null || field.getAnnotation(OneToMany.class) != null
								|| field.getAnnotation(OneToOne.class) != null)) {
					allFields.add(field);
					fieldSet.add(fieldName);
				}
			}
			// 支持多级继承关系
			classType = classType.getSuperclass();
		}
		return allFields.toArray(new Field[0]);
	}

	/**
	 * 解析对象属性跟数据库表字段的信息
	 * 
	 * @param sqlToyContext
	 * @param entityMeta
	 * @param field
	 * @param rejectIdFieldList
	 * @param allFieldAry
	 * @param loadNamedWhereSql
	 * @param loadArgWhereSql
	 */
	private void parseFieldMeta(SqlToyContext sqlToyContext, EntityMeta entityMeta, Field field,
			List<String> rejectIdFieldList, List<String> allFieldAry, StringBuilder loadNamedWhereSql,
			StringBuilder loadArgWhereSql) {
		Column column = field.getAnnotation(Column.class);
		if (column == null) {
			return;
		}
		// 清理defaultValue的一些不符合最终使用的字符，如(x)、((x))、x::text等
		String defaultValue = SqlUtil.clearDefaultValue(column.defaultValue());
		// 字段的详细配置信息,字段名称，字段对应数据库表字段，字段默认值，字段类型
		FieldMeta fieldMeta = new FieldMeta(field.getName(), column.name(),
				(SqlToyConstants.DEFAULT_NULL.equals(defaultValue)) ? null : defaultValue, column.nativeType(),
				column.type(), column.nullable(), column.keyword(), Long.valueOf(column.length()).intValue(),
				column.precision(), column.scale());
		// 计算列
		boolean isGenerateCol = false;
		if (column.generatedType() != null && column.generatedType() != GeneratedType.DEFAULT) {
			fieldMeta.setGeneratedType(column.generatedType().getValue());
			isGenerateCol = true;
			entityMeta.setGeneratedColsCnt(entityMeta.getGeneratedColsCnt() + 1);
		}
		// 计算列放首位
		if (isGenerateCol) {
			allFieldAry.add(0, column.name());
		} else {
			allFieldAry.add(column.name());
		}
		// 字段是否自增
		fieldMeta.setAutoIncrement(column.autoIncrement());
		// update 2026-11-21 nativeType解析期归一特殊类型逻辑族(json/jsonb/bson/vector/geometry/
		// array):quickvo按源库生成nativeType(源方言物理类型名),消费点(merge cast/DDL)按族
		// 翻译为目标方言形态,避免源类型名原样拼入目标SQL产生非法cast/DDL
		String specialFamily = NativeTypeUtils.specialFamily(column.nativeType(), column.type());
		fieldMeta.setSpecialFamily(specialFamily);
		// update 2026-11-22 parse期jdbcType上调(族机制运行期落地的最后一环):quickvo对这些列
		// 常只写nativeType不写type(@Column的type默认OTHER),此前运行期绑定走setString直插
		// pg的jsonb/vector/geometry/uuid列报"character varying与列类型不匹配"(真库四连实证),
		// DDL/merge cast亦缺失;上调后绑定进入各类型既有机器(JSONTypeUtil的PGobject/setObject
		// (str,OTHER)、setVectorValue统一'[..]'字符串、setGeometryValue的WKT、UUID分派),DDL进入
		// 既有case,merge cast进入jdbcType分支。仅type为OTHER(未显式指定)时上调,显式type不受影响
		if (column.type() == java.sql.Types.OTHER) {
			if (NativeTypeUtils.FAMILY_JSON.equals(specialFamily)) {
				fieldMeta.setType(org.sagacity.sqltoy.model.JdbcTypes.JSON);
			} else if (NativeTypeUtils.FAMILY_JSONB.equals(specialFamily)) {
				fieldMeta.setType(org.sagacity.sqltoy.model.JdbcTypes.JSONB);
			} else if (NativeTypeUtils.FAMILY_VECTOR.equals(specialFamily)) {
				fieldMeta.setType(org.sagacity.sqltoy.model.JdbcTypes.VECTOR);
			} else if (NativeTypeUtils.FAMILY_GEOMETRY.equals(specialFamily)) {
				fieldMeta.setType(org.sagacity.sqltoy.model.JdbcTypes.GEOMETRY);
			} else if (NativeTypeUtils.FAMILY_UUID.equals(specialFamily)) {
				fieldMeta.setType(org.sagacity.sqltoy.model.JdbcTypes.UUID);
			}
		}
		// 设置type类型，并转小写便于后续对比的统一
		fieldMeta.setFieldType(field.getType().getTypeName().toLowerCase(Locale.ROOT));
		// update 2026-11-21 数组/集合字段提取元素组件类型(定型数组取组件类,List/Set取泛型实参,
		// 泛型实参非具体Class时留空),供h2等prepare期急切定型的方言生成cast(? as xx ARRAY)
		// update 2026-11-22 byte[]是二进制语义(bytea/blob/varbinary/IMAGE),不是"字节数组列":不提取
		// 组件类型,否则DDL按component=byte分派成int2[]/INT
		// ARRAY/JSON等,丢失BYTEA/BLOB/VARBINARY(MAX)
		// (与SqlUtil绑定路径"byte[]在数组分支前return"口径一致);Byte[]等真正数组语义保持提取
		if (field.getType().isArray() && field.getType() != byte[].class) {
			fieldMeta.setArrayComponentType(field.getType().getComponentType().getName());
		} else if (java.util.Collection.class.isAssignableFrom(field.getType())
				&& field.getGenericType() instanceof ParameterizedType) {
			Type genericArg = ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0];
			if (genericArg instanceof Class) {
				fieldMeta.setArrayComponentType(((Class) genericArg).getName());
			}
		}
		fieldMeta.setComments(StringUtil.isBlank(column.comment()) ? null : column.comment().trim());
		// 设置是否分区字段
		if (field.getAnnotation(PartitionKey.class) != null) {
			fieldMeta.setPartitionKey(true);
		}
		// 解析外键信息
		if (field.getAnnotation(Foreign.class) != null) {
			Foreign foregin = field.getAnnotation(Foreign.class);
			// update 2026-11-29 ignoreEntitySchema时外表名同步剥离schema前缀,避免ddl外键与排序键携带切换前库的schema
			String foreignTableName = isIgnoreEntitySchema(sqlToyContext) ? stripSchemaPrefix(foregin.table())
					: foregin.table();
			Map<String, ForeignModel> foreignFieldMap = entityMeta.getForeignFields();
			if (foreignFieldMap == null) {
				foreignFieldMap = new HashMap<String, ForeignModel>();
			}
			ForeignModel foreignModel = foreignFieldMap.get(foreignTableName);
			if (foreignModel == null) {
				foreignModel = new ForeignModel();
				if (foregin.constraintName().equals("")) {
					foreignModel.setConstraintName("FK_" + entityMeta.getTableName());
				} else {
					foreignModel.setConstraintName(foregin.constraintName());
				}
				foreignModel.setForeignTable(foreignTableName);
				foreignModel.setDeleteRestict(foregin.deleteRestict());
				foreignModel.setUpdateRestict(foregin.updateRestict());
				foreignModel.setColumns(new String[] { column.name() });
				foreignModel.setForeignColumns(new String[] { foregin.field() });
			} else {
				int len = foreignModel.getColumns().length;
				String[] columns = new String[len + 1];
				String[] foreignColumns = new String[len + 1];
				System.arraycopy(foreignModel.getColumns(), 0, columns, 0, len);
				System.arraycopy(foreignModel.getForeignColumns(), 0, foreignColumns, 0, len);
				columns[len] = column.name();
				foreignColumns[len] = foregin.field();
				foreignModel.setColumns(columns);
				foreignModel.setForeignColumns(foreignColumns);
			}
			foreignFieldMap.put(foreignTableName, foreignModel);
			entityMeta.setForeignFields(foreignFieldMap);
		}
		// 兼容type不设置场景，根据字段类型自动补充,为时序数据库等手工简化写注解做准备
		// update 2026-11-22 仅当type仍为OTHER(未被上方特殊族parse期上调为JSON/JSONB/VECTOR/
		// GEOMETRY/UUID)时才按字段类型推断——此前String字段的json/jsonb/uuid/向量/空间列
		// 被此处覆盖回VARCHAR,上调失效致pg系原生列insert/merge裸?绑定报类型不匹配(真库实证)
		if (column.type() == java.sql.Types.OTHER && fieldMeta.getType() == java.sql.Types.OTHER) {
			Class fieldType = field.getType();
			if (fieldType.equals(String.class)) {
				fieldMeta.setType(java.sql.Types.VARCHAR);
			} else if (fieldType.equals(LocalDateTime.class)) {
				// update 2026-9-6 含时间类型归位TIMESTAMP:此前防御性映射DATE的唯一动机是旧rowversion判据
				// 按type==TIMESTAMP剔除(sqlserver会把业务时间列误判为rowversion静默跳过);
				// 现rowversion判据已改为目标库元数据校准(ensureRowVersionMeta按TYPE_NAME=='timestamp'
				// 精确识别),实体侧TIMESTAMP不再触发剔除,防御解除、类型语义归位
				fieldMeta.setType(java.sql.Types.TIMESTAMP);
			} else if (fieldType.equals(Date.class) || fieldType.equals(java.sql.Date.class)
					|| fieldType.equals(LocalDate.class)) {
				fieldMeta.setType(java.sql.Types.DATE);
			} else if (fieldType.equals(Timestamp.class)) {
				fieldMeta.setType(java.sql.Types.TIMESTAMP);
			} else if (fieldType.equals(OffsetDateTime.class) || fieldType.equals(ZonedDateTime.class)) {
				fieldMeta.setType(java.sql.Types.TIMESTAMP_WITH_TIMEZONE);
			} else if (fieldType.equals(LocalTime.class) || fieldType.equals(Time.class)) {
				fieldMeta.setType(java.sql.Types.TIME);
			} else if (fieldType.equals(OffsetTime.class)) {
				fieldMeta.setType(java.sql.Types.TIME_WITH_TIMEZONE);
			} else if (fieldType.equals(Long.class) || fieldType.equals(BigInteger.class)) {
				fieldMeta.setType(java.sql.Types.BIGINT);
			} else if (fieldType.equals(Integer.class) || fieldType.equals(int.class) || fieldType.equals(long.class)
					|| fieldType.equals(short.class)) {
				fieldMeta.setType(java.sql.Types.INTEGER);
			} else if (fieldType.equals(BigDecimal.class)) {
				fieldMeta.setType(java.sql.Types.DECIMAL);
			} else if (fieldType.equals(Boolean.class) || fieldType.equals(boolean.class)) {
				fieldMeta.setType(java.sql.Types.BOOLEAN);
			} else if (fieldType.equals(Double.class) || fieldType.equals(double.class)) {
				fieldMeta.setType(java.sql.Types.DOUBLE);
			} else if (fieldType.equals(Float.class) || fieldType.equals(float.class)) {
				fieldMeta.setType(java.sql.Types.FLOAT);
			} else if (fieldType.equals(byte[].class)) {
				fieldMeta.setType(java.sql.Types.BINARY);
			}
		}
		// 内部包含了构造表字段名称跟vo属性名称的对照
		entityMeta.addFieldMeta(fieldMeta);
		// 判断字段是否为主键
		Id id = field.getAnnotation(Id.class);
		// 针对mysql 分区字段也要纳入主键的场景
		if (id != null) {
			fieldMeta.setDdlPk(true);
		}
		if (id != null && !id.isAssist()) {
			fieldMeta.setPK(true);
			// 主键生成策略
			if (StringUtil.isNotBlank(id.strategy())) {
				entityMeta.setIdStrategy(PKStrategy.getPKStrategy(id.strategy().toLowerCase(Locale.ROOT)));
			}
			entityMeta.setSequence(id.sequence());
			String idGenerator = id.generator();
			if (StringUtil.isNotBlank(idGenerator)) {
				// GENERATOR不为空且主键策略未配置，则主键策略默认为PKStrategy.GENERATOR
				if (StringUtil.isBlank(id.strategy()) || id.strategy().equals("assign")) {
					entityMeta.setIdStrategy(PKStrategy.GENERATOR);
				}
				processIdGenerator(sqlToyContext, entityMeta, idGenerator);
				entityMeta.setIdGenerator(IdGeneratorsInstance.get(idGenerator));
			}
			if (loadNamedWhereSql.length() > 1) {
				loadNamedWhereSql.append(" and ");
				loadArgWhereSql.append(" and ");
			} else {
				loadNamedWhereSql.append(" where ");
				loadArgWhereSql.append(" where ");
			}
			String idColName = ReservedWordsUtil.convertWord(column.name(), null);
			loadNamedWhereSql.append(idColName).append("=:").append(field.getName());
			loadArgWhereSql.append(idColName).append("=?");
		} else {
			if (isGenerateCol) {
				rejectIdFieldList.add(0, field.getName());
			} else {
				rejectIdFieldList.add(field.getName());
			}
		}
		// 业务主键策略配置解析
		BusinessId bizId = field.getAnnotation(BusinessId.class);
		if (bizId != null && StringUtil.isNotBlank(bizId.generator())) {
			String bizGenerator = bizId.generator();
			entityMeta.setBizIdLength(bizId.length());
			entityMeta.setBizIdSignature(bizId.signature());
			entityMeta.setHasBizIdConfig(true);
			entityMeta.setBizIdSequenceSize(bizId.sequenceSize());
			entityMeta.setBusinessIdField(field.getName());
			// 生成业务主键关联的字段(主键值生成需要其他字段的值进行组合,入交易业务ID组合交易类别码等)
			if (bizId.relatedColumns() != null && bizId.relatedColumns().length > 0) {
				entityMeta.setBizIdRelatedColumns(bizId.relatedColumns());
			}
			processIdGenerator(sqlToyContext, entityMeta, bizGenerator);
			// 如果是业务主键跟ID重叠,则ID以业务主键策略生成
			if (id != null && !id.isAssist()) {
				entityMeta.setIdGenerator(IdGeneratorsInstance.get(bizGenerator));
				if (bizId.length() > 0) {
					fieldMeta.setLength(bizId.length());
				}
				entityMeta.setBizIdEqPK(true);
			} else {
				entityMeta.setBusinessIdGenerator(IdGeneratorsInstance.get(bizGenerator));
			}
		}
	}

	/**
	 * 处理id生成器
	 * 
	 * @param sqlToyContext
	 * @param entityMeta
	 * @param idGenerator
	 */
	private void processIdGenerator(SqlToyContext sqlToyContext, EntityMeta entityMeta, String idGenerator) {
		// 已经存在跳过处理
		if (sqlToyContext == null || IdGeneratorsInstance.containsKey(idGenerator)) {
			return;
		}
		// 自定义springbean 模式，用法在quickvo中配置@bean(beanName)
		if (idGenerator.toLowerCase(Locale.ROOT).startsWith("@bean(")) {
			String beanName = idGenerator.substring(idGenerator.indexOf("(") + 1, idGenerator.indexOf(")"))
					.replaceAll("\"|\'", "").trim();
			Object bean = sqlToyContext.getBean(beanName);
			// getBean 失败仅打日志返回 null;此处若仍 put null,后续取号会 NPE 且难追到配置错误
			if (bean == null) {
				throw new IllegalArgumentException(
						"sqltoy: id generator @bean(" + beanName + ") not found in appContext!");
			}
			if (!(bean instanceof IdGenerator)) {
				throw new IllegalArgumentException("sqltoy: id generator @bean(" + beanName + ") must implement "
						+ IdGenerator.class.getName() + ", actual=" + bean.getClass().getName());
			}
			IdGeneratorsInstance.put(idGenerator, (IdGenerator) bean);
		} else {
			String generator = IdGeneratorsMap.get(idGenerator.toLowerCase(Locale.ROOT));
			generator = (generator != null) ? IdGeneratorPackage.concat(generator) : idGenerator;
			// update 2024-07-16 针对历史id策略包路径提供兼容处理
			if (generator.startsWith(IdGeneratorOldPackage)
					|| (generator.startsWith(IdGeneratorOldPackage_v1) && !generator.startsWith(IdGeneratorPackage))) {
				generator = IdGeneratorPackage.concat(generator.substring(generator.lastIndexOf(".") + 1));
			}
			// 自定义(不依赖spring模式),用法在quickvo中配置例如:com.xxxx..CustomIdGenerator
			try {
				// 经多加载器解析(优先TCCL),适配应用类在子加载器的环境
				IdGenerator idGeneratorBean = (IdGenerator) BeanUtil.loadClass(generator, null).getDeclaredConstructor()
						.newInstance();
				idGeneratorBean.initialize(sqlToyContext);
				IdGeneratorsInstance.put(idGenerator, idGeneratorBean);
			} catch (Exception e) {
				throw new RuntimeException("Failed to instantiate the primary key generator:className=" + generator
						+ ",error message:" + e.getMessage());
			}
		}
	}

	/**
	 * @description 收集实体(含父类链)上 @Id/@BusinessId 指向的主键生成器实现类全名,供各框架 native/AOT 登记
	 * @param entityClass 实体类
	 * @return 主键生成器实现类全名集合
	 */
	public static Set<String> getIdGeneratorClassNames(Class<?> entityClass) {
		Set<String> classNames = new LinkedHashSet<>();
		if (entityClass == null) {
			return classNames;
		}
		// 与运行期 parseAllFields 同口径:沿父类链收集,漏登记才是问题
		for (Class<?> classType = entityClass; classType != null
				&& !classType.equals(Object.class); classType = classType.getSuperclass()) {
			for (Field field : classType.getDeclaredFields()) {
				Id id = field.getAnnotation(Id.class);
				if (id != null) {
					addIdGeneratorClassName(classNames, id.generator());
					addIdGeneratorClassName(classNames, id.strategy());
				}
				BusinessId businessId = field.getAnnotation(BusinessId.class);
				if (businessId != null) {
					addIdGeneratorClassName(classNames, businessId.generator());
				}
			}
		}
		return classNames;
	}

	private static void addIdGeneratorClassName(Set<String> classNames, String idGenerator) {
		if (StringUtil.isBlank(idGenerator)) {
			return;
		}
		String generator = idGenerator.trim();
		if (generator.toLowerCase(Locale.ROOT).startsWith("@bean(")) {
			return;
		}
		String mapped = IdGeneratorsMap.get(generator.toLowerCase(Locale.ROOT));
		if (mapped != null) {
			classNames.add(IdGeneratorPackage.concat(mapped));
			return;
		}
		if (!generator.contains(".")) {
			// 非内置别名且不含包名:运行期同样无法 Class.forName,保持不注册
			return;
		}
		if (generator.startsWith(IdGeneratorOldPackage)
				|| (generator.startsWith(IdGeneratorOldPackage_v1) && !generator.startsWith(IdGeneratorPackage))) {
			classNames.add(IdGeneratorPackage.concat(generator.substring(generator.lastIndexOf('.') + 1)));
		} else {
			classNames.add(generator);
		}
	}

	/**
	 * 解析主键关联的子表信息配置(外键关联)
	 * 
	 * @param sqlToyContext
	 * @param entityMeta
	 * @param field
	 * @param idList
	 */
	private void parseCascade(SqlToyContext sqlToyContext, EntityMeta entityMeta, Field field, List<String> idList) {
		// 主表关联多子表记录
		OneToMany oneToMany = field.getAnnotation(OneToMany.class);
		OneToOne oneToOne = field.getAnnotation(OneToOne.class);
		if (oneToMany == null && oneToOne == null) {
			return;
		}
		TableCascadeModel cascadeModel = new TableCascadeModel();
		String[] fields;
		String[] mappedFields;
		String load = null;
		String orderBy = null;
		String update = null;
		// oneToMany
		if (oneToMany != null) {
			fields = oneToMany.fields();
			mappedFields = oneToMany.mappedFields();
			cascadeModel.setCascadeType(1);
			cascadeModel
					.setMappedType((Class) ((ParameterizedType) field.getGenericType()).getActualTypeArguments()[0]);
			load = oneToMany.load();
			orderBy = oneToMany.orderBy();
			update = oneToMany.update();
			if (StringUtil.isNotBlank(oneToMany.notNullField())) {
				cascadeModel.setNotNullField(oneToMany.notNullField());
			}
			// 是否交由sqltoy进行级联删除,数据库本身存在自动级联机制
			cascadeModel.setDelete(oneToMany.delete());
		} else {
			fields = oneToOne.fields();
			mappedFields = oneToOne.mappedFields();
			cascadeModel.setCascadeType(2);
			cascadeModel.setMappedType(field.getType());
			load = oneToOne.load();
			update = oneToOne.update();
			cascadeModel.setDelete(oneToOne.delete());
			if (StringUtil.isNotBlank(oneToOne.notNullField())) {
				cascadeModel.setNotNullField(oneToOne.notNullField());
			}
		}
		// update 2022-10-1 获取子表的信息(forCascade=true 避免循环解析,只解析一级)
		EntityMeta subTableMeta = parseEntityMeta(sqlToyContext, cascadeModel.getMappedType(), false, true);
		// 子表类型不是@Entity实体(如普通VO)时parseEntityMeta静默返回null,给出明确配置错误而非裸NPE
		if (subTableMeta == null) {
			throw new IllegalArgumentException(StringUtil.fillArgs(
					"main table:{} cascade property:{} mapped type:{} is not an @Entity entity, unable to parse table metadata, please check!",
					entityMeta.getTableName(), cascadeModel.getProperty(), cascadeModel.getMappedType().getName()));
		}
		if ((fields == null || fields.length == 0) && idList.size() == 1) {
			fields = entityMeta.getIdArray();
		}
		if (fields == null || fields.length != mappedFields.length) {
			throw new IllegalArgumentException(StringUtil.fillArgs(
					"main table:{} fields and sub table:{} mappedFields have different lengths, please check!",
					entityMeta.getTableName(), subTableMeta.getTableName()));
		}
		String[] mappedColumns = new String[fields.length];
		// 剔除下划线,避免手工维护时将属性名称写成数据库字段名称
		fields = StringUtil.humpFieldNames(fields);
		int fieldCnt = fields.length;
		mappedFields = StringUtil.humpFieldNames(mappedFields);
		// 主表字段名称
		for (int i = 0; i < fieldCnt; i++) {
			// 检查属性名称配置是否正确
			if (entityMeta.getFieldMeta(fields[i]) == null) {
				throw new IllegalArgumentException(
						StringUtil.fillArgs("main table:{} cascade config field:{} does not exist, please check!",
								entityMeta.getTableName(), fields[i]));
			}
			if (subTableMeta.getFieldMeta(mappedFields[i]) == null) {
				throw new IllegalArgumentException(
						StringUtil.fillArgs("sub table:{} cascade config field:{} does not exist, please check!",
								subTableMeta.getTableName(), mappedFields[i]));
			}
			// 提取子表属性对应的数据库字段名称，并进行关键词处理
			mappedColumns[i] = ReservedWordsUtil.convertWord(subTableMeta.getColumnName(mappedFields[i]), null);
		}
		cascadeModel.setFields(fields);
		cascadeModel.setMappedColumns(mappedColumns);
		cascadeModel.setMappedFields(mappedFields);
		// 子表的schema.table
		String subSchemaTable = subTableMeta.getSchemaTable(null, null);
		cascadeModel.setMappedTable(subSchemaTable);
		cascadeModel.setField(field);
		cascadeModel.setProperty(field.getName());
		cascadeModel.setAnnotations(field.getAnnotations());
		// 子表外键查询条件
		String subWhereSql = " where ";
		String batchWhereSql = "";
		// 级联删除，自动组装sql不允许外部修改，所以用?作为条件，顺序在对象加载时约定
		String subDeleteSql = "delete from ".concat(subSchemaTable).concat(" where ");
		for (int i = 0; i < fieldCnt; i++) {
			if (i > 0) {
				subWhereSql = subWhereSql.concat(" and ");
				subDeleteSql = subDeleteSql.concat(" and ");
				batchWhereSql = batchWhereSql.concat(",");
			}
			batchWhereSql = batchWhereSql.concat(mappedColumns[i]);
			subWhereSql = subWhereSql.concat(mappedColumns[i]).concat("=:").concat(mappedFields[i]);
			subDeleteSql = subDeleteSql.concat(mappedColumns[i]).concat("=?");
		}
		if (fieldCnt == 1) {
			batchWhereSql = " where ".concat(batchWhereSql).concat(" in (?) ");
		} else {
			batchWhereSql = " where (".concat(batchWhereSql)
					.concat(") in ((" + StringUtil.loopAppendWithSign("?", ",", fieldCnt) + ")) ");
		}
		cascadeModel.setLoadSubTableSql(subTableMeta.getLoadAllSql().concat(subWhereSql));
		cascadeModel.setDeleteSubTableSql(subDeleteSql);
		// 通过in批量操作
		cascadeModel.setLoadBatchSubTableSql(subTableMeta.getLoadAllSql().concat(batchWhereSql));
		cascadeModel.setDeleteBatchSubTableSql("delete from ".concat(subSchemaTable).concat(batchWhereSql));
		boolean matchedWhere = false;
		// 自定义load sql
		if (StringUtil.isNotBlank(load)) {
			String loadLow = load.toLowerCase(Locale.ROOT);
			// 是否是:xxx形式的引入主键条件(原则上不允许这么操作)
			boolean isNamedSql = SqlConfigParseUtils.isNamedQuery(load);
			if (isNamedSql && !StringUtil.matches(loadLow, "(\\>|\\<)|(\\=)|(\\<\\>)|(\\>\\=|\\<\\=|\\Win\\s*\\()")) {
				// 自定义加载完整sql
				if (!"default".equals(loadLow) && !"true".equals(loadLow)) {
					cascadeModel.setLoadSubTableSql(load);
				}
			} else {
				String loadSql = SqlUtil.convertFieldsToColumns(subTableMeta, load);
				matchedWhere = StringUtil.matches(loadLow, "\\s+where\\s+");
				if (matchedWhere) {
					cascadeModel.setLoadSubTableSql(loadSql);
					// 自定义sql含in
					if (StringUtil.matches(loadLow, "\\Win\\s*\\(")) {
						cascadeModel.setLoadSqlSupportBatch(true);
					}
				} else {
					cascadeModel.setLoadSubTableSql(cascadeModel.getLoadSubTableSql().concat(" and ").concat(loadSql));
					cascadeModel.setLoadBatchSubTableSql(
							cascadeModel.getLoadBatchSubTableSql().concat(" and ").concat(loadSql));
					cascadeModel.setLoadExtCondition(loadSql);
				}
			}
		}
		// update 2020-11-20 增加子表级联order by
		if (StringUtil.isNotBlank(orderBy)) {
			// 对属性名称进行替换，替换为实际表字段名称
			orderBy = SqlUtil.convertFieldsToColumns(subTableMeta, orderBy);
			cascadeModel.setOrderBy(orderBy);
			cascadeModel.setLoadSubTableSql(cascadeModel.getLoadSubTableSql().concat(" order by ").concat(orderBy));
			cascadeModel.setLoadBatchSubTableSql(
					cascadeModel.getLoadBatchSubTableSql().concat(" order by ").concat(orderBy));
		}
		// 深度级联修改
		if (StringUtil.isNotBlank(update)) {
			String updateLow = update;
			// 表示先删除子表
			if ("delete".equals(updateLow)) {
				cascadeModel.setCascadeUpdateSql("delete from ".concat(subSchemaTable).concat(subWhereSql));
				cascadeModel.setCascadeBatchUpdateSql(cascadeModel.getDeleteBatchSubTableSql());
			} else {
				// 修改数据(如设置记录状态为失效)
				matchedWhere = StringUtil.matches(updateLow, "\\s+where\\s+");
				cascadeModel.setCascadeUpdateSql("update ".concat(subSchemaTable).concat(" set ").concat(update)
						.concat(matchedWhere ? "" : subWhereSql));
				cascadeModel.setCascadeBatchUpdateSql("update ".concat(subSchemaTable).concat(" set ").concat(update)
						.concat(matchedWhere ? "" : batchWhereSql));
			}
		}
		// 是否完成了覆盖
		boolean isRepeat = entityMeta.addCascade(cascadeModel);
		if (isRepeat) {
			logger.warn(
					"duplicate cascade association found for table:{} cascade sub table:{}, the later:{} association type overrides the previous one",
					entityMeta.getTableName(), subTableMeta.getTableName(),
					(cascadeModel.getCascadeType() == 1) ? "oneToMany" : "oneToOne");
		}
	}

	/**
	 * 设置字段类型和默认值
	 * 
	 * @param entityMeta
	 */
	private void parseFieldTypeAndDefault(EntityMeta entityMeta) {
		// 组织对象对应表字段的类型和默认值以及是否可以为null
		int fieldSize = entityMeta.getFieldsArray(false).length;
		int pkSize = (entityMeta.getIdArray() == null) ? 0 : entityMeta.getIdArray().length;
		Integer[] fieldsTypeArray = new Integer[fieldSize];
		// 提供对象save\saveAll 构建默认值(主键无需设置)
		String[] fieldsDefaultValue = new String[fieldSize];
		Boolean[] fieldsNullable = new Boolean[fieldSize];
		FieldMeta fieldMeta;
		boolean hasDefault = false;
		for (int i = 0; i < fieldSize; i++) {
			fieldMeta = entityMeta.getFieldMeta(entityMeta.getFieldsArray(false)[i]);
			fieldsTypeArray[i] = fieldMeta.getType();
			// update 2022-09-29 非主键或复合主键字段支持默认值
			if (!fieldMeta.isPK() || pkSize > 1) {
				fieldsDefaultValue[i] = fieldMeta.getDefaultValue();
				if (null != fieldMeta.getDefaultValue()) {
					hasDefault = true;
				}
			}
			fieldsNullable[i] = fieldMeta.isNullable();
		}
		entityMeta.setFieldsTypeArray(fieldsTypeArray);
		if (hasDefault) {
			entityMeta.setFieldsDefaultValue(fieldsDefaultValue);
		}
		entityMeta.setFieldsNullable(fieldsNullable);
	}

	/**
	 * 处理排除计算列外的字段信息，供insert、update操作行为使用
	 * 
	 * @date 2026-4-30
	 * @param entityMeta
	 */
	private void processNotGeneratedColMeta(EntityMeta entityMeta) {
		NotGeneratedColMeta notGeneratedColMeta = entityMeta.getNotGeneratedColMeta();
		int startIndex = entityMeta.getGeneratedColsCnt();
		// 计算列数量为0
		if (startIndex == 0) {
			notGeneratedColMeta.setFieldsArray(entityMeta.getFieldsArray(false));
			notGeneratedColMeta.setFieldsDefaultValue(entityMeta.getFieldsDefaultValue(false));
			notGeneratedColMeta.setFieldsNullable(entityMeta.getFieldsNullable(false));
			notGeneratedColMeta.setFieldsTypeArray(entityMeta.getFieldsTypeArray(false));
			notGeneratedColMeta.setRejectIdFieldArray(entityMeta.getRejectIdFieldArray(false));
		} else {
			int length = entityMeta.getFieldsArray(false).length - startIndex;
			// fieldsArray
			String[] fieldsArray = new String[length];
			System.arraycopy(entityMeta.getFieldsArray(false), startIndex, fieldsArray, 0, length);
			notGeneratedColMeta.setFieldsArray(fieldsArray);
			// fieldsDefaultValue:实体无任何字段配置defaultValue时为null(下游getFieldsDefaultValue消费方已判空),
			// arraycopy(null,...)会在解析期抛NPE导致实体不可用
			String[] srcDefaultValues = entityMeta.getFieldsDefaultValue(false);
			if (srcDefaultValues == null) {
				notGeneratedColMeta.setFieldsDefaultValue(null);
			} else {
				String[] fieldDefaultValue = new String[length];
				System.arraycopy(srcDefaultValues, startIndex, fieldDefaultValue, 0, length);
				notGeneratedColMeta.setFieldsDefaultValue(fieldDefaultValue);
			}
			// fieldsNullable
			Boolean[] fieldsNullable = new Boolean[length];
			System.arraycopy(entityMeta.getFieldsNullable(false), startIndex, fieldsNullable, 0, length);
			notGeneratedColMeta.setFieldsNullable(fieldsNullable);
			// fieldsTypeArray
			Integer[] fieldsTypeArray = new Integer[length];
			System.arraycopy(entityMeta.getFieldsTypeArray(false), startIndex, fieldsTypeArray, 0, length);
			notGeneratedColMeta.setFieldsTypeArray(fieldsTypeArray);
			// rejectIdFields
			String[] rejectIdFieldsArray = entityMeta.getRejectIdFieldArray(false);
			if (rejectIdFieldsArray != null) {
				length = rejectIdFieldsArray.length - startIndex;
				if (length > 0) {
					String[] rejectIdFieldArray = new String[length];
					System.arraycopy(rejectIdFieldsArray, startIndex, rejectIdFieldArray, 0, length);
					notGeneratedColMeta.setRejectIdFieldArray(rejectIdFieldArray);
				}
			}
		}
	}

	/**
	 * @return the packagesToScan
	 */
	public String[] getPackagesToScan() {
		return packagesToScan;
	}

	/**
	 * @param packagesToScan the packagesToScan to set
	 */
	public void setPackagesToScan(String[] packagesToScan) {
		this.packagesToScan = packagesToScan;
	}

	/**
	 * @return the annotatedClasses
	 */
	public String[] getAnnotatedClasses() {
		return annotatedClasses;
	}

	/**
	 * @param annotatedClasses the annotatedClasses to set
	 */
	public void setAnnotatedClasses(String[] annotatedClasses) {
		this.annotatedClasses = annotatedClasses;
	}

	/**
	 * @param recursive the recursive to set
	 */
	public void setRecursive(boolean recursive) {
		this.recursive = recursive;
	}

	public EntityMeta getEntityMeta(String tableName) {
		String className = tableEntityNameMap.get(tableName.toLowerCase(java.util.Locale.ROOT));
		if (className == null) {
			return null;
		}
		return entitysMetaMap.get(className);
	}

	public ConcurrentHashMap<String, EntityMeta> getAllEntities() {
		return entitysMetaMap;
	}

	/**
	 * 是否忽略实体上配置的schema(context可能为null,如DDLFactory.createSqlFile独立生成脚本文件的场景)
	 */
	private static boolean isIgnoreEntitySchema(SqlToyContext sqlToyContext) {
		return sqlToyContext != null && Boolean.TRUE.equals(sqlToyContext.getIgnoreEntitySchema());
	}

	/**
	 * 剥离表名上的schema前缀,取最后一个"."之后的部分
	 */
	private static String stripSchemaPrefix(String tableName) {
		if (tableName == null) {
			return null;
		}
		int dotIndex = tableName.lastIndexOf('.');
		return (dotIndex >= 0) ? tableName.substring(dotIndex + 1) : tableName;
	}
}