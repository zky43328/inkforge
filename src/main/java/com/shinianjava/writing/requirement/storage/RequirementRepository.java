package com.shinianjava.writing.requirement.storage;

import com.shinianjava.application.requirement.change.RequirementChange;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.memory.DecisionTimeline;
import com.shinianjava.writing.requirement.WorkRequirement;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;

import java.util.List;
import java.util.function.Supplier;

/**
 * 创作要求仓储契约。让 {@code WorkRequirementService} 只依赖本接口，
 * 由 Spring 按 profile 注入内存实现（文件模式）或 MySQL 实现，去掉 {@code if(database!=null)} 双写。
 */
public interface RequirementRepository {

    List<DecisionTimeline.Change> decisionHistory(String workId, String key, long throughVersion, int limit);

    WorkRequirement confirm(String workId, String key, String value, String sourceConversationId, int sourceMessageIndex);

    List<WorkRequirement> getRequirements(String workId);

    WorkRequirementSnapshot snapshot(String workId);

    WorkRequirementSnapshot confirmReplacements(String workId, long expectedVersion,
                                                List<RequirementChange> changes, String conversationId,
                                                int sourceIndex, Integer proposalIndex);

    <T> T guardRequirements(String workId, long expectedRequirementVersion, Supplier<T> commit);

    ChatMessage addAssistantMessageIfRequirementsUnchanged(String workId, String conversationId,
                                                           long expectedRequirementVersion,
                                                           int expectedMessageCount, String content);
}
