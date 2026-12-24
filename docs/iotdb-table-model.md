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
- 实体 `save`/`saveAll`,生成列清单 `INSERT`。目标表必须已存在(IoTDB 的 `INSERT` 不会自动建表);主键使用 `assign` 策略;单条 `save` 时时间列为空会自动填充当前时间(按字段类型 `Date`/`Timestamp`/`LocalDateTime`),任一 TAG 主键列为空直接抛出异常(IoTDB 对缺 TAG 的 `INSERT` 不报错,会写出 TAG 为 null 的记录);批量 `saveAll` 不做此处理,时间和 TAG 均须由业务赋值。实体时间经 JDBC `setTimestamp` 绑定,iotdb-jdbc 2.0.12 取 `Timestamp.getTime()` 的毫秒值:已验证毫秒精度及同毫秒多设备读取;微秒、纳秒实例的写入时间精度和同一时间戳下多设备读取尚未验证,使用前需分别测试。
- 实体 `load`/`loadAll`:IoTDB 设备由全部 TAG 列组合唯一标识,实体 `@Id` 必须覆盖时间列和**全部 TAG 列**,否则同一时间戳可能读回其它设备的数据。
- 通过 `executeSql` 或 SQL XML 执行原始 DDL/DML(含 IoTDB 特有语法)。

## 能力边界

IoTDB 引擎本身的限制:

- 没有 UPSERT/MERGE 语义:相同 TAG+时间戳重复 `INSERT` 即覆盖写。主键完整的 `saveOrUpdate*` 一律拒绝;主键缺项的单条 `saveOrUpdate` 先按 `save` 的主键缺项规则处理(时间为空自动填充、TAG 为空拒绝)再回退为 `save`,`saveOrUpdateAll` 一律拒绝;分库场景按实际目标分片的方言判断,不会因默认数据源不是 IoTDB 而绕过。
- `UPDATE` 只支持按 TAG/ATTRIBUTE 条件更新 ATTRIBUTE 列,没有行级锁(读取时忽略 LockMode)、`ORDER BY rand()` 和存储过程。
- 自动 DDL:IoTDB 的 `INSERT` 不会建表,表须预先存在;SqlToy 也不会生成 DDL。
- 多语句事务:IoTDB 表模型不支持关系库式回滚。框架内置事务入口 `DBTransUtils.doTrans` 会在执行回调前识别 IoTDB 并拒绝;Spring 等外部事务管理器也无法让该库的多语句操作具备回滚语义(驱动 `commit`/`rollback` 为空实现),请勿依赖。需要一致性的写入请使用单条 SQL 或显式补偿/编排。

SqlToy 方言层未映射或主动禁用的实体方法(调用会抛出明确异常,可用 SQL 完成):

- 实体 `update`/`updateAll`、`updateFetch`、`updateSaveFetch`、`isUnique`:通用实体更新无法映射到仅限 ATTRIBUTE 列的 `UPDATE`。ATTRIBUTE 更新请用 `executeSql`/SQL XML 手写 `UPDATE`,或以相同 TAG+时间戳重新 `INSERT` 覆盖写;`isUnique` 请改用查询判断。
- 实体 `delete`/`deleteAll`:通用主键删除若只含时间条件,可能跨设备误删,因此禁用;请用带明确 `WHERE` 的 `DELETE` SQL。
- `saveAllIgnoreExist`(无 INSERT IGNORE/ON CONFLICT 语义)、`getRandomResult`、`executeStore`。

## 其他说明

- IoTDB 表模型 JDBC 驱动只实现了 `prepareStatement(String)`,SqlToy 对 IoTDB 查询统一使用该重载;同时不为 IoTDB 追加 SQL 签名注释(`/* id=... */`),因为驱动按首个关键字(`SELECT`/`WITH`)判断语句是否为查询。
- 驱动不回传可靠的影响行数(单条 `executeUpdate` 返回 0,`executeBatch` 返回状态码)。实体 `save`/`saveAll` 仍可正常工作且批量插入行数已做补偿,但不要把 IoTDB 上原始 `executeSql` 的返回值当作影响行数;同样出于首关键字判断,查询语句请以 `SELECT`/`WITH` 开头(避免前置注释)。
- 数据库时间自动填充对 IoTDB 使用 `now()`;IoTDB 2.0.12 不接受 `current_timestamp`、`current_date`、`current_time` 裸关键字。
- IoTDB 2.0.12 支持 `LIKE ... ESCAPE '\'`,SqlToy 的 LIKE 转义可正常使用。

## 函数自动适配

开启默认 `functionConverts` 时,IoTDB 2.0 表模型当前承诺以下函数转换(其余默认转换器暂未适配,请直接使用 IoTDB 原生函数):

