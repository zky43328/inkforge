# 拾念代码地图

> 2026-12-25 M4a 实施更新：日常对话已接入旧讨论原词检索、当前故事记忆定向回查和指定章节版本原文回看，复用 DialogueAgent／ToolLoop。区分当前采用、依据失效、待审、历史；回查中及回复提交前复核章节修订号与记忆状态。只读检查不登记提取任务、不调用提取模型。211 项离线＋41 项隔离 MySQL／HTTP／Chrome 检查通过，失败／错误／跳过 0，打包成功。本批为 M4a，M4b 作者确认纠正／失效／重建管理仍待实施，不能标记 M4 整体完成。已集成源码，未部署 8082，默认提取关闭，真实模型调用 0。[实施记录](<D:/InfiniteChat/shinian-java-learning/memory-m4/README.md>)。




> 2026-12-25：主对话恢复到网页 Studio → 自研 Agent／Harness → ModelClient；本轮不更改回复 Prompt 或生成许可。自由对话诊断计划见 [模块 31](<D:/ShiNian/docs/planning/拾念架构/模块设计/31-自研自由对话诊断与改进计划.md>)。



## 当前入口和阅读顺序



| 要找的功能 | 从哪里读起 |

| --- | --- |

| 可选外部宿主接入（默认关闭） | `.agents/skills/shinian-studio` 保留原接入说明；`agent.host.enabled=false` 时不注册外部宿主服务与接口；`application/host/HostWritingService` 接受外部完整稿件与明确命令，校验读取依据，在同一事务保存消息、版本和回执；不调用模型或原意图识别链。见 [接入说明](codex-host.md)。 |

| Studio 自然对话 | `application/studio/StudioDialogueService` 接收作者消息、处理待答状态，调用 `agent/harness/DialogueAgent` 生成普通讨论回复。首稿前的讨论入口在 `application/discussion/creation/CreativeTurnService`。 |

| 运行循环和只读工具 | `agent/harness/ToolLoop` 管工具调用、预算与依据复核。`DialogueTool` 是日常讨论的只读工具登记接口。`agent/tool/outline/AcceptedOutlineTool` 读取已采用大纲。 |

| 本地短篇案例检索 | `agent/knowledge/StoryCaseLibrary` 只读取配置根目录下系列的清洗稿 TXT，构建内存关键词片段索引；`agent/tool/cases/SearchStoryCasesTool` 通过原 `DialogueTool` 连接讨论。 |

| 大纲审阅 | `agent/routing/outline` 校验模型理解，`application/outline/routing` 转换成 `OutlineAdoptionDecision`，审阅流程据此调用 `writing/outline` 的版本服务。 |

| 平台方法与通用 Skill | `agent/skill/SkillCatalog` 读取 `resources/skills/catalog.txt`，`application/publication/PlatformProfileCatalog` 用 Skill 标识绑定平台选项。 |

| Prompt | `agent/prompt/BuiltinPrompt` 登记资源和版本，正文在 `src/main/resources/prompts/`。 |

| 逐章创作与持久化 | `application/chapter/ChapterService` 负责生成、修订、采用和续写，经 `ChapterStore`、`WorkCommitBoundary`、`OperationJournal` 使用原 MySQL 持久化实现。`WorkflowStore` 保存待答和续办状态。 |

| 模型、轨迹与评测 | `llm/ModelClient` 和 `llm/config/ModelRouter` 固定当前请求的模型；`runtime/tool` 记录工具运行，`runtime/routing` 记录大纲路由，`evaluation/outline` 回放历史。 |



Studio 的 `turns/{operationId}` 回执包含该次普通讨论的 `dialogueTrace`，可核对模型、提示词版本、稿件依据、调用次数与结束原因。



## 历史检查点与模块参考



> 当前进度：用户手动验收已成功，CONFIRMED／GENERATE_OUTLINE，要求版本2，产出第1版待审大纲，无continuationError。此为单次真实链路成功，不是准确率或稳定性指标；助手新增付费调用0，代码未改。下一步回到大纲审阅、修改与明确采用，再推进平台和章节。 [要求确认链路真实验收](<D:/InfiniteChat/shinian-java-learning/requirement-confirmation-live-acceptance/README.md>)。下文保留历史检查点。





当前已补充 I03 V2，布局沿用功能分包；新增类与阅读顺序见 [V2 工程说明](outline-routing-v2.md)。当前全量测试 219/219，分包记录中的 142/142 保留为历史检查点。







上方导航反映当前实现。下方包结构保留早期分包检查点。Java 根目录为 `src/main/java/com/shinianjava/`，测试根目录为 `src/test/java/com/shinianjava/`。这是同一个后端的功能分包，尚未拆分 Maven 子模块或独立服务。







## 按功能找文件







```text



com.shinianjava/



├── application/



│   ├── discussion/                  创作讨论回复的协调



│   ├── requirement/                 要求确认与提交保护



│   └── outline/                     大纲审阅入口、协调与配置



├── writing/



│   ├── work/                        作品 Work



│   ├── requirement/                 当前创作要求的数据和入口



│   ├── outline/                     大纲版本、状态与采用规则



│   ├── story/                       已有正文与正文版本



│   │   └── storage/                 保留的旧正文存储



│   ├── candidate/                   已有候选稿及合并审阅



│   │   └── storage/                 保留的旧候选存储



│   └── snapshot/                    统一快照与文件保存



├── agent/routing/outline/



│   ├── classification/              V1／V2 契约、适配、校验与旧临时规则



│   └── model/                       V1 分类、V2 阶段输入与理解结果



├── evaluation/outline/              离线评测、样本与报告



├── conversation/                    会话归属、消息及接口



├── llm/                             模型 HTTP 通信



├── common/web/                      统一错误响应



└── demo/                            学习演示



```







小模块不机械再建 service/model/dto 等目录；需要分开职责时再增加子包。旧的空目录可能仍在磁盘上，以本页列出的含源码包为准。根启动类 `ShinianJavaApplication` 保留，组件扫描范围不变。







## 大纲审阅：按执行顺序读







| 步骤 | 关键类 | 负责什么 |



| --- | --- | --- |



| HTTP 入口 | [OutlineConversationReviewController](../src/main/java/com/shinianjava/application/outline/OutlineConversationReviewController.java) | 接收作品、会话、作者正在看的版本与可选完整修订稿 |



