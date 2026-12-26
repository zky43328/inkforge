# I04：大纲澄清闭环与操作身份

> 后续已推进 I05：在本流程上补内存轨迹和手动样本回放，详见 [I05 说明](outline-routing-trace-i05.md)。以下 254 项与“下一项”保留 I04 当时检查点。

I04 在可选 V2 路径上增加了有效追问、回答关联和进程内重复请求处理。全量离线测试 254/254（从 219 项增加 35 项）；没有调用真实模型，不代表语义准确率。默认配置仍为 V1。

## 为什么需要这一层

作者说“先修改第二幕，再给我看”，系统按已确认的产品规则先追问：“是否先生成待审修订稿，再由你审阅？”接着作者说“好”。只分类最后一个“好”，无法知道同意的是什么；直接沿用某个历史问题，又可能将旧确认用在新大纲上。

现在后端登记具体问题，绑定作品、会话、大纲历史、创作要求版本与消息依据。回答携带问题 ID 和明确消息下标；后端确认问题仍有效，才把原要求、问题与本次回答一起交给理解器。模型仍只提议语义，稿件操作由策略和原依据提交决定。

```text
收到作者消息并审阅
  → 短锁内核对消息／目标，登记操作
  → 锁外：模型理解 → 来源校验 → 业务策略
  → 短锁内：复核原依据 → 提交或建立 WAITING 问题

收到下一条作者回答 + clarificationId
  → 核对问题仍 WAITING、未过期、回答为紧接的新作者消息
  → 锁外理解：原要求 + 具体问题 + 当前回答
  → 短锁内复核并提交
      ├─ 仍不清楚：旧问题 RESOLVED，新问题 WAITING
      ├─ 明确修订／采用／讨论：RESOLVED
      └─ 明确暂缓：CANCELLED
```

连续追问时，保留最初要求的 originalMessageIndex／originalUserMessage 和最近非空 revisionRequest，避免它掉出最近 6 条前文后丢失。sourceMessageIndex 则记录触发当前这个问题的消息。原要求与旧问题可帮助理解，但执行证据仍只能引用本次作者回答。

## HTTP 使用方式

需要同时启用 `deepseek.outline-intent.enabled=true`、`schema-version=v2`。测试使用替身模型；应用在此配置下会真实调用 DeepSeek。没有自动运行付费验收。

原 POST `/works/{workId}/conversations/{conversationId}/outline-review` 保留。只发送旧字段时走旧兼容流程；出现任一新身份字段时，必须完整提供以下身份信息，否则 400。V1 使用新格式返回 409。

先通过原 messages 接口写入作者消息，并 GET 消息列表核对下标（从 0 开始）。假设消息 0 是“先修改第二幕，再给我看”，且正在看第 1 版：

```json
{
  "targetOutlineVersion": 1,
  "operationId": "review-001",
  "sourceMessageIndex": 0
}
```

预期策略追问时，响应新增 `operationId` 与 `clarification`；问题包含 id、question、status=WAITING、目标、原要求和原因。问题作为结构化响应返回，当前**不自动追加一条 assistant 会话消息**。

接着写入作者回答“好”，它必须是原消息列表之后紧接着的一条作者消息。确认它的下标为 1，再审阅：

```json
{
  "targetOutlineVersion": 1,
  "operationId": "reply-001",
  "sourceMessageIndex": 1,
  "clarificationId": "响应中的问题ID",
  "revisedOutlineContent": "这里必须是调用方准备的完整修订大纲，不能只填修改要求。"
}
```

对明确的是非问题，“好”可以结合问题理解；对“先修改，还是直接采用？”这种多选问题，“好”仍不明确，返回新追问。最终以真实理解结果为准，未把这些句子做成关键词执行规则。修订成功只生成新的待审版本，不能自动采用未来稿件。

查询和取消（均不调用模型）：

```http
GET /works/{workId}/conversations/{conversationId}/outline-clarifications/{id}
POST /works/{workId}/conversations/{conversationId}/outline-clarifications/{id}/cancel
```

取消不需要 Body；重复取消同一个已取消问题返回其状态。已经解决或失效的问题不能再次回答。取消不会删除或拒绝大纲。

## 失效和重复请求规则

