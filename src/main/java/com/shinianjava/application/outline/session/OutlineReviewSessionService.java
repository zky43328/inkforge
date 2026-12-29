package com.shinianjava.application.outline.session;

import org.springframework.beans.factory.annotation.Autowired;
import com.shinianjava.application.persistence.OperationJournal;
import com.shinianjava.application.persistence.WorkflowStore;

import com.shinianjava.agent.routing.outline.model.OutlineClarificationContext;
import com.shinianjava.agent.routing.outline.model.OutlineUnderstanding.Type;
import com.shinianjava.application.outline.*;
import com.shinianjava.application.discussion.OutlineDiscussionGenerator;
import com.shinianjava.application.discussion.OutlineDiscussionInput;
import com.shinianjava.application.outline.generation.OutlineRevisionGenerator;
import com.shinianjava.application.outline.generation.OutlineRevisionInput;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.clarification.OutlineClarification;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.outline.*;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.runtime.routing.OutlineRoutingTrace;
import com.shinianjava.runtime.routing.OutlineTraceRecorder;
import com.shinianjava.runtime.routing.OutlineRoutingSummary;
import com.shinianjava.evaluation.outline.OutlineRoutingReplaySample;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * 进程内的澄清与操作登记。状态锁只覆盖短读取和提交，绝不跨模型调用。
 * 锁序：要求 → 会话 → 本状态 → 写作快照；历史结果回放仅短暂读取本状态。
 * 稿件仍由文件保存，问题和操作登记在内存，不提供崩溃原子性或跨重启幂等。
 */
public final class OutlineReviewSessionService {
    private static final int MAX_OPERATIONS = 1024;
    private static final int MAX_QUESTIONS = 1024;
    private final WorkConversationService conversations;
    private final WorkRequirementService requirements;
    private final OutlineVersionService versions;
    private final OutlineReviewService reviewService;
    private final OutlineDiscussionGenerator discussionGenerator;
    private final OutlineRevisionGenerator revisionGenerator;
    private final boolean publishClarificationMessage;
    private final Object stateLock = new Object();
    private final Map<OperationKey, Operation> operations = new HashMap<>();
    private final Map<SourceKey, Operation> bySource = new HashMap<>();
    private final Map<String, Question> questions = new HashMap<>();
    private final Map<ConversationKey, String> activeQuestions = new HashMap<>();
    // Raw I05 traces remain process-local for manual export, separate from durable operation identities.
    private final Map<OperationKey,OutlineTraceRecorder> traceArchive=new HashMap<>();
    private OperationJournal journal;
    private WorkflowStore database;
    @Autowired(required=false)
    public void useDatabase(OperationJournal journal,WorkflowStore database){this.journal=journal;this.database=database;}
    private void saveQuestion(Question question){if(database!=null)database.save(new WorkflowStore.ClarificationState(question.value,question.messages,question.requirementVersion,question.basis));}
    private String activeId(String work,String conversation){
        if(database==null)return activeQuestions.get(new ConversationKey(work,conversation));
        var waiting=database.waitingClarifications(work,conversation);
        if(waiting.size()>1)throw conflict("MULTIPLE_WAITING_QUESTIONS","待答问题状态需要核对");
        return waiting.isEmpty()?null:waiting.get(0).value().id();
    }

    public OutlineReviewSessionService(WorkConversationService conversations, WorkRequirementService requirements,
                                      OutlineVersionService versions, OutlineReviewService reviewService) {
        this(conversations, requirements, versions, reviewService, null);
    }

    public OutlineReviewSessionService(WorkConversationService conversations, WorkRequirementService requirements,
                                      OutlineVersionService versions, OutlineReviewService reviewService,
                                      OutlineDiscussionGenerator discussionGenerator) {
        this(conversations, requirements, versions, reviewService, discussionGenerator, null);
    }

    public OutlineReviewSessionService(WorkConversationService conversations, WorkRequirementService requirements,
                                      OutlineVersionService versions, OutlineReviewService reviewService,
                                      OutlineDiscussionGenerator discussionGenerator, OutlineRevisionGenerator revisionGenerator) {
        this(conversations,requirements,versions,reviewService,discussionGenerator,revisionGenerator,false);
    }

