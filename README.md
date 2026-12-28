# Ontology Catalog

用 PostgreSQL 中已有的业务表建立可查询的对象、属性和关系。工作台和 REST API 随同一个 Spring Boot 4.0.6 应用发布。采用 Java 21、Maven、Spring Data JPA、JDBC、Flyway，前端无需单独构建。

本项目从 [Unity Catalog 的 ontology 分支](https://github.com/unitycatalog/unitycatalog/tree/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf) 移植本体相关代码，借鉴 Palantir Foundry 的对象类型、多数据源属性映射和关系类型概念。当前实现面向单管理员的本地建模和查询，**尚无登录、用户授权或行列级权限管理。请保持监听回环地址，仅接入允许该管理员读取的数据。**

## 工作台截图

以下画面来自本地演示库的 `hr` 领域。可先看[启动步骤](#本地演示)，也可以直接查看[完整映射定义](fronted/src/example.json)。

### 领域关系图

选择「人员」，左侧显示人员的两个来源键和属性字段，右侧列出所有相邻关系。点击「项目」，就能从项目反向查看成员关系。右上角可下载已发布模型的 Turtle 文件。

![领域关系图中，人员通过外键、中间表和关系对象连接部门、项目与任职记录](docs/screenshots/domain-graph.png)

### 对象和字段映射

在「对象类型」中选择「人员」。将 `hr.people.person_id` 和 `hr.contact.user_id` 映射为同一个 `personId`，分别从两张表读取姓名和邮箱。

![人员对象的主键、数据源及属性映射](docs/screenshots/object-mapping.png)

### 关系定义

在「关系类型」中选择「任职经历」。通过关系对象 `Employment` 的两条外键关系 `employee` 和 `employer` 连接人员和部门。

![任职经历的正反向 API、对象端点和外键关系配置](docs/screenshots/link-mapping.png)

### 实例和关联查询

进入「对象浏览」。P3 缺少联系方式，P4 只出现在联系方式表中，两人都保留在结果中。

![两张表按同一对象键合并后的四位人员](docs/screenshots/people.png)

点击 P1 一行中的 `jobHistory`，查看同一人员在研发部的两次任职。每条记录保留独立的任职编号、职位和日期。

![P1 在同一部门的两段任职经历](docs/screenshots/job-history.png)

## 工程结构

| 路径 | 内容 |
| --- | --- |
| [backend](backend/) | Spring Boot 服务、REST 接口、PostgreSQL 映射、Flyway 迁移及 Java 测试 |
| [fronted/src](fronted/src/) | 工作台页面、样式、JavaScript 模块和示例模型 |
| [fronted/test](fronted/test/) | 领域图构建和关系方向测试 |
| [demo](demo/) | PostgreSQL 初始化脚本和 HTTP 集成测试 |
| [docs/screenshots](docs/screenshots/) | README 使用的工作台实机截图 |

根目录 [pom.xml](pom.xml) 统一管理 Spring Boot 版本并聚合后端模块。[backend/pom.xml](backend/pom.xml) 将 `fronted/src` 复制到 JAR 的 `static` 目录。前端源码只维护一份，修改后重新打包即可。构建和运行应用不依赖 Node.js，单独运行前端测试可使用 Node.js 22 及以上版本，在根目录执行 `node --test fronted/test/domainGraph.test.js`。

## 本地演示

准备 JDK 21、Maven 3.9 和带 Compose v2 的 Docker。在仓库根目录执行以下命令。Compose 仅启动 PostgreSQL 16，映射到本机端口 55432。首次初始化空数据卷时，[初始化脚本](demo/init.sql) 创建两个库、演示账号和六张业务表。演示口令仅供隔离的本机环境使用。

```sh
docker compose up -d --wait
mvn clean verify
java -jar backend/target/ontologycatalog-0.1.0-SNAPSHOT.jar --spring.profiles.active=demo
```

1. 打开 [本体工作台](http://127.0.0.1:8080/)，首次使用选择「载入人员示例」→「开始建模」。
2. 查看 Person 的两张来源表，点击「检查映射」和「发布」。保存草稿不会改变在线版本。
3. 进入「对象浏览」。Person 有四个对象，其中 P4 仅有联系方式。查看 P1 的项目与任职经历，可看到两个项目，以及同一部门的两次任职。
4. 在本体检索中输入 `full_name` 找到「姓名」属性。历史版本可加载到编辑器，重新发布会生成新版本。

也可以用 API 在**尚未创建 hr 领域**的环境直接发布[同一份模型](fronted/src/example.json)。

```sh
curl -fsS -X PUT 'http://127.0.0.1:8080/api/domains/hr?expected=0&publish=true' \
  -H 'Content-Type: application/json' --data-binary @fronted/src/example.json
curl -fsS 'http://127.0.0.1:8080/api/domains/hr/objects/Person?property=personId&value=P1'
curl -fsS 'http://127.0.0.1:8080/api/domains/hr/objects/Person/links/jobHistory?id=P1'
curl -fsS 'http://127.0.0.1:8080/api/domains/hr/objects/Department/links/employees?id=D1'
```

`mvn clean verify` 运行映射单元测试并打包。启动演示服务后，在另一个终端运行 `python3 demo/check.py` 做 HTTP 集成验证，使用 Python 3 标准库。每次验证在元数据库中保留一个随机命名的 `verify-*` 领域，检查草稿隔离、并发冲突、历史恢复、检索更新、错误映射、过滤、分页和三种双向关系。结束后停止 Java 进程并用 `docker compose down` 停止数据库，数据卷会保留。

## 接入已有 PostgreSQL 表

准备独立的空元数据库，允许元数据账号在其中建表和读写。Flyway 在该库运行本项目的迁移，**请勿把元数据库连接指向业务库或已部署的 Unity Catalog 元数据库**。业务连接使用独立的只读账号，只授予所需库的 CONNECT、所需 schema 的 USAGE 和目标表的 SELECT。两个库可以位于不同的服务器。

不启用 demo 配置，按[默认配置](backend/src/main/resources/application.yml)设置环境变量。通过运行环境注入 `OC_META_PASSWORD` 和 `OC_SOURCE_PASSWORD`，不要将真实凭据提交到仓库。

```sh
export OC_META_URL=jdbc:postgresql://localhost:5432/ontology_catalog
export OC_META_USER=oc_meta
export OC_SOURCE_URL=jdbc:postgresql://localhost:5432/business
export OC_SOURCE_USER=oc_reader
export OC_SCHEMAS=hr,sales
java -jar backend/target/ontologycatalog-0.1.0-SNAPSHOT.jar
```

在「新建领域」里定义对象类型。选择来源表和键列，再为各属性选择物理字段。工作台通过 `pg_catalog` 发现允许访问的表、字段、类型、注释和唯一键。发布时和查询前重新检查映射。查询直接读取业务库，无需 Delta Lake、Spark 或预先复制业务数据。

## 映射语义

| 模型 | 示例 | 查询行为 |
| --- | --- | --- |
| 多表对象 Person | `hr.people.person_id` 与 `hr.contact.user_id` 均映射为 `personId` | 按统一键做 FULL OUTER JOIN，保留任一来源出现的键，缺失属性返回 null |
| 普通属性 | `name ← hr.people.full_name`、`email ← hr.contact.email` | 每个属性有一个物理来源，重复的属性名会被拒绝 |
| FOREIGN_KEY | Person.deptId → Department.code | 按属性与目标键相等连接。支持多对一和一对一，后者要求引用列非空且唯一。反向名 employees |
| JOIN_TABLE | `hr.members(person_id, project_id)` | 两列分别连接 Person 和 Project，同一对端点去重。反向名 members |
| OBJECT_BACKED | Employment 通过 employee 和 employer 连接 Person 与 Department | 每次任职独立返回，结果的 `$edge` 含任职编号、岗位和日期。反向名 previousEmployees |

一个业务连接可跨多个 schema。支持普通表和分区表。对象键须为非空、单列唯一键，支持 PostgreSQL 的 int2、int4、int8、uuid、text 和 varchar，同一对象各来源的键及相应外键类型须一致。映射可以使用没有物理外键约束的字段，不会创建约束或补齐缺失的关联行。尚不支持跨业务库连接、视图、复合键、写回动作和物化对象索引。大表请根据实际查询计划评估连接与排序开销。

## 存储与代码

- [Catalog](backend/src/main/java/io/ontologycatalog/Catalog.java) 将每次保存的完整模型追加到 `oc_revision`。领域级事务锁与 `expected` 版本号防止并发覆盖。恢复旧模型不回滚业务表的数据。
- [PageProjection](backend/src/main/java/io/ontologycatalog/PageProjection.java) 在发布事务内更新 `uc_domains`、`uc_pages`、`uc_page_asset_links` 和检索词，额外以 `oc_object_key`、`oc_source_key`、`oc_link_mapping` 保存映射。对外按领域与 API 名引用模型。
- [MappingValidator](backend/src/main/java/io/ontologycatalog/MappingValidator.java) 校验模型与 PostgreSQL 表结构。[ObjectQueries](backend/src/main/java/io/ontologycatalog/ObjectQueries.java) 按最新已发布快照生成只读 SQL，分别处理标识符引用和值参数绑定。每次查询返回使用的模型版本。
- [数据库迁移](backend/src/main/resources/db/migration) 为本工程独立编号。移植改写了上游 DomainDAO、PageDAO、PageAssetLinkDAO、KnowledgeTermDAO、页面名称约束、分词、关键词排序及页面索引逻辑，保留 [LICENSE](LICENSE) 和上游 [NOTICE](NOTICE)。本项目只移植本体相关部分，不提供完整 Unity Catalog 服务或 Palantir API 兼容层。

### 领域图与本体导出

- [domainGraph.js](fronted/src/domainGraph.js) 改写自 Unity Catalog 的 [domainGraph.ts](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/ui-new/web/src/lib/domainGraph.ts)。保留表节点去重、属性归属、映射与有向关系构建，使用已发布的模型快照作为输入。工作台按当前对象显示一跳邻居，支持切换焦点。
- [KnowledgeTurtle.java](backend/src/main/java/io/ontologycatalog/KnowledgeTurtle.java) 移植自上游 [KnowledgeTurtle](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/main/java/io/unitycatalog/server/service/knowledge/KnowledgeTurtle.java)。使用 OWL 表达对象类型、属性和关系，使用 `uc:` 记录表与列的映射，使用本项目的 `oc:` 补充主键和关系规则。导出仅包含已发布的本体定义和映射元数据，不含业务行或未发布的草稿。

```sh
curl -fsS http://127.0.0.1:8080/api/domains/hr/export.ttl -o hr.ttl
```

## REST 接口

路径前缀为 `/api`。模型请求体见 [example.json](fronted/src/example.json)。

| 方法与路径 | 用途 |
| --- | --- |
| GET /tables | 读取允许映射的业务表字段 |
| GET /domains | 列出领域、最新版本与已发布版本 |
| POST /validate | 校验完整模型，不保存 |
| PUT /domains/{domain}?expected=0&publish=true | 新建并发布。更新时传最新保存版本，省略 publish 默认为草稿，冲突返回 409 |
| GET /domains/{domain} | 默认取最近保存的版本，可用 live=true 取在线模型，或 revision=N 取指定版本 |
| GET /domains/{domain}/export.ttl | 下载最新已发布版本的 Turtle 本体定义，无已发布版本时返回 404 |
| GET /domains/{domain}/history | 查看保存记录 |
| GET /domains/{domain}/search?q=full_name | 检索已发布的本体定义 |
| GET /domains/{domain}/objects/{type} | 查询实例，可传 property 和 value 进行文本等值过滤 |
| GET /domains/{domain}/objects/{type}/links/{name}?id=P1 | 按正向或反向关系名查询相邻对象 |

实例和关系查询支持 `limit`（默认 50，最大 200）和 `offset`（默认 0）。
