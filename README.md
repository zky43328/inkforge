# 拾念 Java

拾念是一个本地单作者短篇创作工作台。作者在网页里讨论灵感、审阅和修改大纲，再按平台 Skill 逐章生成、修改、采用正文。右侧「全文」按顺序组合已采用章节，可下载 Markdown 或 TXT。MySQL 保存作品、版本和会话，重启后可以接着写。

## 启动工作台

1. 准备 JDK、PowerShell 和 MySQL。项目按 Java 17 编译，成品 JAR 已在 Java 17 验证启动和恢复。建议为工作台准备独立的应用库和数据库账户，首次启动由 Flyway 建表。
2. 设置 `SHINIAN_DB_URL`、`SHINIAN_DB_USER`、`SHINIAN_DB_PASSWORD`，然后从项目根目录运行以下命令。也可以通过 `-DatabaseConfig` 指向仓库外的本地配置文件。

   ```powershell
   .\scripts\start-mysql-studio.ps1
   ```

3. 打开 [工作台](http://127.0.0.1:8081/studio.html)。已有服务占用端口时可传 `-Port`。在顶部「模型设置」保存并启用自己的 Chat Completions 兼容模型。

   [MySQL 启动与恢复](docs/storage-s02.md) · [模型配置](docs/model-configuration.md)

### 一次完整创作

在「新的创作」描述灵感 → 讨论并请求一版大纲 → 修改或明确采用 → 选择「知乎女频」等频道 → 写第一章、检查待审稿并采用 → 续写下一章并采用 → 在「全文」导出。可从历史查看旧稿，正式全文以采用版本为准。

[网页操作](docs/studio-entry.md) · [逐章创作与版本规则](docs/chapter-s03.md)

## 构建与验收

```powershell
.\mvnw.cmd test
.\scripts\verify-workbench.ps1 -DatabaseConfig 'D:\private\test-database.json'
```

第一条运行默认回归。第二条运行固定响应的 Chrome 与 MySQL 验收并打包 JAR，需安装 Node.js、Chrome，并准备专用的 `shinian_s02_test*` 数据库。私有配置文件使用 `url`、`username`、`password` 三个字段，也可直接配置三项数据库环境变量。浏览器截图、回执和测试报告输出到 `target/`。两条命令的验收使用固定响应，真实模型费用为 0。

[代码地图](docs/code-map.md) · [模型与提示词资源](src/main/resources/prompts) · [平台写作 Skill](src/main/resources/skills)

<details>
<summary>历史开发记录</summary>

以下保留各阶段原始记录，启动方式与当前功能以页首为准。

> 当前入口是对话工作台：启动新代码后直接打开 **http://localhost:8080/**。左侧历史、中间对话、右侧文稿；灵感讨论、生成／修改大纲、确认采用和选择知乎频道，都通过一个输入框推进，无操作类型选择或平台跳转。工作台明确使用既有 V2 审阅策略；正文／章节生成仍是后续阶段。使用与边界见 [工作台说明](docs/studio-entry.md)。下文保留历史检查点。

> 当前进度：用户手动验收已成功，CONFIRMED／GENERATE_OUTLINE，要求版本2，产出第1版待审大纲，无continuationError。此为单次真实链路成功，不是准确率或稳定性指标；助手新增付费调用0，代码未改。下一步回到大纲审阅、修改与明确采用，再推进平台和章节。 [要求确认链路真实验收](<D:/InfiniteChat/shinian-java-learning/requirement-confirmation-live-acceptance/README.md>)。下文保留历史检查点。

> I06复核更新：两轮差例并集18条已归类，另存8条AI_DRAFT建议；用户确认条件讨论先解释待明确采用、引用改台词不明时保留拒绝并追问。Prompt i06-6／策略i06-3，全量328项通过（新增8），旧输出120份回放一致。新增真实调用0，无新版语义成绩，默认V1；当前RESPOND仍是路由，解释正文待接通。 [语义标签复核与条件讨论证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-semantic-review/README.md>)。下文保留历史检查点。

> I06多目标更新：Prompt i06-5要求按任务／目标保留诉求；策略i06-2在多目标追问展示作者原话及本次补充，不补造漏识别的意图。全量320项（新增6）通过，旧版本120份回放一致；当前规则离线3处预期差异。新增真实调用0、无新版识别成绩；默认V1，历史分数及旧DEV／HOLDOUT未改。 [多目标诉求保留实施证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-multiple-targets/README.md>)。下文保留历史检查点。

> I06语义边界更新：作者确认评价／拒绝／修改三类行为；Prompt i06-4已补充，独立6条开发样本的固定输出服务核验通过，全量314项仍通过。新增真实调用0、无新版识别成绩；原DEV60与HOLDOUT30未改，默认V1。 [评价与修改边界实施证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-feedback-boundary/README.md>)。下文保留历史检查点。

> I06差例修复：D27a未完整修订诉求可进入追问；新改口不继承旧修订要求。全量314/314，旧解析器120/120历史回放一致；新解析器离线仅D27a由错误变追问。新增真实调用0，默认V1；两轮真实成绩保持原样。 [不完整修订诉求修复与证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-incomplete-revision/README.md>)。下文保留历史检查点。

> I06新旧Prompt真实对照：同DEV60条单轮，动作52→55/60、联合48→51/60；误修订决定3→0/49，但有3条动作退步，追问17→18/60。标签仍AI_DRAFT，默认V1。新授权60次已用完；下一步审查未完整修订诉求的追问契约与标签分歧，不自动再跑。 [同开发集真实对照](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-prompt-comparison/README.md>)。下文保留历史检查点。

> I06真实探索更新：deepseek-flash开发集60/60次已完成，59条合法输出；对照AI_DRAFT标签，动作52/60、联合48/60。发现两条已确认先追问请求被误判修订及一条缺目标结构错误。未执行稿件写入，默认V1。下一步复核13条差例与语义边界；本轮60次授权已用完。 [首轮报告](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-exploration/README.md>)。下文“尚无真实调用”为此前离线阶段检查点。

> 当前 I06：离线评测工具与 60 开发／30 保留候选标签草稿已落地；全量 302/302（新增16项），20组既有提交 gate 通过。标签均 AI_DRAFT，尚无独立人工保留集或真实 V2 质量成绩。默认 V1；正式数据7文件、Git索引及既有源码／资源不变。下一步复核标签与真实基线，不强制引入 I07，也不阻塞章节主线。 [I06 使用与边界](docs/outline-routing-evaluation-i06.md)。下文阶段数量保留历史检查点。


Java 17 编译目标的 Spring Boot 单体学习项目。当前已有作品、作品会话、要求确认、大纲版本及审阅入口，以及正文／候选练习；V2 意图理解已有可显式启用的离线路径；有状态澄清、Harness 与章节生成仍按路线推进。

## 找文件

先找功能，再找具体职责。小功能直接放类；文件较多或职责独立时再增加子包，不要求每个功能都有完整的 controller/service/model 目录。

| 要找的内容 | 代码位置 |
| --- | --- |
| 作品创建、查询 | [writing/work](src/main/java/com/shinianjava/writing/work) |
| 创作要求模型与 HTTP 入口 | [writing/requirement](src/main/java/com/shinianjava/writing/requirement) |
| 要求来源检查、状态保存与提交保护 | [application/requirement](src/main/java/com/shinianjava/application/requirement) |
| 创作讨论回复流程 | [application/discussion](src/main/java/com/shinianjava/application/discussion) |
| 大纲版本与采用业务规则 | [writing/outline](src/main/java/com/shinianjava/writing/outline) |
| 大纲审阅入口、协调流程与组合配置 | [application/outline](src/main/java/com/shinianjava/application/outline) |
| 大纲意图分类与语义结果 | [agent/routing/outline](src/main/java/com/shinianjava/agent/routing/outline) |
| 意图评测器、样本结构与报告结构 | [evaluation/outline](src/main/java/com/shinianjava/evaluation/outline) |
| 正文、正文版本与候选审阅 | [writing/story](src/main/java/com/shinianjava/writing/story)、[writing/candidate](src/main/java/com/shinianjava/writing/candidate) |
| 统一写作快照与文件保存 | [writing/snapshot](src/main/java/com/shinianjava/writing/snapshot) |
| 作品会话与消息 | [conversation](src/main/java/com/shinianjava/conversation) |
| DeepSeek HTTP 通信与模型异常 | [llm](src/main/java/com/shinianjava/llm) |
| 全局 HTTP 错误结构与转换 | [common/web](src/main/java/com/shinianjava/common/web) |
| 旧独立聊天与演示 | [conversation/legacy](src/main/java/com/shinianjava/conversation/legacy)、[demo](src/main/java/com/shinianjava/demo) |

完整职责、关键类和设计模块对应关系见 [代码地图](docs/code-map.md)。自动测试与主代码按相同功能包组织；`target/` 是构建产物。IntelliJ 可用 `Ctrl+N` 按类名查找。

这些包仍属于同一个 Maven 工程和 Spring Boot 进程。尚未实现的 Agent 循环、runtime、章节、素材库不建立空包。

## 启动和测试

1. IDE 配置 JDK 17，重新加载 Maven 工程。
2. 在运行配置设置环境变量 `DEEPSEEK_API_KEY`，不要把密钥写入源码或请求样例。
3. 启动根包中的 `ShinianJavaApplication`，默认访问 `http://localhost:8080`。
4. 打开 [requests.http](requests.http)，按顺序创建作品、会话并发送作者消息。旧练习请求在 [http/legacy.http](http/legacy.http)。

```powershell
.\mvnw.cmd test
```

包迁移后首次构建可执行 `.\mvnw.cmd clean test`，避免旧 class 残留。离线执行可加 `-o -B -ntp`，前提是 Maven 缓存已有依赖。自动测试使用受控模型，不发起真实 DeepSeek 调用。本次目录迁移在 Java 23.0.2 JVM、release 17 编译下完成 142/142 测试，不等于已经在 Java 17 JVM 重新验收。

## 当前接口与状态边界

讨论回复：`POST /works/{workId}/conversations/{conversationId}/replies` 不需要 Body，成功返回 201 与 assistant 消息；它会真实调用模型。回复服务组合原灵感、当前要求和消息快照，模型调用在锁外；消息或要求变化后，迟到回复返回 409。

要求确认：`PUT /works/{workId}/requirements/{key}` 接收 `value`、`sourceConversationId`、`sourceMessageIndex`；来源必须是本作品会话中存在的作者消息。`GET /works/{workId}/requirements` 查询当前有效要求。同作品不同会话共享要求；每次确认递增要求版本。

会话大纲审阅：`POST /works/{workId}/conversations/{conversationId}/outline-review` 必须提供版本：

```json
{"targetOutlineVersion": 1, "revisedOutlineContent": null}
```

版本号取作者正在看的稿件。缺失／非正数返回 400，目标不符或模型期间大纲、消息、要求变化返回 409。模型在锁外运行，提交按“要求 → 会话 → 写作快照”复核并保存；保存失败不发布新内存状态。修订仍需调用方提供完整稿件，没有自动生成修订稿。规则分类器默认保守追问，真实分类开关为 `deepseek.outline-intent.enabled`。

Work、作品会话、要求仍在内存中；旧 Story／候选及新大纲历史由统一 `data/writing-snapshot.json` 保存。退役的旧双文件存储类和原数据仍保留。单 JVM 提交保护不提供跨进程事务、完整幂等、重启恢复或模型付费去重。作品归属检查也不等于用户身份认证。

新增 I03 V2：多意图／关系契约、严格 JSON 与来源校验、业务策略和稳定 reasonCode；两类复合请求按作者规则先追问。原接口响应字段保留，增加 understanding 与 decision.reasonCode。单独启用需同时配置 enabled=true、schema-version=v2；默认仍为 v1，disabled 时不调用模型。完整配置、错误与限制见 [V2 工程说明](docs/outline-routing-v2.md)。V2 真实理解质量尚未评测。I04 已补带身份 V2 请求的有状态澄清与进程内重复操作处理，完整 Trace 待 I05。

本次 clean test 共 219/219（新增 77 项），Java 23.0.2 JVM、release 17；7 个正式数据文件哈希不变。旧分包的 142 项为历史检查点。

## 规划与证据

统一学习目录：`D:/InfiniteChat/shinian-java-learning/`。

- [目录迁移与验证](<D:/InfiniteChat/shinian-java-learning/package-module-split/README.md>)
- [I01/I02 版本保护证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i02/README.md>)
- [意图识别与任务路由方案](<D:/ShiNian/docs/planning/拾念架构/模块设计/19-意图识别与任务路由.md>)

- [I03 实现与验证](<D:/InfiniteChat/shinian-java-learning/intent-routing-i03/README.md>)

## I04：回答关联哪个问题

新审阅格式增加 operationId、sourceMessageIndex；回答再带 clarificationId。后端绑定原目标／要求／消息，旧问题不能确认新稿；相同操作回放原结果，处理中或换负载返回 409。问题和操作记录重启丢失，不提供跨重启幂等。原格式保留，V1 默认未切换。

当前 clean test 为 254/254，I04 新增 35 项；Java 23.0.2 JVM、release 17，7 个正式数据文件未变，未调用真实模型。上文 142／219 为历史检查点。

[I04 使用与限制](docs/outline-clarification-i04.md) · [独立手动请求样例](http/outline-clarification-i04.http) · [验证证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i04/README.md>)。


## I05：路由事实与离线回放

当前 V2 带身份操作返回 routingTraceId，轨迹关联原输入、候选／Prompt／策略版本、理解、业务决定、阶段耗时和实际提交结果。查询与手动导出不调用模型；导出样本可重新解析／校验与运行策略，始终不采用或修订稿件。未导出轨迹重启丢失，token／费用未知；只有本地作品／会话归属检查，无用户认证。

当前 clean test 286/286，I05 新增 32 项；7 个正式数据文件与 Git 索引哈希保持不变。Java 23.0.2 JVM／release 17；未运行真实模型。上文各阶段数量保留历史检查点。默认 V1 不变，下一项 I06 独立 V2 标注与真实对照。

[I05 说明](docs/outline-routing-trace-i05.md) · [无需密钥的演示回放](http/outline-routing-i05.http) · [验证证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i05/README.md>)。


## I06：路由评测入口

`scripts/run-outline-routing-v2-evaluation.ps1` 默认仅做策略 fixture，不需密钥或后端服务。真实模式必须显式开关、固定模型和调用上限；候选标签待人工复核，不把 60/60 策略匹配写成模型准确率。结果独立存到项目相邻的 shinian-java-evaluation-runs，避免 Maven clean 清除。详见 [I06 工程说明](docs/outline-routing-evaluation-i06.md)。


## 首份待审大纲生成入口

POST /works/{workId}/conversations/{conversationId}/outline-generation，携带operationId与sourceMessageIndex。首稿无需启用V2，已有大纲则走审阅／修订入口；自然语言修订／采用仍需V2。FirstOutlineGenerationController、GenerateFirstOutlineRequest、FirstOutlineGenerationService、FirstOutlineInput、FirstOutlineGenerator、DeepSeekFirstOutlineGenerator均位于application/outline/generation。生成不追加会话回复，不自动采用。这是明确的生成命令，自动信息充分性判断和意图路由首稿识别尚未实现。当前全量会话输入，操作仅在内存；首稿没有接入意图路由轨迹／回放。[首份大纲生成记录](<D:/InfiniteChat/shinian-java-learning/first-outline-generation/README.md>)。体验样例：[first-outline-generation.http](<D:/shinian-java/http/first-outline-generation.http>)。


## 首稿前的语义推进

POST /works/{workId}/conversations/{conversationId}/creative-turns，携带operationId与sourceMessageIndex。CreativeTurnController／Service协调，CreativeTurnInterpreter及DeepSeek实现提出四种下一步建议，CreativeTurnDecision／Result承载结果，均位于application/discussion/creation。首稿生成复用FirstOutlineGenerationService.generateFromSnapshot，不重新取最新依据。新入口不依赖旧审阅V2开关；已有大纲改用版本审阅，不与旧replies同时处理同一消息。ASK_REQUIREMENT_CHANGE不自动写要求，仍需显式PUT确认；原话校验不证明语义正确。本轮尚无真实质量成绩或新轨迹回放。[创作讨论语义推进记录](<D:/InfiniteChat/shinian-java-learning/creative-discussion-routing/README.md>)。体验样例：[creative-discussion.http](<D:/shinian-java/http/creative-discussion.http>)。


## 对话确认要求变更

首稿前的ASK_REQUIREMENT_CHANGE现返回requirementQuestion及具体旧值→新值，creative-turn-v2／creative-turn-2新增requirementChanges，不兼容旧创作讨论模型JSON；这不改变旧大纲审阅schema与默认V1。回答走POST /works/{workId}/conversations/{conversationId}/requirement-change-answers，必须携operationId、questionId、sourceMessageIndex。新模块application/requirement/change含RequirementChange／Question／Registry、RequirementAnswerDecision／Interpreter、RequirementChangeAnswerRequest／Result／Controller／Service。独立requirement-answer-v1及requirement-answer-1解释确认／拒绝／澄清。确认通过WorkRequirementService.confirmReplacements整组替换（1至8项已有要求，版本只增一次），随后CreativeTurnService.advanceFromSnapshot沿确认后快照继续判断，复用首稿冻结入口。CONFIRMED_CONTINUATION_FAILED表示要求已保存、后续失败；新ID仅续办，旧ID回放，依据变化409，不改成最新要求重试。所有模型调用锁外；提问与操作有界、仅内存。体验见[requirement-change-confirmation.http](<D:/shinian-java/http/requirement-change-confirmation.http>)。当前网页尚未接入，未执行真实验收，不以42项固定输出测试冒充语义准确率。[要求变更确认与后续推进](<D:/InfiniteChat/shinian-java-learning/requirement-change-confirmation/README.md>)。


## 确认后续办失败的诊断补充

真实样例的新operationId执行耗时12475ms后返回CONFIRMED_CONTINUATION_FAILED；要求已保存，但旧错误结构没有具体阶段，不能认定是超时或长度上限。现由ModelCallException携带FailureCode与Stage，完整性检查及创作判断解码赋予类型；DeepSeekCreativeTurnInterpreter标记CREATIVE_DECISION，DeepSeekFirstOutlineGenerator标记OUTLINE_GENERATION。ContinuationError在status／code／message之外新增stage／causeCode／detail，固定描述不回传模型原文或异常原文，日志只保留提问ID和分类。没有改提示词、模型、1024输出上限、要求确认或重试策略。新增10项离线边界测试，全量478项通过；这仅验证诊断路径，不能声称历史模型失败已修复。新代码需重启体验服务生效，重启丢失内存作品／会话／提问，HTTP样例从第1项重建。[续办失败诊断记录](<D:/InfiniteChat/shinian-java-learning/requirement-continuation-diagnostics/README.md>)。


## 确认保存与下一步判断的上下文衔接

新真实响应为CREATIVE_DECISION／INVALID_REQUIREMENT_CHANGE，要求版本2已保存，尚未进入大纲生成。未保留原模型JSON，不能认定具体是重复旧变更或哪条字段规则。代码检查发现后续输入缺少明确的保存确认记录，现由后端在原子保存后创建ConfirmedRequirementChange（提问、会话、作者回答位置、前后版本、整组变更），随FirstOutlineInput同时交给判断和生成。历史oldValue不是当前有效值；requirements快照仍是依据。creative-turn-3提示词明确已完成变更无需重确认；非变更动作的两个数组仍须为空，作者另提其他冲突仍可追问。输出schema仍creative-turn-v2，未修改旧大纲审阅schema或默认V1。新ID续办保持原记录并核对作品、要求、消息及大纲，不重复保存。10类要求字段错误独立causeCode，保留严格拒绝和固定安全描述，无自动重试。新增12项离线测试，全量490项通过，相关122项通过；固定输出测试不构成语义准确率，工具真实调用0。下一步重启原独立体验服务后，从HTTP样例第1项重建内存身份，检查第8项真实结果。[确认后上下文衔接修复记录](<D:/InfiniteChat/shinian-java-learning/requirement-confirmation-handoff/README.md>)。


## 从真实截断问题引入按任务配置的输出预算

用户新响应阶段为OUTLINE_GENERATION，原因OUTPUT_TRUNCATED，要求已经保存。本次已通过下一步判断，但模型finish_reason=length，完整性检查正确拒绝残稿。代码原来所有调用写死max_tokens=1024；现增加deepseek.outline-max-output-tokens，默认8192，仅首份完整大纲及完整修订稿显式使用。DeepSeekClient新增带预算的complete重载，原complete/chat仍1024；不改变提示词、模型、超时或自动重试策略。非正数预算启动失败，截断仍不得保存；8192是初始上限，非最优值或固定费用，更不等于汉字数。新增6项测试，相关152项、全量496项通过；既有衔接测试核对提议/确认/判断1024、生成8192。固定响应验证预算传递与执行边界，不是语义质量或实际完整生成成绩，工具真实调用0。下一步重启原独立体验服务，从样例第1项重建内存身份，观察第8项实际结果。[大纲输出预算修复记录](<D:/InfiniteChat/shinian-java-learning/outline-output-budget/README.md>)。


## 要求确认后生成大纲：单次真实验收通过

用户报告成功，核对IDE保存的真实响应：CONFIRMED，confirmedRequirements.version=2，nextTurn.decision.action=GENERATE_OUTLINE，outline.version=1，status=PENDING_REVIEW，continuationError=null。内容仍待作者审阅，没有自动采用。此样例验证当前确认记录衔接与大纲预算配置下的一次完整执行，不证明所有表达均能正确识别、8192为最优预算或跨重启恢复。没有新增助手模型调用或自动采用，没有修改业务代码。下一步复用已有大纲审阅／修改／明确采用路径，再推进平台格式与章节主线，不把本次生成成功直接当作允许开始正文。[要求确认链路真实验收](<D:/InfiniteChat/shinian-java-learning/requirement-confirmation-live-acceptance/README.md>)。

</details>
