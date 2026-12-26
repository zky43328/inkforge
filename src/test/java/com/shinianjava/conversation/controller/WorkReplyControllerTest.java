package com.shinianjava.conversation.controller;

import com.shinianjava.application.discussion.WorkReplyService;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.common.web.GlobalExceptionHandler;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.DeepSeekClient;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.writing.work.WorkController;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class WorkReplyControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private WorkService works;
    private WorkConversationService conversations;
    private FakeDeepSeekClient model;
    private WorkRequirementService requirements;
    private MockMvc mvc;
    private String workId;
    private String conversationId;

    @BeforeEach
    void setUp() {
        works = new WorkService();
        conversations = new WorkConversationService(works);
        model = new FakeDeepSeekClient();
        requirements = new WorkRequirementService(conversations, works);
        WorkReplyService reply = new WorkReplyService(conversations, works, model, requirements);
        mvc = MockMvcBuilders.standaloneSetup(new WorkController(works),
                        new WorkConversationController(conversations), new WorkReplyController(reply))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
        workId = works.create("未来自己寄来的信").id();
        conversationId = conversations.create(workId).id();
    }

    @Test
    void httpRoundTripUsesDiscussionPromptAndOnlyThisWorksHistory() throws Exception {
        var work = mvc.perform(post("/works").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idea\":\"一个会失去记忆的邮递员\"}"))
                .andExpect(status().isCreated()).andReturn();
        String id = mapper.readTree(work.getResponse().getContentAsString()).get("id").asString();
        var conversation = mvc.perform(post("/works/{id}/conversations", id))
                .andExpect(status().isCreated()).andReturn();
        String cid = mapper.readTree(conversation.getResponse().getContentAsString()).get("id").asString();
        conversations.addUserMessage(workId, conversationId, "另一部作品的秘密");
        mvc.perform(post("/works/{id}/conversations/{cid}/messages", id, cid)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"结局温暖\"}"))
                .andExpect(status().isCreated());

        mvc.perform(post("/works/{id}/conversations/{cid}/replies", id, cid))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("assistant"))
                .andExpect(jsonPath("$.content").value("你希望故事发生在哪座城市？"));
        assertTrue(model.prompt.contains("与作者讨论创作需求"));
        assertTrue(model.prompt.contains("不要直接创作正文"));
        assertEquals(List.of(new ChatMessage("user", "作品最初灵感: 一个会失去记忆的邮递员"),
                new ChatMessage("user", "结局温暖")), model.input);
        mvc.perform(get("/works/{id}/conversations/{cid}/messages", id, cid))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].content").value("结局温暖"))
                .andExpect(jsonPath("$[1].role").value("assistant"));
        assertEquals(1, conversations.getMessages(workId, conversationId).size());
    }

    @Test
    void emptyConversationIsConflictWithoutCallingModel() throws Exception {
        reply().andExpect(status().isConflict());
        assertEquals(0, model.calls.get());
        assertTrue(conversations.getMessages(workId, conversationId).isEmpty());
    }

    @Test
    void answeredConversationNeedsNewUserMessageBeforeAnotherReply() throws Exception {
        addUser("希望温暖");
        reply().andExpect(status().isCreated());
        reply().andExpect(status().isConflict());
        assertEquals(1, model.calls.get());
        addUser("发生在冬天");
        reply().andExpect(status().isCreated());
        assertEquals(2, model.calls.get());
        assertEquals("发生在冬天", model.input.get(model.input.size() - 1).content());
        assertEquals(4, conversations.getMessages(workId, conversationId).size());
    }

    @Test
    void missingAndWrongWorkAreRejectedBeforeCallingModel() throws Exception {
        addUser("待回复");
        mvc.perform(post("/works/{id}/conversations/missing/replies", workId))
                .andExpect(status().isNotFound());
        String other = works.create("另一个故事").id();
        mvc.perform(post("/works/{id}/conversations/{cid}/replies", other, conversationId))
                .andExpect(status().isForbidden());
        assertEquals(0, model.calls.get());
        assertEquals(1, conversations.getMessages(workId, conversationId).size());
    }

    @Test
    void modelFailureKeepsUserMessageAndReplyCanBeRetried() throws Exception {
        addUser("希望温暖");
        model.answer = (prompt, messages) -> { throw new ModelCallException("模拟模型超时"); };
        reply().andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.code").value("MODEL_CALL_FAILED"));
        assertEquals(List.of(new ChatMessage("user", "希望温暖")),
                conversations.getMessages(workId, conversationId));
        model.answer = (prompt, messages) -> "故事发生在哪里？";
        reply().andExpect(status().isCreated());
        assertEquals(2, model.calls.get());
        assertEquals(2, conversations.getMessages(workId, conversationId).size());
    }

    @Test
    void newUserMessageDuringModelWaitRejectsStaleReplyWithoutBlockingConversations() throws Exception {
        addUser("温暖结局");
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        model.answer = (prompt, messages) -> {
            entered.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("模型测试等待超时");
            return "基于旧要求的回复";
        };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            var pendingReply = pool.submit(() -> reply().andReturn());
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var update = pool.submit(() -> {
                // These must finish while the model is still blocked, including same-conversation writes.
                String otherId = conversations.create(workId).id();
                conversations.addUserMessage(workId, otherId, "另一会话");
                addUser("改为悬疑结局");
                return conversations.getMessages(workId, conversationId);
            });
            assertEquals(2, update.get(5, TimeUnit.SECONDS).size());
            release.countDown();
            assertEquals(409, pendingReply.get(5, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(List.of(new ChatMessage("user", "温暖结局"),
                    new ChatMessage("user", "改为悬疑结局")),
                    conversations.getMessages(workId, conversationId));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void twoConcurrentRepliesForSameSnapshotCommitOnlyOne() throws Exception {
        addUser("待回复");
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        model.answer = (prompt, messages) -> {
            entered.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("模型测试等待超时");
            return "回复";
        };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> reply().andReturn());
            var second = pool.submit(() -> reply().andReturn());
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            release.countDown();
            List<Integer> statuses = List.of(first.get(5, TimeUnit.SECONDS).getResponse().getStatus(),
                    second.get(5, TimeUnit.SECONDS).getResponse().getStatus());
            assertTrue(statuses.contains(201));
            assertTrue(statuses.contains(409));
            assertEquals(2, model.calls.get()); // Prevents duplicate saves, not duplicate paid calls.
            assertEquals(2, conversations.getMessages(workId, conversationId).size());
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void emptyModelAnswerIsNotSaved() throws Exception {
        addUser("待回复");
        model.answer = (prompt, messages) -> "   ";
        reply().andExpect(status().isBadRequest());
        assertEquals(List.of(new ChatMessage("user", "待回复")),
                conversations.getMessages(workId, conversationId));
    }

    @Test
    void modelReceivesOnlyCurrentRequirementsOfThisWorkWithoutPersistingSyntheticContext() throws Exception {
        addUser("请帮我继续讨论");
        requirements.confirm(workId, "ending", "旧结局", conversationId, 0);
        requirements.confirm(workId, "ending", "温暖结局", conversationId, 0);
        String otherWork = works.create("另一部作品").id();
        String otherConversation = conversations.create(otherWork).id();
        conversations.addUserMessage(otherWork, otherConversation, "另一部作品的要求");
        requirements.confirm(otherWork, "ending", "其他作品秘密", otherConversation, 0);

        reply().andExpect(status().isCreated());
        assertTrue(model.prompt.contains("当前已确认要求"));
        assertEquals(3, model.input.size());
        String context = model.input.get(1).content();
        assertTrue(context.contains("温暖结局"));
        assertTrue(context.contains("ending"));
        assertFalse(context.contains("旧结局"));
        assertFalse(context.contains("其他作品秘密"));
        assertEquals("请帮我继续讨论", model.input.get(2).content());
        assertEquals(2, conversations.getMessages(workId, conversationId).size());
    }

    @Test
    void requirementUpdateDuringModelWaitRejectsStaleReplyEvenWithUnchangedMessageCount() throws Exception {
        addUser("讨论结局方案");
        requirements.confirm(workId, "ending", "悲剧", conversationId, 0);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        model.answer = (prompt, messages) -> {
            entered.countDown();
            if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("模型测试等待超时");
            return "旧要求回复";
        };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            var pending = pool.submit(() -> reply().andReturn());
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var update = pool.submit(() -> requirements.confirm(workId, "ending", "温暖", conversationId, 0));
            assertEquals("温暖", update.get(5, TimeUnit.SECONDS).value(), "模型等待期间应允许确认要求");
            assertEquals(1, conversations.getMessages(workId, conversationId).size());
            release.countDown();
            assertEquals(409, pending.get(5, TimeUnit.SECONDS).getResponse().getStatus());
            assertEquals(List.of(new ChatMessage("user", "讨论结局方案")),
                    conversations.getMessages(workId, conversationId));
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        model.answer = (prompt, messages) -> "根据温暖结局继续讨论";
        reply().andExpect(status().isCreated());
        assertTrue(model.input.get(1).content().contains("温暖"));
        assertFalse(model.input.get(1).content().contains("悲剧"));
        assertEquals(2, conversations.getMessages(workId, conversationId).size());
    }

    @Test
    void firstConfirmationDuringGenerationAlsoInvalidatesVersionZeroSnapshot() throws Exception {
        addUser("讨论结局方案");
        model.answer = (prompt, messages) -> {
            requirements.confirm(workId, "ending", "温暖", conversationId, 0);
            return "生成前尚无要求的回复";
        };
        reply().andExpect(status().isConflict());
        assertEquals(1, conversations.getMessages(workId, conversationId).size());
        assertEquals(1L, requirements.getSnapshot(workId).version());
    }

    @Test
    void changingRequirementAwayAndBackStillInvalidatesTheOldSnapshot() throws Exception {
        addUser("讨论结局方案");
        requirements.confirm(workId, "ending", "温暖", conversationId, 0);
        model.answer = (prompt, messages) -> {
            requirements.confirm(workId, "ending", "悲剧", conversationId, 0);
            requirements.confirm(workId, "ending", "温暖", conversationId, 0);
            return "旧快照回复";
        };
        reply().andExpect(status().isConflict());
        assertEquals(3L, requirements.getSnapshot(workId).version());
        assertEquals(1, conversations.getMessages(workId, conversationId).size());
    }

    @Test
    void otherWorkUpdatesAndRejectedConfirmationsDoNotInvalidateCurrentReply() throws Exception {
        addUser("讨论结局方案");
        requirements.confirm(workId, "ending", "温暖", conversationId, 0);
        String otherWork = works.create("另一个故事").id();
        String otherConversation = conversations.create(otherWork).id();
        conversations.addUserMessage(otherWork, otherConversation, "开放结局");
        model.answer = (prompt, messages) -> {
            requirements.confirm(otherWork, "ending", "开放", otherConversation, 0);
            assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    () -> requirements.confirm(workId, "ending", "悲剧", conversationId, -1));
            return "正常回复";
        };
        reply().andExpect(status().isCreated());
        assertEquals(1L, requirements.getSnapshot(workId).version());
        assertEquals(2, conversations.getMessages(workId, conversationId).size());
    }

    private void addUser(String content) {
        conversations.addUserMessage(workId, conversationId, content);
    }

    private org.springframework.test.web.servlet.ResultActions reply() throws Exception {
        return mvc.perform(post("/works/{id}/conversations/{cid}/replies", workId, conversationId));
    }

    @FunctionalInterface
    private interface Answer {
        String generate(String prompt, List<ChatMessage> messages) throws InterruptedException;
    }

    private static class FakeDeepSeekClient extends DeepSeekClient {
        final AtomicInteger calls = new AtomicInteger();
        volatile String prompt;
        volatile List<ChatMessage> input;
        volatile Answer answer = (prompt, messages) -> "你希望故事发生在哪座城市？";

        FakeDeepSeekClient() { super("fake-model", 1000); }

        @Override
        public String chat(String systemPrompt, List<ChatMessage> messages) throws InterruptedException {
            calls.incrementAndGet();
            prompt = systemPrompt;
            input = List.copyOf(messages);
            return answer.generate(systemPrompt, messages);
        }
    }
}
