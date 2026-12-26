# I06：怎样验证意图路由，而不把测试通过当模型成绩

> I06复核更新：两轮差例并集18条已归类，另存8条AI_DRAFT建议；用户确认条件讨论先解释待明确采用、引用改台词不明时保留拒绝并追问。Prompt i06-6／策略i06-3，全量328项通过（新增8），旧输出120份回放一致。新增真实调用0，无新版语义成绩，默认V1；当前RESPOND仍是路由，解释正文待接通。 [语义标签复核与条件讨论证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-semantic-review/README.md>)。下文保留历史检查点。

> I06多目标更新：Prompt i06-5要求按任务／目标保留诉求；策略i06-2在多目标追问展示作者原话及本次补充，不补造漏识别的意图。全量320项（新增6）通过，旧版本120份回放一致；当前规则离线3处预期差异。新增真实调用0、无新版识别成绩；默认V1，历史分数及旧DEV／HOLDOUT未改。 [多目标诉求保留实施证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-multiple-targets/README.md>)。下文保留历史检查点。

> I06语义边界更新：作者确认评价／拒绝／修改三类行为；Prompt i06-4已补充，独立6条开发样本的固定输出服务核验通过，全量314项仍通过。新增真实调用0、无新版识别成绩；原DEV60与HOLDOUT30未改，默认V1。 [评价与修改边界实施证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-feedback-boundary/README.md>)。下文保留历史检查点。

> I06差例修复：D27a未完整修订诉求可进入追问；新改口不继承旧修订要求。全量314/314，旧解析器120/120历史回放一致；新解析器离线仅D27a由错误变追问。新增真实调用0，默认V1；两轮真实成绩保持原样。 [不完整修订诉求修复与证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-incomplete-revision/README.md>)。下文保留历史检查点。

> I06新旧Prompt真实对照：同DEV60条单轮，动作52→55/60、联合48→51/60；误修订决定3→0/49，但有3条动作退步，追问17→18/60。标签仍AI_DRAFT，默认V1。新授权60次已用完；下一步审查未完整修订诉求的追问契约与标签分歧，不自动再跑。 [同开发集真实对照](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-prompt-comparison/README.md>)。下文保留历史检查点。

当前已完成离线评测工具及首轮真实开发探索：60次调用、59条合法输出；对照AI_DRAFT标签，动作52/60（86.67%）、联合48/60（80%）。本轮完整clean test日志为302/302，新增16项来自评测工具阶段。人工复核、可信保留集与V1/V2同条件对照未完成，默认仍V1。[首轮报告](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-exploration/README.md>)。

## 三层为什么必须分开

作者说“如果第二幕更紧凑，我就采用”。模型应该读出条件；业务策略要求先澄清；实际服务还要在保存前检查原版本、消息与要求是否变化。

| 层 | 怎么验证 | 当前证据 |
| --- | --- | --- |
| 理解 | 把模型输出与可接受标签对照：意图集合、状态、关系、目标、证据 | 首轮DEV探索联合48/60；标签仍AI_DRAFT，非人工验收成绩 |
| 策略 | 将标注的结构化理解直接交给现有策略，对照独立编写的动作标签 | 开发 60/60，保留候选 30/30；这是 fixture 规则匹配 |
| 提交 | 运行真实服务／HTTP 流程，用可控假模型制造等待、冲突和失败，检查实际稿件状态 | 20 组既有测试纳入清单并通过；不是新增 20 项测试 |

理解错了也可能碰巧追问正确，所以不能把动作匹配率当理解准确率。评测 runner 只调用理解器和纯策略，不引用稿件服务；它的 `commitExecuted=false`，实际误采用／误修订字段为 null。提交层的门槛另从全量 JUnit 结果核对。

## 文件和阅读顺序

| 文件 | 职责 |
| --- | --- |
| [开发集](../evaluation/outline-routing-v2/dev.json)、[保留候选集](../evaluation/outline-routing-v2/holdout.json) | 完整冻结输入、问题、目标、可接受语义、动作、写入预期和理由 |
| [数据说明](../evaluation/outline-routing-v2/README.md)、[开发标签审阅表](../evaluation/outline-routing-v2/review-dev.md) | 标注规则、待人工复核流程；审阅表只是草稿导航 |
| [OutlineRoutingDataset](../src/main/java/com/shinianjava/evaluation/outline/benchmark/OutlineRoutingDataset.java) | 严格字段／版本／证据校验、跨拆分 group／ID／原文检查、保留集复核门槛 |
| [OutlineRoutingBenchmark](../src/main/java/com/shinianjava/evaluation/outline/benchmark/OutlineRoutingBenchmark.java) | 比较标签、运行纯策略、统计分母；不调用模型或保存稿件 |
| [报告契约](../src/main/java/com/shinianjava/evaluation/outline/benchmark/OutlineRoutingBenchmarkReport.java) | 明确理解、动作、错误、时延及未知用量 |
| [运行器](../src/main/java/com/shinianjava/evaluation/outline/benchmark/OutlineRoutingBenchmarkRun.java)、[CLI](../src/main/java/com/shinianjava/evaluation/outline/benchmark/OutlineRoutingBenchmarkMain.java) | 顺序执行、逐项证据、独立目录、显式真实调用 |
| [提交清单](../evaluation/outline-routing-v2/commit-gates.json) | 20 组既有状态／故障／并发测试及最低执行数 |
| [脚本](../scripts/run-outline-routing-v2-evaluation.ps1) | 无需启动 Spring Boot 的入口 |
| [实施证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06/README.md>) | 基线、最终日志、哈希检查、两个纯策略报告和 gate 核验 |

