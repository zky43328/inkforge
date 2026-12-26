package com.shinianjava.application.outline;

import com.shinianjava.agent.routing.outline.classification.OutlineIntentClassifier;
import com.shinianjava.agent.routing.outline.classification.OutlineIntentConflictGuard;
import com.shinianjava.agent.routing.outline.classification.OutlineIntentInterpreter;
import com.shinianjava.agent.routing.outline.model.OutlineRoutingInput;
import com.shinianjava.agent.routing.outline.model.OutlineClarificationContext;
import com.shinianjava.runtime.routing.OutlineTraceRecorder;
import com.shinianjava.agent.routing.outline.classification.OutlineRoutingObservation;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;
import java.util.List;
import com.shinianjava.application.outline.routing.OutlineAdoptionPolicy;
import com.shinianjava.writing.outline.OutlineVersionService;

import com.shinianjava.writing.outline.OutlineAdoptionAction;
import com.shinianjava.writing.outline.OutlineAdoptionDecision;
import com.shinianjava.agent.routing.outline.model.OutlineIntentClassification;
import com.shinianjava.writing.outline.OutlineReviewSnapshot;
import com.shinianjava.writing.outline.OutlineVersion;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * 连接意图分类、策略门和大纲版本服务。
 *
 * <p>分类器只提供建议，策略门决定允许的动作，本协调服务才调用版本服务修改状态。</p>
 */
public final class OutlineReviewService {

    private final OutlineIntentClassifier classifier;
    private final OutlineAdoptionPolicy policy;
    private final OutlineVersionService versionService;
    private final OutlineIntentConflictGuard conflictGuard;
    private final OutlineIntentInterpreter interpreter;
    private final OutlineRoutingPolicy routingPolicy;

    public OutlineReviewService(
            OutlineIntentClassifier classifier,
            OutlineAdoptionPolicy policy,
            OutlineVersionService versionService) {
        this(classifier, policy, versionService, new OutlineIntentConflictGuard());
    }

    public OutlineReviewService(
            OutlineIntentClassifier classifier,
            OutlineAdoptionPolicy policy,
            OutlineVersionService versionService,
            OutlineIntentConflictGuard conflictGuard) {
        this.classifier = classifier;
        this.policy = policy;
        this.versionService = versionService;
        this.conflictGuard = conflictGuard;
        this.interpreter = null;
        this.routingPolicy = null;
    }

    public OutlineReviewService(OutlineIntentInterpreter interpreter,
                                OutlineRoutingPolicy policy, OutlineVersionService versionService) {
        this.interpreter = interpreter;
        this.routingPolicy = policy;
        this.versionService = versionService;
        this.classifier = null;
        this.policy = null;
        this.conflictGuard = null;
    }

