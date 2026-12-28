# 第六阶段验收记录

2026-12-28，本体 MCP 服务、智能体知识访问与权限治理工作台。升级基线为 [第五阶段 e20b2ce](https://github.com/czhcc/ontologycatalog/commit/e20b2ce74c2b7b9df7f460b2effb719e873e684d)，上游参考 [Unity Catalog ontology b71d00c](https://github.com/unitycatalog/unitycatalog/tree/b71d00c6a4ce56a24d05c8c3d056de25d1f749cf)。

## 环境与范围

- JDK 21、Spring Boot 4.0.6、Maven 3.9.11、pnpm 11.25.0。执行离线 Maven clean verify、前端生产构建与 pnpm test。Java 23 项、前端 18 项，全部通过，无跳过。
- 配置库分别使用 H2 2.4.240 文件库和 PostgreSQL 16.6，每种都测试全新 V1 至 V14 与 V8 升 V14。四个服务连接同一套 PostgreSQL 演示业务库。Flyway 仍提示经验证的 H2 版本上限为 2.3.232，本次实际建库及升级成功。
- Python 3.12，MCP Python SDK 1.29.0、httpx 0.28.1、Playwright 1.62.0 和 Chromium。浏览器流程运行在使用升级后 PostgreSQL 配置库的生产 JAR。未接入真实大模型，测试直接调用 MCP。
- 下列 28 项是场景检查，和单元测试统计分开。远端提交标识及文件校验在提交后核对，结果随交付说明报告。

## 验收清单

| 编号 | 验收结果 | 核验依据 |
| --- | --- | --- |
| S6-01 | 通过 | 默认管理员登录，读取当前身份与管理员标识。 |
| S6-02 | 通过 | 新增用户、修改密码、停用和重新启用。修改密码与停用后旧会话均返回 401，停用账号不能重新登录。 |
| S6-03 | 通过 | 生成 Token 后 MCP 请求成功，撤销后返回 401，无效期限被拒。另在 H2 集成测试将已签发凭证的 expires_at 置于过去，真实 HTTP ping 由 200 变为 401。 |
| S6-04 | 通过 | 普通用户只看到 hr。领域管理员可移除并恢复本领域成员，不能授权其他领域、超出角色上限或改全局授权。 |
| S6-05 | 通过 | 审核员可读编辑员草稿和历史。普通用户看不到草稿，访问其历史返回 403，MCP 检索不返回该草稿。 |
| S6-06 | 通过 | 普通用户修改模型、访问账号或采集管理接口，编辑员直接发布知识均返回 403。 |
| S6-07 | 通过 | 页面关联 hr.people 与 hr.contact，仅读前者的用户不会收到后者的链接，同时关联两表的片段在该用户检索中不可见。 |
| S6-08 | 通过 | 比较 REST、MCP、模型和目录结果。拒绝未授权对象及关系查询和导出，浏览器验证受限账号可看领域图，不能访问用户管理或导出。 |
| S6-09 | 通过 | initialize 协商协议版本，初始化通知返回 202，ping 返回空对象。 |
| S6-10 | 通过 | 标准 Python MCP 客户端完成 initialize、list_tools、call_tool。授权账号读取 9 个工具和参数 Schema，无工具授权时列表为空。 |
| S6-11 | 通过 | 管理员按 1 条分页获取不同领域，智能体仅看到授权的 hr。 |
| S6-12 | 通过 | 同一关键词同时匹配页面和片段，已发布页面排序第一，片段返回来源。 |
| S6-13 | 通过 | 读取 business、hr、hr.people、full_name 及指定知识页面正文，并核对可见链接。 |
| S6-14 | 通过 | MCP 创建 DRAFT，同一调用者与 request_id 重试返回同一页面。不同内容或发布后重放被拒绝。 |
| S6-15 | 通过 | 提交问题、查询词、引用与正向反馈，管理员查到持久化反馈及调用账号。 |
| S6-16 | 通过 | 错误参数、未知工具、无权调用、无效身份及未知方法均返回对应错误。 |
| S6-17 | 通过 | 获取 Person 已发布定义、两张来源表、属性及关系。 |
| S6-18 | 通过 | 以 deptId 等于 D1 过滤，limit=1、offset=1 返回 P3。 |
| S6-19 | 通过 | 按主键 P1 获取张三，返回联系方式表中的电子邮件。 |
| S6-20 | 通过 | 外键、中间表、关系对象共六个方向的结果行数依次为 1、2、2、2、2、2。 |
| S6-21 | 通过 | 缺少成员中间表或任职关系对象表时遍历失败。发布 v2 后保存 v3 草稿，MCP 仍返回 v2 的对象名称和版本。 |
| S6-22 | 通过 | 在岗人员、active、hr.people、full_name 四组查询命中。领域检索与工作台检查可见字段。 |
| S6-23 | 通过 | 25 批写入 2,500 条，截断到 2,000 个候选。两次首屏 ID 一致，下一页无重叠，REST 和 MCP 均返回 partial=true。 |
| S6-24 | 通过 | 智能体创建，提交、退回、修改、重新提交、发布，已授权读者可见，重放创建被拒。 |
| S6-25 | 通过 | 工作台选择实际调用身份，执行工具、签发和撤销 Token。日志中存在拒绝记录，不包含测试口令及 Token 明文。 |
| S6-26 | 通过 | H2、PostgreSQL 全新初始化及旧版升级，复核原模型、历史、业务实例、片段、来源与晋升快照。 |
| S6-27 | 通过 | 前五阶段建模、跨域引用、自动生成、对象查询、版本冲突、同步、检索与晋升回归。另测约束、部分索引、业务表权限和 DDL 变化，Turtle 实测解析出 280 个三元组。 |
| S6-28 | 通过 | Chromium 走通登录、生成向导、知识同步、图谱、移动端菜单、用户授权、工具实测、反馈、日志、切换账号和审核发布。README 引用 31 张实际运行截图，逐张解码并核对相对链接。 |

## 复验方法

使用[本地演示](../README.md#本地演示)的独立实例。载入并发布 hr 人员示例，准备标题为“在岗人员统计口径”、同义词含 active 的已发布独立知识页。业务库需要 [init.sql](../demo/init.sql) 中的表和字段注释。不要在生产环境直接执行，验收会创建临时领域、账号、授权、凭证、页面与日志。测试账号会停用，浏览器演示数据会保留。

```sh
mvn clean verify
(cd fronted && pnpm test)
python3 -m pip install "mcp==1.29.0" "httpx==0.28.1" "playwright==1.62.0"
python3 -m playwright install chromium
export OC_TEST_URL=http://127.0.0.1:8080
python3 demo/workspace.py
python3 demo/generation.py
python3 demo/check.py
python3 demo/knowledge.py
python3 demo/governance.py
python3 demo/search_limit.py
```

- [governance.py](../demo/governance.py) 运行 S6-01 至 S6-22、S6-24、S6-25。[WorkspaceTest.java](../backend/src/test/java/io/ontologycatalog/WorkspaceTest.java) 补充真实 HTTP 到期凭证与工具契约检查。
- [search_limit.py](../demo/search_limit.py) 使用默认候选上限，输出前两次首屏和一次次页的端到端耗时。全新 PostgreSQL 配置库本轮为 364、321、262 ms，H2 为 309、105、366 ms。结果包含客户端与服务端往返，仅作为本轮环境观测值，不代表并发服务指标。
- 浏览器测试请使用单独的演示数据库副本。先运行 [browser.py](../demo/browser.py)，再运行 [governance_browser.py](../demo/governance_browser.py)。可通过 OC_CHROMIUM 指定浏览器、OC_SHOTS 指定已有截图目录。第二个脚本要求 hr.assistant、data.reviewer、catalog.writer 和 analyst 账号不存在，避免覆盖已有账号。
- 升级专项先在第五阶段 JAR 创建模型、版本和示例页面，保存接口响应，停止服务并复制 H2 文件目录及 PostgreSQL 配置库。以第六阶段 JAR 打开副本，登录后核对响应。PostgreSQL 另核对知识源、任务、片段、独立页面、晋升快照，片段按 ID 比较并单独检查新增 partial 字段。升级快照、额外 DDL 变更和旧版向导截图为本次专项检查，未打包进上述脚本。
