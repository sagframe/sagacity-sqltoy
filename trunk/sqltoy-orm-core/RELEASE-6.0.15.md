# sqltoy 6.0.15 发版公告

## 新配置:ignore-entity-schema(忽略实体 schema,切换数据库部署)

## 解决的问题

实体通过 `@Entity(schema = "xxx")` 或 `@Entity(tableName = "schema.table")` 配置的 schema 会被固化到框架生成的全部 CRUD SQL 与 DDL 存在性检查中。同一套代码从 A 库切到 B 库(尤其多套环境 schema 命名不一致、或按连接 `CURRENT_SCHEMA` 切换的多租户场景)时,SQL 会指向旧库的 schema,导致表不存在或操作到错误 schema。

## 用法

```yaml
spring:
   sqltoy:
      # 忽略实体上配置的schema,统一依赖连接默认schema(切库部署、多租户按连接切换schema)
      ignore-entity-schema: true
```

Solon 下为 `solon.sqltoy.ignoreEntitySchema: true`（solon 侧配置键为驼峰风格，与 spring 的中划线风格不同）。

## 行为说明

- **解析期生效**:开启后实体解析时不再记录注解 schema,并将 tableName 形如 `"schema.table"` 的前缀剥离(取最后一个 `.` 之后部分);所有 CRUD(insert/update/delete/load/级联/分表/lambda join 等)自动按裸表名生成,由连接默认 schema(current schema)决定实际位置
- **DDL 自动一致**:autoDDL 建表的存在性检查、外键排序键随实体 schema 置空自动回退连接当前 schema;CREATE TABLE 的 schema 前缀(DB2/Hana/SQLite 三个生成器)同样由注解 schema 回退为连接当前 schema,其余方言生成器本就不拼 schema、不变
- **外键注解同步剥离**:`@Foreign(table = "schema.table")` 同样剥前缀,建表外键与拓扑排序不再携带旧库 schema
- **同 JVM 多应用共存**:静态 SQL 缓存键已补 schema 维度,一个应用开启、另一个不开启互不串用
- 开关为启动期配置,运行期切换无效;不支持引号内含 `.` 的表名
- `DDLFactory.createSqlFile()` 独立生成脚本文件的场景不受影响(schema 本就是调用方显式参数)

## 升级

坐标不变,默认 `ignore-entity-schema: false`,零行为变化;仅切库部署需要时开启。

## 依赖例行升级

- `solon` 4.1.1 → 4.2.0(solon-plugin;redisx 1.8.6 不变)
- `clickhouse-jdbc` 0.11.2 → 0.11.3(test scope)
- `vastbase-jdbc` 保持 2.16.1v:2.17.1p 起上游把整个 `org.postgresql.*` 类集内嵌进驱动 jar,会遮蔽真正的 postgresql 驱动,待上游恢复独立包名后再升级
- 其余依赖经 Maven Central 核对均已是最新正式版
