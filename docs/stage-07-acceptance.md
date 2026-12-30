# 第七阶段验收记录

2026-12-30，在 [OntologyCatalog 55dbbc5](https://github.com/czhcc/ontologycatalog/commit/55dbbc54059ce49bb5e5af7f2952b583d4aa2d8f) 基础上开发，参考 [agent-graph f5472de](https://github.com/czhcc/agent-graph/commit/f5472de432ead7d5418b9a43cad82f186fa7ac4e)。测试使用 JDK 21、Maven 3.9.11、pnpm 11、Chromium 和两套独立启动的 Spring Boot 服务。配置库分别为 H2 文件库和 PostgreSQL 17，业务库为 [demo/init.sql](../demo/init.sql) 初始化的 PostgreSQL。

## 真实模型联调

在测试机本地通过 node-llama-cpp 运行 Qwen2.5-1.5B-Instruct 的 Q4_K_M 量化版本，使用临时 OpenAI 兼容接口，生成阶段仅约束输出 JSON 语法。测试服务、模型文件和本地凭据均不随工程发布。

| 场景 | 实测结果 |
| --- | --- |
| H2 配置库，无选表 | 按中文需求生成 Device（设备）和 serialNumber（序列号）。草稿从 v1 变成 v2，重启后仍可读取，未产生在线版本 |
| PostgreSQL 配置库，选择 hr.people | 模型指定 person_id 为主键，给出 fullName 属性，漏填列。加入唯一列匹配规则后复测，系统补全 hr.people.full_name 并显示提示 |
| 物理草稿发布 | 发布前读取在线模型返回 404。显式发布后，Person 查询返回 3 人，姓名字段包含张三 |
| 重启与密钥 | 两套服务重启后使用已保存的配置再次测试连接，均成功。PostgreSQL 模型表中保存的是密文 |

这两次生成用于验证实际推理链路，不能据此推断所有模型或复杂领域的生成准确率。未使用外部商业模型或单独部署 vLLM。

## 可重复回归

| 检查 | 实测结果 |
| --- | --- |
| Maven test | 34 项通过，0 失败、0 跳过。执行了集成的前端安装、类型检查及生产构建 |
| pnpm --dir fronted test | 23 项通过，0 失败 |
| 模型管理 | 两种配置库均通过。覆盖新增、查重、编辑、旧版本拒绝、默认模型、停用、测试连接、删除与密钥不回显 |
| 访问控制与发送范围 | 普通查看者访问模型和生成接口返回 403。无效表及过期版本不会触发推理。验证仅传所选表元数据，默认不包含表注释或业务行 |
| 失败保护 | 服务返回 503、非 JSON、额外发布字段、未知端点、未选表和空增量均未新增版本。模拟推理期间的人工编辑，过期 AI 保存返回 409 |
| 三表合并和关系 | 在两套配置库上用固定模型响应验证 hr.people 与 hr.contact 合并，按 dept_id 关联 hr.departments。草稿不影响在线版本。手动发布后可查 4 人，包括仅有联系方式的 P4，且 P1 可遍历到研发部 |
| 浏览器 | 两套配置库均通过。新建领域 v1、测试连接、选择三表、查看生成图与增量清单、刷新恢复 v2、手动发布 v3、对象查询、关系遍历、停用与删除模型 |
| 旧功能 | 两套配置库均通过第四阶段规则生成与增量回放、普通编辑自动保存、注销恢复、并发和失败重试 |

多表、关系及异常场景由 [ai.py](../demo/ai.py) 的本地固定响应服务提供可重复输入，后端校验、数据库事务、手动发布、JDBC 查询和 [浏览器交互](../demo/ai_browser.py) 均实际执行。复现方法见 [README](../README.md#llm-模型管理与智能建模)。生产构建通过，Vite 仍提示主 JavaScript 包超过 500 kB。
