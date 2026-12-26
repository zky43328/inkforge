# 大纲意图路由 V2：当前实现与阅读顺序

> 当前进度：用户手动验收已成功，CONFIRMED／GENERATE_OUTLINE，要求版本2，产出第1版待审大纲，无continuationError。此为单次真实链路成功，不是准确率或稳定性指标；助手新增付费调用0，代码未改。下一步回到大纲审阅、修改与明确采用，再推进平台和章节。 [要求确认链路真实验收](<D:/InfiniteChat/shinian-java-learning/requirement-confirmation-live-acceptance/README.md>)。下文保留历史检查点。

> I06复核更新：两轮差例并集18条已归类，另存8条AI_DRAFT建议；用户确认条件讨论先解释待明确采用、引用改台词不明时保留拒绝并追问。Prompt i06-6／策略i06-3，全量328项通过（新增8），旧输出120份回放一致。新增真实调用0，无新版语义成绩，默认V1；当前RESPOND仍是路由，解释正文待接通。 [语义标签复核与条件讨论证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-semantic-review/README.md>)。下文保留历史检查点。

> I06多目标更新：Prompt i06-5要求按任务／目标保留诉求；策略i06-2在多目标追问展示作者原话及本次补充，不补造漏识别的意图。全量320项（新增6）通过，旧版本120份回放一致；当前规则离线3处预期差异。新增真实调用0、无新版识别成绩；默认V1，历史分数及旧DEV／HOLDOUT未改。 [多目标诉求保留实施证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-multiple-targets/README.md>)。下文保留历史检查点。

> I06语义边界更新：作者确认评价／拒绝／修改三类行为；Prompt i06-4已补充，独立6条开发样本的固定输出服务核验通过，全量314项仍通过。新增真实调用0、无新版识别成绩；原DEV60与HOLDOUT30未改，默认V1。 [评价与修改边界实施证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-feedback-boundary/README.md>)。下文保留历史检查点。

> I06差例修复：D27a未完整修订诉求可进入追问；新改口不继承旧修订要求。全量314/314，旧解析器120/120历史回放一致；新解析器离线仅D27a由错误变追问。新增真实调用0，默认V1；两轮真实成绩保持原样。 [不完整修订诉求修复与证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-incomplete-revision/README.md>)。下文保留历史检查点。

> I06新旧Prompt真实对照：同DEV60条单轮，动作52→55/60、联合48→51/60；误修订决定3→0/49，但有3条动作退步，追问17→18/60。标签仍AI_DRAFT，默认V1。新授权60次已用完；下一步审查未完整修订诉求的追问契约与标签分歧，不自动再跑。 [同开发集真实对照](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-prompt-comparison/README.md>)。下文保留历史检查点。

> I06真实探索更新：deepseek-flash开发集60/60次已完成，59条合法输出；对照AI_DRAFT标签，动作52/60、联合48/60。发现两条已确认先追问请求被误判修订及一条缺目标结构错误。未执行稿件写入，默认V1。下一步复核13条差例与语义边界；本轮60次授权已用完。 [首轮报告](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-exploration/README.md>)。下文“尚无真实调用”为此前离线阶段检查点。

> 当前 I06：离线评测工具与 60 开发／30 保留候选标签草稿已落地；全量 302/302（新增16项），20组既有提交 gate 通过。标签均 AI_DRAFT，尚无独立人工保留集或真实 V2 质量成绩。默认 V1；正式数据7文件、Git索引及既有源码／资源不变。下一步复核标签与真实基线，不强制引入 I07，也不阻塞章节主线。 [I06 工程说明](outline-routing-evaluation-i06.md)。下文保留此前阶段检查点。


当前已推进到 I05：带身份 V2 操作的内存轨迹、指定样本导出与纯解析／策略回放已实现，全量 286/286（I05 新增 32 项）。默认 V1 保留，无真实模型新成绩；详见 [I05 工程说明](outline-routing-trace-i05.md)。以下 I04／I03 数字保留历史检查点。

I04 检查点：有状态澄清与操作身份的进程内实现，全量 254/254（I04 新增 35 项）。默认 V1 保留，没有新增真实模型成绩。请求字段、问题生命周期与重试语义见 [I04 工程说明](outline-clarification-i04.md)。下文 I03 数字保留历史检查点。

I03 已完成离线实现及回归：142 项基线增加到 219 项，新增 77 项；0 失败、错误或跳过。本次未调用真实 DeepSeek，因此没有新的自然语言准确率或性能成绩。V1 为默认，V2 可显式启用验收。

## 这次在解决什么

旧三分类无法保留“先后”和“条件”，旧关键词冲突检查会把“不用修改，直接采用”也拦住。V2 将作者意思与后端动作分开：理解器提议语义及关系，来源检查验证模型引用，策略决定下一步，原 I02 提交边界核对依据并保存。

当前调用顺序：

