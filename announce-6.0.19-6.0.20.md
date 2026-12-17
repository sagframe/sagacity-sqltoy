# sqltoy 6.0.19 / 6.0.20 合并发布公告

**核心框架 6.0.20 + Quarkus 扩展 1.0.4（独立版本线）**

> 本公告合并 6.0.19 与 6.0.20 两个版本的内容，作为一次完整的升级说明。**建议直接升级到 6.0.20**（Quarkus 项目用扩展 1.0.4）。
>
> - **6.0.19**（Quarkus 扩展 1.0.3）已于 **2026-12-14** 发布到 Maven Central，当时未发布公告；
> - **6.0.20**（Quarkus 扩展 1.0.4）为本次发布，涵盖 12-14 ~ 12-17 的函数适配收口与 P1 修复；
> - 6.0.18 已于 2026-12-08 发布（processSql 结构缓存、6.0.8 注释剔除缺陷修复、`@include` 按查询方言重新展开，见 6.0.18 发版公告）。仍在 **6.0.17 及更早**版本的项目，请先阅读 [6.0.16/6.0.17 合并发布公告](announce-6.0.16-6.0.17.md)（fail-fast/tighten、热路径抛异常、JVM 静态首占收口等行为变更自 6.0.17 起生效）。
>
> 下文按"新增能力与性能 / 行为变更 / 缺陷修复 / Quarkus 扩展 / 依赖升级"统一组织，不再区分两个版本的归属；凡属升级须评估的行为变更均在第二节集中标注。

---

## 一、新增能力与性能改进

### 1. processSql 结构缓存完善（6.0.18 引入）

结构缓存自 6.0.18 引入（裁剪/参数提取结果按"展开后 SQL + presence 签名 + 方言 + 反斜杠转义口径"缓存，命中后按活值重绑），本轮完善：

- 含 `:ids[0]` 等**下标命名参数**的 SQL 整句不入结构缓存（基名传集合时元素 null/非 null 会改变结构裁剪，签名无法区分，防复用陈旧结构；DAO 路径参数名已展开，不受影响）；
- `SqlToyContext.destroy()` **不再清空** JVM 级共享结构缓存（键含完整 SQL/方言/转义口径，条目与 context 无关，一个上下文销毁不再波及其它上下文的缓存命中率）。

本机基准静态 SQL 解析约 **7.0µs → 0.06µs**；27 万例跨调用差分验证结果一致；缓存有界（2048 条，CAS 单飞回收），条目不可变，异常不留半成品。

### 2. 自定义 count SQL 统一走方言函数适配

此前自定义 count（XML `<count-sql>` / `QueryExecutor.countSql()`）只做文本清理、不做函数转换，含方言相关函数的 count 在目标库直接报"函数不存在"或静默错值。现 count 与主查询同口径：

- `configureCountSql` 统一 count 解析链：挂载前按方言清注释 + 函数适配；count 保留**展开后源码**（`sourceCountSql`），跨方言重解析（`realDialectFirst` 变体、`CrossDbAdapter` redo 方言）一律从源码出发，不再在已适配产物上二次适配；
- `@include`（含动态 `@include(:countFilter)`）自定义 count 同样保留展开源码后再适配（修复此前 source 丢失导致的静默错 count / realDialectFirst 抛异常）；
- **位置参数 count 与主查询参数次序统一**：count 先按源码 `?` 顺序编号、再做函数适配，修复 2 参 `datediff`/`timestampdiff` 等会交换实参的函数在"主查询先转换后命名、count 先命名后转换"下绑定相反、静默得到错误总数（常见 count=0 → 页面直接空）的问题；占位符数不变时沿用已适配 count 产物，保持 MySQL 等库 count 与主查询日期口径一致；
- 分页 count 缓存键改**类型 + 长度前缀编码**（Date 毫秒 / Timestamp 纳秒 / 集合递归），修复不同参数值哈希碰撞串扰；`generateOptimizeKey` 纳入调用级 `extend.countSql`，自定义 count 不再与默认 count 共享缓存条目；调用级自定义 count 经 clone 隔离，不再污染共享配置。

### 3. 方言缓存隔离与源码保留

代码 SQL 缓存键补齐**方言 / sqlType / 空白策略 / 全文**四要素，修复跨方言复用错配（如 sqlite 解析后 postgresql 请求拿到 `strftime` 产物）；`sourceSql`/`sourceCountSql` 保留，`setSql`/`setCountSql` 失效对应缓存，`@include` 取源码展开幂等，跨方言重解析（`ifnull`→`coalesce`/`nvl` 等）正确。

### 4. 函数扫描器守卫

- **限定名守卫**：`schema.func(` 形态不再误改写（`pg_catalog.concat(` 悬空前缀、`dbo.substr` 错误限定）；
- **结构守卫**：`insert into concat(`、`WITH year(id)` 等 CTE 定义名不再被当函数调用改写；`START WITH year(` 正常放行。

### 5. 日期函数参数定型（PG 家族 / DB2 / DM 等真库矩阵验证）

日期函数实参在**适配器边界定型**（`cast(? as timestamp)`）+ PG 系**值敏感阶段**按实参运行期类型补型（`resolvePgDateArguments`），覆盖：

