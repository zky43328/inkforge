# L11b：自然语言平台选择

> 当前L11c已完成采用导航、独立体验页和正文输入预览，见[L11c工程说明](publication-platform-l11c.md)。下文保留L11b历史交付边界；章节生成仍待L12。

平台选择现支持明确选项和自然对话。选项不调用模型；自然对话让一个独立解释器提出 `SELECT` 或 `ASK_DETAILS`，后端核验来源和冻结版本后，再与选项共用保存入口。L11c的采用导航、页面和正文上下文尚未完成。

## 一次回答如何执行

```mermaid
sequenceDiagram
    participant A as 作者／客户端
    participant S as PublicationService
    participant M as 平台选择解释器
    participant W as 写作快照
    A->>S: 保存作者消息，再提交MESSAGE与看到的版本
    S->>S: 校验最后作者消息，冻结依据，登记操作
    Note over S: 释放所有业务锁
    S->>M: 完整会话、固定选项、当前选择及版本
    M-->>S: SELECT或ASK_DETAILS与原文证据
    S->>S: 校验结构和来源，重新核对原依据
    alt 依据已变化
        S-->>A: 409 BASIS_CHANGED，无本次保存
    else 需要澄清
        S-->>A: ASK_DETAILS，保持原设置并给出问题
    else 明确选择
        S->>W: 共用条件保存
        W-->>S: 平台选择历史回执
        S-->>A: SELECTED或UNCHANGED
    end
```

模型像一位只提出判断的助手，不能直接保存配置。即使它选择对了，等待期间出现新消息、新要求、新待审大纲或平台切换，程序仍会拒绝旧判断；它只能对原先那份创作依据负责。

## 文件阅读顺序

| 位置 | 负责的问题 |
| --- | --- |
| `agent/routing/platform/PlatformSelectionInput` | 不可变输入：完整实际会话、来源、固定问题／选项、已采用大纲版本、要求版本、平台修订、当前配置 |
| `PlatformSelectionDecision` | SELECT／ASK_DETAILS、配置ID、简短理由、原文证据 |
| `DeepSeekPlatformSelectionInterpreter` | 语义提示词、单次模型调用、严格解码、输入与完整性预算 |
| `PlatformSelectionValidator` | 白名单、当前作者来源和连续原文，适配与应用边界都校验 |
| `application/publication/PublicationService` | 短锁冻结 → 锁外解释 → 短锁复核；两种输入共用saveChoice |
| `PublicationOperations` | 相同请求与来源别名复用、查询、失败后安全重试 |

没有把女频／男频关键词列举成执行分支。提示词包含否定、引用、条件及多诉求的说明，但模型仍可能理解错误；结构和原文校验不能证明语义正确。

## API与响应

入口沿用 `POST /works/{w}/conversations/{c}/publication-selections`，先通过已有 `/messages` 保存作者回答，再携下标提交：

```json
{
  "operationId": "platform-language-001",
  "expectedOutlineVersion": 1,
  "expectedRequirementVersion": 0,
  "expectedSelectionRevision": 0,
  "input": {"type": "MESSAGE", "sourceMessageIndex": 2}
}
```

MESSAGE只能携type与来源下标；不能同时指定profileId（即使为null），也不传正文或Skill路径。来源必须是此会话最后一条user消息。OPTION保持原契约，仅携type与明确profileId。缺失、额外、重复、尾随字段、错误数字类型和越界值均拒绝。

结果仍含operationId、outcome、receipt、message、error，新增可空interpretation：schemaVersion、promptVersion、modelName、sourceMessageIndex、冻结basis及decision。OPTION为null；模型尚未完成或失败时decision可为null。模型使用量未采集，未以0冒充实际token。回包不会暴露原始厂商响应或完整内部提示词。