    /** Dialogue entry persists its question in the same guarded publication as the answer window. */
    public OutlineReviewSessionService(WorkConversationService conversations, WorkRequirementService requirements,
                                      OutlineVersionService versions, OutlineReviewService reviewService,
                                      OutlineDiscussionGenerator discussionGenerator, OutlineRevisionGenerator revisionGenerator,
                                      boolean publishClarificationMessage) {
        this.conversations = conversations;
        this.requirements = requirements;
        this.versions = versions;
        this.reviewService = reviewService;
        this.discussionGenerator = discussionGenerator;
        this.revisionGenerator = revisionGenerator;
        this.publishClarificationMessage=publishClarificationMessage;
    }

    public OutlineConversationReviewResult review(String workId, String conversationId,
                                                 ReviewOutlineConversationRequest request) {
        if(journal==null)return reviewInternal(workId,conversationId,request);
        conversations.getForWork(workId,conversationId);validate(request);
        try{
            var result=journal.execute(publishClarificationMessage?"STUDIO_OUTLINE_REVIEW":"OUTLINE_REVIEW",workId,conversationId,request.operationId(),request,
                    request.sourceMessageIndex(),OutlineConversationReviewResult.class,()->reviewInternal(workId,conversationId,request));
            synchronized(stateLock){traceArchive.values().stream().filter(trace->trace.id().equals(result.routingTraceId())).findFirst()
                    .ifPresent(trace->traceArchive.put(new OperationKey(workId,conversationId,request.operationId()),trace));}
            return result;
        }
        finally{synchronized(stateLock){var op=operations.remove(new OperationKey(workId,conversationId,request.operationId()));
            if(op!=null){traceArchive.put(op.key,op.trace);operations.values().removeIf(value->value==op);bySource.values().removeIf(value->value==op);}}}
    }
    public OutlineConversationReviewResult reviewInternal(String workId, String conversationId,
                                                 ReviewOutlineConversationRequest request) {
        conversations.getForWork(workId, conversationId);
        validate(request);
        OperationKey key = new OperationKey(workId, conversationId, request.operationId());
        synchronized (stateLock) {
            Operation existing = operations.get(key);
            if (existing != null) return replay(existing, request);
        }
        if (!reviewService.supportsClarification()) {
            throw conflict("IDENTIFIED_REVIEW_REQUIRES_V2", "带操作身份的审阅需要启用 V2 理解路径");
        }
        Attempt attempt = withCurrent(workId, conversationId,
                view -> begin(key, request, view));
        if (attempt.operation().result != null) return attempt.operation().result;
        Operation operation = attempt.operation();
        try {
            View view = attempt.view();
            String userMessage = view.messages().get(request.sourceMessageIndex()).content();
            var memory=conversations.prepareMemory(workId,conversationId,view.messages());
            var proposal = reviewService.evaluate(view.basis(), userMessage,
                    request.sourceMessageIndex(), view.messages(), attempt.context(), operation.trace,memory);
            // 判断、修订和回复模型均在提交锁外；回复只读实际候选稿，不获得写入权限。
            String revisedContent = revisionGenerator != null
                    && proposal.decision().action() == OutlineAdoptionAction.REVISE
                    && (request.revisedOutlineContent() == null || request.revisedOutlineContent().isBlank())
                    ? revisionGenerator.generate(new OutlineRevisionInput(view.basis().target(), view.requirements(),
                            view.messages().subList(Math.max(0, request.sourceMessageIndex() - 6), request.sourceMessageIndex() + 1),
                            attempt.context(), proposal.understanding().revisionRequest(),memory), operation.trace)
                    : request.revisedOutlineContent();
            if (publishClarificationMessage && proposal.decision().action() == OutlineAdoptionAction.REVISE) {
                requirements.commitIfRequirementsUnchanged(workId, view.requirementVersion(),
                        () -> conversations.commitIfMessagesUnchanged(workId, conversationId, view.messages(),
                                request.sourceMessageIndex(), () -> { versions.requireUnchanged(view.basis()); return null; }));
            }
            boolean generateReply = discussionGenerator != null
                    && (proposal.decision().action() == OutlineAdoptionAction.RESPOND
                        || publishClarificationMessage && switch (proposal.decision().action()) {
                            case ASK_CONFIRMATION, NO_CHANGE, REVISE -> true;
                            default -> false;
                        });
            String explanation = generateReply
                    ? discussionGenerator.generate(new OutlineDiscussionInput(view.basis().target(),
                            view.requirements(), view.messages().subList(Math.max(0, request.sourceMessageIndex() - 6),
                            request.sourceMessageIndex() + 1), attempt.context(), proposal.decision(),
                            proposal.understanding(), proposal.decision().action() == OutlineAdoptionAction.REVISE
                                    ? revisedContent : null,memory), operation.trace)
                    : null;
            if (generateReply && (explanation == null || explanation.isBlank())) {
                throw new ModelCallException("大纲对话返回空内容，请重新发起操作");
            }
            var result = operation.trace.measure("COMMIT", () -> requirements.commitIfRequirementsUnchanged(workId, view.requirementVersion(),
                    () -> conversations.commitIfMessagesUnchanged(workId, conversationId, view.messages(),
                            request.sourceMessageIndex(), () -> {
                                synchronized (stateLock) {
                                    return explanation == null ? commit(operation, attempt, proposal, null, revisedContent)
                                            : versions.commitIfUnchanged(view.basis(),
                                                    () -> commit(operation, attempt, proposal, explanation, revisedContent));
                                }
                            })));
            operation.trace.success(result.review().changedVersion(), result.assistantMessage() != null);
            return result;
        } catch (RuntimeException failure) {
            operation.trace.failure(failure);
            synchronized (stateLock) {
                operation.failure = failure;
                bySource.remove(source(key, request), operation);
            }
            throw failure;
        }
    }

