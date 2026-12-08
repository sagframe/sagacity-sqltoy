# sqltoy 6.0.17 发版公告

本版集中发布 6.0.16 发版说明中描述、但**实际未随已发布 6.0.16 制品发布**的行为变更与收口（中央仓库 6.0.16 jar 构建于 2026-12-06 19:25，早于这些变更的提交），并修复一处 `cache-arg` `tighten` 被翻译层 fail-fast 绕过的缺口。仍在用 6.0.16 的项目升级到 6.0.17 后这些变更才会生效。

## JVM 级静态配置"首占"策略调整(行为变更)

- 未显式配置的项不再认领首占权:此前未做任何配置的 `SqlToyContext` 也会认领 `runtimeConstants` 等键并以默认值覆盖全局;现仅显式 setter / 非空配置才认领;
- 持有者 `destroy()` 或 `initialize()` 失败时释放首占权并把已写入的 JVM 级静态配置还原为框架默认(此前失败只释放权、脏值残留,`destroy()` 从不释放);初始化失败后重试、devtools/热重启的新 context 可重新认领;
- 行为变化:同 JVM 内若还有其它**存活**的 `SqlToyContext`(测试套件缓存的多上下文、父子容器、多租户/多库),销毁持有者会让它们读到**默认**全局配置(`functionConverts`/`reservedWords`/注入正则/`dialectMap`/`locale` 等)。注入正则回落**内置默认表**(非空表),不会变宽松;持有者显式配置过 `workerId` 时,销毁还会重置 Snowflake worker,存活方下次按 IP 重新推算;
- 单 context 应用(绝大多数)无可见变化;一台机器部署多个项目是各自独立 JVM,不受影响。

## `@if` 宏求值失败改为抛异常(行为变更)

旧行为在表达式混用 `&&`/`||` 或日期/参数不可求值时静默返回 `true`/`false`,可能保留或剔除片段而产出与意图不符的 SQL;新行为直接抛 `IllegalArgumentException`(异常信息带表达式线索),正常 true/false 与空集合返回 false 不变。

**抛错时机**:错误在 **SQL 执行期**(带实际参数的动态解析)抛出,启动期只解析 SQL 结构、不求值 `@if`。升级验证须实际执行相关 SQL、不能仅凭启动成功判断:混用 `&&`/`||` 一旦被求值必抛(空数组/空集合参数也不再绕过该校验),非法日期加减/参数不匹配随运行时参数值间歇触发。升级时请检查 SQL 中 `@if`/`@elseif` 表达式,避免依赖静默兜底。**此变更无配置开关可回退**。

补充修复:`HR-01`/`CN-2` 等编码字面量曾被加减切割误判为算术式,`ExpressionUtil.calculate` 抛异常会中止查询;现左段非数字按字面量比较,`1 + 2`、`(1) - 2` 等含空格算术仍正常求值(`MacroIfLogicTest` 覆盖)。

## `cache-arg` 失败默认 fail-fast(行为变更)

旧行为在缓存缺失或匹配异常时吞掉异常并保留原参数,查询范围可能扩大;新行为默认 `fail-policy=fail-fast` 抛 `IllegalArgumentException`,可选 `tighten` 将匹配结果置为单 null 元素哨兵(`in` 渲染 `in (null)` 恒0行)以收紧条件。XML 属性 `fail-policy`,QueryExecutor 侧 `CacheArg.failPolicy(...)`。`fail-policy` 值无法识别会回落 `fail-fast` 并打 warn 日志。"未匹配到 key" 的正常路径(`unmatched-return-self` / `cache-not-matched-value`)不变。

**tighten 覆盖范围(本版修复后)**:`tighten` 对缓存缺失/为空、匹配阶段异常、**以及翻译缓存拉取失败**均生效。修复前翻译层默认 fail-fast 抛出的 `IllegalArgumentException` 会绕过 `tighten`(见下方缺陷修复)。升级时请确认翻译缓存可用;若需空结果兜底请显式配置 `fail-policy="tighten"`。

## 翻译缓存拉取失败默认 fail-fast(行为变更)

旧行为在 sql/service/rest 拉取翻译缓存失败时吞异常并返回空,业务侧只能看到“dataset is empty”;新行为默认 `translateFetchFailPolicy=fail-fast` 抛 `IllegalArgumentException`(含 bean/method/cache 与完整 cause),可选 `warn` 记完整堆栈后返回 `null`(与"成功但无数据"一致)。配置:`spring.sqltoy.translateFetchFailPolicy` / `solon.sqltoy.translateFetchFailPolicy` / `quarkus.sqltoy.translate-fetch-fail-policy`;无法识别的值回落 `fail-fast` 并打 warn 日志。后台缓存变更检测线程仍不因失败退出(含增量更新路径均打完整堆栈)。

