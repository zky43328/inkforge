# I05：路由轨迹、手动导出与离线回放

> 当前进度：V2带身份的REVISE已接通自动生成完整待审大纲，正常结束且依据未变才保存，不自动采用；旧完整稿请求兼容。全量368项通过（新增24），本轮未运行真实模型评测，默认V1。 [自动修订大纲记录](<D:/InfiniteChat/shinian-java-learning/outline-revision-generation/README.md>)。调用计数新增REVISION_MODEL_CALL，原说明保留历史检查点。

> 当前策略outline-policy-i06-3；回放显式支持i04-1、i06-2、i06-3，旧样本仍按原版本重现。条件讨论仅返回RESPOND、不重放采用。[语义标签复核与条件讨论证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-semantic-review/README.md>)。

> 后续回放兼容更新：当前策略outline-policy-i06-2；显式支持旧outline-policy-i04-1，按样本版本回放，未知版本拒绝。两轮120份历史输出核验通过；问题文本与旧源码对照，旧报告无该字段。[多目标诉求保留实施证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-multiple-targets/README.md>)。下文保留I05检查点。

> I06真实探索更新：deepseek-flash开发集60/60次已完成，59条合法输出；对照AI_DRAFT标签，动作52/60、联合48/60。发现两条已确认先追问请求被误判修订及一条缺目标结构错误。未执行稿件写入，默认V1。下一步复核13条差例与语义边界；本轮60次授权已用完。 [首轮报告](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-exploration/README.md>)。下文“尚无真实调用”为此前离线阶段检查点。

> 当前 I06：离线评测工具与 60 开发／30 保留候选标签草稿已落地；全量 302/302（新增16项），20组既有提交 gate 通过。标签均 AI_DRAFT，尚无独立人工保留集或真实 V2 质量成绩。默认 V1；正式数据7文件、Git索引及既有源码／资源不变。下一步复核标签与真实基线，不强制引入 I07，也不阻塞章节主线。 [I06 工程说明](outline-routing-evaluation-i06.md)。下文保留此前阶段检查点。

当前仅为 **V2 带身份且通过前置校验的操作**记录轨迹。用户选择完整依据先保存在进程内存，手动导出指定样本；未导出内容重启丢失。默认 V1 和原稿件保存方式保持不变。

本轮全量 clean test 286/286，基线 254，新增 32 项；没有调用真实 DeepSeek。Java 23.0.2 JVM、release 17，不等于已在 Java 17 JVM 验收。测试证明工程行为，不能证明语义正确率。

## 先理解这三个不同的结果

假设模型读完第 1 版大纲，返回“作者要求采用”。策略也决定 ADOPT。但等待模型时作者又修改了要求，提交因此返回 409。

| 记录 | 该例的内容 |
| --- | --- |
| understanding | 模型理解为 ACCEPT_OUTLINE，并引用本次作者原话 |
| decision | 策略建议 ADOPT，原因 EXPLICIT_ADOPTION |
| execution | 实际 FAILED / CONFLICT，没有产生 adopted version |

所以看到 ADOPT 不等于稿件已经采用。Trace 把原输入、理解建议、业务决定和实际提交结果关联在一起，便于排查“理解错、策略错，还是提交条件变了”。

## 当前调用链

```text
HTTP outline-review（V2 带 operationId / sourceMessageIndex）
  → I04 前置校验及登记操作，创建 routingTraceId
  → 冻结的 OutlineRoutingInput 和选择／策略版本进入轨迹
  → 模型适配器报告 MODEL_CALL
  → 保存原始输出（内存），报告 PARSE_VALIDATE
  → POLICY：记录策略动作及 reasonCode
  → COMMIT：复核原依据并保存或返回冲突
  → 记录 SUCCEEDED / FAILED 与实际产物版本

显式导出 sample
  → 从保存的原始输出重新解析 + 校验来源 + 运行原阈值策略
  → 返回与已记录理解／决定的比较，不调用模型、不执行 COMMIT
```

观察接口是显式方法调用，不使用 ThreadLocal、AOP 或全局可变“当前 trace”。每个已登记操作持有自己的记录器，模型调用仍在原提交锁之外，查询无需等待慢模型。它接收执行事实，不接收模型的私有思维链。