    public OutlineRoutingTrace trace(String workId, String conversationId, String traceId) {
        conversations.getForWork(workId, conversationId);
        synchronized (stateLock) {
            return traceRecorders(workId,conversationId).stream().filter(trace -> trace.id().equals(traceId))
                    .findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "该会话中没有此路由轨迹"))
                    .snapshot();
        }
    }

    public OutlineRoutingTrace traceForOperation(String workId, String conversationId, String operationId) {
        conversations.getForWork(workId, conversationId);
        synchronized (stateLock) {
            Operation operation = operations.get(new OperationKey(workId, conversationId, operationId));
            if(operation==null){var archived=traceArchive.get(new OperationKey(workId,conversationId,operationId));if(archived!=null)return archived.snapshot();}
            if (operation == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该会话中没有此操作轨迹");
            return operation.trace.snapshot();
        }
    }

    public OutlineRoutingReplaySample sample(String workId, String conversationId, String traceId) {
        var trace = trace(workId, conversationId, traceId);
        if (trace.status() == OutlineRoutingTrace.Status.RUNNING) {
            throw conflict("TRACE_IN_PROGRESS", "操作仍在执行，请完成后导出");
        }
        return OutlineRoutingReplaySample.from(trace);
    }

    public OutlineRoutingSummary summary(String workId, String conversationId) {
        conversations.getForWork(workId, conversationId);
        synchronized (stateLock) {
            return OutlineRoutingSummary.summarize(traceRecorders(workId,conversationId).stream().map(OutlineTraceRecorder::snapshot).toList());
        }
    }
    private List<OutlineTraceRecorder> traceRecorders(String work,String conversation){
        return java.util.stream.Stream.concat(operations.values().stream().filter(op->op.key.workId().equals(work)&&op.key.conversationId().equals(conversation)).map(op->op.trace),
                traceArchive.entrySet().stream().filter(entry->entry.getKey().workId().equals(work)&&entry.getKey().conversationId().equals(conversation)).map(Map.Entry::getValue)).distinct().toList();
    }

    /** 查询时做懒失效检查；终态记录只读，不把曾经的 RESOLVED 改成 INVALIDATED。 */
    public OutlineClarification get(String workId, String conversationId, String id) {
        return withCurrent(workId, conversationId, view -> {
            synchronized (stateLock) {
                Question question = question(workId, conversationId, id);
                refresh(question, view);
                return question.value;
            }
        });
    }

    /** 显式取消只改变澄清状态，无模型、稿件或文件写入。相同取消可重复调用。 */
    public OutlineClarification cancel(String workId, String conversationId, String id) {
        return withCurrent(workId, conversationId, view -> {
            synchronized (stateLock) {
                Question question = question(workId, conversationId, id);
                if (question.value.status() == OutlineClarification.Status.CANCELLED) return question.value;
                refresh(question, view);
                requireWaiting(question);
                question.value = question.value.transition(OutlineClarification.Status.CANCELLED, null, null);
                activeQuestions.remove(new ConversationKey(workId, conversationId), id);saveQuestion(question);
                return question.value;
            }
        });
    }

    private Attempt begin(OperationKey key, ReviewOutlineConversationRequest request, View view) {
        synchronized (stateLock) {
            Operation repeated = operations.get(key);
            if (repeated != null) {
                replay(repeated, request);
                return new Attempt(repeated, view, null, null);
            }
            Operation sameSource = bySource.get(source(key, request));
            if (sameSource != null) {
                replay(sameSource, request);
                requireCapacity(operations.size(), MAX_OPERATIONS);
                operations.put(key, sameSource); // 别名同样绑定原负载，不能借重试换内容。
                return new Attempt(sameSource, view, null, null);
            }
            if (request.sourceMessageIndex() != view.messages().size() - 1
                    || !"user".equals(view.messages().get(request.sourceMessageIndex()).role())) {
                throw conflict("SOURCE_MESSAGE_CHANGED", "必须指定当前会话最后一条作者消息，不能自动改用最新消息");
            }
            Question answer = null;
            if (request.clarificationId() != null) {
                answer = question(key.workId(), key.conversationId(), request.clarificationId());
                refresh(answer, view);
                requireWaiting(answer);
                if (!request.clarificationId().equals(activeId(key.workId(),key.conversationId()))) {
                    throw conflict("CLARIFICATION_NOT_CURRENT", "该问题已经不是当前待答问题");
                }
                if (view.messages().size() != answer.messages.size() + 1) {
                    throw conflict("NO_NEW_ANSWER", "请先向会话发送回答，再携带其消息下标");
                }
            }
            if (view.basis().target() == null
                    || view.basis().target().version() != request.targetOutlineVersion()) {
                throw conflict("OUTLINE_TARGET_CHANGED", "指定大纲已不是当前审阅目标，请重新查看");
            }
            requireCapacity(operations.size(), MAX_OPERATIONS);
            if (answer == null) {
                String previousId = activeId(key.workId(),key.conversationId());
                if (previousId != null) invalidate(question(key.workId(),key.conversationId(),previousId));
            }
            Operation operation = new Operation(key, request, new OutlineTraceRecorder(key.workId(), key.conversationId(), key.id(),
                    request.sourceMessageIndex(), request.targetOutlineVersion(), request.clarificationId(),
                    view.requirementVersion(), view.messages().size(), view.basis().pendingTarget() != null));
            operations.put(key, operation);
            bySource.put(source(key, request), operation);
            return new Attempt(operation, view, answer, context(answer));
        }
    }

    /** 调用时持有要求、会话和状态锁；保存失败前不发布问题完成或操作成功。 */
    private OutlineConversationReviewResult commit(Operation operation, Attempt attempt, OutlineReviewResult proposal,
                                                   String explanation, String revisedContent) {
        View view = attempt.view();
        Question answer = attempt.answer();
        if (answer != null) {
            requireWaiting(answer);
            if (!answer.value.id().equals(activeId(operation.key.workId(),operation.key.conversationId()))) {
                throw conflict("CLARIFICATION_NOT_CURRENT", "问题已被替代，不能提交迟到回答");
            }
        }
        Question next = null;
        if (proposal.decision().action() == OutlineAdoptionAction.ASK_CONFIRMATION) {
            requireCapacity(questions.size(), MAX_QUESTIONS);
            var value = new OutlineClarification(UUID.randomUUID().toString(),
                    operation.key.workId(), operation.key.conversationId(), operation.request.targetOutlineVersion(),
                    operation.request.operationId(), operation.request.sourceMessageIndex(),
                    answer == null ? operation.request.sourceMessageIndex() : answer.value.originalMessageIndex(),
                    answer == null ? view.messages().get(operation.request.sourceMessageIndex()).content()
                            : answer.value.originalUserMessage(),
                    explanation == null ? proposal.decision().message() : explanation, proposal.decision().reasonCode(),
                    // 新的未完整修订覆盖旧要求；普通的含糊回答仍保留原要求供下轮澄清。
                    proposal.understanding() != null && (proposal.understanding().revisionRequest() != null
                            || proposal.understanding().intents().stream().anyMatch(i -> i.type() == Type.REQUEST_OUTLINE_REVISION))
                            ? proposal.understanding().revisionRequest()
                            : answer == null ? null : answer.value.revisionRequest(),
                    OutlineClarification.Status.WAITING, null, null);
            next = new Question(value, view);
        }
        OutlineClarification resolved = answer == null ? null : answer.value.transition(
                proposal.decision().action() == OutlineAdoptionAction.NO_CHANGE
                        ? OutlineClarification.Status.CANCELLED : OutlineClarification.Status.RESOLVED,
                operation.request.sourceMessageIndex(), operation.request.operationId());
        var committed = reviewService.commit(view.basis(), proposal,
                revisedContent, operation.request.sourceMessageIndex());
        String replyText=explanation!=null ? explanation : publishClarificationMessage && next!=null ? next.value.question() : null;
        if (publishClarificationMessage && committed.decision().action() == OutlineAdoptionAction.REVISE
                && explanation != null) {
            replyText = explanation + "\n\n已生成第 " + committed.changedVersion().version()
                    + " 版待审大纲，可在「大纲」中审阅；旧版本保留，尚未采用。";
        }
        if(replyText==null && publishClarificationMessage){
            var changed=committed.changedVersion();
            replyText=switch(committed.decision().action()){
                case ADOPT -> "已采用第 "+changed.version()+" 版大纲。接下来想投哪个平台和频道？目前支持知乎通用、知乎女频、知乎男频，直接告诉我就好。";
                case REVISE -> "按你的意见生成了第 "+changed.version()+" 版待审大纲，可以在「大纲」中查看。之前的版本会保留；看看这次是否符合你的预期。";
                default -> committed.decision().message();
            };
        }
        ChatMessage reply = replyText == null ? null : conversations.addAssistantMessage(
                operation.key.workId(), operation.key.conversationId(), view.messages().size(), replyText);
        if (publishClarificationMessage && next!=null && reply!=null) {
            var history=new java.util.ArrayList<>(view.messages());history.add(reply);
            next=new Question(next.value,new View(view.requirements(),List.copyOf(history),view.basis()));
        }
        var result = new OutlineConversationReviewResult(operation.request.sourceMessageIndex(),
                view.messages().get(operation.request.sourceMessageIndex()).content(), view.basis().currentOutline(),
                committed, operation.request.operationId(), next != null ? next.value : resolved, operation.trace.id(), reply);
        if (answer != null) {
            answer.value = resolved;saveQuestion(answer);
            activeQuestions.remove(new ConversationKey(operation.key.workId(), operation.key.conversationId()), resolved.id());
        }
        if (next != null) {
            if(database==null)questions.put(next.value.id(), next);else saveQuestion(next);
            activeQuestions.put(new ConversationKey(operation.key.workId(), operation.key.conversationId()), next.value.id());
        }
        if(journal!=null)journal.checkpoint(result);
        operation.result = result;
        return result;
    }

    private <T> T withCurrent(String workId, String conversationId, Function<View, T> action) {
        conversations.getForWork(workId, conversationId);
        WorkRequirementSnapshot requirementSnapshot = requirements.getSnapshot(workId);
        List<ChatMessage> messages = conversations.getMessages(workId, conversationId);
        int latestUser = -1;
        for (int i = messages.size() - 1; i >= 0; i--) {
            if ("user".equals(messages.get(i).role())) { latestUser = i; break; }
        }
        if (latestUser < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "会话中没有作者消息");
        int sourceIndex = latestUser;
        return requirements.commitIfRequirementsUnchanged(workId, requirementSnapshot.version(),
                () -> conversations.commitIfMessagesUnchanged(workId, conversationId, messages, sourceIndex,
                        () -> action.apply(new View(requirementSnapshot, messages, versions.freezeReview(workId)))));
    }

    private void refresh(Question question, View current) {
        if (question.value.status() != OutlineClarification.Status.WAITING) return;
        boolean samePrefix = current.messages().size() >= question.messages.size()
                && current.messages().subList(0, question.messages.size()).equals(question.messages);
        int extra = current.messages().size() - question.messages.size();
        boolean validAnswerWindow = extra == 0 || (extra == 1 && "user".equals(
                current.messages().get(current.messages().size() - 1).role()));
        if (question.requirementVersion != current.requirementVersion()
                || !question.basis.history().equals(current.basis().history())
                || !samePrefix || !validAnswerWindow) {
            invalidate(question);
        }
    }

    private void invalidate(Question question) {
        if (question != null && question.value.status() == OutlineClarification.Status.WAITING) {
            question.value = question.value.transition(OutlineClarification.Status.INVALIDATED, null, null);saveQuestion(question);
            activeQuestions.remove(new ConversationKey(question.value.workId(), question.value.conversationId()), question.value.id());
        }
    }

    private Question question(String workId, String conversationId, String id) {
        Question question;
        if(database==null)question=questions.get(id);
        else{var saved=database.clarification(workId,conversationId,id);question=saved==null?null:new Question(saved.value(),saved.messages(),saved.requirementVersion(),saved.basis());}
        if (question == null || !question.value.workId().equals(workId)
                || !question.value.conversationId().equals(conversationId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "该会话中没有此澄清问题");
        }
        return question;
    }

    private static void requireWaiting(Question question) {
        if (question.value.status() != OutlineClarification.Status.WAITING) {
            throw conflict("CLARIFICATION_" + question.value.status(), "问题已完成、取消或失效，请查看当前状态");
        }
    }

    private static OutlineClarificationContext context(Question question) {
        if (question == null) return null;
        var value = question.value;
        return new OutlineClarificationContext(value.id(), "outline:" + value.targetOutlineVersion(),
                "user:" + value.originalMessageIndex(), value.originalUserMessage(), value.question(),
                value.reasonCode(), value.revisionRequest());
    }

    private static OutlineConversationReviewResult replay(Operation operation, ReviewOutlineConversationRequest request) {
        if (!samePayload(operation.request, request)) {
            throw conflict("OPERATION_PAYLOAD_MISMATCH", "操作 ID 或消息身份已绑定其他负载，不能改变请求内容");
        }
        if (operation.result != null) return operation.result;
        if (operation.failure != null) throw operation.failure;
        throw conflict("OPERATION_IN_PROGRESS", "该操作或作者消息正在处理，请稍后查询或重试");
    }

    private static boolean samePayload(ReviewOutlineConversationRequest left, ReviewOutlineConversationRequest right) {
        return java.util.Objects.equals(left.targetOutlineVersion(), right.targetOutlineVersion())
                && java.util.Objects.equals(left.sourceMessageIndex(), right.sourceMessageIndex())
                && java.util.Objects.equals(left.revisedOutlineContent(), right.revisedOutlineContent())
                && java.util.Objects.equals(left.clarificationId(), right.clarificationId());
    }

    private static void validate(ReviewOutlineConversationRequest request) {
        if (request == null || request.targetOutlineVersion() == null || request.targetOutlineVersion() <= 0
                || request.sourceMessageIndex() == null || request.sourceMessageIndex() < 0
                || request.operationId() == null || !request.operationId().matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")
                || (request.clarificationId() != null && (request.clarificationId().isBlank() || request.clarificationId().length() > 128))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "需要有效的 operationId、sourceMessageIndex 和 targetOutlineVersion");
        }
    }

    private static SourceKey source(OperationKey key, ReviewOutlineConversationRequest request) {
        return new SourceKey(key.workId(), key.conversationId(), request.sourceMessageIndex());
    }
    private static void requireCapacity(int count, int maximum) {
        if (count >= maximum) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "ROUTING_STATE_CAPACITY：内存路由登记容量已满，未驱逐历史操作；需规划持久化和保留策略");
    }
    private static ResponseStatusException conflict(String code, String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, code + "：" + message);
    }

    private record OperationKey(String workId, String conversationId, String id) {}
    private record ConversationKey(String workId, String conversationId) {}
    private record SourceKey(String workId, String conversationId, int index) {}
    private record View(WorkRequirementSnapshot requirements, List<ChatMessage> messages, OutlineReviewSnapshot basis) {
        long requirementVersion() { return requirements.version(); }
    }
    private record Attempt(Operation operation, View view, Question answer, OutlineClarificationContext context) {}
    private static final class Operation {
        final OperationKey key;
        final ReviewOutlineConversationRequest request;
        OutlineConversationReviewResult result;
        RuntimeException failure;
        final OutlineTraceRecorder trace;
        Operation(OperationKey key, ReviewOutlineConversationRequest request, OutlineTraceRecorder trace) {
            this.key = key; this.request = request; this.trace = trace;
        }
    }
    private static final class Question {
        OutlineClarification value;
        final List<ChatMessage> messages;
        final long requirementVersion;
        final OutlineReviewSnapshot basis;
        Question(OutlineClarification value,List<ChatMessage> messages,long requirementVersion,OutlineReviewSnapshot basis){
            this.value=value;this.messages=messages;this.requirementVersion=requirementVersion;this.basis=basis;
        }
        Question(OutlineClarification value, View view) {
            this.value = value;
            this.messages = view.messages();
            this.requirementVersion = view.requirementVersion();
            this.basis = view.basis();
        }
    }
}
