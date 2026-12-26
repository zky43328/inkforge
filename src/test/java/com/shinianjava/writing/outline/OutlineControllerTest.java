package com.shinianjava.writing.outline;

import com.shinianjava.writing.snapshot.StoryDate;
import com.shinianjava.writing.snapshot.WritingSnapshot;
import com.shinianjava.writing.work.Work;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import com.shinianjava.writing.snapshot.WritingSnapshotStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class OutlineControllerTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private MemoryStore store;
    private WorkService workService;
    private MockMvc mvc;
    private Work work;

    @BeforeEach
    void setUp() throws Exception {
        store = new MemoryStore();
        workService = new WorkService();
        WritingSnapshotService snapshotService = new WritingSnapshotService(store);
        OutlineVersionService versionService =
                new OutlineVersionService(workService, snapshotService);
        mvc = MockMvcBuilders.standaloneSetup(new OutlineController(versionService)).build();
        work = workService.create("大纲接口测试灵感");
    }

    @Test
    void createsListsAndAcceptsOutlineThroughHttp() throws Exception {
        mvc.perform(get("/works/{workId}/outlines", work.id()))
                .andExpect(status().isOk()).andExpect(content().json("[]"));
        mvc.perform(get("/works/{workId}/outlines/current", work.id()))
                .andExpect(status().isNotFound());

        mvc.perform(post("/works/{workId}/outlines", work.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("第一版大纲", 2)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"));

        mvc.perform(post("/works/{workId}/outlines/{version}/accept", work.id(), 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));
        mvc.perform(get("/works/{workId}/outlines/current", work.id()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("第一版大纲"));
        mvc.perform(get("/works/{workId}/outlines", work.id()))
                .andExpect(jsonPath("$.length()").value(1));
        org.junit.jupiter.api.Assertions.assertEquals(
                OutlineVersionStatus.ACCEPTED,
                store.snapshot.outlines().get(work.id()).get(0).status());
    }

    @Test
    void rejectsInvalidCreateRequestsWithoutCreatingDraft() throws Exception {
        for (String request : new String[]{"{}", "{\"content\":\"大纲\"}",
                "{\"content\":\"  \",\"sourceMessageIndex\":0}",
                "{\"content\":\"大纲\",\"sourceMessageIndex\":-1}"}) {
            mvc.perform(post("/works/{workId}/outlines", work.id())
                            .contentType(MediaType.APPLICATION_JSON).content(request))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/works/{workId}/outlines", work.id()))
                .andExpect(content().json("[]"));
    }

    @Test
    void protectsWorkAndVersionBoundaries() throws Exception {
        mvc.perform(get("/works/missing/outlines"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/works/missing/outlines")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("大纲", 0)))
                .andExpect(status().isNotFound());
        mvc.perform(post("/works/{workId}/outlines/{version}/accept", work.id(), 1))
                .andExpect(status().isNotFound());

        mvc.perform(post("/works/{workId}/outlines", work.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("第一版", 0)))
                .andExpect(status().isCreated());
        mvc.perform(post("/works/{workId}/outlines", work.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("第二版", 1)))
                .andExpect(status().isCreated());
        mvc.perform(post("/works/{workId}/outlines/{version}/accept", work.id(), 1))
                .andExpect(status().isConflict());
        mvc.perform(get("/works/{workId}/outlines", work.id()))
                .andExpect(jsonPath("$[0].status").value("PENDING_REVIEW"));
    }

    private String body(String content, int sourceMessageIndex) throws Exception {
        return mapper.writeValueAsString(Map.of(
                "content", content,
                "sourceMessageIndex", sourceMessageIndex));
    }

    private static final class MemoryStore implements WritingSnapshotStore {
        private WritingSnapshot snapshot = new WritingSnapshot(
                new StoryDate(Map.of(), Map.of()), Map.of());

        @Override
        public WritingSnapshot load() {
            return snapshot;
        }

        @Override
        public void save(WritingSnapshot snapshot) {
            this.snapshot = snapshot;
        }
    }
}
