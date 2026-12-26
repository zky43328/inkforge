package com.shinianjava.application.outline;

import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.DeepSeekClient;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OutlineRoutingConfigurationTest {
    private final WorkService works = new WorkService();
    private final WorkConversationService conversations = new WorkConversationService(works);
    private final WorkRequirementService requirements = new WorkRequirementService(conversations, works);
    private final FakeClient client = new FakeClient();

    @Test
    void disabledV2DoesNotCallModelAndKeepsConservativeLegacyBaseline() throws Exception {
        runner().withPropertyValues("deepseek.outline-intent.enabled=false", "deepseek.outline-intent.schema-version=v2")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    var work = works.create("关闭真实模型");
                    var versions = context.getBean(OutlineVersionService.class);
                    versions.createPending(work.id(), "大纲", 0);
                    var result = context.getBean(OutlineReviewService.class)
                            .review(work.id(), "大纲", "采用当前大纲", null, 0);
                    assertEquals("ASK_CONFIRMATION", result.decision().action().name());
                    assertNull(result.understanding());
                    assertEquals(0, client.calls);
                });
    }

    @Test
    void existingEnabledFlagDefaultsToV1UntilV2IsExplicitlySelected() throws Exception {
        client.answer = "{\"intent\":\"ADOPT\",\"confidence\":0.95,\"evidence\":\"采用当前大纲\",\"revisionRequest\":\"\"}";
        runner().withPropertyValues("deepseek.outline-intent.enabled=true").run(context -> {
            assertNull(context.getStartupFailure());
            var work = works.create("默认仍为V1");
            context.getBean(OutlineVersionService.class).createPending(work.id(), "大纲", 0);
            var result = context.getBean(OutlineReviewService.class)
                    .review(work.id(), "大纲", "采用当前大纲", null, 0);
            assertNotNull(result.changedVersion());
            assertNull(result.understanding());
            assertEquals(1, client.calls);
        });
    }

    @Test
    void explicitV2SelectsNewInterpreterWithoutLegacyKeywordVeto() throws Exception {
        client.answer = """
                {"schemaVersion":"outline-routing-v2","status":"UNDERSTOOD",
                 "intents":[{"type":"ACCEPT_OUTLINE","targetRef":"outline:1",
                  "evidence":[{"messageRef":"user:current","quote":"不用修改，直接采用"}]}],
                 "relation":"SINGLE","revisionRequest":null,"ambiguityCode":null,"confidence":0.95}
                """;
        runner().withPropertyValues("deepseek.outline-intent.enabled=true", "deepseek.outline-intent.schema-version=v2")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    var work = works.create("显式V2");
                    context.getBean(OutlineVersionService.class).createPending(work.id(), "大纲", 0);
                    var result = context.getBean(OutlineReviewService.class)
                            .review(work.id(), "大纲", "不用修改，直接采用", null, 0);
                    assertNotNull(result.understanding());
                    assertNotNull(result.changedVersion());
                    assertEquals(1, client.calls);
                });
    }

    @Test
    void unknownSchemaVersionFailsConfigurationInsteadOfSilentlyChoosingAnotherVersion() throws Exception {
        runner().withPropertyValues("deepseek.outline-intent.schema-version=v99").run(context -> {
            assertNotNull(context.getStartupFailure());
            assertEquals(0, client.calls);
        });
    }

    private ApplicationContextRunner runner() throws Exception {
        var store = new WritingSnapshotStore() {
            @Override public WritingSnapshot load() { return new WritingSnapshot(new StoryDate(Map.of(), Map.of()), Map.of()); }
            @Override public void save(WritingSnapshot snapshot) {}
        };
        var versions = new OutlineVersionService(works, new WritingSnapshotService(store));
        return new ApplicationContextRunner().withUserConfiguration(OutlineReviewConfiguration.class)
                .withBean(DeepSeekClient.class, () -> client)
                .withBean(OutlineVersionService.class, () -> versions)
                .withBean(WorkConversationService.class, () -> conversations)
                .withBean(WorkRequirementService.class, () -> requirements);
    }

    private static final class FakeClient extends DeepSeekClient {
        String answer;
        int calls;
        FakeClient() { super("fake", 1000); }
        @Override public String chat(String prompt, List<ChatMessage> messages) {
            calls++;
            return answer;
        }
    }
}