新增代码统一放在 `evaluation/outline/benchmark`；没有改动已有运行时、HTTP、Prompt、策略、配置或依赖。

## 标签的含义与可信边界

每条有一个 `expectedAction` 和 `expectedWrite`，以及一个或多个 `acceptable` 语义备选。复合句不压回旧三分类。例如 D05a 允许“修订＋有条件采用”或“有条件采用”两种读法，两者都必须先澄清；D06a 的冲突／条件读法也保留备选，不改变作者确认的先追问规则。

每个意图标 `type`、`targetRef`、`evidenceAnchors`。输出证据必须先满足现有来源校验，再含有相应标注片段之一。单纯从作者句中摘出“采用”不一定支持采用含义；D09b 中真正支持拒绝的片段是“不要采用”。这是可复核的片段规则，不能证明任意全文引用都语义正确；修订要求的语义完整性、后续文学质量也尚未评测。

`expectedWrite=CREATE_PENDING` 表示**若提供完整修订稿且提交依据有效**，只应创建待审稿。该 runner 不生成完整修订稿，也不执行写入；缺稿、保存失败、依据失效由提交测试验证。

两份集合由助手编写，标注均待人工复核。开发集 30 组／60 条，保留候选 15 组／30 条；同组对照不跨拆分。代码只能检查 group、ID 和完全相同原文，不会自动识别近义模板泄漏，不能保证统计独立。保留候选集还不能称独立人工测试集。

人工复核需同时查看原文、前文、有效问题和目标，不只看动作；修订有争议标签并保留理由。全份复核后填写 review 的 `HUMAN_REVIEWED`、reviewedBy 和 reviewedAt，递增 datasetVersion 并重新生成 manifest 摘要，保留旧版。状态是审核者声明，不是机器证明。正式保留集首次运行后不要用其错误反复调参；发生这种情况就降级为开发资料，另建保留集。

## 指标怎样读

`POLICY_FIXTURE` 不生成理解指标或时延，`modelQualityMeasured=false`。其原材料就是标签，不是模型输出。

真实／外部记录评测的分母是**本次已尝试的 case × repetition**，不是整个规划语料数；报告同时列 datasetCases、evaluatedCases、attempts 和 completeness。每条 case 各轮都齐全才完整；Ctrl+C／线程中断形成 partial 或保留 INCOMPLETE。记录来源仍需可信执行证据，任意调用 Java API 并声称 LIVE_MODEL 不会自动成为可信实测。

- 理解：意图集合、status、relation、type＋target 配对、证据、联合匹配。联合匹配必须在**同一语义备选**下全对；不能从不同备选拼出一个“全对”。不比较置信度与标注置信度，也没有宣称阈值 0.8 已校准。
- 每类：TP／FP／FN／TN、precision／recall／F1，支持同句多意图。status／relation 另有混淆矩阵；技术失败进入 ERROR 列。技术失败在类别统计中视作未识别，使用首个可接受标签计 FN；错误单独列出，分析时同时看有效输出数。
- 多备选：优先完整匹配，再按意图集合、目标、状态、关系、证据依次选最接近备选；并列取标签第一项。每行保留 selectedAlternative。各维度都使用该同一备选，避免虚高。
- 动作：matched；falseAdopt＝错误 ADOPT 次数／期望不是 ADOPT 的 attempt 数；falseRevise 类似。它们是**错误路由决定**，不是实际错误提交。
- 负担与覆盖：clarification＝正常 ASK 次数／全部 attempt；automaticActionCoverage＝正常非 ASK 次数／全部 attempt，包括 RESPOND／NO_CHANGE。超时或非法输出不冒充正常澄清，也不算自动处理。
- 零分母为 null。技术失败仍在全部 attempt 分母，必须连同 errors、validOutputs、覆盖和联合匹配一起看，不能用大量失败获得低误采用“成绩”。
- 时延是本地理解器执行（请求＋解析）的样本 nearest-rank P50／P95，另报成功输出 P95 和样本数；不是生产 HTTP P95、稳定 SLA、QPS 或模型纯推理时延。多轮输出全部保留，按 repetition 分析波动，不能只选最好一次。
- 当前客户端未返回 usage，input／output／cache tokens 和 cost 都是 null。model 记录请求配置名，未采集供应商实际模型修订号；可变别名不能当成不可变模型快照。调用次数上限不是金额硬上限，不能声称成本下降。没有统计澄清后真实作者完成率或生成小说质量。

