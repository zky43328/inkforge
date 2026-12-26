package com.shinianjava.application.outline.generation;

import org.springframework.beans.factory.annotation.Autowired;
import com.shinianjava.application.persistence.OperationJournal;

import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.outline.OutlineReviewSnapshot;
import com.shinianjava.writing.work.WorkService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import java.util.HashMap;
import java.util.Map;

/**
 * 明确的首稿生成命令，不承担自然语言意图识别或信息充分性判断。
 * 锁序：要求 → 会话 → 操作登记 → 写作快照；模型等待期间不持有这些锁。
 * 操作登记仅在当前进程内有效，最多1024条，满后拒绝新操作，不静默淘汰幂等依据。
 */
@Service
public class FirstOutlineGenerationService {
    private static final int MAX_OPERATIONS = 1024;
    private final WorkService works;
    private final WorkConversationService conversations;
    private final WorkRequirementService requirements;
    private final OutlineVersionService versions;
    private final FirstOutlineGenerator generator;
    private final Object stateLock = new Object();
    private final Map<Key, Operation> operations = new HashMap<>();
    private final Map<Source, Operation> bySource = new HashMap<>();
    private OperationJournal journal;
    @Autowired(required=false)
    public void useOperationJournal(OperationJournal journal){this.journal=journal;}


    public FirstOutlineGenerationService(WorkService works, WorkConversationService conversations,
            WorkRequirementService requirements, OutlineVersionService versions, FirstOutlineGenerator generator) {
        this.works = works;
        this.conversations = conversations;
        this.requirements = requirements;
        this.versions = versions;
        this.generator = generator;
    }

    public OutlineVersion generate(String workId, String conversationId, GenerateFirstOutlineRequest request) {
        return generate(workId, conversationId, request, null, null);
    }

