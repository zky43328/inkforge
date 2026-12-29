# InkForge · 拾念 AI 短篇创作工作台

<p>
  <img alt="Java" src="https://img.shields.io/badge/Java-17-orange">
  <img alt="Spring Boot" src="https://img.shields.io/badge/Spring%20Boot-4.2-6DB33F">
  <img alt="Tests" src="https://img.shields.io/badge/tests-1207%20passing-brightgreen">
  <img alt="CI" src="https://github.com/zky43328/inkforge/actions/workflows/ci.yml/badge.svg">
  <img alt="Coverage" src="https://img.shields.io/badge/coverage-82%25%20(line)-brightgreen">
</p>

> 一个**本地单作者**的 AI 短篇小说创作工作台：作者在网页里讨论灵感、审阅/修改大纲、按平台写作规范逐章生成并采用正文，最后组合成全文导出 Markdown / TXT。后端 Spring Boot 单体，AI 能力由 DeepSeek / 任意 OpenAI Chat Completions 兼容模型驱动。

> 界面与后端全部本地运行，**不依赖任何云服务**。文件模式可零配置体验（作品/会话为内存态、重启丢失，仅大纲快照落盘）；要完整功能与持久化请用 MySQL 模式。

---

## ✨ 核心亮点（面试可展开讲）

1. **对话驱动 + 三层意图路由**：整个产品由一个输入框驱动，浏览器**不做**意图判断。后端先用**确定性阶段状态机**定"现在允许哪些动作"，再用**受控语义域路由**（模型结构化选择 + 原文 quote 依据校验）选动作；路由记 `trace`、可 `replay` 与评测。进一步演进为**动作工具化 + Agent Loop + 写操作确认门**（`studio.routing=action-loop` 可切，默认关、不影响旧行为）。
2. **可靠写稿的一致性设计**：模型调用永远在业务/状态锁**之外**，提交阶段再复核"冻结依据"（大纲版本 / 要求版本 / 消息）、幂等 `operationId` 回执（重复请求复用原结果、不重复扣费）。
3. **双存储无缝切换**：同一套业务代码，通过**仓储接口 + Spring Profile** 在"文件快照模式"与"MySQL 模式"间切换，业务层无 `if(数据库为空)` 分支。
4. **可插拔 Agent Skills + 多技能按环节编排**：技能以声明式 `SKILL.md`（frontmatter 元数据 + `applies` 适用环节 + references 资源）描述，启动装载为**不可变技能包**（版本 + SHA-256 完整性校验 + 严格 schema + 体积预算）；一部作品可启用多个技能，按**当前写作环节**（大纲 / 章节 / 开头 / 钩子 / 文风）自动组合注入；**技能与工具权限分离**，防 prompt 注入与越权。
5. **作者确认才采用（人在环）**：AI 只产出**待审稿**；采用正文走 `POST /works/{id}/chapters/adopt`、采用大纲走 `POST /works/{id}/outlines/{version}/accept`——**作者点确认才落地**，AI 无权自行采用/覆盖。
6. **MCP 灵感搜集 + RAG 记忆召回**：MCP 只读工具接入"灵感讨论"阶段，帮作者搜集热梗 / 题材参考（不用于生成）；故事记忆支持语义召回（向量 / BM25 / 混合）并有离线召回评测（自造小集仅作相对对比，诚实标注）。

## 🧭 架构

```mermaid
flowchart TD
    U["作者 / 浏览器<br/>studio.html (原生 JS)"] -->|HTTP JSON| C["Controller 层"]

    C --> APP["application 应用编排<br/>studio · outline · chapter · publication · memory"]
    APP --> AG["agent 智能体<br/>harness 工具循环 · routing 意图 · prompt · skill"]
    APP --> W["writing 领域<br/>Work · Outline · Chapter · Platform · Requirement"]
    APP --> M["memory 记忆<br/>章节摘要 · 故事投影"]

    W --> REPO{{"Repository 仓储端口"}}
    REPO -->|"@Profile('!mysql')"| FILE[("Snapshot 快照 / 内存")]
    REPO -->|"@Profile('mysql')"| DB[("MySQL + Flyway")]

    AG --> LLM["llm 模型客户端<br/>DeepSeek / OpenAI 兼容"]
    LLM --> EXT(("大模型 API"))

    subgraph 支撑
        RT["runtime 运行轨迹"]
        EV["evaluation 意图评测"]
    end
    AG -.-> RT
    EV -.-> AG
```

**分层约定**：`Controller` 只接收请求；`application` 编排跨模块流程；`writing` / `memory` 承载领域规则与存储；`agent` / `llm` 负责 AI 能力。跨模块流程放 `application`，具体任务的 Prompt 与解析留在对应适配器中。

## 🧱 技术栈

