package com.shinianjava.application.requirement;

import com.shinianjava.application.requirement.change.RequirementChange;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.memory.DecisionTimeline;
import com.shinianjava.writing.requirement.WorkRequirement;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.requirement.storage.InMemoryRequirementRepository;
import com.shinianjava.writing.requirement.storage.RequirementRepository;
import com.shinianjava.writing.work.WorkService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.function.Supplier;

@Service
public class WorkRequirementService {
    // 存哪由 Spring 按 profile 注入：文件模式为 InMemoryRequirementRepository，MySQL profile 为 MySqlRequirementStore。
    private final RequirementRepository repository;

    @Autowired
    public WorkRequirementService(RequirementRepository repository) {
        this.repository = repository;
    }

    /** 测试/旧调用的构造：使用内存仓储，与旧的“文件模式”行为完全一致。 */
    public WorkRequirementService(WorkConversationService conversationService, WorkService workService) {
        this(new InMemoryRequirementRepository(conversationService, workService));
    }

    /** Reads confirmed value changes only. throughVersion allows the caller to pin the read. */
    public List<DecisionTimeline.Change> decisionHistory(String workId, String key,
            long throughVersion, int limit) {
        if (key == null || key.isBlank() || key.length() > 128 || key.chars().anyMatch(Character::isISOControl)
                || throughVersion < 0 || limit < 1 || limit > 20) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "要求名称或历史查询范围无效");
        }
        return repository.decisionHistory(workId, key, throughVersion, limit);
    }

    public WorkRequirement confirm(
            String workId,
            String key,
            String value,
            String sourceConversationId,
            int sourceMessageIndex
    ){
        return repository.confirm(workId, key, value, sourceConversationId, sourceMessageIndex);
    }

    public List<WorkRequirement> getRequirements(String workId) {
        return repository.getRequirements(workId);
    }

    // Read contents and their version while holding the same lock used by confirm.
    public WorkRequirementSnapshot getSnapshot(String workId) {
        return repository.snapshot(workId);
    }

    /** Apply one author-confirmed batch atomically; validate the entire batch before publishing. */
    public WorkRequirementSnapshot confirmReplacements(String workId,long expectedVersion,
            List<RequirementChange> changes,
            String conversationId,int sourceIndex){
        return repository.confirmReplacements(workId, expectedVersion, changes, conversationId, sourceIndex, null);
    }

    public WorkRequirementSnapshot confirmReplacements(String workId, long expectedVersion,
            List<RequirementChange> changes,
            String conversationId, int sourceIndex, Integer proposalIndex) {
        return repository.confirmReplacements(workId, expectedVersion, changes, conversationId, sourceIndex, proposalIndex);
    }

    /** 持有要求锁直到短提交结束。回调不能调用模型，锁序为要求 → 会话 → 写作快照。 */
    public <T> T commitIfRequirementsUnchanged(
            String workId, long expectedRequirementVersion, Supplier<T> commit) {
        return repository.guardRequirements(workId, expectedRequirementVersion, commit);
    }

    // Hold the requirements lock through the short conversation commit.
    // Lock order stays requirements -> conversation, as in confirm; no model call here.
    public ChatMessage addAssistantMessageIfRequirementsUnchanged(
            String workId, String conversationId, long expectedRequirementVersion,
            int expectedMessageCount, String content) {
        return repository.addAssistantMessageIfRequirementsUnchanged(
                workId, conversationId, expectedRequirementVersion, expectedMessageCount, content);
    }
}