| 冻结与协调 | [OutlineConversationReviewService](../src/main/java/com/shinianjava/application/outline/OutlineConversationReviewService.java) | 冻结作者消息、要求版本和大纲依据，组织受检提交 |



| 理解与提交分开 | [OutlineReviewService](../src/main/java/com/shinianjava/application/outline/OutlineReviewService.java) | evaluate 在锁外调用分类及策略；commit 才调用实际业务操作 |



| 理解作者意思 | [OutlineIntentClassifier](../src/main/java/com/shinianjava/agent/routing/outline/classification/OutlineIntentClassifier.java) | 返回分类建议，不能保存稿件 |



| DeepSeek 理解适配 | [DeepSeekOutlineIntentClassifier](../src/main/java/com/shinianjava/agent/routing/outline/classification/DeepSeekOutlineIntentClassifier.java) | 组合分类 Prompt、调用客户端、解析分类结果 |



| 业务允许的动作 | [OutlineAdoptionPolicy](../src/main/java/com/shinianjava/application/outline/routing/OutlineAdoptionPolicy.java) | 检查建议和大纲条件，决定采用、修订或追问 |



| 大纲版本入口 | [OutlineVersionService](../src/main/java/com/shinianjava/writing/outline/OutlineVersionService.java) | 校验作品，冻结版本依据并请求条件保存 |



| 原依据复核及保存 | [WritingSnapshotService](../src/main/java/com/shinianjava/writing/snapshot/WritingSnapshotService.java) | 同锁核对大纲历史，保存成功后发布内存快照 |



| 文件替换 | [FileWritingSnapshotStore](../src/main/java/com/shinianjava/writing/snapshot/FileWritingSnapshotStore.java) | 临时文件写入与原子替换 |







组合根为 [OutlineReviewConfiguration](../src/main/java/com/shinianjava/application/outline/OutlineReviewConfiguration.java)。分类语义类型在 `agent/routing/outline/model`；大纲状态、采用动作和决定在 `writing/outline`；流程返回结果和审阅请求在 `application/outline`。







例如问“为什么理解成修改”，看分类器；问“为什么不允许采用”，看采用策略；问“模型返回后写到了哪一版”，看协调流程、版本服务和快照提交。目录把这几个问题分开查找，不代表模型理解已经可靠。







## 其他流程从哪里开始







| 问题 | 首先查看 |



| --- | --- |



| 创建／查询作品 | [WorkController](../src/main/java/com/shinianjava/writing/work/WorkController.java)、[WorkService](../src/main/java/com/shinianjava/writing/work/WorkService.java) |



| 作品会话与消息来源 | [WorkConversationService](../src/main/java/com/shinianjava/conversation/service/WorkConversationService.java) |



| 创作讨论回复如何组合上下文 | [WorkReplyService](../src/main/java/com/shinianjava/application/discussion/WorkReplyService.java) |



| 要求来源为何合法、何时使旧回复失效 | [WorkRequirementService](../src/main/java/com/shinianjava/application/requirement/WorkRequirementService.java) |



| 正文的更新与恢复 | [StoryService](../src/main/java/com/shinianjava/writing/story/StoryService.java) |



| 候选的接受、拒绝与合并 | [CandidateService](../src/main/java/com/shinianjava/writing/candidate/CandidateService.java) |



| 分类与策略的离线统计 | [OutlineIntentEvaluator](../src/main/java/com/shinianjava/evaluation/outline/OutlineIntentEvaluator.java) |







`Work` 与旧正文练习的 `Story` 仍是不同模型，候选目前关联 Story。此次未重建内容模型或改写既有数据。`StoryDate` 虽沿用旧名称，实际承载正文与版本历史快照，因此归于 `writing/snapshot`。







## 设计模块与源码对应关系







设计文档按职责解释系统，代码包按实际功能组织，所以不是“一份文档建立一个包”。







| 架构模块 | 当前代码位置 |



| --- | --- |



| 02 HTTP 入口与错误处理 | 各功能 Controller，以及 `common/web` |



| 03 应用流程协调 | `application/discussion`、`application/requirement`、`application/outline` |



| 04 创作业务与版本审阅 | `writing/work`、`writing/outline`、`writing/story`、`writing/candidate` |



| 05 会话与作者要求 | `conversation`、`writing/requirement`、`application/requirement` |



| 11 模型协议与厂商适配 | `llm`；分类任务的 Prompt／解析适配在 `agent/routing/outline/classification` |



| 13 持久化与一致性 | `writing/snapshot`；旧存储保留于各功能的 `storage` |



| 16 测试评测与证据 | `src/test`、`evaluation/outline`、`scripts` 与独立证据目录 |



| 19 意图识别与任务路由 | `agent/routing/outline` 理解；`application/outline/routing` 生成业务决定；`application/outline` 协调提交；`evaluation/outline` 评测 |







Harness、运行恢复、素材库等尚未落地的能力不建立空目录。新增实际能力时再映射对应代码位置。







## 当前边界与后续约定







- Controller 接收请求，分类器理解意图，业务服务执行版本规则；分类器不直接持有写稿存储。



- 跨模块流程放在 application，避免继续挤入 writing/service。



- `OutlineAdoptionPolicy` 当前仍接收分类结果类型，统一快照服务仍包含既有正文／候选／大纲提交规则。这次是组织重构，没有宣称完成严格的依赖隔离或重写领域模型。



- 新的通用模型通信放 llm，具体任务的 Prompt 和解析留在对应任务适配中。



- 新增测试跟随被测功能。跨模块流程测试归 application，文件快照集成测试归 snapshot；不保留一个装全部测试的 service 包。



- 类名、方法、HTTP 路径、JSON 字段、配置及数据文件路径此次保持一致。旧双文件存储类保留供已有兼容调用和测试使用，没有重新注册为 Spring 存储 Bean。







迁移前后均通过 142 项测试；逐文件清单和验证见 [目录迁移证据](<D:/InfiniteChat/shinian-java-learning/package-module-split/README.md>)。







## I03 新增位置







- agent/routing/outline/model：OutlineRoutingInput、OutlineUnderstanding（内含意图、关系和证据类型）。



- agent/routing/outline/classification：OutlineIntentInterpreter、DeepSeekOutlineIntentInterpreter、OutlineUnderstandingValidator、OutlineModelOutputException。



