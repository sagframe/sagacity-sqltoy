# sqltoy 6.0.18 发版公告

**核心框架 6.0.18 + Quarkus 扩展 1.0.2（独立版本线，内部依赖 core 6.0.18）**

> 本版无公开 API 变更、无破坏性行为变更：一处 SQL 解析路径的性能优化（processSql 结构段缓存），两处正确性修复（6.0.8 引入的 SQL 注释剔除缺陷、@include 在方言变体下按查询方言重新展开）。

## 一、processSql 结构段结果缓存（性能，默认开启）

配置启动解析只做一次，但每次查询仍要执行 processSql：循环展开、命名参数提取、`#[...]` null 条件裁剪、`@blank(?)` 替换。这些结构结果只由"参数是否存在"（null、空数组、空集合 vs 非空）决定，与具体值无关，却在每次调用中重算。

6.0.18 新增 `ProcessSqlStructureCache`：

- **键**：`@include` 展开后的 SQL 文本 + presence 签名（小写参数名 + 缺失/存在二分位）+ 方言 + 反斜杠转义约定；文本与签名之间用不可见分隔符隔离，不同语句不会互相命中。
- **值**：裁剪后的 SQL + 剩余参数名。
- **命中后**：按当前活值经 `matchNamedParam` 重新绑定（同签名不同值不会复用旧参数），随后仍执行值敏感段（`like`、`@value`、`@joinFields`、`@split`、`in`、null 替换）并还原 ? 占位符。因此 `@loop` 内联值、like 通配符、`@value` 不会被固化。

**明确排除**：`@if/@elseif/@else`（结构随具体值变化）、`@loop`（含 `@secure-loop`/`@loop-full`，同 size 异值会错命中）、`#[… is :param]` 与 `is not :param`（null 保留、空集合剔除，与 presence 二分不一致）。既无 `#[` 又无 `@blank(:name)` 的静态 SQL 不进入缓存，零额外开销。

**容量与生命周期**：上限 2048 条，超限有界淘汰；`SqlToyContext.destroy()` 清空（热更新/多 context 不残留旧键）；命中且参数被全部剔除时显式还原 `Object[0]`，下游 `params.length` 判断与未缓存路径一致。需要关闭时用 `ProcessSqlStructureCache.setEnabled(false)`（JVM 级 API，无配置项，用于等价性对比/排障）。

`@include` 由 SqlScriptLoader 在 processSql 之前展开，展开文本天然进入键。

**测试**：`ProcessSqlCacheEquivalenceTest`（24 例：开关等价、presence 不串、值重绑、方言与反斜杠转义入键、空数组形态、静态 SQL 不入缓存、`@if/@loop/is` 排除、入参不被改写、并发一致、clear 失效）与 `ProcessSqlStructureCacheIncludeTest`（13 例：静态/动态 include、`count-sql`、`@fast(@include(...))`、淘汰、destroy 清理、随机语料与关闭缓存对拍、并发不串）。

## 二、修复 6.0.8 引入的 SQL 注释剔除缺陷

6.0.8 的逐字符 `clearMark` 按首个 `]` 结束 `#[...]` 段。段内带循环下标时，段会提前收尾：

```sql
#[@if(size(:ids) > 0) and (@loop(:ids, " find_in_set(':ids[i]', port_id) ", " or "))] -- 目的港
```

`[:ids[i]]` 使段在 `[i]` 处结束，随后 `':ids[i]'` 的闭合引号被当成字符串起点，此后的 `--`、`/* */` 注释全部残留。真实报表 SQL 中表现为段后注释、ORDER BY 尾部注释随 SQL 发往数据库；尾部行注释还会吞掉分页追加的 `limit`/`top`/结束标记。

**修复**：

