# sqltoy 6.0.16 / 6.0.17 合并发布公告

**核心框架 6.0.17 + Quarkus 扩展 1.0.1（独立版本线）**

> **当前版本**：核心 **6.0.18**、Quarkus 扩展 **1.0.2**。本文档仅说明 6.0.16 → 6.0.17 这一步；详见 [6.0.18 发版公告](announce-6.0.18.md)。

## 重要说明：关于 6.0.16 制品

6.0.16 发版说明早期版本曾列出六处行为变更（JVM 静态首占收口、`@if` 求值抛异常、`cache-arg` fail-fast、翻译缓存 fail-fast、热路径抛异常、吞异常收口），但**已发布到中央仓库的 6.0.16 制品（构建于 2026-12-06 19:25）实际不含这些变更**——它们自 **6.0.17** 起才真正发布。

因此：

- 仍在用中央仓库 **6.0.16** 的项目，上述行为变更对你**尚未生效**；升级到 6.0.17 后才会生效，请逐项评估。
- 6.0.16 **实际已生效**的内容（Quarkus 扩展首版、`ignore-entity-schema`、`distribute-id-key-namespace`、debug SQL 高亮、`awaitTerminationSeconds` 默认 30 秒、`SQL_INJECTION_KEY_WORDS` 字段移除等）本公告一并列出。
- 下文按"新增能力 / 行为变更 / 缺陷修复"统一组织，不再区分两个版本的归属；凡 6.0.17 才生效的行为变更均在第二节集中标注。

---

## 一、新增能力

### 1. Quarkus 正式扩展（runtime + deployment）

新增 `sagacity-sqltoy-quarkus` 与 `sagacity-sqltoy-quarkus-deployment`，构成正式 Quarkus 扩展（基线 **Quarkus 4.0.1 / Java 21+**，扩展自身走独立版本线，与核心 6.0.x 解耦）：

- CDI 自动装配 `SqlToyContext` / `LightDao` / `SqlToyDao` / `SqlToyLazyDao` / `SqlToyCRUDService`，应用自定义同类型 bean 时默认产出自动退让；通用 CRUD Service 写方法带 `@Transactional`（与 Spring 版一致，批量写中途失败整体回滚），读方法 SUPPORTS；Narayana 事务内同一数据源复用同一连接；
- **零配置实体发现**：构建期经 Jandex 索引发现 `@Entity` / `@SqlToyEntity`，沿父类链收集继承字段、级联类型与主键生成器；
- 配置前缀 `quarkus.sqltoy.*`，与 `spring.sqltoy.*` 同语义集；类名型扩展点支持 CDI bean 名称与全限定类名两种写法；
- 内置 Lettuce 分布式 ID 生成器、Caffeine 翻译缓存管理器、MongoDB 查询；Elasticsearch 经 `<eql>` + `lightDao.elastic()`；
- native 支持：构建期完成反射/资源登记与 `updateSaveFetch` 实体代理预生成。

**1.0.1 相对 1.0.0 的改进**：构建期信息 bean 产出迁移到 Quarkus 官方推荐的 `ServiceRegistrar`（消除 `@Recorder`/`RuntimeValue` 弃用用法）；Redis 共享客户端按 URI 分段锁、移除全局锁；资源登记表原子 drain 与关闭生命周期收口；动态回写后失效 cache-arg 倒排。