- `application/outline/routing` 收纳 V2 的 `OutlineRoutingPolicy` 和 V1 的 `OutlineAdoptionPolicy`。



- application/outline：原协调流程按配置接 V1／V2，保持 I02 提交保护；结果新增 understanding。



- common/web：区分 MODEL_OUTPUT_INVALID 与 MODEL_CALL_FAILED。







当前只有大纲审阅阶段，直接提供全部 5 个阶段候选。V1 默认未变；V2 不走旧关键词冲突保护。I04 澄清状态与 I05 Trace 未因本次实现而完成。







## I04 新增位置：有状态澄清







| 问题 | 代码 |



| --- | --- |



| 问题目标、原要求与生命周期 | [conversation/clarification/OutlineClarification](../src/main/java/com/shinianjava/conversation/clarification/OutlineClarification.java) |



| 问题关联、操作登记、失效及条件提交 | [application/outline/session/OutlineReviewSessionService](../src/main/java/com/shinianjava/application/outline/session/OutlineReviewSessionService.java) |



| 模型接收的只读问题语境 | [agent/routing/outline/model/OutlineClarificationContext](../src/main/java/com/shinianjava/agent/routing/outline/model/OutlineClarificationContext.java) |







协调器仍属应用模块。问题模型归会话，语义输入归 agent；没有为一份设计文档建立一个巨型包。锁外理解、短锁提交复用 I02；内存操作结果不是 I05 Trace，也不支持跨重启恢复。字段、接口与阅读顺序见 [I04 说明](outline-clarification-i04.md)。







## I05 新增位置：记录事实与离线回放



| 职责 | 当前位置 |

| --- | --- |

| 只读模型观察回调 | agent/routing/outline/classification/OutlineRoutingObservation |

| 不可变轨迹、阶段计时、保留范围汇总 | runtime/routing |

| 按作品／会话查询和手动导出 | application/outline/trace/OutlineRoutingTraceController |

| 导出样本、纯解析／策略回放 | evaluation/outline/OutlineRoutingReplaySample、OutlineRoutingReplay |



I04 操作持有一条轨迹，重复请求复用原 ID。runtime 此次开始承载真实记录能力，尚未实现任务执行器／恢复。回放类没有模型实例或稿件写入依赖。字段与阅读入口见 [I05 工程说明](outline-routing-trace-i05.md)。





## I06：独立 benchmark 目录



evaluation/outline/benchmark 下按数据契约（OutlineRoutingDataset）、统计（OutlineRoutingBenchmark／Report）、证据运行（Run）和命令入口（Main）区分。它调用原解释器与纯策略，不调用应用协调／版本服务；真实稿件提交由 application/outline 测试单独验证。evaluation/outline-routing-v2 保存候选语料、标签说明、冻结摘要与提交 gate。详见 [I06 阅读顺序](outline-routing-evaluation-i06.md)。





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





## L09a：工具模型协议



llm/toolcalling 的 ToolCall／ToolMessage／ToolDefinition／ToolModelCompletion 保存运行内协议；ToolCallingModel 是后续 Harness 的模型端口，DeepSeekToolProtocol 编解码厂商消息；DeepSeekClient.completeWithTools 实现端口并复用共享 HTTP 发送。尚未执行业务工具或提供只读 HTTP。阅读顺序和 JSON 示例见 [L09a说明](tool-protocol-l09a.md)。新增 33 项、全量 529 项离线测试通过，真实调用 0。





## L09b—d：只读工具和HTTP



application/outline/question包含入口、协调和配置；agent/harness包含通用ToolExecutor／ToolLoop和失败；agent/tool/outline/AcceptedOutlineTool复用写作业务读取绑定采用稿；runtime/tool/ToolRunTrace返回本次执行事实。完整链路见[工程说明](readonly-outline-harness-l09.md)，[体验请求](../http/outline-questions.http)。全量566项离线测试通过；真实模型未验收，不自动采用／保存／追加消息。



## L10：待审提案工具与操作回执



application/outline/proposal集中请求／响应、严格HTTP、协调、当前进程操作登记及独立配置；agent/tool/outline/SubmitOutlineProposalTool只接完整content并调用绑定提交器。ToolLoop.runUntilSubmitted在保存成功后终止，原只读run行为不变。版本仍通过OutlineVersionService条件保存，不新建存储层。



全量621项离线通过，本轮新增55项；无新增真实模型调用。重复请求／同来源别名复用，响应丢失可查原操作；跨重启恢复尚未实现。阅读[工程说明](outline-proposal-harness-l10.md)，体验[HTTP请求](../http/outline-proposals.http)。新入口尚未接管普通创作讨论与审阅路由。



## L11 资料准备：知乎 Skill 资源



`src/main/resources/skills/` 下新增 `zhihu-yanxuan`、`zhihu-yanxuan-female`、`zhihu-yanxuan-male` 三套资源，每套含 `SKILL.md` 和 `references/format.md`。每次仅选一套；此为资料转换，Java选择／加载及正文链路未接入。[转换与边界](zhihu-platform-skills.md)。



## L11a：明确平台选择与受控 Skill 加载



`agent/skill` 启动校验并缓存三套独立 Skill；`writing/platform/PlatformSelection` 保存作品级配置历史及资源摘要；`application/publication` 提供准备查询、OPTION 选择、历史和当前进程操作回执。统一快照新增 `platformSelections`，旧写路径均传递原历史，保存成功后才发布内存。会话服务支持不虚构来源消息的明确点击。



自然语言 MESSAGE、采用后导航、体验页和正文输入组合尚未实现；当前准备状态不等于已向生成模型发送 Skill。[工程说明](publication-platform-l11a.md)，[无模型 HTTP 体验](../http/publication-setup.http)。



## L11b：自然语言平台选择



`agent/routing/platform`包含不可变输入／决策、解释器端口、DeepSeek严格适配、来源校验与固定错误。`application/publication`在短锁内冻结，锁外调用一次解释器，再核对原要求／会话／大纲历史／平台选择；OPTION与MESSAGE共用saveChoice。PublicationOperations新增来源别名、运行查询与安全失败释放，响应新增可空interpretation保存版本和证据。



