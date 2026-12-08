package org.sagacity.sqltoy.quarkus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.sagacity.sqltoy.SqlToyConstants;

import io.quarkus.runtime.annotations.ConfigDocDefault;
import io.quarkus.runtime.annotations.ConfigDocMapKey;
import io.quarkus.runtime.annotations.ConfigDocSection;
import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * @project sagacity-sqltoy
 * @description quarkus.sqltoy 运行期配置根(MicroProfile Config 绑定,properties/yml/环境变量均可)。
 *              键名与 spring.sqltoy.* 一一对应(小写中划线形态),未配置的项保持空,由 SqlToyContext
 *              内部默认值兜底(与 Spring starter 行为一致);类名型扩展点同时支持写 CDI bean 名称。
 *              标注的默认值仅用于文档展示(@ConfigDocDefault),实际取值以 SqlToyContext 为准。
 * @author zhongxuchen
 * @version v1.0,Date:2026-12-04
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "quarkus.sqltoy")
public interface SqlToyRuntimeConfig {

	/**
	 * sql.xml 资源目录:支持 Ant 风格(<code>**</code>、<code>*</code>、<code>?</code>)与中英文逗号分隔的多目录,
	 * 如 <code>classpath:com/company/modules</code> 等价于 <code>classpath:com/company/modules/**&#47;*.sql.xml</code>
	 */
	Optional<String> sqlResourcesDir();

	/**
	 * 显式 sql.xml 文件清单(逗号分隔或 <code>sql-resources[0]</code> 索引形态),与 sql-resources-dir 并存时合并加载
	 */
	Optional<List<String>> sqlResources();

	/**
	 * 实体包扫描路径(非必配:实体由构建期 Jandex 索引自动发现;此配置用于补充未建索引的第三方 jar)
	 */
	Optional<List<String>> packagesToScan();

	/**
	 * 显式指定的实体类全限定名(非必配,与自动发现合并)
	 */
	Optional<List<String>> annotatedClasses();

	/**
	 * sql.xml 与缓存翻译配置的解析编码
	 */
	Optional<String> encoding();

	/**
	 * 是否 debug 模式(打印 sql、开启 sql 文件变更检测)
	 */
	Optional<Boolean> debug();

	/**
	 * 发现重复 sqlId 时是否抛异常终止启动
	 */
	@ConfigDocDefault("true")
	Optional<Boolean> breakWhenSqlRepeat();

	/**
	 * sql 文件变更检测间隔(秒),-1 表示关闭检测;不配置按 debug 模式 2 秒、非 debug 15 秒
	 */
	Optional<Integer> scriptCheckIntervalSeconds();

	/**
	 * 缓存、sql 文件在初始化后延时多少秒开始检测
	 */
	Optional<Integer> delayCheckSeconds();

	/**
	 * 批量操作(saveAll/updateAll)单批记录数
	 */
	@ConfigDocDefault("200")
	Optional<Integer> batchSize();

	/**
	 * 默认数据库端 fetchSize,-1 表示使用驱动默认值
	 */
	@ConfigDocDefault("-1")
	Optional<Integer> fetchSize();

	/**
	 * 分页查询单页最大提取记录数(防止 pageNo=-1 全表提取),-1 表示不限制
	 */
	@ConfigDocDefault("100000")
	Optional<Integer> pageFetchSizeLimit();

	/**
	 * 默认单页记录数
	 */
	@ConfigDocDefault("10")
	Optional<Integer> defaultPageSize();

	/**
	 * 未匹配的数据库类型分页是否为 limit ? offset ? 模式
	 */
	@ConfigDocDefault("true")
	Optional<Boolean> defaultPageOffset();

	/**
	 * 页码超出范围时是否跳回第一页
	 */
	Optional<Boolean> overPageToFirst();

	/**
	 * 单次修改超过多少条时打印提示
	 */
	@ConfigDocDefault("2000")
	Optional<Integer> updateTipCount();

	/**
	 * 数据库方言(不配置按连接自动探测)
	 */
	Optional<String> dialect();

