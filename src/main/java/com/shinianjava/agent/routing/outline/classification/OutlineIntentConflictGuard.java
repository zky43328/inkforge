package com.shinianjava.agent.routing.outline.classification;

/**
 * 旧版临时关键词保护，保留历史基线，等待 V2 结构化语义替换。
 *
 * <p>双词命中不理解否定、引用与先后关系，不能作为可靠语义安全边界。
 * 尤其不能据此保证“先修改再给我看”会按新产品规则追问。</p>
 */
public final class OutlineIntentConflictGuard {

    private static final String ADOPTION_MARKERS =
            "采用|确认|按这个大纲写|按这个写|开始创作|进入正文|可以开始";
    private static final String REVISION_MARKERS =
            "修改|改成|调整|重写|换成|补充|节奏太|结尾.*不要|背景改|还得改";

    public boolean hasConflict(String userMessage) {
        if (userMessage == null || userMessage.isBlank()) {
            return false;
        }
        return userMessage.matches("(?s).*?(" + ADOPTION_MARKERS + ").*?"
                + "(?s).*?(" + REVISION_MARKERS + ").*")
                || userMessage.matches("(?s).*?(" + REVISION_MARKERS + ").*?"
                + "(?s).*?(" + ADOPTION_MARKERS + ").*");
    }
}