L11b现已离线完成，上一节“自然语言尚未实现”为L11a历史状态。L11c采用导航／体验页／正文输入仍待实施；没有生成章节。[工程说明](publication-platform-l11b.md)，[自然语言HTTP体验](../http/publication-language.http)。



## L11c：采用导航、平台页面与正文输入



`OutlineController`采用成功通过Link返回作品准备查询；会话审阅仅实际ADOPT成功返回nextStep（setupUrl／experienceUrl），旧结果回放仍需重新查询。导航不依赖保存后的平台查询或模型。`static/publication-setup.html`及同名JS独立提供选项／自然对话、当前状态、结果核对和准备摘要；复用已有API，不替换旧index.html。



`agent/context/WritingContext`／`WritingContextAssembler`固定当前正式大纲、有效要求、平台revision及唯一Skill两文件。`application/publication/WritingContextService`短锁读取，`WritingContextController`提供只读GET writing-context；`commitIfCurrent`保留未来章节保存的原依据检查，尚无章节调用方。全量760项Java及16个模拟API浏览器场景通过，真实模型调用0；L12待实施。[工程说明](publication-platform-l11c.md)，[HTTP体验](../http/publication-context.http)。上述a／b章节保留历史交付边界。


> 2026-12-25：首个来源边界切片已实现并部署到 8082。讨论请求以应用程序选定的 `DiscussionTask` 替代完整判断器答复，明确内部任务来源；原作者／助手消息保留。103 项直接离线回归通过（失败／错误／跳过 0），打包成功，付费调用 0；部署后 17 张表摘要与模型配置核对一致。尚未证明创意或文风改善，ASK_DETAILS、无工具时的直接回复及生成许可规则未改。[实施与验证](<D:/InfiniteChat/shinian-java-learning/dialogue-task-boundary/README.md>)。

阅读本轮：`agent/harness/DiscussionTask` 定义固定内部任务，`DialogueAgent.discussionMessages` 将其标为应用派生；`CreativeTurnService` 与 `StudioDialogueService` 选择任务，分类器 reply 不再传给模型作为交流方向。工具能力门槛与直接回复分支保持旧行为。源码测试：`DialoguePathDiagnosisTest`（15 项）和其余五组直接回归（88 项）。


> 2026-12-25：已实现并部署“关键歧义澄清／明确要求核对／执行后结果说明”。六类现有Prompt复用版本化共享约定，studio-discussion-4修正internalTask来源描述；提交成功后的大纲、章节版本与状态答复沿用现有业务回执，不额外调用模型。9组134项直接离线检查和打包通过，失败／错误／跳过0；8082部署前后17张表摘要及模型配置一致，付费调用0。此为行为引导与工程回归，不能保证模型能发现自己的误解，作者体验尚待验收。[实施与体验案例](<D:/InfiniteChat/shinian-java-learning/dialogue-clarification-summary/README.md>)。


> 2026-12-25：工作台多模型配置已实现并部署8082。顶部列表可切换，设置内可新增／编辑／删除；保存非活动配置不自动切换，未保存编辑先提示保存。沿用ModelRouter请求级固定适配器，原请求继续用原模型。配置及活动选择保存本机无密钥JSON，环境变量引用重启可恢复，临时密钥只留内存；旧单配置API保留兼容。增加Qwen enable_thinking=false，预填原活动配置与官方百炼qwen3.8-flash（未替作者切换）。7组70项直接回归、真实Chrome编辑与后端重启两阶段验收通过；失败／错误／跳过0，付费调用0。部署前后17表摘要一致，当前活动模型配置保留。此项支持作者跨模型体验，不声称修复语义理解或改稿路由问题。[实施记录](<D:/InfiniteChat/shinian-java-learning/model-presets/README.md>)。


## 2026-12-25 专用回复层首稿前切片已部署

工作台首稿前 DISCUSS／ASK_DETAILS 与已有大纲普通 CHAT 统一使用 DialogueAgent.respond；ASK_DETAILS 使用应用选定的 CREATIVE_CLARIFICATION 任务纯文本追问，讨论按工具能力选择工具循环或纯文本，不再以工具可用为发言条件。这些分支不显示或转传分类器 reply／reason；原作者／助手历史保留。旧判断协议的 reply 字段与历史回执仍兼容，尚未删除该字段。

8组129项直接离线检查、打包通过（失败／错误／跳过0）；验证来源分离、无工具和空目录、重复回放、回复通信失败／空／截断、追问期间消息／要求／大纲变化、旧HTTP与生成待审边界。已集成并部署8082，重启前后17张表摘要、模型目录文件与活动选择一致，保留作者当前qwen-bailian；付费调用0。真实自然度尚待作者体验，不能据离线通过声称语义理解或文风改善。

成本：首稿前追问与无工具讨论由一次判断变成判断加专用回复；已有大纲无工具CHAT新增一次回复调用。章节讨论、要求变更确认及其后续办、协议reply字段移除另做切片；没有修改主动生成条件、采用权限或素材机制。模型仍可能误选生成动作，此项不等于修复过早生成。[实施、证据与体验范围](<D:/InfiniteChat/shinian-java-learning/dialogue-reply-layer/README.md>)。


阅读顺序：DiscussionTask.CREATIVE_CLARIFICATION 定义追问边界 → DialogueAgent.respond 选工具／纯文本 → CreativeTurnService 将 DISCUSS 与 ASK_DETAILS 转给专用回复 → StudioDialogueService.discuss 处理已有大纲CHAT → 原冻结依据检查与回执提交。Response仅包装回复和可选真实工具结果，不改变持久化schema。来源验证仍在原判断器，旧reply继续供本轮未覆盖入口与回执兼容。


## 2026-12-25 大纲修订后的对话反馈已部署

作者再次反馈改大纲只有版本通知。已核对：上轮首稿前／普通CHAT的专用回复层没有覆盖REVISE，工作台修订后仍用固定模板。本轮沿用OutlineDiscussionGenerator，在完整候选稿产生后传入真实旧稿、新稿、作者原话与冻结要求，使用版本化outline-discussion-2回应具体修改意图、解释实际差异；保存成功后由后端附上准确版本号与待审状态，旧稿保留且不自动采用。回复模型不承担保存，也不能自行改变执行许可。没有把全部改稿请求强制改成询问确认。

