package com.shinianjava.writing.requirement;

import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class WorkRequirementControllerTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private WorkService works;
    private WorkConversationService conversations;
    private MockMvc mvc;
    private String workId;
    private String conversationId;

    @BeforeEach
    void setUp() {
        works = new WorkService();
        conversations = new WorkConversationService(works);
        mvc = MockMvcBuilders.standaloneSetup(new WorkRequirementController(
                new WorkRequirementService(conversations, works))).build();
        workId = works.create("未来来信").id();
        conversationId = conversations.create(workId).id();
        conversations.addUserMessage(workId, conversationId, "结局悲伤");
    }

    @Test
    void confirmsUpdatesAndReadsCurrentValueWithItsNewSource() throws Exception {
        mvc.perform(get("/works/{id}/requirements", workId))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(put("/works/{id}/requirements/ending", workId)
                        .contentType(MediaType.APPLICATION_JSON).content(body("悲剧", 0)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sourceMessageIndex").value(0));
        conversations.addUserMessage(workId, conversationId, "改成温暖结局");
        mvc.perform(put("/works/{id}/requirements/ending", workId)
                        .contentType(MediaType.APPLICATION_JSON).content(body("温暖结局", 1)))
                .andExpect(status().isOk());
        mvc.perform(get("/works/{id}/requirements", workId))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].workId").value(workId))
                .andExpect(jsonPath("$[0].key").value("ending"))
                .andExpect(jsonPath("$[0].value").value("温暖结局"))
                .andExpect(jsonPath("$[0].sourceConversationId").value(conversationId))
                .andExpect(jsonPath("$[0].sourceMessageIndex").value(1));
    }

    @Test
    void readsChangesInVersionOrderAndSkipsConfirmingTheSameValueAgain() throws Exception {
        String root = "/works/" + workId + "/requirements/ending";
        mvc.perform(put(root).contentType(MediaType.APPLICATION_JSON).content(body("悲剧", 0)))
                .andExpect(status().isOk());
        conversations.addUserMessage(workId, conversationId, "再确认一次悲剧");
        mvc.perform(put(root).contentType(MediaType.APPLICATION_JSON).content(body("悲剧", 1)))
                .andExpect(status().isOk());
        conversations.addUserMessage(workId, conversationId, "改成温暖结局");
        mvc.perform(put(root).contentType(MediaType.APPLICATION_JSON).content(body("温暖", 2)))
                .andExpect(status().isOk());
        mvc.perform(get(root + "/history"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].version").value(3)).andExpect(jsonPath("$[0].previousValue").value("悲剧"))
                .andExpect(jsonPath("$[0].confirmation.text").value("改成温暖结局"))
                .andExpect(jsonPath("$[1].version").value(1));
        mvc.perform(get(root + "/history").param("throughVersion", "2").param("limit", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].version").value(1));
        conversations.addUserMessage(workId, conversationId, "确认恢复悲剧结局");
        mvc.perform(put(root).contentType(MediaType.APPLICATION_JSON).content(body("悲剧", 3)))
                .andExpect(status().isOk());
        mvc.perform(get(root + "/history"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].version").value(4)).andExpect(jsonPath("$[0].value").value("悲剧"))
                .andExpect(jsonPath("$[1].value").value("温暖"));
        mvc.perform(get("/works/{id}/requirements", workId)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].value").value("悲剧"));
    }

    @Test
    void rejectsIncompleteSourcesRatherThanDefaultingMissingIndexToZero() throws Exception {
        for (String json : new String[]{"{}", body("温暖", null),
                "{\"value\":\"温暖\",\"sourceMessageIndex\":0}",
                "{\"value\":\"温暖\",\"sourceConversationId\":\"   \",\"sourceMessageIndex\":0}"}) {
            mvc.perform(put("/works/{id}/requirements/ending", workId)
                            .contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/works/{id}/requirements", workId)).andExpect(content().json("[]"));
    }

    @Test
    void rejectsAssistantInvalidIndexAndBlankContentWithoutOverwritingConfirmedValue() throws Exception {
        mvc.perform(put("/works/{id}/requirements/ending", workId)
                .contentType(MediaType.APPLICATION_JSON).content(body("悲剧", 0))).andExpect(status().isOk());
        conversations.addAssistantMessage(workId, conversationId, 1, "考虑温暖结局？");
        for (String json : new String[]{body("温暖", 1), body("温暖", -1), body("温暖", 2), body("  ", 0)}) {
            mvc.perform(put("/works/{id}/requirements/ending", workId)
                    .contentType(MediaType.APPLICATION_JSON).content(json)).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/works/{id}/requirements", workId))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].value").value("悲剧"));
    }

    @Test
    void rejectsCrossWorkSourceAndDistinguishesMissingWorkFromEmptyRequirements() throws Exception {
        String other = works.create("另一部作品").id();
        mvc.perform(put("/works/{id}/requirements/ending", other)
                .contentType(MediaType.APPLICATION_JSON).content(body("温暖", 0))).andExpect(status().isForbidden());
        mvc.perform(get("/works/{id}/requirements", other)).andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(get("/works/missing/requirements")).andExpect(status().isNotFound());
        mvc.perform(put("/works/{id}/requirements/ending", workId).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("value", "温暖", "sourceConversationId", "missing", "sourceMessageIndex", 0))))
                .andExpect(status().isNotFound());
    }

    private String body(String value, Integer index) {
        Map<String, Object> request = new HashMap<>();
        request.put("value", value);
        request.put("sourceConversationId", conversationId);
        request.put("sourceMessageIndex", index);
        return mapper.writeValueAsString(request);
    }
}
