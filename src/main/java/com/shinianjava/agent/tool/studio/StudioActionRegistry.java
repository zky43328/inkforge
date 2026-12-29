package com.shinianjava.agent.tool.studio;

import java.util.List;
import java.util.Optional;

/**
 * 按工作台阶段给出“本轮允许模型选择的动作白名单”。
 * 未知/讨论阶段一律保守地只给只读动作，永不放行写工具——即使路由出错也不会误触发写。
 */
public final class StudioActionRegistry {
    private StudioActionRegistry() {}

    private static final List<StudioAction> READ_ONLY = List.of(StudioAction.READ_MEMORY);

    public static List<StudioAction> legalFor(String stage) {
        if (stage == null) return READ_ONLY;
        return switch (stage) {
            case "REVIEW_OUTLINE" ->
                    List.of(StudioAction.READ_MEMORY, StudioAction.PROPOSE_OUTLINE, StudioAction.ADOPT_OUTLINE);
            case "SELECT_PLATFORM" ->
                    List.of(StudioAction.READ_MEMORY, StudioAction.SELECT_PLATFORM);
            case "READY_FOR_CHAPTER_SETUP", "CONTINUE_CHAPTER" ->
                    List.of(StudioAction.READ_MEMORY, StudioAction.GENERATE_CHAPTER,
                            StudioAction.SELECT_PLATFORM, StudioAction.SHOW_MANUSCRIPT);
            case "REVIEW_CHAPTER" ->
                    List.of(StudioAction.READ_MEMORY, StudioAction.REVISE_CHAPTER,
                            StudioAction.GENERATE_CHAPTER, StudioAction.ADOPT_CHAPTER);
            case "MANUSCRIPT" ->
                    List.of(StudioAction.READ_MEMORY, StudioAction.SHOW_MANUSCRIPT);
            default -> READ_ONLY; // DISCUSS_IDEA / CONFIRM_REQUIREMENT / CLARIFY_OUTLINE 及未知阶段
        };
    }

    public static Optional<StudioAction> byName(String toolName) {
        for (var action : StudioAction.values()) if (action.toolName().equals(toolName)) return Optional.of(action);
        return Optional.empty();
    }
}
