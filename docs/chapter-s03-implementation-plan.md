# S03 Chapter Implementation Plan

> 使用 executing-plans 在当前会话顺序实施；不派生子Agent。先失败测试再实现，完成前运行 verification-before-completion。

**Goal:** 同一网页对话完成第一章待审、修改、采用、历史恢复和下一章续写。

**Architecture:** 沿用S02 MySQL权威、MyBatis XML、短事务和持久Journal，新增chapter领域及application/chapter编排；Studio仅分发并展示，不把模型建议当采用授权。

**Tech Stack:** Java release17，Boot4.2.0，MyBatis4.1.0，MySQL8.4，Flyway。

**Spec:** D:/ShiNian/docs/planning/拾念架构/模块设计/28-逐章创作S03最小闭环.md。

## Global Constraints

- 原仓库无HEAD，复用storage-s02-java隔离副本；保护原data与索引，不制造首次提交。
- 旧练习数据不迁移；真库测试仅shinian_s02_test范围，8081新作品库不作为测试fixture。
- 模型不进入写事务；没有新的真实模型调用授权，不运行付费验收。
- 原有作品／大纲流程兼容；一次性产出、素材库、复杂多Agent不在本轮展开。

## Tasks

- [x] S03a 存储：先运行MySqlChapterTest空目录失败；新增V005、ChapterVersion/ChapterDocument、ChapterMapper/XML、ChapterStore和GET目录；显式映射、外键和当前引用。创建／修订／采用／恢复测试检查历史及旧稿不变。
- [x] S03b 编排：ChapterActionInterpreter解释完整当前消息，ChapterGenerator接收采用大纲／要求／精确Skill／前文；ChapterService冻结输入、事务外调用、复核后版本＋回复＋回执一起写；测试截断、过期、重复、回滚和重启。
- [x] S03c 对话：扩展Studio路由及可选显示章节依据；保留旧构造器／请求；正文面板展示章节与历史，动作仍从对话提出。
- [x] S03d 验收与集成：针对性真库与全量离线回归、Chrome固定模型体验；哈希守卫同步本次代码／文档，更新学习进度，说明尚未验收的真实语义和篇幅质量。

执行记录和日志置于D:/InfiniteChat/shinian-java-learning/chapter-s03，不含密钥或真实作品。模块28是设计契约，勾选状态须依据实际测试，不能因写了文档自动完成。