```text
OutlineConversationReviewService 冻结版本、消息与要求版本
  → OutlineReviewService.evaluate 组装阶段输入
  → DeepSeekOutlineIntentInterpreter 调用模型并严格解析
  → OutlineUnderstandingValidator 核对原话与可访问目标
  → OutlineRoutingPolicy 决定动作
  → 原 I02 短提交：要求 → 会话 → 写作快照
```

模型等待期间不持有提交锁；返回后不重选最新稿。来源检查只证明引文存在、引用正确，不能证明模型的语义结论正确。

## 输入与结构契约

后端构造不可变 OutlineRoutingInput：完整当前大纲、明确目标版本、同作品冻结历史的版本集合、当前作者消息引用与原文，以及它之前最多 6 条消息。前文不是全部会话，6 条是当前简单选择，尚无最优上下文长度的实测。现阶段只有 OUTLINE_REVIEW：直接提供该阶段全部 5 个候选，不使用 Embedding。

HTTP 入口使用真实 user:<消息下标>，且原 I02 会话／角色检查仍在；直接 Java 兼容调用使用 user:current 临时引用。两者都不是跨重启稳定消息 ID，也不是用户身份认证。模型只看到后端提供的目标集合，不能凭空授予范围。

示例（作者当前消息为 user:42）：

```json
{
  "schemaVersion": "outline-routing-v2",
  "status": "UNDERSTOOD",
  "intents": [{
    "type": "ACCEPT_OUTLINE",
    "targetRef": "outline:3",
    "evidence": [{"messageRef": "user:42", "quote": "直接采用第3版"}]
  }],
  "relation": "SINGLE",
  "revisionRequest": null,
  "ambiguityCode": null,
  "confidence": 0.94
}
```

| 字段 | 当前约束 |
| --- | --- |
| schemaVersion | 固定 outline-routing-v2 |
| status | UNDERSTOOD、AMBIGUOUS、OUT_OF_SCOPE |
| intents | 1—5 项；类型为 ACCEPT_OUTLINE、REQUEST_OUTLINE_REVISION、ASK_ABOUT_OUTLINE、DEFER_OR_REJECT、UNKNOWN |
| targetRef | 具体意图必填，只能引用冻结历史中本作品的版本；UNKNOWN 可为 null |
| evidence | 每项 1—3 条；messageRef 必须是当前作者消息；quote 必须为该消息的连续原文，非空且最多 2000 个 Java 字符 |
| relation | SINGLE、SEQUENTIAL、CONDITIONAL、UNRESOLVED；SINGLE 恰为一个意图 |
| revisionRequest | UNDERSTOOD且含修订意图时必须非空；AMBIGUOUS修订意图可为null以等待追问。有文本须非空且最多4000个Java字符；无修订意图必须null。它是修改要求，不是完整大纲 |
| ambiguityCode | UNDERSTOOD 必须为 null；其余需枚举原因：MISSING_CONTEXT、CONFLICTING_INTENTS、CONDITION_UNMET、MULTIPLE_TARGETS、UNSPECIFIED、OUT_OF_SCOPE |
| confidence | 有限数字，范围 0—1；当前 0.8 仅沿用未校准基线 |

本地同时检查字段类型、必填且可为 null 的字段、枚举、关系与状态一致性、列表和长度上限、目标及来源。OUT_OF_SCOPE 必须为 SINGLE UNKNOWN、原因 OUT_OF_SCOPE；UNKNOWN 或 UNRESOLVED 不能声称已经 UNDERSTOOD。

使用 Jackson 严格拒绝重复键、额外字段、多个根对象／尾随内容；V2 也不接受 Markdown 包裹，原始输出上限 32768 个 Java 字符。Prompt 要求 JSON ＋ Java 本地校验，不宣称厂商原生 JSON Schema 或 function calling 已启用。模型厂商参数、max_tokens 和依赖均未调整。

## 理解怎样变成动作

下表是给定正确结构化输出后的策略结果；测试注入固定模型输出，不等于这些句子已经过真实模型理解验收。

| 例子／结构关系 | 策略与实际效果 |
| --- | --- |
| 不用修改，直接采用第 3 版；SINGLE ACCEPT | 指向正在看的待审稿时 ADOPT，提交原版本；V2 不运行旧关键词冲突规则 |
| 不要采用，先改结尾；SINGLE REVISION | REVISE；只有传入完整修订稿才新建待审版本，缺少正文返回 400 |
| 先修改第二幕，再给我看；SEQUENTIAL | ASK_CONFIRMATION / SEQUENTIAL_REQUEST；作者已确认先追问，即使请求带完整稿也不保存 |
| 可以采用，但第二幕还得改；AMBIGUOUS / UNRESOLVED | ASK_CONFIRMATION / CONFLICTING_INTENTS，不采用、不修订 |
| 如果改好了就采用；CONDITIONAL | 先追问，不向未来修订稿发放自动采用许可 |
| 反馈涉及多个版本 | 先澄清；旧版引用即使真实存在，也不能自动替换正在看的目标 |
| 这样写会不会更好；ASK_ABOUT_OUTLINE | RESPOND，表示应进入解释／讨论，无稿件写入；当前尚未生成具体解释回答 |
| 先不采用；DEFER_OR_REJECT | NO_CHANGE，暂缓本次操作；待审稿保留，不新增拒绝状态 |
| 好；AMBIGUOUS / MISSING_CONTEXT | 无有效问题时追问；I04 带身份请求可关联具体有效问题，详见专文 |