## 一条轨迹包含什么

| 内容 | 当前字段／边界 |
| --- | --- |
| 身份 | traceId、workId、conversationId、operationId、sourceMessageIndex、targetOutlineVersion、clarificationId |
| 原依据 | 原大纲全文、本次作者消息、前面最多 6 条消息、有效问题及原要求；要求版本、消息数量、当时是否有待审稿 |
| 选择范围 | OUTLINE_REVIEW、当时 5 个候选标签；catalogVersion、contextSelectorVersion |
| 配置 | schema 在输入契约／理解结果中；DeepSeek 适配器／解析版本、Prompt 版本和 SHA-256、实际配置的模型名、max_tokens=1024、请求超时 |
| 理解与决定 | 已验证的 understanding、证据、confidence；policyVersion、minimumConfidence、decision.reasonCode |
| 执行 | RUNNING / SUCCEEDED / FAILED；NO_WRITE / ADOPTED / CREATED_PENDING / FAILED、实际版本号、errorCode、timeout、interrupted |
| 耗时 | 总 elapsedNanos，以及完成阶段的 MODEL_CALL、PARSE_VALIDATE、POLICY、COMMIT；阶段成功／失败标记 |
| 使用量 | inputTokens / outputTokens / cacheTokens / cost 均为 null，当前客户端不返回这些计费数据 |

MODEL_CALL 包含客户端调用与响应处理的等待，不是厂商内部推理时间；PARSE_VALIDATE 合并 JSON 解析与来源检查，COMMIT 合并锁等待、依据复核与可能的文件保存，不声称分别量到了磁盘耗时。总耗时从操作登记开始，未覆盖 HTTP 排队和前置校验。使用单调时钟 System.nanoTime 测持续时间，Instant 用于关联时间。

自定义／替身理解器只报告 INTERPRET，总体理解阶段不能冒充模型 HTTP 和解析时间。它的 model／Prompt 等未知字段为 null。modelCalls 是实际观察到的 MODEL_CALL 次数；没有观察细节的自定义实现不能据 0 推断它绝未在内部调用模型。当前未记录厂商完整请求／响应、所有默认参数或完整 Prompt 正文，因此不是重建历史模型调用的完整快照。

原始模型输出最多保留 32769 个 Java 字符：超过该值标记 rawOutputTruncated，不宣称能完整复现。32769 恰比现有解析上限 32768 多一字符，足以记录边界拒绝；更大内容不长期保留完整副本。实际返回 null 通过 rawOutputCaptured=true 区别于通信失败无输出。

环境密钥、Authorization 头、异常原文和异常堆栈不写入新增轨迹字段；全文只在内存及显式导出中出现，不自动打印或落文件。输入本身可能包含作者私有内容；接口仍只有作品／会话归属检查，没有用户认证或跨作者授权体系。当前按本地调试用途使用，不把这称作已完成受控线上样本库。

## 怎样查询和导出

成功审阅的原响应新增 `routingTraceId`。其它原字段与原请求格式保持兼容。

```http
GET /works/{workId}/conversations/{conversationId}/outline-routing-traces/{traceId}
GET /works/{workId}/conversations/{conversationId}/outline-routing-operations/{operationId}/trace
GET /works/{workId}/conversations/{conversationId}/outline-routing-traces/{traceId}/sample
GET /works/{workId}/conversations/{conversationId}/outline-routing-summary
```

审阅失败时没有成功响应中的 traceId，可用已知 operationId 查询原操作轨迹。查询其它会话的轨迹返回 404，错误作品会话归属沿用 403。查询和导出均不调用模型；返回 Cache-Control: no-store。sample 明确使用 attachment 响应，浏览器下载是显式导出行为。

RUNNING 时可以查询已完成阶段；正在执行的阶段在结束时补入耗时。RUNNING 导出返回 409，不保存一个看似完整的半成品样本。

一次操作的重复请求及同消息的成功别名沿用同一个 traceId，不增加模型 attempt。同 ID 的缓存失败也不再调用；明确换新 ID 重试时产生新操作和新轨迹。当前没有单独记录每次重复 HTTP 到达事件，不能用轨迹数量推算所有请求量／QPS。

