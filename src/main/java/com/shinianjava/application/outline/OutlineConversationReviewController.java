package com.shinianjava.application.outline;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.GetMapping;
import com.shinianjava.conversation.clarification.OutlineClarification;

/**
 * 只负责接收会话审阅请求，不直接读取消息或改变大纲状态。
 */
@RestController
public class OutlineConversationReviewController {

    private final OutlineConversationReviewService reviewService;

    public OutlineConversationReviewController(OutlineConversationReviewService reviewService) {
        this.reviewService = reviewService;
    }

    @PostMapping("/works/{workId}/conversations/{conversationId}/outline-review")
    public OutlineConversationReviewResult review(
            @PathVariable String workId,
            @PathVariable String conversationId,
            @RequestBody ReviewOutlineConversationRequest request) {
        if (request.hasOperationIdentity()) {
            return reviewService.reviewIdentified(workId, conversationId, request)
                    .withPublicationNavigation(workId, conversationId);
        }
        return reviewService.review(workId, conversationId,
                request.targetOutlineVersion(), request.revisedOutlineContent())
                .withPublicationNavigation(workId, conversationId);
    }

    @GetMapping("/works/{workId}/conversations/{conversationId}/outline-clarifications/{id}")
    public OutlineClarification clarification(@PathVariable String workId, @PathVariable String conversationId,
                                             @PathVariable String id) {
        return reviewService.getClarification(workId, conversationId, id);
    }

    @PostMapping("/works/{workId}/conversations/{conversationId}/outline-clarifications/{id}/cancel")
    public OutlineClarification cancel(@PathVariable String workId, @PathVariable String conversationId,
                                      @PathVariable String id) {
        return reviewService.cancelClarification(workId, conversationId, id);
    }
}