	/**
	 * 方言映射,如 <code>quarkus.sqltoy.dialect-map.OSCAR=gaussdb</code>
	 */
	@ConfigDocMapKey("dialect")
	Map<String, String> dialectMap();

	/**
	 * 对 sqltoy 内置默认参数的覆盖,如 <code>quarkus.sqltoy.dialect-config.sqltoy.table_names.strategy.vastbase=lower_case</code>
	 */
	@ConfigDocMapKey("config-key")
	Map<String, String> dialectConfig();

	/**
	 * 数据库保留字,逗号分隔
	 */
	Optional<String> reservedWords();

	/**
	 * 跨数据库函数转换器:别名(default/defaults 展开内置集、close 关闭)或实现类全限定名列表
	 */
	Optional<List<String>> functionConverts();

	/**
	 * 公共字段统一赋值处理器(IUnifyFieldsHandler):CDI bean 名称或实现类全限定名
	 */
	Optional<String> unifyFieldsHandler();

	/**
	 * 自定义类型处理器(TypeHandler):CDI bean 名称或实现类全限定名
	 */
	Optional<String> typeHandler();

	/**
	 * sql 拦截器(SqlInterceptor):CDI bean 名称或实现类全限定名列表
	 */
	Optional<List<String>> sqlInterceptors();

	/**
	 * 缓存翻译配置:xml 文件或目录(逗号/分号分隔;目录在 native 下由构建期展开为文件清单)
	 */
	Optional<String> translateConfig();

	/**
	 * 缓存翻译的缓存实现:ehcache 或 caffeine。两者都是 core 的可选依赖(provided/optional,不随扩展传递),
	 * 需应用自行引入:ehcache 用 org.ehcache:ehcache,caffeine 用 com.github.ben-manes.caffeine:caffeine。
	 * 配了缓存翻译却未引入对应依赖时启动抛 NoClassDefFoundError;未用缓存翻译的应用不受影响
	 */
	@ConfigDocDefault("ehcache")
	Optional<String> cacheType();

	/**
	 * 自定义缓存管理器(TranslateCacheManager):CDI bean 名称或实现类全限定名
	 */
	Optional<String> translateCacheManager();

	/**
	 * 动态缓存数据获取(DynamicCacheFetch):CDI bean 名称或实现类全限定名
	 */
	Optional<String> dynamicCacheFetch();

	/**
	 * 动态缓存管理器(DynamicFecthCacheManager):CDI bean 名称或实现类全限定名
	 */
	Optional<String> dynamicFecthCacheManager();

	/**
	 * sql 执行超时处理器(OverTimeSqlHandler):CDI bean 名称或实现类全限定名
	 */
	Optional<String> overTimeSqlHandler();

	/**
	 * sql 执行超过多少毫秒打印超时提醒
	 */
	@ConfigDocDefault("8000")
	Optional<Integer> printSqlTimeoutMillis();

	/**
	 * 是否依据实体自动建表/更新表结构(实体需在启动期完成注册)
	 */
	@ConfigDocDefault("false")
	Optional<Boolean> autoDdl();

	/**
	 * 自动建表时表名/字段名大小写:lower/upper/不处理
	 */
	Optional<String> ddlLowerOrUpper();

	/**
	 * 字段加解密公钥:classpath 资源路径或密钥内容(与 secure-private-key 同时配置才启用)
	 */
	Optional<String> securePublicKey();

	/**
	 * 字段加解密私钥:classpath 资源路径或密钥内容
	 */
	Optional<String> securePrivateKey();

	/**
	 * Map 类型结果集的列名是否转驼峰
	 */
	@ConfigDocDefault("true")
	Optional<Boolean> humpMapResultTypeLabel();

	/**
	 * ResultSet 列标题大小写策略:default/upper/lower
	 */
	@ConfigDocDefault("default")
	Optional<String> columnLabelUpperOrLower();

