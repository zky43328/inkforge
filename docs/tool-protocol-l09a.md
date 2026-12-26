# L09a：模型与工具怎样传话

本切片完成工具调用的消息协议和 DeepSeek 适配，尚未执行大纲工具或提供新 HTTP 入口。独立问答、读取依据、循环预算和完整轨迹分别在 L09b—d 接入。

## 用一次读取理解三个字段

模型可能返回以下 assistant 消息：

```json
{
  "role": "assistant",
  "content": null,
  "tool_calls": [
    {
      "id": "read-7",
      "type": "function",
      "function": {
        "name": "read_accepted_outline",
        "arguments": "{}"
      }
    }
  ]
}
```

- `name`：模型想用哪个工具。
- `arguments`：模型准备传给工具的参数，是 JSON 字符串；执行前仍需解析和校验。
- `id`：这一次工具请求的标识，用于关联后端返回的结果。

这条消息只表示模型提出请求，不表示大纲已经读过。工具执行器将在 L09b 接上业务服务；当前测试用本地固定结果模拟执行器的回执：

```json
{
  "role": "tool",
  "tool_call_id": "read-7",
  "content": "{\"status\":\"OK\",\"outline\":{\"version\":7,\"content\":\"中段：亲人间的信任冲突\"}}"
}
```

下一次发给模型的 messages 按顺序包含：原 user 问题、原 assistant 调用消息、关联的 tool 结果。模型收到实际数据后才能继续分析。调用数组有两个请求就必须对应两条结果；不能漏掉第二个，也不能把结果当成普通作者发言。

`tool_call_id` 只用于这段模型协议的关联，不是跨 HTTP 请求的幂等 operationId，更不表示作者已同意采用稿件。

## 阅读代码的顺序

所有新增协议类在 `src/main/java/com/shinianjava/llm/toolcalling/`：

| 类 | 职责 |
| --- | --- |
| ToolCall | 保存调用 ID、类型、工具名和原始参数 |
| ToolMessage | 区分普通消息、assistant 调用、tool 回执，复制列表避免外部修改 |
| ToolDefinition | 后端声明可提供的工具及参数 schema |
| ToolModelCompletion | 区分最终回答与工具请求，拒绝异常完成状态 |
| ToolCallingModel | 后续 Harness 调用模型的 Java 接口 |
| DeepSeekToolProtocol | 将内部类型编为厂商 JSON，再将响应解码成类型 |

随后看 `llm/DeepSeekClient.completeWithTools`：编码 → 共享 HTTP 发送 → 解码。它本身不会执行工具，也没有 while 循环。

旧的 ChatMessage／ModelCompletion 不变，原 chat／complete 调用继续走旧请求格式。完整稿件的 `requireCompleteText` 仍拒绝工具调用和截断；旧 chat 的兼容行为保持不变，没有借本课统一重写。

## 已建立的边界

- 外层 provider 响应严格解析：重复字段、尾随 JSON、错误类型、多个 choice、空或重复调用 ID 拒绝。
- 工具请求的 arguments 原文保留，即使是 `not json`；语义校验及结构化错误反馈属于下一切片，不能把“收到参数”说成“允许执行”。
- 后端工具 schema 必须是单个 object schema，工具注册名称不可重复；本课没有完整 JSON Schema 引擎。
- 再次发送模型请求前，检查每条调用都已有唯一对应的 tool 结果，阻止孤立、遗漏、重复回执和跨轮重复 ID。
- `length` 作为截断失败，不能把其中的调用拿去执行；`stop` 带调用、`tool_calls` 无调用等不一致情况拒绝。
- 工具路径携带独立输出预算和剩余超时，超时取调用方剩余时间与现有配置的较小值。它不是整段运行时间预算，后续 Harness 仍需检查截止时间。
- 保持原默认文本预算 1024、显式大纲预算和旧 protected 请求重载；密钥仍只在共享 HTTP 边界从环境读取。

## 离线验证与当前限制

执行命令：`./mvnw.cmd test`。本次全量 529 项通过，新增协议／适配 33 项，0 失败／错误／跳过。运行 JVM 23.0.2，编译 release 17，尚未验证 Java 17 运行时。

测试覆盖两个工具调用的消息往返、空 content、原始非法参数、关联错误、异常结束、剩余超时，以及原文本接口预算与完整性检查。CaptureClient 覆盖共享发送方法，所有新测试都在本地返回固定响应，没有真实 API 调用。

当前没有 `read_accepted_outline` 的实际注册和执行、没有作品范围注入、没有运行循环和只读问答 HTTP。固定响应测试不证明模型会正确挑选工具，也不构成语义准确率或时延收益。

详细设计：[L09 最小 Harness 与只读大纲工具](<D:/ShiNian/docs/planning/拾念架构/模块设计/21-最小Harness与只读大纲工具-L09详细设计.md>)。

实施证据：[L09a 协议验证记录](<D:/InfiniteChat/shinian-java-learning/harness-l09a-protocol/README.md>)。