修订、回复均在提交锁／事务外；中间先复核依据，最终沿原条件提交。回复失败或期间依据变化不保存本轮候选稿，作者消息保留；同operationId回放不重复调用。每次工作台修订新增一次文本反馈调用，输入含新旧稿。原非工作台修订接口和历史回执兼容；章节、要求变更确认及过早执行判定仍未在此项修改。

8组138项直接离线回归及打包通过（失败／错误／跳过0），无收费调用。已集成部署8082，17表摘要、模型目录和活动qwen-bailian重启前后一致。固定模型验证接线、失败／并发和幂等；真实作者体验待验收，不声称修复模型理解或提升创意。[实施与检查证据](<D:/InfiniteChat/shinian-java-learning/outline-revision-reply/README.md>)。

阅读：OutlineReviewSessionService.reviewInternal（候选稿→说明→条件提交）→ OutlineDiscussionInput.revisedOutlineContent → outline-discussion-2 → commit（说明＋实际状态）。


## M1 会话接续摘要（2026-12-25）

- memory/conversation：ConversationDigest、逐字证据、覆盖范围／hash、存储端口与内存实现；storage 下是原生 MyBatis Mapper 和 MySQL 实现。
- application/memory：ConversationMemoryService 控制分段、一次准备一次调用、并发合并和安全降级；ChatConversationDigestGenerator 走 ModelClient 严格 JSON 协议。
- conversation/service/WorkConversationService.prepareMemory：事务外准备，提交回调复用完整会话快照 guard；模型不能在数据库事务内运行。
- agent/context/ConversationMemory：近期原文、有效摘要和未覆盖区间；FirstOutlineInput.modelReference 等模型投影不再发送完整历史，原 messages 仍供业务 guard 使用。
- db/mysql/V007__conversation_digests.sql、mappers/memory/ConversationDigestMapper.xml：增量迁移与显式 SQL／结果映射。自动摘要默认关闭，已存摘要可读；M2–M4 另行实施。

验收与部署边界：[M1 记录](<D:/InfiniteChat/shinian-java-learning/memory-m1/README.md>)。

## M2：采用章记忆与续写预算

工程已实现，未部署 8082；付费提取默认关闭，固定模型验证结果见 [实施记录](<D:/InfiniteChat/shinian-java-learning/memory-m2/README.md>)。

- `memory/chapter/ChapterDigest`：只描述某采用章版本；事件／章末状态／未决线索、认知框架、原文 hash 和引用位置。
- `application/memory/ChatChapterDigestGenerator`：统一模型接口、严格输出解析与原文引用检查，提示词 `memory/chapter/chapter-digest-1`。
- `memory/chapter/storage/MySqlChapterMemoryStore` 与 `ChapterMemoryMapper.xml`：显式 SQL、任务领取 token、全尝试编号去重；迁移 V008。
- `writing/chapter/storage/MySqlChapterStore.adopt`：采用和持久任务原子提交，从改版位置起失效。
- `application/memory/ChapterMemoryService`：来源及正式依据复核、事务外提取、显式重试、有效采用章视图、旧采用章补任务。
- `application/persistence/MySqlRuntimeLease`：已有数据库租约上恢复 RUNNING 为中断失败，不自动收费重试。
- `application/chapter/ChapterService`：读取该作品章节记忆；章节回执提交后最多处理一个任务。
- `application/chapter/ChatChapterModel`：原文优先，超限时紧邻前章与基础稿不变，以有效旧章摘要降预算，缺摘要拒绝；生成提示词 v4。
- `writing/chapter/ChapterModels.ModelInfo.history`：保存 FULL_TEXT／COMPACT 与实际输入章版本及 hash，旧数据缺此字段仍可读取。
- `application/memory/ChapterMemoryController`：作品级查看／处理／显式重试，无记忆管理网页。

测试入口：`MySqlChapterMemoryTest`、`ChapterDigestTest`、`ChatChapterDigestGeneratorTest`、`ChatChapterModelTest`。M3 人物／关系／知情范围等结构化投影仍待实施。

## M3：结构化故事记忆首版

已实现并集成源码，未部署8082，付费提取默认关闭。详见 [实施与边界](<D:/InfiniteChat/shinian-java-learning/memory-m3/README.md>)。

- `memory/story/StoryDelta`：稳定人物ID与别名、ATTRIBUTE／STATE／RELATION／KNOWLEDGE／EVENT／FORESHADOW、认知框架、故事时间、显式 SET／REMOVE 和原文证据。
- `memory/story/StoryIdentityCatalog`：只取本作品、来源章及以前的合法历史身份，不带旧事实，不引用后章身份；人物同名不自动合并。
- `memory/story/StoryProjection`：纯Java按连续采用前缀重建，输出可用性／缺口／冲突；明确知情与作者全知分开；角色输出剔除证据原文和身份目录。
- `memory/chapter/ChapterDigest`：新协议 v2 含 StoryDelta，旧 v1 缺 story 仍可读取，ChapterDigestView.legacyDigest 保留叙事摘要回退而不冒充结构化结果；新协议结果上限32KiB，旧迁移不改。
- `application/memory/ChatChapterDigestGenerator`：一次4096 token上限请求生成摘要和变化，模型 ref 由应用绑定为限定ID，严格解析／来源校验；Prompt `chapter-digest-2`。
- `application/memory/ChapterMemoryService.story`：冻结有效采用序列读取投影；提取要求较早章已完成，前后复核沿用M2，不另建任务或数据库。
- `application/memory/StoryMemoryController`：作品作者视图与明确角色知情的独立查询，400／404边界；未接入聊天回查工具或管理网页。
- `application/chapter/ChatChapterModel`：生成Prompt v5读取目标章前的storyMemory；16KiB可选投影不得挤占完整正文，OMITTED明确降级，完整来源不静默删除。

测试：`StoryProjectionTest`、`ChatChapterDigestGeneratorTest`、`ChatChapterModelTest`、`MySqlStoryMemoryTest`，并复跑M1/M2与逐章闭环。M4定向回查与纠错管理待实施；真实提取语义准确性仍待体验。

## M4a 定向回查阅读顺序

