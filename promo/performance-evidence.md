# Performance Evidence — runbook

A launch post that says "fast pagination" without a number gets dismissed on Hacker News and Reddit, and rightly so. This runbook defines the **four measurements worth publishing**, how to produce them honestly, and how to present them. It contains no invented numbers — fill the table after running the harness.

**Rule**: never publish a single run. Publish median of N iterations on named hardware, and say what was excluded.

---

## 1. What to measure

| # | Experiment | Question it answers | Why it matters to adopters |
| --- | --- | --- | --- |
| 1 | Count rewrite vs naive `count(1) from (join)` | Does pagination actually avoid the expensive count? | The first thing a DBA notices in a MyBatis/JPA codebase |
| 2 | Cached count path | What does a stable result set cost after the first page? | Explains the difference between "optimized" and "optimized every time" |
| 3 | `cache-arg` exact match vs `like` on a 10k-row dictionary | Does the inverted index really remove code→name JOINs? | Already has an internal figure to verify: ~0.007–0.035 ms/op single exact match, ~0.018–0.086 ms/op for three |
| 4 | Quarkus native vs JVM: startup time, RSS | Is native a real deployment win or a checkbox? | The strongest differentiator for cloud-native audiences |

Optional fifth: parallel query wall-clock on a sharded batch (only if you have a clean, reproducible setup).

---

## 2. How to run them

### Experiment 1–2: pagination

1. Build a wide table that makes the naive count expensive: 3–4 joined tables, ~5–10M rows in the fact table, indexed on the filters you actually paginate by.
2. Measure three paths against the same page request (`pageSize = 20`, page 3):
   - `count` disabled entirely (`@fast` / no total) — baseline for "what the page itself costs";
   - naive `select count(1) from (your sql)` — what most frameworks do;
   - SqlToy count rewrite;
   - SqlToy cached count, second and subsequent calls.
3. Record: wall-clock per call (median of ≥20 warm runs), and the generated count SQL (so a reader can see the rewrite, not just trust it).

### Experiment 3: cache translate

Reuse the numbers in the 6.0.17 release note as the reference implementation, but re-run on your hardware:

- 10k dictionary rows, `prior-match-equal="true"`;
- compare `like` matching against exact match on 1 and 3 parameters;
- report ms/op with the number of rounds, not a single pass.

### Experiment 4: native image

Build `sqltoy-quickstart` (or the showcase) as a Quarkus native executable and as a JVM jar, then measure:

- cold start to first successful query (not to "process started");
- steady RSS after 100 queries;
- image size / jar size.

State the toolchain: GraalVM version, Quarkus version, JDK, container limits.

---

## 3. Output template

Publish this table on the docs page **and** quote the first two rows in the launch post:

| Scenario | Setup | Median time | Compared with |
| --- | --- | --- | --- |
| Page query, no count | 10M rows, 4-table join, page 3 | _fill_ | — |
| Naive count | same query | _fill_ | baseline |
| SqlToy count rewrite | same query | _fill_ | % of naive |
| Cached count, 2nd call | same query | _fill_ | % of naive |
| cache-arg exact, 1 param | 10k rows | _fill_ ms/op | like baseline |
| Quarkus native cold start | 1 CPU / 512MB | _fill_ ms | JVM _fill_ ms |

Footnote every row with: hardware (CPU model, RAM), JDK/GraalVM version, database + version, dataset generation script, and the commit hash.

---

## 4. Where it goes

1. **Docs**: `query/performance.md` (zh) + `en/query/performance.md` (en), linked from the sidebar under "SQL 查询". Written only once the table is filled — an empty performance page is worse than none.
2. **README**: one line under Features: `Pagination: count rewriting — measured _X_ ms vs _Y_ ms on a 10M-row 4-table join (method)`.
3. **Launch post**: the first comment on HN (the author comment), not the main body — HN readers trust a number in a reply more than in a pitch.
4. **Objection table**: replace "it's measurable" with the actual figure.

---

## 5. Guardrails

- No "up to X times faster" without the exact scenario; that phrasing is the fastest way to lose a technical audience.
- No benchmark against a competitor you did not run yourself on the same hardware.
- If a measurement comes out flat (e.g., the count rewrite only helps on some query shapes), publish that too — a limitation stated up front buys more credibility than a perfect table.
- Keep the harness in a repo (`sqltoy-showcase` or a dedicated `sqltoy-benchmark`) so anyone can re-run it. A number nobody can reproduce is marketing.