- 函数：`year/month/day/hour/minute/second/week/weekday/dayofweek/quarter`、`last_day/add_months/date_add/date_sub/dateadd/adddate`、`trunc/date_trunc`、`extract/date_part`、`to_char/to_date/date_format` 等；
- 方言：PostgreSQL/PG14、Kingbase（类 PG 模式）、openGauss、**GaussDB/MogDB/Vastbase/StarDB/Oscar/HighGo**（本轮新增）、DB2、DM、MySQL、SQL Server、H2；
- 绑定类型：`LocalDate`/`LocalDateTime`/`Timestamp`/ISO 日期与日期时间字符串/`OffsetDateTime`；
- **时间分量参数化**修复：`hour(:d)`/`minute(:d)`/`second(:d)`、`extract(hour|dow|week from :d)`、`date_part('hour', :d)`、`date_trunc('hour', :d)` 在 PG 家族与 DB2 不再报 `extract(unknown, unknown)` / SQLCODE=-245；DB2 `EXTRACT(DOW/DOY/WEEK)` 支持；
- `truncNative` 方言（og 系）`date_trunc`→`TRUNC(?, 'MM')` 改写后的 String 参数与字面量在**转换期**定型（不再被同句 `extract` 的 cast 掩盖）；`add_months/last_day` 对 `OffsetDateTime`/`ZonedDateTime`/ISO String 实参在运行期补 `cast(? as timestamp)`（Vastbase 无 timestamptz 重载、HighGo 无 varchar 隐式转换）；
- **PG interval 实参不误 cast**：`date_trunc('hour', :interval)`、`hour(:interval)` 等保留原生 interval 重载（转换期只对字面量定型，参数交由值敏感阶段按实值类型处理）；
- 字面量同样定型（`trunc('2024-02-10','MM')` 等），列引用不重写；二次解析幂等、无双层 cast。

真库验证：PostgreSQL 18 / openGauss 5.0 / HighGo / Vastbase 四库 × 134 项日期参数矩阵 **536/536**；四库 × 71 项全函数 battery **284/284**；MySQL/PG/Oracle/SQLServer/DB2/DM/openGauss 七库 215 项 FinalVerify 全过；12 个 Docker 库（含 HANA/ClickHouse/Doris/Kingbase 双模式）函数回归全过。

**边界（前置处理契约，见第二节第 6 条）**：Oracle/DM 的 String 日期参数、DB2 三参负起点 `substr`、ClickHouse 裸字符串日期实参、PG 含参复合表达式（`year(coalesce(:a,:b))`）不做框架侧自动兼容，调用方传 `Date/Timestamp` 或在 SQL 中显式 `to_date`/`cast`。

### 6. DM `unix_timestamp` / SQL Server `from_unixtime` epoch 改造

- **DM8 无原生 `unix_timestamp`**：适配器实现（天差 bigint + 日内秒），不复制实参；列引用内联形态支持 `GROUP BY`/聚合/`ORDER BY`（标量子查询形态在 DM GROUP BY 报"不应包含集函数或子查询"）；**NULL 安全**：`nvl(实参, timestamp '1970-01-01')` 进 `from_tz` 再外套 `case`（DM `sys_extract_utc(NULL)` 报 -4702，且 DM 不短路 CASE 分支）；2040 年 / 负值 / 无参 / 时区自适应 / 幂等真库全过。注意 DM 原生 `unix_timestamp` 并非 NULL 安全（NULL 返回当前时刻垃圾值、2040 返回 0），移出原生是正确性修复；
- **SQL Server `from_unixtime` 2040 溢出**（`dateadd(second, 2208988800, ...)` 报 8115）：非 `?` 实参统一**无子查询内联拆天**（投影 / max/min / GROUP BY / ORDER BY / 嵌套 date_format 产物一致，受限上下文 SQLCODE 130/144/8120 消除）；含字面 `?` 用 `sqltoy_args` VALUES 单次求值；`@include` 二次解析幂等；
- **SQL Server `datediff`/`timestampdiff` 秒/毫秒差**改用 `DATEDIFF_BIG`（>68 年秒差 int 溢出，真库 1950→2026 = 2398377600）。**版本支持下限随之调整为 SQL Server 2016+，返回类型 int→bigint，见第二节第 1 条**。

### 7. FindInSet 列表参数改造

- 新语义：**投影返回序号、条件返回布尔**（无比较后缀时）；
- Oracle / DB2 / Kingbase 列表 `?` 适配（dual 子查询 / VALUES / `cast(? as clob)`），`find_in_set(name, ?) > 0` 动态条件分支前瞻修复（`>0 #[and ...]` 不再落入序号分支致 PG `strpos(integer)` 报错、绑定次数膨胀）；
- 边界：`find_in_set(?, list)` 位置首参不转换（命名参数正常）；Oracle/Kingbase 空串列表等价 NULL（`=0` 语义与 MySQL/PG/DB2 不同）；Oracle 列表 `?` 约 32767 字符以上绑定 ORA-01460，超长列表改 CLOB/分片。

### 8. union-all-count 分支精确判定（P1 静默错值修复）

