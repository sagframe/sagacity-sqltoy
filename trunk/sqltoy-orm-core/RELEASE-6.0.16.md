# sqltoy 6.0.16 发版公告

> **勘误（指向 6.0.17）**：本公告早期版本列出的 `@if` 求值抛异常、`cache-arg`/翻译缓存 fail-fast、热路径抛异常、吞异常收口等行为变更，**已发布的 6.0.16 制品（构建于 2026-12-06 19:25）实际不含**，自 **6.0.17** 起才发布，已移至 [6.0.17 发版公告](RELEASE-6.0.17.md)。

## 新配置:ignore-entity-schema(忽略实体 schema,切换数据库部署)

## 解决的问题

实体通过 `@Entity(schema = "xxx")` 或 `@Entity(tableName = "schema.table")` 配置的 schema 会被固化到框架生成的全部 CRUD SQL 与 DDL 存在性检查中。同一套代码从 A 库切到 B 库(尤其多套环境 schema 命名不一致、或按连接 `CURRENT_SCHEMA` 切换的多租户场景)时,SQL 会指向旧库的 schema,导致表不存在或操作到错误 schema。

## 用法

```yaml
spring:
   sqltoy:
      # 忽略实体上配置的schema,统一依赖连接默认schema(切库部署、多租户按连接切换schema)
      ignore-entity-schema: true
```

Solon 下为 `solon.sqltoy.ignoreEntitySchema: true`（solon 侧配置键为驼峰风格，与 spring 的中划线风格不同）。

## 行为说明

- **解析期生效**:开启后实体解析时不再记录注解 schema,并将 tableName 形如 `"schema.table"` 的前缀剥离(取最后一个 `.` 之后部分);所有 CRUD(insert/update/delete/load/级联/分表/lambda join 等)自动按裸表名生成,由连接默认 schema(current schema)决定实际位置
- **DDL 自动一致**:autoDDL 建表的存在性检查、外键排序键随实体 schema 置空自动回退连接当前 schema;CREATE TABLE 的 schema 前缀(DB2/Hana/SQLite 三个生成器)同样由注解 schema 回退为连接当前 schema,其余方言生成器本就不拼 schema、不变
- **外键注解同步剥离**:`@Foreign(table = "schema.table")` 同样剥前缀,建表外键与拓扑排序不再携带旧库 schema
- **同 JVM 多应用共存**:静态 SQL 缓存键已补 schema 维度,一个应用开启、另一个不开启互不串用
- 开关为启动期配置,运行期切换无效;不支持引号内含 `.` 的表名
- `DDLFactory.createSqlFile()` 独立生成脚本文件的场景不受影响(schema 本就是调用方显式参数)

## 升级

坐标不变,默认 `ignore-entity-schema: false`,零行为变化;仅切库部署需要时开启。

## 依赖例行升级

- `solon` 4.1.1 → 4.2.0(solon-plugin;redisx 1.8.6 不变)
- `clickhouse-jdbc` 0.11.2 → 0.11.3(test scope)
- `vastbase-jdbc` 保持 2.16.1v:2.17.1p 起上游把整个 `org.postgresql.*` 类集内嵌进驱动 jar,会遮蔽真正的 postgresql 驱动,待上游恢复独立包名后再升级
- 其余依赖经 Maven Central 核对均已是最新正式版

## 新模块:Quarkus 扩展(runtime + deployment)

新增 `sagacity-sqltoy-quarkus` 与 `sagacity-sqltoy-quarkus-deployment`,构成正式 Quarkus 扩展(编译基线 Quarkus 4.0.1 / Java 21,运行环境要求 Java 21+):

**Maven 坐标(独立版本线,首次发布 1.0.0,不随 core 的 6.0.16)**:应用只需引 `com.sagframe:sagacity-sqltoy-quarkus:1.0.0`,deployment 由 Quarkus 构建工具链自动解析;扩展内部依赖 sqltoy core 6.0.16。

