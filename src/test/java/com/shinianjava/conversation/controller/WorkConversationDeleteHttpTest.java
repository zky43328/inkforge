package com.shinianjava.conversation.controller;

import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.writing.work.storage.InMemoryWorkRepository;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 会话软删除：删除后会话不可达、列表不含；重复删除返回 404。 */
class WorkConversationDeleteHttpTest {

    private final WorkService works = new WorkService(new InMemoryWorkRepository());
    private final WorkConversationService conversations = new WorkConversationService(works);
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new WorkConversationController(conversations)).build();

    @Test
    void deletingConversationHidesIt() throws Exception {
        Work work = works.create("灵感");
        var conversation = conversations.create(work.id());
        String base = "/works/" + work.id() + "/conversations/" + conversation.id();

        mvc.perform(get(base)).andExpect(status().isOk());
        mvc.perform(delete(base)).andExpect(status().isNoContent());
        mvc.perform(get(base)).andExpect(status().isNotFound());
        mvc.perform(get("/works/" + work.id() + "/conversations"))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(delete(base)).andExpect(status().isNotFound());
    }
}
