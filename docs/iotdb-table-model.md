# Apache IoTDB 2.0 表模型支持

SqlToy 内置 **Apache IoTDB 2.0 表模型(table model)** 方言(`DBType.IOTDB`,方言名 `iotdb`)。

## 方言识别

使用表模型 JDBC URL,且必须携带 `sql_dialect=table`:

```text
jdbc:iotdb://127.0.0.1:6667/your_database?sql_dialect=table
```

方言由该 URL 参数自动识别。树模型与表模型共用 `jdbc:iotdb:` 协议和产品名,但 SQL 与建模语义不同,本方言**不自动识别树模型,也不支持树模型**。如果代理层隐藏了 JDBC URL,请显式指定方言(例如通过 `dialectMap` 或显式 dialect 配置)。

以 IoTDB 2.0.12 + `iotdb-jdbc` 2.0.12 验证。无 FROM 的 `SELECT`(`@virtualTable()` 依赖)需 IoTDB 2.0.11+。

## 支持范围

- `findBySql`、`findPageBySql`、`findTopBySql`、`getCountBySql` 及流式查询。表模型分页语法为 `OFFSET n LIMIT m`,SqlToy 对 `DBType.IOTDB` 按键序生成。
- 动态 SQL/XML,包括 `@virtualTable()` 生成的无 FROM 查询(IoTDB 2.0.11+)。
- 实体 `save`/`saveAll`,生成列清单 `INSERT`。目标表必须已存在(IoTDB 的 `INSERT` 不会自动建表);时间列需由业务显式赋值并使用 `assign` 主键策略。实体时间经 JDBC `setTimestamp` 绑定,iotdb-jdbc 2.0.12 取 `Timestamp.getTime()` 的毫秒值:已验证毫秒精度及同毫秒多设备读取;微秒、纳秒实例的写入时间精度和同一时间戳下多设备读取尚未验证,使用前需分别测试。
- 实体 `load`/`loadAll`:IoTDB 设备由全部 TAG 列组合唯一标识,实体 `@Id` 必须覆盖时间列和**全部 TAG 列**,否则同一时间戳可能读回其它设备的数据。
- 通过 `executeSql` 或 SQL XML 执行原始 DDL/DML(含 IoTDB 特有语法)。

## 不支持(会抛出明确异常)

- 实体 `update`/`updateAll`、`updateFetch`、`updateSaveFetch`、`saveOrUpdate*`、`saveAllIgnoreExist`、`isUnique`:IoTDB 只支持带 TAG/ATTRIBUTE 条件的 ATTRIBUTE 列 `UPDATE`,没有行级锁、没有 UPSERT;相同 TAG+时间戳重复 `INSERT` 即覆盖写。`saveOrUpdate*` 无论主键是否完整都拒绝,主键缺项时不会回退为 `save`;分库场景按实际目标分片的方言判断,不会因默认数据源不是 IoTDB 而绕过。
- 实体 `delete`/`deleteAll`:请用带明确 `WHERE` 的 `DELETE` SQL;通用主键删除若只含时间条件,可能跨设备误删。
- `getRandomResult`(无 `ORDER BY rand()`)、`executeStore`(无存储过程)、行级锁(读取时忽略)、自动 DDL 生成。
- 多语句事务:IoTDB 表模型不支持关系库式回滚。框架内置事务入口 `DBTransUtils.doTrans` 会在执行回调前识别 IoTDB 并拒绝;Spring 等外部事务管理器也无法让该库的多语句操作具备回滚语义(驱动 `commit`/`rollback` 为空实现),请勿依赖。需要一致性的写入请使用单条 SQL 或显式补偿/编排。

## 其他说明

- IoTDB 表模型 JDBC 驱动只实现了 `prepareStatement(String)`,SqlToy 对 IoTDB 查询统一使用该重载;同时不为 IoTDB 追加 SQL 签名注释(`/* id=... */`),因为驱动按首个关键字(`SELECT`/`WITH`)判断语句是否为查询。
- 驱动不回传可靠的影响行数(单条 `executeUpdate` 返回 0,`executeBatch` 返回状态码)。实体 `save`/`saveAll` 仍可正常工作且批量插入行数已做补偿,但不要把 IoTDB 上原始 `executeSql` 的返回值当作影响行数;同样出于首关键字判断,查询语句请以 `SELECT`/`WITH` 开头(避免前置注释)。
- 数据库时间自动填充对 IoTDB 使用 `now()`;IoTDB 2.0.12 不接受 `current_timestamp`、`current_date`、`current_time` 裸关键字。
- IoTDB 2.0.12 支持 `LIKE ... ESCAPE '\'`,SqlToy 的 LIKE 转义可正常使用。

## 示例

```java
// 数据源 URL:
// jdbc:iotdb://127.0.0.1:6667/sqltoy_iotdb?sql_dialect=table

List<DeviceMetricVO> rows = lightDao.find(
        "select time, device_id, temperature from device_metric order by time",
        new DeviceMetricVO(), DeviceMetricVO.class);
```

使用实体保存前需先建表:

```sql
CREATE TABLE device_metric (
  time TIMESTAMP TIME,
  device_id STRING TAG,
  model STRING ATTRIBUTE,
  temperature FLOAT FIELD
)
```

## 验证

`sqltoy-orm-core` 中的 `IoTDBRealDbSmokeTest` 覆盖 URL 识别、分页、读锁忽略、`save`/`saveAll`/`load`/`loadAll`(含 time+device_id 复合主键和同毫秒多设备)、事务入口与 `saveOrUpdate` 拒绝(含分库目标为 IoTDB)、原始 DDL/DML。测试从 `target/iotdb-probe.properties` 读取连接配置,文件不存在时整类跳过。
