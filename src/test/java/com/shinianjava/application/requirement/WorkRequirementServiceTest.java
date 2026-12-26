package com.shinianjava.application.requirement;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.requirement.WorkRequirement;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WorkRequirementServiceTest {
    private WorkService works;
    private WorkConversationService conversations;
    private WorkRequirementService requirements;
    private String workId;
    private String conversationId;

    @BeforeEach
    void setUp() {
        works = new WorkService();
        conversations = new WorkConversationService(works);
        requirements = new WorkRequirementService(conversations, works);
        workId = works.create("未来来信").id();
        conversationId = conversations.create(workId).id();
    }

    @Test
    void acceptsFirstAuthorMessageAndPreservesSourceWithoutChangingHistory() {
        conversations.addUserMessage(workId, conversationId, "结局温暖");
        var before = conversations.getMessages(workId, conversationId);
        WorkRequirement result = requirements.confirm(workId, "ending", "温暖结局", conversationId, 0);
        assertEquals(new WorkRequirement(workId, "ending", "温暖结局", conversationId, 0), result);
        assertEquals(before, conversations.getMessages(workId, conversationId));
    }

    @Test
    void acceptsLaterAuthorMessageButRejectsAssistantSuggestion() {
        conversations.addUserMessage(workId, conversationId, "结局悲伤");
        conversations.addAssistantMessage(workId, conversationId, 1, "也可考虑温暖结局");
        conversations.addUserMessage(workId, conversationId, "决定改为温暖结局");
        var before = conversations.getMessages(workId, conversationId);
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> requirements.confirm(workId, "ending", "温暖结局", conversationId, 1));
        assertEquals(2, requirements.confirm(workId, "ending", "温暖结局", conversationId, 2).sourceMessageIndex());
        assertEquals(before, conversations.getMessages(workId, conversationId));
    }

    @Test
    void rejectsNegativeOrOutOfRangeIndexIncludingEmptyHistory() {
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> requirements.confirm(workId, "ending", "温暖", conversationId, 0));
        conversations.addUserMessage(workId, conversationId, "温暖结局");
        for (int index : new int[]{-1, 1, Integer.MAX_VALUE}) {
            assertStatus(HttpStatus.BAD_REQUEST,
                    () -> requirements.confirm(workId, "ending", "温暖", conversationId, index));
        }
        assertEquals(List.of(new ChatMessage("user", "温暖结局")),
                conversations.getMessages(workId, conversationId));
    }

    @Test
    void rejectsNullEmptyAndWhitespaceKeysOrValues() {
        conversations.addUserMessage(workId, conversationId, "温暖结局");
        for (String invalid : new String[]{null, "", "   ", "\t\n"}) {
            assertStatus(HttpStatus.BAD_REQUEST,
                    () -> requirements.confirm(workId, invalid, "温暖", conversationId, 0));
            assertStatus(HttpStatus.BAD_REQUEST,
                    () -> requirements.confirm(workId, "ending", invalid, conversationId, 0));
        }
        assertEquals(1, conversations.getMessages(workId, conversationId).size());
    }

    @Test
    void rejectsSourceFromAnotherWork() {
        conversations.addUserMessage(workId, conversationId, "温暖结局");
        String otherWorkId = works.create("另一部作品").id();
        assertStatus(HttpStatus.FORBIDDEN,
                () -> requirements.confirm(otherWorkId, "ending", "温暖", conversationId, 0));
        assertEquals(1, conversations.getMessages(workId, conversationId).size());
    }

    @Test
    void rejectsMissingSourceConversation() {
        assertStatus(HttpStatus.NOT_FOUND,
                () -> requirements.confirm(workId, "ending", "温暖", "missing", 0));
        assertTrue(conversations.getMessages(workId, conversationId).isEmpty());
    }

    @Test
    void sameKeyReplacesCurrentValueAndKeepsOtherKeysAndWorks() {
        conversations.addUserMessage(workId, conversationId, "悲剧，悬疑风格");
        requirements.confirm(workId, "ending", "悲剧", conversationId, 0);
        WorkRequirement tone = requirements.confirm(workId, "tone", "悬疑", conversationId, 0);
        var before = requirements.getRequirements(workId);
        String other = works.create("另一部作品").id();
        String otherConversation = conversations.create(other).id();
        conversations.addUserMessage(other, otherConversation, "开放结局");
        WorkRequirement otherEnding = requirements.confirm(other, "ending", "开放结局", otherConversation, 0);
        conversations.addUserMessage(workId, conversationId, "改成温暖结局");
        WorkRequirement updated = requirements.confirm(workId, "ending", "温暖", conversationId, 1);
        assertEquals(List.of(updated, tone), requirements.getRequirements(workId));
        assertEquals(List.of(otherEnding), requirements.getRequirements(other));
        assertEquals("悲剧", before.get(0).value(), "已返回的快照不随后续更新而变化");
        assertThrows(UnsupportedOperationException.class, () -> before.clear());
    }

    @Test
    void invalidConfirmationLeavesPreviouslyConfirmedRequirementsUnchanged() {
        conversations.addUserMessage(workId, conversationId, "悲剧");
        requirements.confirm(workId, "ending", "悲剧", conversationId, 0);
        var before = requirements.getRequirements(workId);
        conversations.addAssistantMessage(workId, conversationId, 1, "温暖结局？");
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> requirements.confirm(workId, "ending", "温暖", conversationId, 1));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> requirements.confirm(workId, "ending", "温暖", conversationId, 2));
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> requirements.confirm(workId, "ending", "   ", conversationId, 0));
        assertEquals(before, requirements.getRequirements(workId));
    }

    @Test
    void currentRequirementsAreSharedByConversationsOfTheSameWork() {
        conversations.addUserMessage(workId, conversationId, "悲剧");
        requirements.confirm(workId, "ending", "悲剧", conversationId, 0);
        String anotherConversation = conversations.create(workId).id();
        conversations.addUserMessage(workId, anotherConversation, "正式决定温暖结局");
        WorkRequirement updated = requirements.confirm(workId, "ending", "温暖", anotherConversation, 0);
        assertEquals(List.of(updated), requirements.getRequirements(workId));
    }

    @Test
    void existingWorkWithoutRequirementsReturnsEmptyButMissingWorkIsNotFound() {
        assertTrue(requirements.getRequirements(workId).isEmpty());
        assertStatus(HttpStatus.NOT_FOUND, () -> requirements.getRequirements("missing"));
    }

    @Test
    void requirementVersionsAdvanceOnlyOnSuccessfulConfirmationAndArePerWork() {
        assertEquals(0L, requirements.getSnapshot(workId).version());
        conversations.addUserMessage(workId, conversationId, "作者要求");
        requirements.confirm(workId, "ending", "温暖", conversationId, 0);
        assertEquals(1L, requirements.getSnapshot(workId).version());
        assertStatus(HttpStatus.BAD_REQUEST,
                () -> requirements.confirm(workId, "ending", "悲剧", conversationId, -1));
        assertEquals(1L, requirements.getSnapshot(workId).version());
        requirements.confirm(workId, "ending", "悲剧", conversationId, 0);
        assertEquals(2L, requirements.getSnapshot(workId).version());
        String otherWork = works.create("其他作品").id();
        assertEquals(0L, requirements.getSnapshot(otherWork).version());
    }

    @Test
    void snapshotRetainsItsVersionAndContentsWhenCurrentRequirementsChange() {
        conversations.addUserMessage(workId, conversationId, "作者要求");
        requirements.confirm(workId, "ending", "悲剧", conversationId, 0);
        var snapshot = requirements.getSnapshot(workId);
        requirements.confirm(workId, "ending", "温暖", conversationId, 0);
        assertEquals(workId, snapshot.workId());
        assertEquals(1L, snapshot.version());
        assertEquals("悲剧", snapshot.requirements().get(0).value());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.requirements().clear());
        assertEquals("温暖", requirements.getSnapshot(workId).requirements().get(0).value());
        assertEquals(2L, requirements.getSnapshot(workId).version());
        assertStatus(HttpStatus.NOT_FOUND, () -> requirements.getSnapshot("missing"));
    }

    private void assertStatus(HttpStatus status, org.junit.jupiter.api.function.Executable action) {
        assertEquals(status, assertThrows(ResponseStatusException.class, action).getStatusCode());
    }
}