ASK_DETAILS返回固定支持范围及本次作者原话摘要（最多1000字符），不直接展示模型生成的成功话术，不保存平台、不修改稿件、不追加assistant消息。下一轮需要客户端保存新的作者消息；新的来源才构成新回答。产品后续展示此问题时应保留API回包，不能声称它已进入后端会话历史。

## 已批准的语义目标

| 作者回答 | 期望 |
| --- | --- |
| 知乎女频，就按这个写 | SELECT女频 |
| 知乎 | 询问通用／女频／男频，不默认通用 |
| 男频女频哪个好 | 比较尚未选择，追问 |
| 别选男频，用女频 | SELECT女频 |
| 角色说“选女频”，我没决定 | 保持设置并追问 |
| 先别定平台 | 保持设置，允许作者暂不决定 |
| 知乎女频，但结局得改成团圆 | 先澄清多个诉求，不保存一半 |
| 如果你保证过稿就选女频 | 追问，不保证审核、不带条件保存 |
| 第二个 | 仅相对固定选项顺序理解为女频 |
| 就它吧／换成未支持平台 | 指代不清或超出范围时追问 |

此表来自批准方案，是验收目标。离线测试使用预设模型响应验证执行边界，未进行真实平台识别准确率评测。

## 冻结、来源复用与重试

锁序保持要求 → 会话 → 本功能操作登记 → 写作快照。准备阶段核验expected三版本并复制完整消息、完整大纲历史和当前平台选择；模型调用在所有锁外。提交阶段核对原要求版本、消息内容、整份大纲历史和平台选择，而非重新取最新版执行。新待审稿也会使原判断失效。

操作标识为作品＋会话＋operationId。同ID同负载回放、改负载409。MESSAGE的相同来源换编号，在相同请求依据下会建立别名并复用原结果；运行中重复POST返回409 RUNNING，GET查询返回200 RUNNING。完成后别名响应使用请求的编号，receipt保持首次保存事实。别名也计入1024条登记上限，达到上限拒绝新编号，已有结果不被驱逐。

成功、无变化或追问会保留来源占用；不能用新编号和新版本把旧作者消息重新解释，需发新消息。原请求即使在后来已切换平台或有新消息，也仍能回放历史回执／追问。

模型失败、结构失败、确定的文件IO保存失败会释放来源供新编号重试；旧编号始终回放失败。重试仍须来源和依据有效。`COMMIT_RESULT_UNKNOWN`保留来源占用并返回待核查终态，不能靠换编号自动重试。未知操作不能证明没有保存过；操作登记、解释结果仍只在当前进程有效。

## 预算、失败和验证边界

自然语言每次最多一次调用，输出预算1024 tokens，无自动重试。系统提示词与序列化资料的UTF-8合计最多128KiB，超过返回413 `INPUT_BUDGET_EXCEEDED`，不截掉历史后继续猜。预算不含传输JSON外壳，不是token计数；如真实会话过长，需要另行设计摘要／检索。

模型必须以stop正常结束，禁止工具调用；截断返回502 `OUTPUT_TRUNCATED`，无效结构或证据为502 `MODEL_OUTPUT_INVALID`，通信或意外解释器失败为502 `MODEL_CALL_FAILED`。错误使用固定描述，不回传异常原文。保存仍复用L11a的先落盘后发布，旧平台历史不丢失。

验证包含真实协议编解码配离线传输替身、协调与严格HTTP测试，并发用闩锁让模型等待，从另一个线程实际改状态，证明锁已释放且旧判断不得提交。全量结果见 [实施证据](<D:/InfiniteChat/shinian-java-learning/platform-skill-l11b/README.md>)。

## 如何体验

打开 [publication-language.http](../http/publication-language.http)，按编号逐项执行。第9与13项分别调用一次真实模型；助手本轮没有执行。第9项期望只说“知乎”时追问，第13项期望明确女频后保存。偏离期望时停止后续步骤并保留响应，不把演示目标写成已通过成绩。只验证确定性选项可继续使用 [publication-setup.http](../http/publication-setup.http)，无模型费用。