reasonCode 是当前策略返回的稳定原因字段，还不等于 I05 完整 Trace。分类、策略均不持有存储；只有协调流程进入 I02 已验证的条件提交。

## 兼容、配置与错误

原 OutlineIntentClassifier、分类器、规则及旧构造方式保留为 V1，默认不变。新增 OutlineIntentInterpreter 和 V2 策略；没有把旧 ADOPT／REVISE 输出伪装成具备完整 V2 来源／关系的结果。V2 严格拒绝旧 JSON，旧路径继续处理旧契约。

原响应 classification／decision／changedVersion 保留；新增 understanding 与 decision.reasonCode。V2 的 classification 是供旧客户端展示的有限投影：仅 SINGLE 明确采用／修订可投影，复合关系投影为 UNCLEAR。决策始终使用完整 understanding，不能拿投影再执行一次。

```yaml
deepseek:
  outline-intent:
    enabled: false
    schema-version: v1
```

需要单独验收 V2 时，在运行配置选择 enabled=true、schema-version=v2（或环境变量 DEEPSEEK_OUTLINE_INTENT_ENABLED、DEEPSEEK_OUTLINE_INTENT_SCHEMA_VERSION）。启用真实模型还需既有密钥配置；本次没有执行。enabled=false 时仍使用保守规则基线，即使 schema-version=v2 也不请求模型；非法版本配置在启动时失败。

旧 18 条评测脚本明确固定 V1 并在新报告标注 legacy-outline-intent-v1，避免继承外部 V2 环境变量而混算指标。本次仅做 PowerShell 语法检查，没有重跑付费评测或改写原成绩。

| 结果 | 对外行为 |
| --- | --- |
| 正常语义歧义 | 200，ASK_CONFIRMATION 与具体 reasonCode，无稿件写入 |
| 格式、来源、目标范围检查失败 | 502，MODEL_OUTPUT_INVALID，不按关键词降级 |
| 请求超时／通信／中断 | 502，MODEL_CALL_FAILED，保留线程中断标志 |
| 原大纲、消息或要求变化 | 409，不将旧建议套到新稿 |
| 保存失败 | 500，不发布新内存快照 |

异常不回显模型原始输出。HTTP 版本号仍为必填；接口路径和正式数据路径未改。

## 验证与后续

新增 77 项：解析／校验 41、策略 14、HTTP／并发 18、配置 4。全量 clean test 219/219，环境 Java 23.0.2 JVM、release 17；7 个正式数据文件哈希保持不变。测试含两个并行 V2 采用请求同依据只成功一次，以及模型期间大纲／消息／要求变化、保存失败、错误来源、虚构证据和未知版本；没有真实模型准确率结果。记录见[证据目录](<D:/InfiniteChat/shinian-java-learning/intent-routing-i03/README.md>)。

I04 已完成单进程内存问题登记、回答关联、失效与重复操作处理，仅适用于带身份的 V2 入口；未提供跨重启幂等。I05 已增加限定范围的进程内轨迹／样本导出／解析策略回放，不是整个 HTTP／Harness 的完整轨迹或提交重演；I06 尚无 V2 标注保留集及真实对照。解释回答与自动修订正文仍待后续生成能力。V2 不默认切换，真实回归门槛通过后再评估替换 V1。Work／会话／要求仍在内存，本次不是数据库事务或跨进程保护。

## 从这些类开始读

1. [OutlineRoutingInput](../src/main/java/com/shinianjava/agent/routing/outline/model/OutlineRoutingInput.java)：模型实际拿到什么。
2. [OutlineUnderstanding](../src/main/java/com/shinianjava/agent/routing/outline/model/OutlineUnderstanding.java)：怎样保留意图、关系、证据。
3. [DeepSeekOutlineIntentInterpreter](../src/main/java/com/shinianjava/agent/routing/outline/classification/DeepSeekOutlineIntentInterpreter.java)：Prompt、JSON 发送与严格解析。
4. [OutlineUnderstandingValidator](../src/main/java/com/shinianjava/agent/routing/outline/classification/OutlineUnderstandingValidator.java)：模型引用如何对照输入。
5. [OutlineRoutingPolicy](../src/main/java/com/shinianjava/writing/outline/OutlineRoutingPolicy.java)：如何决定动作及追问原因。
6. [OutlineReviewService](../src/main/java/com/shinianjava/application/outline/OutlineReviewService.java)：理解、策略与原依据提交怎样连接。


## 未完整修订诉求与解析版本

[不完整修订诉求修复与证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-incomplete-revision/README.md>)。当前decoder-2／Prompt i06-3允许AMBIGUOUS修订要求为空；旧decoder-1用于复现旧规则。通用追问策略未改，尚未生成定制问题。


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
