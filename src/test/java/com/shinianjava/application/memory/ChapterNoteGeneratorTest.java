package com.shinianjava.application.memory;

import com.shinianjava.writing.chapter.ChapterModels.Basis;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ChapterNoteGeneratorTest {
    private final ChapterNoteGenerator generator = new ChapterNoteGenerator(null);
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void bindsExactSourceRangeAndRejectsAnIdFromAnotherVersion() {
        String text = "🌟许照等着。林岚对许照说：援军改道，三天内到不了。";
        var catalog = catalog(text, 1);
        var chosen = catalog.segments().get(1);
        String output = output("林岚把消息告诉许照。", List.of(chosen.id()));
        var saved = generator.parse(output, catalog).evidence().get(0);
        assertEquals(chosen.text(), text.substring(saved.start(), saved.end()));
        assertThrows(IllegalArgumentException.class, () -> generator.parse(output, catalog(text, 2)));
    }

    @Test
    void rejectsMissingRepeatedAndOutOfBudgetEvidenceOrText() {
        var catalog = catalog("城门完好。", 1);
        String id = catalog.segments().get(0).id();
        assertThrows(IllegalArgumentException.class, () -> generator.parse(output("城门完好", List.of()), catalog));
        assertThrows(IllegalArgumentException.class, () -> generator.parse(output("城门完好", List.of(id, id)), catalog));
        assertThrows(IllegalArgumentException.class, () -> generator.parse(output("城".repeat(1366), List.of(id)), catalog));
        assertThrows(IllegalArgumentException.class, () -> generator.parse("{\"note\":\"城门完好\"}", catalog));
        assertThrows(RuntimeException.class, () -> generator.parse(output("城门完好", List.of(id)) + "{}", catalog));
    }

    private String output(String note, List<String> ids) {
        return json.writeValueAsString(Map.of("note", note, "evidenceIds", ids));
    }

    private ChapterEvidenceCatalog catalog(String text, int version) {
        return new ChapterEvidenceCatalog(new Version("work", "chapter", version, "城门", text,
                "GENERATE", null, null, "chat", 0, new Basis(1, 0, 1, List.of()), null));
    }
}
