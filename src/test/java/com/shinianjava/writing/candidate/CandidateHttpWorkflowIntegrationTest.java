package com.shinianjava.writing.candidate;

import com.shinianjava.common.web.GlobalExceptionHandler;
import com.shinianjava.writing.story.StoryController;
import com.shinianjava.writing.snapshot.WritingSnapshot;
import com.shinianjava.writing.story.StoryService;
import com.shinianjava.writing.snapshot.FileWritingSnapshotStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class CandidateHttpWorkflowIntegrationTest {

    private static final Path SNAPSHOT_FILE;

    static {
        try {
            SNAPSHOT_FILE = Files.createTempDirectory("shinian-candidate-http-")
                    .resolve("writing-snapshot.json");
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    @DynamicPropertySource
    static void snapshotPath(DynamicPropertyRegistry registry) {
        registry.add("storage.snapshot-file", SNAPSHOT_FILE::toString);
    }

    @Autowired
    private StoryService storyService;

    @Autowired
    private CandidateService candidateService;

    private final ObjectMapper mapper = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(
                        new StoryController(storyService),
                        new CandidateController(candidateService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void candidateHttpWorkflowPersistsStatesAndRejectsStaleOperations() throws Exception {
        String storyId = text(mvc.perform(post("/stories")
                .contentType(MediaType.APPLICATION_JSON)
                .content(json("title", "HTTP 测试作品", "content", "初始正文")))
                .andExpect(status().isCreated())
                .andReturn(), "id");

        String acceptedId = createCandidate(storyId, "接受标题", "接受后的正文");
        mvc.perform(post("/candidates/{id}/accept", acceptedId))
                .andExpect(status().isOk());

        String rejectedId = createCandidate(storyId, "拒绝标题", "拒绝正文");
        mvc.perform(post("/candidates/{id}/reject", rejectedId))
                .andExpect(status().isOk());

        String staleId = createCandidate(storyId, "旧候选标题", "旧候选正文");
        mvc.perform(put("/stories/{id}", storyId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("title", "作者更新标题", "content", "作者更新正文")))
                .andExpect(status().isOk());
        mvc.perform(post("/candidates/{id}/accept", staleId))
                .andExpect(status().isConflict());

        String mergeSourceId = createCandidate(storyId, "待合并标题", "待合并正文");
        String mergedId = text(mvc.perform(post("/candidates/{id}/merge", mergeSourceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mergedCandidate(3, "合并后标题", "合并后正文")))
                .andExpect(status().isCreated())
                .andReturn(), "id");

        mvc.perform(post("/candidates/{id}/merge", mergeSourceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mergedCandidate(2, "过期合并标题", "过期合并正文")))
                .andExpect(status().isConflict());

        WritingSnapshot persisted = new FileWritingSnapshotStore(SNAPSHOT_FILE.toString()).load();
        assertEquals("作者更新正文", persisted.storyDate().stories().get(storyId).content());
        assertEquals(3, persisted.storyDate().versions().get(storyId).size());
        assertEquals(CandidateStatus.ACCEPTED, persisted.candidates().get(acceptedId).status());
        assertEquals(CandidateStatus.REJECTED, persisted.candidates().get(rejectedId).status());
        assertEquals(CandidateStatus.PENDING, persisted.candidates().get(staleId).status());
        assertEquals(CandidateStatus.PENDING, persisted.candidates().get(mergeSourceId).status());
        assertEquals(CandidateStatus.PENDING, persisted.candidates().get(mergedId).status());
        assertTrue(Files.exists(SNAPSHOT_FILE));
    }

    private String createCandidate(String storyId, String title, String content) throws Exception {
        return text(mvc.perform(post("/stories/{storyId}/candidates", storyId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("title", title, "content", content)))
                .andExpect(status().isCreated())
                .andReturn(), "id");
    }

    private String text(MvcResult result, String field) throws Exception {
        JsonNode node = mapper.readTree(result.getResponse().getContentAsString()).get(field);
        return node.asText();
    }

    private String json(String titleKey, String title, String contentKey, String content)
            throws Exception {
        return mapper.writeValueAsString(java.util.Map.of(
                titleKey, title,
                contentKey, content));
    }

    private String mergedCandidate(int expectedVersion, String title, String content)
            throws Exception {
        return mapper.writeValueAsString(java.util.Map.of(
                "expectedVersion", expectedVersion,
                "title", title,
                "content", content));
    }
}
