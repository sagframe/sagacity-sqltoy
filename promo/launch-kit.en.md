# SqlToy — Overseas Launch Kit

Copy-paste ready English copy for the channels that actually move Java developers abroad:
Hacker News, Reddit, dev.to/Medium, X, LinkedIn, Product Hunt — plus the repo-surface fixes that have to happen before any of it works.

**Ground rules for this kit**

- Never use "fastest", "most powerful", "cleverest", "replaces MyBatis". They cost you credibility with this audience.
- Every number below is from the project's own docs or release notes. Don't add new ones.
- Disclose that you are the author. Every channel rewards it; hiding it gets you banned.
- Answer technical objections with specifics, not adjectives.

---

## 0. Positioning — pick the variant that fits the channel

**One line (badges, Product Hunt, X bio)**
> An ORM that keeps your SQL as SQL.

**25 words (GitHub description, Reddit title)**
> SqlToy is a Java ORM with JPA-style CRUD and native dynamic SQL — one statement that runs unchanged in any database client and across 25 databases.

**100 words (article lede, HN first sentence)**
> Most Java ORMs make you choose: MyBatis hides SQL behind tags that only exist inside your app, JPA hides the round trips behind a session. SqlToy keeps the SQL as SQL — you write `#[]` condition fragments, run the same text in DataGrip, paste it back, and the null parameters trim themselves. On the object side it does elastic updates, one-round-trip `updateFetch`, cascades and hierarchy packaging. 25 dialects, function auto-replacement, GraalVM native, an official Quarkus extension, Apache-2.0.

---

## 1. Fix the storefront before you post

Posting traffic onto a weak landing page wastes the one shot each channel gives you.

| Surface | What to set |
| --- | --- |
| GitHub repo description | `Java ORM: JPA-style CRUD + native dynamic SQL. 25 dialects, GraalVM native, Quarkus extension. Apache-2.0.` |
| GitHub topics | `java`, `orm`, `sql`, `spring-boot`, `jpa`, `mybatis`, `quarkus`, `graalvm`, `database`, `dynamic-sql` |
| Social preview | `promo/social-card.jpg` (1280×640) — Settings → Social preview |
| Pinned item | The English release note `announce-6.0.16-6.0.17.en.md` |
| Discussions | Enable, with categories: `Q&A`, `Show your project`, `Ideas`, `Migration from MyBatis` |
| Issue templates | Already in place — keep `bug_report.yml` / `feature_request.yml` |
| Landing docs | `https://sagframe.github.io/sqltoy-docs/#/en/` — every outbound link should use the `/en/` path, never the root |

Two things still missing that you will be asked about in comments: a **performance page with reproducible numbers** and a **support policy** (which version line gets fixes). Neither needs to be perfect before launch; both should exist within the first month.

---

## 2. Show HN

Post Tuesday–Thursday, 08:00–10:00 US Eastern. Title under 80 characters, no emoji, no "revolutionary".

**Title**
> Show HN: SqlToy – a Java ORM that keeps your SQL runnable outside the app

**Body**

> I've been building SqlToy since 2008, mostly inside enterprise projects where the same query has to survive a schema change, a database swap and five years of requirement drift. The English docs are now complete, so I'd like outside eyes on the design.
>
> The idea is deliberately boring: keep SQL as SQL. Queries live in `*.sql.xml` and are addressed by `sqlId`, or get passed straight to the DAO. Conditions are `#[]` fragments, so a statement keeps its native shape:
>
> ```sql
> select * from SQLTOY_ORDER_INFO t
> where 1=1
> #[and t.status in (:status)]
> #[and t.create_time >= :beginTime]
> ```
>
> That text runs unchanged in any DB client. Paste it back and null parameters trim themselves out — no `<if>/<where>` tag soup, no SQL assembled from Java strings.
>
> On the object side it covers what I missed in MyBatis: elastic update (one round trip, null fields skipped), `updateFetch` / `updateSaveFetch` (lock → validate → modify → return in a single statement), cascades, and parent-child hierarchy packaging from one join.
>
> The two mechanics that mattered most in production: count rewriting for pagination (with an optional cached count and a `@fast` path), and cache translate — code→name JOINs replaced by a local dictionary lookup, including a FIFO variant for dictionaries too large to load.
>
> 25 dialects with function auto-replacement, verified by replaying the same SQL against real databases; compiles to a GraalVM native image; there's an official Quarkus extension on Quarkus 4.0.1 / Java 21.
>
> What's rough: the English docs are new, the community has been mostly Chinese-speaking, and 6.0.17 turns several silent fallbacks into exceptions — right for correctness, noisy for upgrades. Happy to answer anything, especially where this design breaks down for you.
>
> Apache-2.0: https://github.com/sagframe/sagacity-sqltoy · Docs: https://sagframe.github.io/sqltoy-docs/#/en/

