# Ontology Catalog

可从 PostgreSQL 表[自动生成本体草稿](#从数据表生成本体)，也可以先定义领域、对象、属性、关系和知识页面，再按需绑定业务表进行实时查询。默认使用本地文件型 H2 保存配置，无需安装数据库即可建模。后端采用 Java 21、Spring Boot 4.0.6、Maven、Spring Data JPA、JDBC 和 Flyway。前端采用 **Vue 3、TypeScript、Element Plus**，支持 [pnpm 与 Vite 独立开发](#前端独立开发)，也可随 Spring Boot 单 JAR 运行。

本项目从 [Unity Catalog 的 ontology 分支](https://github.com/unitycatalog/unitycatalog/tree/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf) 移植本体相关代码，借鉴 Palantir Foundry 的对象类型、多数据源属性映射和关系类型概念。支持[知识采集与统一检索](#知识采集与统一检索)，可从 Markdown、CSV、PostgreSQL 注释和外部 API 获取知识，审核后发布。

**默认登录为 `admin` / `123456`**。本地单管理员模式。启动前可通过环境变量 `OC_ADMIN_USER`、`OC_ADMIN_PASSWORD` 覆盖。请在实际使用前更改默认密码。系统没有多用户授权和行列级权限，建议保持默认回环地址，只连接允许该管理员读取的业务数据。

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
| 本地建模和查询 | H2 文件 | PostgreSQL | 保留 `local`，仅设置 `OC_SOURCE_URL`、`OC_SOURCE_USER`、`OC_SOURCE_PASSWORD`、`OC_SCHEMAS` |
| 双 PostgreSQL | PostgreSQL | PostgreSQL | 设置下文两组连接变量，或使用 `demo` 运行演示 |

[application.yml](backend/src/main/resources/application.yml) 默认启用 [application-local.yml](backend/src/main/resources/application-local.yml)，也可显式指定 `--spring.profiles.active=local`。H2 数据文件位于**启动进程的工作目录**下的 `data/ontologycatalog.mv.db`，重启请沿用同一目录。备份前先停止应用。H2 保存本体、版本、知识片段、来源快照、同步记录、索引、映射和标签。切换配置库不会自动复制两个库之间的内容。

**从旧版升级**时，原先使用默认 PostgreSQL 的用户请显式指定原来的 `OC_META_URL`、`OC_META_USER` 和 `OC_META_PASSWORD`，并保留业务连接设置。先备份原库。Flyway 保留了 PostgreSQL V1 至 V3 校验值，V2 按数据库方言加载，V4 新增工作台表。旧模型沿用原有页面 ID。第五阶段新增 V5 至 V8，V7 迁移原有检索词并分别约束页面和片段的引用，升级前应预留重建索引的空间。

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

## 五阶段功能

| 阶段 | 工作台操作 | 保存和发布规则 |
| --- | --- | --- |
| 一 · 模型与映射 | 可先定义无来源对象、未绑定属性和纯逻辑关系，再逐步选择表与列 | 对象、属性、关系有稳定 UUID。改名时保留 ID，发布只更新变化的页面及其索引、映射，历史版本可载入后重新发布 |
| 二 · 领域与知识 | 编辑领域副标题、图标、颜色和标签键，维护独立知识页、负责人、Markdown 正文、同义词与引用 | 知识页独立保存草稿和发布记录。支持类与关系的继承和等价、类替代、来源和关联资产。发布校验目标类型与继承环，已发布引用会阻止目标删除 |
| 三 · 图谱与资产 | 全域视图支持自动布局、平移、缩放、图层切换、详情和关系编辑，资产视图显示表字段与标签归属 | 图谱以发布版本为准。Schema 标签由表继承，标签键匹配领域的 `tagKey`。标签只写入配置库，不改业务表 |
| 四 · 本体生成与数据映射 | 按 Schema 选表，确认对象、属性、外键和多对多关系，查看未发布关系图和新增映射 | 分析与预览不写库。保存前复核版本、表结构和生成结果，仅追加新增项。手动发布后才能在线查询 |
| 五 · 知识采集与治理 | 左侧导航、管理员登录、知识源与片段、同步监控、晋升、统一检索和可选片段图层 | 同步只维护采集记录。晋升生成草稿并保留来源快照，人工发布后成为正式知识 |

逻辑关系可用 `@<UUID>` 引用其他领域已发布的对象类型。跨领域引用用于表达语义，实例遍历仍需本领域的物理关系映射。负责人为说明信息，公理文本可保存和导出，当前没有推理引擎。Markdown 预览支持标题、粗体和列表等基础格式。

## 知识采集与统一检索

从左侧「知识采集」开始。**知识源**维护一份完整清单，**知识片段**随外部数据更新，**正式知识**由管理员审核发布。领域选择器只切换建模上下文。知识源、导入、任务、片段和统一检索可跨领域使用。

### 1. 登录并准备数据

![登录工作台](docs/screenshots/login.png)

按[本地演示](#本地演示)启动服务，登录后载入并发布人员示例，保留领域标识 `hr`。在「知识源管理」新建以下三个来源，指定领域 `hr`。也可不指定领域，片段根据关联表及其 Schema 的标签匹配领域。一个片段可以属于多个领域。

| 知识源名称 | 连接器 | 操作 | 初次采集 |
| --- | --- | --- | --- |
| 人力资源管理规范 | Markdown 文档 | 上传 [personnel.md](demo/personnel.md) | 4 条 |
| 人力资源业务术语 | CSV 术语表 | 上传 [glossary.csv](demo/glossary.csv) | 4 条 |
| 业务库字段说明 | PostgreSQL 注释 | 读取 [init.sql](demo/init.sql) 演示库 | 4 条 |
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

## 从数据表生成本体

按[本地演示](#本地演示)启动数据库与服务。选择「新建领域」，输入一个未使用的标识，例如 `hr`，点击「开始建模」后进入「本体生成」。这条路径不需要载入人员示例。已有领域如有未保存的编辑，请先保存草稿。

**1. 选择数据表**

选择 `hr` 下的六张表，点击「分析元数据」。可按 Schema 和表名筛选，点击「查看结构」检查字段、注释、索引和外键。业务账号必须具备 Schema 的 USAGE 和表的 SELECT 权限。

![选择六张业务表及可用键](docs/screenshots/generate-tables.png)

**2. 确认对象和多表来源**

在演示数据中，人员编号和联系方式的用户编号指向同一人。将 `hr.contact` 的用途切换成「合并来源」，选择 `hr.people`，再按下表核对其余用途。键类型相同只能作为提示，合并前需要确认两列使用同一套业务编号。

| 来源 | 用途 | 对象或关系 | 键或端点 |
| --- | --- | --- | --- |
| hr.people | 独立对象 | Person · 人员 | person_id |
| hr.contact | 合并来源 | Person · 人员 | user_id |
| hr.departments | 独立对象 | Department · 部门 | code |
| hr.projects | 独立对象 | Project · 项目 | code |
| hr.members | 中间表 | 人员参与项目 | person_id、project_id |
| hr.employment | 关系对象 | Employment · 任职记录 | id 标识每次任职，person_id、dept_id 连接两端 |

![确认表用途、对象名称和合并目标](docs/screenshots/generate-objects.png)

**3. 选择属性**

逐表确认 API 名和显示名称。例如将 `hr.people.full_name` 改为 `name` 和「姓名」。表和普通属性的注释可作为说明。对象键要求受支持的非空单列唯一键，部分唯一索引不能作为对象键。无法映射的字段会跳过。

![确认数据库字段、类型和本体属性](docs/screenshots/generate-columns.png)

**4. 确认关系**

可匹配目标键的单列物理外键优先。没有约束时，按 `*_id`、表名单数与键类型推断，缩写如 `dept_id` 的置信度更低。同名目标有歧义时需手工指定。复合外键不会被自动拆成多个关系。

演示表没有声明物理外键。核实候选后点击「采纳可用建议」，也可以逐项勾选。为了使用下文的查询示例，将三个外键关系和两条多对多关系的正反向 API 调整如下。

| 映射 | 正向 | 反向 |
| --- | --- | --- |
| Employment.personId → Person | employee | jobs |
| Employment.deptId → Department | employer | positions |
| Person.deptId → Department | department | employees |
| Person → Employment → Department | jobHistory | previousEmployees |
| Person → hr.members → Project | projects | members |

![核对推断依据、端点、正向与反向 API](docs/screenshots/generate-links.png)

**5. 预览、保存和发布**

点击「校验并预览」。保留全部受支持字段时，应看到 **4 个对象类型、9 个非主键属性、5 条关系**。点击图中对象核对实际来源，再点击「保存生成草稿」。回到编辑器检查并发布，进入「对象浏览」验证 P4 和 P1 的关联记录。

![生成前查看本体关系图和增量明细](docs/screenshots/generate-preview.png)

重新生成时按来源表、列和关系端点匹配，沿用已保存的名称、映射与说明。未选中的已映射表也能作为关系目标，本次不会补入它们的字段。新增字段可以选择补入，未勾选的字段下次仍会作为候选。无新增项时不创建版本。改列名、删表或键变化需要人工处理，生成器不会自动迁移或删除已有映射。向导内的选择只在当前页面暂存，退出前请先保存草稿。

## 工作台截图

以下画面来自 Vue 3 工作台与真实 PostgreSQL 演示库的 `hr` 领域。左侧导航切换工作区，顶部操作栏用于检查映射、保存草稿、发布模型与恢复历史版本。可先看[启动步骤](#本地演示)，也可以直接查看[完整映射定义](fronted/src/example.json)。

### 领域关系图

全域视图展示已发布的对象、关系、知识页面和物理映射。点击关系标签可查看详情并进入编辑，方向键平移，加减键缩放，按 `0` 复位。

![人员领域全域视图和关系详情](docs/screenshots/overview.png)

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
| [fronted/src](fronted/src/) | Vue 单文件组件、TypeScript 模块、样式和示例模型 |
| [fronted/test](fronted/test/) | 模型编辑、API 响应解析与领域图测试 |
| [demo](demo/) | PostgreSQL 初始化脚本和 HTTP 集成测试 |
| [docs/screenshots](docs/screenshots/) | README 使用的工作台实机截图 |

根目录 [pom.xml](pom.xml) 管理 Spring Boot 版本并聚合后端模块。[backend/pom.xml](backend/pom.xml) 在资源复制前执行 `pnpm install --frozen-lockfile` 和 `pnpm build`，将 `fronted/dist` 打包到 JAR 的 `static` 目录，同时保留独立的 [example.json](fronted/src/example.json) 示例下载地址 `/example.json`。生产打包请使用 `mvn clean verify`，避免旧静态资源残留。

| 前端模块 | 职责 |
| --- | --- |
| [App.vue](fronted/src/App.vue)、[workspace.ts](fronted/src/workspace.ts) | 切换领域、保护未保存修改、JSON 编辑、版本管理及发布 |
| [ModelEditor.vue](fronted/src/ModelEditor.vue)、[model.ts](fronted/src/model.ts) | 对象、属性与关系定义，物理映射及改名联动 |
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
- `python3 demo/generation.py` 使用六张演示表，检查候选生成、预览隔离、冲突、手工命名保留、增量重跑和实际关系查询。成功后清理临时领域。
- `python3 demo/knowledge.py` 验证知识源、解析、同步、删除保护、晋升、检索、来源快照和清理。使用独立的演示实例，需包含上述表和字段注释。
- `python3 demo/browser.py` 在已发布 `hr` 领域且没有同名测试来源或页面的演示实例执行浏览器验收。需要 Python Playwright 与 Chromium。可指定 `OC_CHROMIUM` 可执行路径和已有的截图目录 `OC_SHOTS`。保留示例来源、片段及发布记录。
- 详见[第五阶段 22 项验收记录](docs/stage-05-acceptance.md)。
- 各脚本读取 `OC_ADMIN_USER`、`OC_ADMIN_PASSWORD`，默认请求 `http://127.0.0.1:8080`，可用 `OC_TEST_URL` 指定服务地址。

启动演示服务后，在另一个终端运行 `python3 demo/check.py` 做 HTTP 集成验证，使用 Python 3 标准库。每次验证在元数据库中保留一个随机命名的 `verify-*` 领域，检查草稿隔离、并发冲突、历史恢复、检索更新、错误映射、过滤、分页和三种双向关系。结束后停止 Java 进程并用 `docker compose down` 停止数据库，数据卷会保留。

## 接入已有 PostgreSQL 表

若使用 H2 配置库，只设置下文业务连接和 Schema，跳过 `OC_META_*` 变量。若使用 PostgreSQL 配置库，准备独立的空元数据库，允许元数据账号在其中建表和读写。Flyway 在该库运行本项目的迁移，**请勿把元数据库连接指向业务库或已部署的 Unity Catalog 元数据库**。业务连接使用独立的只读账号，只授予所需库的 CONNECT、所需 schema 的 USAGE 和目标表的 SELECT。两个库可以位于不同的服务器。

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
| FOREIGN_KEY | Person.deptId → Department.code | 按属性与目标键相等连接。支持多对一和一对一，后者要求引用列非空且唯一。反向名 employees |
| JOIN_TABLE | `hr.members(person_id, project_id)` | 两列分别连接 Person 和 Project，同一对端点去重。反向名 members |
| OBJECT_BACKED | Employment 通过 employee 和 employer 连接 Person 与 Department | 每次任职独立返回，结果的 `$edge` 含任职编号、岗位和日期。反向名 previousEmployees |

一个业务连接可跨多个 schema。支持普通表和分区表。对象键须为非空、单列唯一键，支持 PostgreSQL 的 int2、int4、int8、uuid、text 和 varchar，同一对象各来源的键及相应外键类型须一致。映射可以使用没有物理外键约束的字段，不会创建约束或补齐缺失的关联行。尚不支持跨业务库连接、视图、复合键、写回动作和物化对象索引。大表请根据实际查询计划评估连接与排序开销。

## 存储与代码

- [V5](backend/src/main/resources/db/migration/V5__knowledge_sync.sql) 和 [V6](backend/src/main/resources/db/migration/V6__snippets.sql) 改编自 Unity Catalog ontology 的 V45 至 V54 相关建表脚本。[SyncRepository](backend/src/main/java/io/ontologycatalog/SyncRepository.java) 参考[上游同步事务和状态语义](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/main/java/io/unitycatalog/server/persist/knowledge/SyncRepository.java)，使用 Spring 事务和按来源加锁。空清单和失败记录提供额外的清理保护。
- [Connectors](backend/src/main/java/io/ontologycatalog/Connectors.java) 在 Java 中改写[上游 Markdown 和 CSV 解析规则](https://github.com/unitycatalog/unitycatalog/tree/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/ai/knowledge/src/unitycatalog/knowledge/connectors)，使用浏览器上传文件，按需采集 PostgreSQL 注释。[Promotion](backend/src/main/java/io/ontologycatalog/Promotion.java) 将片段和晋升快照放在同一草稿保存事务中。[KnowledgeSearch](backend/src/main/java/io/ontologycatalog/KnowledgeSearch.java) 复用现有分词和排序，合并已发布页面、片段与实时资产。现阶段候选合并和中文子串匹配在应用内存中进行，适合本地中小规模知识库。


- [OntologyDerivation](backend/src/main/java/io/ontologycatalog/OntologyDerivation.java) 将 Unity Catalog 的 [derive_ontology.py](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/ai/knowledge/src/unitycatalog/knowledge/generators/derive_ontology.py) 中的单数化、命名和引用推导规则移植到 Java。[GenerationMetadata](backend/src/main/java/io/ontologycatalog/GenerationMetadata.java) 读取 PostgreSQL 目录，[GenerationDraft](backend/src/main/java/io/ontologycatalog/GenerationDraft.java) 在副本上组装多来源、关联表和关系对象映射，复用已有校验、草稿和发布流程。生成无需 Python 服务、LLM 或额外配置表。
- [Catalog](backend/src/main/java/io/ontologycatalog/Catalog.java) 将每次保存的完整模型追加到 `oc_revision`。配置库事务锁行与 `expected` 版本号防止并发覆盖。恢复旧模型不回滚业务表的数据。
- [PageProjection](backend/src/main/java/io/ontologycatalog/PageProjection.java) 在发布事务内更新 `uc_domains`、`uc_pages`、`uc_page_asset_links` 和检索词，额外以 `oc_object_key`、`oc_source_key`、`oc_link_mapping` 保存映射。实例查询按领域与 API 名定位对象。
- [Identities](backend/src/main/java/io/ontologycatalog/Identities.java) 维护稳定标识与旧版兼容。[Workspace](backend/src/main/java/io/ontologycatalog/Workspace.java) 管理独立页面版本、领域删除和资产标签。[KnowledgeRules](backend/src/main/java/io/ontologycatalog/KnowledgeRules.java) 和 [TagKeys](backend/src/main/java/io/ontologycatalog/TagKeys.java) 移植并调整了上游领域校验、同义词规范化、页面引用和标签键规则。
- [MappingValidator](backend/src/main/java/io/ontologycatalog/MappingValidator.java) 校验模型与 PostgreSQL 表结构。[ObjectQueries](backend/src/main/java/io/ontologycatalog/ObjectQueries.java) 按最新已发布快照生成只读 SQL，分别处理标识符引用和值参数绑定。每次查询返回使用的模型版本。
- [数据库迁移](backend/src/main/resources/db/migration) 为本工程独立编号。移植改写了上游 DomainDAO、PageDAO、PageAssetLinkDAO、KnowledgeTermDAO、页面名称约束、分词、关键词排序及页面索引逻辑，保留 [LICENSE](LICENSE) 和上游 [NOTICE](NOTICE)。本项目只移植本体相关部分，不提供完整 Unity Catalog 服务或 Palantir API 兼容层。

### 领域图与本体导出

- [domainGraph.ts](fronted/src/domainGraph.ts) 改写自 Unity Catalog 的 [domainGraph.ts](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/ui-new/web/src/lib/domainGraph.ts)。保留表节点去重、属性归属、映射与有向关系构建，使用已发布的模型快照作为输入。[ucLayout.ts](fronted/src/ucLayout.ts) 移植上游环形布局、节点半径和视口换算逻辑，[network.ts](fronted/src/network.ts) 负责 SVG 全域视图与交互。对象视角可查看一跳邻居。
- [KnowledgeTurtle.java](backend/src/main/java/io/ontologycatalog/KnowledgeTurtle.java) 移植自上游 [KnowledgeTurtle](https://github.com/unitycatalog/unitycatalog/blob/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf/server/src/main/java/io/unitycatalog/server/service/knowledge/KnowledgeTurtle.java)。使用 OWL 表达对象类型、属性和关系，使用 `uc:` 记录表与列的映射，使用本项目的 `oc:` 补充主键和关系规则。导出仅包含已发布的本体定义和映射元数据，不含业务行或未发布的草稿。

```sh
curl -fsS -b "$COOKIE" http://127.0.0.1:8080/api/domains/hr/export.ttl -o hr.ttl
```

## REST 接口

路径前缀为 `/api`。先调用 `POST /api/session` 获取会话 Cookie，所有写操作（包括登录）需发送 `X-OC-Request: 1`，登录示例见[本地演示](#本地演示)。模型请求体见 [example.json](fronted/src/example.json)。

| 方法与路径 | 用途 |
| --- | --- |
| GET、POST、DELETE /session | 当前会话、用户名密码登录、退出。30 分钟无操作后过期 |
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
| GET /generation/tables | 读取可见表、列、注释、键、索引和外键 |
| POST /domains/{domain}/generation/analyze?expected=N | 传入表名数组，如 `["hr.people","hr.departments"]`，返回可编辑候选数组。新领域 N 为 0 |
| POST /domains/{domain}/generation/preview?expected=N | 传入 `{"plans":[…]}`，返回模型、增量、警告及预览令牌 |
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
| GET /domains/{domain}/objects/{type}/links/{name}?id=P1 | 按正向或反向关系名查询相邻对象 |

实例和关系查询支持 `limit`（默认 50，最大 200）和 `offset`（默认 0）。