1. `agent/tool/memory/ConversationSearchTool`：在当前固定会话中原词查询；`ConversationHistoryTool`仍可按消息索引回看。
2. `application/memory/ChapterMemoryRecallService`：纯读取固定库和投影，持有来源与复核规则；复用`ChapterMemoryService.inspect`，不注册待办。
3. `agent/tool/memory/StoryMemoryTool`：作者侧分页查询七个分区；`ChapterSourceTool`：指定章节版本及UTF-16定位回看。
4. `agent/harness/ToolExecutor.verifyBasis`与`DialogueAgent.Response`：工具额外依据在每轮与最终回复提交前复核；不混入写入能力。
5. `prompts/studio/domain/studio-domain-7.md`引导只读询问进入CHAT；`studio-discussion-6.md`说明回查、来源和纠正边界。路由判断不负责生成作者看到的回答。

回查不是纠正。M4b作者确认、持久审计与重建管理未实现；本批未部署8082，也没有跑真实模型。


## M4b 记忆纠正阅读顺序

1. `application/studio/StudioDialogueService` 的 MEMORY 分支：独立动作判断；聊天澄清仍走 DialogueAgent。Studio 回执保留同一类型，不向 STUDIO journal 写入另一种结果。
2. `application/memory/MemoryTurnInterpreter`／`ChatMemoryTurnInterpreter`：严格四字段授权协议、当前作者证据、原会话待审ID，无reply字段。
3. `MemoryCorrectionGenerator`／`ChatMemoryCorrectionGenerator`：只基于原文提出完整v2候选，复用 `ChatChapterDigestGenerator.parse`；`MemoryCorrectionReview` 完整有界差异和原文位置。
4. `MemoryCorrectionService`：模型在事务外；提案与回复同事务；确认复核后应用、下游失效、重聚合、审计与Studio回执同事务。REBUILD无模型，REEXTRACT沿用原入口；DISCUSS不写。
5. `memory/chapter/MemoryCorrection`／`MemoryCorrectionStore`／`storage/MemoryCorrectionMapper.xml`：V009审计、每作品单待审提案、来源hash及冻结状态；历史effective由当前来源计算。
6. `ChapterMemoryService` 与 `ChapterMemoryMapper.xml`：STALE仅显式重试，成功纠正不可普通重试覆盖；完成和失败均复核运行token。`ChapterService.guard`额外复核冻结记忆视图，防止另一会话纠正期间仍保存旧记忆生成稿。
7. `MemoryCorrectionController`：只读作品审计分页／详情。Prompt版本 studio-domain-8、studio-discussion-7、memory-action-1、memory-correction-1。

测试：`MemoryTurnInterpreterTest`、`MemoryCorrectionGeneratorTest`、`MemoryCorrectionReviewTest`、`MySqlMemoryCorrectionTest`，同时复跑原记忆、工作流及章节浏览器闭环。源码未部署8082，固定模型通过不表示真实模型理解准确；证据见 [M4b记录](<D:/InfiniteChat/shinian-java-learning/memory-m4b/README.md>)。


物件线索边界：当前BuiltinPrompt.CHAPTER_DIGEST加载prompts/memory/chapter/chapter-digest-3.md；输出/持久化协议仍v2。独立物件留摘要，人物关联资源用人物subject；ObjectClueMemoryContractTest验证示例与严格解析一致。真实Qwen未复验，8082未部署。


当前章节记忆指导升级为chapter-digest-4：类别kind与框架frame分离，普通自述不判为谎言；StatementFrameMemoryContractTest检查可解析示例。解析器与v2协议保持。真实第二章仍因省略引文失败，8082未部署。


## 证据编号修复及真实续验收尾（当前状态）

已实现并集成13个可移植源码/测试/资源文件；主目录按SHA基线校验、备份后复制，Git索引未改变，现场付费验收夹具不进入主源码。新建ChapterEvidenceCatalog：程序按原文句段给出来源绑定的证据ID，模型只选evidenceIds，解析器回填原文及UTF-16位置。未知/重复/跨源编号拒绝，重复句子按选中位置绑定，Unicode与预算受限，不对改写引文做模糊修复。

提取采用chapter-digest-5，纠正采用memory-correction-2；模型返回协议chapter-digest-evidence-v1，持久化仍chapter-digest-2，无数据库迁移。旧quote协议解析保留供兼容回放，新模型链路不接受旧quotes字段。正文仍为事实来源，模型调用仍在事务外。

最新直接离线检查37项通过（含4项历史返回回放）；隔离MySQL检查26项通过（9+11+5+1）；另做只读重启恢复1项通过，额外模型调用0。打包exit0。证据见D:/InfiniteChat/shinian-java-learning/memory-m4b/evidence-id-fix/verification.json；这些是直接回归结果，并非新一轮全量测试。

真实Qwen续验新增8次调用、24951 token；累计12/12次、35087 token，无自动重试、未发送私人素材。第二章提取成功，三个人物ID延续；对话生成纠正提案及确认均COMPLETED，未确认时不应用，确认后审计生效、第二章记忆STALE、两章原文未改。之后历史问答使用路由和read_story_memory工具，最终组织回复被本地12次上限拦截，不能算历史对话验收通过。代理已停止，没有第13次上游调用。

额度耗尽后，关闭并重新打开隔离Spring/MySQL上下文，只读核对纠正记忆、有效审计、正文和STALE状态，恢复检查通过。原付费整链测试仍保留其失败证据；单独的只读恢复通过不覆盖历史对话失败。隔离库shinian_s02_test_memory_experience_1226保留验收进度，未对8082现用库迁移。8082仍PID15368、HTTP200，新版尚未部署。

仍未解决的语义问题：第二章中许照已获知援军真相，但投影仍同时保留第一章“误信援军明早就到”和第二章“获知真相”，两者均CURRENT、predicate不同，没有显式退役旧认知。证据ID仅保证引用确实来自原文，不保证事实理解和跨章状态更新正确。当前不能宣称记忆完整验收通过。下一项先设计并验证跨章认知/状态替代规则，再补历史问答验收；本批不静默修改语义投影规则，也不追加付费调用。


## 跨章认知更新：工程修复，真实模型待验（当前状态）

定位：旧提取器只有人物目录，没有前章认知状态；不同谓词（误信/获知真相）会保留为不同槽。进一步复现同章知识REMOVE与SET被误判为CONFLICT，测试先红后绿（cognition-red-projection.log）。新增目录契约先因缺少实现失败；新提示词契约先失败后补充指导。此前证据编号解决引文改写，本批处理认知更新，两者不是同一个问题。

