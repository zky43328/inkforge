# S02：MyBatis保存与恢复

沿用当前单体和对话入口，新增`mysql` profile。默认旧模式保留；不要直接用正式旧数据试切换。

## 组成

- Spring Boot4.2.0／Java release17，原生MyBatis Starter4.1.0。
- MySQL8.4 LTS、Flyway及Spring声明式事务。
- 显式Mapper／XML，按work、conversation、requirement、outline、platform分包。
- `application/persistence`负责短提交、两类问题／工作流恢复和持久操作记录。
- `db/mysql/V001..V004`建立14张应用表；修改结构时增加迁移，不改已经应用的迁移。

## 配置与验收

仅为隔离库设置`SHINIAN_DB_URL`、`SHINIAN_DB_USER`、`SHINIAN_DB_PASSWORD`，启用`mysql` profile。URL示例：`jdbc:mysql://127.0.0.1:3318/shinian_s02_test?connectionTimeZone=UTC&characterEncoding=UTF-8&allowPublicKeyRetrieval=true&useSSL=false`。该示例只用于本地隔离验收，远程部署应使用相应TLS配置。

默认离线回归：`./mvnw.cmd -q test`。专属真库验收：设置上述环境后，运行`./mvnw.cmd -q -Dtest=MySqlStorageTest,MySqlOperationTest,MySqlWorkflowTest,MySqlRecoveryTest test`。真库测试要求URL包含`shinian_s02_test`；未配置时会跳过，不能把跳过当通过。不要对真实作品库运行这些测试。

测试覆盖新上下文恢复、待审／采用分离、精确Skill绑定、真正SQL外键失败回滚、要求确认后失败恢复、原ID／同源回放、并发去重、慢模型期间消息变化和子JVM强制退出。无真实模型调用。

## 提交规则

先在短事务中固定输入并登记操作，事务外调用模型，再在短事务中重新核对依据并保存内容与领域回执。原ID只回放；只有明确未产生内容效果的失败才能释放来源让新ID重试。要求确认和后续生成分开提交，确认成功不会因为生成失败被撤销。

数据库同一时间只允许一个本项目后端接管：MySQL会话锁用于运行权，模型等待不持有业务行锁。重启标记旧RUNNING中断，不自动付费重跑。已提交的业务回执优先于响应准备失败；数据库不可达时不能断言没有保存。

初始上限：每种操作1024个外部键、单份回执8MiB；可通过`storage.operations.max-keys-per-kind`和`max-receipt-bytes`调整，满额拒绝而不淘汰历史。I05原始轨迹仍仅内存手动导出，临时模型密钥仍不落盘。

mysql模式的旧Story／候选练习文件使用独立路径，不与正式Work或旧文件混写。2026-12-23用户明确旧内容只是练习数据并决定丢弃：不再迁移、不阻塞后续章节；旧文件与备份保留，不物理删除。新作品从独立MySQL库开始。章节闭环尚待实施。

## 旧数据盘点

`scripts/inventory-legacy-storage.py --snapshot <旧快照> --live-url http://127.0.0.1:8080 --output <新的私有备份目录>`只读旧文件／GET接口并写独立备份，不导入、不改库。导出包含作者内容，请放在不受版本控制的私有目录。多次GET不是原子迁移快照；旧接口不能导出所有问题／操作登记，工具会报告缺口，不猜测补齐。

详细实施、设计差异和切换前置见Obsidian模块27；执行证据见`D:/InfiniteChat/shinian-java-learning/storage-s02-mybatis`。

## 从新作品库开始（2026-12-23）

`scripts/start-mysql-studio.ps1`会构建当前项目并以前台MySQL模式启动，默认地址`http://localhost:8081/`；Ctrl+C停止。已有端口占用时拒绝启动，不停止其他服务。重启使用相同数据库即可找回作品。脚本仅用于本地，绑定127.0.0.1，不创建或清空数据库，不改账户级环境变量；构建跳过测试不代表额外测试通过。

```powershell
# 已经配置SHINIAN_DB_URL、SHINIAN_DB_USER、SHINIAN_DB_PASSWORD时：
.\scripts\start-mysql-studio.ps1
# 或读取仓库外的私有JSON（url、username、password）：
.\scripts\start-mysql-studio.ps1 -DatabaseConfig 'D:\private\workspace.json'
```

本机已准备独立`shinian_s02_workspace`，与`shinian_s02_test*`验收库分开；旧3306和旧文件不动。快捷入口是`D:/InfiniteChat/shinian-java-learning/storage-s02-mybatis/start-mysql-studio.ps1`，仅引用本机私有配置，不含密钥。数据库容器`shinian-s02-mysql84`需保持运行。

另用`shinian_s02_test_ui`执行了打包进程停止／重启检查：作品、会话、消息恢复一致，首页／脚本可读，没有回退旧JSON，真实模型调用0。报告在学习证据目录`workspace-restart-report.json`。这不增加语义质量或性能指标。

网页临时模型设置／密钥不持久化，重启后需在“模型”中重新应用；业务作品恢复与模型配置恢复是两件事。
