# SqlToy 6.0.16 / 6.0.17 — Combined Release Notes

**Core framework 6.0.17 + Quarkus extension 1.0.1 (independent version line)**

> **Current release:** core **6.0.18** and Quarkus extension **1.0.2**. This note documents the 6.0.16 → 6.0.17 step only; for the latest coordinates see the [6.0.18 release note](announce-6.0.18.en.md).

## Note on the 6.0.16 artifact

An early draft of the 6.0.16 notes listed six behavior changes (JVM static first-claim hardening, `@if` evaluation throwing, `cache-arg` fail-fast, translate-cache fail-fast, hot-path throwing, swallowed-exception cleanup). **The 6.0.16 artifact actually published to Maven Central (built 2026-12-06 19:25) does not contain them** — they first shipped in **6.0.17**.

Therefore:

- Projects still on the published 6.0.16 are **not yet affected** by those changes; they take effect when you move to 6.0.17, so evaluate each item.
- What 6.0.16 *did* ship (first Quarkus extension, `ignore-entity-schema`, `distribute-id-key-namespace`, debug SQL highlighting, `awaitTerminationSeconds` default of 30s, `SQL_INJECTION_KEY_WORDS` field removal) is included below.
- Sections are organised as new capabilities / behavior changes / fixes without splitting by version; every behavior change is flagged.

## 1. New capabilities

### 1.1 Official Quarkus extension (runtime + deployment)

`sagacity-sqltoy-quarkus` plus `sagacity-sqltoy-quarkus-deployment` form a proper Quarkus extension (baseline **Quarkus 4.0.1 / Java 21+**; the extension runs on its own version line, decoupled from core 6.0.x):

- CDI wiring of `SqlToyContext` / `LightDao` / `SqlToyDao` / `SqlToyLazyDao` / `SqlToyCRUDService`, with automatic back-off when the application defines a bean of the same type; CRUD service write methods are `@Transactional` (same as the Spring edition — a mid-batch failure rolls the whole batch back), reads are SUPPORTS; within a Narayana transaction the same datasource reuses one connection;
- **Zero-config entity discovery**: `@Entity` / `@SqlToyEntity` classes are found at build time through Jandex indexing, walking the superclass chain for inherited fields, cascade types and id generators;
- Configuration prefix `quarkus.sqltoy.*`, semantically identical to `spring.sqltoy.*`; class-name extension points accept either a CDI bean name or a fully qualified class name;
- Built-in Lettuce distributed-ID generator, Caffeine translate-cache manager and MongoDB queries; Elasticsearch through `<eql>` + `lightDao.elastic()`;
- Native image support: reflection/resource registration and `updateSaveFetch` entity proxies are generated at build time.

**1.0.1 vs 1.0.0**: build-time info beans moved to the official `ServiceRegistrar` (removes deprecated `@Recorder` / `RuntimeValue` usage); the shared Redis client is locked per URI instead of one global lock; atomic drain of the resource registry and tidy shutdown lifecycle; cache-arg inverted index invalidated on dynamic write-back.

