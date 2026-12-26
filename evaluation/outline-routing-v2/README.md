# V2 候选评测数据

> I06语义边界更新：作者确认评价／拒绝／修改三类行为；Prompt i06-4已补充，独立6条开发样本的固定输出服务核验通过，全量314项仍通过。新增真实调用0、无新版识别成绩；原DEV60与HOLDOUT30未改，默认V1。 [评价与修改边界实施证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-feedback-boundary/README.md>)。

**这不是人工标注真值或已通过验收的模型成绩。**两个数据文件的 review.status 均为 AI_DRAFT，由助手起草。纯策略fixture60/60、30/30与既有提交测试之外，已完成首轮60条真实DEV探索；动作52/60、联合48/60均为与草稿标签匹配，不是人工准确率。

- [dev.json](dev.json)：60 条／30 个对照组，供复核和开发调试。
- [review-dev.md](review-dev.md)：开发标签的阅读入口，原始完整上下文仍以 JSON 为准。
- [holdout.json](holdout.json)：30 条／15 个候选组。尚未人工复核，不能称独立保留验收集。
- [manifest.json](manifest.json)：当前草稿原文摘要和数量；independentHoldoutEstablished=false。
- [commit-gates.json](commit-gates.json)：20 组已存在的实际服务／HTTP 状态测试；不是自然语言模型指标。

数据契约 outline-routing-benchmark-v1；标注规则 outline-label-policy-i06-1。每条保留 stage（输入方法固定 OUTLINE_REVIEW）、原大纲／前文／当前消息、有效问题或 null、所看版本／已知版本／待审状态、可接受理解集合、预期动作、预期写入和理由。

两类已确认复合请求“先修改再给我看”“可以采用但还得改”都先追问。其他标签仍待人工核对；不要为贴合模型答案而偷偷改标签。多个备选应反映真实可接受的歧义，每个备选都要有完整且自洽的状态、意图、关系、目标与证据，不是笼统放宽到任意答案。

复核步骤：逐条读输入和问题 → 校对证据／目标／语义 → 检查动作是否符合产品规则 → 记录分歧理由 → 更新 datasetVersion 和审核信息 → 更新摘要并保留原版。需整份复核完才填写 HUMAN_REVIEWED／reviewedBy／reviewedAt；该字段只是审核声明。保留候选如果参与反复调试，应降为开发资料并另建真正保留集，不能只改状态就称独立。

分组和原文去重不能发现全部语义模板泄漏；人工需要再审查。约 90 条也不足以承诺泛化或安全。详细指标、运行方法与限制见 [I06 工程说明](../../docs/outline-routing-evaluation-i06.md)。


## candidate-2与首轮真实探索

DEV已从candidate-1递增candidate-2：修复当前消息引用、澄清问题的根消息与上下文、澄清后具体修订要求；所有待分类作者原文、可接受语义、预期动作及理由保持不变，review仍AI_DRAFT。旧输入与修复清单保留，SHA256以manifest为准。HOLDOUT未变。

首轮deepseek-flash单轮60次均留证，59条结构合法；动作52/60、联合48/60。13条差例待复核，未据输出调整标签或阈值；本轮不能宣称可信保留集验收或泛化提升。[首轮报告](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-exploration/README.md>)。


## 独立的评价／修改边界开发样本

[feedback-boundary-dev.json](feedback-boundary-dev.json)：6条独立DEV样本，含相同当前消息、不同前文对照，不并入原DEV60，不修改manifest原有两份数据摘要。标签仍AI_DRAFT；固定输出核验仅证明已给定理解时的后端行为，不能作为模型识别成绩。[评价与修改边界实施证据](<D:/InfiniteChat/shinian-java-learning/intent-routing-i06-feedback-boundary/README.md>)。
