package com.shinianjava.application.outline;

import com.shinianjava.application.outline.routing.OutlineRoutingPolicy;

import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.application.discussion.DeepSeekOutlineDiscussionGenerator;
import com.shinianjava.application.outline.session.OutlineReviewSessionService;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real policy, reply generation, question publication and guarded commit; only model I/O is replaced. */
class OutlineConversationalFeedbackTest {
    private final WorkService works = new WorkService();
    private final WorkConversationService conversations = new WorkConversationService(works);
    private final WorkRequirementService requirements = new WorkRequirementService(conversations, works);
    private final ModelClient client = mock(ModelClient.class);
    private OutlineVersionService versions;
    private OutlineReviewSessionService sessions;
    private String work, conversation;
    private String reply = "你想要人物认真做事、处境却荒诞的反差，对吗？";
    private final String feedback = "这版的冷幽默没写出来，先别采用。";
    private boolean defer;
    private String failure;
    private Runnable duringReply = () -> {};
    private int calls;

    @BeforeEach void setUp() throws Exception {
        var store = new WritingSnapshotStore() {
            WritingSnapshot value = new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of());
            public WritingSnapshot load() { return value; }
            public void save(WritingSnapshot next) { value = next; }
        };
        versions = new OutlineVersionService(works, new WritingSnapshotService(store));
        work = works.create("冷幽默故事").id(); conversation = conversations.create(work).id();
        versions.createPending(work, "人物认真地处理一件荒诞小事。", 0);
        conversations.addUserMessage(work, conversation, feedback);
        when(client.chat(anyString(), anyList())).thenAnswer(call -> {
            calls++;
            var messages = call.<List<com.shinianjava.conversation.model.ChatMessage>>getArgument(1);
            var payload = new JsonMapper().readTree(messages.get(0).content());
            assertEquals(defer ? "NO_CHANGE" : "ASK_CONFIRMATION", payload.path("responseBoundary").path("action").asString());
            assertEquals(feedback, messages.get(messages.size()-1).content());
            assertEquals(1, payload.path("outline").path("version").asInt());
            assertEquals(defer ? "UNDERSTOOD" : "AMBIGUOUS", payload.path("understanding").path("status").asString());
            duringReply.run();
            if ("io".equals(failure)) throw new IOException("offline fake");
            return "blank".equals(failure) ? " " : "null".equals(failure) ? null : reply;
        });
        var review = new OutlineReviewService(input -> new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION,
                defer ? OutlineUnderstanding.Status.UNDERSTOOD : OutlineUnderstanding.Status.AMBIGUOUS,
                List.of(new OutlineUnderstanding.Intent(OutlineUnderstanding.Type.DEFER_OR_REJECT, input.targetRef(),
                        List.of(new OutlineUnderstanding.Evidence(input.messageRef(), input.userMessage())))),
                OutlineUnderstanding.Relation.SINGLE, null, defer ? null : OutlineUnderstanding.Ambiguity.UNSPECIFIED, .9),
                new OutlineRoutingPolicy(.8), versions);
        sessions = new OutlineReviewSessionService(conversations, requirements, versions, review,
                new DeepSeekOutlineDiscussionGenerator(client), null, true);
    }

    private ReviewOutlineConversationRequest request(String id) {
        return new ReviewOutlineConversationRequest(1, null, id, 0, null);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void contextualReplyAndQuestionCommitOnceWithoutChangingTheOutline(boolean pause) {
        defer = pause;
        var before = versions.getHistory(work);
        var result = sessions.review(work, conversation, request("first"));
        assertEquals(reply, result.assistantMessage().content());
        if (pause) assertNull(result.clarification());
        else {
            assertEquals(reply, result.clarification().question());
            assertEquals(reply, sessions.get(work, conversation, result.clarification().id()).question());
        }
        assertEquals(result, sessions.review(work, conversation, request("first")));
        assertEquals(result, sessions.review(work, conversation, request("alias")));
        assertEquals(1, calls); assertEquals(2, conversations.getMessages(work, conversation).size());
        assertEquals(before, versions.getHistory(work)); assertNull(versions.getCurrentAccepted(work));
    }

    @ParameterizedTest @ValueSource(strings = {"io", "blank", "null"})
    void failedReplyDoesNotPublishATemplateOrQuestionAndRequiresAnExplicitNewOperation(String kind) {
        failure = kind;
        assertThrows(ModelCallException.class, () -> sessions.review(work, conversation, request("failed")));
        assertThrows(ModelCallException.class, () -> sessions.review(work, conversation, request("failed")));
        assertEquals(1, calls); assertEquals(1, conversations.getMessages(work, conversation).size());
        assertEquals(1, versions.getHistory(work).size()); assertNull(versions.getCurrentAccepted(work));
        failure = null;
        var result = sessions.review(work, conversation, request("explicit-retry"));
        assertEquals(reply, result.clarification().question()); assertEquals(2, calls);
    }

    @ParameterizedTest @ValueSource(strings = {"messages", "requirements", "outline"})
    void basisChangingDuringReplyRejectsTheStaleQuestion(String change) {
        duringReply = () -> {
            switch (change) {
                case "messages" -> conversations.addUserMessage(work, conversation, "再补充一条");
                case "requirements" -> requirements.confirm(work, "tone", "克制", conversation, 0);
                case "outline" -> versions.createPending(work, "其他操作的新稿", 0);
            }
        };
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> sessions.review(work, conversation, request("stale")));
        assertTrue(conversations.getMessages(work, conversation).stream().noneMatch(m -> "assistant".equals(m.role())));
        assertNull(versions.getCurrentAccepted(work)); assertEquals(1, calls);
    }
}
