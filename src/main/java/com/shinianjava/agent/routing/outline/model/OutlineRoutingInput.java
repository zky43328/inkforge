package com.shinianjava.agent.routing.outline.model;

import com.shinianjava.conversation.model.ChatMessage;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** 后端生成的不可变输入。目标和消息引用不由模型或请求正文自由指定。 */
public record OutlineRoutingInput(
        String currentOutline, Integer targetOutlineVersion, List<Integer> knownOutlineVersions,
        String messageRef, String userMessage, List<ChatMessage> previousMessages,
        OutlineClarificationContext clarification, com.shinianjava.agent.context.ConversationMemory.Window memory) {
    public OutlineRoutingInput(String outline,Integer version,List<Integer> versions,String ref,String message,List<ChatMessage> previous,OutlineClarificationContext clarification){this(outline,version,versions,ref,message,previous,clarification,null);}


    public OutlineRoutingInput(String currentOutline, Integer targetOutlineVersion,
                               List<Integer> knownOutlineVersions, String messageRef,
                               String userMessage, List<ChatMessage> previousMessages) {
        this(currentOutline, targetOutlineVersion, knownOutlineVersions, messageRef,
                userMessage, previousMessages, null);
    }

    public OutlineRoutingInput {
        if (currentOutline == null || userMessage == null || userMessage.isBlank()
                || messageRef == null || !messageRef.startsWith("user:")) {
            throw new IllegalArgumentException("缺少大纲或作者来源");
        }
        knownOutlineVersions = List.copyOf(knownOutlineVersions);
        previousMessages = List.copyOf(previousMessages);
        if (knownOutlineVersions.stream().anyMatch(v -> v <= 0)
                || (targetOutlineVersion != null && !knownOutlineVersions.contains(targetOutlineVersion))
                || previousMessages.size() > 6
                || previousMessages.stream().anyMatch(m -> !Set.of("user", "assistant").contains(m.role()))) {
            throw new IllegalArgumentException("输入范围或前文无效");
        }
        if (clarification != null && !clarification.targetRef().equals(
                targetOutlineVersion == null ? null : "outline:" + targetOutlineVersion)) {
            throw new IllegalArgumentException("问题目标必须与审阅目标相同");
        }
    }

    public String stage() { return "OUTLINE_REVIEW"; }

    public List<OutlineUnderstanding.Type> candidates() {
        // 当前只有一个已落地的路由阶段，直接返回全部阶段内候选，无需 Embedding。
        return List.of(OutlineUnderstanding.Type.values());
    }

    public String targetRef() {
        return targetOutlineVersion == null ? null : "outline:" + targetOutlineVersion;
    }

    public Set<String> allowedTargetRefs() {
        return knownOutlineVersions.stream().map(v -> "outline:" + v).collect(Collectors.toUnmodifiableSet());
    }
}