新增KnowledgeTransitionContext，从目标章之前连续、有效且无冲突的已采用章节记忆派生CURRENT KNOWLEDGE目录，最多64条，不含旧原文引文；来源绑定作品、章、版本及hash。提取和作者纠正均接收priorKnowledge。REMOVE须精确匹配唯一旧条目的subject/predicate/target/value/frame/holder/time/storyTime，引用本章证据；歧义、不存在条目、来源不符和超限均拒绝，不靠模糊同义词删认知，不因遗漏清空。目录仍是派生状态，不是本章事实或角色全知授权。

投影先执行知识REMOVE，再处理SET，不依赖数组顺序；正文明确的认知转变可在同一槽先撤销再写入。其他STATE/RELATION等仍沿原规则，不扩大自动替代范围。原始章节及各章派生历史保留；撤销仅影响聚合后的当前认知。提取的短事务内冻结目录，模型调用在事务外，保存前重核目录及任务token；作者纠正仍先展示、确认后应用，并沿用冻结快照与下游失效规则。

BuiltinPrompt.CHAPTER_DIGEST升级chapter-digest-6；wire仍chapter-digest-evidence-v1，存储仍chapter-digest-2，无Flyway迁移。原生MyBatis/MySQL/Spring短事务结构保留。

直接离线回归56项通过（含4项旧返回回放），隔离MySQL回归28项通过，失败/错误/跳过均0，打包exit0。新增数据库测试验证上下文确实传入、旧认知移除、新认知和无关认知保留、错配撤销拒绝且不撤销正文采用、重启无额外模型调用。16个选择文件SHA基线校验、备份后集成；Git暂存区不变，付费现场夹具未集成。

本批新增真实模型调用0；累计仍12/12且封顶代理停用。尚未验证Qwen能稳定输出所需REMOVE：程序能验证来源和精确条目，不能单凭证据存在证明语义正确，模型仍可能遗漏撤销。历史真实验收数据不自动改写，需后续作者显式纠正或按规则重提取。历史问答仍待验；不能据工程回归宣称真实记忆闭环已全部通过。8082未部署、现用库未迁移。

关键阅读顺序：ChapterMemoryService.process准备前章目录 → ChatChapterDigestGenerator/ChatMemoryCorrectionGenerator传入priorKnowledge → KnowledgeTransitionContext.validate拒绝错删 → StoryProjection.build先撤销后写入 → ChapterMemoryService保存前复核。证据：D:/InfiniteChat/shinian-java-learning/memory-m4b/cognition-update/verification.json。


## 纠正历史只读对话补齐：固定模型通过，真实模型待验（当前状态）

复核上次真实call-11/12：作者问“查看记忆纠正历史，哪次已生效；只查看，不提取、不修改”，Qwen选择CHAT并请求read_story_memory.CHAPTERS。该工具不含纠正审计，不能证明纠正当前生效。原链路随后被12次预算保护拦截，因此没有真实历史回复成功记录；本批不改写该失败记录。

新增作者侧只读工具read_memory_corrections，自动接入现有DialogueTool目录，不改Studio工作流架构。仅接受offset/limit，固定当前作品，最多5条，严格拒绝额外/重复/尾随字段。返回审计编号、章/版本、sourceHash、状态、当前effective和来源会话消息索引，不发送小说全文或完整前后差异。APPLIED仅表示曾应用，effective才表示当前仍有效。工具只读取；不会提案、确认、重提取或修改正文。页结果固定并在工具后/最终回复前复核，历史变化则409，避免保存过时结论；空页NOT_FOUND、分页hasMore和输出预算均显式。

studio-domain-9明确“只查看、不修改”仍可归MEMORY.HISTORY；studio-discussion-8说明若走CHAT应使用只读审计工具，不能拿章节状态或会话确认替代审计。没有增加关键词强制路由，也没有让判断器兼任面向用户的回答。缺少工具/依据变动时应说明无法核实。

最新直接离线回归53项、隔离MySQL回归20项通过，失败/错误/跳过0，打包exit0。工具回归先因缺实现失败，完成实现后4项通过/指导1项失败，补充版本化指导并增加空页后直接回归全通过。新数据库验收强制CHAT，使用真实DialogueAgent/ToolLoop及数据库审计、固定两次模拟模型返回，验证读取→回复→保存回执→同ID回放→重启回放，正文/记忆任务/审计均不变；没有调用任何真实模型。已有纠正并发回归同时验证上游纠正后迟到的下游提取/生成无法保存。

7个选择文件经SHA基线检查和备份集成，Git暂存区不变；本批无迁移、无部署8082。新增付费调用0，累计仍12/12、代理停用。普通聊天历史链路现在有固定模型工程证据，但不等于真实Qwen的路由、工具选择和语言输出已通过；跨章认知更新和真实历史问答仍需有界验收。正文和此前真实验收数据未自动重写。

关键阅读：MemoryCorrectionHistoryTool.bind按页固定审计，execute仅输出有界元数据，verifyBasis复核实际查过的页；DialogueAgent将该检查带至最终回复提交；MySqlMemoryHistoryDialogueTest覆盖完整普通聊天回执恢复。证据：D:/InfiniteChat/shinian-java-learning/memory-m4b/history-readonly/verification.json。


## 追加真实验收：认知撤销目标时间错配，遇错停止（最新状态）

作者明确追加最多4次Qwen调用，累计上限由12调整为16，遇错即停、不自动重试。沿用shinian_s02_test_memory_experience_1226的两章虚构守城故事，不重跑第一章、不发送私人素材、不部署8082。验收代理以16次为累计硬上限。

实际新增1次调用、4804 token；累计13/16次、39891 token。第二章重提取返回FAILED，随即停止，未查询纠正历史，剩余3次未使用，代理已停止且预算blocked=true。不得把尚有额度理解成允许自动重试。

离线回放确认：JSON、枚举和证据编号均有效，模型也给出了许照旧误信的REMOVE；但前章目标的time=CURRENT、storyTime=null，被改成time=PAST、storyTime=昨天。KnowledgeTransitionContext.validate以“认知撤销必须精确引用唯一的前章条目”拒绝整份提取，没有错误保存，也没有对模型输出静默修复。该返回说明撤销目标与转变发生时间共用Fact字段的契约仍不稳，不能宣称跨章认知真实验收通过。下一步应拆开目标定位和变化时间，可用程序给出的旧认知编号定位，避免模型复制八个字段；本批只定位，不放宽校验、不追加调用。

