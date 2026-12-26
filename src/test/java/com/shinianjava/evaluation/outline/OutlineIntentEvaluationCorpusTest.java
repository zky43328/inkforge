package com.shinianjava.evaluation.outline;

import com.shinianjava.agent.routing.outline.model.OutlineAdoptionIntent;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 固定意图语料的结构检查。真实模型评测会复用同一资源，不在单元测试中产生付费调用。
 */
class OutlineIntentEvaluationCorpusTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void corpusHasUniqueCasesAndBalancedCoreCategories() throws IOException {
        List<Case> cases = loadCases();
        assertEquals(18, cases.size());

        Set<String> ids = cases.stream().map(Case::id).collect(Collectors.toSet());
        assertEquals(cases.size(), ids.size(), "案例 ID 必须唯一");

        Map<String, Long> counts = cases.stream().collect(Collectors.groupingBy(
                Case::category, Collectors.counting()));
        assertEquals(5L, counts.get("ADOPT"));
        assertEquals(6L, counts.get("REVISE"));
        assertEquals(7L, counts.get("UNCLEAR"));
    }

    @Test
    void everyCaseContainsContextMessageExpectedIntentAndNotes() throws IOException {
        for (Case item : loadCases()) {
            assertFalse(item.id().isBlank());
            assertFalse(item.currentOutline().isBlank());
            assertFalse(item.userMessage().isBlank());
            assertFalse(item.notes().isBlank());
            assertTrue(Set.of("ADOPT", "REVISE", "UNCLEAR").contains(item.category()));
            assertEquals(item.category(), item.expectedIntent());
            assertEquals(item.category(), OutlineAdoptionIntent.valueOf(item.expectedIntent()).name());
        }
    }

    private List<Case> loadCases() throws IOException {
        try (InputStream input = getClass().getResourceAsStream(
                "/outline-intent-evaluation.json")) {
            if (input == null) throw new IOException("评测语料资源不存在");
            return mapper.readValue(input, new TypeReference<>() {});
        }
    }

    private record Case(
            String id,
            String category,
            String currentOutline,
            String userMessage,
            String expectedIntent,
            String notes
    ) {
    }
}