**First comment (post it yourself, immediately)**

> Author here. A few details I left out of the post because they're boring but matter: the dynamic conditions are parsed once and rendered with named parameters, so `#[]` is not string concatenation; the count optimisation rewrites `select count(1) from (your sql)` into a count over the innermost table when the query shape allows it, and falls back to the original otherwise. The cross-database claim is tested by a replay harness that runs one SQL against several real databases rather than by a list of dialect classes. Ask me anything.

**Do not** ask friends to upvote. HN detects it and the account gets penalised.

---

## 3. Reddit — r/java (and optionally r/SpringBoot)

Check the subreddit's self-promotion rules first; r/java restricts drive-by promotion. If in doubt, post as a text discussion with the link in the body, not as a link post.

**Title**
> SqlToy: a Java ORM that keeps SQL as SQL (JPA-style CRUD + native dynamic SQL, 25 dialects, English docs just landed)

**Body**

> I maintain SqlToy, an Apache-2.0 Java ORM. The short version: it does JPA-style object CRUD, but queries stay native SQL instead of being generated from Java or wrapped in tags.
>
> The bit people either love or hate is the condition syntax:
>
> ```sql
> select * from SQLTOY_ORDER_INFO t
> where 1=1
> #[and t.status in (:status)]
> #[and t.create_time >= :beginTime]
> ```
>
> The whole statement runs as-is in a database client; null parameters make the fragment disappear at render time. The tradeoff is that this is a small custom syntax you have to learn, and it is not portable to other frameworks.
>
> Things it does that I got tired of doing by hand: count-query rewriting for pagination, code→name lookups without JOINs (cache translate), and a single round trip for "lock the row, check it, update it, return it" (`updateFetch`). Cross-database is handled by replacing functions per dialect and by a replay test harness, not by promising that everything works everywhere.
>
> Boundaries worth knowing before you try it: JDK 17+ (there's a JDK 8 line on `5.6.100.jre8`), Quarkus 4.0.1 / Java 21 for the extension, and 6.0.17 changed several silent fallbacks into exceptions, so upgrading needs actual SQL execution, not just a clean startup.
>
> English docs: https://sagframe.github.io/sqltoy-docs/#/en/ — repo: https://github.com/sagframe/sagacity-sqltoy
>
> I'd rather hear where this is the wrong tool than where it's the right one.

---

## 4. dev.to / Medium — the long-form piece that keeps earning traffic

This is the asset that shows up in search results months later. Publish on dev.to first (canonical URL), cross-post to Medium with `rel=canonical`.

**Ready-to-publish file**: `promo/devto-your-orm-shouldnt-hide-your-sql.md` (dev.to frontmatter included — set `published: true` and fill `canonical_url` after the first publish).

**Title**
> Your ORM shouldn't hide your SQL

**Subtitle**
> What changes when dynamic conditions are a fragment of the statement instead of a tag around it

**Draft**

> Every Java ORM I've used picks one of two ways to hide SQL.
>
> **Way one**: SQL lives in XML, chopped up by `<if>` and `<where>`. The statement in the file is not the statement sent to the database, so you can't run it in your client without mentally simulating the tags. Debugging becomes a translation exercise, twice per change — SQL → Java, then Java → SQL.
>
> **Way two**: SQL is generated from Java. Columns become methods, so a rename fails compilation. That feels safe until the query needs a window function, a `/*+ hint */`, or a three-table analytic join — then you're writing strings again, with the worst of both worlds.
>
> SqlToy takes a third route: keep the statement intact and let the *conditions* carry the metadata.
>
> ```sql
> select t.order_id, t.amount, t.status
> from SQLTOY_ORDER_INFO t
> where 1=1
> #[and t.status in (:status)]
> #[and t.create_time >= :beginTime]
> #[and t.customer_name like :customerName]
> ```
>
> `#[]` means "keep this fragment only if its parameters are non-null". The text above is valid SQL everywhere: paste it into DataGrip, replace the named parameters, run it. Nothing is rewritten, nothing is assembled at runtime beyond parameter binding.
>
> The immediate consequence is that the debug loop collapses. You optimize the plan in the client, paste the statement back, and the application executes exactly what you tuned. No second representation to keep in sync.
>
> **Where the object model still earns its place**
>
> Keeping SQL native doesn't mean hand-writing every CRUD. The object side has the things JPA does well, minus the session surprises: a single-statement elastic update that skips null fields, cascades, and `updateFetch` / `updateSaveFetch`, which do lock → validate → modify → return in one round trip. That last one is the difference between a ledger that reconciles under load and one that doesn't.
>
> **The unglamorous part: counting**
>
> Pagination is where ORMs quietly cost you money. `select count(1) from (your_ten_table_join)` runs the whole join to produce a number. SqlToy rewrites the count to the innermost table when the query shape permits it, caches the count for stable result sets, and offers an explicit fast path when you know the total isn't needed precisely. It is not magic — but it is measurable, which is more than most ORMs offer.
>
> **Cross-database is a verification problem**
>
> "Supports 25 databases" is a marketing sentence until something proves it. The useful shape is: function replacement per dialect (`nvl`, `instr`, date arithmetic), dialect-specific `sqlId` when behaviour genuinely differs, and a harness that replays the same statement against several real databases. That's the difference between a dialect list and a tested claim.
>
> **When not to use SqlToy**
>
> If your queries are all single-table CRUD, Spring Data JPA is less to learn. If you want compile-time-checked SQL with a fluent API and no custom syntax, jOOQ is more rigorous. If your team has no appetite for another DSL, adding one is a real cost — measure it before adopting.
>
> **Try it in two minutes**
>
> The quickstart uses in-memory H2 and embedded Redis, so there is nothing to install:
>
> ```bash
> git clone https://github.com/sagframe/sqltoy-quickstart
> cd sqltoy-quickstart && mvn test
> ```
>
> Lesson 9 ships a `docker-compose` that runs the same SQL against PostgreSQL, SQL Server, Oracle and MySQL — that's the cross-database claim, executable.
>
> Repo: https://github.com/sagframe/sagacity-sqltoy · Docs: https://sagframe.github.io/sqltoy-docs/#/en/

**Tags**: `java`, `orm`, `sql`, `springboot`, `database`

---

## 5. X / Twitter thread

Eight posts, one idea each. Attach the social card to post 1, and a screenshot of the SQL-in-client loop to post 3 if you have one.

1. SQL was never the problem. The layer we put on top of it was.
2. Two ways Java ORMs hide SQL: `<if>/<where>` tag soup that only exists inside your app, or SQL assembled from Java strings that breaks on the first window function.
3. SqlToy's third route: conditions as `#[]` fragments. The statement stays native — paste it into DataGrip, run it, paste it back. Null params trim themselves.
4. Debug loop, before: tune SQL in the client → translate to Java → change requirement → translate back. After: one artifact, executed as written.
5. Object side isn't neglected: one-round-trip `updateFetch` (lock → validate → modify → return), elastic update that skips nulls, cascades, hierarchy packaging.
6. Pagination: count rewriting + optional cached count + `@fast`. Cross-DB: function replacement per dialect + a replay harness against real databases, not a dialect list.
7. 25 dialects, GraalVM native, official Quarkus extension (Quarkus 4.0.1 / Java 21). Apache-2.0, no paid tier.
8. Docs (English, recently completed): https://sagframe.github.io/sqltoy-docs/#/en/ · Repo: https://github.com/sagframe/sagacity-sqltoy — tell me where this design breaks.

---

## 6. LinkedIn

> Java teams spend a surprising amount of effort keeping two representations of the same query in sync: the SQL they tune in a client, and the Java/XML they actually ship.
>
> SqlToy removes the second representation. Conditions are `#[]` fragments inside the statement, so the SQL you debug is the SQL that runs. Around that: single-statement elastic updates, one-round-trip `updateFetch` for ledger-style workflows, count rewriting for pagination, and per-dialect function replacement verified by replaying the same statement against real databases.
>
> It is Apache-2.0, JDK 17+, compiles to a GraalVM native image, and has an official Quarkus extension.
>
> English documentation was completed this quarter: https://sagframe.github.io/sqltoy-docs/#/en/
>
> I'm the maintainer. If you've migrated between ORMs, I'd like to hear what made it expensive — that's the part no feature table captures.

---

## 7. Product Hunt

**Tagline (60 char max)**
> An ORM that keeps your SQL as SQL

**Description (260 char)**
> SqlToy gives Java developers JPA-style object CRUD without giving up native SQL. Conditions live inside the statement, so the SQL you debug in a client is the SQL that runs — across 25 databases, with GraalVM native and an official Quarkus extension.

**First comment**
> Maker here. SqlToy has been in production in enterprise Java projects since 2008; this launch is about the English docs and the Quarkus extension being ready. Two honest caveats: the community has been mostly Chinese-speaking until now, and 6.0.17 made several silent failures throw, so upgrades need real SQL verification. Happy to answer anything about the design or the migration path from MyBatis.

**Gallery**: social card, one screenshot of the SQL-in-client debug loop, one of the Quarkus/native build output.

---

## 8. Objection handling (paste these into comments, don't dodge)

| Question | Answer |
| --- | --- |
| "Another ORM? Why?" | Because the two mainstream options both require a second representation of the query. This one doesn't. If your queries are simple CRUD, that's not a problem worth solving — use Spring Data JPA. |
| "Why not jOOQ?" | jOOQ is stronger at compile-time-checked SQL and has a much deeper API. SqlToy's bet is that most complex SQL is authored and tuned in a database client, and should stay in that shape. Different bets, different costs. |
| "Is this maintained? Bus factor?" | Primary maintainer since 2008; releases on the 6.0 line; Apache-2.0. Point them at the [Version & Support Policy](https://sagframe.github.io/sqltoy-docs/en/introduction/support_policy.html) — best-effort, no SLA, fixes land on the current 6.0.x patch. Be honest about the bus factor; pretending otherwise is worse. |
| "Is it safe against SQL injection?" | Conditions are parsed and rendered with named parameter binding; `#[]` is not string concatenation. There is also a configurable keyword/regex guard for hand-written SQL. |
| "Spring Boot 4? Java 25?" | Spring Boot 3.x/4.x on JDK 17+; the Quarkus extension is Quarkus 4.0.1 / Java 21. Don't claim support you haven't tested — say what's tested. |
| "Kotlin?" | No Kotlin-specific API or test matrix. The Java API is callable from Kotlin, but don't market it as supported until there's a sample and a test. |
| "25 databases — really?" | Link the dialect page and the replay harness. Let the tests answer, not the adjective. |

**Never say**: "fastest", "most powerful", "zero learning curve", "drop-in replacement for MyBatis", "works identically on every database".

---

## 9. Four-week cadence

| Week | Actions |
| --- | --- |
| 1 | Storefront fixes (description, topics, social preview, Discussions). Publish the English release note. Soft launch to your own network and to Chinese users who work with foreign teams. |
| 2 | dev.to article + X thread + LinkedIn. Answer every comment within 24h — this is where adoption actually happens. Submit a PR to `akullpp/awesome-java` with one line: `SqlToy – JPA-style CRUD and native dynamic SQL, 25 dialects, GraalVM native.` |
| 3 | Show HN (Tue–Thu morning US time). 48h later, Reddit r/java with the discussion angle (different text, same honesty). |
| 4 | Follow-up article: "Migrating one service from MyBatis to SqlToy" — concrete diff, real numbers, what broke. Pitch it to Java Weekly newsletters. Collect the first two or three external users and add them to `awesome.md`. |

**What not to do**: paid promotion, vote brigades, mass DMs, or launching on five channels the same day. Each channel needs a different post and a same-day reply window.

---

## 10. Facts sheet — cite only these

- License: Apache-2.0. No paid tier, no CLA for bug fixes.
- Core 6.0.17; Quarkus extension 1.0.1 on its own version line.
- JDK 17+ for the 6.0 line; JDK 8 stays on `5.6.100.jre8`; Quarkus extension needs Java 21 and Quarkus 4.0.1 (3.x LTS not adapted).
- 25 dialects, including SAP HANA, plus function auto-replacement and multi-database replay verification.
- Pagination: count rewriting, cached count, `@fast`, parallel pagination.
- Cache translate, including a FIFO dynamic cache for dictionaries too large to load.
- `updateFetch` / `updateSaveFetch`: lock → validate → modify → return in one round trip.
- GraalVM native image support; official Quarkus extension with build-time entity discovery.
- Quickstart runs on in-memory H2 with no install; Lesson 9 verifies the same SQL against PostgreSQL, SQL Server, Oracle and MySQL via docker-compose.
- Internal benchmark for the cache-arg inverted index (6.0.17): ~0.007–0.035 ms/op for a single exact match and ~0.018–0.086 ms/op for three, at 10k dictionary rows. Say "internal benchmark", not "industry benchmark".
- English docs: 67 pages, full parity with the Chinese set.

**Canonical links**
- Repo: https://github.com/sagframe/sagacity-sqltoy
- Docs (English): https://sagframe.github.io/sqltoy-docs/#/en/
- Quickstart: https://github.com/sagframe/sqltoy-quickstart
- Showcase: https://github.com/sagframe/sqltoy-showcase
- English release note: https://github.com/sagframe/sagacity-sqltoy/blob/6.0/announce-6.0.16-6.0.17.en.md
