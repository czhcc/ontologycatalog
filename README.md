# Ontology Catalog

支持[本体语义编译](#本体语义编译)、[LLM 智能建模](#llm-模型管理与智能建模)和[多 JDBC 业务数据源与跨库对象映射](#多数据源管理与动态映射)。可从业务表[自动生成本体草稿](#从数据表生成本体)，也可以先定义领域、对象、属性、关系和知识页面，再按需绑定业务表进行实时查询。默认使用本地文件型 H2 保存配置，无需安装数据库即可建模。后端采用 Java 21、Spring Boot 4.0.6、Maven、Spring Data JPA、JDBC 和 Flyway。前端采用 **Vue 3、TypeScript、Element Plus**，支持 [pnpm 与 Vite 独立开发](#前端独立开发)，也可随 Spring Boot 单 JAR 运行。

本项目从 [Unity Catalog 的 ontology 分支](https://github.com/unitycatalog/unitycatalog/tree/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf) 移植本体相关代码，借鉴 Palantir Foundry 的对象类型、多数据源属性映射和关系类型概念。支持[知识采集与统一检索](#知识采集与统一检索)，可从 Markdown、CSV、JDBC 表与字段注释和外部 API 获取知识，审核后发布。外部智能体可以通过[本体 MCP 服务](#本体-mcp-服务与权限治理)使用 9 个受权限保护的工具。

**初始管理员为 `admin` / `123456`**。第一次初始化用户表时可通过 `OC_ADMIN_USER` 和 `OC_ADMIN_PASSWORD` 指定。登录后请从左侧「修改密码」更换默认口令。用户已入库后，重启及更改环境变量不会重置密码。默认只监听回环地址，远程接入前请配置 HTTPS。

## 快速启动

构建机需准备 JDK 21、Maven 3.9、Node.js 22.13 及以上版本（推荐 24）和 pnpm 11.25.0。确保 Maven 所在环境可从 PATH 调用 `pnpm`，IDE 启动 Maven 时也需能找到该命令。首次构建会下载依赖。在仓库根目录执行以下命令。

```sh
mvn clean verify
java -jar backend/target/ontologycatalog-0.1.0-SNAPSHOT.jar
```

如果已有构建好的 JAR，运行环境只需 Java 21，直接执行上面的第二条命令即可。

打开[本体工作台](http://127.0.0.1:8080/)，登录后选择「载入人员示例」和「开始建模」。未配置业务源时，示例只载入逻辑定义。发布后可查看领域关系图、创建知识页面、检索同义词和导出 Turtle。要演示实例查询，请使用下方的 [PostgreSQL 演示库](#本地演示)。

| 运行方式 | 配置库 | 业务数据 | 启动配置 |
| --- | --- | --- | --- |
| 离线建模 | H2 文件 | 无 | 默认 `local`，无需环境变量 |
| 本地建模和查询 | H2 文件 | JDBC | 保留 `local`，在「数据源管理」新增连接，或设置 `OC_SOURCE_URL`、`OC_SOURCE_USER`、`OC_SOURCE_PASSWORD`、`OC_SCHEMAS` |
| 双 PostgreSQL | PostgreSQL | PostgreSQL | 通过 `OC_META_*` 配置元数据库并在界面新增业务连接，或使用 `demo` 运行演示 |

[application.yml](backend/src/main/resources/application.yml) 默认启用 [application-local.yml](backend/src/main/resources/application-local.yml)，也可显式指定 `--spring.profiles.active=local`。H2 数据文件位于**启动进程的工作目录**下的 `data/ontologycatalog.mv.db`，重启请沿用同一目录。备份前先停止应用。H2 保存本体、版本、知识片段、来源快照、同步记录、索引、映射和标签。切换配置库不会自动复制两个库之间的内容。

**从旧版升级**时，原先使用默认 PostgreSQL 的用户请显式指定原来的 `OC_META_URL`、`OC_META_USER` 和 `OC_META_PASSWORD`，并保留业务连接设置。先备份原库。Flyway 保留了 PostgreSQL V1 至 V3 校验值，V2 按数据库方言加载，V4 新增工作台表。旧模型沿用原有页面 ID。第五阶段新增 V5 至 V8，V7 迁移原有检索词并分别约束页面和片段的引用，升级前应预留重建索引的空间。第六阶段使用 V9 至 V14 新建用户、授权、凭证、审核、日志及请求去重表，增加检索索引。初次启动将历史独立知识页归属初始管理员。V15 新增业务连接表和知识源的连接编码，已有采集配置默认指向原连接。V16 将原 PostgreSQL 主机、端口和库名合成为 JDBC URL，保留数据源编码、密码密文、权限、版本和表映射。V17 新增独立的 LLM 模型配置表。V18 增加模型类型与期望维度，原有模型自动归为对话模型，保留默认状态和密钥。V19 增加语义编译任务表。

## 业务名称与编码

在左上角点击「＋」，填写**领域名称**和**领域编码**，可选填领域描述。名称可以使用中文，编码是接口、映射和权限使用的唯一标识。点击「开始建模」后，服务端会先保存首版草稿（v1）。即使尚未添加对象，退出后用同一账号重新登录，也能在左上角的领域列表中找到它。也可以直接打开「本体生成」选择业务表，预览和保存生成草稿时会保留新领域的名称与描述。

![新建领域时分别填写中文名称、英文编码和描述](docs/screenshots/domain-create.png)

**自动保存草稿，手动发布。** 新增、修改或移除对象类型、属性和关系类型，调整映射或领域设置后，停止编辑约 1 秒，工作台会把当前领域模型保存到配置库。点击「保存草稿」可以立即保存，内容没有变化时不会重复创建版本。切换领域、新建领域或退出登录前会先保存未完成的修改。

- 顶部显示「草稿已保存」后即可关闭页面。每次写入都会生成一个可查阅的编辑版本。应用模型 JSON 和载入历史版本也遵循这一规则。尚未应用的弹窗内容、本体生成向导和独立知识页仍按各自的操作保存。
- 例如下图的编辑版本已经包含新属性名称，在线版本仍使用原名称。只有手动点击「发布」并通过校验，才会更新对象浏览、关系图和线上查询。
- 保存失败时，编辑内容保留在当前页面。连接恢复后可点「保存草稿」重试。若其他人已保存更新，先复制「模型 JSON」中的本地内容，再重新加载并合并，避免覆盖他人修改。确认「放弃更改」会丢弃尚未保存的内容。

![对象类型编辑区的草稿保存状态与在线版本](docs/screenshots/draft-autosave.png)

| 定义 | 界面名称 | 编码示例 | 保存到模型 JSON 的字段 |
| --- | --- | --- | --- |
| 领域 | 人力资源 | `hr` | 名称 `subtitle`，编码 `domain` |
| 对象类型 | 人员 | `Person` | 名称 `label`，编码 `name` |
| 属性 | 姓名 | `name` | 名称 `label`，编码 `name`，物理列为 `hr.people.full_name` |
| 关系类型 | 当前部门 | 正向 `department`，反向 `employees` | 名称 `label`，正向编码 `name`，反向编码 `inverse` |

- **领域编码**以小写英文字母开头，可以包含小写字母、数字、短横线和下划线，最长 63 位。创建后不可修改。领域名称最长 280 个字符，可在「系统管理 → 领域设置」修改。
- **对象、属性和关系编码**以英文字母开头，可以包含英文字母、数字和下划线，最长 63 位。名称最长 200 个字符。只想改界面文字时修改名称即可，编码变更会影响按编码调用的外部客户端。
- **查看与查询**时，领域切换、关系端点、对象浏览、图谱、知识引用和权限配置优先显示名称。需要区分时同时列出编码。反向遍历显示「当前部门（反向）」，请求仍使用 `employees`。业务表、物理列、模型 JSON 和 API 参数保留原始标识。
- **兼容旧模型**。原「副标题」沿用为领域名称，没有名称的旧领域仍显示编码。补填后发布即可，无需迁移数据库或重建映射。已发布领域的草稿与在线版本保持独立。

## 多数据源管理与动态映射

**对象类型里没有表可选时**，在「数据源」区域点击「配置数据源」，或从左侧「数据管理 → 数据源管理」进入。只有系统管理员可以管理连接。配置库负责保存本体、授权、业务连接和加密后的密码。H2 和 PostgreSQL 都可以作为配置库，业务库通过 JDBC 连接。

1. 点击「新增数据源」，填写名称和唯一编码，从[数据库类型下拉框](#数据库类型与-jdbc-驱动)选择类型，修改 JDBC URL 并填写只读账号和密码。主机地址从服务端访问。编码以小写字母开头，支持小写字母、数字、下划线和横线，最长 32 位，保存后不可修改。
2. 点击「测试连接」，从驱动返回的 Schema 或 Catalog 中选择要开放的范围。再次测试可查看可读表数。设置连接池上限（1 至 32，默认 5），保存后立即生效。
3. 在「源表目录」切换连接并检查字段和键。若已连接但表数为 0，检查访问范围、Schema 和表的读取权限。新增或变更表后点「重新读取」。
4. 回到「对象类型 → 绑定表」，依次选择数据源、Schema、表和非空单列唯一键。在「属性映射」为每个属性选择来源表和列。完成后检查映射、发布，在「对象浏览」验证。

![业务连接与只读范围](docs/screenshots/data-sources.png)

![测试 PostgreSQL 连接并限定 Schema](docs/screenshots/source-editor.png)

![切换到薪酬库检查字段与键](docs/screenshots/source-catalog.png)

### 数据库类型与 JDBC 驱动

「新增数据源」提供**数据库类型**下拉框。选择类型后工作台自动填入驱动类和 JDBC URL 模板，并清空上一种连接的密码和访问范围。六种内置驱动均在 [backend/pom.xml](backend/pom.xml) 中声明为 Maven 运行时依赖，由 Spring Boot 统一管理版本并打入可执行 JAR。升级到新 JAR 后无需单独安装驱动。

![数据库类型下拉框和驱动安装状态](docs/screenshots/source-types.png)

| 数据库类型 | JDBC 驱动类 | URL 示例 | Maven 依赖 |
| --- | --- | --- | --- |
| PostgreSQL | `org.postgresql.Driver` | `jdbc:postgresql://localhost:5432/business` | `org.postgresql:postgresql` |
| H2 (TCP) | `org.h2.Driver` | `jdbc:h2:tcp://localhost:9092/business` | `com.h2database:h2` |
| MySQL | `com.mysql.cj.jdbc.Driver` | `jdbc:mysql://localhost:3306/business` | `com.mysql:mysql-connector-j` |
| MariaDB | `org.mariadb.jdbc.Driver` | `jdbc:mariadb://localhost:3306/business` | `org.mariadb.jdbc:mariadb-java-client` |
| SQL Server | `com.microsoft.sqlserver.jdbc.SQLServerDriver` | `jdbc:sqlserver://localhost:1433;databaseName=business;encrypt=true` | `com.microsoft.sqlserver:mssql-jdbc` |
| Oracle | `oracle.jdbc.OracleDriver` | `jdbc:oracle:thin:@//localhost:1521/ORCLPDB1` | `com.oracle.database.jdbc:ojdbc17` |

下拉框的「已安装」表示服务端能加载驱动类。填写目标地址和账号后，点击「测试连接」检查连通性和读取权限。新增驱动仅用于业务数据源，配置库仍支持 H2 和 PostgreSQL。MySQL 和 MariaDB 使用 Catalog 选择业务库。H2 业务连接仅允许独立的 TCP 或 SSL 服务，配置库仍可用本地文件 H2。

JDBC URL 仅允许对应类型已登记的格式和参数，示例为 `jdbc:postgresql://db.example.org:5432/business?sslmode=verify-full`。账号和密码单独填写，URL 会在列表中显示。业务账号应仅授予查询所需权限，连接池同时请求只读模式。

**扩展其他类型**时，将对应驱动作为运行时依赖加入后端，重新打包，并通过部署端 YAML 登记驱动和 URL 规则。自定义驱动尚未安装时，只能保存停用的配置。以下为占位示例，需要替换成实际驱动和对应的连接格式。类型编码在启动时转为大写，不能与已有类型重复。请限制 URL 可用的参数，避免允许凭据或初始化脚本。只在服务端登记可信驱动。

```yaml
oc:
  jdbc:
    extra:
      warehouse:
        label: Warehouse
        driver-class-name: example.Driver
        template: jdbc:warehouse://host/db
        url-pattern: 'jdbc:warehouse://[a-z]+/[a-z]+'
```

通用连接通过 JDBC `DatabaseMetaData` 读取表、列、主键、索引、外键和注释，并执行不返回数据的 SELECT 检查表权限。驱动对元数据的支持程度不同。新类型上线前应验证类型映射、标识符引用、过滤和分页。如有专用方言，可实现 [BusinessAdapter](backend/src/main/java/io/ontologycatalog/BusinessAdapter.java)。


### 同名业务表与跨库映射

旧配置 `oc.source` 对应保留编码 `default`，仅在配置了 URL 时出现，仍由环境变量或 YAML 维护。原有 `hr.people`、`hr` 授权和历史版本继续指向这个连接。新连接用 `编码:Schema.表` 标识，例如 `payroll:hr.people`。请勿在物理表名或 Schema 名中使用点或冒号。所有连接均使用独立只读连接池。

以下示例使用两个独立的 PostgreSQL 库。在[本地演示](#本地演示)初始化完成后，在隔离演示环境执行一次 `docker compose exec -T postgres psql -U postgres -v ON_ERROR_STOP=1 < demo/payroll.sql`，创建第二个库。工作台新增 `payroll`，选择 PostgreSQL，填写 `jdbc:postgresql://127.0.0.1:55432/payroll`，账号 `oc_reader`，演示密码 `demo-read`，Schema 为 `hr`。连接测试截图中的 `directory` 用于演示动态登记人事库，列表中的 `sales` 用于演示独立的 H2 业务库。人员映射只需要原默认库与薪酬库。

| 业务库 | 物理表 | 对象键 personId | 属性映射 |
| --- | --- | --- | --- |
| business | `hr.people` | person_id | name ← full_name，deptId ← dept_id |
| business | `hr.contact` | user_id | email ← email |
| payroll | `payroll:hr.people` | person_id | grade ← grade，allowance ← allowance |

![跨库人员对象与属性映射](docs/screenshots/multi-mapping.png)

同一 PostgreSQL 连接内的查询保留 FULL OUTER JOIN。通用 JDBC 和跨库查询先在相应业务库执行等值过滤，对多个条件的命中键取交集，再按统一键合并、排序、分页并补齐属性。P1 同时拥有姓名、邮箱和津贴，P4 只有联系方式，P5 只有薪酬档案。缺失值显示为空。外键、独立中间表、关系对象都支持正反向跨库遍历，关系对象保留每条记录的 `$edge`。中间表可以在「关系类型」中单独选择连接。

![人员查询保留仅出现在单个业务库的记录](docs/screenshots/multi-people.png)

- **本体生成**可按数据源和 Schema 筛选，选择「全部数据源」可同时选取多个库的表。切换数据源会清空当前选表。真实外键目标包含数据源编码，跨库关联需人工核对。
- **知识源管理**中选择「JDBC 表与字段注释」并指定业务连接。每个知识源维护一份独立清单，切换业务库时新建知识源，避免覆盖原清单。
- **权限配置**可授权整个业务库（`payroll:*`、`default:*`）、Schema（`payroll:hr`）或表（`payroll:hr.people`）。查对象需有领域读权限和所有来源表权限，遍历还会检查关系表和端点。MCP 另需工具授权。缺少任一必要来源时拒绝查询，不返回不完整的对象。
- **停用与删除**会关闭对应连接池。停用保留已有映射，重新启用时复测连接。存在模型或页面历史、知识源、资产引用、标签或权限依赖时，删除被拒绝。编辑时密码留空沿用原值，变更地址、数据库或账号须重新输入密码。
- **密钥备份**。新增连接的密码用 AES-256-GCM 加密，接口不回显。建议首次保存前由部署环境提供 `OC_SOURCE_KEY`（32 个随机字节的 Base64 编码）。未设置时首次保存生成工作目录下的 `data/source.key`，可用 `OC_SOURCE_KEY_FILE` 指定持久化路径。请将密钥与配置库分开备份，迁移或重启须使用原密钥。环境变量管理的旧连接不会被导入配置库。
- **运行边界**。本版按单服务实例管理连接池。通用 JDBC 和跨库查询的单个过滤、关联或合并步骤最多处理 10,000 个候选键，超限报错，可按键或更精确的属性条件缩小范围。整数键按数值排序，文本与 UUID 按字符串排序。跨库读取没有分布式一致性快照，适合在线浏览和定向检索。不同库的同名键需具有相同的业务含义和标准化键类型。

详见[JDBC 配置与验收](docs/jdbc-acceptance.md)、[增强阶段 18 项验收记录](docs/stage-06-multisource-acceptance.md)及[双业务库测试脚本](demo/multisource.py)。


## 前端独立开发

先按[快速启动](#快速启动)运行后端。也可在仓库根目录执行 `mvn -f backend/pom.xml -DskipFrontend=true spring-boot:run`，仅启动开发用后端并跳过前端构建。保留该终端，在仓库根目录打开第二个终端，使用 [package.json](fronted/package.json) 指定的 pnpm 版本。

```sh
cd fronted
pnpm install --frozen-lockfile
pnpm dev
```

访问 [Vite 开发服务器](http://127.0.0.1:5173/)。修改前端代码后页面会自动更新，无需重新打包 JAR。开发和预览服务器均将 `/api` 转发至 `http://127.0.0.1:8080`。如果后端在其他端口运行，可在 `fronted/.env.local` 中设置 `OC_API_TARGET=http://127.0.0.1:9090`，然后重启前端。地址中无需追加 `/api`。

| 命令（在 `fronted` 目录执行） | 用途 |
| --- | --- |
| `pnpm add <包名>` 或 `pnpm add -D <包名>` | 添加运行或开发依赖，提交时保留 `package.json` 与 `pnpm-lock.yaml` 的变更 |
| `pnpm typecheck` | 通过 vue-tsc 严格检查 TypeScript 和 Vue 模板 |
| `pnpm test` | 验证图谱、类型与关系改名联动、映射转换、UUID 和大整数主键处理 |
| `pnpm build` | 先执行类型检查，再生成静态站点到 `fronted/dist/`，包含人员示例数据 |
| `pnpm preview` | 在 [4173 端口](http://127.0.0.1:4173/) 预览最近一次构建 |

独立部署时将 `dist/` 的内容发布到站点根目录，并配置 Web 服务器将 `/api` 原路径转发到后端。开发和预览代理只在 Vite 运行时生效。

## 七阶段功能

| 阶段 | 工作台操作 | 保存和发布规则 |
| --- | --- | --- |
| 一 · 模型与映射 | 可先定义无来源对象、未绑定属性和纯逻辑关系，再逐步选择表与列 | 对象、属性、关系有稳定 UUID。改名时保留 ID，发布只更新变化的页面及其索引、映射，历史版本可载入后重新发布 |
| 二 · 领域与知识 | 编辑领域名称、图标、颜色和标签键，维护独立知识页、负责人、Markdown 正文、同义词与引用 | 知识页独立保存草稿和发布记录。支持类与关系的继承和等价、类替代、来源和关联资产。发布校验目标类型与继承环，已发布引用会阻止目标删除 |
| 三 · 图谱与资产 | 全域视图支持自动布局、平移、缩放、图层切换、详情和关系编辑，资产视图显示表字段与标签归属 | 图谱以发布版本为准。Schema 标签由表继承，标签键匹配领域的 `tagKey`。标签只写入配置库，不改业务表 |
| 四 · 本体生成与数据映射 | 按 Schema 选表，确认对象、属性、外键和多对多关系，查看未发布关系图和新增映射 | 分析与预览不写库。保存前复核版本、表结构和生成结果，仅追加新增项。手动发布后才能在线查询 |
| 五 · 知识采集与治理 | 左侧导航、管理员登录、知识源与片段、同步监控、晋升、统一检索和可选片段图层 | 同步只维护采集记录。晋升生成草稿并保留来源快照，人工发布后成为正式知识 |
| 六 · 智能体及权限治理 | 用户与领域授权、API Token、MCP 工具测试、知识审核、反馈与审计 | 访问遵循调用者权限。业务对象只读，智能体新增知识进入草稿，正式版由人工发布 |
| 六 · 多数据源增强 | 连接测试、只读连接池、按库选表、属性与关系映射、注释同步 | 按业务键跨库合并，REST 和 MCP 共用数据源、Schema 与表授权 |
| 七 · LLM 模型管理与智能建模 | 对话与向量模型分别管理默认值、连接测试、维度校验、按需求或选表生成对象、属性与关系 | 校验后自动保存增量草稿，人工核对与发布 |
| 七 · 语义编译增强 | 选表后生成中文对象、英文编码、属性和跨表关系 | 后台任务支持画像、向量匹配、重试及载入原向导 |

逻辑关系可用 `@<UUID>` 引用其他领域已发布的对象类型。跨领域引用用于表达语义，实例遍历仍需本领域的物理关系映射。负责人为说明信息，公理文本可保存和导出，当前没有推理引擎。Markdown 预览支持标题、粗体和列表等基础格式。

## LLM 模型管理与智能建模

第七阶段提供两条建模路径。已有业务表时，可让模型建议对象、属性映射和关系。尚无业务表时，可以先描述业务需求，生成逻辑本体。**生成通过校验后自动保存为领域草稿，只有用户手动发布才更新在线版本。** 未配置 LLM 时，[规则生成](#从数据表生成本体)、手工编辑、统一检索和 MCP 服务照常可用。

### 配置模型

1. 用系统管理员账号打开「系统管理 → 模型管理 → 新增模型」，选择「对话模型」或「向量模型」。保存后类型固定。普通用户与 MCP Token 无法访问模型管理和智能建模接口。
2. 填写显示名称、服务商提供的模型标识、OpenAI 兼容 API 根地址和 API Key。地址需从 **Spring Boot 服务所在机器** 可达，例如 `http://127.0.0.1:8000/v1`。服务端自动追加接口路径。免鉴权的本地服务可用 `local` 作为占位密钥。远程地址请使用 HTTPS。
3. 向量模型可选填「期望维度」。例如本地部署的 `bge-small-zh-v1.5` 输出 512 维，可填 `512`。不确定时先留空，保存后点击「测试连接」查看实际维度。期望值只用于校验，不会修改模型输出或自动回填配置。

![新增向量模型并填写期望维度](docs/screenshots/embedding-config.png)

| 模型类型 | 测试接口 | 测试内容 |
| --- | --- | --- |
| 对话模型 | `/chat/completions` | 发送简短对话，检查回复并显示耗时 |
| 向量模型 | `/embeddings` | 发送固定测试短句，检查向量非空、数值有效，显示耗时及实际维度。维度不匹配时提示期望值和实际值 |

每类首个启用的模型自动成为该类默认模型。可按类型筛选、按名称或标识搜索，以及切换默认模型、编辑、停用或删除。修改服务地址必须重新填写密钥，地址未变时留空保留原密钥。

**智能建模只使用已启用的对话模型。** 配置向量模型后，系统不会自动向量化已有知识，也不会改变统一检索的排序或发送业务数据。

![对话与向量模型的独立默认值和连接测试](docs/screenshots/model-management.png)

**配置与升级**　Flyway V17 在 H2 和 PostgreSQL 中创建 `oc_model_profile`。配置库保存模型配置和密钥密文，列表与编辑接口均不返回密钥。模型密钥与 JDBC 数据源密钥分开管理。

| 环境变量 | 缺省行为 |
| --- | --- |
| `OC_MODEL_MASTER_KEY` | 可指定 32 个随机字节的 Base64 编码。多实例须共享同一主密钥 |
| `OC_MODEL_KEY_FILE` | 未设主密钥时，首次保存模型会生成 `./data/model.key`。请持久化该文件，与配置库分开备份。迁移时恢复原密钥 |
| `OC_MODEL_TIMEOUT_SECONDS` | 单次调用默认 90 秒，可设为 1 至 600 秒 |

### 生成、核对与发布

选中或新建业务领域，打开「本体建模 → 智能建模」，选择启用的对话模型。可只填写业务描述，也可选择最多 20 张表。使用[本地演示](#本地演示)中的 `hr.people`、`hr.contact` 和 `hr.departments` 时，可输入以下需求。

> 建立员工与部门两个对象。按人员编号合并人员主表和联系方式表，映射姓名、邮箱、部门编号，再通过部门编号建立员工到部门的所属关系。

![智能建模的业务需求、模型选择与选表范围](docs/screenshots/ai-modeling.png)

点击「生成并保存草稿」前，请核对服务地址和发送范围。工作台发送需求、领域名称、现有对象与属性及关系摘要、所选表的字段、键和相关外键元数据。表与字段注释默认关闭。生成过程不抽取业务数据行，也不发送数据库密码或知识页正文。请只选择经授权的模型服务，避免在需求和注释中包含敏感信息。

- **增量扩展**　可以新增对象、属性和关系，向已有对象补充来源表，或为现有逻辑属性绑定类型兼容的字段。保留已有名称、主键、UUID、说明和已绑定的属性映射。无法校验的草稿请先回到编辑器修正。
- **字段与关系**　模型可推断未声明物理外键的关系，支持逻辑关系、外键属性和中间表。若新属性缺少列映射，只在所选来源中有唯一的同名兼容列时按规则补全，匹配时忽略大小写与下划线。补全或存在歧义时显示提示，发布前需核对业务含义。
- **保存与回退**　服务端只接收结构化增量，检查选表范围、列、主键、类型和关系端点。调用失败、返回结构非法、校验不通过、无新增项或版本冲突时不会追加草稿。若他人已提交修改，请重新加载后再生成。已保存的结果可通过「版本记录」载入旧版本恢复，仍需手动发布。
- **发布验证**　核对关系图和右侧增量清单，点击「查看对象与映射」调整字段，进入「关系类型」核对方向。点击「检查映射」和「发布」，再到「对象浏览」查询人员及其部门。模型输出存在不确定性，结构校验无法判断所有业务语义。

![自动保存的未发布草稿、关系图和映射增量](docs/screenshots/ai-draft.png)

截图中的 `test-chat` 是演示脚本使用的本地固定响应服务，便于重复验证多表场景。工程不内置模型权重。使用实际模型时，生成的名称、关系和字段选择可能不同。

### 实现与测试

模型配置移植自 [agent-graph 的模型管理模块](https://github.com/czhcc/agent-graph/tree/f5472de432ead7d5418b9a43cad82f186fa7ac4e/backend/app/src/main/java/com/czhcc/agentgraph/app)，复用了配置实体、版本控制、密钥加密、地址校验和[前端交互](https://github.com/czhcc/agent-graph/blob/f5472de432ead7d5418b9a43cad82f186fa7ac4e/frontend/src/ModelPanel.vue)。本工程使用 [Java 21 HTTP 客户端](backend/src/main/java/io/ontologycatalog/OpenAiClient.java) 调用非流式 Chat Completions 和 Embeddings，无需启动 agent-graph。[AiModeling](backend/src/main/java/io/ontologycatalog/AiModeling.java) 负责组织上下文和校验响应，[AiDraft](backend/src/main/java/io/ontologycatalog/AiDraft.java) 合并增量，复用原有映射校验和领域草稿事务。

在已加载 `demo/init.sql` 的独立测试实例上运行以下命令。脚本会新增测试领域、账号或模型，并改变默认模型选择，请勿在生产环境运行。通过 `OC_TEST_URL` 指定服务地址，缺省为 `http://127.0.0.1:8080`。需要 Python、httpx、Playwright 与 Chromium。

```bash
python3 demo/ai.py
python3 demo/ai_browser.py
```

接口测试使用本地模拟服务，覆盖权限、密钥留空更新、停用、版本冲突、异常回复、发送范围、重复生成、草稿隔离与真实 JDBC 查询。浏览器测试从新建领域开始，覆盖模型管理、向量维度与类型隔离、选表、刷新恢复、手动发布和关系遍历。设置 `OC_SHOTS` 可保存四张工作台截图。详见[第七阶段验收记录](docs/stage-07-acceptance.md)。

## 本体 MCP 服务与权限治理

第六阶段让外部智能体按账号权限使用本体。工作台和 MCP 共用领域、页面和资产访问规则。MCP 可检索知识、查询业务对象、创建独立知识草稿和记录反馈，不执行任意 SQL，不修改业务数据，不发布知识。无需配置大模型。

![MCP 服务和工具目录](docs/screenshots/mcp-service.png)

### 创建账号并授权

1. 管理员打开「系统管理 → 用户管理」，新建用户或智能体账号，设置至少 8 位的密码。编辑账号可停用、重置密码或调整角色。为避免误操作，当前账号不能在此编辑自身。
2. 点击用户行的「配置权限」。为目标领域选择权限，勾选需要读取的数据源、Schema 或表，再选择允许调用的 MCP 工具。三个授权维度分别检查。角色限制领域授权上限，未授予领域权限的用户不能通过该领域读取对象。
3. 例如人事助手需要查询 `Person`，应授权 `hr` 领域、`hr.people` 和 `hr.contact`，并勾选对应查询工具。若需遍历项目关系，还需 `hr.members` 和 `hr.projects`。Schema 授权包含其下将来新增的表。
4. 在「API Token」生成凭证，选择用途和有效天数（1 至 365 天）。普通用户只能为自己签发，管理员可为其他启用账号签发。明文只显示一次，配置库保存摘要。撤销立即生效。修改密码、编辑或停用账号会使其已有会话和 Token 失效。仅调整授权时，下一次请求读取新权限。

| 角色 | 领域权限上限与工作范围 |
| --- | --- |
| 系统管理员 ADMIN | 所有领域、账号、资产授权、采集、智能体工具及日志。保留原工作台的直接发布入口 |
| 领域管理员 DOMAIN_MANAGER | 在获得管理权限的领域维护模型、发布、导出，分配非管理员成员的领域权限。不能给其他人分配管理级别、业务表或 MCP 工具 |
| 知识审核员 CURATOR | 查看领域草稿、退回、审核发布 |
| 知识编辑员 EDITOR | 新建、编辑自己的知识草稿并提交审核 |
| 普通用户 VIEWER | 按授权查询已发布定义、知识和业务数据 |
| 智能体账号 AGENT | 领域权限上限为编辑。外部客户端使用专属 MCP Token，按工具授权访问 |

![用户管理](docs/screenshots/users.png)

![领域、表与工具授权](docs/screenshots/permissions.png)

![API Token](docs/screenshots/tokens.png)

正式知识页的可见性由领域决定，无权限的资产链接和物理映射会隐藏。非管理员仅能检索已授权来源领域内、关联表全部可读的片段。未绑定领域的知识源由管理员管理。对象实例和关系遍历检查全部参与表，缺少任何一张表的授权时拒绝整次查询。知识正文是人工编写的自由文本，系统不会自动识别其中的敏感信息。发布前请审核正文。业务库使用一个受限的 PostgreSQL 只读连接，未实现行级权限或字段脱敏。

### 连接 MCP 客户端

将 `OC_MCP_TOKEN` 设为签发的凭证。下例使用环境变量，避免把真实凭证保存在仓库中。

```sh
curl -fsS http://127.0.0.1:8080/api/mcp/ontology \
  -H "Authorization: Bearer $OC_MCP_TOKEN" \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}'
```

端点采用无状态 Streamable HTTP，每次 POST 发送一个 JSON-RPC 2.0 请求，响应为 JSON。支持 `initialize`、`notifications/initialized`、`ping`、`tools/list` 和 `tools/call`。Bearer Token 仅用于该 MCP 端点。工作台使用登录会话与 `X-OC-Request: 1`。管理员在「工具测试」中可选用普通账号的实际权限，调用会记录身份和结果。对创建草稿与提交反馈的测试会真实写入配置库。

| 工具 | 主要参数与结果 |
| --- | --- |
| `ontology_list_domains` | 可见领域和分页标记，支持 page_size、page_token |
| `ontology_search` | search_query、max_results（1 至 10）。返回发布页面摘要、可见片段、来源、排名、版本和 partial |
| `ontology_get_asset_info` | asset_type 为 catalog、schema、table、knowledge_page。asset_id 可填 business、hr、hr.people 或页面 UUID |
| `ontology_create_page` | domain、title、content，可选链接、同义词与 request_id。只创建独立草稿，相同调用者可携带相同 UUID 重试原请求 |
| `ontology_submit_feedback` | 记录 user_question、search_query、citations、feedback、outcome |
| `ontology_get_object_type` | 按 domain、object_type 读取线上对象、映射和关系 |
| `ontology_query_objects` | 支持最多 16 个 EQ 条件，按 AND 组合。limit 默认 50、最大 200，支持 offset |
| `ontology_get_object` | 根据 object_id 查询主键，返回零条或一条业务记录 |
| `ontology_get_related_objects` | 通过 relationship 正向或反向遍历，支持外键、中间表和关系对象 |

例如查询研发部员工，以下为载入人员示例后的请求体。

```json
{
  "jsonrpc": "2.0",
  "id": 2,
  "method": "tools/call",
  "params": {
    "name": "ontology_query_objects",
    "arguments": {
      "domain": "hr",
      "object_type": "Person",
      "filters": [{"property": "deptId", "operator": "EQ", "value": "D1"}],
      "limit": 20
    }
  }
}
```

在「工具测试」表单中，领域、当前领域的对象和关系可按名称选择。切换到 JSON 模式后可核对实际传给 MCP 的编码。

![使用中文名称选择领域和对象，按编码调用 MCP](docs/screenshots/mcp-test.png)

### 审核与反馈

在「知识审核」中按创建人、标题或正文查找可见的独立知识草稿。创建者或审核人员提交后，审核员核对原发布版本、当前正文和来源。退回时必须填写意见，作者修改后可重新提交。通过后写入新发布版本并更新索引。对象、属性和关系说明仍随领域模型发布。

![知识审核](docs/screenshots/reviews.png)

「知识反馈」保存调用者主动提交的问题、引用和评价。请勿在反馈中填写凭证或敏感业务数据。「调用日志」只记录调用者、工具名、耗时和结果。「审计日志」记录管理操作和测试身份切换。各列表显示最近 200 条记录。

![知识反馈](docs/screenshots/feedback.png)

![MCP 调用日志](docs/screenshots/mcp-log.png)

![系统审计](docs/screenshots/audit.png)

### 检索与移植范围

- [OntologyTools.java](backend/src/main/java/io/ontologycatalog/OntologyTools.java) 从 [Unity Catalog 的工具定义和校验](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/main/java/io/unitycatalog/server/mcp/OntologyTools.java) 移植，适配 Jackson 3 并增加四个对象工具。[McpProtocol.java](backend/src/main/java/io/ontologycatalog/McpProtocol.java) 将上游 JSON-RPC 处理适配到 Spring MVC。[KnowledgeAccess.java](backend/src/main/java/io/ontologycatalog/KnowledgeAccess.java) 连接现有目录、检索、草稿和对象服务。
- [Access.java](backend/src/main/java/io/ontologycatalog/Access.java) 参考上游 KnowledgeReadFilter、PageFilterQuery，使用本地用户、角色和授权表。审核、反馈入库和业务数据读取属于本项目的扩展。API 不承诺完整 UC 资源名与字段兼容。
- 检索通过 SQL 分别选择页面和片段候选 ID，再加载候选内容与词项进行评分。默认每类上限 2000，使用 `OC_SEARCH_CANDIDATE_CAP` 调整（1 至 10000）。返回 `partial=true` 时已经截断，total 仅代表当前结果集，应缩小范围后重试。中文子串仍需对正文等字段做匹配。实时业务表与字段使用 PostgreSQL 元数据，独立于上述候选上限。

## 知识采集与统一检索

从左侧「知识采集」开始。**知识源**维护一份完整清单，**知识片段**随外部数据更新，**正式知识**由授权人员审核发布。领域选择器只切换建模上下文。知识源、导入、任务、片段和统一检索可跨领域使用。

### 1. 登录并准备数据

![登录工作台](docs/screenshots/login.png)

按[本地演示](#本地演示)启动服务，登录后载入并发布人员示例，保留领域编码 `hr`。在「知识源管理」新建以下三个来源，指定领域 `hr`。也可不指定领域，片段根据关联表及其 Schema 的标签匹配领域。一个片段可以属于多个领域。

| 知识源名称 | 连接器 | 操作 | 初次采集 |
| --- | --- | --- | --- |
| 人力资源管理规范 | Markdown 文档 | 上传 [personnel.md](demo/personnel.md) | 4 条 |
| 人力资源业务术语 | CSV 术语表 | 上传 [glossary.csv](demo/glossary.csv) | 4 条 |
| 业务库字段说明 | JDBC 表与字段注释 | 读取 [init.sql](demo/init.sql) 演示库 | 4 条 |
| 外部业务系统 | 外部 API | 从外部客户端提交完整清单，见下文 | 按提交内容 |

旧演示数据卷不会自动重跑初始化脚本。需要演示 PostgreSQL 注释时，可在隔离演示库中由表所有者执行 `demo/init.sql` 末尾的四条 COMMENT 语句。应用仍然只读业务库。

![知识源管理](docs/screenshots/knowledge-sources.png)

### 2. 预览和同步

点击来源行的「同步」，选择文件后点击「解析并预览」，核对标题、外部标识和关联表。预览不会写入配置库。确认后点击「开始同步」。

- Markdown 支持一次多选 UTF-8 文件，以文件名和二级标题组成外部标识。保留非空前言和代码块，识别正文中已授权的 `schema.table`。可设置原始文档根网址。重命名文件或章节会改变标识。
- CSV 必须有 `term`、`definition` 两列。可选的 `synonyms` 和 `tables` 使用英文分号分隔。一个来源中术语须唯一。文件更新时间用于识别过期内容。
- 文件由浏览器上传，每次最多 100 个文件、12 MB，服务端总文本限制 500 万字符，每条正文最多 262144 字符。未配置业务库时仍能导入纯文本知识，显式引用业务表时须有访问权限。
- PostgreSQL 连接器复用业务库只读连接，采集允许范围内的表和字段注释，不读取业务行。停用来源会阻止新同步，已采集内容继续可查。

![导入预览](docs/screenshots/knowledge-import.png)

**每次提交该来源的完整清单**。同一来源下以外部标识定位记录，按内容哈希和来源更新时间判断变化。批次分别提交，任务中断或删除保护只阻止最终清理，已成功的批次会保留。重试请重新提交完整清单。新任务会替代同一来源的旧任务，24 小时没有合并操作的任务过期。

当预计删除数量同时超过 10 条且超过该来源记录的 75% 时，任务进入删除保护。核对预览后可强制重跑。空清单或存在未解决错误时，即使强制也不会清空已有片段。删除知识源会同时移除片段、同步记录和索引，已经晋升的内容和快照仍保留。

![同步任务和逐项统计](docs/screenshots/knowledge-runs.png)

### 3. 从片段晋升到正式知识

在「知识片段」搜索“任职经历”，核对来源和关联的业务表。

![片段与来源](docs/screenshots/knowledge-snippets.png)

点击「晋升为草稿」，选择目标领域。默认新建独立知识页，也可以选择已有对象、属性或关系，将正文追加到对应的模型草稿。可在确认前修改正文。晋升记录保留当时的原文、来源名称、外部标识、链接和目标版本。

![知识晋升](docs/screenshots/knowledge-promote.png)

独立知识页通过「编辑知识页 → 发布知识页」发布。类型说明随领域模型发布。正式知识不会被后续同步改写。在详情中点击「晋升来源」核对历史快照。

### 4. 统一检索与片段图层

在「统一检索」搜索“任职经历”，可同时找到关系类型、已发布知识页和来源片段。可按领域、类型、知识源、Schema 和表筛选。已发布页面优先于采集片段。支持同义词、表名和字段名，中文通过连续子串匹配补充现有词项检索。例如“在岗人员”可以命中“在岗人员认定”。没有向量检索或语义推理。

![统一检索](docs/screenshots/unified-search.png)

在「对象类型」点击关联知识的来源表，或在「源表目录」点击「关联知识」。在领域关系图中勾选「片段」可查看最近 100 条片段与表的关联，默认关闭。单击片段可进入详情。

![领域关系图片段图层](docs/screenshots/knowledge-graph.png)

### 外部 API 同步

所有写请求都需要会话 Cookie 和请求头 `X-OC-Request: 1`。以下示例可在仓库根目录运行，使用前先通过「知识源管理」创建外部 API 来源，并将其 ID 设为环境变量 `OC_SOURCE_ID`。ID 可在「知识导入」中选择该来源查看。示例只提交一条记录，请使用独立测试来源。

```sh
PYTHONPATH=demo python3 - <<'PY'
import json, os
from urllib.request import Request
from session import login
client = login()
api = os.getenv("OC_TEST_URL", "http://127.0.0.1:8080") + "/api/knowledge"
def call(path, body=None):
    data = None if body is None else json.dumps(body).encode()
    with client.open(Request(api+path, data=data, headers={"Content-Type":"application/json"})) as r:
        return json.load(r)
source = next(s for s in call("/sources") if s["id"] == os.environ["OC_SOURCE_ID"])
path = "/sources/" + source["id"] + "/runs"
run = call(path+"?expected="+str(source["revision"]), {})
path += "/" + str(run["runId"])
items = [{"externalId":"rules/01", "title":"人员去重", "body":"按人员编号去重",
          "synonyms":["去重口径"], "tables":["hr.people"], "updated":"2026-01-01T00:00:00Z"}]
outcomes = call(path+"/merge", items)
print(outcomes)
failed = any(r["outcome"] in ("FAILED", "NOT_ATTEMPTED") for r in outcomes)
print(call(path+"/finish?abort="+str(failed).lower(), {}))
PY
```

单批 1 至 1000 条。结果按请求顺序返回 CREATED、REPLACED、UNCHANGED、STALE、FAILED 或 NOT_ATTEMPTED。时间预算默认为 8 秒，未处理的项可在同一任务重发，修复错误时沿用外部标识。所有批次处理完成后调用 finish。可通过 `oc.sync.merge-budget` 和 `oc.sync.fail-safe-share` 设置时间预算和删除保护比例。

## 本体语义编译

选择业务表后，可以让对话模型生成中文名称、英文编码和说明，再通过向量相似度与数据库证据核对候选关系。使用现有的 Spring Boot 服务即可，无需部署 NVIDIA 的 Python 服务或安装 pgvector。

| 入口 | 适合的任务 | 保存方式 |
| --- | --- | --- |
| 本体生成 → 分析元数据 | 按键、字段类型和命名规则推导，不调用模型 | 在向导中预览后保存 |
| 本体生成 → 语义编译 | 从已选表中提取业务对象、属性、关系和多表映射 | 先保存独立任务，再载入向导核对并保存 |
| 智能建模 | 从自然语言需求出发，可选业务表 | 通过校验后自动保存领域草稿 |

三种方式都由用户手动发布。**编译完成不会修改当前领域的草稿或在线版本。**

### 从选表到发布

1. 管理员在[模型管理](#配置模型)启用对话模型，可选配支持批量输入的向量模型。在已保存的领域中打开「本体生成」，选择一张或多张表。每次最多 50 张表、合计 1500 列。表较多时建议按业务主题分批编译。
2. 点击「语义编译」，核对模型和数据发送范围。可以输入业务背景，如“人事系统中人员主表与联系方式共用人员编号，人员通过部门编号归属部门”。没有向量模型时可使用规则与对话模型。
3. 点击「开始编译」。可选择「后台运行」，之后从该领域的「编译任务」重新打开。正在执行的任务可取消，失败后可重试未完成表。任务页展示最近 20 次记录、各表进度、调用耗时、服务商返回的用量及失败原因。
4. 点击「载入生成方案」，核对对象、属性与关系。重点检查合并来源、目标键、同名对象、样本覆盖不足的关联。相似度仅用于排序。缺少可靠物理依据的关联需人工确认。
5. 「校验并预览」后点击「保存生成草稿」，确认关系图、实际字段和增量内容，再手动发布。编译基线或表结构变化时需要重新编译，向导内尚未保存的修改不会写回任务。

![保留分析元数据并增加语义编译](docs/screenshots/semantic-tables.png)

![选择对话模型、向量模型和画像授权](docs/screenshots/semantic-config.png)

![真实模型的编译任务与字段画像](docs/screenshots/semantic-job.png)

### 从表结构到对象映射

[语义编译器](backend/src/main/java/io/ontologycatalog/SemanticCompiler.java) 和[证据处理](backend/src/main/java/io/ontologycatalog/SemanticEvidence.java) 参考 [NVIDIA Auto Ontology 的语义编译实现](https://github.com/NVIDIA/auto-ontology/tree/6a8cc681595ec02067079c06321052830f6cf6ab/auto_ontology/semantic)，在 Java 中实现单表提取与跨表复核。[方案生成](backend/src/main/java/io/ontologycatalog/SemanticPlans.java) 将结果适配为与原规则向导共用的 Plan。

- 每批最多处理 40 列。模型输出的物理列按原名匹配，缺列时再请求一次。名称要求包含中文，对象编码采用英文 PascalCase，属性和关系使用 lowerCamelCase。最终列类型、物理键和可选来源由服务器确定。
- 对名称和可选注释计算向量，在内存中按余弦相似度选出已有对象、属性及类型兼容的目标键。向量只在本次任务内复用。已有物理映射按表和字段识别，保留人工名称及编码。
- 已声明外键优先。对仍有歧义的引用字段，结合提取出的对象语义、候选键和样本重合情况复核。模型建议与规则冲突、短整数编号偶然重合、缺少样本或样本不能完全匹配时，不自动勾选推断的外键。
- 扩展表可建议合并到同一对象。两个端点的纯关联表可生成中间表映射，拥有独立键的业务记录可生成关系对象。**编号类型相同不能证明业务身份相同**，合并前请核对键的业务含义。

![六表演示中的多表合并、关系对象和中间表](docs/screenshots/semantic-objects.png)

![人员的中文属性、英文编码、标题属性和物理字段](docs/screenshots/semantic-fields.png)

![六表演示中的候选关系与样本匹配依据](docs/screenshots/semantic-relations.png)

![本地千问与 BGE 编译人员和部门后的预览](docs/screenshots/semantic-real.png)

两表截图来自本地真实模型。六表截图使用可重复的固定模型响应，数据库、任务、向导、草稿和查询均走实际服务。见[20 项验收记录](docs/stage-07-semantic-acceptance.md)。

### 无主键表与数据使用边界

独立对象及合并来源需要受支持的非空单列唯一键，适用的唯一约束也可以。缺少可用键或只有复合主键时，可生成「仅逻辑对象」，用 objectId 表示逻辑标识，保留属性定义，不绑定物理行。纯关联中间表可以没有独立键。样本唯一率达到 95% 只作为候选提示，不能代替数据库约束。

默认读取元数据。业务背景、所选表和字段标识会送入对话模型。匹配已有本体时可使用已有名称与编码，选用向量模型会对相应元数据文本进行向量化。表和字段注释、只读画像及枚举样例须分别开启。画像每表最多读取 1000 行，向对话模型提供非空数、去重数等统计。额外授权后，限低基数状态、类别等枚举列，每列最多发送三个短文本。请先确认注释、背景和枚举值可发送至指定模型。系统不持久化采样行，不执行模型生成的 SQL。

Flyway V19 在 H2 和 PostgreSQL 配置库增加 oc_semantic_job。任务按管理员及领域隔离，持久化选项、元数据快照、统计、候选、模型版本、异常和生成方案。正常停机后未完成任务可手动重试，异常退出后在访问任务时检查 15 分钟心跳超时。重试会复用已提取的对象，重新计算画像、向量和跨表证据。模型配置已变化时应新建任务。

## 从数据表生成本体

按[本地演示](#本地演示)启动数据库与服务。选择「新建领域」，填写名称「人事档案」和一个未使用的编码，例如 `workforce`，点击「开始建模」后进入「本体生成」。这条路径不需要载入人员示例。已有领域如有未保存的编辑，请先保存草稿。

**1. 选择数据表**

选择 `hr` 下的六张表，点击「分析元数据」。可按数据源、Schema 和表名筛选，点击「查看结构」检查字段、注释、索引和外键。业务账号必须具备 Schema 的 USAGE 和表的 SELECT 权限。

![选择六张业务表及可用键](docs/screenshots/generate-tables.png)

**2. 确认对象和多表来源**

在演示数据中，人员编号和联系方式的用户编号指向同一人。将 `hr.contact` 的用途切换成「合并来源」，选择 `hr.people`，再按下表核对其余用途。键类型相同只能作为提示，合并前需要确认两列使用同一套业务编号。

| 来源 | 用途 | 对象或关系 | 键或端点 |
| --- | --- | --- | --- |
| hr.people | 独立对象 | 人员 · Person | person_id |
| hr.contact | 合并来源 | 人员 · Person | user_id |
| hr.departments | 独立对象 | 部门 · Department | code |
| hr.projects | 独立对象 | 项目 · Project | code |
| hr.members | 中间表 | 人员参与项目 | person_id、project_id |
| hr.employment | 关系对象 | 任职记录 · Employment | id 标识每次任职，person_id、dept_id 连接两端 |

![确认表用途、对象名称和合并目标](docs/screenshots/generate-objects.png)

**3. 选择属性**

逐表确认属性名称和属性编码。例如将 `hr.people.full_name` 映射到「姓名」，属性编码填 `name`。表和普通属性的注释可作为说明。对象键要求受支持的非空单列唯一键，部分唯一索引不能作为对象键。无法映射的字段会跳过。

![确认数据库字段、类型和本体属性](docs/screenshots/generate-columns.png)

**4. 确认关系**

可匹配目标键的单列物理外键优先。没有约束时，按 `*_id`、表名单数与键类型推断，缩写如 `dept_id` 的置信度更低。同名目标有歧义时需手工指定。复合外键不会被自动拆成多个关系。

演示表没有声明物理外键。核实候选后点击「采纳可用建议」，也可以逐项勾选。为了使用下文的查询示例，将三个外键关系和两条多对多关系的正反向编码 调整如下。

| 关系名称 | 映射 | 正向编码 | 反向编码 |
| --- | --- | --- | --- |
| 任职人员 | Employment.personId → Person | employee | jobs |
| 任职部门 | Employment.deptId → Department | employer | positions |
| 当前部门 | Person.deptId → Department | department | employees |
| 任职经历 | Person → Employment → Department | jobHistory | previousEmployees |
| 参与项目 | Person → hr.members → Project | projects | members |

![核对推断依据、端点、正向与反向编码](docs/screenshots/generate-links.png)

**5. 预览、保存和发布**

点击「校验并预览」。保留全部受支持字段时，应看到 **4 个对象类型、9 个非主键属性、5 条关系**。点击图中对象核对实际来源，再点击「保存生成草稿」。回到编辑器检查并发布，进入「对象浏览」验证 P4 和 P1 的关联记录。

![生成前查看本体关系图和增量明细](docs/screenshots/generate-preview.png)

重新生成时按来源表、列和关系端点匹配，沿用已保存的名称、映射与说明。未选中的已映射表也能作为关系目标，本次不会补入它们的字段。新增字段可以选择补入，未勾选的字段下次仍会作为候选。无新增项时不创建版本。改列名、删表或键变化需要人工处理，生成器不会自动迁移或删除已有映射。向导内的选择只在当前页面暂存，退出前请先保存草稿。

## 工作台截图

以下画面来自 Vue 3 工作台与真实 PostgreSQL 演示库的 `hr` 领域。左侧导航切换工作区，顶部操作栏用于检查映射、保存草稿、发布模型与恢复历史版本。可先看[启动步骤](#本地演示)，也可以直接查看[完整映射定义](fronted/src/example.json)。

### 领域关系图

全域视图展示已发布的对象、关系、知识页面和物理映射。点击关系标签可查看详情并进入编辑，方向键平移，加减键缩放，按 `0` 复位。

![人力资源领域全域视图和对象详情](docs/screenshots/overview.png)

切换「对象视角」，选择「人员」，左侧显示人员的两个来源键和属性字段，右侧列出所有相邻关系。点击「项目」，就能从项目反向查看成员关系。右上角可下载已发布模型的 Turtle 文件。

![领域关系图中，人员通过外键、中间表和关系对象连接部门、项目与任职记录](docs/screenshots/domain-graph.png)

### 领域、知识页面和资产归属

在「领域设置」中指定标签键 `hr`，点击顶部「发布」，再到「源表目录」给同名 Schema 添加该键。该 Schema 下的表会显示继承的领域归属。

![人力资源领域的显示设置与标签键](docs/screenshots/domain-settings.png)

![业务表字段和资产标签归属](docs/screenshots/assets.png)

将「在岗人员统计口径」作为独立知识页面维护。修改统计口径时可单独审阅历史、保存草稿和发布，无需重新发布整个对象模型。

![知识页面的负责人、正文和同义词](docs/screenshots/knowledge.png)

### 对象和字段映射

在「对象类型」中选择「人员」。将 `hr.people.person_id` 和 `hr.contact.user_id` 映射为同一个 `personId`，分别从两张表读取姓名和邮箱。

![人员对象的主键、数据源及属性映射](docs/screenshots/object-mapping.png)

### 关系定义

在「关系类型」中选择「任职经历」。通过关系对象 `Employment` 的两条外键关系 `employee` 和 `employer` 连接人员和部门。

![任职经历的正反向编码、对象端点和外键关系配置](docs/screenshots/link-mapping.png)

### 实例和关联查询

进入「对象浏览」。P3 缺少联系方式，P4 只出现在联系方式表中，两人都保留在结果中。

![两张表按同一对象键合并后的四位人员](docs/screenshots/people.png)

点击 P1 一行中的「任职经历」（正向编码 `jobHistory`），查看同一人员在研发部的两次任职。每条记录保留独立的任职编号、职位和日期。

![P1 在同一部门的两段任职经历](docs/screenshots/job-history.png)

## 工程结构

| 路径 | 内容 |
| --- | --- |
| [backend](backend/) | Spring Boot 服务、REST 接口、JDBC 映射、Flyway 迁移及 Java 测试 |
| [fronted/src](fronted/src/) | Vue 单文件组件、TypeScript 模块、样式和示例模型 |
| [fronted/test](fronted/test/) | 模型编辑、API 响应解析与领域图测试 |
| [demo](demo/) | PostgreSQL 初始化脚本和 HTTP 集成测试 |
| [docs/screenshots](docs/screenshots/) | README 使用的工作台实机截图 |

根目录 [pom.xml](pom.xml) 管理 Spring Boot 版本并聚合后端模块。[backend/pom.xml](backend/pom.xml) 在资源复制前执行 `pnpm install --frozen-lockfile` 和 `pnpm build`，将 `fronted/dist` 打包到 JAR 的 `static` 目录，同时保留独立的 [example.json](fronted/src/example.json) 示例下载地址 `/example.json`。生产打包请使用 `mvn clean verify`，避免旧静态资源残留。

| 前端模块 | 职责 |
| --- | --- |
| [App.vue](fronted/src/App.vue)、[workspace.ts](fronted/src/workspace.ts) | 切换领域、自动保存模型草稿、JSON 编辑、版本管理及手动发布 |
| [ModelEditor.vue](fronted/src/ModelEditor.vue)、[model.ts](fronted/src/model.ts) | 对象、属性与关系定义，物理映射及改名联动 |
| [ModelPanel.vue](fronted/src/ModelPanel.vue)、[AiWorkbench.vue](fronted/src/AiWorkbench.vue) | 模型配置、连接测试、智能建模、草稿预览 |
| [Generator.vue](fronted/src/Generator.vue)、[generation.ts](fronted/src/generation.ts)、[GenerationPreview.vue](fronted/src/GenerationPreview.vue) | 选表与映射确认、候选过滤、增量和关系图预览 |
| [Browse.vue](fronted/src/Browse.vue)、[api.ts](fronted/src/api.ts) | 实例过滤、分页、正反向关系遍历及请求处理 |
| [CatalogPanel.vue](fronted/src/CatalogPanel.vue) | 源表目录、标签和领域设置 |
| [Collection.vue](fronted/src/Collection.vue)、[Discovery.vue](fronted/src/Discovery.vue)、[Origins.vue](fronted/src/Origins.vue) | 来源与同步、导入预览、片段晋升、统一检索和来源快照 |
| [Pages.vue](fronted/src/Pages.vue)、[NotesDialog.vue](fronted/src/NotesDialog.vue) | 知识页面、历史版本、语义引用和公理 |
| [Graph.vue](fronted/src/Graph.vue) | 全域图谱、对象视角、编辑跳转及 Turtle 下载 |

## 本地演示

除[快速启动](#快速启动)所列工具外，还需带 Compose v2 的 Docker。先停掉占用 8080 端口的本地实例，在仓库根目录执行以下命令。Compose 仅启动 PostgreSQL 16，映射到本机端口 55432。首次初始化空数据卷时，[初始化脚本](demo/init.sql) 创建两个库、演示账号和六张业务表。演示口令仅供隔离的本机环境使用。

```sh
docker compose up -d --wait
mvn clean verify
java -jar backend/target/ontologycatalog-0.1.0-SNAPSHOT.jar --spring.profiles.active=demo
```

服务启动后可直接[从数据表生成本体](#从数据表生成本体)，或按以下步骤使用内置示例。若改用 **H2 配置库** 运行同一套业务数据，保持 PostgreSQL 容器运行，将上面的 Java 启动命令换成以下命令，确保当前环境未覆盖 `OC_META_*`。

```sh
OC_SOURCE_URL=jdbc:postgresql://127.0.0.1:55432/business OC_SOURCE_USER=oc_reader \
OC_SOURCE_PASSWORD=demo-read OC_SCHEMAS=hr \
java -jar backend/target/ontologycatalog-0.1.0-SNAPSHOT.jar --spring.profiles.active=local
```

1. 打开 [本体工作台](http://127.0.0.1:8080/)，登录后首次使用选择「载入人员示例」→「开始建模」。
2. 查看 Person 的两张来源表，点击「检查映射」和「发布」。保存草稿不会改变在线版本。
3. 进入「对象浏览」。Person 有四个对象，其中 P4 仅有联系方式。查看 P1 的项目与任职经历，可看到两个项目，以及同一部门的两次任职。
4. 在统一检索中输入 `full_name` 找到「姓名」属性。历史版本可加载到编辑器，重新发布会生成新版本。

也可以用 API 在**尚未创建 hr 领域**的环境直接发布[同一份模型](fronted/src/example.json)。

```sh
COOKIE=$(mktemp)
trap 'rm -f "$COOKIE"' EXIT
curl -fsS -c "$COOKIE" -H 'Content-Type: application/json' -H 'X-OC-Request: 1' \
  -d '{"username":"admin","password":"123456"}' http://127.0.0.1:8080/api/session
curl -fsS -b "$COOKIE" -H 'X-OC-Request: 1' -X PUT 'http://127.0.0.1:8080/api/domains/hr?expected=0&publish=true' \
  -H 'Content-Type: application/json' --data-binary @fronted/src/example.json
curl -fsS -b "$COOKIE" 'http://127.0.0.1:8080/api/domains/hr/objects/Person?property=personId&value=P1'
curl -fsS -b "$COOKIE" 'http://127.0.0.1:8080/api/domains/hr/objects/Person/links/jobHistory?id=P1'
curl -fsS -b "$COOKIE" 'http://127.0.0.1:8080/api/domains/hr/objects/Department/links/employees?id=D1'
```

### 验证

- `mvn clean verify` 运行 Java 测试，覆盖映射校验、H2 迁移、版本并发、引用保护与事务回滚，并打包工作台。
- `pnpm --dir fronted test` 在仓库根目录运行前端测试。
- `python3 demo/workspace.py` 对运行中的服务验证逻辑模型、跨领域引用、知识页面与删除保护。无需业务库，成功后清理测试领域。
- `python3 demo/autosave_browser.py` 使用 Playwright 与 Chromium 验证新增和修改对象、属性、关系，覆盖注销重登、切换领域、保存期间继续输入和发布、保存失败重试、版本冲突和在线版本隔离。可用 H2 或 PostgreSQL 配置库，无需业务表。在独立测试实例中运行，会创建两个随机编码的领域。
- `python3 demo/names_browser.py` 在已发布「人力资源」（`hr`）示例的独立演示实例中执行。使用 Playwright 与 Chromium，检查中文名称、无效及重复编码、保存失败后保留输入、新建后注销再登录、发布后改名、稳定 ID、属性筛选、双向关系查询和旧领域补名。会新增两个带随机后缀的测试领域。
- `python3 demo/generation.py` 使用六张演示表，检查候选生成、预览隔离、冲突、手工命名保留、增量重跑和实际关系查询。成功后清理临时领域。
- `python3 demo/knowledge.py` 验证知识源、解析、同步、删除保护、晋升、检索、来源快照和清理。使用独立的演示实例，需包含上述表和字段注释。
- `python3 demo/browser.py` 在已发布 `hr` 领域且没有同名测试来源或页面的演示实例执行浏览器验收。需要 Python Playwright 与 Chromium。可指定 `OC_CHROMIUM` 可执行路径和已有的截图目录 `OC_SHOTS`。保留示例来源、片段及发布记录。
- 第六阶段在独立演示库中运行 `python3 demo/governance.py` 和 `python3 demo/search_limit.py`，需 Python 3.12、httpx 与 MCP Python SDK 1.x。前置条件为已发布的 hr 人员示例、在岗人员统计口径页面及同义词 active。另在无同名账号的演示库中运行 `python3 demo/governance_browser.py`，需要 Playwright 和 Chromium。脚本会创建测试用户、凭证、审核和业务示例记录，请勿在生产库执行。详见[第六阶段 28 项验收记录](docs/stage-06-acceptance.md)。
- 详见[第五阶段 22 项验收记录](docs/stage-05-acceptance.md)。
- 各脚本读取 `OC_ADMIN_USER`、`OC_ADMIN_PASSWORD`，默认请求 `http://127.0.0.1:8080`，可用 `OC_TEST_URL` 指定服务地址。

启动演示服务后，在另一个终端运行 `python3 demo/check.py` 做 HTTP 集成验证，使用 Python 3 标准库。每次验证在元数据库中保留一个随机命名的 `verify-*` 领域，检查草稿隔离、并发冲突、历史恢复、检索更新、错误映射、过滤、分页和三种双向关系。结束后停止 Java 进程并用 `docker compose down` 停止数据库，数据卷会保留。

## 接入已有 PostgreSQL 表

若使用 H2 配置库，可直接在界面新增连接，或设置下文的默认业务连接和 Schema，跳过 `OC_META_*` 变量。若使用 PostgreSQL 配置库，准备独立的空元数据库，允许元数据账号在其中建表和读写。Flyway 在该库运行本项目的迁移，**请勿把元数据库连接指向业务库或已部署的 Unity Catalog 元数据库**。业务连接使用独立的只读账号，只授予所需库的 CONNECT、所需 schema 的 USAGE 和目标表的 SELECT。两个库可以位于不同的服务器。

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
| 普通属性 | `name ← hr.people.full_name`、`email ← hr.contact.email` | 每个属性最多绑定一个物理来源，未绑定属性不参与 SQL 查询 |
| LOGICAL | 员工 → 上级 | 仅用于建模和导出，不执行 SQL |
| FOREIGN_KEY | Person.deptId → Department.code | 按属性与目标键相等连接。支持多对一和一对一，后者要求引用列非空且唯一。反向编码 employees |
| JOIN_TABLE | `hr.members(person_id, project_id)` | 两列分别连接 Person 和 Project，同一对端点去重。反向名 members |
| OBJECT_BACKED | Employment 通过 employee 和 employer 连接 Person 与 Department | 每次任职独立返回，结果的 `$edge` 含任职编号、岗位和日期。反向名 previousEmployees |

一个业务连接可跨多个 schema。支持普通表和分区表。对象键须为非空、单列唯一键，支持标准化后的 int2、int4、int8、uuid、text 和 varchar，同一对象各来源的键及相应外键类型须一致。映射可以使用没有物理外键约束的字段，不会创建约束或补齐缺失的关联行。尚不支持视图、复合键、写回动作和物化对象索引。大表请根据实际查询计划评估连接与排序开销。

## 存储与代码

- [V5](backend/src/main/resources/db/migration/V5__knowledge_sync.sql) 和 [V6](backend/src/main/resources/db/migration/V6__snippets.sql) 改编自 Unity Catalog ontology 的 V45 至 V54 相关建表脚本。[SyncRepository](backend/src/main/java/io/ontologycatalog/SyncRepository.java) 参考[上游同步事务和状态语义](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/main/java/io/unitycatalog/server/persist/knowledge/SyncRepository.java)，使用 Spring 事务和按来源加锁。空清单和失败记录提供额外的清理保护。
- [Connectors](backend/src/main/java/io/ontologycatalog/Connectors.java) 在 Java 中改写[上游 Markdown 和 CSV 解析规则](https://github.com/unitycatalog/unitycatalog/tree/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/ai/knowledge/src/unitycatalog/knowledge/connectors)，使用浏览器上传文件，按需采集 PostgreSQL 注释。[Promotion](backend/src/main/java/io/ontologycatalog/Promotion.java) 将片段和晋升快照放在同一草稿保存事务中。[KnowledgeSearch](backend/src/main/java/io/ontologycatalog/KnowledgeSearch.java) 复用现有分词和排序，合并已发布页面、片段与实时资产。数据库先筛选页面与片段的候选 ID，应用在限定范围内评分排序。


- [OntologyDerivation](backend/src/main/java/io/ontologycatalog/OntologyDerivation.java) 将 Unity Catalog 的 [derive_ontology.py](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/ai/knowledge/src/unitycatalog/knowledge/generators/derive_ontology.py) 中的单数化、命名和引用推导规则移植到 Java。[GenerationMetadata](backend/src/main/java/io/ontologycatalog/GenerationMetadata.java) 读取 PostgreSQL 目录，[GenerationDraft](backend/src/main/java/io/ontologycatalog/GenerationDraft.java) 在副本上组装多来源、关联表和关系对象映射，复用已有校验、草稿和发布流程。生成无需 Python 服务、LLM 或额外配置表。
- [Catalog](backend/src/main/java/io/ontologycatalog/Catalog.java) 将每次保存的完整模型追加到 `oc_revision`。配置库事务锁行与 `expected` 版本号防止并发覆盖。恢复旧模型不回滚业务表的数据。
- [PageProjection](backend/src/main/java/io/ontologycatalog/PageProjection.java) 在发布事务内更新 `uc_domains`、`uc_pages`、`uc_page_asset_links` 和检索词，额外以 `oc_object_key`、`oc_source_key`、`oc_link_mapping` 保存映射。实例查询按领域与 API 名定位对象。
- [Identities](backend/src/main/java/io/ontologycatalog/Identities.java) 维护稳定标识与旧版兼容。[Workspace](backend/src/main/java/io/ontologycatalog/Workspace.java) 管理独立页面版本、领域删除和资产标签。[KnowledgeRules](backend/src/main/java/io/ontologycatalog/KnowledgeRules.java) 和 [TagKeys](backend/src/main/java/io/ontologycatalog/TagKeys.java) 移植并调整了上游领域校验、同义词规范化、页面引用和标签键规则。
- [BusinessAdapter](backend/src/main/java/io/ontologycatalog/BusinessAdapter.java) 定义业务库连接、元数据和查询接口。[PostgresAdapter](backend/src/main/java/io/ontologycatalog/PostgresAdapter.java) 实现 PostgreSQL 只读访问。[DataSources](backend/src/main/java/io/ontologycatalog/DataSources.java) 管理配置生命周期，[FederatedQueries](backend/src/main/java/io/ontologycatalog/FederatedQueries.java) 负责跨库合并和关系查询。[JdbcDrivers](backend/src/main/java/io/ontologycatalog/JdbcDrivers.java) 管理下拉选项和地址校验，[JdbcReader](backend/src/main/java/io/ontologycatalog/JdbcReader.java) 和 [JdbcMetadata](backend/src/main/java/io/ontologycatalog/JdbcMetadata.java) 提供通用连接池和元数据访问。
- [MappingValidator](backend/src/main/java/io/ontologycatalog/MappingValidator.java) 校验模型与业务表结构。[ObjectQueries](backend/src/main/java/io/ontologycatalog/ObjectQueries.java) 按最新已发布快照生成只读 SQL，分别处理标识符引用和值参数绑定。每次查询返回使用的模型版本。
- [数据库迁移](backend/src/main/resources/db/migration) 为本工程独立编号。移植改写了上游 DomainDAO、PageDAO、PageAssetLinkDAO、KnowledgeTermDAO、页面名称约束、分词、关键词排序及页面索引逻辑，保留 [LICENSE](LICENSE) 和上游 [NOTICE](NOTICE)。本项目只移植本体相关部分，不提供完整 Unity Catalog 服务或 Palantir API 兼容层。

### 领域图与本体导出

- [domainGraph.ts](fronted/src/domainGraph.ts) 改写自 Unity Catalog 的 [domainGraph.ts](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/ui-new/web/src/lib/domainGraph.ts)。保留表节点去重、属性归属、映射与有向关系构建，使用已发布的模型快照作为输入。[ucLayout.ts](fronted/src/ucLayout.ts) 移植上游环形布局、节点半径和视口换算逻辑，[network.ts](fronted/src/network.ts) 负责 SVG 全域视图与交互。对象视角可查看一跳邻居。
- [KnowledgeTurtle.java](backend/src/main/java/io/ontologycatalog/KnowledgeTurtle.java) 移植自上游 [KnowledgeTurtle](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/main/java/io/unitycatalog/server/service/knowledge/KnowledgeTurtle.java)。使用 OWL 表达对象类型、属性和关系，使用 `uc:` 记录表与列的映射，使用本项目的 `oc:` 补充主键和关系规则。导出仅包含已发布的本体定义和映射元数据，不含业务行或未发布的草稿。

```sh
curl -fsS -b "$COOKIE" http://127.0.0.1:8080/api/domains/hr/export.ttl -o hr.ttl
```

## REST 接口

以下工作台接口路径前缀为 `/api`。MCP 的 Bearer 调用见上文。先调用 `POST /api/session` 获取会话 Cookie，所有写操作（包括登录）需发送 `X-OC-Request: 1`，登录示例见[本地演示](#本地演示)。模型请求体见 [example.json](fronted/src/example.json)。

| 方法与路径 | 用途 |
| --- | --- |
| GET、POST、DELETE /session | 当前会话、用户名密码登录、退出。30 分钟无操作后过期 |
| GET、POST /models | 列出或创建模型。写入 name、modelName、baseUrl、apiKey、enabled、preferred 和 modelType（CHAT 或 EMBEDDING，省略默认 CHAT）。仅向量模型可填正整数 dimensions |
| POST /models/{id} | 编辑模型或更改启用、默认状态，附带 expectedVersion |
| POST /models/{id}/test | 成功返回 elapsedMs，向量模型另返回实际 dimensions，不返回向量内容 |
| POST /models/{id}/delete | 按 expectedVersion 删除配置及密钥，不影响本体版本 |
| POST /domains/{domain}/generation/ai-draft?expected=N | 传 modelId、modelVersion、instruction、tables、includeComments，返回 snapshot、changes、warnings、modelName。省略 modelId 时使用默认模型。无自动发布选项 |
| GET、POST /governance/users | 用户列表、创建或编辑账号 |
| POST /governance/password | 修改当前用户密码，需重新登录 |
| GET、PUT /governance/grants/{name} | 领域、资产、工具授权 |
| GET、PUT /governance/members/{domain} | 领域管理员查看成员及调整指定用户领域权限 |
| GET、POST /governance/tokens | 列出凭证元数据或签发一次性可见的凭证 |
| DELETE /governance/tokens/{id} | 撤销指定 Token |
| GET /governance/logs/{kind} | 管理员查询 calls、audit、feedback |
| GET /reviews | 本人及可审核的草稿与审核记录 |
| POST /reviews/{id} | 传入 domain、revision、action 和 comment，操作为 SUBMITTED、RETURNED 或 PUBLISHED |
| POST /mcp/ontology | MCP JSON-RPC 请求 |
| GET、POST /knowledge/sources | 来源列表和新建。必填 name、kind、enabled |
| PUT、DELETE /knowledge/sources/{id} | 更新携带 revision，删除使用 expected 参数 |
| POST /knowledge/sources/{id}/preview | 文件数组。每项含 name、text 和可选的 updated 时间，注释采集传空数组 |
| POST /knowledge/sources/{id}/runs?expected=N | 以来源版本 N 启动同步 |
| POST /knowledge/sources/{id}/runs/{runId}/merge | 提交片段数组，返回每条记录的处理结果 |
| POST /knowledge/sources/{id}/runs/{runId}/finish | 完成清理。abort=true 仅停止。确认超阈值删除时重新启动任务并传 force=true |
| GET /knowledge/runs、/knowledge/runs/{id}/errors | 任务记录和明细，错误查询使用任务 UUID |
| GET /knowledge/search | q、type、source、domain、schema、table、offset、limit，单次最多 500 条 |
| GET /knowledge/snippets/{id} | 片段详情 |
| POST /knowledge/snippets/{id}/promote | 携带 domain，可指定 title 和 body。追加到模型时需 target 和模型版本 expected |
| GET /knowledge/origins/{id} | 按目标页面或模型元素的 UUID 查看晋升快照 |
| GET /data-sources/types | 管理员读取数据库类型、驱动类、URL 模板和驱动安装状态 |
| GET /data-sources | 管理员查看连接配置、状态和可读表数，不含密码 |
| POST /data-sources/test | 测试指定配置，返回可访问 Schema 与已选范围的表数 |
| POST /data-sources | 新增连接，核心字段为 `databaseType`、`driverClassName`、`jdbcUrl`、`username`、`password`、`schemas`。完整字段见 [multisource.py](demo/multisource.py) 的 db，初始 revision 为 0 |
| PUT /data-sources/{code} | 提交完整配置和当前 revision，enabled 控制启停，版本冲突返回 409 |
| DELETE /data-sources/{code}?expected=N | 校验依赖与版本后删除 |
| GET /generation/tables?source=payroll | 仅检查指定业务连接，省略 source 时汇总可用连接 |
| GET /generation/tables | 读取可见表、列、注释、键、索引和外键 |
| POST /domains/{domain}/generation/analyze?expected=N | 传入表名数组，如 `["hr.people","hr.departments"]`，返回可编辑候选数组。新领域 N 为 0 |
| POST /domains/{domain}/generation/semantic?expected=N | 提交已保存领域的编译任务，指定 tables、chat、embedding、instruction、comments、profiling、examples、limit、merge、relations、matchExisting |
| GET /domains/{domain}/generation/semantic | 当前用户的编译任务历史 |
| GET /domains/{domain}/generation/semantic/{id} | 查询进度、统计、失败原因与生成方案 |
| POST /domains/{domain}/generation/semantic/{id}/cancel 或 /retry | 取消或重试未完成表 |
| POST /domains/{domain}/generation/preview?expected=N | 传入 `{"plans":[…]}`，载入语义任务时同时传 semanticJob，返回模型、增量、警告及预览令牌 |
| POST /domains/{domain}/generation/draft?expected=N | 提交同一组 plans 和上一步的 token，重新计算并保存草稿。版本冲突返回 409，结果变化需要重新预览 |
| GET /tables | 读取允许映射的业务表字段 |
| GET /domains | 列出领域、最新版本与已发布版本 |
| POST /validate | 检查模型结构和物理映射，不保存。发布时另行校验引用与标识 |
| PUT /domains/{domain}?expected=0&publish=true | 新建并发布。更新时传最新保存版本，省略 publish 默认为草稿，冲突返回 409 |
| GET /domains/{domain} | 默认取最近保存的版本，可用 live=true 取在线模型，或 revision=N 取指定版本 |
| GET /domains/{domain}/export.ttl | 下载最新已发布版本的 Turtle 本体定义，无已发布版本时返回 404 |
| GET /domains/{domain}/history | 查看保存记录 |
| GET /domains/{domain}/search?q=full_name | 检索已发布的本体定义 |
| DELETE /domains/{domain}?expected=N | 非空领域需加 `force=true`，仍需先移除独立知识页和外部已发布引用 |
| GET /targets | 列出可引用的已发布目标 |
| GET /domains/{domain}/pages | 独立知识页，传 `live=true` 仅读取已发布版本 |
| PUT /domains/{domain}/pages?expected=0&publish=true | 新建知识页，更新时携带页面 ID 与该页最新版本号。省略 publish 保存草稿 |
| GET /domains/{domain}/pages/{id}/history | 查看该知识页的版本历史 |
| DELETE /domains/{domain}/pages/{id}?expected=N | 删除未被引用的知识页 |
| GET /assets | 查看字段、标签与领域归属 |
| GET、PUT /tags | 读取或设置标签，写入示例 `{"asset":"hr.people","key":"hr","value":"人员"}` |
| DELETE /tags?asset=hr&key=hr | 移除 Schema 上的标签 |
| GET /domains/{domain}/objects/{type} | 查询实例，可传 property 和 value 进行文本等值过滤 |
| GET /domains/{domain}/objects/{type}/links/{name}?id=P1 | 按正向或反向关系编码查询相邻对象 |

实例和关系查询支持 `limit`（默认 50，最大 200）和 `offset`（默认 0）。
