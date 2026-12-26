package com.shinianjava.application.publication;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.junit.jupiter.api.Assertions.*;

class WritingContextHttpTest {
    final WritingContextTest fixture;
    WritingContextHttpTest() throws Exception { fixture = new WritingContextTest(); }
    @Test void previewIsReadOnlyNoStoreAndHasCompleteExactInputs() throws Exception {
        fixture.adopt(); fixture.select("zhihu_yanxuan_female", 0);
        int saves = fixture.store.saves;
        var mvc = MockMvcBuilders.standaloneSetup(new WritingContextController(fixture.contexts)).build();
        mvc.perform(get(path())).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.stage").value("PREPARED"))
                .andExpect(jsonPath("$.outline.version").value(1))
                .andExpect(jsonPath("$.skill.skillId").value("zhihu-yanxuan-female"))
                .andExpect(jsonPath("$.skill.resources.length()").value(2))
                .andExpect(jsonPath("$.skill.instructions").isNotEmpty());
        assertEquals(saves, fixture.store.saves);
        assertTrue(fixture.conversations.getMessages(fixture.work, fixture.conversation).isEmpty());
    }
    @Test void unpreparedAndForeignAccessUseExplicitErrorsWithoutPreviewContent() throws Exception {
        var mvc = MockMvcBuilders.standaloneSetup(new WritingContextController(fixture.contexts)).build();
        mvc.perform(get(path())).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("OUTLINE_REQUIRED"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.skill").doesNotExist());
        fixture.adopt();
        mvc.perform(get(path())).andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("PLATFORM_REQUIRED"));
        String other = fixture.works.create("其他").id();
        mvc.perform(get(path().replace(fixture.work, other))).andExpect(status().isForbidden());
        mvc.perform(get(path().replace(fixture.work, "missing"))).andExpect(status().isNotFound());
    }
    String path() { return "/works/" + fixture.work + "/conversations/" + fixture.conversation + "/writing-context"; }
}
