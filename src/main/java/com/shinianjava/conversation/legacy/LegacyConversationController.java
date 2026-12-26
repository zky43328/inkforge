package com.shinianjava.conversation.legacy;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.dto.WritingRequest;
import com.shinianjava.common.web.HelloResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.List;

// 旧版通用聊天练习入口，尚未绑定作品。新创作流程使用 WorkConversationController。
@RestController
public class LegacyConversationController {
    private final LegacyConversationService conversationService;

    public LegacyConversationController(LegacyConversationService conversationService) {
        this.conversationService = conversationService;
    }

    @PostMapping("/deepseek-chat")
    public HelloResponse testDeepSeek(@RequestBody WritingRequest writingRequest) throws IOException , InterruptedException {
        String conversationId = writingRequest.conversationId();
        String inspiration = writingRequest.inspiration();

        if(conversationId==null || conversationId.isBlank()){
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"对话编号不能为空");
        }

        if (inspiration == null||inspiration.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"灵感不能为空");
        }


        String answer =conversationService.chat(conversationId,inspiration);
        return new HelloResponse(answer);
    }

    @GetMapping("/conversations/{conversationId}/messages")
    public List<ChatMessage> getMessages(@PathVariable("conversationId") String conversationId){
        return conversationService.getMessages(conversationId);
    }

    @DeleteMapping("/conversations/{conversationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)  // 指定成功时的状态码
    public void deleteConversation(@PathVariable("conversationId") String conversationId)
            throws IOException {

        boolean deleted = conversationService.deleteConversation(conversationId);

        if (!deleted) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "对话不存在"
            );
        }
    }
}