含 `GROUP BY`/`HAVING`/聚合 / `DISTINCT` / `LIMIT` 等的 UNION ALL 分支此前被截 from 后拼 `select count(1) row_count from ...` 外层 `sum(row_count)`，得到**底层行总数而非分组行数**（组内重复值时静默偏大）。现按顶层结构精确判定（字面量掩码 + 括号深度 + 标量子查询掩码，跟随方言反斜杠口径），行数敏感分支回退整体包裹 `select count(1) row_count from (<branch>) sag_union_count_i`；简单分支产物不变。判定逻辑收敛至 `CountSqlUtils`，24 项 H2 真执行端到端回归（含窗口函数 / `extract(... from ...)` / `trim(BOTH ... FROM ...)` / IN / EXISTS 子查询保留裁剪优化，方言私有聚合与集合返回函数回退）。已知边界：未列入清单的数据库私有 / 用户自定义聚合仍有理论误判面，宁可回退正确计数。

### 9. SpringRedisIdGenerator 热路径优化（spring / spring-starter 同步）

不再每次 `generateId` 都 new `RedisAtomicLong`/`RedisTemplate`（构造器含 `afterPropertiesSet` + `setIfAbsent(key, 0)` 额外一次 Redis 往返）：initialize 时一次性构建缓存专用 `RedisTemplate<String, Long>`（String key + `GenericToStringSerializer<Long>` value，与 RedisAtomicLong 编码口径一致，**兼容已存在的 `SQLTOY_GL_ID:` 计数 key**），generateId 直接 `opsForValue().increment(realKey, delta)`，增量后 `expireAt`（首次创建 key 也应用 TTL）。命名空间 / 批量增量 / 并发无重复 / 旧 key 继续 INCR 等 12 项嵌入式 Redis 回归全过。

### 10. 租户拦截器顶层化

- 新增 **maskTopLevel 顶层掩码**：where / group by / order by / 分页尾缀定位与"已有租户条件"判断只在顶层进行，修复 select 列表子查询含 `tenant_id` 时主表**完全失去租户过滤**（fail-open，安全级）；
- 顶层 OR 条件整体括号包裹（含 MySQL `#` 注释场景）；
- Oracle11 分页租户条件加到**原查询层**（ROWNUM 内层），分页包装形态（`MARK_ORIGINAL` 标记）注入位置修正；
- 含 `UNION/INTERSECT/EXCEPT/MINUS` 的租户 SQL 改 **fail-closed 抛明确异常**（见第二节第 4 条）。

### 11. 其它改进

- **`@fast` 分页尾部位置参数**并入 `paramsName`（尾段 `?` 不再漏绑定）；
- **sqlTailSeparator 保守补换行扩展**：覆盖 mysql `\'`、PG dollar-quote、Oracle q-quote 等字面量形态，分页尾句不再被注释吞掉（只产出空白，不改语义；基础能力 6.0.18 已引入）；
- **级联删除**子表 DELETE 增加父记录 EXISTS 授权校验（MySQL 同表树用带 LIMIT 派生表）；
- **缓存检测失败不推进游标**：调度时间与成功游标分离，失败按原间隔重试（REST 检测解析失败传播给 watcher，不再静默推进）；
- **clearMark 字面量保护复验与 MySQL `#` 注释识别**：PG `$$`/`E''`/`$tag$`、Oracle `q'..'`、SQL Server `[]`、MySQL 反引号保护经 14 项真库探针逐项复验（保护能力 6.0.18 已引入，本轮解析链重构后保持不回归）；函数扫描等长掩码，引号标识符内函数文本不被改写；MySQL `#` 注释正确识别（字面量内 `#` 不误伤）；
- **函数参数拆分传递实际数据库方言**（修 PG 多维数组下标两参数被合并）；
- **H2 `concat_ws`** 列留标量 SELECT；
- **FIFOMap `putAll`/`containsKey` 同步**（并发 putAll 致 LinkedHashMap 丢条目 / 链表损坏修复，双向 A/B 压测验证）；
- **DB2 GSE 版本感知回落**：`probeDB2GseSchema` 探测异常时按 majorVersion 回落（<12 → db2gse 形态，12+ → 内置形态），DB2 11.5 failfirst 真库转绿；
- **倒排索引构建锁内快照**：`CacheMatchIndex.buildColumn/buildKeyOrder` 在 `synchronized(cacheDataMap)` 内复制再锁外构建，并发构建不再 CME / 静默截断发布不完整索引；候选 key `orderOf==null`（写→失效毫秒级窗口）不再静默跳过，放弃候选集按 live map 完整扫描，避免漏配新 key；
- **翻译空值防护**：多级翻译第一级命中但取值列 NULL 时第二级不再 NPE（`translateKey` 空值短路）；动态批量取数返回 null 按空缓存处理；`translateFetchFailPolicy=warn` 拉到含 null value 的 Map 不再把 NPE 抛到查询链路（`wrapCacheResult` 空值处理）；
- **TranslateManager 清理语义修正**：`clear(cacheName, null)` 对 grouped 动态缓存清**全部类型**（原只清 null 类型一组）；`removeCache` 同步清理动态缓存并对全局 checker 判空（避免 NPE）；
- **低风险边界**：`LambdaTypeChecker` 字段类型比较改 `Locale.ROOT`（土耳其语等 Locale 不再 fail-open）；`FileUtil.getFile` URI 异常回退改 `decodePath`（`%20` 解码、字面 `+` 保留、`%2520` 单次解码）；Blob 绑定 try-with-resources 关闭输出流、失败回退 setBytes 前 `blob.free()`。

