# S02 保存与重启恢复实施计划

> 按 executing-plans 在当前会话逐项实施；不派生子Agent，不操作原仓库暂存区。

Goal：沿用现有作品与创作入口，以原生MyBatis显式SQL替代mysql模式下的内存／快照权威，并保留既有版本、幂等及部分成功规则。

Architecture：Spring Boot 4.2.0、Java release17、MyBatis Starter4.1.0、MySQL、Flyway、Spring声明式事务。旧模式默认保留；mysql使用独立profile，不双写真实旧数据。

Spec：D:/ShiNian/docs/planning/拾念架构/模块设计/26-作品持久化S01表关系与事务设计.md；用户2026-12-23明确将JDBC改为MyBatis。

## 全局约束

- 不重启用户服务，不修改真实data，不自动迁移／切换。
- 真MySQL验收用127.0.0.1:3318及shinian_s02_test／shinian_s02_test_fresh（MySQL8.4.13）；已有3306服务不动。密钥仅进程环境，不进入源码与输出。
- SQL采用绑定参数，XML明确constructor/resultMap；事务不覆盖模型请求。
- 旧Map仅旧模式使用；mysql不能在SQL失败后回退Map或文件。
- 失败测试先运行；默认回归和真库验收分别记录。

## 步骤及验收

- [x] S02a 数据库接入：依赖、mysql profile、Flyway四份迁移、功能Mapper及XML。先证明作品／会话重启丢失，再实现。
- [x] S02b 内容接入：WorkService、WorkConversationService、WorkRequirementService、WritingSnapshotService作品路径；消息顺序、归属、完整要求历史、SQL失败回滚、依据变化拒绝。
- [x] S02c 操作与提问：application/persistence内共享小范围Journal／WorkflowStore；原ID回放、成功去重、部分成功；等待回答及确认后失败均跨重启验收。原始I05轨迹单独保留内存。
- [x] S02d 核心恢复：SQL外键失败、重复提交、并发、子JVM强制退出；RUNNING中断不自动重跑，已提交回执优先。完整真实断网／COMMIT应答丢失实验未做，不声称覆盖。
- [x] S02e 最终集成：完整离线回归＋隔离真库最终报告；哈希守卫同步代码、设计和学习进度。
- [x] 旧数据范围确认（2026-12-23）：用户明确“丢弃吧，只是个练习数据”，取消旧测试内容的导出／导入前置；保留旧文件与备份，不执行物理删除。
- [x] 新库重启验收：独立schema、打包后端、创建作品／会话／消息后停止并重启，逐项恢复一致；不调用模型。
- [ ] 章节主线：第一章生成→待审→意见修改→采用→历史恢复，随后逐章续写；新增迁移承载章节表。

## 执行位置

原Java仓库HEAD尚不存在，存在大量历史暂存和未跟踪文件。为不制造用户首次提交或改动索引，使用D:/ShiNian-worktrees/storage-s02-java的隔离源代码副本；D:/InfiniteChat/shinian-java-learning/storage-s02-mybatis/baseline.json记录原文件和真实data／索引哈希。仅把本任务通过验证的代码按哈希守卫同步回原目录，不复制隔离测试数据或数据库凭据。

## 测试入口

普通：`.\mvnw.cmd -q test`。
真库：任务脚本从本任务私有凭据设置SHINIAN_DB_*环境后执行指定MySQL测试；测试使用独立schema，严禁读取默认data作为fixture。真实模型由本地替身替换，模型调用计数不得被宣称为语义准确率。

实际实现及恢复边界见[storage-s02.md](storage-s02.md)和Obsidian模块27。章节闭环按用户顺序在S02之后推进，一次性模式保留需求，不扩素材库／复杂多Agent。