RecordedMemoryResponseTest共5项离线回放通过；单独只读恢复1项通过，新增模型调用0。核对第一章已确认纠正记忆未变、两章采用原文未变、原审计仍唯一且当前生效、第二章任务FAILED；关闭并重开Spring/MySQL后状态一致。原付费测试exit1日志保持，不被只读恢复通过覆盖。

此前只读历史工具仍有53项直接离线和20项MySQL工程验收及打包通过证据；本轮没有执行真实历史问答。源码/提示词在这次付费失败后未修改，现场回放/恢复夹具不集成主源码，Git暂存区不变，8082未切换。完整证据：D:/InfiniteChat/shinian-java-learning/memory-m4b/experience/cognition-history-retest/verification.json。


## 旧认知编号撤销修复：工程回归通过，真实模型未重测（最新状态）

本批针对真实call-13已定位的目标时间错配实施最小修复。旧协议要求模型逐字段复制旧认知，模型将CURRENT/null改成PAST/昨天后被正确拒绝。现在输入priorKnowledge每项包含程序分配的id和knowledge旧条目；输出chapter-digest-evidence-v2新增story.retractions，每条仅targetId和本章evidenceIds。模型选择目标，程序还原旧条目全部字段并附上当前正文证据，再走原KnowledgeTransitionContext精确与唯一性校验。不会将旧字段模糊匹配、改写成过去时间或静默修复模型错误。

KnowledgeRetractionCatalog的编号绑定当前作品、章节版本、来源摘要和冻结的整个前章目录；来源或目录变化后旧编号不被新目录接受。未知/重复编号、额外字段、旧证据、未声明人物、绕过编号的KNOWLEDGE/REMOVE均拒绝；facts和retractions合计最多32条。章节提取和作者记忆纠正共用相同契约，分别使用chapter-digest-7与memory-correction-3。编号只保证准确定位，仍需模型判断本章证据是否支持认知转变，不宣称消除了语义错误。

内部持久化仍为chapter-digest-2和既有StoryDelta.Fact，无表结构迁移；旧持久化内容继续读取，旧模型输出仅保留显式回放解析，新生成不接受旧协议。原有模型调用在事务外、提交前复核冻结依据、失败不撤销正文采用、作者明确确认、审计与下游失效要求均保留。

测试先出现9项预期失败（程序尚未提供目标编号），实现后直接离线57项通过，另5项旧响应回放通过。隔离MySQL 32项通过，失败/错误/跳过0，打包exit0。数据库首轮32项中1项夹具提交完全无变化的纠正，被“没有可确认的记忆变化”正确拒绝；只改夹具补入有本章依据的摘要，复测通过，未放宽业务规则。新MySqlRetractionIdTest实际连接提取服务、真实生成器/解析器与固定ModelClient响应，覆盖撤销旧误信、保留无关认知、纠正待审不生效、作者确认、重启恢复，以及坏编号失败时原文/前章记忆不变。没有调用付费模型。

14个选择文件通过SHA基线检查、备份后集成D:/shinian-java，暂存区不变。未部署或重启8082，原PID15368保持。真实验收库本批未重提取；最近真实第二章结果仍为FAILED，历史问答真实模型仍未验收。累计付费调用保持13/16，blocked=true，代理未启动；剩余3次未使用。此前失败记录保留，不能将本批固定响应回归当成真实Qwen验收通过。

关键阅读：KnowledgeRetractionCatalog负责冻结目标；ChatChapterDigestGenerator.parseRetractions绑定目标并校验当前来源；ChatMemoryCorrectionGenerator复用相同协议；原ChapterMemoryService仍在短事务中复核前章依据。下一步是单独安排有界真实认知更新与纠正历史问答验收。证据：D:/InfiniteChat/shinian-java-learning/memory-m4b/knowledge-target-ids/verification.json。


## 编号撤销真实重测：新认知缺少知情者，遇错停止（最新状态）

作者在工程回归完成后回复“来”，本批手动沿用原累计16次授权，最多使用原余3次，不另增加上限、不自动重试。实际新增1次官方百炼qwen3.8-flash调用（call-14，4690 token），累计14/16次、44581 token；遇到第二章提取FAILED即停止，历史问答未执行，余2次未使用，代理停止、blocked=true，8082未更新。

这次JSON完整、finish_reason=stop、schema为chapter-digest-evidence-v2。模型选择了本次priorKnowledge中的有效targetId，并引用本章“许照这才知道……并不属实”的有效证据。离线原样回放验证该编号可还原旧条目的CURRENT/null，未再出现call-13的目标时间错配；这仅说明目标定位环节有效，不代表整份真实提取已通过。

整份结果被拒绝的直接原因：story.facts[0]输出kind=KNOWLEDGE、subject=林岚、frame=NARRATED，但holder=null。当前领域规则要求KNOWLEDGE必须明确知情者；程序以“故事变化字段、实体归属或来源无效”拒绝，不静默按subject补holder，也不保存部分有效条目。后续需要处理新认知输出契约的稳定性；本批只验收与定位，未修改生产代码、未自动重提取。

新增RecordedTargetIdResponseTest原样回放1项通过，独立只读重启恢复1项通过，均新增调用0。恢复夹具首轮比较JSON树与valueToTree时未通过，改为反序列化Audit[]后的完整类型相等比较后通过；正文、第一章记忆、审计与重启检查没有删减。数据库核对：两章已采用正文保持、第一章已确认纠正记忆保持、原审计唯一且当前有效、第二章任务FAILED；关闭并重开Spring/MySQL后状态一致。真实付费测试exit1日志仍保留，恢复通过不覆盖真实提取失败。

此前57项直接离线、5项旧响应回放、32项隔离MySQL和打包通过仍属于固定响应工程证据。本次真实重测没有通过完整提取，纠正历史真实问答也尚未通过，不可宣称记忆系统真实验收完成。本批只更新验收文档与私有夹具；私有夹具不集成D:/shinian-java，Git暂存区保持。完整记录：D:/InfiniteChat/shinian-java-learning/memory-m4b/experience/target-id-retest/verification.json。