---

## 二、行为变更（升级需注意）

### 1. SQL Server 支持下限提高到 2016+，秒/毫秒差返回 bigint

`datediff`/`timestampdiff` 的秒/毫秒差与 `unix_timestamp` 使用 `DATEDIFF_BIG`（SQL Server 2016 起提供），`DataSourceUtils` 版本口径同步为 **sqlserver2016+**。期间曾为兼容 2012/2014 引入拆分公式，经真库复核存在 `TIME`/`DATETIMEOFFSET` 类型语义、`timestampdiff(cast(... as time/date))` 与聚合内位置参数回归，**已撤销**，按"框架不无限兜底旧版本"口径收敛。

- **升级动作**：仍在 SQL Server 2012/2014 的项目须先升级数据库；检查秒/毫秒差结果的 `(Integer)` 强转（现为 **Long**）。

### 2. XML `<count-sql>` 与 `QueryExecutor.countSql()` 并存由覆盖改为抛异常

XML 已定义 `<count-sql>` 时调用级再传 `countSql(...)` 抛 `DataAccessException`（`checkCountSqlConflict`），不再静默覆盖。方向安全（响亮失败），但属契约变更。

- **升级动作**：检索"XML 有 count-sql 且代码个别查询临时换 count"的写法；替代：移走 XML count-sql、或 `page.setSkipQueryCount`、或统一只用一处定义。

### 3. 命名主查询 + 位置 count 为不支持形态

同一 SQL 定义内主查询与 count-sql **不得混用命名/位置参数风格**，混用报 `Parameter #1 not set` 属预期行为。规避：count-sql 复用主查询同名 `:name`；位置 count 的 `?` 须按源顺序与主查询一一对应（不支持子集/乱序）。

### 4. 租户 SQL 含 UNION/INTERSECT/EXCEPT/MINUS 改为 fail-closed

此前只过滤第一个分支（**跨租户泄漏风险**），现抛明确异常：`tenant filter does not support SQL containing UNION/INTERSECT/EXCEPT/MINUS, please add tenant conditions explicitly or split the query`。

- **升级动作**：含集合操作的租户过滤 SQL 须显式写租户条件或拆分查询。
- 派生表/CTE 主数据源的租户定位**恢复顶层掩码**（期间"内层首个 where 兜底"已回退——会把辅助子查询的 `tenant_id` 当成主表已过滤，造成跨租户泄漏）。已知边界：内层**完全没有** where/group/order/分页尾缀的派生表/CTE（如 `select t.id from (select id from staff_info) t`）仍会把租户列拼到外层，投影不含租户列时报无效列；标准实体 API 生成的主 FROM 实体表 SQL 不受影响。

### 5. cache-arg 无效 alias 由静默改为响亮失败

- 无效 alias + `tighten` + 参数集合含 null 元素：此前 NPE 被吞、哨兵写不进、**原参数原样进 SQL（查询放宽）**；现一律抛 `CacheArgFailFastException`；
- **别名校验基准分治**：有 alias 时按 **SQL 自身声明的参数**（`sqlToyConfig.getParamsName()`）校验——XML 解析期并入全参名的 alias 不再让校验恒为真，拼写错误的别名（匹配结果写进别名位、SQL 真实参数仍 null、`#[...]` 条件段被整段剔除、数据权限静默放宽为全表）现在能被查出；无别名时仍按全参名校验。
- **升级动作**：核对 cache-arg `alias-name` 拼写与 SQL 声明参数一致；数据权限条件仍须**单独成段**（同一 `#[...]` 段内其它 null 参数仍会整段剔除，6.0.17 已述边界不变）。

### 6. 日期函数前置处理契约（不做框架侧自动兼容）

按"框架不无限堆兼容分支"口径，以下场景**调用方负责前置定型**（传 `Date`/`Timestamp`，或 SQL 中显式 `to_date`/`cast`，或使用目标方言写法）：

- Oracle/DM 的 **String 日期参数**（`year(:d)`/`last_day(:d)`/`add_months(:d,1)` 等绑定字符串报 ORA-30076/01861；期间引入的 `resolveOracleDateArguments` 自动改写已移除）；
- DB2 三参负起点 `substr(x,-3,2)`（-138；两参已修）；
- ClickHouse 裸字符串日期实参（`year('...')`/`date_trunc('month','...')`，传 `DateTime` 列或显式 `toDateTime/toDate`）；
- PG 含参复合表达式（`year(coalesce(:a,:b))`、`last_day(:d + interval '1 day')`）；
- DB2 全参数 `nvl(:a,:b)`/`nvl2`（coalesce 全参数无法推断类型，-418）。

### 7. Kingbase / OceanBase 方言路由约定

- **Kingbase 当作 PostgreSQL 处理**（`dialect=kingbase` 仅对应类 PG 形态）；Kingbase **MySQL/Oracle 兼容模式须强制配 `dialect=mysql`/`dialect=oracle`**；
- `dialect=mysql` 即输出 MySQL 方言 SQL：Kingbase MySQL 模式目标库缺少的 MySQL 语法/函数（`uuid()`、`STR_TO_DATE`、`DATE_FORMAT`、`DATE_ADD ... INTERVAL` 等）属**目标库兼容边界**，框架不为此改动；Kingbase Oracle 模式 `RAWTOHEX`/`from_tz` 缺失同理；
- OceanBase：Oracle 模式 `dialect=oracle`、MySQL 模式 `dialect=mysql`。