| 层面 | 选型 |
| --- | --- |
| 语言 / 框架 | Java 17 · Spring Boot 4.2（Web MVC 单体） |
| 持久化 | MyBatis + MySQL + Flyway（`V001`~`V011` 版本化迁移）；文件模式：作品/会话为内存态、大纲等快照落 `writing-snapshot.json` |
| 大模型 | DeepSeek / 任意 OpenAI Chat Completions 兼容接口（含工具调用） |
| 前端 | 纯 HTML + 原生 JS（无框架），`src/main/resources/static/` |
| 测试 | JUnit 5 + MockMvc + 大量集成测试；JaCoCo 覆盖率（CI） |

> 🧩 LLM 接入为**自研的轻量客户端**（`llm` 包：直接实现 OpenAI Chat Completions 协议 + 工具调用循环，含凭据校验 / 超时 / 日志脱敏），思路对标 **langchain4j** 的 `ChatModel / Tool / Memory` 抽象，但不引入框架以便完全掌控与离线测试。

> 💡 前端刻意采用**纯原生 HTML/JS（不上 React/Vue）**：把工程重心放在后端的意图路由、一致性与仓储化，前端只求轻量、零构建、可直接运行——这是一种取舍，而非能力边界。

## 🚀 快速开始

### 方式 A：文件模式（零配置，推荐先体验）

不需要数据库，直接启动。**注意：文件模式默认是"体验 / 演示"用——作品、会话与消息保存在内存，重启后丢失**；如需**重启不丢**，在 `application.yaml` 设 `storage.persistence: file`（作品/会话落 `data/works.json` / `data/conversations.json`），或直接用下面的 MySQL 模式。

```bash
# 需要 JDK 17+
./mvnw spring-boot:run        # Windows: mvnw.cmd spring-boot:run
```

打开 <http://localhost:8080/studio.html>。在「模型设置」里填入你自己的模型 API Key 后即可真实生成；只看界面/走流程则无需 Key。

> 文件模式仅覆盖大纲主流程，且作品 / 会话不持久（重启丢失）；正文 / 章节 / 记忆、软删除等完整功能与持久化请用 MySQL 模式。

### 方式 B：MySQL 模式（完整功能）

```bash
# 1) 准备一个空数据库，设置连接环境变量（首次启动由 Flyway 自动建表）
export SHINIAN_DB_URL='jdbc:mysql://127.0.0.1:3306/shinian?useSSL=false&serverTimezone=UTC'
export SHINIAN_DB_USER='your_user'
export SHINIAN_DB_PASSWORD='your_password'

# 2) 启动（可用 scripts/start-mysql-studio.ps1 一次性打包并启动）
./mvnw -DskipTests package
java -jar target/shinian-java-0.0.1-SNAPSHOT.jar --spring.profiles.active=mysql --server.port=8081
```

打开 <http://127.0.0.1:8081/studio.html>。

### 方式 C：Docker 一键运行（推荐给面试官）

无需本地装 JDK / MySQL，一条命令起「MySQL + 应用」：

```bash
docker compose up --build
```

打开 <http://localhost:8081/studio.html>（应用容器内 8080 → 宿主机 8081；MySQL 容器内 3306 → 宿主机 3307，避免与本地已装 MySQL 冲突）。首次构建会下载镜像并编译，稍等片刻。

停止：`docker compose down`（数据保留在 `mysql-data` 卷；`docker compose down -v` 连数据一起清空）。

## ✅ 测试与质量

```bash
./mvnw test               # 全量回归（离线，不发起真实模型调用）
./mvnw -Pcoverage test    # 额外生成 JaCoCo 覆盖率报告 -> target/site/jacoco/index.html
```

- **1207** 个测试（单元 + HTTP + 文件/MySQL 集成），离线运行、真实模型调用为 0。
- 覆盖率（JaCoCo）：约 **行 82%**（`mvn -Pcoverage test` 实时生成报告到 `target/site/jacoco`）。
- CI：GitHub Actions（`.github/workflows/ci.yml`）在 JDK 17 上跑全量测试并上传覆盖率报告。

## 📁 项目结构（顶层包）

| 包 | 职责 |
| --- | --- |
| `application` | 应用层编排：对话工作台、大纲审阅、章节、发布、记忆、要求变更 |
| `writing` | 领域核心：作品 / 大纲 / 章节 / 平台 / 要求 / 快照与仓储实现 |
| `agent` | 智能体：工具循环 Harness、意图路由、Prompt、Skill、上下文 |
| `memory` | 记忆：章节摘要、会话摘要、故事投影（结构化记忆） |
| `llm` | 模型 HTTP 客户端、工具调用协议、多模型配置 |
| `conversation` | 会话与消息、澄清状态 |
| `runtime` / `evaluation` | 运行轨迹记录 / 意图离线评测 |
| `common` | 统一错误响应 |

## 📚 文档

- [`docs/code-map.md`](docs/code-map.md) — 代码地图与阅读顺序
- [`docs/model-configuration.md`](docs/model-configuration.md) — 模型配置
- [`docs/DEVLOG.md`](docs/DEVLOG.md) — 开发过程记录（历史检查点）

---

<p align="center"><sub>拾念 · 从一个念头开始，写成一个故事。</sub></p>
