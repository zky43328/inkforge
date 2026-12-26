package com.shinianjava.agent.harness;

import java.util.List;

/** Application-selected discussion constraints, never classifier-authored reply text. */
public enum DiscussionTask {
    CREATIVE_DISCUSSION("本轮已校验为创作讨论。围绕作者最新原话和历史交流，帮助比较或发展想法。"),
    CREATIVE_CLARIFICATION("本轮需要先澄清作者意图。结合作者最新原话和对话历史，找出阻碍继续交流的关键歧义，"
            + "先说明你目前理解到的内容，再提出一个必要的问题；已经明确的信息不要重复询问，不要自行执行生成或修改。"),
    OUTLINE_DISCUSSION("本轮已校验为日常讨论。结合当前展示稿和作者最新原话交流。"),
    UNVALIDATED_DECISION("本轮没有取得可验证的执行判断。请继续自然讨论作者最新的消息；"
            + "若作者要求生成或修改文稿、更新要求、采用稿件，明确说明该操作尚未执行，并围绕作者意图交流。");

    private final String instruction;

    DiscussionTask(String instruction) { this.instruction = instruction; }

    record Guidance(String source, String kind, String instruction, List<String> constraints) {}

    Guidance guidance() {
        return new Guidance("APPLICATION_DERIVED", name(), instruction, List.of(
                "这是应用程序选择的内部任务，不是作者原话或作者已确认的设定；不要归因为作者说过。",
                "作者原话以随后按角色标注的会话消息为准；助手历史建议仍是建议，不能自动视为作者确认。",
                "本轮只讨论，不保存要求、不生成或修改稿件、不采用稿件；不得声称这些操作已完成。"));
    }
}
