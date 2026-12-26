# L10：模型如何受控地提交待审大纲

入口为 `POST /works/{workId}/conversations/{conversationId}/outline-proposals`，接明确的生成／修订命令。[体验请求](../http/outline-proposals.http)自动记录作品／会话ID，逐条执行。[验证证据](<D:/InfiniteChat/shinian-java-learning/harness-l10-runtime/README.md>)只证明离线机制，没有真实模型质量成绩。

## 从请求到保存

```text
OutlineProposalController 严格解析原始JSON
  → OutlineProposalService 检查归属、查原操作、冻结创作输入
  → ToolLoop.runUntilSubmitted 在锁外调用模型
  → SubmitOutlineProposalTool 严格检查唯一content参数
  → 应用提交器短锁内复核要求、消息、大纲及截止时间
  → OutlineVersionService.createPendingIfUnchanged
  → WritingSnapshotService 保存新快照，再发布内存
  → 登记实际版本回执，直接结束运行
```

例如第2版已采用，作者要求加强中段，提交后追加第3版待审稿，第2版仍正式有效。作者满意后走原采用接口。

首稿须targetOutlineVersion显式null且历史为空。修订须指定当前审阅目标，沿用最新待审稿优先、否则采用稿的已有规则；本课没有历史分支合并。

模型只传 `{"content":"完整大纲"}`。作品、会话、操作ID、来源及依据由后端绑定。多余／重复字段、尾随JSON、错误类型和超大参数都不能提交。

## 为什么保存后直接返回

只读可以“执行工具→回传→模型回答”。保存新稿会改变自己的大纲历史，再用旧历史检查就会误判自身失败；也无需额外等模型说保存成功。

写入口仅注册提交工具，每轮最多一个调用，成功直接返回后端固定话术和实际版本。最后一轮允许唯一合法提交；原只读入口仍保持末轮保护。参数错误／未知工具可在预算内修正，双调用整批拒绝。

保存前检查时间，包括等待取得提交锁之后。同步落盘开始后无法精确中断；成功落盘却超过期限，仍返回SUBMITTED，warning为DEADLINE_EXCEEDED_AFTER_COMMIT。

## 重复请求与回执

- 同operationId回放；改来源／目标返回409 OPERATION_MISMATCH。
- 同作品／会话／作者消息换ID，关联原操作；生成中POST返回409 OPERATION_IN_PROGRESS，查询为200 RUNNING。
- 成功返回200 SUBMITTED和实际receipt.proposalVersion。statusAtCommit是历史提交状态，当前状态查大纲历史。
- 已结束失败的原ID只回放失败；无提交且依据仍有效时才用新ID重试。
- 默认最多1024个ID，别名计数，满时503，不静默淘汰记录。

查询：`GET /works/{workId}/conversations/{conversationId}/outline-proposal-operations/{operationId}`。失败操作查询返回原错误HTTP状态与error；不会再次运行模型。

工具结果编码或轨迹整理失败时，应用层先查实际保存回执，有回执就报告已提交并提示COMMITTED_RESULT_RECOVERED；不能把已保存降级成“没保存”。HTTP响应丢失时查询或原样重发即可核查。

登记器留在application/outline/proposal功能包，目前仅本流程使用，避免runtime依赖应用DTO或提前替换旧登记器。runtime/tool继续承载通用轨迹。去重只覆盖新入口，旧入口并发仍靠大纲条件保存保护。

## 依据、预算与当前边界

锁序：要求→会话→操作登记→写作快照；模型在锁外。生成等待期间出现新消息、要求或任何大纲历史变化，拒绝旧稿保存，不自动换最新版。

agent.proposal独立配置：模型3次、工具3次、每轮固定1个、输出8192tokens、总120秒、arguments64KiB、正文16000个UTF-16字符单元、初始创作JSON128KiB。输入上限不是厂商整个请求的token上限。客户端HTTP超时仍取较小限制，无自动重试。

诊断轨迹只返回长度、哈希、次数、阶段和停止原因。L10使用独立提示词／工具版本；目标／要求版本在basis，产物版本在receipt。trace保留的expectedAcceptedVersion在本入口为null，不把待审目标冒称采用版本。

待审稿落盘，操作登记及作品／会话／要求仍有内存状态，不能声称跨重启exactly-once。查询404也不能证明没保存过，先核查已有历史；完整持久任务恢复留待后续。

本课没有把creative-turns、outline-review或outline-generation改走新循环，也不替代自然语言识别、信息充分性或要求冲突确认。自然对话接入需要沿用已有交互契约继续验证。

建议阅读顺序：请求／响应→OutlineProposalService的save方法→原条件保存→OutlineProposalOperations→工具→循环；先看清“保存后登记回执”，再回头读冻结与重复请求分支。