**影响面**:翻译缓存懒加载,启动期不拉取数据,DB/service/rest 暂时不可用**不影响启动**;风险在运行期——首次用到某缓存时拉取失败、或检测线程清空缓存后数据源恰好故障,会使相关查询抛错(旧行为返回未翻译数据)。可用性优先请显式配 `warn`。

## 热路径计算/切列失败改为抛异常(行为变更)

`ExpressionUtil.calculate` 旧行为计算失败返回原表达式字符串;`CollectionUtil.hashList` / `sliceColumn` 旧行为吞异常分别返回空 Map / null。现统一抛 `IllegalArgumentException`(带表达式或列名线索与 cause)。升级时请检查非法表达式与反射属性配置,避免依赖静默兜底。注意 `hashList` 在 `keyToStr=true` 时遇 null key 会抛错(旧行为静默丢行),存量树形/关联数据含 null 主键时由“静默不完整”变为显式报错。

## 并行查询失败保留 cause / 空闲连接监测恢复中断 / 假日志空 catch 补齐

- `ParallelQueryResult` 新增 `cause`,`ParallelQueryExecutor` 失败时写入,`parallelQuery` 抛出的 `DataAccessException` 携带该根因(对齐分片 `DialectExecutor`/`ShardingResult`);
- `IdleConnectionMonitor` 启动延时被中断时恢复 `Thread.interrupt` 标志,与循环内 sleep 及文件监听线程一致;
- `FileUtil.getFile` classpath URI 解析失败改为 warn 并回退 `URL.getPath()`;`BeanUtil.matchEnumInstance` / `ResultUtils.mssqlGeometryBytesToWKT` 失败契约不变(仍返回 null),补 debug 日志。

## 缺陷修复

**`cache-arg` `tighten` 被翻译层 fail-fast 绕过**

- 问题:`ParamFilterProcessor.filterCache` 的 `catch (IllegalArgumentException e) { throw e; }` 本意是避免二次包装 cache-arg 自身 fail-fast 抛出的异常,但无差别拦截了翻译层拉取失败抛来的 `IllegalArgumentException`(默认 `translateFetchFailPolicy=fail-fast`)并重抛,使 `fail-policy="tighten"` 没机会执行——用户按 6.0.16 发版说明只配 `tighten`,缓存拉取失败时查询照样抛错,与文档承诺不符;
- 修复:cache-arg 自身 fail-fast / 配置错误改抛内部专用异常类型并按类型重抛,避免二次包装;其余 `IllegalArgumentException`(翻译拉取失败、匹配阶段 IAE、嵌套 cache-arg 同前缀异常等)一律按 cache-arg `fail-policy` 处理——`tighten` 置空匹配生效、`fail-fast` 包装并保留完整 cause 链;
- 回归:`ParamFilterProcessorCacheArgTest` 新增 5 例(翻译拉取失败 × tighten 置空、× fail-fast 包装 cause、warn 返回 null × tighten、非 cache-arg 前缀 IAE × tighten、嵌套 cache-arg 同前缀 IAE × tighten)。

**cache-arg 空匹配 × `#[...]` 动态块放宽查询(安全级修复)**

- 问题:cache-arg 空匹配(tighten 失败、或正常未匹配默认)原写空数组 `new Object[0]`,在 `#[where x in (:ids)]` 动态块写法下被 `processMarkContent` 整块剔除条件,使权限过滤消失、**查询放宽到全表**(与"收紧到空结果"意图相反,数据权限场景危险);普通 `where x in (:ids)` 渲染 `in (null)` 恒0行不受影响;
- 修复:空匹配统一改用单 null 元素哨兵 `new Object[]{null}`(`emptyMatchSentinel`)——非空数组保留 `#[...]` 条件、in 渲染 `in (null)` 恒0行,单条件 `#[...]` 段与普通 in 两种写法都正确收紧到空结果;覆盖 tighten 失败路径与正常未匹配默认路径(后者为既有同源缺口,一并修正);
- 已知限制(本版未改):哨兵只保证"该参数本身非空"。同一个 `#[...]` 段内若还有其它为 null 的参数,`processMarkContent` 仍会整段剔除(实测 `#[and org_id in (:orgIds) and status=:status]` + `status=null` → 条件消失、查询放宽)。数据权限类 cache-arg 务必让权限条件单独成段;回归用例 `multiParamBlockDropsConditionWhenOtherParamNull` 锁定该边界;
- 行为变化(升级需注意):`#[...]` 写法下 cache-arg 未匹配/tighten 由"放宽(全表)"纠正为"恒0行";
- 回归:`ParamFilterProcessorCacheArgTest` 增 `#[...]` 端到端用例(哨兵保留条件、渲染 `in (null)`)与多条件段边界用例。