- 字符串定位:`strpos` / `posstr` / `instr` / `locate` / `charindex` / `position` 的两参形式统一为 `strpos`;起始位、occurrence 等 3/4 参形式不转换。
- 截取:`substr` / `substring` / `mid` 转为 `substring`(非负起点,2/3 参);负起点保留原 SQL,不承诺 MySQL 末 n 位语义。
- 左/右取串:`left(s,n)` 转 `substring(s,1,n)`;`right(s,n)` 转 `substring(s,length(s)-n+1,n)`;`n<=0` 的字面量返回空串。
- 长度:`length` / `char_length` / `character_length` / `len` 统一为 `length`(字符语义);`lengthb` / `datalength` 的字节语义不映射为字符长度。
- 当前时间:`now()` / `sysdate` / `getdate()` / `current_timestamp` / `systimestamp` 统一为 `now()`(字面量精度实参被丢弃,占位符实参不转换);`current_date` / `curdate()` 用 `date_bin` 取本地零点并转 `DATE`。
- 空值:`nvl` / `ifnull` 转为 `coalesce`;`nvl2` 转为 `case when`;单参 `isnull` 转为判空 `case when`。
- 日期截断:`date_trunc(unit,ts)` 与 `trunc(ts,unit)` 支持年/季/月/周/日,分别转 `date_bin(1y/3mo/1mo/1week/1d, CAST(ts AS TIMESTAMP), 锚点)`;周以周一为锚点,其他单位以本地零点为锚点。
- 时间戳与格式化:`unix_timestamp(ts)` 转 `CAST(CAST(ts AS TIMESTAMP) AS INT64)/1000`(无参取 `now()`);单参 `from_unixtime(epoch)` / `to_timestamp(epoch)` 转毫秒 `TIMESTAMP`;`date_format` / 日期模型 `to_char` 按常用格式 token 转 `format(Java Formatter pattern, ts)`。
- 日期解析与差/加减:`to_date(单参 ISO 文本/列)` 转 `CAST(... AS TIMESTAMP)`;`datediff`/`timestampdiff` 两参日差与 `DAY/WEEK/HOUR/MINUTE/SECOND/MONTH/YEAR` 三参全部按统一契约转换(日/周先取会话本地日历日零点,再用 `ROUND` 消除夏令时 23/25 小时偏移;时/分/秒用 epoch,月/年用 `EXTRACT`);`date_add`/`date_sub`/`dateadd`/`adddate`/`subdate` 的固定时长单位(日/周/时/分/秒)转 epoch 毫秒加减;`last_day`/`eomonth` 按会话本地年月的月份天数/闰年规则构造月末,不依赖 `date_bin` 的月桶。
- 周内序号:`weekday` / `dayofweek` 由 `EXTRACT(DOW ...)` 换算;`week()` 的 MySQL mode=0 语义与 IoTDB 不等价,本轮不转换。
- 列表与拼接:`find_in_set` 用 `strpos`/`substring`/`length`/`replace` 改写并保留元素序号、NULL 与空列表语义;`concat_ws` 用 `||`/`CASE`/`COALESCE` 改写并跳过 NULL 参数(改写会重复引用实参,实参含位置占位符 `?` 时不转换)。
- 数值:`mod(a,b)` 转 `(a) % (b)`;单参 `to_number(expr)` 转 `CAST(expr AS DOUBLE)`;`truncate/trunc` 的数值截断在位数为 0–9 的非负整数字面量时转 `SIGN(x)*FLOOR(ABS(x)*10^d)/10^d`;带格式模型的多参形态不转换。
- 已有通用改写/原生可用:`trim`、`concat`、`extract(...)`;`if(...)`、`decode(...)` 转 `case when`;`year` / `month` / `day` 转 `EXTRACT(...)`。

以下形态返回 IGNORE(保留原 SQL,不静默改写;其中 `concat_ws`、`week()`、3/4 参 `instr` 等 IoTDB 无同名原生函数的形态会直接报 `701: Unknown function`):实参含位置占位符 `?` 的 `concat_ws`(命名参数不受此限)、`week()`、`instr`/`locate`/`charindex` 等带起始位/occurrence 的 3/4 参形式、负起点或超过 3 参的 `substr`/`substring`/`mid`、字节长度 `lengthb`/`datalength`/`octet_length`、带占位符实参的 `now`/`current_timestamp` 等当前时间函数、带格式参数的 `from_unixtime`、格式串非字面量或含未支持 token 的 `date_format`/`to_char`、数值表达式含位置占位符 `?` 的 `truncate/trunc`、带格式模型的 `to_date`/`str_to_date`、`date_add`/`dateadd` 的月/年单位、`truncate/trunc` 的动态或负位数、`right` 的 source/count 含位置占位符 `?` 或 `last_day`/`eomonth` 含位置占位符 `?`、`substring_index`、`add_months`、`group_concat`、`uuid`、`pad`,以及 `DateTrunc` 的 `hour/minute/second` 单位和 `to_char` 的数值格式模型。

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

`sqltoy-orm-core` 中的 `IoTDBRealDbSmokeTest` 覆盖 URL 识别、分页、取 top、读锁忽略、`save`/`saveAll`/`load`/`loadAll`(含 time+device_id 复合主键和同毫秒多设备)、事务入口拒绝、单条 `save` 的主键缺项处理(时间为空自动填充、TAG 为空拒绝)与 `saveOrUpdate` 拒绝/回退(含分库目标为 IoTDB)、原始 DDL/DML。`IoTDBFunctionRealDbSmokeTest` 用默认函数转换后的 SQL 验证上述已支持函数的真实返回结果。测试从 `target/iotdb-probe.properties` 读取连接配置,文件不存在时整类跳过。

本地可用 `sqltoy-orm-core` 的默认 Docker Compose 复现：`iotdb` 服务使用 `apache/iotdb:2.0.12-standalone`，`iotdb-init` 会创建 `sqltoy_iotdb_probe` 数据库。复制 `docker/probe-properties/iotdb-probe.properties` 到 `target/` 后执行 `mvn -Dtest=IoTDBRealDbSmokeTest test`；完整步骤见 [docker/README.md](../trunk/sqltoy-orm-core/docker/README.md)。
