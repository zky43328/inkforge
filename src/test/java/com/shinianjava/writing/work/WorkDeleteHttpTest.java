package com.shinianjava.writing.work;

import com.shinianjava.conversation.controller.WorkConversationController;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.work.storage.InMemoryWorkRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 软删除作品：删除后作品及其会话都不可达；重复删除返回 404。 */
class WorkDeleteHttpTest {

    private final WorkService works = new WorkService(new InMemoryWorkRepository());
    private final WorkConversationService conversations = new WorkConversationService(works);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new WorkController(works), new WorkConversationController(conversations)).build();

    @Test
    void deletingWorkHidesItAndItsConversations() throws Exception {
        Work work = works.create("灵感");
        var conversation = conversations.create(work.id());

        mvc.perform(get("/works/" + work.id())).andExpect(status().isOk());
        mvc.perform(get("/works/" + work.id() + "/conversations/" + conversation.id())).andExpect(status().isOk());

        mvc.perform(delete("/works/" + work.id())).andExpect(status().isNoContent());

        mvc.perform(get("/works/" + work.id())).andExpect(status().isNotFound());
        mvc.perform(get("/works/" + work.id() + "/conversations/" + conversation.id())).andExpect(status().isNotFound());
        mvc.perform(get("/works")).andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(delete("/works/" + work.id())).andExpect(status().isNotFound());
    }
}
