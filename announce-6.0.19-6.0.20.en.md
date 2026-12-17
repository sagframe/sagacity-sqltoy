# SqlToy 6.0.19 / 6.0.20 — Combined Release Notes

**Core framework 6.0.20 · Quarkus extension 1.0.4 (independent version line)**

> This note combines **6.0.19** and **6.0.20** into one upgrade guide. **Upgrade directly to 6.0.20** (Quarkus projects: extension 1.0.4).
>
> - **6.0.19** (Quarkus extension 1.0.3) was published to Maven Central on **2026-12-14** without a release note at the time;
> - **6.0.20** (Quarkus extension 1.0.4) is this release, covering the function-adaptation close-out and P1 fixes of 12-14 ~ 12-17;
> - 6.0.18 was published on 2026-12-08 (processSql structural cache, the 6.0.8 comment-stripping fix, `@include` re-expansion per query dialect — see the 6.0.18 release note). Projects still on **6.0.17 or earlier** should first read the [combined 6.0.16/6.0.17 announcement](announce-6.0.16-6.0.17.en.md) (fail-fast/tighten, hot-path exceptions, JVM static first-claim close-out take effect from 6.0.17).
>
> Sections are organized by "new capabilities & performance / behavior changes / bug fixes / Quarkus extension / dependency upgrades" rather than by version; everything that needs upgrade evaluation is concentrated in section 2.
>
> The [Chinese original](announce-6.0.19-6.0.20.md) carries the full item-by-item detail.

---

## 1. New capabilities & performance

### 1. processSql structural cache refinements (introduced in 6.0.18)

The structural cache shipped in 6.0.18 (pruning/parameter-extraction results cached per expanded SQL + presence signature + dialect + backslash convention, live values rebound on every hit). This round:

