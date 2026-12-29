# JDBC 业务连接验收

## 内置驱动回归（2026-12-29）

在 [b8ecc3a](https://github.com/czhcc/ontologycatalog/commit/b8ecc3a650025f72cbd36c3cfd9cd8a0de83f050) 基础上补齐四个 Maven 运行时依赖。本次未更改配置库结构。六个驱动由 Spring Boot 4.0.6 管理版本。

在工程根目录使用 JDK 21 执行以下命令。单元测试通过 `DriverManager` 检查每个内置 URL 是否选中登记的驱动类，并单独验证缺失自定义驱动时不能连接。最后一条命令应列出六个驱动 JAR。

```sh
pnpm --dir fronted test
mvn clean verify
jar tf backend/target/ontologycatalog-0.1.0-SNAPSHOT.jar | grep -E '^BOOT-INF/lib/(postgresql|h2|mysql-connector-j|mariadb-java-client|mssql-jdbc|ojdbc17)-'
```

本次 Maven 构建成功，30 项 Java 测试和 19 项前端测试全部通过。解包检查确认每个驱动 JAR 均包含登记的驱动类和 `META-INF/services/java.sql.Driver`。使用 `java -jar` 运行成品，无需外部驱动目录。Chromium 逐项检查了下拉框中的「已安装」状态、驱动类、URL 模板和「测试连接」按钮。

| 业务库 | 本次打包的驱动版本 | 验证范围 |
| --- | --- | --- |
| MySQL 8.4.13 | 9.7.0 | 独立实例，测试连接、保存、发现表和主键、发布模型、查询及按属性过滤均通过 |
| MariaDB 11.8.9 | 3.5.8 | 独立实例，执行与 MySQL 相同的检查，均通过 |
| SQL Server | 13.2.1.jre11 | 本地 TCP 测试端口收到驱动发出的预登录请求，未连接真实数据库 |
| Oracle | 23.9.0.25.07 | 本地 TCP 测试端口收到驱动发出的连接请求，未连接真实数据库 |
| PostgreSQL 17.12 | 42.7.10 | 多数据源 HTTP 回归及浏览器操作通过 |
| H2 TCP | 2.4.240 | 独立业务服务，表权限、模型发布、过滤、分页及双向关系查询通过 |

在 H2 和 PostgreSQL 配置库上分别运行了新增四种驱动的检查及 H2 TCP 回归。PostgreSQL 配置库首次启动后立即并发登录时有一次失败，重试通过。重启服务后，四个真实业务连接均恢复在线，MySQL、MariaDB 的对象查询和 H2 关系查询复测通过。SQL Server 和 Oracle 的认证、元数据读取和查询仍需在真实实例验证。

## V16 初次迁移验证（2026-12-28）

升级基线为 [53534d5](https://github.com/czhcc/ontologycatalog/commit/53534d5ce46b9018b86b53f033d4fe31f903f1c1)。V16 使用数据库类型、驱动类和完整 JDBC URL 保存业务连接。配置库与业务库相互独立。

| 检查项 | 结果 |
| --- | --- |
| H2 2.4.240 文件配置库和 PostgreSQL 16.6 配置库 | 全新 V1 至 V16 和已有 V15 至 V16 均通过。升级前保存的 payroll 连接无需重填密码，编码、版本和查询结果一致。 |
| JDBC 连接 | PostgreSQL 与独立 H2 TCP 业务服务均可测试、保存、编辑、重启重连。原 PostgreSQL 的主机、端口和数据库名请求也可用于测试连接。 |
| 数据库类型下拉框 | Chromium 检查六个内置类型的显示，以及切换 MySQL、H2 和 PostgreSQL 后的驱动类、URL 和测试按钮。另用外部 YAML 注册第七种类型，接口返回该配置。 |
| 驱动和地址检查 | 非注册驱动类、类型与地址不匹配、内嵌口令和 H2 本地或初始化参数均被拒绝。未安装驱动可保存停用配置，不能启用连接。 |
| 表与列发现 | H2 的 SALES 有 3 张表，只授权其中 2 张。目录、生成候选均排除 INTERNAL，保留 ORDERS 与 REGIONS 的主键、外键、金额类型和字段注释。 |
| 本体与知识 | H2 订单模型通过生成预览、发布、等值过滤、翻页、关系正反向查询和注释预览。PostgreSQL 多源查询和权限回归通过。 |
| 工程验证 | Maven clean verify 的 29 项 Java 测试及 pnpm test 的 19 项前端测试通过。通过 TypeScript 检查、生产构建、两种配置库的 HTTP 回归和浏览器操作。 |

初次迁移时仅检查了 MySQL、MariaDB、SQL Server 和 Oracle 的模板与缺失驱动提示。通用 JDBC 驱动的元数据精度、类型和方言仍需结合实际版本验证。Flyway 对 H2 2.4.240 给出了高于已验证版本的提示，Vite 提示生产分块较大，均未阻止构建和迁移。

## 复测 H2 业务连接

在独立测试目录内准备 H2 2.4.240 的 JAR，将其路径设为 `H2_JAR`，将工程根目录设为 `PROJECT`。首次执行下列命令，初始化独立业务库并启动仅本机访问的 H2 TCP 服务。

```sh
mkdir -p h2business
java -cp "$H2_JAR" org.h2.tools.RunScript \
  -url jdbc:h2:file:./h2business/business -user sa -password demo-server \
  -script "$PROJECT/demo/jdbc-h2.sql"
java -cp "$H2_JAR" org.h2.tools.Server -tcp -tcpPort 19092 \
  -baseDir "$PWD/h2business" -ifExists
```

另开终端启动 Ontology Catalog。配置库选择 H2 或 PostgreSQL，使用没有同名连接及领域的测试实例。以下脚本使用 httpx，会写入测试配置、模型和知识源。

```sh
cd "$PROJECT"
export OC_TEST_URL=http://127.0.0.1:8080
python3 demo/jdbc.py
```

也可在「数据源管理」中选择 H2 (TCP)，URL 填 `jdbc:h2:tcp://127.0.0.1:19092/business`，用户 `REPORTER`、演示口令 `demo-read`。选择 SALES，预期可读表数为 2。

PostgreSQL 示例沿用[多数据源复测步骤](stage-06-multisource-acceptance.md#如何复测)。[浏览器脚本](../demo/multisource_browser.py)已改用数据库类型下拉框和 JDBC URL。旧的知识源连接器编码 `POSTGRES_METADATA` 保留用于兼容，页面显示「JDBC 表与字段注释」。