V1、无身份 V2 请求、参数／目标／容量等前置校验拒绝未纳入轨迹；查询这些尚未登记的操作返回 404，不能误解为所有失败都会有轨迹。旧 I04 去重与取消语义保持不变。

## 回放怎样用

`POST /outline-routing-replay` 接收导出的 sample JSON，不依赖原作品还在内存中。只需要本地后端启动；“离线”指不连接模型厂商，不意味着可以不运行任何程序。V1 默认配置和未设置 API Key 都可以使用回放接口。

提供了[HTTP 样例](../http/outline-routing-i05.http)与[纯手工演示样本](../src/test/resources/outline-routing-replay-demo.json)。演示样本不是任何线上作者数据或真实模型测评。

导出一个指定样本到项目 target 后，可将文件原样 POST：

```powershell
# 先把路径中的 ID 换成你自己的。只导出已有轨迹，不会调用模型。
$routingSamplePath = 'D:\shinian-java\target\routing-sample.json'
Invoke-WebRequest -Uri 'http://localhost:8080/works/作品ID/conversations/会话ID/outline-routing-traces/轨迹ID/sample' -OutFile $routingSamplePath
$routingSampleJson = [System.IO.File]::ReadAllText($routingSamplePath, [System.Text.Encoding]::UTF8)
Invoke-RestMethod -Uri 'http://localhost:8080/outline-routing-replay' -Method Post -ContentType 'application/json; charset=utf-8' -Body ([System.Text.Encoding]::UTF8.GetBytes($routingSampleJson))
```

target 为临时构建目录，clean 会清除；需要长期保留时主动另存到私有样本目录。当前不会自动保存全文。回放结果也不会自动保存报告。

| 返回模式／状态 | 含义 |
| --- | --- |
| RAW_PARSE_AND_POLICY / REPLAYED | 从已保存原始输出重跑解析／证据校验与策略 |
| UNDERSTANDING_AND_POLICY / REPLAYED | 只有已解析理解，重新做来源校验和策略；不能复现原始 JSON 解析 |
| OUTPUT_INVALID | 本次回放仍未通过结构或来源校验，不当作业务追问 |
| NOT_REPLAYABLE / NO_MODEL_OUTPUT | 通信等失败没有输出，不能假装重新生成；不自动重试模型 |
| NOT_REPLAYABLE / OUTPUT_TRUNCATED | 原始输出被截断，不声称是完整复现 |
| 400 | 样本字段／版本无效，或超过 2000000 个 Java 字符的解析入口上限 |

matchesRecorded 比较理解及策略，不能证明实际提交、网络超时或磁盘失败已重现。比如原提交 409，回放也可能是 REPLAYED 且 matchesRecorded=true：它只是复现了相同 ADOPT 建议，executionReplayed 始终 false。

样本版本、策略版本、候选目录／上下文选择版本不匹配时拒绝，不悄悄使用新版代码冒充历史回放。原始输出还要求匹配解析器版本。当前只支持当前这组版本，未建立旧版本执行器注册表。修改这些语义时应显式升版本并扩展回放支持。

样本不是可信授权凭据或防篡改审计记录。主动编辑阈值／输入可以做离线对照，结果可能与 recorded 不符；不能据此声称原轨迹被后端认证。JSON 严格拒绝重复键、额外字段、尾随根对象。2 百万字符上限是在读取 Body 后校验，不是网关流式请求大小限制；导出内容太大时当前入口不能回放。

## 汇总数字的分母

汇总范围是当前进程保留的本作品／会话操作，起点是最早保留操作的 startedAt，observedAt 是本次观察时间。不是指定时间段的完整线上流量，也没有自动滚动窗口。

- operations：按 traceId 去重，同消息成功别名不重复计；inProgress 为未完成操作。
- completed = succeeded + failed；failed 包含提交冲突、请求正文缺稿和技术错误。
- semanticDecisions：已结束且成功得到策略决定的操作。clarificationRate = ASK_CONFIRMATION 数 / semanticDecisions；即使后续提交冲突，已得出的语义决定仍计入该分母。
- failedOperationRate = failed / completed。technicalFailureRate 排除 CONFLICT 和 INVALID_REQUEST，将模型、解析、保存／执行失败和登记后的容量故障计为技术失败；同时返回 conflicts 与 failureCodes。
- p50Nanos、p95Nanos：所有已结束操作的总耗时（含失败），按 nearest-rank 计算，不计进行中操作。小样本 P95 不能当稳定性能成绩。
- observedModelCalls：只累加适配器报告的模型调用；timeouts 单独计数。不自动推算 token／费用或真实语义准确率。