	/**
	 * sql 日志中 LocalDateTime 的输出格式,auto 表示按精度自适应
	 */
	@ConfigDocDefault("yyyy-MM-dd HH:mm:ss")
	Optional<String> localDateTimeFormat();

	/**
	 * sql 日志中 LocalTime 的输出格式,auto 表示按精度自适应
	 */
	@ConfigDocDefault("HH:mm:ss")
	Optional<String> localTimeFormat();

	/**
	 * 默认区域(如 zh_CN),影响日期、数字的格式化解析,不配置使用 JVM 默认区域
	 */
	Optional<String> defaultLocale();

	/**
	 * 自定义 JSON 处理器实现类全限定名;不配置按 classpath 探测(fastjson2 -&gt; jackson3 -&gt; jackson2)
	 */
	Optional<String> jsonProvider();

	/**
	 * 主键策略为 identity/sequence 并返回主键值时的字段名大小写处理,如
	 * <code>quarkus.sqltoy.dialect-return-primary-column-case.oracle=upper</code>
	 */
	@ConfigDocMapKey("dialect")
	Map<String, String> dialectReturnPrimaryColumnCase();

	/**
	 * 切库部署:忽略实体上配置的 schema(含 tableName 形如 "schema.table" 的隐含 schema)
	 */
	@ConfigDocDefault("false")
	Optional<Boolean> ignoreEntitySchema();

	/**
	 * 翻译缓存拉取失败策略:fail-fast(默认抛异常) / warn(记完整堆栈后返回空)
	 */
	@ConfigDocDefault("fail-fast")
	Optional<String> translateFetchFailPolicy();

	/**
	 * 分布式 ID 计数 key 的保留天数(未配置则不过期,与 core 默认一致)
	 */
	Optional<Integer> distributeIdCacheExpireDays();

	/**
	 * 分布式 ID 计数 key 的统一命名空间(多应用/多数据库共用 Redis 时隔离同名表计数器)
	 */
	Optional<String> distributeIdKeyNamespace();

	/**
	 * 分布式 ID 生成器实现类全限定名;默认使用扩展内置的 Lettuce 实现(需应用引入 lettuce-core)
	 */
	Optional<String> distributeIdGeneratorClass();

	/**
	 * 默认数据源名称(Quarkus 命名数据源名);一般无需设置,默认取 Quarkus 默认数据源
	 */
	Optional<String> defaultDataSource();

	/**
	 * 全局默认的 statement 超时时长(秒)
	 */
	Optional<Integer> defaultStatementTimeout();

	/**
	 * like 查询 ESCAPE 子句是否使用双反斜杠;不配置按方言自动判断
	 */
	Optional<Boolean> backslashEscaping();

	/**
	 * 关键字字段的引用符号
	 */
	Optional<String> keywordSign();

	/**
	 * sqlId 方言变体是否优先按连接探测到的真实方言查找
	 */
	@ConfigDocDefault("false")
	Optional<Boolean> realDialectFirst();

	/**
	 * 是否将 merge into 拆分为 updateAll 与 saveAllIgnoreExist 两步(seata 分布式事务场景)
	 */
	@ConfigDocDefault("false")
	Optional<Boolean> splitMergeInto();

	/**
	 * 变更操作型 sql 的空白参数是否默认转为 null
	 */
	@ConfigDocDefault("true")
	Optional<Boolean> executeSqlBlankToNull();

	/**
	 * Mongo 查询实现类全限定名(MongoQuery 实现);引入 mongodb-driver-sync 后默认使用扩展内置的 QuarkusMongoQuery
	 */
	Optional<String> mongoQueryClass();

	/**
	 * 内置 Mongo 查询使用的数据库名;未配置时回退读取 quarkus.mongodb.database(quarkus-mongodb-client 扩展的配置)
	 */
	Optional<String> mongoDatabase();

	/**
	 * 容器中没有 MongoClient/MongoDatabase bean 时,内置 Mongo 查询自建客户端使用的连接串;
	 * 未配置时依次回退 quarkus.mongodb.connection-string、mongodb://127.0.0.1:27017
	 */
	@ConfigDocDefault("mongodb://127.0.0.1:27017")
	Optional<String> mongoConnectionString();