详见 [Quarkus 集成参考](https://sagframe.github.io/sqltoy-docs/#/config/quarkus)。边界：Quarkus 3.x LTS（Java 17）未适配。

### 2. `ignore-entity-schema`：切库部署忽略实体 schema

解决实体 `@Entity(schema="xxx")` / `tableName="schema.table"` 把源库 schema 固化进全部生成 SQL，切库（Oracle/MySQL → 达梦/金仓/瀚高）或多租户按连接切 schema 时报"表不存在"的问题。

```yaml
spring:
   sqltoy:
      ignore-entity-schema: true   # Solon: solon.sqltoy.ignoreEntitySchema: true
```

解析期剥离实体注解 schema，对象 CRUD、级联、分表、lambda join、autoDDL 存在性检查与外键排序全部走裸表名（回退连接当前 schema），业务代码与注解零改造。默认关闭。边界：只影响实体注解，手写 SQL 里的 `schema.table` 需自行调整。

### 3. `distribute-id-key-namespace`：分布式 ID 计数 key 命名空间

解决多应用/多库共用同一 Redis 时同名表共用计数 key、流水号交错跳号的问题。

```yaml
spring:
   sqltoy:
      distribute-id-key-namespace: db1   # 最终 key: SQLTOY_GL_ID:db1:<tableName>[:<signature>]
```

固定框架标签 `SQLTOY_GL_ID:` 不被替代（`SCAN SQLTOY_GL_ID:*` 审计入口不变）；空命名空间兼容存量 key；**同一逻辑库所有实例须配相同命名空间**；命名空间只进 Redis key、不进 ID 值（跨库全局唯一请拼业务签名或用雪花/UUID）。默认空。

### 4. debug SQL ANSI 语法高亮（可选）

新增 `sqlHighlight`（Spring/Solon/Quarkus，默认关闭），按方言族为关键字、字符串、数字、注释着色，可与 `sqlFormater` 叠加，`NO_COLOR` 环境变量一键关闭。只影响控制台展示，`OverTimeSql` 等结构化模型始终保存无 ANSI 原文。

### 5. cache-arg 等值匹配倒排索引（性能，6.0.17）

`priorMatchEqual=true` 时不再对翻译/字典缓存全表扫描，改为按列懒建小写倒排、Hash 直查候选行（`CacheMatchIndex`/`CacheArgExactMatcher`），like 路径不变。大字典场景 CPU 数量级下降（10k 行单精确约 0.007~0.035 ms/op、三精确约 0.018~0.086 ms/op，跨跑批区间）。索引与缓存写路径同生命周期失效，命中前对 live 行复验防陈旧假阳性；候选过密/并发构建被打断时降级为按 map 序扫描（结果不变）。**大字典 XML 须配 `prior-match-equal="true"` 才走 Hash 等值**。语义与旧全表扫逐位一致（含重复参数、大小写变体、key/名称交叉命中、maxLimit 截断），有 15 万轮随机差分回归锁定。

---

## 二、行为变更（升级需注意）

> 本节除 `awaitTerminationSeconds`、`SQL_INJECTION_KEY_WORDS` 两项随 6.0.16 生效外，其余均自 **6.0.17** 起生效。

### 1. `@if` 宏求值失败改为抛异常（无回退开关）

表达式混用 `&&`/`||`、非法日期加减、参数类型不匹配时，由原来的静默 `true/false` 改为抛 `IllegalArgumentException`。错误在 **SQL 执行期**抛出（启动期不求值），**升级验证须实际执行相关 SQL**，不能只凭启动成功。空数组/空集合参数仍返回 false，但不再让非法混用表达式绕过校验。

补充：`HR-01`、`1-A` 等编码字面量（含数字开头、带引号）不再被加减切割误判为算术式而中止查询，按字面量比较；`(1+2)-3` 等复合括号算术仍正常求值。

**升级动作**：全量检索 `@if`/`@elseif` 中混用 `&&` 与 `||` 的表达式并改写（唯一无开关、必现破坏的变更）。

### 2. `cache-arg` 失败默认 fail-fast

缓存缺失或匹配异常时，由"吞异常保留原参数（可能扩大查询范围）"改为默认 `fail-policy=fail-fast` 抛 `IllegalArgumentException`；可选 `fail-policy="tighten"` 将匹配结果置为单 null 哨兵（`in` 渲染 `in (null)` 恒 0 行）收紧条件。

- **权限条件须单独成段**：同一 `#[...]` 段内还有其它 null 参数时整段仍会被剔除（已知限制），数据权限类 cache-arg 务必让权限条件单独一个 `#[...]` 段；
- `tighten` 对缓存缺失/为空、匹配异常、翻译缓存拉取失败均生效（修复了翻译层 fail-fast 绕过 tighten 的缺口）；
- 策略值无法识别会回落 fail-fast 并告警；正常"未匹配到 key"仍走 `unmatched-return-self` / `cache-not-matched-value`。

### 3. 翻译缓存拉取失败默认 fail-fast

`TranslateFactory.getCacheData` / `getServiceData` 由"吞异常返回空"改为默认 `translateFetchFailPolicy=fail-fast` 抛异常（带 bean/method/cache 与完整 cause）；可选 `warn` 记堆栈后返回 null。翻译缓存懒加载，**不影响应用启动**，风险在运行期首次拉取失败。REST 翻译缓存 4xx/5xx（含空 body）不再被当成"成功但无数据"。后台缓存变更检测线程仍吞异常保活，但补完整堆栈。

**升级动作**：确认翻译 sql/service/rest 可用；可用性优先场景显式配 `warn`。

### 4. 热路径计算/切列失败改为抛异常

`ExpressionUtil.calculate`、`CollectionUtil.hashList` / `sliceColumn` 失败由"返回原表达式/空 Map/null"改为抛 `IllegalArgumentException`，不再静默错算或丢行。`hashList` 在 `keyToStr=true` 遇 null key 会抛错（旧行为静默丢行），存量树形/关联数据含 null 主键的由"静默不完整"变为显式报错。

### 5. JVM 级静态配置"首占"收口

未显式配置的项不再认领首占权；持有者 `destroy()`/初始化失败时释放首占并把已写入的 JVM 级静态配置还原为框架默认。仅影响同 JVM 多 context 部署（测试套件、父子容器、多租户）；单 context 应用无可见变化。雪花 worker 初始化失败改为抛异常并回滚常量 + 清空缓存 idWorker，避免半初始化撞号。

### 6. 并行查询线程池关闭等待默认 30 秒（随 6.0.16 生效）

`awaitTerminationSeconds` 默认由 `-1`（不等待）改为 **30 秒**，三框架同时生效。Quarkus/Solon 超时后中断剩余任务，Spring 超时仅告警不中断。容器优雅停机窗口小于该值时请按部署环境调整；显式配过该值的项目不受影响。

### 7. 破坏性 API：`SqlUtil.SQL_INJECTION_KEY_WORDS` 公开字段移除（随 6.0.16 生效）

原 `public static Pattern[]` 改为私有 + 防御拷贝方法（`getSqlInjectionKeyWords()` / `setSqlInjectionKeyWords()` / `restoreDefaultSqlInjectionKeyWords()`）。外部直接读写该字段会编译失败，定制注入校验请改用配置 `sqlInjectionRegexes`（Quarkus 侧含逗号正则须用 `[0]` 索引形态）或调 `setSqlInjectionKeyWords`。

---

## 三、主要缺陷修复

- **cache-arg tighten 绕过缺口**：翻译层 fail-fast 抛出的异常不再绕过外层 `tighten`；不再靠消息前缀区分异常，嵌套 cache-arg 同前缀异常也按外层策略处理。
- **cache-arg 空匹配放宽查询（安全级）**：空匹配由空数组（`#[...]` 写法下整段剔除、放宽到全表）改为单 null 哨兵（恒 0 行），普通 in 与单条件 `#[...]` 段都正确收紧。
- **clearSymMarkContent 单遍扫描等价性**：修复删除片段后跨边界拼出新 `#[` 标记时漏删；正常 SQL 保留单遍性能优化。
- **JDBC 资源释放统一** `closeQuietly`/`rollbackQuietly`：连接关闭/回滚失败 warn 带堆栈、ResultSet/Statement 关闭失败 debug，消除 finally 空 catch，单项失败不中断其余资源释放。
- **并行查询失败保留 cause**；`IdleConnectionMonitor` 恢复 interrupt 标志；补齐假日志空 catch（枚举匹配/mssql geometry 解码返回值契约不变，`FileUtil.getFile` classpath URI 失败改 warn + path 回退）。
- `SqlToyContext.getBean` 失败打完整 cause（返回 null 不变）；`@bean` 主键生成器缺失/类型错误改为启动期响亮失败。
- DB2 GSE 探测失败改为偏内置形态（原误选 db2gse 致 -408）；金仓 kingbase URL 按前缀兜底识别方言。
- 子加载器/容器环境 9 处 `Class.forName` 改 TCCL 兼容加载；AOT 登记补齐父类链与级联类型；jar 内单文件翻译配置 native 下不再丢失。
- 缺 Druid 时 `sqlFormater` 不再抛 `NoClassDefFoundError`，自动回退原文；动态 SQL 悬挂 `and/or` 清理结果跨 JDK 一致。
- Spring native 资源名还原/元字符转义/构建期烤制清单等一系列 native 启动与资源登记修正（详见 6.0.16 发版说明）。

---

## 四、升级建议

1. 依赖版本改为 **6.0.17**；Quarkus 项目引入 `sagacity-sqltoy-quarkus:1.0.1`（需 Java 21+）。
2. 全量检索 `@if`/`@elseif` 中混用 `&&` 与 `||` 的表达式并改写（唯一无开关、必现破坏）。
3. 检索是否直接使用 `SqlUtil.SQL_INJECTION_KEY_WORDS` 字段，改用配置或 setter。
4. 按业务取向选策略：可用性优先 → `translateFetchFailPolicy=warn` + cache-arg `tighten`；正确性优先（数据权限）→ 保持默认 fail-fast 并确保翻译数据源高可用，权限条件单独成段。
5. 容器部署确认停机窗口与 `awaitTerminationSeconds`。
6. **升级验证要实际执行 SQL**（树形/翻译列/cache-arg 权限/含日期加减的 `@if`），不能只凭启动成功。
7. 大字典 cache-arg 如需性能收益，XML 配 `prior-match-equal="true"`。

---

## 五、Maven 坐标

```xml
<dependency>
    <groupId>com.sagframe</groupId>
    <artifactId>sagacity-sqltoy-spring-starter</artifactId>
    <!-- solon 适配: sagacity-sqltoy-solon-plugin -->
    <!-- 传统 spring: sagacity-sqltoy-spring -->
    <!-- 单纯 sqltoy: sagacity-sqltoy -->
    <!-- jdk8 对应: 5.6.100.jre8 -->
    <version>6.0.17</version>
</dependency>
```

Quarkus 扩展独立版本线（应用只引 runtime，deployment 由构建工具链自动解析）：

```xml
<dependency>
    <groupId>com.sagframe</groupId>
    <artifactId>sagacity-sqltoy-quarkus</artifactId>
    <version>1.0.1</version>
</dependency>
```

扩展内部依赖 sqltoy core 6.0.17、基线 Quarkus 4.0.1 / Java 21+。

---

## 六、文档

| 文档 | 地址 |
| --- | --- |
| 6.0 升级指南 | <https://sagframe.github.io/sqltoy-docs/#/introduction/upgrade_6.0> |
| Quarkus 集成参考 | <https://sagframe.github.io/sqltoy-docs/#/config/quarkus> |
| 分布式 ID 命名空间 | <https://sagframe.github.io/sqltoy-docs/#/primarykey/distribute_id_namespace> |
| 换库迁移适配指引 | <https://sagframe.github.io/sqltoy-docs/#/introduction/db_migration> |
| sqltoy 配置参数参考 | <https://sagframe.github.io/sqltoy-docs/#/config/sqltoy_config> |

完整逐条变更明细见源码仓库 `trunk/sqltoy-orm-core/changelog.md`；分版本详细说明见 `release-6.0.16.md` / `release-6.0.17.md`。