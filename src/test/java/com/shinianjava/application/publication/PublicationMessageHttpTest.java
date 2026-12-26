package com.shinianjava.application.publication;

import com.shinianjava.agent.routing.platform.*;
import com.shinianjava.agent.skill.SkillCatalog;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PublicationMessageHttpTest {
    final WorkService works = new WorkService();
    final WorkConversationService conversations = new WorkConversationService(works);
    final String work = works.create("灵感").id(), conversation = conversations.create(work).id();
    final PublicationServiceTest.Store store = new PublicationServiceTest.Store();
    final WritingSnapshotService snapshots;
    final MockMvc mvc;
    final AtomicInteger calls = new AtomicInteger();
    Function<PlatformSelectionInput, PlatformSelectionDecision> answer = input ->
            PublicationMessageServiceTest.decision(input, "ASK_DETAILS", null);
    PublicationMessageHttpTest() throws IOException {
        snapshots = new WritingSnapshotService(store);
        snapshots.createPendingOutline(work, "已采用", 0); snapshots.acceptOutline(work, 1);
        conversations.addUserMessage(work, conversation, "知乎");
        var service = new PublicationService(works, conversations, new WorkRequirementService(conversations, works), snapshots,
                new PlatformProfileCatalog(new SkillCatalog(new DefaultResourceLoader())), input -> { calls.incrementAndGet(); return answer.apply(input); });
        mvc = MockMvcBuilders.standaloneSetup(new PublicationController(service)).build();
    }
    String prefix() { return "/works/" + work + "/conversations/" + conversation; }
    String body() { return "{\"operationId\":\"message-1\",\"expectedOutlineVersion\":1,\"expectedRequirementVersion\":0,"
            + "\"expectedSelectionRevision\":0,\"input\":{\"type\":\"MESSAGE\",\"sourceMessageIndex\":0}}"; }
    @Test void ambiguityThenANewAnswerCanSelectWithoutInventingMessages() throws Exception {
        mvc.perform(post(prefix() + "/publication-selections").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("ASK_DETAILS"))
                .andExpect(jsonPath("$.receipt").isEmpty()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.interpretation.schemaVersion").value("platform-selection-v1"));
        assertTrue(snapshots.getPlatformSelections(work).isEmpty());
        conversations.addUserMessage(work, conversation, "就选女频，不改大纲");
        answer = input -> PublicationMessageServiceTest.decision(input, "SELECT", "zhihu_yanxuan_female");
        String next = body().replace("message-1", "message-2").replace("\"sourceMessageIndex\":0", "\"sourceMessageIndex\":1");
        mvc.perform(post(prefix() + "/publication-selections").contentType(MediaType.APPLICATION_JSON).content(next))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("SELECTED"))
                .andExpect(jsonPath("$.receipt.source.mode").value("MESSAGE"))
                .andExpect(jsonPath("$.receipt.source.sourceMessageIndex").value(1));
        mvc.perform(get(prefix() + "/publication-setup")).andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value("READY_FOR_CHAPTER_SETUP"));
        mvc.perform(post(prefix() + "/publication-selections").contentType(MediaType.APPLICATION_JSON)
                        .content(body().replace("message-1", "ask-alias")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("ASK_DETAILS"))
                .andExpect(jsonPath("$.operationId").value("ask-alias"));
        mvc.perform(get(prefix() + "/publication-selection-operations/ask-alias"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("ASK_DETAILS"));
        assertEquals(2, calls.get());
        assertEquals(2, conversations.getMessages(work, conversation).size());
    }
    @ParameterizedTest @ValueSource(strings = {"profile", "null-profile", "missing-source", "null-source", "negative-source",
            "string-source", "fraction-source", "overflow-source", "duplicate-source", "duplicate-type", "extra", "wrong-type", "trailing"})
    void invalidMessageContractsNeverReachTheInterpreter(String kind) throws Exception {
        String invalid = switch (kind) {
            case "profile" -> body().replace("\"sourceMessageIndex\":0", "\"sourceMessageIndex\":0,\"profileId\":\"zhihu_yanxuan_female\"");
            case "null-profile" -> body().replace("\"sourceMessageIndex\":0", "\"sourceMessageIndex\":0,\"profileId\":null");
            case "missing-source" -> body().replace(",\"sourceMessageIndex\":0", "");
            case "null-source" -> body().replace("\"sourceMessageIndex\":0", "\"sourceMessageIndex\":null");
            case "negative-source" -> body().replace("\"sourceMessageIndex\":0", "\"sourceMessageIndex\":-1");
            case "string-source" -> body().replace("\"sourceMessageIndex\":0", "\"sourceMessageIndex\":\"0\"");
            case "fraction-source" -> body().replace("\"sourceMessageIndex\":0", "\"sourceMessageIndex\":0.5");
            case "overflow-source" -> body().replace("\"sourceMessageIndex\":0", "\"sourceMessageIndex\":2147483648");
            case "duplicate-source" -> body().replace("\"sourceMessageIndex\":0", "\"sourceMessageIndex\":0,\"sourceMessageIndex\":0");
            case "duplicate-type" -> body().replace("\"type\":\"MESSAGE\"", "\"type\":\"MESSAGE\",\"type\":\"MESSAGE\"");
            case "extra" -> body().replace("\"input\":", "\"skill\":\"any\",\"input\":");
            case "wrong-type" -> body().replace("\"MESSAGE\"", "\"MESSAGE_OR_OPTION\"");
            default -> body() + " {}";
        };
        int saves = store.saves;
        mvc.perform(post(prefix() + "/publication-selections").contentType(MediaType.APPLICATION_JSON).content(invalid))
                .andExpect(status().isBadRequest());
        assertEquals(0, calls.get());
        assertEquals(saves, store.saves);
    }
    @Test void modelFailureIsQueryableWithItsOriginalStatusAndSanitizedCode() throws Exception {
        answer = input -> { throw new PlatformInterpretationException("OUTPUT_TRUNCATED"); };
        mvc.perform(post(prefix() + "/publication-selections").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isBadGateway()).andExpect(jsonPath("$.outcome").value("FAILED"))
                .andExpect(jsonPath("$.error.stage").value("INTERPRET"))
                .andExpect(jsonPath("$.error.code").value("OUTPUT_TRUNCATED"));
        mvc.perform(get(prefix() + "/publication-selection-operations/message-1"))
                .andExpect(status().isBadGateway()).andExpect(jsonPath("$.interpretation.decision").isEmpty());
        assertEquals(1, calls.get());
    }
    @Test void foreignConversationIsRejectedBeforeInterpretation() throws Exception {
        String other = works.create("另一部作品").id();
        mvc.perform(post("/works/" + other + "/conversations/" + conversation + "/publication-selections")
                        .contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isForbidden());
        assertEquals(0, calls.get());
    }
}
