package com.shinianjava.application.publication;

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
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PublicationHttpTest {
    final WorkService works = new WorkService();
    final WorkConversationService conversations = new WorkConversationService(works);
    final String work = works.create("灵感").id(), conversation = conversations.create(work).id();
    final PublicationServiceTest.Store store = new PublicationServiceTest.Store();
    final WritingSnapshotService snapshots;
    final MockMvc mvc;
    PublicationHttpTest() throws IOException {
        snapshots = new WritingSnapshotService(store);
        snapshots.createPendingOutline(work, "明确采用的大纲", 0); snapshots.acceptOutline(work, 1);
        var service = new PublicationService(works, conversations, new WorkRequirementService(conversations, works),
                snapshots, new PlatformProfileCatalog(new SkillCatalog(new DefaultResourceLoader())), 1024);
        mvc = MockMvcBuilders.standaloneSetup(new PublicationController(service)).build();
    }
    String prefix() { return "/works/" + work + "/conversations/" + conversation; }
    String body() { return "{\"operationId\":\"option-1\",\"expectedOutlineVersion\":1,\"expectedRequirementVersion\":0,"
            + "\"expectedSelectionRevision\":0,\"input\":{\"type\":\"OPTION\",\"profileId\":\"zhihu_yanxuan_female\"}}"; }

    @Test void selectingQueryingAndReplayingExposeTheActualReceipt() throws Exception {
        mvc.perform(get(prefix() + "/publication-setup")).andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value("SELECT_PLATFORM"));
        mvc.perform(post(prefix() + "/publication-selections").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("SELECTED"))
                .andExpect(jsonPath("$.receipt.revision").value(1))
                .andExpect(jsonPath("$.receipt.skill.skillId").value("zhihu-yanxuan-female"))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get(prefix() + "/publication-selection-operations/option-1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.receipt.revision").value(1));
        mvc.perform(post(prefix() + "/publication-selections").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.receipt.revision").value(1));
        mvc.perform(get("/works/" + work + "/publication-setup")).andExpect(status().isOk())
                .andExpect(jsonPath("$.stage").value("READY_FOR_CHAPTER_SETUP"))
                .andExpect(jsonPath("$.skill.resources.length()").value(2));
        mvc.perform(get(prefix() + "/publication-selections")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        assertTrue(conversations.getMessages(work, conversation).isEmpty());
    }
    @ParameterizedTest @ValueSource(strings={"{}", "null", "[]", "{", "{} {}"})
    void malformedBodiesHaveNoWrite(String body) throws Exception {
        int before = store.saves;
        mvc.perform(post(prefix() + "/publication-selections").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
        assertEquals(before, store.saves);
    }
    @ParameterizedTest @ValueSource(strings={"duplicate", "extra", "string-number", "decimal", "overflow", "unknown", "wrong-input", "missing", "trailing"})
    void invalidContractsCannotSaveASelection(String alteration) throws Exception {
        String invalid = switch (alteration) {
            case "duplicate" -> body().replace("\"expectedOutlineVersion\":1", "\"expectedOutlineVersion\":1,\"expectedOutlineVersion\":1");
            case "extra" -> body().replace("\"operationId\"", "\"workId\":\"other\",\"operationId\"");
            case "string-number" -> body().replace("\"expectedOutlineVersion\":1", "\"expectedOutlineVersion\":\"1\"");
            case "decimal" -> body().replace("\"expectedSelectionRevision\":0", "\"expectedSelectionRevision\":0.5");
            case "overflow" -> body().replace("\"expectedRequirementVersion\":0", "\"expectedRequirementVersion\":9223372036854775808");
            case "unknown" -> body().replace("zhihu_yanxuan_female", "../anywhere");
            case "wrong-input" -> body().replace("\"profileId\":", "\"path\":");
            case "missing" -> body().replace("\"expectedSelectionRevision\":0,", "");
            default -> body() + " {}";
        };
        int before = store.saves;
        mvc.perform(post(prefix() + "/publication-selections").contentType(MediaType.APPLICATION_JSON).content(invalid))
                .andExpect(status().isBadRequest());
        assertEquals(before, store.saves);
    }
    @Test void aLegacyOptionOnlyServiceExplicitlyRejectsUnconfiguredNaturalLanguageInput() throws Exception {
        String input = body().replace("{\"type\":\"OPTION\",\"profileId\":\"zhihu_yanxuan_female\"}",
                "{\"type\":\"MESSAGE\",\"sourceMessageIndex\":0}");
        mvc.perform(post(prefix() + "/publication-selections").contentType(MediaType.APPLICATION_JSON).content(input))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INPUT_MODE_NOT_AVAILABLE"));
        assertTrue(snapshots.getPlatformSelections(work).isEmpty());
    }
    @Test void foreignConversationCannotReadOrWriteAnotherWorkSetting() throws Exception {
        String other = works.create("other").id();
        String foreign = "/works/" + other + "/conversations/" + conversation;
        mvc.perform(get(foreign + "/publication-setup")).andExpect(status().isForbidden());
        mvc.perform(post(foreign + "/publication-selections").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isForbidden());
        assertTrue(snapshots.getPlatformSelections(work).isEmpty());
    }
    @Test void failureResponseAndQueryDoNotPretendSelectionWasSaved() throws Exception {
        store.fail = true;
        mvc.perform(post(prefix() + "/publication-selections").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.receipt").isEmpty())
                .andExpect(jsonPath("$.error.code").value("PLATFORM_SAVE_FAILED"));
        mvc.perform(get(prefix() + "/publication-selection-operations/option-1"))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.error.code").value("PLATFORM_SAVE_FAILED"));
    }
}