    /**
     * 处理一次作者对当前大纲的反馈。
     *
     * @param revisedOutlineContent REVISE 时由后续生成环节提供的完整修订稿；其它动作可为空
     */
    public OutlineReviewResult review(
            String workId,
            String currentOutline,
            String userMessage,
            String revisedOutlineContent,
            int sourceMessageIndex) {
        OutlineReviewSnapshot basis = versionService.freezeReview(workId);
        if (basis.target() != null && !basis.currentOutline().equals(currentOutline)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "大纲审阅目标已变化，请重新查看后再审阅");
        }
        // 兼容旧的直接调用：尚无持久化大纲时允许传入讨论文本。
        // HTTP 会话入口走 evaluate(basis, message)，只使用实际冻结的大纲。
        OutlineReviewResult proposal = classifyAndDecide(basis, currentOutline, userMessage);
        return commit(basis, proposal, revisedOutlineContent, sourceMessageIndex);
    }

    /** 只理解和决定，不写入；调用方不得在持有提交锁时调用模型。 */
    public OutlineReviewResult evaluate(OutlineReviewSnapshot basis, String userMessage) {
        return classifyAndDecide(basis, basis.currentOutline(), userMessage);
    }

    public OutlineReviewResult evaluate(OutlineReviewSnapshot basis, String userMessage,
                                        int sourceMessageIndex, List<ChatMessage> messages) {
        return evaluate(basis, userMessage, sourceMessageIndex, messages, null);
    }

    public boolean supportsClarification() { return interpreter != null; }

    public OutlineReviewResult evaluate(OutlineReviewSnapshot basis, String userMessage,
                                        int sourceMessageIndex, List<ChatMessage> messages,
                                        OutlineClarificationContext clarification) {
        return evaluate(basis, userMessage, sourceMessageIndex, messages, clarification, null);
    }

    public OutlineReviewResult evaluate(OutlineReviewSnapshot basis, String userMessage,
                                        int sourceMessageIndex, List<ChatMessage> messages,
                                        OutlineClarificationContext clarification, OutlineTraceRecorder trace) {
        return evaluate(basis,userMessage,sourceMessageIndex,messages,clarification,trace,null);
    }
    public OutlineReviewResult evaluate(OutlineReviewSnapshot basis,String userMessage,int sourceMessageIndex,List<ChatMessage> messages,
            OutlineClarificationContext clarification,OutlineTraceRecorder trace,com.shinianjava.agent.context.ConversationMemory.Window memory) {
        List<ChatMessage> previous = messages.subList(Math.max(0, sourceMessageIndex - 6), sourceMessageIndex);
        return classifyAndDecide(basis, basis.currentOutline(), userMessage,
                "user:" + sourceMessageIndex, previous, clarification, trace,memory);
    }

    private OutlineReviewResult classifyAndDecide(
            OutlineReviewSnapshot basis, String currentOutline, String userMessage) {
        return classifyAndDecide(basis, currentOutline, userMessage, "user:current", List.of());
    }

    private OutlineReviewResult classifyAndDecide(OutlineReviewSnapshot basis, String currentOutline,
                                                   String userMessage, String messageRef,
                                                   List<ChatMessage> previousMessages) {
        return classifyAndDecide(basis, currentOutline, userMessage, messageRef, previousMessages, null);
    }

    private OutlineReviewResult classifyAndDecide(OutlineReviewSnapshot basis, String currentOutline,
                                                   String userMessage, String messageRef,
                                                   List<ChatMessage> previousMessages,
                                                   OutlineClarificationContext clarification) {
        return classifyAndDecide(basis, currentOutline, userMessage, messageRef, previousMessages, clarification, null);
    }

    private OutlineReviewResult classifyAndDecide(OutlineReviewSnapshot basis, String currentOutline,
                                                   String userMessage, String messageRef,
                                                   List<ChatMessage> previousMessages,
                                                   OutlineClarificationContext clarification, OutlineTraceRecorder trace) {
        return classifyAndDecide(basis,currentOutline,userMessage,messageRef,previousMessages,clarification,trace,null);
    }
    private OutlineReviewResult classifyAndDecide(OutlineReviewSnapshot basis,String currentOutline,String userMessage,String messageRef,
            List<ChatMessage> previousMessages,OutlineClarificationContext clarification,OutlineTraceRecorder trace,
            com.shinianjava.agent.context.ConversationMemory.Window memory) {
        if (interpreter != null) {
            var input = new OutlineRoutingInput(currentOutline,
                    basis.target() == null ? null : basis.target().version(),
                    basis.history().stream().map(OutlineVersion::version).toList(),
                    messageRef, userMessage, previousMessages, clarification,memory);
            if (trace != null) trace.input(input, routingPolicy.minimumConfidence());
            var understanding = interpreter.interpret(input, trace == null ? OutlineRoutingObservation.NONE : trace);
            if (trace != null) trace.understood(understanding);
            var decision = trace == null
                    ? routingPolicy.decide(input, understanding, basis.pendingTarget() != null)
                    : trace.measure("POLICY", () -> routingPolicy.decide(input, understanding, basis.pendingTarget() != null));
            if (trace != null) trace.decided(decision);
            return new OutlineReviewResult(understanding.legacyView(), decision, null, understanding);
        }
        // V1 兼容路径仍保留旧临时规则；V2 不调用关键词冲突检查。
        OutlineIntentClassification classification =
                classifier.classify(currentOutline, userMessage);
        OutlineAdoptionDecision decision =
                policy.decide(
                        classification,
                        basis.pendingTarget() != null,
                        conflictGuard.hasConflict(userMessage));
        return new OutlineReviewResult(classification, decision, null);
    }

    /** 在短提交边界内调用，始终针对原依据，不把旧判断转移给新版本。 */
    public OutlineReviewResult commit(
            OutlineReviewSnapshot basis, OutlineReviewResult proposal,
            String revisedOutlineContent, int sourceMessageIndex) {
        OutlineIntentClassification classification = proposal.classification();
        OutlineAdoptionDecision decision = proposal.decision();
        return switch (decision.action()) {
            case ASK_CONFIRMATION, RESPOND, NO_CHANGE -> {
                versionService.requireUnchanged(basis);
                yield new OutlineReviewResult(classification, decision, null, proposal.understanding());
            }
            case ADOPT -> {
                OutlineVersion accepted = versionService.acceptIfUnchanged(basis);
                yield new OutlineReviewResult(classification, decision, accepted, proposal.understanding());
            }
            case REVISE -> {
                if (revisedOutlineContent == null || revisedOutlineContent.isBlank()) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST, "修订动作需要完整的待审大纲内容");
                }
                OutlineVersion pending = versionService.createPendingIfUnchanged(
                        basis, revisedOutlineContent, sourceMessageIndex);
                yield new OutlineReviewResult(classification, decision, pending, proposal.understanding());
            }
        };
    }
}