- **CDI 自动装配**:`SqlToyContext` 与 `LightDao` / `SqlToyDao` / `SqlToyLazyDao` / `SqlToyCRUDService` 均为 `@DefaultBean`——应用定义同类型 bean 时扩展默认产出自动退让(等同 Spring 的 `@ConditionalOnMissingBean`);通用 CRUD Service 写方法带 `@Transactional`(与 Spring 版一致,批量写中途失败整体回滚)、读方法 SUPPORTS;`@Startup` 触发 initialize,容器销毁时 destroy;
- **事务**:连接工厂对接 Narayana JTA,`@Transactional` 内同一数据源复用同一连接,连接在 beforeCompletion 归还(无 Agroal 关闭时序告警);事务被标记回滚(rollback-only)后仅复用本事务已登记的连接,需继续执行请使用 `REQUIRES_NEW`(新征用连接以 `DataAccessException` 明确失败并说明原因);
- **零配置实体发现**:deployment 模块构建期经 Jandex 索引发现 `@Entity` / `@SqlToyEntity` 实体,并沿父类链收集继承字段、级联属性类型与主键生成器,JVM 与 native 同口径;
- **配置**:前缀 `quarkus.sqltoy.*`(MicroProfile Config,properties/yml/环境变量/系统属性均可),与 `spring.sqltoy.*` 同语义集;`ignore-entity-schema`、`distribute-id-key-namespace` 等在 Quarkus 下同样生效;
- **内置集成**:Lettuce 分布式 ID 生成器(计数 key 统一 `SQLTOY_GL_ID:` 前缀,命名空间与过期天数生效)、Caffeine 缓存翻译管理器、MongoDB 查询(`QuarkusMongoQuery`,连接来源:容器 `MongoDatabase` bean → 容器 `MongoClient` bean + 数据库名 → 按配置自建客户端并随应用关闭释放);
- **扩展点**:类名型扩展点支持 CDI bean 名称与实现类全限定名两种写法,配置错误(类不存在/类型不匹配)启动期即抛出明确异常;
- **native 支持**:构建期登记实体/父类/级联类型/主键生成器/XML 解析模型/条件集成类/按类名配置的扩展点的反射,sql.xml 与翻译配置资源,lambda 序列化镜像;`native-entity-proxies` 预生成 `updateSaveFetch` 实体代理;`native-reflection-classes` / `native-reflection-packages` 补充非实体 VO/DTO;
- **事务超时**:Quarkus 通用 CRUD Service 写方法在 JTA 事务中执行,受 `quarkus.transaction-manager.default-transaction-timeout`(默认 60 秒)约束;Spring 版默认无事务超时,超大批量写请按需调大该配置;
- **与 Spring 语义对齐的边界修正**:`column-label-upper-or-lower` 大小写归一;`task-executor.queue-capacity<=0` 用 `SynchronousQueue` 直接移交(对齐 `ThreadPoolTaskExecutor`);native 下 `classpath:` 密钥资源名按 core 口径归一;无默认数据源且存在多个命名数据源时不再静默取第一个、解析表改为并发安全实现;`containsBean` 改为按解析集非空判定(原经 `BeanManager.resolve`,存在多个候选 bean 时按 CDI 规范抛 `AmbiguousResolutionException`,而调用点都是"存在则取、否则回落"的布尔分支,回落分支因此不可达);事务已进入准备/提交/回滚阶段时取连接改为明确报错(原仍按"取新连接 + 注册同步"处理,抛出的异常与真实原因无关);列表型配置的构建期读取直接复用 SmallRye 集合绑定,与运行期 `@ConfigMapping` 同口径(修复索引 ≥512 被静默丢弃、逗号与索引形态混用致构建期与运行期清单不一致);
- **验证**:runtime 43 单测 + deployment 集成测试(H2 模式 161 例:`@QuarkusTest` 真实运行时 144 + 扩展单元测试 6 + native 资源名归一及资源展开单测 9;`-Prealdb` 真库模式 166 例全绿),含构建步骤探针逐项断言 native 登记,并以本机 GraalVM CE 25.0.5.1 真实构建 12 个镜像做登记 A/B 对照(ULID、Oracle SDO、多加载器类加载、Lettuce、Mongo、资源名归一——未登记版必现失败、已登记版通过);另提供 Docker 真实服务验证环境(PostgreSQL / MongoDB / Elasticsearch,见 `sqltoy-orm-quarkus-deployment/docker/README.md`),`mvn test -Prealdb` 可把整套用例切到 PostgreSQL 并启用 PG 专项用例(jsonb、sequence 主键、批量与 saveOrUpdate、updateSaveFetch、pgvector/postgis)。