See [Quarkus integration reference](https://sagframe.github.io/sqltoy-docs/#/en/config/quarkus). Boundary: Quarkus 3.x LTS (Java 17) is not adapted.

### 1.2 `ignore-entity-schema` — ignore entity schema when switching databases

Solves the "table not found" failures caused by `@Entity(schema="xxx")` / `tableName="schema.table"` baking the source schema into every generated SQL statement when you switch databases (Oracle/MySQL → DM/Kingbase/HighGo) or switch schema per connection for multi-tenancy.

```yaml
spring:
   sqltoy:
      ignore-entity-schema: true   # Solon: solon.sqltoy.ignoreEntitySchema: true
```

The entity-annotation schema is stripped at parse time, so object CRUD, cascades, sharding, lambda joins, autoDDL existence checks and foreign-key ordering all use the bare table name (falling back to the connection's current schema) — no changes to business code or annotations. Off by default. Boundary: entity annotations only; `schema.table` inside hand-written SQL still needs adjusting.

### 1.3 `distribute-id-key-namespace` — namespace the distributed-ID counter keys

Solves interleaved/gapped serial numbers when several applications or databases share one Redis and same-named tables share a counter key.

```yaml
spring:
   sqltoy:
      distribute-id-key-namespace: db1   # final key: SQLTOY_GL_ID:db1:<tableName>[:<signature>]
```

The fixed framework label `SQLTOY_GL_ID:` is never replaced (`SCAN SQLTOY_GL_ID:*` auditing still works); an empty namespace stays compatible with existing keys; **all instances of the same logical database must use the same namespace**; the namespace goes into the Redis key only, not into the ID value (for cross-database global uniqueness, combine a business signature or use snowflake/UUID). Empty by default.

### 1.4 Debug SQL ANSI syntax highlighting (optional)

New `sqlHighlight` (Spring/Solon/Quarkus, off by default) colourises keywords, strings, numbers and comments by dialect family; it stacks with `sqlFormater`, and the `NO_COLOR` environment variable turns it off. Console display only — structured models such as `OverTimeSql` always keep the ANSI-free original.

### 1.5 `cache-arg` exact-match inverted index (performance, 6.0.17)

With `priorMatchEqual=true` the translate/dictionary cache is no longer scanned in full: a lazily built lower-cased inverted index per column resolves candidates by hash lookup (`CacheMatchIndex` / `CacheArgExactMatcher`); the like path is unchanged. Large-dictionary CPU cost drops by orders of magnitude (10k rows: ~0.007–0.035 ms/op for a single exact match, ~0.018–0.086 ms/op for three, across repeated runs). The index shares the cache's write lifecycle, live rows are re-verified before a hit to avoid stale false positives, and dense candidate sets or interrupted concurrent builds fall back to map-order scanning (same results). **Large-dictionary XML must set `prior-match-equal="true"` to use the hash path.** Semantics are byte-for-byte identical to the old full scan (duplicate parameters, case variants, key/name cross hits, `maxLimit` truncation) and are locked by a 150k-round randomised differential regression.

## 2. Behavior changes (read before upgrading)

> Apart from `awaitTerminationSeconds` and `SQL_INJECTION_KEY_WORDS` (both in 6.0.16), everything here takes effect from **6.0.17**.

### 2.1 `@if` evaluation failures now throw (no fallback switch)

An expression that mixes `&&`/`||`, does illegal date arithmetic, or passes a mismatched parameter type used to silently evaluate to `true`/`false`; it now throws `IllegalArgumentException`. The error surfaces at **SQL execution time** (expressions are not evaluated at startup), so **verification must actually execute the affected SQL** — a clean startup proves nothing. Empty arrays/collections still evaluate to false, but illegal mixed expressions can no longer slip through.

Also: code-like literals such as `HR-01` or `1-A` (digit-leading, quoted) are no longer mis-split as arithmetic and are compared as literals; compound arithmetic such as `(1+2)-3` still evaluates normally.

**Action**: search all `@if` / `@elseif` expressions for mixed `&&` and `||` and rewrite them (this is the only change with no switch and a guaranteed break).

### 2.2 `cache-arg` failures default to fail-fast

On a cache miss or match error, the old behavior swallowed the exception and kept the original parameter (potentially widening the query); the default is now `fail-policy=fail-fast`, throwing `IllegalArgumentException`. Optional `fail-policy="tighten"` sets the match result to a single null sentinel (`in` renders `in (null)`, i.e. always 0 rows) to tighten the condition.

- **Permission conditions need their own fragment**: if the same `#[...]` fragment also carries other null parameters, the whole fragment is still trimmed (known limitation) — always put data-permission cache-args in a dedicated `#[...]` fragment;
- `tighten` applies to cache-missing/empty, match errors and translate-cache fetch failures (closing the gap where the translate layer bypassed tighten);
- An unrecognised policy value falls back to fail-fast with a warning; a genuine "no key matched" still follows `unmatched-return-self` / `cache-not-matched-value`.

### 2.3 Translate-cache fetch failures default to fail-fast

`TranslateFactory.getCacheData` / `getServiceData` used to swallow exceptions and return empty; they now default to `translateFetchFailPolicy=fail-fast`, throwing with bean/method/cache and the full cause. Optional `warn` logs the stack trace and returns null. Translate caches load lazily, so **application startup is unaffected** — the risk is the first fetch at runtime. REST translate caches no longer treat 4xx/5xx (including empty bodies) as "success with no data". The background change-detection thread still swallows exceptions to stay alive, but now logs the full stack.

**Action**: make sure translate sql/service/rest are reachable; where availability matters more, set `warn` explicitly.

### 2.4 Hot-path calculation/column slicing now throws

Failures in `ExpressionUtil.calculate`, `CollectionUtil.hashList` / `sliceColumn` used to return the original expression / an empty map / null; they now throw `IllegalArgumentException` instead of silently mis-computing or dropping rows. `hashList` throws on a null key when `keyToStr=true` (previously it silently dropped rows), so existing tree/association data with null primary keys now fails loudly instead of being quietly incomplete.

### 2.5 JVM-level static first-claim hardening

Unset configuration items no longer claim first-claim ownership; when the owner is destroyed or fails to initialise, the claim is released and the JVM-level statics it wrote are restored to framework defaults. Only affects multi-context deployments in one JVM (test suites, parent/child containers, multi-tenancy); single-context applications see no change. Snowflake worker initialisation now throws and rolls back the constants plus clears the cached `idWorker` instead of half-initialising into duplicate IDs.

### 2.6 Parallel-query thread pool shutdown wait defaults to 30s (in 6.0.16)

`awaitTerminationSeconds` default changes from `-1` (no wait) to **30 seconds** across all three frameworks. After the timeout, Quarkus/Solon interrupt remaining tasks while Spring only warns. Adjust per deployment if your graceful-shutdown window is shorter; projects that set the value explicitly are unaffected.

### 2.7 Breaking API: `SqlUtil.SQL_INJECTION_KEY_WORDS` field removed (in 6.0.16)

The `public static Pattern[]` is now private with defensive-copy accessors (`getSqlInjectionKeyWords()` / `setSqlInjectionKeyWords()` / `restoreDefaultSqlInjectionKeyWords()`). Direct field access now fails to compile; customise injection checks through the `sqlInjectionRegexes` configuration (comma-containing regexes on Quarkus use the `[0]` index form) or `setSqlInjectionKeyWords`.

## 3. Main fixes

- **cache-arg tighten bypass gap**: exceptions thrown by the translate layer's fail-fast no longer bypass the outer `tighten`; detection no longer relies on message prefixes, so nested cache-args with the same prefix follow the outer policy;
- **cache-arg empty match widening the query (security-relevant)**: an empty match used to become an empty array (the whole `#[...]` fragment is trimmed, widening to the full table); it now becomes a single null sentinel (always 0 rows), tightening both plain `in` and single-condition `#[...]` fragments;
- **`clearSymMarkContent` single-pass equivalence**: fixes missed deletion when a new `#[` marker straddles a removed fragment; normal SQL keeps the single-pass optimisation;
- **Unified JDBC resource release** through `closeQuietly` / `rollbackQuietly`: connection close/rollback failures warn with stack traces, ResultSet/Statement close failures log at debug, empty `finally` catches are gone, and one failure no longer aborts the rest;
- **Parallel-query failures keep their cause**; `IdleConnectionMonitor` restores the interrupt flag; remaining empty catch blocks now log (`EnumMatcher`/mssql geometry decode return contracts unchanged, `FileUtil.getFile` falls back to path with a warning when the classpath URI fails);
- `SqlToyContext.getBean` logs the full cause (still returns null); a missing or wrongly typed `@bean` id generator now fails loudly at startup;
- DB2 GSE detection failure now falls back to the built-in form (it used to pick db2gse and fail with -408); Kingbase URLs are detected as a dialect by prefix fallback;
- Nine `Class.forName` sites now use TCCL-compatible loading (child class loaders / containers); AOT registration covers the superclass chain and cascade types; single-file translate config inside a jar is no longer lost under native;
- Without Druid, `sqlFormater` no longer throws `NoClassDefFoundError` and falls back to the original text; dangling `and/or` cleanup in dynamic SQL is consistent across JDKs;
- A series of Spring native startup/resource-registration fixes (resource name restoration, metacharacter escaping, build-time baked manifests — see the 6.0.16 notes).

## 4. Upgrade checklist

1. Set the dependency to **6.0.17**; Quarkus projects add `sagacity-sqltoy-quarkus:1.0.1` (Java 21+ required).
2. Search all `@if` / `@elseif` expressions for mixed `&&` and `||` and rewrite them (the only switchless, guaranteed break).
3. Check for direct use of the `SqlUtil.SQL_INJECTION_KEY_WORDS` field and move to configuration or the setter.
4. Choose policies by priority: availability first → `translateFetchFailPolicy=warn` + cache-arg `tighten`; correctness first (data permissions) → keep fail-fast and keep the translate data source highly available, with permission conditions in their own fragment.
5. For container deployments, confirm the shutdown window against `awaitTerminationSeconds`.
6. **Verify upgrades by actually executing SQL** (tree structures, translate columns, cache-arg permissions, `@if` with date arithmetic) — a clean startup is not enough.
7. For large-dictionary cache-arg gains, set `prior-match-equal="true"` in the XML.

## 5. Maven coordinates

```xml
<dependency>
    <groupId>com.sagframe</groupId>
    <artifactId>sagacity-sqltoy-spring-starter</artifactId>
    <!-- Solon: sagacity-sqltoy-solon-plugin -->
    <!-- traditional Spring: sagacity-sqltoy-spring -->
    <!-- plain sqltoy: sagacity-sqltoy -->
    <!-- JDK 8: 5.6.100.jre8 -->
    <version>6.0.17</version>
</dependency>
```

The Quarkus extension has its own version line (apps depend on the runtime artifact only; deployment is resolved by the Quarkus build toolchain):

```xml
<dependency>
    <groupId>com.sagframe</groupId>
    <artifactId>sagacity-sqltoy-quarkus</artifactId>
    <version>1.0.1</version>
</dependency>
```

The extension depends on sqltoy core 6.0.17 internally; baseline Quarkus 4.0.1 / Java 21+.

## 6. Documentation

| Document | Link |
| --- | --- |
| 6.0 upgrade guide | <https://sagframe.github.io/sqltoy-docs/#/en/introduction/upgrade_6.0> |
| Quarkus integration | <https://sagframe.github.io/sqltoy-docs/#/en/config/quarkus> |
| Distributed ID namespace | <https://sagframe.github.io/sqltoy-docs/#/en/primarykey/distribute_id_namespace> |
| Database migration | <https://sagframe.github.io/sqltoy-docs/#/en/introduction/db_migration> |
| Configuration reference | <https://sagframe.github.io/sqltoy-docs/#/en/config/sqltoy_config> |

For the item-by-item list see `trunk/sqltoy-orm-core/changelog.md`; per-version details live in `release-6.0.16.md` / `release-6.0.17.md` (Chinese).
