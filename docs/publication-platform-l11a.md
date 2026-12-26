# L11a：作品平台设置与受控 Skill

> 当前L11a／b／c均已离线完成，后续范围见[L11c体验与输入准备](publication-platform-l11c.md)。本文保留L11a历史边界。

本阶段完成明确选项选择、唯一 Skill 加载、准备状态查询和平台选择历史。自然语言解释属于 L11b；采用后导航、体验页面、正文输入组合属于 L11c。资源可加载并不代表已经发送给生成模型。

> 后续状态：L11b已实现MESSAGE及来源复用，见[自然语言平台选择](publication-platform-l11b.md)。本文保留L11a当时的范围；其中MESSAGE不可用仅描述L11a版本，当前生产实例已注入解释器。

## 从一次选择理解流程

```mermaid
flowchart TD
    A[明确采用大纲] --> B[查询 publication-setup]
    B --> C{已有配置且资源摘要相同?}
    C -->|否| D[选择通用 / 女频 / 男频之一]
    D --> E[提交操作编号和看到的版本]
    E --> F{原操作已有结果?}
    F -->|是| G[回放原回执]
    F -->|否| H[核对大纲 / 要求 / 平台修订]
    H -->|变化| I[409 重新查看准备状态]
    H -->|未变| J[构建新选择与整份写作快照]
    J --> K{文件保存成功?}
    K -->|是| L[发布内存快照并登记回执]
    K -->|否| M[保持原内存并登记失败]
    L --> N[再次查询当前准备状态]
    C -->|是| O[READY_FOR_CHAPTER_SETUP]
    N --> O
```

可以把选择记录理解成“这部作品从现在起选用哪一套方法”。它记录选择时的正式大纲版本，后来采用新大纲也不会丢失平台配置。旧操作回执说明当时发生的事，准备查询说明现在可做的事，两者不能互相替代。

## 阅读顺序与职责

| 入口 | 负责的问题 |
| --- | --- |
| `application/publication/PublicationController` | 严格检查 JSON 字段和类型，提供选择、准备与结果查询 |
| `PublicationService` | 作品与会话归属、依据检查、同请求回放、选择协调 |
| `PublicationOperations` | 当前进程的有界操作登记，最多 1024 条，不驱逐旧回执 |
| `agent/skill/SkillCatalog` | 固定三套资源映射，启动校验，缓存不可变完整内容及摘要 |
| `writing/platform/PlatformSelection` | 保存选用配置、Skill 版本、资源摘要和来源的不可变记录 |
| `writing/snapshot/WritingSnapshotService` | 在同一锁中比较平台修订与大纲历史，先保存再发布 |

`agent/skill` 不修改稿件；`writing/platform` 不依赖 DeepSeek。明确点击不需要模型，也不虚构作者消息。会话服务新增无来源消息的条件提交重载，原来源校验入口仍保留。

## 查询与选择契约

| 请求 | 行为 |
| --- | --- |
| `GET /works/{w}/publication-setup` | 只读作品准备状态 |
| `GET /works/{w}/conversations/{c}/publication-setup` | 另核验会话归属 |
| `POST /works/{w}/conversations/{c}/publication-selections` | 提交明确选项 |
| `GET /works/{w}/conversations/{c}/publication-selections` | 查看该作品平台选择历史 |
| `GET /works/{w}/conversations/{c}/publication-selection-operations/{id}` | 查询本会话原操作结果 |

查询返回 `stage`、`basis`、`selection`、`question`、`options`、`skill`。`skill` 仅为资源标识与摘要，不返回完整提示词。状态为：

- `REQUIRE_OUTLINE`：尚未明确采用大纲，待审稿不能代替正式稿。
- `SELECT_PLATFORM`：已有正式大纲，尚未选择配置。
- `RECONFIRM_SKILL`：已选配置对应的打包资源变化，需要重新确认。
- `READY_FOR_CHAPTER_SETUP`：已选配置与当前 Skill 一致，可进入后续章节设置。

`basis` 含 `acceptedOutlineVersion`、`requirementVersion`、`selectionRevision`、`pendingOutlineVersion`。已有待审大纲时仍明确使用正式稿，并不会自动采用待审稿。

```json
{
  "operationId": "platform-first-001",
  "expectedOutlineVersion": 1,
  "expectedRequirementVersion": 0,
  "expectedSelectionRevision": 0,
  "input": {"type": "OPTION", "profileId": "zhihu_yanxuan_female"}
}
```

不传资源路径。支持 `zhihu_yanxuan`、`zhihu_yanxuan_female`、`zhihu_yanxuan_male`，每次只选择一套完整 Skill。缺失、额外、重复字段、尾随 JSON、数字字符串和越界数字均拒绝。`MESSAGE` 当前返回 `INPUT_MODE_NOT_AVAILABLE`，没有使用关键词假装理解自然语言。

首次或切换成功为 `SELECTED`；在当前依据下选择相同配置和资源为 `UNCHANGED`，不写文件、不增加修订。响应中的 `receipt` 是当次历史事实。

## 版本、失败与重复请求

锁顺序为要求 → 会话 → 本功能操作登记 → 写作快照。明确选项没有慢模型调用，核验与保存连续完成。两个会话按同一 `expectedSelectionRevision` 提交，只有先成功者能新增修订，另一个返回 409。

同一作品／会话／操作编号与同负载回放原结果；变更负载为 `OPERATION_MISMATCH`。旧回执不会随后来切换或采用新大纲改变。登记满时拒绝新操作，仍能查询或回放旧操作。

文件 IO 保存失败返回 `PLATFORM_SAVE_FAILED`，不发布新内存，原编号回放失败，依据未变时可用新编号重试。存储出现意外运行时异常则登记终态 `COMMIT_RESULT_UNKNOWN`，不永久显示运行中，也不声称没有发生持久化；先核查历史与存储，不能直接换编号重试。

未知操作只说明当前进程找不到记录，不能证明没有保存。选择历史随统一快照保存，操作登记仍只在内存。作品、会话、要求也尚未统一持久化，不能宣称已有整套跨重启恢复。

## Skill 资源边界

资源只从固定 classpath 路径读取 `SKILL.md` 和 `references/format.md`。每文件最多 64 KiB、整套最多 128 KiB，严格 UTF-8；缺失、空内容或元数据不一致导致启动失败。使用显式声明的 SnakeYAML 安全构造器，禁止重复键、自定义对象标签和集合别名，并限制嵌套。

资源摘要覆盖相对路径及原始字节，均带长度前缀；既记录单文件 SHA-256，也记录整套摘要。源 YAML 的 `source-sha256` 只是出处，不能代替当前 Skill 摘要。三套完整内容启动时校验并缓存，不热更新；本次没有更改已经转换的资源。

## 验证与体验

离线验证覆盖资源隔离、非法资源拒绝、文件往返兼容、保存失败、旧写路径保留平台历史、依据变化、并发、回放、严格 HTTP 和归属。固定输出与程序测试不构成写作质量或自然语言准确率。

按 [publication-setup.http](../http/publication-setup.http) 逐项运行，可在独立体验数据中完成人工待审稿、明确采用、选择女频、查询回执和切换男频，全程没有模型调用。加载新代码需自行重启原体验后端，再从第一项重建内存作品／会话。

详细结果见 [本轮实施证据](<D:/InfiniteChat/shinian-java-learning/platform-skill-l11a/README.md>)；方案见 [模块23](<D:/ShiNian/docs/planning/拾念架构/模块设计/23-平台选择与受控Skill加载-L11详细设计.md>)。