边界:Quarkus 3.x LTS(Java 17)未适配;dev 模式热重启时持有者 `destroy()` 释放并还原 JVM 级静态首占、新 context 可再认领的行为自 6.0.17(core)/1.0.1(扩展)起生效(6.0.16 制品 `destroy()` 不释放首占),同 JVM 仍有其它存活 context 依赖这些全局静态时需注意瞬时跳变;分库分表策略的 bean 式配置不适用,可经 `data-source-selector` 扩展点实现;Elasticsearch 需应用引入 `co.elastic.clients:elasticsearch-rest5-client` 与一个 JSON provider;native 登记齐备性由构建步骤探针逐项断言,并经本机 GraalVM CE 25.0.5.1 定向构建与 mandrel 容器完整应用构建双重验证。

## core 侧配套修正(对 Spring/Solon 同样生效)

- **按用户配置类名加载统一走多加载器解析(优先 TCCL)**:主键生成器、Mongo 查询实现、function-converts 函数类、json-provider、翻译 `service="类名"`、JSON 列 POJO 类型、字符串转 Class 等 9 处原用 `Class.forName`,在 Quarkus/DevTools 等"应用类位于子加载器"的环境下会加载失败(部分场景静默失效);
- **AOT 主键生成器收集沿父类链**:`EntityManager.getIdGeneratorClassNames` 原只取实体自身声明的字段,`@Id(generator)` 定义在公共基类上时 native 下漏登记;
- **functionConverts 类名解析**:原实现把任意 `org.sagacity.sqltoy` 前缀的类名都改写成内置函数包路径,应用自定义函数类(恰好位于该命名空间下)被改成不存在的内置类后整份配置加载失败被丢弃、所有函数方言转换静默失效;现仅对内置函数类名做旧包路径归一;
- **清单维护口径**:各框架 native/AOT 登记清单按既有做法在各自模块内维护(如 Quarkus 部署模块的内置生成器与 JsonProvider 候选清单,与 spring-starter 登记器同口径),不改 core 公开 API;
- **缺 Druid 时 debug 报告不再打断业务**:`DefaultSqlFormater` 改为反射调用 `SQLUtils.format`——原先的 `import` 让类加载期硬依赖 optional 的 druid,未引入该依赖的应用一旦配置 `sqlFormater` 就抛 `NoClassDefFoundError`;现类缺失或格式化失败一律回退返回原文,反射 `Method` 只解析一次并缓存(含 druid 缺失的否定结果),保留字面量 `Class.forName` 以维持 GraalVM 常量折叠与自动登记,CNFE 时回退 TCCL 优先解析;`SqlExecuteStat` 与 `DefaultSqlFormater` 的兜底相应由 `catch Exception` 改为 **`catch LinkageError | Exception`**(`NoClassDefFoundError`/`ExceptionInInitializerError` 属 `LinkageError` 仍被覆盖,OOM 与 `StackOverflowError` 等致命错误不再被吞,不用 `catch Throwable`);
- **Spring/Solon 的 native/AOT 登记补齐**:`sqlResourcesDir` 指向单文件(`xxx.sql.xml`)时按精确资源登记(原一律按目录形态登记,native 下后缀匹配永不命中,SQL 资源静默丢失);`secure-private-key` / `secure-public-key` 仅在 `classpath:` 前缀形态下登记为资源(原会把内联密钥字符串本身当作资源路径);Oracle SDO 的 4 个类型(`ArrayDescriptor`/`ARRAY`/`StructDescriptor`/`STRUCT`)随 `OracleTypes` 一并登记,Spring/Solon/Quarkus 三处口径一致;
- **Spring 资源名还原修正**:`scanResources` 原按 8 个固定 `%xx` 替换解码,与三条 URL 来源都不匹配——目录匹配走 Spring `createRelative`(只把 `#` 编成 `%23`、其余原样,`?` 被 URL 当 query 致 entry 名截断);具体文件直取走 `URLClassPath`(按 URI 规则转义,非 ASCII 为小写 `%xx`、代理对按 CESU-8);file 侧 `File.toURI()` 转义的 `%5B`/`%7B`/`%5E` 等不在清单内,字面 `%2520` 还会被二次解码。现分别还原:具体文件直接用配置名(core 同口径)、jar 按第一个 `!/` 切分并取 `getFile()`、file 按 URI 整体解码一次,同形歧义以资源是否存在为准。该路径同时服务 `translateConfig`,**JVM 常态也生效**、不止 native;
- **Spring native 启动失败修正**:native 下 Spring 返回的 `FileSystemResource` 包着 GraalVM 的 `NativeImageResourcePath`,其 `toUri()` 不对 `[` `]` `{` `}` 转义,`getURL()` 抛 `URISyntaxException` 致 `sqlToyContext` 创建失败、**整个应用起不来**;改为直接取 `getPath()`。此项 JVM 测试全绿也抓不到,只有 native 端到端能暴露;
- **AOT/native 资源登记的元字符转义**:Spring 侧资源名里的 `?` `[` `]` `{` `}` 是 GraalVM glob 元字符,未转义会被判非法模式致 **native 构建硬失败**,现加 `\` 转义(`*` 保留为有意通配,与 Quarkus 侧同口径);Solon 侧 pattern 是**正则**形态,字面路径改 `Pattern.quote`——原样登记时 `x[y]` 成字符类静默匹配错名、`brace{a}` 是非法量词致构建失败;
- **core FileUtil 兜底分支修正**:`getFileInputStream` / `existFile` 在 `getResourceAsStream` 取不到时改用 `getResources` 命中的 URL,原实现 `new FileInputStream(url.getFile())` 把百分号编码的 URL 路径当文件系统路径,含空格/中文/`[]`/`#` 的名必然失败、jar 与嵌套 jar 的 URL 更不是文件路径(等于兜底完全失效);现按 URL 开流并对齐嵌套 jar 的缓存策略。该兜底服务 **RSA 密钥、elastic keystore、properties 文件、翻译配置存在性判定与 XMLUtil 读取**;
- **Boot 胖 jar(nested)已验证兼容**:胖 jar 内依赖 jar 的资源 URL 协议仍是 `jar`(形如 `jar:nested:/app.jar/!BOOT-INF/lib/x.jar!/entry`),外层分隔符是 `/!`、内层才是 `!/`,按第一个 `!/` 切分天然正确,无需另加分支;已用 `PropertiesLauncher` 在真实胖 jar 内实测并补测试锁定;
- **Spring native 资源清单改为构建期烤制**:GraalVM 各版本给运行期的 `resource:` URL 形态不同(CE 25.0.5.1 为 `resource:/N!/path` 且百分号编码、Oracle 25.0.4 为 `resource:/path`),Spring 的 jar 根判定在前者下会**漏掉依赖 jar 中的 sql 资源**——"app 自有 `sqltoy` 目录 + 依赖 jar 同目录"是常见部署形态。现改为 AOT 构建期在 JVM 上展开成具体资源名清单(`META-INF/sqltoy/native-sql-resources`、`native-translate-resources`,与既有 `native-entity-classes` 同一机制),native 运行期直接读清单、不再枚举目录;清单缺失自动回落原扫描。**对外零配置改动**(两个常量是内部资源路径、不是配置项),JVM 行为逐字不变。Solon 靠自身 AOT 索引、Quarkus 早已构建期展开,均无需改。**Spring Boot native 端到端实测(GraalVM CE 25.0.5.1 + 真实 PostgreSQL):55 PASS / 0 FAIL / 0 KNOWN-LIMITATION**,其中新增的资源名 E 组 38 项全过(app classes 目录 11 + 依赖 jar 25 + 2 个具体文件形态,覆盖空格、中文、`[]{}^|"'+=&:~'`、字面 `%20`/`%23`/`%2E`、`#`、`?`、重音、西里尔、首尾空格、嵌套目录);`updateSaveFetch` 的实体代理路径(C1)同样 PASS——它不是 native 结构性限制:代理由 AOT 构建期预生成,应用只需配置 `spring.sqltoy.native-entity-proxies` 列出实体类名(构建 classpath 需有 byte-buddy)。 Solon 侧同轮实测(CE 25.0.5.1):55 PASS / 0 FAIL / 0 KNOWN-LIMITATION(E 组 38 项同样全过,C1 亦 PASS)。