    /** 上游已经做过语义判断时，必须沿用其冻结输入，不能重新抓取最新要求生成。 */
    public OutlineVersion generateFromSnapshot(String conversationId, GenerateFirstOutlineRequest request,
                                               FirstOutlineInput input, OutlineReviewSnapshot basis) {
        if (input == null || input.work() == null || input.requirements() == null || basis == null
                || !input.work().id().equals(input.requirements().workId())
                || !input.work().id().equals(basis.workId()))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "首稿冻结依据的作品不匹配");
        return generate(input.work().id(), conversationId, request, input, basis);
    }

    private OutlineVersion generate(String workId, String conversationId, GenerateFirstOutlineRequest request,
                                    FirstOutlineInput frozenInput, OutlineReviewSnapshot frozenBasis) {

        if(journal==null)return generateInternal(workId,conversationId,request,frozenInput,frozenBasis);
        conversations.getForWork(workId,conversationId);validate(request);
        if(frozenInput!=null)requirements.commitIfRequirementsUnchanged(workId,frozenInput.requirements().version(),
                ()->conversations.commitIfMessagesUnchanged(workId,conversationId,frozenInput.messages(),()->{versions.requireUnchanged(frozenBasis);return null;}));
        try{return journal.execute("FIRST_OUTLINE",workId,conversationId,request.operationId(),request,request.sourceMessageIndex(),OutlineVersion.class,
                ()->generateInternal(workId,conversationId,request,frozenInput,frozenBasis));}
        finally{synchronized(stateLock){var op=operations.remove(new Key(workId,conversationId,request.operationId()));
            if(op!=null){operations.values().removeIf(value->value==op);bySource.values().removeIf(value->value==op);}}}

    }
    private OutlineVersion generateInternal(String workId, String conversationId, GenerateFirstOutlineRequest request,
                                    FirstOutlineInput frozenInput, OutlineReviewSnapshot frozenBasis) {
        conversations.getForWork(workId, conversationId);
        validate(request);
        var key = new Key(workId, conversationId, request.operationId());
        var source = new Source(workId, conversationId, request.sourceMessageIndex());
        if (frozenInput == null) {
            synchronized (stateLock) {
                var repeated = operations.get(key);
                if (repeated != null) return replay(repeated, request);
                var sameSource = bySource.get(source);
                if (sameSource != null) return alias(key, sameSource, request);
            }
        }
        var required = frozenInput == null ? requirements.getSnapshot(workId) : frozenInput.requirements();
        var messages = frozenInput == null ? conversations.getMessages(workId, conversationId) : frozenInput.messages();
        if (request.sourceMessageIndex() != messages.size()-1
                || !"user".equals(messages.get(request.sourceMessageIndex()).role()))
            throw conflict("必须指定当前会话最后一条作者消息");
        var basis = frozenBasis == null ? versions.freezeReview(workId) : frozenBasis;
        var input = (frozenInput == null ? new FirstOutlineInput(works.getById(workId), required, messages) : frozenInput)
                .withMemory(conversations.prepareMemory(workId,conversationId,messages));
        // 冻结的输入必须在开始前仍然有效；二次检查处理同时到达的重复请求。
        var operation = requirements.commitIfRequirementsUnchanged(workId, required.version(),
                () -> conversations.commitIfMessagesUnchanged(workId, conversationId, messages,
                        request.sourceMessageIndex(), () -> {
                            synchronized (stateLock) {
                                // 冻结调用不能因来源命中旧操作而绕过上游依据检查。
                                if (frozenBasis != null) versions.requireUnchanged(basis);
                                var repeated = operations.get(key);
                                if (repeated != null) { replay(repeated, request); return repeated; }
                                var sameSource = bySource.get(source);
                                if (sameSource != null) { alias(key, sameSource, request); return sameSource; }
                                if (request.sourceMessageIndex() != messages.size()-1)
                                    throw conflict("必须指定当前会话最后一条作者消息");
                                if (!basis.history().isEmpty())
                                    throw conflict("已有大纲，请审阅或修订具体版本，不能再次生成首稿");
                                return versions.commitIfUnchanged(basis, () -> {
                                    requireCapacity();
                                    var created = new Operation(request);
                                    operations.put(key, created);
                                    bySource.put(source, created);
                                    return created;
                                });
                            }
                        }));
        synchronized (stateLock) {
            if (operation.result != null) return operation.result;
        }
        try {
            String content = generator.generate(input);
            return requirements.commitIfRequirementsUnchanged(workId, required.version(),
                    () -> conversations.commitIfMessagesUnchanged(workId, conversationId, messages,
                            request.sourceMessageIndex(), () -> {
                                synchronized (stateLock) {
                                    // 先持久化，再发布成功；空历史也是必须匹配的版本依据。
                                    operation.result = versions.createPendingIfUnchanged(
                                            basis, content, request.sourceMessageIndex());
                                    return journal==null?operation.result:journal.checkpoint(operation.result);
                                }
                            }));
        } catch (RuntimeException failure) {
            synchronized (stateLock) {
                operation.failure = failure;
                bySource.remove(source, operation);
            }
            throw failure;
        }
    }

    private OutlineVersion alias(Key key, Operation operation, GenerateFirstOutlineRequest request) {
        var result = replay(operation, request);
        requireCapacity();
        operations.put(key, operation);
        return result;
    }
    private OutlineVersion replay(Operation operation, GenerateFirstOutlineRequest request) {
        if (!operation.request.sourceMessageIndex().equals(request.sourceMessageIndex()))
            throw conflict("操作ID已绑定其他来源消息，不能更换请求内容");
        if (operation.failure != null) throw operation.failure;
        if (operation.result == null) throw conflict("首份大纲仍在生成，请勿重复提交");
        return operation.result;
    }
    private void requireCapacity() {
        if (operations.size() >= MAX_OPERATIONS)
            throw conflict("当前进程首稿操作登记已满，暂不能接受新操作");
    }
    private static void validate(GenerateFirstOutlineRequest request) {
        if (request == null || request.operationId() == null || request.operationId().isBlank()
                || request.operationId().length() > 128 || request.sourceMessageIndex() == null
                || request.sourceMessageIndex() < 0)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "需要有效操作ID（最多128字符）及来源消息下标");
    }
    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
    private record Key(String work, String conversation, String id) {}
    private record Source(String work, String conversation, int index) {}
    private static final class Operation {
        final GenerateFirstOutlineRequest request;
        OutlineVersion result;
        RuntimeException failure;
        Operation(GenerateFirstOutlineRequest request) { this.request = request; }
    }
}
