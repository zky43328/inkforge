package com.shinianjava.writing.requirement.storage;

import com.shinianjava.application.requirement.change.RequirementChange;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.memory.DecisionTimeline;
import com.shinianjava.writing.requirement.WorkRequirement;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.work.WorkService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 文件模式（无数据库）下的创作要求仓储：与原 {@code WorkRequirementService} 内的内存状态行为一致。
 * MySQL profile 下不注册，改由 {@link MySqlRequirementStore} 提供实现。
 */
@Service
@Profile("!mysql")
public class InMemoryRequirementRepository implements RequirementRepository {

    private final WorkConversationService conversationService;
    private final WorkService workService;

    private final Map<String, Map<String, WorkRequirement>> requirementsByWork = new HashMap<>();
    private final Map<String, Long> requirementVersions = new HashMap<>();
    private final Map<String, DecisionTimeline> decisionHistoryByWork = new HashMap<>();

    public InMemoryRequirementRepository(WorkConversationService conversationService, WorkService workService) {
        this.conversationService = conversationService;
        this.workService = workService;
    }

    @Override
    public List<DecisionTimeline.Change> decisionHistory(String workId, String key, long throughVersion, int limit) {
        synchronized (this) {
            if (workService.getById(workId) == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在");
            }
            var timeline = decisionHistoryByWork.get(workId);
            return timeline == null ? List.of() : timeline.recent(key, throughVersion, limit);
        }
    }

    @Override
    public WorkRequirement confirm(String workId, String key, String value,
                                   String sourceConversationId, int sourceMessageIndex) {
        synchronized (this) {
            List<ChatMessage> history = conversationService.getMessages(workId, sourceConversationId);

            if (key == null || key.isBlank() || value == null || value.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "要求名称和内容不能为空");
            }
            if (sourceMessageIndex < 0 || sourceMessageIndex >= history.size()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "来源消息下标无效");
            }
            ChatMessage chatMessage = history.get(sourceMessageIndex);
            if (!"user".equals(chatMessage.role())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "来源必须是作者消息");
            }

            WorkRequirement requirement = new WorkRequirement(
                    workId, key, value, sourceConversationId, sourceMessageIndex);

            Map<String, WorkRequirement> currentRequirements =
                    requirementsByWork.computeIfAbsent(workId, k -> new HashMap<>());
            var previous = currentRequirements.get(key);
            long nextVersion = requirementVersions.getOrDefault(workId, 0L) + 1;
            if (previous == null || !previous.value().equals(value)) {
                recordDecision(workId, key, nextVersion,
                        previous == null ? null : previous.value(), value,
                        null, evidence(sourceConversationId, sourceMessageIndex, chatMessage));
            }
            currentRequirements.put(key, requirement);
            requirementVersions.put(workId, nextVersion);
            return requirement;
        }
    }

    @Override
    public List<WorkRequirement> getRequirements(String workId) {
        synchronized (this) {
            if (workService.getById(workId) == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "作品不存在");
            }
            Map<String, WorkRequirement> current = requirementsByWork.get(workId);
            if (current == null) {
                return List.of();
            }
            return current.values().stream()
                    .sorted(Comparator.comparing(WorkRequirement::key))
                    .toList();
        }
    }

    @Override
    public WorkRequirementSnapshot snapshot(String workId) {
        synchronized (this) {
            return new WorkRequirementSnapshot(workId,
                    requirementVersions.getOrDefault(workId, 0L), getRequirements(workId));
        }
    }

    @Override
    public WorkRequirementSnapshot confirmReplacements(String workId, long expectedVersion,
                                                       List<RequirementChange> changes, String conversationId,
                                                       int sourceIndex, Integer proposalIndex) {
        synchronized (this) {
            return guardRequirements(workId, expectedVersion, () -> {
                var messages = conversationService.getMessages(workId, conversationId);
                if (sourceIndex < 0 || sourceIndex >= messages.size()
                        || !"user".equals(messages.get(sourceIndex).role())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "要求确认来源必须是作者消息");
                }
                if (changes == null || changes.isEmpty() || changes.size() > 8) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "需要1至8项明确替换");
                }
                var next = new HashMap<>(requirementsByWork.getOrDefault(workId, Map.of()));
                var keys = new java.util.HashSet<String>();
                for (var change : changes) {
                    if (change == null || change.key() == null || change.newValue() == null || change.newValue().isBlank()
                            || !keys.add(change.key()) || !next.containsKey(change.key())
                            || !next.get(change.key()).value().equals(change.oldValue())
                            || change.newValue().equals(change.oldValue())) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT, "要求替换依据无效，未保存任何变更");
                    }
                    next.put(change.key(),
                            new WorkRequirement(workId, change.key(), change.newValue(), conversationId, sourceIndex));
                }
                var confirmation = evidence(conversationId, sourceIndex, messages.get(sourceIndex));
                var proposal = proposalIndex == null ? null
                        : evidence(conversationId, proposalIndex, messages.get(proposalIndex));
                for (var change : changes) {
                    recordDecision(workId, change.key(), expectedVersion + 1,
                            change.oldValue(), change.newValue(), proposal, confirmation);
                }
                requirementsByWork.put(workId, next);
                requirementVersions.put(workId, expectedVersion + 1);
                return getSnapshot(workId);
            });
        }
    }

    private WorkRequirementSnapshot getSnapshot(String workId) {
        return snapshot(workId);
    }

    @Override
    public <T> T guardRequirements(String workId, long expectedRequirementVersion, Supplier<T> commit) {
        synchronized (this) {
            if (snapshot(workId).version() != expectedRequirementVersion) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "创作要求已变化，请重新查看后再审阅");
            }
            return commit.get();
        }
    }

    @Override
    public ChatMessage addAssistantMessageIfRequirementsUnchanged(String workId, String conversationId,
                                                                  long expectedRequirementVersion,
                                                                  int expectedMessageCount, String content) {
        synchronized (this) {
            conversationService.getForWork(workId, conversationId);
            if (requirementVersions.getOrDefault(workId, 0L) != expectedRequirementVersion) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "创作要求已更新，请重新生成回复");
            }
            return conversationService.addAssistantMessage(workId, conversationId, expectedMessageCount, content);
        }
    }

    private static DecisionTimeline.Evidence evidence(String conversationId, int index, ChatMessage message) {
        return new DecisionTimeline.Evidence(conversationId, index, message.content());
    }

    private void recordDecision(String workId, String key, long version, String oldValue, String newValue,
                                DecisionTimeline.Evidence proposal, DecisionTimeline.Evidence confirmation) {
        var timeline = decisionHistoryByWork.computeIfAbsent(workId, ignored -> new DecisionTimeline());
        timeline.append(key, new DecisionTimeline.Change(version, oldValue, newValue, proposal, confirmation));
    }
}