## native 下的 sql 资源文件名边界

- 文件名含**非法百分号转义**(`%` 后非两位十六进制,如 `p%cent.sql.xml`、`pct%%.sql.xml`)或**增补平面字符**(emoji 等)时,GraalVM 在收集 classpath 资源阶段即抛 `IllegalArgumentException: Error decoding percent encoded characters`,**整个 native 镜像构建失败**。发生在框架登记生效之前,sqltoy 无法规避,请避免此类文件名(JVM 模式不受影响);
- **Oracle GraalVM 25.0.4 工具链缺陷(已定位,非框架问题)**:该版本对文件名含 `#` 或 `?` 的 classpath 资源收集/查找有缺陷,`getResourceAsStream` 取不到(启动时报 sqlId 不存在)。最小 classpath(一个 jar + 一个目录 + 3 条 glob)即可复现,与 Spring Boot 管线、classpath 规模、glob 清单、sqltoy 代码均无关,显式转义 pattern 也无法绕过;**GraalVM CE 25.0.5.1 同条件全部正常**。native 构建请以 **CE 25.0.5.1+** 为基线,排除 Oracle 25.0.4。该缺陷发生在**资源收集阶段**(镜像内根本没有该资源),构建期烤清单也救不回来。另注意 Oracle 下 `getResource(name)` 对不存在的名字也返回 URL,不能当存在性判据。

