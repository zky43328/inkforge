# 知乎平台 Skill 资料转换

本次完成用户提供的三份 YAML 到三套项目内 Skill 资源的转换。仅资料已就绪，L11 的平台询问、配置保存、选择器、加载器、正文接入及运行版本记录尚未实现。没有修改 Java 业务代码、依赖、HTTP 或应用配置。

## 文件与选择

| 原 platform ID | Skill 入口 | 适用配置 |
| --- | --- | --- |
| zhihu_yanxuan | [通用 SKILL.md](../src/main/resources/skills/zhihu-yanxuan/SKILL.md) | 通用经验写法 |
| zhihu_yanxuan_female | [女频 SKILL.md](../src/main/resources/skills/zhihu-yanxuan-female/SKILL.md) | 情绪与人物立场推进 |
| zhihu_yanxuan_male | [男频 SKILL.md](../src/main/resources/skills/zhihu-yanxuan-male/SKILL.md) | 事件与行动推进 |

每个目录有 SKILL.md 和 references/format.md。SKILL.md 使用 name、description 的 YAML frontmatter 和 Markdown 方法正文；metadata 保留版本1.0.0、原平台ID、源文件名和SHA-256。没有另引一套插件格式，也未安装到 Codex 的全局 skills。

三个配置互斥，每次选择一个完整配置；女频／男频不自动叠加通用版。平台均为知乎盐选，频道是进一步选择的写作配置。后端如何询问及绑定选择将在 L11 设计中落实，不自动根据人物性别分类。Skill资源路径不等于已存在的HTTP请求字段。

## 转换依据

来源是 D:/WritingAgent/config/platform_rules 下的三份同名YAML，由用户提供。原文件不改；精确副本、SHA-256、旧规则对象及字段清单保存在[转换证据](<D:/InfiniteChat/shinian-java-learning/zhihu-skills-conversion/README.md>)。这些资料属于人工经验整理，本次未核验知乎官方要求，也未复核其引用的语料、统计、旧仓库实验和结论。

| 原内容 | 新位置／处理 |
| --- | --- |
| platform | metadata.platform-id；用于未来受控映射 |
| writing_standards.tone / genre_preference | SKILL.md 写作方法，保留频道差异，去掉收益或过稿保证 |
| pacing / opening / style_rules | SKILL.md 写作方法；原在 writing_standards 或 plot_standards 下的均处理 |
| word_count | SKILL.md 保留篇幅方向；格式参考保留具体数值，建议不升级为门禁 |
| 通用 multi_submit_hint | 保留改稿检查建议；跨平台迁移须另行确认 |
| 男频 multi_submit_hint | 个案记录保留在源副本，不注入“男频更易签约”的普遍指令 |
| format_spec 的所有 ID、label、param | 各自 references/format.md 原样列出，另补范围及歧义解释 |
| tier / severity / when | 迁移证据保留；final映射终稿范围，fix/gate/report不是当前Java执行能力 |
| slo_rules: [] | 保留空集事实，不补造SLO或硬门禁 |
| Python文件名、修复器、节号注入、hr-31标定及历史实验注释 | 源副本留档；不当作新项目已具备的能力 |
| 完读率45%+、签约案例、旧产出统计 | 不作为新项目的目标保证、质量成绩或简历数据 |

## 歧义与处理

- 通用版“每节50–100字”与段落100字上限混用：保留原标签，以明确参数100作为段落上限，50–100作为段落建议，不重排已采用大纲的章节。
- 男频旧注释20字和当前参数25字冲突：使用当前25，保留修订记录；不硬切半句。
- 女频“100%第一人称”和旧第三人称比例0.2不能直接等同：保留第一人称视角要求及原参数凭据，不启用代词比例门禁。
- 女频fmt-quote-double按原label使用「」，不按ID猜双引号。
- 男频“12节以上”按min_count=12解释为至少12，不擅自收紧到13。女频亦至少12。
- 通用每章留钩子不强迫最终结局留未完结；“全文完”只属于完整终稿。
- 对屏幕行数、对话比例、回忆长度、剧情点等未定义或需语义识别的内容，不宣称已有精确检查器。字数口径仅为后续设计建议，未实现，亦未保证与Python一致。
- 作者要求／已采用大纲与经验配置冲突：说明并等待作者选择；Skill不能自行改大纲、采用候选或授予工具权限。

## 后续接入边界

已确认的产品顺序：明确采用大纲 → 询问平台 → 选择知乎及具体配置 → 加载对应Skill → 准备正文。未来加载器需要同时解析受控元数据并加载所需格式参考，记录本次实际加载的版本和内容摘要；不能只读SKILL.md却假定格式文件已经在模型上下文中。

平台选择保存、失效检查、版本绑定、章节生成和运行记录仍需L11详细设计及实现。当前通过结构和资料覆盖检查，不代表模型会遵守规则，也不证明该Skill改善质量。未进行真实模型调用、付费对照或Java运行时验收；没有新增Java测试成绩。