	/**
	 * sql 注入校验正则;含逗号的正则(如量词 <code>{0,5}</code>)请用索引形态
	 * <code>quarkus.sqltoy.sql-injection-regexes[0]=...</code> 书写,逗号分隔形态会把逗号当作列表分隔符
	 */
	Optional<List<String>> sqlInjectionRegexes();

	/**
	 * 跨数据库验证时重新执行查询的命名数据源列表
	 */
	Optional<List<String>> redoDataSources();

	/**
	 * 自定义数据源选择器(DataSourceSelector):CDI bean 名称或实现类全限定名
	 */
	Optional<String> dataSourceSelector();

	/**
	 * 自定义连接获取/释放实现(ConnectionFactory):CDI bean 名称或实现类全限定名
	 */
	Optional<String> connectionFactory();

	/**
	 * 自定义业务代码调用点(FirstBizCodeTrace):CDI bean 名称或实现类全限定名
	 */
	Optional<String> firstBizCodeTrace();

	/**
	 * 自定义字段加解密实现(FieldsSecureProvider):CDI bean 名称或实现类全限定名
	 */
	Optional<String> fieldsSecureProvider();

	/**
	 * 自定义字段脱敏处理器(DesensitizeProvider):CDI bean 名称或实现类全限定名
	 */
	Optional<String> desensitizeProvider();

	/**
	 * 自定义 sql 中 filter 处理器(FilterHandler):CDI bean 名称或实现类全限定名
	 */
	Optional<String> customFilterHandler();

	/**
	 * sql 格式化器(SqlFormater):default(内置实现,依赖 druid)、CDI bean 名称或实现类全限定名
	 */
	Optional<String> sqlFormater();

	/**
	 * debug sql 是否 ANSI 语法高亮(默认关闭)
	 */
	Optional<Boolean> sqlHighlight();

	/**
	 * 自定义 pojo 生成 ddl 实现类(DialectDDLGenerator):CDI bean 名称或实现类全限定名
	 */
	Optional<String> dialectDdlGenerator();

	/**
	 * Elasticsearch 连接配置(sqltoy eql 查询使用)
	 */
	@ConfigDocSection
	Optional<ElasticConfig> elastic();

	/**
	 * 并行查询线程池配置
	 */
	@ConfigDocSection
	TaskExecutorConfig taskExecutor();

	/**
	 * 内置 Redis 分布式 ID 生成器(distribute-id-generator-class 未显式配置时的默认实现)的连接配置
	 */
	@ConfigDocSection
	RedisConfig redis();

	/**
	 * 列表属性统一读取:未配置返回空列表(SmallRye 把未配置的裸 List 属性视为必填项,故列表属性一律以
	 * Optional 包装)。元素做 trim 并剔除空白项:逗号分隔形态的分隔符两侧允许书写空格
	 */
	static List<String> orEmpty(Optional<List<String>> value) {
		if (value.isEmpty()) {
			return List.of();
		}
		List<String> result = new ArrayList<>();
		for (String item : value.get()) {
			String trimmed = (item == null) ? "" : item.trim();
			if (!trimmed.isEmpty()) {
				result.add(trimmed);
			}
		}
		return result;
	}

	/**
	 * 含中英文逗号/分号的路径串拆分(与 core/spring starter 的 strSplitTrim 口径一致),
	 * 供运行期与构建期(deployment)共用同一拆分语义
	 */
	public static List<String> paths(String value) {
		List<String> result = new ArrayList<>();
		for (String item : value.replaceAll("\\；", ",").replaceAll("\\，", ",").replaceAll("\\;", ",").split("\\,")) {
			if (!item.trim().isEmpty()) {
				result.add(item.trim());
			}
		}
		return result;
	}

	/**
	 * @project sagacity-sqltoy
	 * @description Elasticsearch 连接配置(与 spring.sqltoy.elastic 同语义)
	 */
	interface ElasticConfig {
		/**
		 * 默认节点 id,不配置以第一个节点为默认
		 */
		Optional<String> defaultId();

