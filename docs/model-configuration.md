# 模型解耦与配置

写作业务现在依赖 `llm.ModelClient`；Harness 仍通过 `ToolCallingModel` 使用工具能力。`llm.openai.ChatCompletionsClient` 负责 Chat Completions 兼容协议，`llm.config.ModelRouter` 负责选择当前适配器。业务层不再注入 `DeepSeekClient`，地址与密钥来源也不再写死在实际 HTTP 传输中。

## 网页换模型

使用新代码启动后端，打开首页。顶部列表可直接切换已保存模型；“模型设置”里可新增、编辑、删除配置：

1. 配置名称：便于自己辨认，如“中转站 Gemini”。
2. 完整 API 地址：必须以 `/chat/completions` 结尾，例如 `https://你的中转域名/v1/chat/completions`。不是网页聊天地址，也不是只有 `/v1` 的基础地址。
3. 模型名称：填写该服务提供的准确模型 ID；不限制为 DeepSeek，也不从产品名称猜 ID。
4. API Key：发给本地后端，由后端调用服务。不会返回给页面、写入 localStorage/sessionStorage 或保存为项目文件。同一地址留空保留当前凭据；换地址不会自动携带之前直接填写的密钥。
5. 按服务文档调整高级选项，再点“保存配置”。新增配置不会自动切换，保存后点“切换到此模型”或使用顶部列表启用；编辑当前活动配置在下一请求生效。这个操作只更新配置，不测试连接、不发起模型调用、不追加创作消息。

ChatGPT/GPT、Gemini 中转、Qwen、智谱等，只要对应入口提供 Chat Completions 兼容协议即可尝试。Gemini 原生 `generateContent`、Anthropic 原生 Messages、OpenAI Responses 协议还没有适配器，不能只换 URL 就当作兼容。当前没有替这些服务执行真实付费验收；“应用成功”表示保存配置，不表示凭据或模型能力已验证。

## 协议选项

| 设置 | 行为 |
| --- | --- |
| JSON_OBJECT | `completeJson` 显式发送 `response_format.type=json_object` |
| PROMPT_ONLY | 不发送该格式参数，依靠已有提示词要求 JSON，后端仍严格校验 |
| thinking=OMIT | 不发送厂商 thinking 参数，适合通用兼容接口 |
| thinking=DISABLED | 发送 `thinking: {type: disabled}`，仅用于支持该格式的入口 |
| thinking=ENABLE_THINKING_FALSE | 发送 `enable_thinking: false`，用于支持该参数的Qwen兼容入口 |
| MAX_TOKENS | 使用 `max_tokens` |
| MAX_COMPLETION_TOKENS | 使用 `max_completion_tokens`，不同时发送 `max_tokens` |
| 工具调用关闭 | 工具任务在发请求前明确失败，不偷偷改用普通聊天 |

选项应用于普通文本和工具请求各自需要的参数。JSON 模式仍由任务显式选择，不会强迫正文输出 JSON，也不会取消结构、来源、输出完整性或业务权限校验。并非所有名字相同的模型、所有中转站都支持相同参数；应以实际入口文档为准。当前没有引入任意请求参数覆盖，模型名不能覆盖系统提示词、工具许可或审阅策略。

## 生效范围与重启

配置列表和当前选择属于单用户后端共享设置，不是每个作品一份。保存于本机 `model-profiles.json`（默认与 `storage.snapshot-file` 同级，可用 `storage.model-profiles-file` 指定）。重启保留配置和活动项，环境变量引用继续读取，临时填写的密钥会消失，需要重填。旧版本首次启动仍使用YAML／环境变量的初始配置。文件不包含密钥；没有持久化密钥库或多用户账户设置。

每个同步 HTTP 请求通过 `ModelRequestScopeFilter` 固定一个适配器。若判断尚未结束时另一请求切换模型，原请求后续的大纲生成、工具循环仍使用原模型与凭据；下一个请求才使用新配置。作用域异常退出时也会释放，嵌套作用域不替换外层模型。将来增加异步任务时须在任务创建时显式捕获配置，不能假设线程局部状态会自动传到工作线程。