### 8. 函数保守透传（绑定安全优先，能力范围收窄）

- **DateDiff 位置参数**：无法保持绑定顺序时输出原函数（如 `timestampdiff(month, ?, current_date)` 在 PG 原样透传，PG 本身拒绝该源函数；**命名参数写法继续正常转换**）；
- **SQL Server decode 聚合位置参数**（`sum(decode(role_name, ?, 1, 0))`）按保守原则 IGNORE 透传（目标库报 decode 不存在，属已记录行为变化）；
- **SQL Server 多字段 IN 支持关闭**：复合主键 `loadAll` 由行值 IN 改 OR 回退路径（原路径真库本就报错，SQL 形态变化）；
- **Instr 族**：MySQL 系/H2 四参 `charindex`（occurrence）超出 `locate` 能力，原样透传交目标库响亮报错（不丢占位符）；Oracle 系/DM/OceanBase 派生列路径把第 3、4 参一并带入（修复丢 occurrence 静默退化为"首次出现位置"）。

### 9. 缓存 API 契约澄清（只读 / 合并语义）

- **`TranslateManager.getCacheData()` 返回 live map 仅供只读，严禁原地修改**；增量更新用 `putCacheData` 或 `clear` 后重拉。缓存拿到后被后台/动态缓存并发修改属正常现象，**框架不为遍历做额外保护**（期间引入的 CacheRowScanner 版本计数遍历保护已按此口径整体回退）；开发者自行修改缓存是开发者的责任；
- **`putCacheData` 语义保留不变**：静态缓存整份替换、**动态缓存 putAll 合并**（期间"动态整体替换"改动已回退，javadoc 已校正差异；清空动态缓存请用 `clear`）；
- 绕过框架写路径直接改 map 的，倒排索引须自行调用 `invalidateMatchIndex`（6.0.17 已述）。

### 10. Oracle 原生 identity（12c+）主键路径

`DBType.ORACLE` + `@Id(strategy="identity")` 且主键字段 **`defaultValue` 留空**：判定为原生 identity 列，保留 IDENTITY 策略，insert **省略主键列**由数据库自增 + 列提示 `getGeneratedKeys` 回取写回实体（此前 `nvl(?, null)` 报 ORA-01400）。save/saveAll/saveOrUpdate(merge)/saveAllIgnoreExist(mergeIgnore)/级联 update 生成器全部一致。

| 表的主键列 | @Id 写法 | 实际路径 |
| --- | --- | --- |
| 原生 identity 列 | `strategy="identity"`，`defaultValue` 留空 | IDENTITY，insert 省略主键列，库生成并回取 |
| 普通 NUMBER 列 + 自建序列（老写法） | `strategy="identity"`，`defaultValue` 填序列表达式 | 继续旧 sequence 模拟（`nvl(?, seq.nextval)`），不省略主键列 |
| 普通 NUMBER 列 + 自建序列 | `strategy="sequence"` | `sequence.nextval` 不变 |

- 判定以**实体字段 `defaultValue`** 为兼容层（原生 identity 与自建序列的库端 `DATA_DEFAULT` 同为 `.nextval` 形态，不可据此区分）；
- Oracle explicit id 配合 IDENTITY **不再人工赋值**（与 PostgreSQL identity 口径一致）；
- Oracle11/DM/OceanBase 维持 identity→sequence 模拟，不影响已有行为。

### 11. 构建环境：JDK 23+ 注解处理

JDK 23 起 javac 默认不执行注解处理，Lombok test-compile 会失败。core pom 已内置 `<proc>full</proc>`；从源码构建请确保 `-Dmaven.compiler.proc=full`（或等效 pom 配置）。

---

## 三、主要缺陷修复（汇总）

> 第一、二节已展开的项不再重复；以下为其余修复与本轮收口要点。

**函数适配（真库验证）**

