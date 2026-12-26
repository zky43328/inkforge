package com.shinianjava.application.publication;

import com.shinianjava.application.outline.routing.OutlineAdoptionPolicy;

import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class PublicationNavigationTest {
    @Test void conversationSaveFailureCannotReturnNavigation() throws Exception {
        var works = new WorkService();
        String work = works.create("失败导航").id();
        var conversations = new com.shinianjava.conversation.service.WorkConversationService(works);
        String conversation = conversations.create(work).id();
        var store = new PublicationServiceTest.Store();
        var snapshots = new WritingSnapshotService(store);
        var versions = new OutlineVersionService(works, snapshots);
        versions.createPending(work, "待审", 0);
        conversations.addUserMessage(work, conversation, "采用");
        var review = new com.shinianjava.application.outline.OutlineReviewService((outline, text) ->
                new com.shinianjava.agent.routing.outline.model.OutlineIntentClassification(
                        com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent.ADOPT, 0.99, text, ""),
                new OutlineAdoptionPolicy(0.8), versions);
        var controller = new com.shinianjava.application.outline.OutlineConversationReviewController(
                new com.shinianjava.application.outline.OutlineConversationReviewService(conversations, versions, review,
                        new com.shinianjava.application.requirement.WorkRequirementService(conversations, works)));
        var mvc = MockMvcBuilders.standaloneSetup(controller).build();
        store.fail = true;
        mvc.perform(post("/works/" + work + "/conversations/" + conversation + "/outline-review")
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"targetOutlineVersion\":1}"))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.nextStep").doesNotExist());
        assertNull(snapshots.getCurrentAcceptedOutline(work));
    }
    @Test void directAdoptionPreservesVersionJsonAndReturnsOnlyFreshQueryLocation() throws Exception {
        var works = new WorkService();
        String work = works.create("导航").id();
        var store = new PublicationServiceTest.Store();
        var snapshots = new WritingSnapshotService(store);
        var versions = new OutlineVersionService(works, snapshots);
        versions.createPending(work, "正式大纲", 0);
        var mvc = MockMvcBuilders.standaloneSetup(new OutlineController(versions)).build();
        mvc.perform(post("/works/" + work + "/outlines/1/accept"))
                .andExpect(status().isOk())
                .andExpect(header().string("Link", "</works/" + work + "/publication-setup>; rel=\"next\""))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.nextStep").doesNotExist());
        assertEquals(2, store.saves);
        assertTrue(snapshots.getPlatformSelections(work).isEmpty());
    }
    @Test void failedAdoptionDoesNotAdvertiseACompletedNextStep() throws Exception {
        var works = new WorkService();
        String work = works.create("失败导航").id();
        var store = new PublicationServiceTest.Store();
        var snapshots = new WritingSnapshotService(store);
        var versions = new OutlineVersionService(works, snapshots);
        versions.createPending(work, "待审", 0);
        store.fail = true;
        var mvc = MockMvcBuilders.standaloneSetup(new OutlineController(versions)).build();
        mvc.perform(post("/works/" + work + "/outlines/1/accept"))
                .andExpect(status().isInternalServerError()).andExpect(header().doesNotExist("Link"));
        assertNull(snapshots.getCurrentAcceptedOutline(work));
    }
}
