# Quarkus 扩展验证环境（Docker Compose + 探针配置）

本目录提供 sqltoy Quarkus 扩展的**真实服务**验证环境，只保留三个服务：**PostgreSQL / MongoDB / Elasticsearch**。
没起容器的机器上相关用例会自动跳过，不会把 `mvn test` 染红；H2 内嵌库用例始终可跑。

## 1. 起容器

```bash
cd trunk/sqltoy-orm-quarkus-deployment
docker compose -f docker/docker-compose.yml up -d
docker compose -f docker/docker-compose.yml ps        # 等各服务 healthy（Elasticsearch 最慢，约 1 分钟）
```

| 服务 | 容器名 | 宿主机端口 | 账号口令 | 镜像 |
|---|---|---|---|---|
| PostgreSQL 18 + PostGIS + pgvector | sqltoy-quarkus-postgres | 5434 | postgres / Sqltoy@2026 | `sqltoy/pg18-postgis-pgvector:18.6`（仓库根 `docker/pg18-pgvector-postgis/Dockerfile` 构建） |
| MongoDB 8.0 | sqltoy-quarkus-mongo | 27018 | 无鉴权 | `mongo:8.0` |
| Elasticsearch 9.5.7 | sqltoy-quarkus-elasticsearch | 9201 | 无鉴权（xpack.security 关闭） | `docker.elastic.co/elasticsearch/elasticsearch:9.5.7` |

> 口令均为**本地开发容器专用**，不要复用到任何共享/生产环境。
> 端口刻意与 `sqltoy-orm-core/docker/docker-compose.yml` 的真库矩阵（PostgreSQL 5433 等）错开，两套栈可同时运行。
> PostgreSQL 主库 `sqltoy_quarkus` 由 `POSTGRES_DB` 创建，命名数据源用的 `sqltoy_quarkus_second` 由 `initdb/` 脚本创建。

### 镜像源

每个服务一个镜像变量，按网络环境替换：

```bash
# MongoDB 走 Docker Hub 官方仓库；国内/受限网络用镜像加速（官方镜像须带 library/ 命名空间）
MONGO_IMAGE=docker.1panel.live/library/mongo:8.0 docker compose -f docker/docker-compose.yml up -d mongodb

# Elasticsearch 走 Elastic 官方仓库（docker.elastic.co，可直连）；不通时指向可达的镜像
ELASTIC_IMAGE=<可达镜像> docker compose -f docker/docker-compose.yml up -d elasticsearch

# PostgreSQL 换成任意 PostgreSQL 镜像（此时依赖 pgvector / postgis 的用例按“扩展不可用”自动跳过）
POSTGRES_IMAGE=postgres:17 docker compose -f docker/docker-compose.yml up -d postgresql
```

## 2. 探针配置

真实服务用例读取 `target/<db>-probe.properties`（`target/` 不入库）。构建期由 `maven-resources-plugin`
把 `docker/probe-properties/*.properties` 复制到 `target/`，**无需手工复制**；已存在且较新的本机副本不会被覆盖，
可直接改 `target/` 下的副本指向别的服务地址。

| 探针文件 | 键 | 用途 |
|---|---|---|
| `pg-probe.properties` | url / secondUrl / username / password | `-Prealdb` 时整套用例的数据源 |
| `mongo-probe.properties` | url / database | MongoDB 用例的连接与库名 |
| `elastic-probe.properties` | url | Elasticsearch 用例的地址 |

## 3. 跑测试

```bash
mvn test              # H2 内嵌库全套 + 已就绪的 MongoDB / Elasticsearch 真实服务用例
mvn test -Prealdb     # 整套 @QuarkusTest 切换到 PostgreSQL（含 PG 专项用例）+ MongoDB / Elasticsearch
```

- 默认模式：关系库用 H2 内存库（每个 profile 启动各自独立），MongoDB / Elasticsearch 用例按探针可达性执行或跳过。
- `-Prealdb`：`RealDbTestResource` 以更高优先级的配置覆盖把默认数据源与命名数据源 `second` 切到 PostgreSQL，
  并在**每次应用启动前**清理两个库当前 schema 下的表与序列（排除扩展所属对象），autoDDL 随后重建，
  使各 profile 启动都拿到干净库（与 H2 内存库随连接关闭而销毁的语义等价）。
  显式要求真库，故 PostgreSQL 不可达时**直接失败**，不静默回退 H2。
- `PostgresDialectTest`（jsonb / sequence 主键 / 批量与 saveOrUpdate / updateSaveFetch / pgvector / postgis）
  只在 `-Prealdb` 下执行。

跳过语义（见 `src/test/java/org/sagacity/sqltoy/quarkus/deployment/support/RealServiceProbe.java`）：

| 场景 | 行为 |
|---|---|
| 探针文件缺失或端口不通 | 该服务用例 `Assumptions.abort` → 整类跳过 |
| `-Dsqltoy.realdb.strict=true` | 服务不可达直接失败（CI 用，避免“没起容器也绿了”） |
| `-Prealdb` 但 PostgreSQL 不可达 | 直接失败（显式要求真库，不回退） |
| 镜像未提供 pgvector / postgis | 对应扩展类型用例跳过 |

## 4. 清理

```bash
docker compose -f docker/docker-compose.yml down       # 停容器，保留数据卷
docker compose -f docker/docker-compose.yml down -v    # 连数据卷一起删
```

## 5. 常见问题

| 现象 | 处理 |
|---|---|
| 拉镜像 `denied` / 超时 | Docker Hub 官方镜像用加速前缀且带 `library/`（如 `docker.1panel.live/library/mongo:8.0`）；Elasticsearch 用 `ELASTIC_IMAGE` 指向可达镜像 |
| `up` 报 port is already allocated | `docker ps` 找出占用 5434/27018/9201 的容器并停掉，或改 compose 的宿主机端口并同步改 `target/*-probe.properties` |
| Elasticsearch 起不来（bootstrap checks） | 单节点已设 `discovery.type=single-node`；若宿主机 `vm.max_map_count` 不足，按 Elastic 文档调高后重试 |
| MongoDB 用例报“容器中应有 MongoClient bean”失败 | `quarkus-mongodb-client` 的 MongoClient 是合成 bean，无注入点时需 `quarkus.mongodb.force-default-clients=true`；扩展在该 bean 缺失时会按配置自建客户端，功能不受影响 |
| CI 里容器没起也“绿”了 | 加 `-Dsqltoy.realdb.strict=true`，缺服务直接失败 |
