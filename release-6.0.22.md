# sqltoy 6.0.22 发版说明

**发布日期：2026-12-24**

本版是 6.0.21 之后的一次**跨库函数兼容与 Oracle/DM LOB 写入修复版**，覆盖 2026-12-21 至 12-24 的改动。核心框架及 Spring / Spring Starter / Solon 插件版本为 **6.0.22**，Quarkus 扩展走独立版本线，本次发布 **1.0.6**（基线 Quarkus 4.0.2.1 / Java 21+）。

## 一、主要更新

1. **`extract/date_part` 支持 `EPOCH` 分量**：按“时间差折秒”统一改写，覆盖 PostgreSQL/openGauss/Kingbase、Oracle/DM、MySQL、SQL Server、H2、SQLite、DB2、ClickHouse、HANA 等方言；兼容 `from(` 紧凑写法与多行参数，DB2 使用 BIGINT 防止 2038 溢出。
2. **Kingbase MySQL 模式函数兼容增强**：完善 `date_add/date_sub/add_months`、`datediff`、`trunc/date_trunc`、`to_date`、`year`、`substr` 等适配；动态区间改用 `TIMESTAMPADD`，修正负起点 `substr` 的多字节、NULL 与位置占位符绑定语义。
3. **Oracle/DM 文本及二进制 LOB 修复**：`VARCHAR/OTHER + nativeType=LONGTEXT/TEXT/CLOB/NCLOB/LONGBLOB` 等 quickvo 映射，在 `save/saveAll/update/updateAll/saveOrUpdate` 中按目标 `CLOB/NCLOB/BLOB` 绑定，规避 ORA-01461、ORA-22835、ORA-12704 与超长文本截断；DDL 按目标库输出 `CLOB/TEXT/NCLOB/BLOB/BYTEA` 等合法类型，MySQL 保留 LOB 精度并去除非法长度修饰。同步覆盖 Oracle IDENTITY/SEQUENCE 的 LOB 绑定，以及 PostgreSQL/openGauss/H2/DB2 的 merge using-select 类型对齐。
4. **openGauss 系 boolean 更新**：`OPENGAUSS/GAUSSDB/MOGDB/STARDB` 的 boolean 弹性更新使用 `cast(? as boolean)` 定型，避免 `COALESCE` 类型不匹配。
5. **SQL Server `substr` 修复**：两参负起点改为常量长度 `substring(s,n,2147483647)`，消除位置参数被重复引用导致的绑定错位；同步修复 H2/HANA 相关派生表列引用问题。
6. **翻译缓存检测回调兼容**：检测 service 方法第一参支持 `LocalDate/LocalDateTime`，存量 `Date/Timestamp` 行为不变。

## 二、升级注意事项

1. 核心依赖版本升级为 `6.0.22`；Quarkus 项目升级扩展至 `1.0.6`。
2. 若项目使用 quickvo 生成的 LOB 映射或自动 DDL，建议升级后回归相关实体写入与建表脚本。
3. 本版未发现需要修改业务代码的破坏性 API 变更。

## 三、验证

已在 Oracle 11g/23ai、Kingbase Oracle 模式 / MySQL 模式、MySQL、PostgreSQL 18.6 等真库完成定向回归；补充 Oracle/DM LOB 对称路径、Oracle 11g 绑定兼容与 openGauss boolean 更新测试，并新增 60 模板 × 26 方言函数适配矩阵回归。

## 四、Maven 坐标

```xml
<dependency>
    <groupId>com.sagframe</groupId>
    <artifactId>sagacity-sqltoy-spring-starter</artifactId>
    <!-- solon 适配版本 artifactId 为 sagacity-sqltoy-solon-plugin -->
    <!-- 传统 spring 项目为 sagacity-sqltoy-spring -->
    <!-- 单纯 sqltoy 为 sagacity-sqltoy -->
    <version>6.0.22</version>
</dependency>
```

Quarkus 扩展走**独立版本线**：

```xml
<dependency>
    <groupId>com.sagframe</groupId>
    <artifactId>sagacity-sqltoy-quarkus</artifactId>
    <version>1.0.6</version>
</dependency>
```

应用只需引 runtime 坐标，`sagacity-sqltoy-quarkus-deployment` 由 Quarkus 构建工具链自动解析；扩展内部依赖 sqltoy core `6.0.22`、基线 Quarkus `4.0.2.1` / Java 21+。

## 五、文档

完整变更见 [changelog](trunk/sqltoy-orm-core/changelog.md) 及仓库提交历史。

---

**反馈渠道**：QQ 交流群 **531812227** ｜ [Gitee](https://gitee.com/sagacity/sagacity-sqltoy) ｜ [GitHub](https://github.com/sagframe/sagacity-sqltoy) ｜ [GitCode](https://gitcode.com/sqltoy/sagacity-sqltoy)