**`cache-arg` 等值倒排索引的失效前提(升级需注意)**

- 本版起 `prior-match-equal="true"`(编程侧 `CacheArg` 默认 true)的等值匹配改为按列倒排直查,索引随翻译缓存同生命周期失效:`putCacheData`/`clear`/`removeCache`、`CacheUpdateWatcher` 全量/增量、`TranslateUtils` 动态单条/批量 put、`FIFOMap` 容量淘汰与 keepAlive、`SqlToyDaoSupport.translate` 动态回写均已接入;
- 若绕过上述写路径,直接修改 `TranslateManager.getCacheData()` 返回的 map(javadoc 中"要做增量更新可以对这里的数据进行修改"的写法),索引要等到下一次失效事件才重建:期间只漏不误含——新增行、改值后的新值可能查不到,陈旧值由 live 行复验挡住。此类用法请在改动后调用 `TranslateManager.invalidateMatchIndex(cacheName, cacheType)`,或改用 `putCacheData(cacheName, cacheType, map)`;
- 索引常驻内存约为缓存本身 1~2 倍(20 万行 2 列实测 ≈360 B/行),百万行级字典请评估内存,或保持 `prior-match-equal="false"` 走原全表扫;
- 另:`cache-mapping-max` 显式写 0/负数按默认上限(500)处理(此前 0 会静默变成"一个 key 都不匹配":旧实现因先处理首行返回 1 个,倒排实现会在开始前直接返回 0 个),与 `CacheMatchFilter.matchSize` 的"<=0 忽略"语义一致;
- 回归:`CacheArgExactMatchEquivalenceTest`(10 万 + 5 万轮对拍旧行外层全表扫,另 3 万 + 3 万轮强制/极小预算降级对拍)、`CacheMatchIndexEhcacheIntegrationTest`(真实 Ehcache 堆内 + offheap 身份复用与失效)、`TranslateDynamicWritebackIndexTest`(动态回写后失效)锁定。

**`@if` 空集合参数绕过混用运算符校验**

- 问题:`MacroIfLogic.evalLogic` 先对空数组/空集合参数返回 false,再进入表达式求值;写错的 `&&`/`||` 混用表达式只要携带空集合参数就会被静默剔除,不抛异常;
- 修复:表达式规范化和混用运算符校验移到空集合短路之前;正常空数组/空集合仍返回 false,仅非法混用表达式抛 `IllegalArgumentException`;
- 回归:`MacroIfLogicTest.testMixedAndOrWithEmptyCollectionThrows`。

**`clearSymMarkContent` 单遍扫描跨边界标记遗漏**

- 问题:单遍优化后,删除一个对称片段会使前后文本拼出新的起始标记(如 `##[][x]` 删除首个 `#[...]` 后拼出 `#[x]`),旧重扫实现会继续删除,新实现漏留;
- 修复:删除后检测跨边界拼出新起始标记的罕见情况,仅该情况回退旧重扫语义;正常 SQL 仍单遍,边界检测只比较尾部字符避免退化扫描;
- 回归:`ClearSymMarkEquivalenceTest` 跨边界用例 + 20 万随机长输入差分 + 穷举短输入差分。

**`translateFetchFailPolicy=warn` 返回 null 的调用方 NPE**

- 问题:warn 契约改为返回 null 后,`TranslateUtils` 动态缓存回写直接 `getCacheData(...).putAll(...)`、`SqlToyDaoSupport.getTranslateCache` 直接 `cacheData.isEmpty()`,缓存拉取失败时 NPE;
- 修复:两处均按空缓存处理(动态回写用局部空 map,不污染主缓存),新增 `TranslateCacheNullGuardTest`。

**缓存增量更新日志补完整堆栈**

