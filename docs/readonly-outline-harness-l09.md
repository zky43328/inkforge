# L09：只读大纲工具与最小 Harness

L09a 提供模型消息协议，L09b 将读取绑定到作品，L09c 加上有界循环，L09d 提供独立 HTTP 入口。当前整个最小链路已通过离线测试，真实 DeepSeek 工具选择和回答质量尚未验收。

## 一次请求怎么走

1. 作者提交独立问题及正在参考的采用版本。
2. 应用层检查会话属于作品，并冻结整份大纲历史；预期版本不符直接409，不调用模型。
3. Harness 向模型发送问题和工具定义。第一轮不预先附上大纲正文。
4. 模型请求 read_accepted_outline；注册表只允许这个工具，参数只能是空对象。后端从绑定历史读取 ACCEPTED，而非较新 PENDING_REVIEW。
5. 回传原 assistant 调用消息及对应 tool_call_id 的结果，再让模型回答。
6. 应用层在短临界区内复核原历史并构造响应；不保存稿件，也不追加聊天。

没有采用稿时工具返回 NOT_FOUND；循环正常结束后，应用层返回固定状态说明。读取后若大纲历史变化，回答失效，返回409 BASIS_CHANGED，不换成最新版本继续。新增待审稿也会使这次依据失效，这是当前明确批准的保守规则。

## 入口与响应

`POST /works/{workId}/conversations/{conversationId}/outline-questions`

```json
{"question":"按照已采用的大纲，中段冲突是什么？","expectedAcceptedVersion":1}
```

版本字段必须出现，为正整数或显式null；问题非空白、最多2000 Java字符单位。问题自包含，本接口不读取整段聊天或要求快照。

成功为 ANSWERED，或没有采用稿时 NO_ACCEPTED_OUTLINE。basis 指出实际采用版本；usage 记录模型尝试、工具尝试和工具成功次数；trace 带运行ID、版本、阶段时长、输入输出摘要及停止原因。

运行失败返回非2xx，answer=null，携带 runId／error.code／error.stage／trace。开始前的无效输入、会话归属和预期版本错误沿用普通HTTP错误，没有已启动的runId。

固定错误：依据变化409、模型或协议错误502、时间超限504、调用次数／整批工具上限422、大纲超过读取容量422。未知工具和非法参数以工具结果回传，由剩余轮次决定能否修正；失败尝试照常计数。

## 预算与文件位置

application.yaml 的 agent.readonly 配置：3次模型、3次工具尝试、每条回复最多2个工具、每次输出2048 tokens、90000毫秒、参数4096 UTF8字节、大纲16000 Java字符单位。所有值必须为正；可调整后重新启动。模型HTTP超时另受既有deepseek.request-timeout-millis限制。

每批先检查ID与预算，再顺序执行；最后一个允许模型轮仍请求工具就停止。没有自动重试、并行工具执行或跨请求幂等。时间为单调时钟的协作式截止检查，不保证网络取消或线程调度精确在90秒返回。

| 包 | 本次职责 |
| --- | --- |
| application/outline/question | HTTP、严格请求检查、冻结／最终复核、配置、响应 |
| agent/harness | ToolExecutor端口、ToolLoop、预算与明确失败 |
| agent/tool/outline | AcceptedOutlineTool，仅绑定当前作品冻结历史 |
| llm/toolcalling | L09a 的厂商消息协议，旧文本接口保持 |
| runtime/tool | 本次响应的不可变轨迹，不留服务器历史 |

轨迹默认不含问题、大纲或模型原文，只带长度与SHA256；正常回答仍返回给作者。成功工具次数记录实际返回OK／NOT_FOUND的执行，即使之后依据变化导致整次回答失效，也保留已经读过的事实。token与费用未接入，不以调用次数推算准确扣费。

## 验证与体验

完整 `./mvnw.cmd test` 为566项通过，0失败／错误／跳过。L09b—d新增37项：ToolLoopTest16、OutlineQuestionHttpTest21；L09a此前新增33项。JVM23.0.2，release17编译，未验证Java17运行时。

覆盖实际服务读取、空采用稿、较新待审稿、错误参数、跨作品会话、两个模型轮次的依据变化、预算、关联、超时、异常模型结束、中断和成功读取后的失效计数。仅外部模型和存储替换为本地测试实现，真实调用0；固定响应不证明模型语义表现或工具收益。

手动体验样例：[outline-questions.http](../http/outline-questions.http)。助手未运行这些POST。已有后端进程需用户自行重启才加载新代码；Work／Conversation仍在内存，重启需按已有体验流程重建ID。

当前只适用于本地调试：资源归属检查不等于账户认证；未接回普通聊天、未持久化运行、没有自动采用、没有后台恢复。L10待审提案工具尚未实施。

设计：[模块21](<D:/ShiNian/docs/planning/拾念架构/模块设计/21-最小Harness与只读大纲工具-L09详细设计.md>)。
证据：[L09b—d验证记录](<D:/InfiniteChat/shinian-java-learning/harness-l09-runtime/README.md>)。
