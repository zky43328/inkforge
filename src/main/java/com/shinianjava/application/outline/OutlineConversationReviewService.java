package com.shinianjava.application.outline;

import org.springframework.beans.factory.annotation.Autowired;
import com.shinianjava.application.persistence.OperationJournal;
import com.shinianjava.application.persistence.WorkflowStore;

import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.application.discussion.OutlineDiscussionGenerator;
import com.shinianjava.application.outline.generation.OutlineRevisionGenerator;

import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.outline.OutlineReviewSnapshot;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import com.shinianjava.application.outline.session.OutlineReviewSessionService;
import com.shinianjava.conversation.clarification.OutlineClarification;
import com.shinianjava.runtime.routing.OutlineRoutingTrace;
import com.shinianjava.runtime.routing.OutlineRoutingSummary;
import com.shinianjava.evaluation.outline.OutlineRoutingReplaySample;

/**
 * 将作品会话里的作者消息接入大纲审阅流程。
 *
 * <p>会话服务只负责消息和会话归属；本服务负责选取作者消息、找到当前大纲，
 * 再把业务判断交给 {@link OutlineReviewService}。这样 Controller 不需要直接
 * 读取消息列表或修改大纲版本状态。</p>
 */
public final class OutlineConversationReviewService {

    private final WorkConversationService conversationService;
    private final OutlineVersionService outlineVersionService;
    private final OutlineReviewService outlineReviewService;
    private final WorkRequirementService requirementService;
    private final OutlineReviewSessionService sessions;
    @Autowired(required=false)
    public void useDatabase(OperationJournal journal,WorkflowStore database){sessions.useDatabase(journal,database);}

    public OutlineConversationReviewService(
            WorkConversationService conversationService,
            OutlineVersionService outlineVersionService,
            OutlineReviewService outlineReviewService,
            WorkRequirementService requirementService) {
        this(conversationService, outlineVersionService, outlineReviewService, requirementService, null);
    }

    /** 五参数组合接通解释，修订仍由调用方提供完整稿件。 */
    public OutlineConversationReviewService(
            WorkConversationService conversationService,
            OutlineVersionService outlineVersionService,
            OutlineReviewService outlineReviewService,
            WorkRequirementService requirementService,
            OutlineDiscussionGenerator discussionGenerator) {
        this(conversationService, outlineVersionService, outlineReviewService, requirementService, discussionGenerator, null);
    }

    /** 生产组合：讨论生成解释，修订可自动生成待审完整稿。 */
    public OutlineConversationReviewService(
            WorkConversationService conversationService,
            OutlineVersionService outlineVersionService,
            OutlineReviewService outlineReviewService,
            WorkRequirementService requirementService,
            OutlineDiscussionGenerator discussionGenerator,
            OutlineRevisionGenerator revisionGenerator) {
        this.conversationService = conversationService;
        this.outlineVersionService = outlineVersionService;
        this.outlineReviewService = outlineReviewService;
        this.requirementService = requirementService;
        this.sessions = new OutlineReviewSessionService(conversationService, requirementService,
                outlineVersionService, outlineReviewService, discussionGenerator, revisionGenerator);
    }

    public OutlineConversationReviewResult reviewIdentified(String workId, String conversationId,
                                                            ReviewOutlineConversationRequest request) {
        return sessions.review(workId, conversationId, request);
    }

    public OutlineClarification getClarification(String workId, String conversationId, String id) {
        return sessions.get(workId, conversationId, id);
    }

    public OutlineClarification cancelClarification(String workId, String conversationId, String id) {
        return sessions.cancel(workId, conversationId, id);
    }

    public OutlineRoutingTrace routingTrace(String workId, String conversationId, String traceId) {
        return sessions.trace(workId, conversationId, traceId);
    }
    public OutlineRoutingTrace routingTraceForOperation(String workId, String conversationId, String operationId) {
        return sessions.traceForOperation(workId, conversationId, operationId);
    }
    public OutlineRoutingReplaySample routingSample(String workId, String conversationId, String traceId) {
        return sessions.sample(workId, conversationId, traceId);
    }
    public OutlineRoutingSummary routingSummary(String workId, String conversationId) {
        return sessions.summary(workId, conversationId);
    }

    /**
     * 使用会话中最新一条作者消息审阅作者明确指定的大纲。
     *
     * @param revisedOutlineContent 当意图为 REVISE 时传入完整修订稿；作者的修改意见本身不能直接当大纲保存
     */
    public OutlineConversationReviewResult review(
            String workId,
            String conversationId,
            Integer targetOutlineVersion,
            String revisedOutlineContent) {
        if (targetOutlineVersion == null || targetOutlineVersion <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "必须提供正在查看的大纲版本号 targetOutlineVersion，且大于 0");
        }
        // 先验证资源归属；所有读取随后都在提交边界再次核对。
        conversationService.getForWork(workId, conversationId);
        long requirementVersion = requirementService.getSnapshot(workId).version();
        List<ChatMessage> messages = conversationService.getMessages(workId, conversationId);
        int sourceMessageIndex = findLatestUserMessageIndex(messages);
        String userMessage = messages.get(sourceMessageIndex).content();

        OutlineReviewSnapshot basis = outlineVersionService.freezeReview(workId);
        if (basis.target() == null || basis.target().version() != targetOutlineVersion) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "指定大纲已不是当前审阅目标，请重新查看后再审阅");
        }
        String currentOutline = basis.currentOutline();

        // 慢模型在所有提交锁之外运行。下面只复核依据并保存，不再请求模型。
        OutlineReviewResult proposal = outlineReviewService.evaluate(basis, userMessage, sourceMessageIndex, messages);
        OutlineReviewResult review = requirementService.commitIfRequirementsUnchanged(
                workId, requirementVersion,
                () -> conversationService.commitIfMessagesUnchanged(
                        workId, conversationId, messages, sourceMessageIndex,
                        () -> outlineReviewService.commit(
                                basis, proposal, revisedOutlineContent, sourceMessageIndex)));
        return new OutlineConversationReviewResult(
                sourceMessageIndex, userMessage, currentOutline, review);
    }

    private int findLatestUserMessageIndex(List<ChatMessage> messages) {
        for (int index = messages.size() - 1; index >= 0; index--) {
            ChatMessage message = messages.get(index);
            if ("user".equals(message.role())) {
                return index;
            }
        }
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "会话中还没有作者消息，无法审阅大纲");
    }
}
