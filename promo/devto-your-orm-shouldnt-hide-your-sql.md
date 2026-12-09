---
title: "Your ORM shouldn't hide your SQL"
description: "Two ways Java ORMs hide SQL — tag soup, or generated strings — and a third: conditions as fragments of a statement you can run in any database client."
tags: java, orm, sql, springboot
cover_image: ""
# cover_image: paste the social card URL here (promo/social-card.jpg uploaded to the repo or a CDN)
# canonical_url: paste the dev.to URL here after the first publish, then reuse it when cross-posting to Medium
published: false
---

Every Java ORM I've used picks one of two ways to hide SQL, and both of them charge you rent.

**Way one.** SQL lives in XML, chopped up by `<if>` and `<where>`. The statement in the file is not the statement sent to the database, so you can't run it in your client without mentally simulating the tags. Debugging becomes a translation exercise, done twice per change — SQL to Java, then Java back to SQL.

**Way two.** SQL is generated from Java. Columns become methods, so a rename fails compilation. That feels safe until the query needs a window function, a `/*+ hint */`, or a three-table analytic join — then you're back to strings, with the worst of both worlds.

SqlToy takes a third route: keep the statement intact and let the *conditions* carry the metadata.

```sql
select t.order_id, t.amount, t.status
from SQLTOY_ORDER_INFO t
where 1=1
#[and t.status in (:status)]
#[and t.create_time >= :beginTime]
#[and t.customer_name like :customerName]
```

`#[]` means "keep this fragment only if its parameters are non-null". The text above is valid SQL everywhere: paste it into DataGrip, replace the named parameters, run it. Nothing gets rewritten, nothing gets assembled at runtime beyond parameter binding.

## What that changes in practice

The debug loop collapses. You optimise the plan in the client, paste the statement back, and the application executes exactly what you tuned. There is no second representation to keep in sync, which is the part I underestimated for years: the cost isn't writing SQL twice, it's *verifying* it twice, every time a requirement moves.

It also makes the SQL reviewable. A reviewer can read the statement as a statement, including the conditions that only apply sometimes, instead of reconstructing them from control flow.

## The object side still has to earn its place

Keeping SQL native doesn't mean hand-writing every CRUD. The object side does the things JPA does well, minus the session surprises:

```java
// elastic update: null fields are skipped, so you send only what changed
lightDao.update(staffInfo);

// lock -> validate -> modify -> return, in a single statement
lightDao.updateFetch(
        new QueryExecutor("sqltoy_stock_find")
                .names("productId").values("P0001")
                .lock(LockMode.UPGRADE),
        new UpdateRowHandler() {
            @Override
            public void updateRow(ResultSet rs, int index, BiConsumer<String, Object> setVal) throws Exception {
                double quantity = rs.getDouble("quantity");
                if (quantity < 1) throw new IllegalStateException("insufficient stock");
                setVal.accept("quantity", quantity - 1);
            }
        });
```

`updateFetch` / `updateSaveFetch` matter more than they look. In a ledger or inventory flow, the alternative is select-for-update, check in Java, update, return — four interactions and a window in which the row can change. One statement removes the window.

## Counting is where pagination quietly gets expensive

`select count(1) from (your_ten_table_join)` runs the whole join to produce a number nobody reads carefully. SqlToy rewrites the count to the innermost table when the query shape allows it, caches the count for stable result sets, and offers an explicit fast path when the total doesn't need to be exact.

It's not magic, and it doesn't apply to every query — but it's measurable, which is more than most ORMs offer. The honest framing is "we try to avoid the naive count, and we tell you when we can't".

## Cross-database is a verification problem, not a dialect list

"Supports N databases" is marketing until something proves it. The useful shape is three things together:

1. per-dialect function replacement for the usual offenders (`nvl`, `instr`, date arithmetic, string concatenation);
2. dialect-specific `sqlId` when behaviour genuinely differs, instead of pretending it doesn't;
3. a harness that replays the same statement against several real databases.

SqlToy ships the third one as a runnable demo: one SQL, four containers (PostgreSQL, SQL Server, Oracle, MySQL), same result. That's the claim I'd want to see from any framework making this promise.

## What it costs you

A custom condition syntax is a real cost: your team has to learn `#[]`, and it doesn't port to another framework. If your queries are almost all single-table CRUD, Spring Data JPA is less to learn and you should use it. If you want compile-time-checked SQL with a deep fluent API and no custom syntax, jOOQ is more rigorous — different bet, different cost.

SqlToy's bet is that complex SQL is authored and tuned in a database client, and should stay in that shape. If that's not how your team works, this isn't the tool.

## Try it in two minutes

The quickstart runs on in-memory H2 with embedded Redis, so there's nothing to install:

```bash
git clone https://github.com/sagframe/sqltoy-quickstart
cd sqltoy-quickstart && mvn test
```

Lesson 9 adds a `docker-compose` that verifies the same SQL against PostgreSQL, SQL Server, Oracle and MySQL. That's the cross-database claim, executable rather than asserted.

- Repo: https://github.com/sagframe/sagacity-sqltoy
- Docs (English): https://sagframe.github.io/sqltoy-docs/en/
- Apache-2.0, JDK 17+, GraalVM native, official Quarkus extension (Quarkus 4.0.1 / Java 21)

I'm the maintainer, and I'd rather hear where this design breaks for you than where it fits.