设置更新携带 `expectedRevision`，旧页面不能覆盖更新后的配置。已有操作的幂等回放保持原规则，不会因为换模型就自动重做一次。

当前MySQL工作台沿用既有作品、会话和操作恢复机制；旧内存模式仍有重启丢失的限制。更换模型本身不需要重启。讨论/生成时机提示词没有因本次解耦而改变；模型之间可有行为差异，但仍遵守现有后端业务策略。

## 长期默认配置

可在本地 `application.yaml` 的 `llm` 节点配置非秘密默认值，密钥用环境变量。示例中的域名和模型 ID 需自行替换：

```yaml
llm:
  label: 我的兼容模型
  endpoint: https://你的中转域名/v1/chat/completions
  model: 服务商提供的模型ID
  api-key-env: LLM_API_KEY
  request-timeout-millis: 60000
  json-output: JSON_OBJECT
  thinking: OMIT
  token-parameter: MAX_TOKENS
  tool-calling: true
```

也可使用 `LLM_ENDPOINT`、`LLM_MODEL`、`LLM_REQUEST_TIMEOUT_MILLIS`、`LLM_JSON_OUTPUT`、`LLM_THINKING`、`LLM_TOKEN_PARAMETER`、`LLM_TOOL_CALLING` 覆盖项目的启动配置。密钥环境变量名称默认按地址选择：官方 DeepSeek 地址使用 `DEEPSEEK_API_KEY`，其他地址使用 `LLM_API_KEY`；可通过 `llm.api-key-env` 或 Spring 对应的 `LLM_API_KEY_ENV` 属性明确指定。

未提供新配置时继续使用历史 `deepseek.model` 和超时值。大纲预算支持 `llm.outline-max-output-tokens`，兼容旧预算配置。`deepseek.outline-intent.*` 仍作为旧审阅接口的历史功能开关保留，不会强制选用 DeepSeek。

## 阅读代码

- `llm/ModelClient.java`：业务需要的模型能力。
- `llm/openai/ChatCompletionsClient.java`、`ChatCompletionsProtocol.java`：兼容协议适配与 HTTP。
- `llm/config/ModelProfile.java`：非秘密配置与能力选项。
- `llm/config/ModelSettingsService.java`：活动配置、凭据及更新版本。
- `llm/config/ModelRouter.java`、`ModelRequestScopeFilter.java`：每轮使用稳定的适配器。
- `llm/config/ModelSettingsController.java`：只返回脱敏配置。
- `static/studio-models.js`：独立的模型设置交互。

部分任务解释器仍保留 `DeepSeek…` 历史类名，但构造器已依赖通用接口，不限制实际服务商。`DeepSeekClient` 和 `DeepSeekToolProtocol` 只保留为历史练习、测试及旧独立评测入口的兼容包装，不是实际应用的 Spring 模型 Bean。旧命令行评测入口继续默认 DeepSeek；网页运行时设置不会影响另起进程的旧评测工具。

验证包含本地真实 HTTP 服务、配置切换与脱敏、业务依赖边界、原有离线回归以及真实 Spring＋Chrome 页面场景。外部模型调用为0，不能把这些结果写成多个厂商的真实准确率或兼容性验收。详细结果见[本轮证据](<D:/InfiniteChat/shinian-java-learning/model-provider-decoupling/README.md>)。


## 本轮验收

2026-12-25：工作台多模型配置已实现并部署8082。顶部列表可切换，设置内可新增／编辑／删除；保存非活动配置不自动切换，未保存编辑先提示保存。沿用ModelRouter请求级固定适配器，原请求继续用原模型。配置及活动选择保存本机无密钥JSON，环境变量引用重启可恢复，临时密钥只留内存；旧单配置API保留兼容。增加Qwen enable_thinking=false，预填原活动配置与官方百炼qwen3.8-flash（未替作者切换）。7组70项直接回归、真实Chrome编辑与后端重启两阶段验收通过；失败／错误／跳过0，付费调用0。部署前后17表摘要一致，当前活动模型配置保留。此项支持作者跨模型体验，不声称修复语义理解或改稿路由问题。[实施记录](<D:/InfiniteChat/shinian-java-learning/model-presets/README.md>)。