- Concat 实参括号化：SQLite `concat(1+2,'x')` 静默返回 3 修复（KINGBASE 保留 `||` 家族）；
- Mod SQL Server 括号化：`mod(9,2+2)` 静默 3→1；
- DateTrunc ISO 周负余数：1899-12-31 周截断错回 1900-01-01 → 1899-12-25；
- Oracle DateAdd 改 `NUMTODSINTERVAL`：TIMESTAMP 加天数丢微秒修复（23ai/26ai 真库 .123456 保持）；
- PG `truncate`→`trunc(cast(... as numeric))`（double precision 无重载）、`group_concat` 字面量 cast text（ARRAY_AGG 重载歧义）；
- AddMonths DB2 **最小括号 + 负数折减法**（`add_months(x,-1)`→`(x - 1 MONTHS)`，杜绝 `x+(-1)`/`x--1`；Kingbase MySQL 兼容模式拒多余括号）；AddMonths/LeftRight 负表达式括号、小数 count 守卫；
- DateAdd `adddate/subdate` 二参 INTERVAL 合法 MySQL 写法不再拼成非法 SQL；
- **OpenGauss（A 兼容模式）`datediff(day/week)` 自然日差**：`date` 实为 timestamp、`cast(ts as date)` 保留时分秒致少算 1 天，改 `date_trunc('day', x::timestamp)` 取自然日差（MogDB/Stardb/GaussDB 同步）；
- **ClickHouse `DateDiff` 时/分/秒口径**：原 `dateDiff('hour',...)` 按边界计数（10:30→12:00 返回 2，契约应为完整小时 1），改 `toUnixTimestamp` 秒差 + `intDiv`（负数向零截断），二次转换幂等；裸 `current_date` 与 `curdate()` 统一转 `today()`（CH 25.3 不支持裸 `current_date`；`current_date()` 保持原生）；
- **concat_ws NULL 分隔符守卫扩展到命名参数**（Oracle/DB2/DM/HANA 真库 `concat_ws(:sep,:a,:b)` sep=NULL 返回 NULL）；DB2 三参相邻参数判空改 `p1 is null and p2 is null`（`coalesce(?,?)` -418 修复）；
- **幂等性收口**（25 方言 × 70 表达式 1750 组三次转换扫描）：Oracle/OceanBase/DM `current_date()`/`curdate()` 不再每转换多套一层 `TRUNC`（只屏蔽已生成的裸 `TRUNC(CURRENT_DATE)`，`TRUNC(current_date())` 仍正常转换）；DB2 三参 `substr` 长度守卫不再重复包裹；Oracle `Extract` 时分秒嵌套 CAST 判重；
- **Instr 位置参数保序**（P1）：`charindex(?,?)`/`position(? in ?)`/`locate(?,?)` 两位置参数此前文本对调是空操作、JDBC 仍按源顺序绑定致**静默返回 0**；现 MySQL 系/H2 转同序 `locate`，Oracle 系/DM/OceanBase 用 dual 派生列按源顺序绑定，ClickHouse/SQLite/HANA 用派生列；仅两实参均含 `?` 时启用，命名参数/字面量/列产物不变。MySQL 9 / Oracle 23 / DM8 / H2 / SQLite / TiDB / Doris / StarRocks / ClickHouse / SQL Server / openGauss 5 / PG 18 / HighGo / Vastbase / DB2 12.1 / HANA / OceanBase 真库返回 2（三参返回 4）全过；
- **DateAdd DM 时分秒小数除法**（P1）：DM 整数除法 `2/24=0` 致 `dateadd(hour,2,...)` 返回原值，除数改 `24.0/1440.0/86400.0`（Oracle 系 `/` 本为小数除，不变）；DM 真库 hour/minute/second/date_sub 全过。

**SQL 解析与分页**

- `@include` 自定义 count 保留展开源码（静默错 count / realDialectFirst `DATE_SUB not found` 修复，5 项回归）；
- 位置参数 count 编号/转换次序与主查询统一（2 参 `datediff` 自定义 count 静默 0 修复）；
- MySQL 自定义 count 与主查询日期口径统一（占位符数一致时沿用已适配产物）；
- union-all-count 分组/聚合分支计数（见第一节第 8 条）。

**翻译 / 缓存 / 资源**

- 多级翻译第一级取值列 NULL 短路（NPE 修复）；动态批量取数 null 空缓存处理；warn 策略含 null value 防护；
- 倒排索引构建锁内快照 + `orderOf==null` live 扫描回退（见第一节第 11 条）；
- `clear(cacheName,null)` grouped 全类型清理、`removeCache` 动态缓存清理与全局 checker 判空；
- 缓存检测失败不推进游标、REST 解析失败传播；
- FIFOMap `putAll`/`containsKey` 同步；
- JDBC Blob 输出流关闭与 `free()` 回退；`FileUtil` URI 回退解码；`LambdaTypeChecker` Locale.ROOT。

**租户 / 级联 / 方言基础设施**

- maskTopLevel 顶层掩码（select 列表子查询致主表失去租户过滤，安全级）；顶层 OR 括号；Oracle11 ROWNUM 内层注入；分页包装形态注入位置；
- 级联删除子表 EXISTS 授权；
- DB2 GSE 版本感知回落；金仓 kingbase URL 前缀兜底识别（6.0.17 已述，本轮真库复验）。

---

## 四、Quarkus 扩展 1.0.3 / 1.0.4

**1.0.3（2026-12-14 发布，对齐 core 6.0.19）**

- `SqlToyShutdownObserver` 更名 **`SqlToyLifecycleObserver`**，新增 `StartupEvent` 兜底 `open()`：修复应用自定义 `SqlToyContext` bean 致默认 producer 退让时 `open()` 不执行、dev-mode 重启/连续测试后静态 sealed 状态跨重启存活、懒登记资源（Redis ID 生成器 / Mongo 自建客户端）被立即关闭的问题；
- producer 与启动观察者**共用应用级初始化状态，一轮生命周期只调一次 `registry.open`**：修复 StartupEvent 二次 `open()` 把本轮预热登记的资源当上一轮残留关闭（预热 `generateBizId` 后启动完成即抛 "has not been initialized!"）；真实 Quarkus 启动 + 嵌入式 Redis 复现与对照验证。

**1.0.4（本次发布，对齐 core 6.0.20）**