## 并行查询线程池关闭等待默认值变更(三个框架同时生效)

`awaitTerminationSeconds` 默认由 `-1`(不等待)改为 **30 秒**,配置键为 `spring.sqltoy.taskExecutor.awaitTerminationSeconds` / `solon.sqltoy.taskExecutor.awaitTerminationSeconds` / `quarkus.sqltoy.task-executor.await-termination-seconds`。显式配过该值的项目不受影响,设 `<=0` 可恢复"不等待"。

- 变更方向是**把无界变成有界**:原先 `waitForTasksToCompleteOnShutdown=true`(默认)走 `shutdown()` 且不等待,destroy 立即返回,但池线程是非守护线程,JVM 仍会等任务跑完,实际等待无上界;现在最多等 30 秒;
- **超时后的处理三个框架有意不同**:Quarkus / Solon 的自建池在等待超时或被中断后强制 `shutdownNow()` 中断剩余任务;Spring 侧交给 `ThreadPoolTaskExecutor`,其超时**仅告警、不中断**(见 `ExecutorConfigurationSupport.awaitTerminationIfNecessary`),任务继续跑完;
- 影响面:关闭时仍在执行、且耗时超过 30 秒的并行查询,在 Quarkus / Solon 下会被中断。容器编排的优雅停机窗口(如 k8s `terminationGracePeriodSeconds`)小于该值时,请按部署环境调整此配置。

> 以下行为变更已移至 **6.0.17**（已发布的 6.0.16 制品不含）：`@if` 宏求值失败抛异常、`cache-arg` 失败默认 fail-fast、翻译缓存拉取失败默认 fail-fast、热路径计算/切列失败抛异常、并行查询失败保留 cause / 空闲连接监测恢复中断 / 假日志空 catch 补齐。详见 [6.0.17 发版公告](RELEASE-6.0.17.md)。