- `CacheUpdateWatcher` 增量更新 catch 由仅打 `e.getMessage()` 改为补完整堆栈,对齐“检测线程打完整堆栈”表述。

**`SqlToyContext.getBean` 失败日志补完整 cause**

- 旧日志两处 `{}` 却只传 `e.getMessage()`,bean 名丢失且无堆栈;现按 bean 名打完整 cause,返回 null 契约不变;
- `EntityManager` 解析 `@Id(generator="@bean(...)")` 时若 bean 缺失或类型不是 `IdGenerator`,抛 `IllegalArgumentException`(避免把 null 装入生成器缓存后取号才 NPE)。

**XSD 补 `cache-fail-policy` 兼容属性**

- 解析器支持旧属性名 `cache-fail-policy`,但 XSD 此前只有 `fail-policy`,旧配置在 IDE 中会被误报为非法属性;
- 现 XSD 同时收录两者,语义相同;同时出现时以 `fail-policy` 为准,新增 `CacheArgFailPolicyXsdTest` 锁定两种写法均通过 Schema 校验。

**DB2 GSE 探测失败偏内置形态 / 雪花 worker 初始化失败响亮报错(行为变更)**

- `probeDB2GseSchema` 探测异常由回落 `TRUE` 改为 `FALSE`(warn+堆栈),避免无 GSE 时误用 `db2gse.ST_GeomFromText` 致 -408;探测成功路径不变;
- `setWorkerAndDataCenterId` 失败时回滚默认常量、保持可重试,并抛 `IllegalArgumentException`(完整 cause);同时 `SnowflakeIdGenerator.resetWorker()` 清空已懒创建的缓存 worker,避免常量已回滚而 idWorker 仍固化旧 workerId;显式配置非法属性或推算异常会在启动/首次取号时可见,不再静默留下半初始化 worker。

**Quarkus SqlToyResourceRegistry 关闭生命周期**

- `closeAll`/`closeAllAndSeal` 原子换出整批登记项、锁外逐项关闭;并发关闭不重复 close;单项失败(含 `LinkageError`)继续释放其余资源;
- `ShutdownEvent` 后晚登记资源立即关闭;`SqlToyContextProducer` 新生命周期 `open` 清理残留并重新开放登记;同 ClassLoader 多应用重叠仍不支持。

**REST 翻译缓存 4xx/5xx 空 body 绕过 fail-fast**

- 问题:`HttpClientUtils.doPost` 不检查 HTTP 状态,500/503 空 body 被 `TranslateFactory` 当成“成功但无数据”,默认 `translateFetchFailPolicy=fail-fast` 不抛异常;
- 修复:JWT 401 重试后统一对 `status>=400` 抛 `DataAccessException`(带状态码);200 空 body 仍按成功空结果处理;
- 回归:`TranslateRestHttpStatusTest` 覆盖 500/503 空 body fail-fast、warn 返回 null、200 空 body 与正常数据解析。

**JDBC 资源释放空 catch 统一收口(可观测性)**

- 新增 `SqlUtil.closeQuietly(AutoCloseable...)` / `rollbackQuietly(Connection)`:连接关闭/回滚失败 warn 带堆栈、不向外抛;ResultSet/Statement 关闭失败 debug 避免逐查询日志风暴;
- `DBTransUtils`、`SqlUtil` 查询/批量/存储过程收口、`DialectUtils`/`DefaultDialectUtils`/`IdleConnectionMonitor` 的 finally 关闭统一走上述工具,消除空吞或把关闭失败抬成业务 error 的不一致。

## 升级建议

1. 全量检索 `@if`/`@elseif` 中混用 `&&` 与 `||` 的表达式并改写(唯一无开关、必现破坏的变更);
2. 按业务取向选策略:可用性优先 → `translateFetchFailPolicy=warn` + cache-arg `tighten`;正确性优先 → 保持默认 fail-fast 并确保翻译数据源高可用;
3. 升级验证要执行 SQL(树形/翻译列/cache-arg 权限/含日期加减的 `@if`),不能只凭启动成功;
4. 多 context 部署(父子容器/多租户/测试套件)单独评估首占释放影响,单 context 应用可忽略。

## Maven 坐标

core / spring / spring-starter / solon-plugin 升级为 `6.0.17`;Quarkus 扩展独立版本线随 core 升级发布 `1.0.1`(内部依赖 core 6.0.17,基线 Quarkus 4.0.1 / Java 21+)。完整逐条明细见 `changelog.md` 的 v6.0.17 章节。