- SQL containing **indexed named parameters** such as `:ids[0]` is excluded from the structural cache entirely (passing a collection under the base name changes structural pruning depending on whether the element is null — the signature cannot distinguish that; the DAO path already expands parameter names and is unaffected);
- `SqlToyContext.destroy()` **no longer clears** the JVM-shared structural cache (keys carry the full SQL/dialect/escape convention and are context-independent, so destroying one context no longer hurts other contexts' hit rates).

Local benchmark: static SQL parsing ~**7.0µs → 0.06µs**; 270k cross-call differential cases agree; the cache is bounded (2048 entries, single-flight CAS eviction), entries are immutable, and failures never leave half-built entries.

### 2. Custom count SQL now goes through dialect function adaptation

Previously a custom count (XML `<count-sql>` / `QueryExecutor.countSql()`) only had its text cleaned — no function conversion — so counts containing dialect-specific functions either failed with "function not found" or silently returned wrong totals. Count now follows the same pipeline as the main query:

- `configureCountSql` unifies count parsing: dialect-aware comment stripping + function adaptation before mounting; the count keeps its **expanded source** (`sourceCountSql`), and cross-dialect re-parsing (`realDialectFirst` variants, `CrossDbAdapter` redo dialect) always starts from the source instead of re-adapting an already-adapted product;
- `@include` (including dynamic `@include(:countFilter)`) custom counts likewise keep the expanded source before adaptation (fixes silent wrong counts / realDialectFirst exceptions caused by losing the source);
- **Positional-parameter counts now share the main query's parameter order**: the count's `?` placeholders are numbered from the source first, then functions are adapted — fixing the reversed binding (silent wrong totals, commonly count=0 → empty page) with argument-swapping functions such as two-argument `datediff`/`timestampdiff`; when the placeholder count is unchanged the already-adapted count product is reused, keeping MySQL-style date semantics consistent between count and main query;
- The pagination count cache key now uses **type + length-prefix encoding** (Date millis / Timestamp nanos / recursive collections), fixing hash collisions across different parameter values; `generateOptimizeKey` includes the call-level `extend.countSql` so a custom count no longer shares cache entries with the default count; call-level custom counts are clone-isolated and no longer pollute shared configuration.

### 3. Dialect cache isolation and source retention

The code-SQL cache key now carries **dialect / sqlType / whitespace policy / full text**, fixing cross-dialect reuse mismatches (e.g. a postgresql request getting the `strftime` product parsed for sqlite); `sourceSql`/`sourceCountSql` are retained, `setSql`/`setCountSql` invalidate the corresponding caches, `@include` expansion from source is idempotent, and cross-dialect re-parsing (`ifnull`→`coalesce`/`nvl`, etc.) is correct.

### 4. Function scanner guards

- **Qualified-name guard**: `schema.func(` forms are no longer mis-rewritten (`pg_catalog.concat(` dangling prefix, `dbo.substr` wrong qualification);
- **Structural guard**: `insert into concat(` and CTE definition names such as `WITH year(id)` are no longer treated as function calls; `START WITH year(` still passes.

### 5. Date-function parameter typing (real-DB matrix across the PG family / DB2 / DM)

Date-function arguments are typed **at the adapter boundary** (`cast(? as timestamp)`) plus a PG-family **value-sensitive pass** that types by the runtime argument type (`resolvePgDateArguments`), covering:

- Functions: `year/month/day/hour/minute/second/week/weekday/dayofweek/quarter`, `last_day/add_months/date_add/date_sub/dateadd/adddate`, `trunc/date_trunc`, `extract/date_part`, `to_char/to_date/date_format`, etc.;
- Dialects: PostgreSQL/PG14, Kingbase (PG-like mode), openGauss, **GaussDB/MogDB/Vastbase/StarDB/Oscar/HighGo** (new this round), DB2, DM, MySQL, SQL Server, H2;
- Binding types: `LocalDate`/`LocalDateTime`/`Timestamp`/ISO date and date-time strings/`OffsetDateTime`;
- **Time-component parameterization** fixed: `hour(:d)`/`minute(:d)`/`second(:d)`, `extract(hour|dow|week from :d)`, `date_part('hour', :d)`, `date_trunc('hour', :d)` no longer fail with `extract(unknown, unknown)` / SQLCODE=-245 on the PG family and DB2; DB2 `EXTRACT(DOW/DOY/WEEK)` supported;
- `truncNative` dialects (the openGauss family): String parameters and literals of `date_trunc`→`TRUNC(?, 'MM')` are typed **at conversion time** (no longer masked by an `extract` cast in the same statement); `add_months/last_day` get a runtime `cast(? as timestamp)` for `OffsetDateTime`/`ZonedDateTime`/ISO String arguments (Vastbase has no timestamptz overload; HighGo has no implicit varchar conversion);
- **PG interval arguments are not mis-cast**: `date_trunc('hour', :interval)`, `hour(:interval)`, etc. keep the native interval overload (conversion time types literals only; parameters go through the value-sensitive pass);
- Literals are typed too (`trunc('2024-02-10','MM')`); column references are never rewritten; re-parsing is idempotent with no double casts.

Real-DB verification: PostgreSQL 18 / openGauss 5.0 / HighGo / Vastbase × 134 date-parameter cases **536/536**; the same four databases × 71-function battery **284/284**; a 215-check FinalVerify across MySQL/PG/Oracle/SQLServer/DB2/DM/openGauss; function regression across 12 Docker databases (incl. HANA/ClickHouse/Doris/Kingbase in both compatibility modes).

**Boundary (pre-processing contract, see section 2.6)**: Oracle/DM String date parameters, DB2 three-argument negative-start `substr`, ClickHouse bare-string date arguments, and PG compound expressions with parameters (`year(coalesce(:a,:b))`) are **not** auto-adapted by the framework — pass `Date/Timestamp` or use explicit `to_date`/`cast` in SQL.

### 6. DM `unix_timestamp` / SQL Server `from_unixtime` epoch rework

- **DM8 has no native `unix_timestamp`**: adapter implementation (bigint day difference + seconds-of-day) without duplicating arguments; the column-inline form supports `GROUP BY`/aggregates/`ORDER BY` (the scalar-subquery form fails DM GROUP BY with "aggregate or subquery not allowed"); **NULL-safe**: `nvl(arg, timestamp '1970-01-01')` inside `from_tz` wrapped in `case` (DM `sys_extract_utc(NULL)` raises -4702 and DM does not short-circuit CASE branches); year 2040 / negative values / no-arg / time-zone adaptation / idempotency all pass on the real database. Note DM's native `unix_timestamp` was not NULL-safe either (NULL returned a garbage "now" value, 2040 returned 0) — moving off native is a correctness fix;
- **SQL Server `from_unixtime` year-2040 overflow** (`dateadd(second, 2208988800, ...)` raises 8115): non-`?` arguments use **subquery-free inline day-splitting** (consistent products across projection / max/min / GROUP BY / ORDER BY / nested date_format; restricted-context SQLCODE 130/144/8120 eliminated); literal `?` uses `sqltoy_args` VALUES for single evaluation; `@include` re-parsing is idempotent;
- **SQL Server `datediff`/`timestampdiff` second/millisecond differences** now use `DATEDIFF_BIG` (int overflow beyond ~68 years; real DB 1950→2026 = 2398377600). **The supported SQL Server floor moves to 2016+ and the return type becomes bigint — see section 2.1**.

### 7. FindInSet list-parameter rework

- New semantics: **projection returns the position, condition returns a boolean** (when there is no comparison suffix);
- Oracle / DB2 / Kingbase list `?` adaptation (dual subquery / VALUES / `cast(? as clob)`); the `find_in_set(name, ?) > 0` dynamic-condition branch lookahead is fixed (`>0 #[and ...]` no longer falls into the position branch causing PG `strpos(integer)` errors and binding-count inflation);
- Boundaries: `find_in_set(?, list)` with a positional first argument is not converted (named parameters work); on Oracle/Kingbase an empty-string list is equivalent to NULL (`=0` semantics differ from MySQL/PG/DB2); Oracle list `?` binding beyond ~32767 characters raises ORA-01460 — use CLOB/chunking for very long lists.

### 8. union-all-count precise branch classification (P1 silent wrong totals)

UNION ALL branches containing `GROUP BY`/`HAVING`/aggregates/`DISTINCT`/`LIMIT` were previously truncated after `from` and wrapped as `select count(1) row_count from ...` with an outer `sum(row_count)` — yielding the **underlying row count instead of the grouped row count** (silently inflated with duplicate values inside groups). Classification is now precise at the top level (literal masking + parenthesis depth + scalar-subquery masking, following the dialect's backslash convention); row-count-sensitive branches fall back to wrapping the whole branch: `select count(1) row_count from (<branch>) sag_union_count_i`. Simple-branch products are unchanged. The logic lives in `CountSqlUtils`, with 24 H2 end-to-end regressions (window functions / `extract(... from ...)` / `trim(BOTH ... FROM ...)` / IN / EXISTS subqueries keep the truncation optimization; dialect-private aggregates and set-returning functions fall back). Known boundary: unlisted database-private / user-defined aggregates still have a theoretical misclassification surface — the fallback always prefers a correct count.

### 9. SpringRedisIdGenerator hot path (spring / spring-starter in sync)

No more `new RedisAtomicLong`/`RedisTemplate` per `generateId` (the constructor runs `afterPropertiesSet` + an extra `setIfAbsent(key, 0)` Redis round trip): a dedicated counter `RedisTemplate<String, Long>` is built once at initialize (String key + `GenericToStringSerializer<Long>` value — the same encoding as RedisAtomicLong, **compatible with existing `SQLTOY_GL_ID:` counter keys**); `generateId` calls `opsForValue().increment(realKey, delta)` directly, then `expireAt` (TTL applies even when the key is first created). 12 embedded-Redis regressions pass: namespaces, batch increments, concurrency without duplicates, continued INCR on legacy keys.

### 10. Tenant interceptor top-level awareness

- New **maskTopLevel** top-level mask: where / group by / order by / pagination-tail location and the "already has a tenant condition" check only consider the top level — fixing the main table **losing its tenant filter entirely** when a select-list subquery contains `tenant_id` (fail-open, security-grade);
- Top-level OR conditions are wrapped in parentheses as a whole (including the MySQL `#`-comment case);
- Oracle11 pagination adds the tenant condition to the **original query level** (inside ROWNUM); injection position fixed for the wrapped pagination form (`MARK_ORIGINAL`);
- Tenant SQL containing `UNION/INTERSECT/EXCEPT/MINUS` is now **fail-closed with an explicit exception** (see section 2.4).

### 11. Other improvements

- **`@fast` pagination-tail positional parameters** are merged into `paramsName` (tail `?` no longer unbound);
- **sqlTailSeparator conservative newline extension**: covers mysql `\'`, PG dollar-quote and Oracle q-quote literal forms so the pagination tail is no longer swallowed by a trailing comment (whitespace only, semantics unchanged; base capability shipped in 6.0.18);
- **Cascade delete**: child-table DELETE gains a parent-record EXISTS authorization check (MySQL same-table trees use a derived table with LIMIT);
- **Cache checker failures no longer advance the cursor**: schedule time and success cursor are separated, failures retry at the original interval (REST detection parse failures propagate to the watcher instead of silently advancing);
- **clearMark literal protection re-verified + MySQL `#` comment recognition**: PG `$$`/`E''`/`$tag$`, Oracle `q'..'`, SQL Server `[]` and MySQL backtick protection re-verified item by item with 14 real-DB probes (protection shipped in 6.0.18 and preserved through this round's parsing-chain rework); function scanning uses equal-length masks so function text inside quoted identifiers is not rewritten; MySQL `#` comments are recognized correctly (`#` inside literals is not treated as a comment);
- **Function argument splitting receives the actual database dialect** (fixes PG multi-dimensional array subscripts being merged into one argument);
- **H2 `concat_ws`** keeps a scalar SELECT for columns;
- **FIFOMap `putAll`/`containsKey` synchronization** (fixes concurrent putAll losing entries / corrupting the LinkedHashMap chain; verified with two-way A/B stress tests);
- **DB2 GSE version-aware fallback**: `probeDB2GseSchema` falls back by majorVersion when probing fails (<12 → db2gse form, 12+ → built-in form); DB2 11.5 fail-first turns green on the real database;
- **Inverted-index building under a lock-held snapshot**: `CacheMatchIndex.buildColumn/buildKeyOrder` copy inside `synchronized(cacheDataMap)` and build outside the lock — concurrent builds no longer CME / silently publish truncated indexes; a candidate key with `orderOf==null` (the millisecond window between a write and invalidation) is no longer silently skipped — the candidate set is abandoned for a full live-map scan so new keys are not missed;
- **Translate null guards**: multi-level translation no longer NPEs when the first level hits but its value column is NULL (`translateKey` null short-circuit); dynamic batch fetches returning null are treated as an empty cache; under `translateFetchFailPolicy=warn`, maps containing null values no longer throw NPE into the query chain (`wrapCacheResult` null handling);
- **TranslateManager cleanup semantics**: `clear(cacheName, null)` clears **all types** of a grouped dynamic cache (previously only the null-type group); `removeCache` also clears dynamic caches and null-checks the global checker (avoids NPE);
- **Low-risk boundaries**: `LambdaTypeChecker` field-type comparison uses `Locale.ROOT` (Turkish-like locales no longer fail open); `FileUtil.getFile`'s URI-exception fallback uses `decodePath` (`%20` decoded, literal `+` preserved, `%2520` decoded once); Blob binding closes the output stream via try-with-resources and calls `blob.free()` before falling back to setBytes.

---

## 2. Behavior changes (upgrade attention)

### 2.1 SQL Server floor raised to 2016+; second/millisecond differences return bigint

`datediff`/`timestampdiff` second/millisecond differences and `unix_timestamp` use `DATEDIFF_BIG` (available since SQL Server 2016); `DataSourceUtils` now documents **sqlserver2016+**. A split-formula variant for 2012/2014 compatibility was introduced mid-cycle and **reverted** after real-DB review found regressions with `TIME`/`DATETIMEOFFSET` semantics, `timestampdiff(cast(... as time/date))` and positional parameters inside aggregates — per the "no endless fallbacks for old versions" policy.

- **Upgrade action**: projects still on SQL Server 2012/2014 must upgrade the database first; check `(Integer)` casts on second/millisecond difference results (now **Long**).

### 2.2 XML `<count-sql>` + `QueryExecutor.countSql()` coexistence now throws

When XML already defines `<count-sql>`, passing a call-level `countSql(...)` throws `DataAccessException` (`checkCountSqlConflict`) instead of silently overriding. Fail-loud is the safe direction, but it is a contract change.

- **Upgrade action**: search for "XML count-sql plus an occasional call-level count override"; alternatives: remove the XML count-sql, use `page.setSkipQueryCount`, or keep a single definition.

### 2.3 Named main query + positional count is an unsupported form

Within one SQL definition the main query and count-sql **must not mix named and positional parameter styles**; mixing reports `Parameter #1 not set` by design. Workaround: the count-sql reuses the main query's `:name` parameters; a positional count's `?` must correspond one-to-one with the main query in source order (subsets/reordering are not supported).

### 2.4 Tenant SQL with UNION/INTERSECT/EXCEPT/MINUS is now fail-closed

Previously only the first branch was filtered (**cross-tenant leak risk**); now an explicit exception is thrown: `tenant filter does not support SQL containing UNION/INTERSECT/EXCEPT/MINUS, please add tenant conditions explicitly or split the query`.

- **Upgrade action**: write tenant conditions explicitly in set-operation SQL, or split the query.
- Derived-table/CTE main-source location **restored to the top-level mask** (the mid-cycle "first inner where" fallback was reverted — it could treat an auxiliary subquery's `tenant_id` as the main table being filtered, causing cross-tenant leaks). Known boundary: a derived table/CTE with **no** where/group/order/pagination tail inside (e.g. `select t.id from (select id from staff_info) t`) still appends the tenant column at the outer level — an invalid-column error when the projection lacks the tenant column; standard entity APIs generate main-FROM entity-table SQL and are unaffected.

### 2.5 Invalid cache-arg aliases now fail loudly

- Invalid alias + `tighten` + a parameter collection containing null: previously the NPE was swallowed, the sentinel was never written, and **the original parameter entered the SQL unchanged (widening the query)**; now a `CacheArgFailFastException` is always thrown;
- **Alias validation basis split**: with an alias, validation uses **the SQL's own declared parameters** (`sqlToyConfig.getParamsName()`) — aliases merged into the full parameter set at XML parse time no longer make the check trivially true, so misspelled aliases (match result written to the alias slot, the real SQL parameter left null, the `#[...]` condition segment dropped, data permissions silently widened to the whole table) are now caught; without an alias the full parameter set is still used.
- **Upgrade action**: verify cache-arg `alias-name` spelling against the SQL's declared parameters; data-permission conditions must still **live in their own `#[...]` segment** (other null parameters in the same segment still drop the whole segment — the 6.0.17 boundary is unchanged).

### 2.6 Date-function pre-processing contract (no framework-side auto-compat)

Per the "no endless compatibility branches" policy, the caller is responsible for pre-typing in these cases (pass `Date`/`Timestamp`, use explicit `to_date`/`cast` in SQL, or write the target dialect's form):

- Oracle/DM **String date parameters** (`year(:d)`/`last_day(:d)`/`add_months(:d,1)` with string binding raise ORA-30076/01861; the mid-cycle `resolveOracleDateArguments` auto-rewrite was removed);
- DB2 three-argument negative-start `substr(x,-3,2)` (-138; the two-argument form is fixed);
- ClickHouse bare-string date arguments (`year('...')`/`date_trunc('month','...')` — pass `DateTime` columns or explicit `toDateTime/toDate`);
- PG compound expressions with parameters (`year(coalesce(:a,:b))`, `last_day(:d + interval '1 day')`);
- DB2 all-parameter `nvl(:a,:b)`/`nvl2` (coalesce of all parameters cannot infer types, -418).

### 2.7 Kingbase / OceanBase dialect routing convention

- **Kingbase is treated as PostgreSQL** (`dialect=kingbase` corresponds to the PG-like form only); Kingbase in **MySQL/Oracle compatibility mode must configure `dialect=mysql`/`dialect=oracle`**;
- `dialect=mysql` means MySQL-dialect SQL output: MySQL syntax/functions missing from the Kingbase MySQL-mode target database (`uuid()`, `STR_TO_DATE`, `DATE_FORMAT`, `DATE_ADD ... INTERVAL`, etc.) are a **target-database compatibility boundary** — the framework does not change for them; likewise `RAWTOHEX`/`from_tz` gaps in Kingbase Oracle mode;
- OceanBase: Oracle mode `dialect=oracle`, MySQL mode `dialect=mysql`.

### 2.8 Conservative function pass-through (binding safety first, narrower capability)

- **DateDiff positional parameters**: when binding order cannot be preserved the original function is emitted (e.g. `timestampdiff(month, ?, current_date)` passes through on PG, which rejects that source function itself; **named-parameter forms keep converting normally**);
- **SQL Server decode with positional parameters inside aggregates** (`sum(decode(role_name, ?, 1, 0))`) passes through as IGNORE per the conservative policy (the target database reports decode missing — a documented behavior change);
- **SQL Server multi-field IN support disabled**: composite-primary-key `loadAll` switches from row-value IN to the OR fallback (the original path already failed on the real database; the SQL shape changes);
- **Instr family**: four-argument `charindex` (occurrence) exceeds MySQL-family/H2 `locate` capability and passes through for a loud target-database error (no placeholder loss); the Oracle-family/DM/OceanBase derived-column path carries the 3rd and 4th arguments (fixes occurrence loss silently degrading to "first occurrence").

### 2.9 Cache API contract clarified (read-only / merge semantics)

- **`TranslateManager.getCacheData()` returns a live map for reading only — in-place modification is strictly forbidden**; use `putCacheData` or `clear` + re-fetch for incremental updates. Concurrent modification by background/dynamic caches after you obtain the cache is normal; **the framework adds no extra traversal protection** (the mid-cycle CacheRowScanner version-counting traversal protection was reverted entirely under this policy); modifying the cache yourself is the developer's responsibility;
- **`putCacheData` semantics unchanged**: static caches replace wholesale, **dynamic caches merge via putAll** (the mid-cycle "dynamic wholesale replacement" change was reverted; javadoc corrected to state the difference; use `clear` to empty a dynamic cache);
- If you bypass the framework write paths and modify the map directly, invalidate the inverted index yourself via `invalidateMatchIndex` (as documented in 6.0.17).

### 2.10 Oracle native identity (12c+) primary-key path

`DBType.ORACLE` + `@Id(strategy="identity")` with the primary-key field's **`defaultValue` left empty**: recognized as a native identity column — the IDENTITY strategy is kept, the insert **omits the primary-key column**, the database generates it and the key is retrieved via column-hint `getGeneratedKeys` and written back to the entity (previously `nvl(?, null)` raised ORA-01400). Consistent across save/saveAll/saveOrUpdate(merge)/saveAllIgnoreExist(mergeIgnore)/cascade-update generators.

| Table PK column | @Id form | Actual path |
| --- | --- | --- |
| Native identity column | `strategy="identity"`, `defaultValue` empty | IDENTITY; insert omits the PK column; DB generates and returns it |
| Plain NUMBER column + own sequence (legacy) | `strategy="identity"`, `defaultValue` = sequence expression | Legacy sequence simulation (`nvl(?, seq.nextval)`); PK column not omitted |
| Plain NUMBER column + own sequence | `strategy="sequence"` | `sequence.nextval` unchanged |

- Detection uses the **entity field's `defaultValue`** as the compatibility layer (native identity and own-sequence columns both show `.nextval`-shaped `DATA_DEFAULT` in the database — that cannot distinguish them);
- Oracle explicit id with IDENTITY is **no longer assigned manually** (aligned with PostgreSQL identity semantics);
- Oracle11/DM/OceanBase keep the identity→sequence simulation; existing behavior unaffected.

### 2.11 Build environment: annotation processing on JDK 23+

Since JDK 23 javac no longer runs annotation processing by default, which breaks Lombok test-compilation. The core pom now sets `<proc>full</proc>`; when building from source ensure `-Dmaven.compiler.proc=full` (or the equivalent pom configuration).

---

## 3. Bug fixes (summary)

> Items already expanded in sections 1–2 are not repeated; the rest and this round's close-out points follow.

**Function adaptation (real-DB verified)**

- Concat argument parenthesization: SQLite `concat(1+2,'x')` silently returning 3 fixed (KINGBASE keeps the `||` family);
- Mod SQL Server parenthesization: `mod(9,2+2)` silent 3→1;
- DateTrunc ISO-week negative remainder: 1899-12-31 week truncation wrongly returning 1900-01-01 → 1899-12-25;
- Oracle DateAdd uses `NUMTODSINTERVAL`: fixes TIMESTAMP-plus-days losing fractional seconds (.123456 preserved on 23ai/26ai);
- PG `truncate`→`trunc(cast(... as numeric))` (no double-precision overload); `group_concat` literals cast to text (ARRAY_AGG overload ambiguity);
- AddMonths DB2 **minimal parentheses + negative-to-subtraction** (`add_months(x,-1)`→`(x - 1 MONTHS)`, eliminating `x+(-1)`/`x--1`; Kingbase MySQL-compat mode rejects redundant parentheses); AddMonths/LeftRight negative-expression parentheses and fractional-count guards;
- DateAdd `adddate/subdate` two-argument INTERVAL: legal MySQL forms no longer assembled into invalid SQL;
- **OpenGauss (A-compat mode) `datediff(day/week)` natural-day difference**: `date` is actually timestamp there and `cast(ts as date)` kept the time part, losing a day — now `date_trunc('day', x::timestamp)` (MogDB/Stardb/GaussDB in sync);
- **ClickHouse `DateDiff` hour/minute/second semantics**: `dateDiff('hour',...)` counted boundaries (10:30→12:00 returned 2; the contract is 1 full hour) — now `toUnixTimestamp` second difference + `intDiv` (truncation toward zero), idempotent on re-conversion; bare `current_date` and `curdate()` both convert to `today()` (CH 25.3 rejects bare `current_date`; `current_date()` stays native);
- **concat_ws NULL-separator guard extended to named parameters** (Oracle/DB2/DM/HANA real DB: `concat_ws(:sep,:a,:b)` with sep=NULL returns NULL); DB2 three-argument adjacent-parameter null check becomes `p1 is null and p2 is null` (fixes `coalesce(?,?)` -418);
- **Idempotency close-out** (25 dialects × 70 expressions, 1750 triple-conversion cases): Oracle/OceanBase/DM `current_date()`/`curdate()` no longer gain a `TRUNC` layer per conversion (only the generated bare `TRUNC(CURRENT_DATE)` is masked; `TRUNC(current_date())` still converts); DB2 three-argument `substr` length guard no longer re-wrapped; Oracle `Extract` time-component nested CAST deduplicated;
- **Instr positional-parameter order preservation** (P1): `charindex(?,?)`/`position(? in ?)`/`locate(?,?)` with two positional parameters previously swapped text as a no-op while JDBC still bound in source order — **silently returning 0**; now MySQL-family/H2 convert to same-order `locate`, Oracle-family/DM/OceanBase bind via dual derived columns in source order, ClickHouse/SQLite/HANA use derived columns; enabled only when both arguments contain `?` — named/literal/column products unchanged. Verified returning 2 (three-argument: 4) on MySQL 9 / Oracle 23 / DM8 / H2 / SQLite / TiDB / Doris / StarRocks / ClickHouse / SQL Server / openGauss 5 / PG 18 / HighGo / Vastbase / DB2 12.1 / HANA / OceanBase;
- **DateAdd DM time-unit decimal division** (P1): DM integer division `2/24=0` made `dateadd(hour,2,...)` return the original value; divisors become `24.0/1440.0/86400.0` (Oracle-family `/` is already decimal — unchanged); DM real-DB hour/minute/second/date_sub all pass.

**SQL parsing & pagination**

- `@include` custom counts keep the expanded source (silent wrong counts / realDialectFirst `DATE_SUB not found` fixed; 5 regressions);
- Positional count numbering/conversion order unified with the main query (two-argument `datediff` custom count silent 0 fixed);
- MySQL custom count date semantics unified with the main query (already-adapted product reused when placeholder counts match);
- union-all-count grouped/aggregated branch counting (see section 1.8).

**Translation / cache / resources**

- Multi-level translation first-level NULL short-circuit (NPE fix); dynamic batch fetch null → empty cache; warn-policy null-value guard;
- Inverted-index build snapshot + `orderOf==null` live-scan fallback (see section 1.11);
- `clear(cacheName,null)` grouped all-type cleanup; `removeCache` dynamic cleanup + global-checker null check;
- Cache checker failures no longer advance the cursor; REST parse failures propagate;
- FIFOMap `putAll`/`containsKey` synchronization;
- JDBC Blob output-stream close and `free()` fallback; `FileUtil` URI fallback decoding; `LambdaTypeChecker` Locale.ROOT.

**Tenant / cascade / dialect infrastructure**

- maskTopLevel top-level mask (select-list subqueries stripping the main table's tenant filter — security-grade); top-level OR parentheses; Oracle11 inner-ROWNUM injection; wrapped-pagination injection position;
- Cascade-delete child-table EXISTS authorization;
- DB2 GSE version-aware fallback; Kingbase URL-prefix dialect fallback (documented in 6.0.17, re-verified on the real database this round).

---

## 4. Quarkus extension 1.0.3 / 1.0.4

**1.0.3 (published 2026-12-14, aligned with core 6.0.19)**

- `SqlToyShutdownObserver` renamed to **`SqlToyLifecycleObserver`** with a `StartupEvent` fallback `open()`: fixes the case where an application-defined `SqlToyContext` bean makes the default producer yield so `open()` never ran — after dev-mode restarts / consecutive tests the static sealed state survived across restarts and lazily registered resources (Redis ID generator / self-managed Mongo client) were closed immediately;
- The producer and the startup observer **share application-level initialization state — `registry.open` runs once per lifecycle**: fixes the second StartupEvent `open()` treating this round's warm-up registrations as previous-round leftovers and closing them (warm-up `generateBizId` followed by "has not been initialized!" right after startup); reproduced and verified against a real Quarkus startup with embedded Redis.

**1.0.4 (this release, aligned with core 6.0.20)**

- Compile baseline **Quarkus 4.0.1 → 4.0.2** (runtime Java 21+ unchanged; Quarkus 3.x LTS (Java 17) still not adapted);
- **MongoDB driver 5.15.0 → 5.17.0 with the four artifacts version-aligned**: the quarkus-bom-managed `driver-core`/`bson`/`bson-record-codec` (5.14.0 in 4.0.2) override the transitive versions of the explicitly declared `driver-sync`; mixed versions fail at runtime with `NoClassDefFoundError: com.mongodb.internal.observability.micrometer.SpanScope` (a class new in 5.17.0). This POM's `dependencyManagement` declares the three artifacts explicitly, taking precedence over the imported BOM. **spring-starter carries the same fix** (spring-boot-dependencies 4.2.0 manages 5.13.0);
- Existing resource-lifecycle close-out retained: Registry atomic drain under lock / per-item close outside the lock, late registrations closed immediately after seal, single-item close failures (incl. LinkageError) isolated; Lettuce shared per URI+timeout with segmented locks and reference-counted release; self-managed Mongo clients cached per connection string and registered for release.

**Erratum & pending migration**

- The 6.0.16/6.0.17 announcement's claim that "1.0.1 migrated to ServiceRegistrar" was incorrect: artifact inspection shows **the ServiceRegistrar migration actually shipped in 1.0.2** (1.0.1 deployment still used `@Recorder`);
- `@DefaultBean` (marked `forRemoval` since Quarkus 4.0) is officially replaced by `@Reserve + @Priority`; **migration waits until the baseline artifacts provide `@Reserve`; `@DefaultBean` is kept for now** (default producers yield to application-defined beans of the same type — semantics unchanged).

---

## 5. Dependency upgrades

| Dependency | 6.0.19 | 6.0.20 | Notes |
| --- | --- | --- | --- |
| mongodb-driver-sync (all modules) | 5.15.0 | **5.17.0** | core/spring/spring-starter/solon/quarkus; starter/quarkus add driver-core/bson/bson-record-codec alignment |
| elasticsearch-rest5-client | 9.5.7 | **9.6.0** | elastic queries unified on Rest5Client |
| httpclient5 | 5.6.5 | **5.6.6** | REST translate cache |
| jackson-databind (jackson2) | 2.23.0 | **2.23.1** | provided + optional |
| jackson-databind (jackson3) | 3.3.0 | **3.3.1** | provided + optional; test-scope jackson-annotations raised to 2.23 (fixes jackson3 `JsonFormat.Shape.POJO` NoSuchFieldError; no effect on published artifacts) |
| sqlite-jdbc (test) | 3.54.1.0 | **3.55.0.0** | real-DB smoke driver |
| Quarkus baseline (extension) | 4.0.1 | **4.0.2** | Java 21+ |

Unchanged: spring-boot **4.2.0** / spring-framework **7.1.0** / spring-data **4.2.0** (mongodb 5.2.0) / solon **4.2.0** / caffeine 3.3.1 / HikariCP 7.1.0 / redisx 1.8.6 / lettuce 7.9.0.RELEASE / byte-buddy 1.18.17 / druid 1.2.28 / ehcache 3.12.0 / fastjson2 2.0.66 / slf4j 2.0.20 / h2 2.5.252 / ojdbc11 23.26.4.0.0, etc.

**vastbase-jdbc stays at 2.16.1v**: since 2.17.1p upstream shades the entire `org.postgresql.*` class set into the driver jar, which shadows the real postgresql driver at compile and runtime and breaks the URL-based driver-specific PGobject selection; upgrade waits until upstream restores independent package names.

---

## 6. Known boundaries (unchanged this round, for upgrade evaluation)

- **Positional `?` placeholder duplication**: `week(?)` (the expression references the argument 4 times), `concat_ws` on Oracle/DB2/SQLite, `substr` on DB2, etc. — JDBC reports "parameter value not set"; **named-parameter forms work**; `find_in_set(?, list)` positional first argument not converted (Vastbase supports native find_in_set only in B-compat mode);
- **DB2 `uuid()`/`newid()`/`guid()`** generate `generate_uuid()`, built in since **DB2 12.1.3+**; 11.5 / 12.1.0~12.1.2 fail loudly by design;
- **Kingbase Oracle mode** date-function Timestamp parameters (`date_part(unknown, unknown)`, etc.) unchanged per the pre-processing contract; Kingbase MySQL-mode target-database gaps see section 2.7;
- **SQLite** `add_months/truncate/substring_index/lpad/date_add` not adapted; H2 `truncate(:n,2)` parameter type undefined (test/embedded databases, out of scope by policy);
- **Tenant interceptor**: derived-table/CTE main sources with no inner where/group/order/pagination tail still append the tenant column outermost (see section 2.4);
- **cache-arg tighten single-null sentinel**: other null parameters in the same `#[...]` segment still drop the whole segment — data-permission conditions need their own segment (documented in 6.0.17);
- **PG jsonb `?` operator, MySQL `#`-comment quote confusion, `--` without a space treated as a comment** — existing parsing boundaries keep their semantics;
- Wrong custom-count parameters (extra/missing/reordered) are developer configuration errors; no framework-side validation fallback by policy (correct form: count parameters in the same order/names as the main query).

---

## 7. Upgrade checklist

1. Move dependencies to **6.0.20**; Quarkus projects use `sagacity-sqltoy-quarkus:1.0.4` (Java 21+; depend on the runtime artifact only — deployment resolves automatically).
2. **SQL Server 2012/2014 users**: this release requires 2016+; check `(Integer)` casts on second/millisecond differences (now Long).
3. Search for XML `<count-sql>` plus `QueryExecutor.countSql()` coexistence (now throws); keep count and main-query parameter styles consistent (both named, or both positional in the same order).
4. Tenant-filtered SQL with `UNION/INTERSECT/EXCEPT/MINUS`: add tenant conditions explicitly or split the query.
5. Verify cache-arg `alias-name` spelling (invalid aliases now fail loudly); keep data-permission conditions in their own segment.
6. Pass `Date`/`Timestamp` or explicit `to_date` for Oracle/DM date parameters; configure `dialect=mysql/oracle` for Kingbase/OceanBase compatibility modes (`kingbase` for the PG-like form).
7. Oracle identity entities: leave `defaultValue` empty for native identity columns (DB-generated key retrieval); the legacy sequence form (`defaultValue` = sequence expression) is unchanged.
8. Honor the read-only cache contract: never modify the map from `getCacheData` in place; incremental updates go through `putCacheData` (merge semantics for dynamic caches) / `clear`.
9. **Verify upgrades by actually executing SQL** (date-function parameters, custom counts, tenant filters, cache-arg permissions, union-all pagination) — a successful startup is not enough.
10. Building from source on JDK 23+: mind the annotation-processing switch (`-Dmaven.compiler.proc=full`).

---

## 8. Verification scale

- **Core full regression**: 3562 tests, 0 failures, 0 errors (2026-12-17, JDK17, non-real-DB; excluding 2 "prove-the-old-defect" baseline assertions in `EpochOverflowFixRegressionTest` invalidated by database version evolution — unrelated to this round's changes); 12-16 full run 3537 tests, 0 failures; JDK25 test-compile passes;
- **Real-DB matrix**: 12 Docker databases (MySQL 9.7 / PostgreSQL 18 / Oracle 23 Free / SQL Server 2022 / DB2 11.5.9 / DM8 / Kingbase Oracle mode / Kingbase MySQL mode / openGauss 7.0.0 / HANA Express / ClickHouse 25.3 / Doris 4.1.3) × 71-function battery; PG 18 / openGauss 5.0 / HighGo / Vastbase × 134 date-parameter cases **536/536**; 215-check FinalVerify across seven databases; P1 fixes additionally verified on MySQL/Oracle/DM/DB2/HANA/OceanBase (`OracleRealDbSmokeTest` 10, `DmRealDbSmokeTest` 7, `FunctionDefectRegressionTest` 38, `ParamFilterProcessorCacheArgTest` 44 — all pass);
- **Integration modules**: spring-starter 45, solon-plugin 19, Quarkus runtime 62 + deployment 116+6 (H2 mode) all green; spring module compiles;
- Real-DB cases auto-skip when probes are unreachable; verification records live in the review/deep-test reports at the repository root (`sqltoy-deeptest-5day-2026-12-13.md`, `sqltoy-6day-review-2026-12-16.md`, `sqltoy-p1-review-2026-12-17.md`, etc.).

---

## 9. Maven coordinates

```xml
<dependency>
    <groupId>com.sagframe</groupId>
    <artifactId>sagacity-sqltoy-spring-starter</artifactId>
    <!-- Solon: sagacity-sqltoy-solon-plugin -->
    <!-- traditional Spring: sagacity-sqltoy-spring -->
    <!-- plain sqltoy: sagacity-sqltoy -->
    <!-- JDK 8: 5.6.100.jre8 -->
    <version>6.0.20</version>
</dependency>
```

Quarkus extension on its own version line (apps depend on the runtime artifact only — deployment resolves automatically):

```xml
<dependency>
    <groupId>com.sagframe</groupId>
    <artifactId>sagacity-sqltoy-quarkus</artifactId>
    <version>1.0.4</version>
</dependency>
```

The extension depends on sqltoy core 6.0.20 internally; baseline Quarkus 4.0.2 / Java 21+.

---

## 10. Documentation

| Document | Link |
| --- | --- |
| 6.0 upgrade guide | <https://sagframe.github.io/sqltoy-docs/#/en/introduction/upgrade_6.0> |
| Quarkus integration reference | <https://sagframe.github.io/sqltoy-docs/#/en/config/quarkus> |
| Distributed-ID key namespace | <https://sagframe.github.io/sqltoy-docs/#/en/primarykey/distribute_id_namespace> |
| Database migration guide | <https://sagframe.github.io/sqltoy-docs/#/en/introduction/db_migration> |
| Configuration reference | <https://sagframe.github.io/sqltoy-docs/#/en/config/sqltoy_config> |
| 6.0.16/6.0.17 combined announcement (fail-fast etc.) | [announce-6.0.16-6.0.17.en.md](announce-6.0.16-6.0.17.en.md) |
| 6.0.18 release note | [announce-6.0.18.en.md](announce-6.0.18.en.md) |