## 破坏性 API 变更:SqlUtil.SQL_INJECTION_KEY_WORDS 公开字段被移除

原 `public static Pattern[] SQL_INJECTION_KEY_WORDS` 改为私有 volatile 字段 + 三个公开方法:`getSqlInjectionKeyWords()`(返回防御拷贝)、`setSqlInjectionKeyWords(Pattern[])`(防御拷贝写入,拒绝 null / 空表 / 含 null 槽位)、`restoreDefaultSqlInjectionKeyWords()`(恢复内置默认表,供测试清理)。

- **升级动作**:外部代码若曾直接读写该字段,编译会失败。定制注入校验请改用配置 `spring.sqltoy.sqlInjectionRegexes` / `solon.sqltoy.sqlInjectionRegexes` / `quarkus.sqltoy.sql-injection-regexes`(Quarkus 侧正则含逗号,须用 `[0]`、`[1]` 索引形态书写,逗号分隔形态会把逗号当列表分隔符);确需编程式替换的改调 `setSqlInjectionKeyWords`;
- **动机**:公开数组字段可被直接换引用或改槽位,从而削弱 `SQL_KEYWORD` 级别的注入校验;改为私有 + 防御拷贝后这两条路径被堵住;
- **边界(不要误解为完全冻结)**:`setSqlInjectionKeyWords` 与 `restoreDefaultSqlInjectionKeyWords` 仍是公开方法,直接调用会**绕过** `SqlToyContext` 的"首个 context 生效"守卫。本次堵住的是"直接字段赋值 / 改数组槽位",不是"运行期任何替换都不可能"。

## 多加载器类加载的使用边界

按配置类名加载实现统一走多加载器解析且**优先线程上下文 classloader**,是为适配 Quarkus / Spring Boot 可执行 jar 等"应用类位于子加载器"的容器;单一 classloader 下结果与 `Class.forName` 一致。代价:同一 classloader 层级内存在**多份 sqltoy 制品**(OSGi、共享 lib 目录)时可能命中另一份的同名类,使自定义 `IdGenerator`/`JsonProvider` 等实现抛 `ClassCastException`。此类部署形态不在 sqltoy 支持范围,出现该异常请先消除重复制品。

## debug SQL ANSI 语法高亮(可选,默认关闭)

- 配置:`spring.sqltoy.sqlHighlight` / `solon.sqltoy.sqlHighlight` / `quarkus.sqltoy.sql-highlight`,默认 `false`;
- 高亮只作用于执行报告展示文本,`OverTimeSql` 等结构化模型持有不含 ANSI 的 SQL;`NO_COLOR` 环境变量可关闭着色;ANSI 面向终端,写入文件/CI 日志会带转义码;
- 统一化调整(与是否开启高亮无关):`save(All)` / `deleteAll` / `batchUpdate` 的内部 SQL 在配置 `sqlFormater` 时也会格式化;这些场景的超时回调 `OverTimeSql.getSql()` 开始携带 SQL(此前为 null)。

**刻意保留的既有行为**(避免为新增模块改变全体用户的语义):

- `link/Mongo` 仍每次调用新建 `MongoQuery` 实现并 `initialize`——Spring/Solon 的实现依赖每次从容器重取 `MongoTemplate`/`MongoDatabase`,改为缓存会让运行期替换 bean 的场景(多租户路由、refresh scope)拿到旧引用。Quarkus 侧的重复建池问题在 `QuarkusMongoQuery` 内按连接串缓存自建客户端解决;
- 悬挂连接符探测与清理正则统一按 Unicode 判词字符(Java 的 `\b` 在 JDK17 为 Unicode、JDK21 起默认 ASCII,依赖 `\b` 会让同一 SQL 在不同 JDK 改写结果不同),已改用显式 Unicode 字符类 `(?![_\p{L}\p{Nd}])`/`(?<![_\p{L}\p{Nd}])`,与逐字符探测同口径、跨 JDK 稳定;由 `SqlConfigParseUtilsEquivalenceTest` 的等价性/混合串用例锁定。