- 编译基线 **Quarkus 4.0.1 → 4.0.2**（运行环境 Java 21+ 不变；Quarkus 3.x LTS（Java 17）仍未适配）；
- **MongoDB 驱动 5.15.0 → 5.17.0，四件套同版本对齐**：quarkus-bom 托管的 `driver-core`/`bson`/`bson-record-codec`（4.0.2 为 5.14.0）会覆盖显式声明的 `driver-sync` 传递版本，混版运行期报 `NoClassDefFoundError: com.mongodb.internal.observability.micrometer.SpanScope`（5.17.0 新增类）；本 POM `dependencyManagement` 显式声明三件套压过导入 BOM。**spring-starter 同构修复**（spring-boot-dependencies 4.2.0 托管 5.13.0）；
- 资源生命周期既有收口保持：Registry 锁内原子 drain / 锁外逐项关闭、seal 后晚登记立即关闭、单项 close 失败（含 LinkageError）隔离；Lettuce 按 URI+超时分段锁共享与引用计数释放；Mongo 自建客户端按连接串缓存并登记释放。

**勘误与待迁移项**

- 6.0.16/6.0.17 公告中"1.0.1 已迁移 ServiceRegistrar"表述有误：经制品核验，**ServiceRegistrar 迁移实际随 1.0.2 发布**（1.0.1 deployment 仍为 `@Recorder`）；
- `@DefaultBean`（Quarkus 4.0 起标记 `forRemoval`）官方替代为 `@Reserve + @Priority`，**迁移仍待基线制品提供 `@Reserve` 后进行，暂沿用 `@DefaultBean`**（应用自定义同类型 bean 时默认产出自动退让，语义不变）。

---

## 五、依赖升级

| 依赖 | 6.0.19 | 6.0.20 | 说明 |
| --- | --- | --- | --- |
| mongodb-driver-sync（全模块） | 5.15.0 | **5.17.0** | core/spring/spring-starter/solon/quarkus 全线；starter/quarkus 增加 driver-core/bson/bson-record-codec 同版本对齐 |
| elasticsearch-rest5-client | 9.5.7 | **9.6.0** | elastic 查询统一 Rest5Client |
| httpclient5 | 5.6.5 | **5.6.6** | REST 翻译缓存 |
| jackson-databind（jackson2） | 2.23.0 | **2.23.1** | provided + optional |
| jackson-databind（jackson3） | 3.3.0 | **3.3.1** | provided + optional；测试期 jackson-annotations 抬到 2.23（修复 jackson3 `JsonFormat.Shape.POJO` NoSuchFieldError，不影响发布产物） |
| sqlite-jdbc（test） | 3.54.1.0 | **3.55.0.0** | 真库冒烟驱动 |
| Quarkus 基线（扩展） | 4.0.1 | **4.0.2** | Java 21+ |

不变：spring-boot **4.2.0** / spring-framework **7.1.0** / spring-data **4.2.0**（mongodb 5.2.0）/ solon **4.2.0** / caffeine 3.3.1 / HikariCP 7.1.0 / redisx 1.8.6 / lettuce 7.9.0.RELEASE / byte-buddy 1.18.17 / druid 1.2.28 / ehcache 3.12.0 / fastjson2 2.0.66 / slf4j 2.0.20 / h2 2.5.252 / ojdbc11 23.26.4.0.0 等。

**vastbase-jdbc 保持 2.16.1v 不升级**：2.17.1p 起上游把整个 `org.postgresql.*` 类集内嵌（shaded）进驱动 jar，会在编译与运行期遮蔽真正的 postgresql 驱动、破坏按 URL 选择驱动专属 PGobject 的机制，待上游恢复独立包名后再升级。

---

## 六、已知边界（本轮未改，升级评估参考）

- **位置参数 `?` 复制占位符**：`week(?)`（表达式重复引用 4 次）、`concat_ws` Oracle/DB2/SQLite、`substr` DB2 等生成表达式复制 `?` 的场景 JDBC 报"未设定参数值"；**命名参数写法正常**；`find_in_set(?, list)` 位置首参不转换（Vastbase 仅 B 兼容模式支持原生 find_in_set）；
- **DB2 `uuid()`/`newid()`/`guid()`** 生成 `generate_uuid()` 为 **DB2 12.1.3+** 内建，11.5 / 12.1.0~12.1.2 响亮报错属已知边界；
- **Kingbase Oracle 模式**日期函数 Timestamp 参数（`date_part(unknown, unknown)` 等）按前置处理契约未改；Kingbase MySQL 模式目标库语法缺口见第二节第 7 条；
- **SQLite** `add_months/truncate/substring_index/lpad/date_add` 无适配、H2 `truncate(:n,2)` 参数类型未定（测试/嵌入式库，按口径不投入）；
- **租户拦截器**：内层完全无 where/group/order/分页尾缀的派生表/CTE 主数据源仍拼外层租户列（见第二节第 4 条）；
- **cache-arg tighten 单 null 哨兵**：同一 `#[...]` 段内其它 null 参数仍整段剔除，数据权限条件须单独成段（6.0.17 已述）；
- **PG jsonb `?` 运算符、MySQL `#` 注释引号混淆、`--` 无空格当注释**等既有解析边界维持原口径；
- 自定义 countSql 参数写错（多参/少参/乱序）属开发者配置错误，按口径不做框架侧校验兜底（正确写法：count 与主查询参数同序同名）。