1. `#[...]` 段按 `[`/`]` 成对定位（`findPseudoSegmentEnd`，与 `processNullConditions` 同口径）；非 `#[` 的 `[...]` 仍按 SQL Server 方括号标识符（`]]` 转义）处理；
2. 段内递归剔除注释（深度上限 64，更深按原文保留以免 `StackOverflowError`）；段内字符串里的 `--`/块注释仍按字面量保留，不会吃掉段尾 `]`；
3. 未闭合的引号、方括号、块注释不再整段保留，按普通字符继续，保证其后注释仍被剔除（非法 SQL 交数据库报错）；
4. 尾部行注释兜底：`sqlTailSeparator` 在末行含 `--` 且引号语义存疑（方言反斜杠转义致奇偶错位）时补换行，`markOriginalSql` 对尾部行注释补换行，避免追加的 limit/top 被 `--` 吞掉；旁路 `new SqlToyConfig(id, rawSql)` 同样受保护；
5. 自定义 `count-sql` 不经 `parseSqlToyConfig`，现挂载前按当前方言 clearMark 一次，避免注释干扰 `#[]`、命名参数与占位符识别。

Oracle hint（`/*+ */`）、MySQL 可执行注释（`/*! */`）、引号字面量、PG `E''`/`$tag$`、Oracle `q'[...]'` 保持原样。

**测试**：`SqlUtilClearMarkDeepTest`（32 例：真实缺陷 SQL 零残留、新旧实现差分、`[:ids[i]]` 最小形态、行/块/hint/HTML 注释、字面量保留、段递归与深度上限、未闭合降级、幂等与模糊测试）与 `CustomCountSqlClearTest`（5 例）。

**可见变化**：生成的 SQL 文本会变（此前泄漏的注释消失），无 API 变更。若单元测试断言 SQL 文本，需同步更新断言。

## 三、@include 在方言变体下按查询方言重新展开

`@include(sqlId)` 首次展开后按父 sqlId 回写缓存，首个查询方言的片段被固化，后续其它方言查询会静默复用错误 SQL——被 include 的 sqlId 存在 `sqlId_dialect`/`dialect_sqlId` 变体时（如 `nvl` 与 `coalesce`、分页/日期语法差异）尤其明显。

**修复**：`Include` 增线程内方言敏感性跟踪（仅在 loader 展开区间开启，直接调用宏不留残留）——展开命中方言变体，或该 id 存在任一已知变体（遍历 `DataSourceUtils.DBNameTypeMap`，含 `postgres`/`mssql` 别名与 `oracle11`/`postgresql14`/`mysql57` 回退链）即标记敏感。loader 仅在"非 `@include(:param)` 且不敏感"时按实际命中 key 原子回写并置 `hasIncludeSql=false`；敏感场景保留原始配置、按查询方言惰性重展开，重展开仍以原始 dialect 解析基座 SQL，`count-sql` 同步惰性转换。`@include(:param)` 每次动态展开、永不入缓存；代码编写的 SQL（`codeSqlCache`）同样跳过方言敏感条目。`@fast(@include(...))` 已覆盖。

**测试**：`SqlScriptLoaderIncludeDialectIsolationTest`（18 例：先 base 后变体、先变体后 base、三方言轮换、前缀/后缀命名、oracle11 回退、`@fast`、`count-sql`、code SQL、`@if` 内 include、并发方言查询互不串用）及 `ProcessSqlStructureCacheIncludeTest` 中的 include 用例。

## 四、Quarkus 扩展 1.0.2

独立版本线，内部依赖 core 6.0.18，基线 Quarkus 4.0.1 / Java 21+；Quarkus 3.x LTS（Java 17）**未适配**。

## 兼容与升级

- **依赖坐标**：`com.sagframe:sagacity-sqltoy:6.0.18`（spring / spring-starter / solon-plugin 与 core 同版本）；Quarkus 用 `com.sagframe:sagacity-sqltoy-quarkus:1.0.2`。
- **破坏性变更**：无。未新增/删除配置项；结构缓存为内部实现，可经 API 关闭。
- **升级后建议验证**（正对应本次修复的形态）：
  1. `#[...]` 段内含 `@loop(... ':ids[i]' ...)` 且段后有注释；
  2. 分页语句最后一行带 `--` 注释；
  3. `@include(sqlId)` 指向的对象存在方言变体，且至少两种方言查询；
  4. 自定义 `count-sql` 带注释。
- **回滚安全**：无表结构变更、无 API 变更，缓存仅在内存。

版本线与承诺边界见[版本与支持策略](https://sagframe.github.io/sqltoy-docs/introduction/support_policy.html)；逐条明细见 `trunk/sqltoy-orm-core/changelog.md` 的 v6.0.18。