| 情况 | 后端行为 |
| --- | --- |
| 大纲历史或创作要求改变，消息前缀改变，或回答前插入其它消息 | 问题懒检查为 INVALIDATED，不能拿旧回答执行 |
| 问题之后恰好追加一条作者消息 | 可作为该问题的回答；请求显式携带其下标，不自动挑最新消息 |
| 用非最后一条消息或最后的 assistant 消息发起新审阅 | 409，模型前拒绝 |
| 不带问题 ID 发起新操作 | 同会话旧待答问题失效，按独立请求处理 |
| 同作品、会话、operationId，完全相同负载 | 成功后回放原结果，不重新调用模型或保存 |
| 同 operationId 修改目标、消息下标、问题 ID 或完整稿 | 409 OPERATION_PAYLOAD_MISMATCH |
| 同消息用不同 operationId 再次提交 | 在原操作成功且负载相同时回放原结果并返回原 ID；负载不同拒绝；处理中拒绝 |
| 原操作还在模型等待中 | 409 OPERATION_IN_PROGRESS，不重复调用模型 |
| 模型／解析／保存等异常 | 缓存该 ID 的失败；同 ID 不自动重试付费请求。明确换新 ID 可重试同消息，仍需全部依据有效 |
| 问题属于其它会话或不存在 | 404；作品／会话归属错误沿用 403 |
| 回答的模型执行期间取消问题、改变要求或追加消息 | 提交时 409，不能保存迟到结果 |

重放返回的是**当时的结果**：其中的 WAITING 状态不会随之后的问题状态改变。需要当前状态时调用 GET。幂等只针对带身份的 V2 入口；旧兼容请求、直接采用接口及 messages 写入没有因此获得相同保障。客户端先重试原操作，不能通过重复追加同一消息来获得相同消息身份。

## 锁与保存边界

冻结与提交顺序：要求 → 会话 → 路由状态 → 写作快照。模型调用在锁外。取消只操作短锁内状态；不会等待模型返回。保存失败前不发布 RESOLVED、下一问题或操作成功。复用 I02 的文件条件保存，未新增数据库事务。

稿件文件保存成功后，问题／操作内存发布仍可能遭遇进程崩溃；这两者不具备崩溃原子性。客户端超时也不能解释为后端必定未执行。若未来需要跨重启确定结果，必须把操作记录与稿件提交纳入可恢复的存储协议，再重新验收。

## 当前边界与下一项

- 问题、操作身份和已完成结果只在单进程内存；重启丢失。原 Work／会话／要求也仍在内存。不是跨 JVM 去重或稳定消息 ID。
- 全服务最多登记 1024 个操作键（含别名），最多 1024 个问题；不淘汰旧结果以免丢失去重保护。满额返回 503。没有 TTL、清理、字节预算或持久化恢复，这只是当前学习阶段的数量上限。
- 问题失效采用读取／消费时检查；不是后台主动推送。每次只允许一条紧接的新作者消息作为回答，当前客户端需要按此约定接入。
- REVISE 仍需完整修订稿，RESPOND 仅返回讨论路由；没有自动生成正文或解释回答。还未自动接入前端聊天交互。
- 模型仍可能误解自然语言；证据匹配不能证明语义正确。阈值 0.8 未校准，真实 V2 准确率和多轮效果留给 I06。
- 下一项 I05 记录路由轨迹与离线回放；I06 才进行分层语料与真实对照。I04 不等于完整 Trace，也不等于整个产品阶段路由均已实现。

## 按问题找代码

| 要理解的问题 | 入口 |
| --- | --- |
| 问题里存什么 | [OutlineClarification](../src/main/java/com/shinianjava/conversation/clarification/OutlineClarification.java) |
| 怎样关联回答、核对过期和重复操作 | [OutlineReviewSessionService](../src/main/java/com/shinianjava/application/outline/session/OutlineReviewSessionService.java) |
| 模型获得哪些澄清信息 | [OutlineClarificationContext](../src/main/java/com/shinianjava/agent/routing/outline/model/OutlineClarificationContext.java) |
| 请求从哪里分流 | [OutlineConversationReviewController](../src/main/java/com/shinianjava/application/outline/OutlineConversationReviewController.java) |
| 什么测试证明这些行为 | [流程测试](../src/test/java/com/shinianjava/application/outline/OutlineClarificationWorkflowTest.java)、[HTTP 测试](../src/test/java/com/shinianjava/application/outline/OutlineClarificationHttpTest.java) |

[本轮证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i04/README.md>) · [V2 总体契约](outline-routing-v2.md) · [代码地图](code-map.md)。
