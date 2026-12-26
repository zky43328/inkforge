package com.shinianjava.application.publication;

import com.shinianjava.writing.work.*;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.conversation.controller.WorkConversationController;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class StudioEntryTest {
    @Test void listsAvailableWorksAndOnlyConversationsOwnedBySelectedWork() throws Exception {
        var works = new WorkService();
        var conversations = new WorkConversationService(works);
        var a = works.create("来自未来的信"); var b = works.create("雪夜重逢");
        var first = conversations.create(a.id()); conversations.create(b.id());
        var mvc = MockMvcBuilders.standaloneSetup(new WorkController(works), new WorkConversationController(conversations)).build();
        mvc.perform(get("/works")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[?(@.id == '" + a.id() + "')].idea").value("来自未来的信"));
        mvc.perform(get("/works/" + a.id() + "/conversations")).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(first.id()));
        mvc.perform(get("/works/missing/conversations")).andExpect(status().isNotFound());
    }
    @Test void emptyWorkspaceIsRepresentedByEmptyList() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new WorkController(new WorkService())).build();
        mvc.perform(get("/works")).andExpect(status().isOk()).andExpect(content().json("[]"));
    }
    @Test void rootOpensTheStudioWithoutAskingForIdentifiers() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new StudioEntryController()).build();
        mvc.perform(get("/")).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/studio.html"));
    }
    @Test void capabilityDoesNotEnableAnUnavailableOrLegacyModelPath() {
        var controller = new StudioEntryController();
        assertFalse(controller.capabilities(false, "v2").conversationalOutlineReview());
        assertFalse(controller.capabilities(true, "v1").conversationalOutlineReview());
        assertTrue(controller.capabilities(true, "v2").conversationalOutlineReview());
    }
}
