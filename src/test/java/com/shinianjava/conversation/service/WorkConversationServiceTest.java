package com.shinianjava.conversation.service;

import com.shinianjava.conversation.model.Conversation;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WorkConversationServiceTest {
    private WorkService works;
    private WorkConversationService conversations;
    private Work work;
    private Conversation conversation;

    @BeforeEach
    void setUp() {
        works = new WorkService();
        conversations = new WorkConversationService(works);
        work = works.create("温暖结局的未来来信");
        conversation = conversations.create(work.id());
    }

    @Test
    void appendsAssistantWhenHistoryMatchesSnapshot() {
        conversations.addUserMessage(work.id(), conversation.id(), "结局要温暖");
        List<ChatMessage> snapshot = conversations.getMessages(work.id(), conversation.id());

        ChatMessage reply = conversations.addAssistantMessage(
                work.id(), conversation.id(), snapshot.size(), "我们可以让来信促成和解。");

        assertEquals("assistant", reply.role());
        assertEquals(List.of(snapshot.get(0), reply),
                conversations.getMessages(work.id(), conversation.id()));
    }

    @Test
    void newUserMessageRejectsStaleReplyWithoutChangingHistory() {
        conversations.addUserMessage(work.id(), conversation.id(), "结局要温暖");
        List<ChatMessage> snapshot = conversations.getMessages(work.id(), conversation.id());
        conversations.addUserMessage(work.id(), conversation.id(), "改成悲剧");
        List<ChatMessage> before = conversations.getMessages(work.id(), conversation.id());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> conversations.addAssistantMessage(
                        work.id(), conversation.id(), snapshot.size(), "这是温暖的结尾。"));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals(1, snapshot.size(), "读取的快照不应随着新消息变化");
        assertEquals(before, conversations.getMessages(work.id(), conversation.id()));
    }

    @Test
    void secondReplyBasedOnSameSnapshotCannotBeCommitted() {
        conversations.addUserMessage(work.id(), conversation.id(), "结局要温暖");
        int expectedCount = conversations.getMessages(work.id(), conversation.id()).size();
        conversations.addAssistantMessage(work.id(), conversation.id(), expectedCount, "第一份回复");
        List<ChatMessage> before = conversations.getMessages(work.id(), conversation.id());

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> conversations.addAssistantMessage(
                        work.id(), conversation.id(), expectedCount, "第二份回复"));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
        assertEquals(before, conversations.getMessages(work.id(), conversation.id()));
    }

    @Test
    void messagesInAnotherConversationDoNotInvalidateSnapshot() {
        conversations.addUserMessage(work.id(), conversation.id(), "结局要温暖");
        int expectedCount = conversations.getMessages(work.id(), conversation.id()).size();
        Conversation other = conversations.create(work.id());
        conversations.addUserMessage(work.id(), other.id(), "另一个讨论");
        List<ChatMessage> otherBefore = conversations.getMessages(work.id(), other.id());

        ChatMessage reply = conversations.addAssistantMessage(
                work.id(), conversation.id(), expectedCount, "当前会话的回复");

        assertEquals(2, conversations.getMessages(work.id(), conversation.id()).size());
        assertEquals(reply, conversations.getMessages(work.id(), conversation.id()).get(1));
        assertEquals(otherBefore, conversations.getMessages(work.id(), other.id()));
    }

    @Test
    void wrongWorkCannotAppendAssistantMessage() {
        conversations.addUserMessage(work.id(), conversation.id(), "作者消息");
        List<ChatMessage> before = conversations.getMessages(work.id(), conversation.id());
        Work otherWork = works.create("另一个作品");

        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> conversations.addAssistantMessage(
                        otherWork.id(), conversation.id(), before.size(), "错误归属的回复"));

        assertEquals(HttpStatus.FORBIDDEN, error.getStatusCode());
        assertEquals(before, conversations.getMessages(work.id(), conversation.id()));
    }

    @Test
    void invalidReplyContentLeavesHistoryUnchanged() {
        conversations.addUserMessage(work.id(), conversation.id(), "作者消息");
        List<ChatMessage> before = conversations.getMessages(work.id(), conversation.id());

        for (String content : new String[]{null, "", "   "}) {
            ResponseStatusException error = assertThrows(ResponseStatusException.class,
                    () -> conversations.addAssistantMessage(
                            work.id(), conversation.id(), before.size(), content));
            assertEquals(HttpStatus.BAD_REQUEST, error.getStatusCode());
            assertEquals(before, conversations.getMessages(work.id(), conversation.id()));
        }
    }

    @Test
    void missingConversationCannotReceiveAssistantReply() {
        ResponseStatusException error = assertThrows(ResponseStatusException.class,
                () -> conversations.addAssistantMessage(work.id(), "not-exist", 0, "回复"));

        assertEquals(HttpStatus.NOT_FOUND, error.getStatusCode());
        assertTrue(conversations.getMessages(work.id(), conversation.id()).isEmpty());
    }
}