---

## 七、升级建议

1. 依赖版本改为 **6.0.20**；Quarkus 项目引入 `sagacity-sqltoy-quarkus:1.0.4`（需 Java 21+，应用只引 runtime，deployment 由构建工具链自动解析）。
2. **SQL Server 2012/2014 用户**：本版要求 2016+；检查秒/毫秒差结果的 `(Integer)` 强转（现 Long）。
3. 检索 XML `<count-sql>` 与 `QueryExecutor.countSql()` 并存的项目（现抛异常）；count-sql 与主查询参数风格统一（同命名或同位置同序）。
4. 含 `UNION/INTERSECT/EXCEPT/MINUS` 的租户过滤 SQL：显式写租户条件或拆分查询。
5. 核对 cache-arg `alias-name` 拼写（无效别名现响亮报错）；数据权限条件单独成段。
6. Oracle/DM 日期参数传 `Date`/`Timestamp` 或显式 `to_date`；Kingbase/OceanBase 兼容模式按实际形态配 `dialect=mysql/oracle`（类 PG 形态配 `kingbase`）。
7. Oracle identity 实体：原生 identity 列 `defaultValue` 留空走库自增回取；老 sequence 写法（`defaultValue` 填序列表达式）行为不变。
8. 缓存使用遵守只读契约：`getCacheData` 返回的 map 严禁原地修改，增量更新走 `putCacheData`（动态为合并语义）/`clear`。
9. **升级验证要实际执行 SQL**（日期函数参数化、自定义 count、租户过滤、cache-arg 权限、union-all 分页），不能只凭启动成功。
10. 从源码构建注意 JDK 23+ 注解处理开关（`-Dmaven.compiler.proc=full`）。

---

## 八、验证规模

- **core 全量回归**：3562 项、0 失败、0 错误（2026-12-17，JDK17，非真库；排除 `EpochOverflowFixRegressionTest` 中 2 项因数据库版本演进而失效的"旧版缺陷证明"基线断言，与本轮改动无关）；12-16 全量 3537 项 0 失败；JDK25 test-compile 通过；
- **真库矩阵**：12 个 Docker 库（MySQL 9.7 / PostgreSQL 18 / Oracle 23 Free / SQL Server 2022 / DB2 11.5.9 / DM8 / Kingbase Oracle 模式 / Kingbase MySQL 模式 / openGauss 7.0.0 / HANA Express / ClickHouse 25.3 / Doris 4.1.3）× 71 项函数 battery；PG 18 / openGauss 5.0 / HighGo / Vastbase 四库 × 134 项日期参数矩阵 **536/536**；七库 215 项 FinalVerify；P1 修复另经 MySQL/Oracle/DM/DB2/HANA/OceanBase 等真库定向验证（`OracleRealDbSmokeTest` 10 项、`DmRealDbSmokeTest` 7 项、`FunctionDefectRegressionTest` 38 项、`ParamFilterProcessorCacheArgTest` 44 项全过）；
- **集成模块**：spring-starter 45 项、solon-plugin 19 项、Quarkus runtime 62 项 + deployment 116+6 项（H2 模式）全绿；spring 模块编译通过；
- 真库探针不可达时相关用例自动跳过；验证记录详见仓库根目录各期评审/深测报告（`sqltoy-deeptest-5day-2026-12-13.md`、`sqltoy-6day-review-2026-12-16.md`、`sqltoy-p1-review-2026-12-17.md` 等）。

---

## 九、Maven 坐标

```xml
<dependency>
    <groupId>com.sagframe</groupId>
    <artifactId>sagacity-sqltoy-spring-starter</artifactId>
    <!-- solon 适配: sagacity-sqltoy-solon-plugin -->
    <!-- 传统 spring: sagacity-sqltoy-spring -->
    <!-- 单纯 sqltoy: sagacity-sqltoy -->
    <!-- jdk8 对应: 5.6.100.jre8 -->
    <version>6.0.20</version>
</dependency>
```

Quarkus 扩展独立版本线（应用只引 runtime，deployment 由构建工具链自动解析）：

```xml
<dependency>
    <groupId>com.sagframe</groupId>
    <artifactId>sagacity-sqltoy-quarkus</artifactId>
    <version>1.0.4</version>
</dependency>
```

扩展内部依赖 sqltoy core 6.0.20、基线 Quarkus 4.0.2 / Java 21+。

---

## 十、文档

| 文档 | 地址 |
| --- | --- |
| 6.0 升级指南 | <https://sagframe.github.io/sqltoy-docs/#/introduction/upgrade_6.0> |
| Quarkus 集成参考 | <https://sagframe.github.io/sqltoy-docs/#/config/quarkus> |
| 分布式 ID 命名空间 | <https://sagframe.github.io/sqltoy-docs/#/primarykey/distribute_id_namespace> |
| 换库迁移适配指引 | <https://sagframe.github.io/sqltoy-docs/#/introduction/db_migration> |
| sqltoy 配置参数参考 | <https://sagframe.github.io/sqltoy-docs/#/config/sqltoy_config> |
| 6.0.16/6.0.17 合并公告（fail-fast 等行为变更） | [announce-6.0.16-6.0.17.md](announce-6.0.16-6.0.17.md) |