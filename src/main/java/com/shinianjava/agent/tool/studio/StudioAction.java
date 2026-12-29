package com.shinianjava.agent.tool.studio;

/**
 * 路线B 创作动作清单：只描述“能做什么、是否需作者确认”，不含业务状态、不执行任何写入。
 * effect 决定模型能否直接触发；WRITE_CONFIRM 只能“提议”，由作者确认后再执行。
 */
public enum StudioAction {
    READ_MEMORY("read_memory", Effect.READ,
            "只读回查人物现状、事件出处、旧讨论；不修改任何内容",
            "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"),
    SHOW_MANUSCRIPT("show_manuscript", Effect.READ,
            "只打开已采用的正式全文面板供作者下载；不采用、不定稿、不改稿",
            "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"),
    PROPOSE_OUTLINE("propose_outline", Effect.GENERATE_DRAFT,
            "生成当前作品的大纲待审稿；只新增待审版本，不采用或覆盖旧稿",
            "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}"),
    GENERATE_CHAPTER("generate_chapter", Effect.GENERATE_DRAFT,
            "生成指定章节的待审稿；只新增待审版本，不采用、不覆盖正式稿",
            "{\"type\":\"object\",\"properties\":{\"chapterNo\":{\"type\":\"integer\",\"minimum\":1}},\"required\":[\"chapterNo\"],\"additionalProperties\":false}"),
    REVISE_CHAPTER("revise_chapter", Effect.GENERATE_DRAFT,
            "按作者意见产出指定章节的修改版待审稿；不采用、不覆盖正式稿",
            "{\"type\":\"object\",\"properties\":{\"chapterNo\":{\"type\":\"integer\",\"minimum\":1}},\"required\":[\"chapterNo\"],\"additionalProperties\":false}"),
    SELECT_PLATFORM("select_platform", Effect.SELECTION,
            "记录作者选择的创作平台与频道（可再次更改）",
            "{\"type\":\"object\",\"properties\":{\"platform\":{\"type\":\"string\"},\"channel\":{\"type\":\"string\"}},\"required\":[\"platform\"],\"additionalProperties\":false}"),
    ADOPT_OUTLINE("adopt_outline", Effect.WRITE_CONFIRM,
            "采用指定版本大纲为正式稿；会改变正式依据，必须由作者确认",
            "{\"type\":\"object\",\"properties\":{\"version\":{\"type\":\"integer\",\"minimum\":1}},\"required\":[\"version\"],\"additionalProperties\":false}"),
    ADOPT_CHAPTER("adopt_chapter", Effect.WRITE_CONFIRM,
            "采用或覆盖指定章节版本为正式稿；必须由作者确认",
            "{\"type\":\"object\",\"properties\":{\"chapterNo\":{\"type\":\"integer\",\"minimum\":1},\"version\":{\"type\":\"integer\",\"minimum\":1}},\"required\":[\"chapterNo\"],\"additionalProperties\":false}"),
    PROPOSE_MEMORY_CORRECTION("propose_memory_correction", Effect.WRITE_CONFIRM,
            "修改某章的章节记忆提取；会改变故事记忆，必须由作者确认",
            "{\"type\":\"object\",\"properties\":{\"chapterNo\":{\"type\":\"integer\",\"minimum\":1}},\"required\":[\"chapterNo\"],\"additionalProperties\":false}");

    /** 动作副作用级别：只读 / 生成待审稿 / 记录选择 / 需确认的写操作。 */
    public enum Effect { READ, GENERATE_DRAFT, SELECTION, WRITE_CONFIRM }

    private final String toolName;
    private final Effect effect;
    private final String description;
    private final String parametersJson;

    StudioAction(String toolName, Effect effect, String description, String parametersJson) {
        this.toolName = toolName;
        this.effect = effect;
        this.description = description;
        this.parametersJson = parametersJson;
    }

    public String toolName() { return toolName; }
    public Effect effect() { return effect; }
    public String description() { return description; }
    public String parametersJson() { return parametersJson; }

    /** 模型能否直接执行该动作：只有“需确认的写操作”返回 false，其余（只读/生成待审/记录选择）为 true。 */
    public boolean modelMayExecuteDirectly() { return effect != Effect.WRITE_CONFIRM; }
}
