package com.shinianjava.llm;

import com.shinianjava.conversation.model.ChatMessage;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

/** The shared transport refactor must retain the legacy text interface's result contract. */
class DeepSeekCompletionCompatibilityTest {
    @ParameterizedTest @ValueSource(strings = {"stop", "length"})
    void legacyTextAndCompleteGenerationUseSameBodyWithDifferentCompletionRequirements(String reason) throws Exception {
        var client = new DeepSeekClient("offline", 1000) {
            @Override protected String requestCompletion(String prompt, List<ChatMessage> messages) {
                return """
                        {"id":"offline","choices":[{"index":0,"finish_reason":"%s",
                         "message":{"role":"assistant","content":"原有文本接口结果"}}]}
                        """.formatted(reason);
            }
        };
        assertEquals("原有文本接口结果", client.chat("任务", List.of()));
        var result = client.complete("任务", List.of());
        if (reason.equals("stop")) assertEquals("原有文本接口结果", result.requireCompleteText());
        else assertThrows(ModelCallException.class, result::requireCompleteText);
    }
}