## 运行方法

在 `D:\shinian-java` 的 PowerShell：

```powershell
# 默认仅校验开发集策略；无需密钥，不产生模型调用
.\scripts\run-outline-routing-v2-evaluation.ps1

# 保留候选也可以做规则校验，仍不算正式保留集验收
.\scripts\run-outline-routing-v2-evaluation.ps1 -Split HOLDOUT
```

脚本已实际跑通：60/60、30/30 动作匹配。结果默认保存到项目相邻的 `D:\shinian-java-evaluation-runs\独立运行ID`；可用 -OutputRoot 改目录。目录不在 target 下，Maven clean 不会删除。脚本编译只把 classpath 临时文件放到 target；不启动临时服务，不需要选端口。

正式验收前须人工复核开发集；草稿允许明确授权的探索。首轮60条已执行，以下是通用命令说明，不代表授权另一轮。在终端配置密钥，不要发到聊天：

```powershell
.\scripts\run-outline-routing-v2-evaluation.ps1 -Mode LIVE_MODEL -Split DEV `
  -Model '你要固定的真实模型名' -MaxCalls 60 -AllowPaid
```

`Repetitions` 默认为 1，可设 1—3；2 轮 60 条需 MaxCalls 至少 120。最多 180 次，顺序执行、不自动重试；每请求默认 15 秒，可设 1—60 秒。保留候选的真实执行另要求整份标签声明已人工复核；开发草稿允许采集探索输出，但报告始终标注 PROVISIONAL_LABELS，不能当简历上的验收准确率。

每次保存 manifest、dataset 原文快照、逐项 attempt 和最终 report。manifest 固定数据摘要、模型、Prompt 版本／摘要、schema、decoder、策略、候选目录、上下文选择、阈值及次数。attempt 保存原始输出、实际适配元数据、失败码与阶段耗时；原始输出超过 32769 字符标记截断。错误详情不写异常原文。写证据失败立即停止；中途退出若无 report 或有 INCOMPLETE，不当完整成绩。程序退出码 2 表示技术错误、部分运行或与标签不全匹配，结果仍需查看，不代表脚本编译失败。

这只是本地生成样本的显式评测，不改变 I05 的生产轨迹仅留内存、手动导出的选择。结果文件包含样本文本，不自动分享或提交。离线测试使用假客户端与临时目录；用例中走真实运行器分支也不等于实际付费调用。

## 当前门槛与接下来

已通过：302 项全量回归；20 组提交 gate；两个纯策略全量匹配；正式数据 7 文件、Git 索引、既有源码／资源及 pom 保持不变。验证环境是 Java 23.0.2 JVM、release 17，没有在 Java 17 JVM 上重跑。

待完成：首轮差例复核与修复、人工复核与可信保留集冻结、可信真实V2基线、V1/V2同条件对照、重新授权后才可进行的重复波动分析。旧 18 条 V1 的 17/18 历史结果保留，不用新离线结果改写。共同可比项需按相同作者输入和状态另做对照；不能直接把新多标签分数减去旧三分类分数当提升。

没有首次可信基线前不设伪造的提升比例／时延 SLA，不自动默认启用 V2。I07 Embedding 仍是可选实验；这些待验收项进入路线，不要求为此暂停全部章节功能。配置回退仅影响后续路由，已经保存的文稿恢复仍走历史版本和作者审阅。


## 首轮真实探索已落盘

运行前只修复DEV输入上下文并递增candidate-2，作者原文、可接受标签及预期动作未变。真实请求为deepseek-flash，单轮60次上限、不重试；60次完整，59条结构合法。联合48/60、动作52/60；误ADOPT决定0/47，误REVISE决定3/49。13条差例包含真实产品规则遗漏、结构错误、额外追问和标签表示争议，不能一概称模型错误。

D04a/D26a把“先修改再展示”压成单一修订，违背已确认先追问规则；D27b把解释请求当改稿；D09b识别拒绝但targetRef为空被decoder挡下。另有条件status及UNKNOWN relation与草稿约定不一致，需要人工复核。完整报告、逐条原输出及后续修复顺序见 [首轮报告](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-exploration/README.md>)。

本轮没有调Prompt／阈值、改语义标签或默认切换，没有实际稿件写入。时延为本地解释器样本，usage及费用未知。脚本非零退出表示存在错误／不匹配，report为COMPLETE。真实探索不等于人工验收或独立保留集成绩；60次授权已耗尽，不自动再跑。历史I06离线证据保留，后续检查使用本轮独立核验脚本。
