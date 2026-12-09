# SqlToy 6.0.18 — Release Notes

**Core 6.0.18 · Quarkus extension 1.0.2 (independent version line, depends on core 6.0.18)**

> No public API change and no breaking behavior change. This release is one performance change on the SQL-processing path, plus two correctness fixes: comment stripping inside/after `#[...]` segments (a regression introduced in 6.0.8), and `@include` re-expansion under dialect variants.

## 1. A structural cache for `processSql` (performance, on by default)

After a statement is parsed once at startup, Sqltoy still runs `processSql` on **every** call: loop expansion, named-parameter extraction, `#[...]` null-condition pruning, `@blank(?)` replacement. Those results depend only on **whether a parameter is present** (null, empty array, empty collection vs non-empty) — not on its value — yet they were recomputed each time.

6.0.18 adds `ProcessSqlStructureCache` around that structural step:

- **Key**: the `@include`-expanded SQL text + a presence signature (lowercased parameter names with a missing/present bit) + dialect + the backslash-escape convention. The text and signature are separated by an invisible delimiter so no two statements can collide.
- **Value**: the trimmed SQL plus the parameter names that survived the pruning.
- **On hit**: live values are re-bound through `matchNamedParam` — same signature with different values never reuses stale arguments — and then the value-sensitive phases still run per request: `like`, `@value`, `@joinFields`, `@split`, `in`, null replacement, question-mark restoration. Inlined `@loop` values, `like` wildcards and `@value` are therefore never frozen by the cache.

**What is deliberately excluded**: `@if/@elseif/@else` (structure depends on the actual value), `@loop` (including `@secure-loop` / `@loop-full`; the same size with different elements would collide), and `#[… is :param]` / `is not :param` (its null-vs-empty semantics differs from a presence bit). Statements with neither `#[` nor `@blank(:name)` are not cached at all, so static SQL pays nothing.

**Bounds and lifecycle**: the cache is capped at 2,048 entries (bounded eviction, roughly a quarter reclaimed when full), cleared by `SqlToyContext.destroy()` (hot reload / multiple contexts do not keep stale keys), and preserves the `Object[0]` shape when every parameter was pruned, so interceptors that check `params.length` see the same thing as before. For equivalence testing or troubleshooting there is a JVM-level switch: `ProcessSqlStructureCache.setEnabled(false)` — an API only, there is no configuration property.

Because `@include` is expanded by `SqlScriptLoader` before `processSql`, the expanded fragment text is part of the key by construction.

**Tests**: `ProcessSqlCacheEquivalenceTest` (24 cases: on/off equivalence, different presence signatures never collide, value rebinding, dialect and backslash convention in the key, empty-array shape, static SQL not cached, `@if/@loop/is` excluded, input arguments not mutated, concurrent consistency, `clear()` invalidation) and `ProcessSqlStructureCacheIncludeTest` (13 cases: static and dynamic include, `count-sql`, `@fast(@include(...))`, bounded eviction, destroy cleanup, random corpus compared against cache-off, concurrent includes).

## 2. Comment-stripping fix (a 6.0.8 regression)

The char-by-char `clearMark` introduced in 6.0.8 ended a `#[...]` segment at the **first** `]`. With a loop index inside the segment, the segment closed early:

```sql
#[@if(size(:ids) > 0) and (@loop(:ids, " find_in_set(':ids[i]', port_id) ", " or "))] -- destination port
```

`[:ids[i]]` made the segment end at `[i]`; the closing quote of `':ids[i]'` was then read as the start of a string literal, and every `--` or `/* */` comment after that point survived. In a real reporting statement this left the comments after the segment and the trailing `ORDER BY` comments in the SQL sent to the database — and a trailing line comment also swallows the `limit`/`top`/end marker that pagination appends.

**Fix**:

1. `#[...]` segments now close by bracket pairing (`findPseudoSegmentEnd`, the same convention as `processNullConditions`); non-`#[` `[...]` keeps SQL Server bracket-identifier semantics (`]]` escape).
2. Comments inside the segment are stripped recursively (depth capped at 64; deeper nesting is left verbatim to avoid `StackOverflowError`), while `--`/block comments inside string literals of the segment stay literal and never consume the closing `]`.
3. Unclosed quotes, brackets or block comments are no longer preserved wholesale: they fall through as ordinary characters so later comments are still removed (invalid SQL is left for the database to reject).
4. Tail guards: `sqlTailSeparator` adds a newline when the last line contains `--` and the quote parity is ambiguous (dialect backslash escaping), and `markOriginalSql` adds one for a trailing line comment — so appended pagination clauses cannot be swallowed. This also protects the `new SqlToyConfig(id, rawSql)` path that bypasses `clearMark`.
5. A custom `count-sql` never goes through `parseSqlToyConfig`; it is now cleared once for the current dialect before it is attached, so comments cannot interfere with `#[]`, named parameters or placeholders.

Oracle hints (`/*+ */`), MySQL executable comments (`/*! */`), quoted literals, PostgreSQL `E''` / `$tag$` and Oracle `q'[...]'` are preserved exactly as before.

**Tests**: `SqlUtilClearMarkDeepTest` (32 cases: the real defect statement with zero residual comment text, old-vs-new differential where the old implementation reproduces the leftovers, minimal `[:ids[i]]` forms, line/block/hint/HTML comments, literal preservation, segment recursion and depth bound, unclosed degradation, idempotence and fuzzing) and `CustomCountSqlClearTest` (5 cases).

**What you may notice**: generated SQL text changes (comments that previously leaked are now gone). No API change. If your tests assert SQL strings, update the expectations — and prefer asserting on the fixed text, since that is what now reaches the database.

## 3. `@include` re-expands per query dialect

`@include(sqlId)` used to write its expansion back into the parent `sqlId` cache entry. The first query's dialect therefore froze the included fragment, and later queries in another dialect reused the wrong SQL — silently — whenever the included id had an `sqlId_dialect` / `dialect_sqlId` variant (think `nvl` vs `coalesce`, pagination or date syntax).

**Fix**: `Include` now tracks dialect sensitivity inside a thread-local that exists only for the loader's expansion window (direct macro use leaves no residue). Sensitivity is raised when the expansion hits a dialect variant **or** when any known variant exists for that id — the check walks all dialect names in `DataSourceUtils.DBNameTypeMap` (including aliases like `postgres`/`mssql`, and the `oracle11` / `postgresql14` / `mysql57` fallback chains). The loader writes the expansion back atomically under the actual hit key only when the include is not `@include(:param)` **and** not dialect-sensitive; otherwise it keeps the original configuration and re-expands lazily per query dialect, re-parsing the base SQL with the original dialect and converting `count-sql` lazily as well. `@include(:param)` is always expanded per call and never cached; code-defined SQL (`codeSqlCache`) also skips dialect-sensitive entries. `@fast(@include(...))` is covered.

**Tests**: `SqlScriptLoaderIncludeDialectIsolationTest` (18 cases: base-first then variant, variant-first then base, three dialects in rotation, prefix/suffix variant naming, oracle11 fallback, `@fast`, independent `count-sql`, code SQL, include inside `@if`, concurrent dialect queries that must not cross-talk) plus the include cases in `ProcessSqlStructureCacheIncludeTest`.

## 4. Quarkus extension 1.0.2

Released alongside core as an independent version line; depends on core 6.0.18, baseline Quarkus 4.0.1 / Java 21+. Quarkus 3.x LTS (Java 17) is **not** adapted.

## Compatibility and upgrade

- **Coordinates**: `com.sagframe:sagacity-sqltoy:6.0.18` (spring / spring-starter / solon-plugin share the core version). Quarkus: `com.sagframe:sagacity-sqltoy-quarkus:1.0.2`.
- **Breaking changes**: none. No configuration key was added or removed; the structural cache is internal and can be switched off through the API.
- **Worth verifying after upgrade** (these are the shapes the fixes target):
  1. a `#[...]` segment that contains `@loop(... ':ids[i]' ...)` and is followed by comments;
  2. a trailing `--` comment on the last line of a statement used with pagination;
  3. an `@include(sqlId)` whose target has a dialect variant, queried from at least two dialects;
  4. a custom `count-sql` containing comments.
- **Rollback** is safe: no schema change, no API change, cache state is in-memory only.

Version lines, what is promised and what is not: [Version & Support Policy](https://sagframe.github.io/sqltoy-docs/en/introduction/support_policy.html).
Item-by-item detail (Chinese): `trunk/sqltoy-orm-core/changelog.md` (v6.0.18).