		/**
		 * 节点列表,如 <code>quarkus.sqltoy.elastic.endpoints[0].url=http://127.0.0.1:9200</code>
		 */
		Optional<List<ElasticEndpointConfig>> endpoints();
	}

	/**
	 * @project sagacity-sqltoy
	 * @description 单个 Elasticsearch 节点配置
	 */
	interface ElasticEndpointConfig {
		/**
		 * 节点 id
		 */
		String id();

		/**
		 * 节点地址
		 */
		String url();

		/**
		 * 用户名
		 */
		Optional<String> username();

		/**
		 * 密码
		 */
		Optional<String> password();

		/**
		 * sql 资源路径
		 */
		Optional<String> sqlPath();

		/**
		 * 是否缓存认证信息
		 */
		@WithDefault("true")
		boolean authCaching();

		/**
		 * 证书库类型
		 */
		Optional<String> keyStoreType();

		/**
		 * 证书库路径
		 */
		Optional<String> keyStore();

		/**
		 * 证书库密码
		 */
		Optional<String> keyStorePass();

		/**
		 * 是否自签证书
		 */
		@WithDefault("true")
		boolean keyStoreSelfSign();

		/**
		 * 请求超时(毫秒)
		 */
		Optional<Integer> requestTimeout();

		/**
		 * 连接超时(毫秒)
		 */
		Optional<Integer> connectTimeout();

		/**
		 * socket 超时(毫秒)
		 */
		Optional<Integer> socketTimeout();

		/**
		 * 字符集
		 */
		Optional<String> charset();
	}

	/**
	 * @project sagacity-sqltoy
	 * @description 并行查询线程池配置(与 spring.sqltoy.taskExecutor 同语义)
	 */
	interface TaskExecutorConfig {
		/**
		 * 使用应用内已有的 Executor CDI bean(按 bean 名称)替代扩展自建线程池;不配置则按下述参数自建
		 */
		Optional<String> targetPoolName();

		/**
		 * 线程名前缀
		 */
		@WithDefault("sqltoyThreadPool")
		String threadNamePrefix();

		/**
		 * 核心线程数;不配置取 CPU 核数/2+1
		 */
		@ConfigDocDefault("cpu/2+1")
		Optional<Integer> corePoolSize();

		/**
		 * 最大线程数;不配置取 CPU 核数*3
		 */
		@ConfigDocDefault("cpu*3")
		Optional<Integer> maxPoolSize();

		/**
		 * 缓冲队列容量;&lt;=0 表示不缓冲(SynchronousQueue 直接移交,线程数超过 core 后立即扩容到 max)
		 */
		@WithDefault("200")
		int queueCapacity();

		/**
		 * 线程空闲存活时间(秒)
		 */
		@WithDefault("60")
		int keepAliveSeconds();

		/**
		 * 关闭时是否等待已提交任务完成(false 则立即中断)
		 */
		@WithDefault("true")
		boolean waitForTasksToCompleteOnShutdown();

		/**
		 * 关闭时等待任务结束的秒数,默认 30;<=0 表示不等待;等待超时或被中断后强制 shutdownNow。
		 * 与 Spring 侧有意不同:Spring 的 ThreadPoolTaskExecutor 超时仅告警、不中断剩余任务
		 */
		@WithDefault("" + SqlToyConstants.DEFAULT_AWAIT_TERMINATION_SECONDS)
		int awaitTerminationSeconds();
	}

	/**
	 * @project sagacity-sqltoy
	 * @description 内置 Lettuce Redis 分布式 ID 生成器的连接配置
	 */
	interface RedisConfig {
		/**
		 * Redis 地址(redis://user:password@host:port/database 形态)
		 */
		@WithDefault("redis://127.0.0.1:6379")
		String uri();

		/**
		 * 命令超时
		 */
		@WithDefault("60")
		long timeoutSeconds();
	}
}
