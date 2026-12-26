package com.shinianjava.application.discussion;

import com.shinianjava.agent.prompt.BuiltinPrompt;

import com.shinianjava.application.requirement.WorkRequirementService;

import com.shinianjava.llm.ModelClient;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import tools.jackson.databind.ObjectMapper;
import com.shinianjava.writing.work.WorkService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

@Service
public class WorkReplyService {

    private static final String DISCUSSION_PROMPT = BuiltinPrompt.WORK_REPLY.text();

    private final WorkConversationService conversationService;
    private final WorkService workService;
    private final ModelClient modelClient;
    private final WorkRequirementService requirementService;

    public WorkReplyService(WorkConversationService conversationService,
                            WorkService workService,
                            ModelClient modelClient,
                            WorkRequirementService requirementService) {
        this.conversationService = conversationService;
        this.workService = workService;
        this.modelClient = modelClient;
        this.requirementService = requirementService;
    }

    public ChatMessage reply(String workId, String conversationId)
            throws IOException, InterruptedException{

        // 1.读取生成依据, 同时完成会话归属检查
        List<ChatMessage> snapshot = conversationService.getMessages(workId, conversationId);

        int expectedMessageCount = snapshot.size();

        // 必须又一条尚待回复的作者消息
        if(snapshot.isEmpty()||!"user".equals(snapshot.get(snapshot.size()-1).role())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "请先发送作者消息");
        }

        // 2. 把作品灵感和历史组合成模型输入
        Work work = workService.getById(workId);
        if(work == null){
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"作品不存在");
        }

        WorkRequirementSnapshot requirementSnapshot = requirementService.getSnapshot(workId);

        List<ChatMessage> modelMessages = new ArrayList<>();
        modelMessages.add(new ChatMessage("user","作品最初灵感: "+work.idea()));
        if (!requirementSnapshot.requirements().isEmpty()) {
            String requirementContext = new ObjectMapper().writeValueAsString(requirementSnapshot);
            modelMessages.add(new ChatMessage("user", "当前已确认要求（本次快照）: " + requirementContext));
        }
        modelMessages.addAll(snapshot);

        // 3.等待模型: 这里不持有会话Service的锁
        String answer = modelClient.chat(DISCUSSION_PROMPT, modelMessages);

        // 4.检查原要求版本，在同一短临界区内调用原消息条数检查与追加
        return requirementService.addAssistantMessageIfRequirementsUnchanged(
                workId, conversationId, requirementSnapshot.version(), expectedMessageCount, answer);
    }
}