无分母时比率与延迟为 null。当前没有对照实验、真实延迟基准或质量标签，因此这些机制只提供后续测量入口，不填写提升比例。

## 代码阅读与边界

| 问题 | 代码 |
| --- | --- |
| 轨迹记录什么事实 | [OutlineRoutingTrace](../src/main/java/com/shinianjava/runtime/routing/OutlineRoutingTrace.java) |
| 怎样量阶段时间、保存结果 | [OutlineTraceRecorder](../src/main/java/com/shinianjava/runtime/routing/OutlineTraceRecorder.java) |
| 模型怎样报告阶段而不执行写稿 | [OutlineRoutingObservation](../src/main/java/com/shinianjava/agent/routing/outline/classification/OutlineRoutingObservation.java)、[DeepSeek 适配器](../src/main/java/com/shinianjava/agent/routing/outline/classification/DeepSeekOutlineIntentInterpreter.java) |
| I04 操作怎样关联轨迹 | [OutlineReviewSessionService](../src/main/java/com/shinianjava/application/outline/session/OutlineReviewSessionService.java) |
| 怎样保证回放无写入入口 | [OutlineRoutingReplay](../src/main/java/com/shinianjava/evaluation/outline/OutlineRoutingReplay.java)：无客户端、版本服务或存储依赖 |
| 怎样统计分母 | [OutlineRoutingSummary](../src/main/java/com/shinianjava/runtime/routing/OutlineRoutingSummary.java) |
| HTTP 在哪里 | [OutlineRoutingTraceController](../src/main/java/com/shinianjava/application/outline/trace/OutlineRoutingTraceController.java) |

轨迹随 I04 操作留内存，最多 1024 操作键（含别名）；没有新增无限独立轨迹列表，没有 TTL、清理或字节预算。单条原始模型输出有长度保护，作者输入仍没有本轮新增的全局内存预算。不能靠清除旧轨迹顺便清除操作幂等保护。

本轮没有引入数据库、Redis、OpenTelemetry 或外部观测平台，没有改变文件＋内存不具备崩溃原子性的事实，也未实现整个 Harness 运行轨迹。I06 下一步构建独立 V2 标注样本与真实对照，默认 V1 切换仍需验收。

[I05 证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i05/README.md>) · [I04 状态／幂等](outline-clarification-i04.md) · [V2 契约](outline-routing-v2.md)。


## 后续：RESPOND实际解释的观测口径

V2带身份审阅在RESPOND后生成解释，通常观察到MODEL_CALL与DISCUSSION_MODEL_CALL两次调用，modelCalls统计二者。后一个阶段单独记录等待及成功标记，成功会话追加的execution.outcome为REPLIED；不能因稿件没有修改就记NO_WRITE。

metadata与rawOutput仍只描述理解器，解释正文不覆盖路由JSON，导出／回放契约不新增解释请求与输出。回放不生成解释、不追加会话，不能称其能重建解释全文。两阶段共用现有DeepSeekClient配置，但本轮没有新增解释Prompt快照到导出契约；Token和费用仍未知。
[大纲解释接通记录](<D:/InfiniteChat/shinian-java-learning/intent-routing-outline-discussion/README.md>)。


## 后续：自动修订生成的观测口径

V2带身份且未提供完整稿的REVISE会进行REVISION_MODEL_CALL，单独记录耗时与成功标记，modelCalls同时计入理解与修订调用。正常生成并保存待审稿的outcome仍是CREATED_PENDING，生成或完整性检查失败是FAILED，不误记成追问。rawOutput、metadata及回放样本仍属于意图理解器，不包含可重建改稿全文的生成请求／响应。回放不执行生成或保存，Token与费用仍未知。[自动修订大纲记录](<D:/InfiniteChat/shinian-java-learning/outline-revision-generation/README.md>)。
