package com.shinianjava.persistence;

import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.agent.harness.*;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.agent.routing.studio.StudioIntentInterpreter;
import com.shinianjava.application.chapter.ChapterModel;
import com.shinianjava.application.chapter.ChatChapterModel;
import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.application.memory.ChapterNoteService;
import com.shinianjava.application.studio.*;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCompletion;
import com.shinianjava.llm.toolcalling.*;
import com.shinianjava.memory.chapter.ChapterMemoryStore;
import com.shinianjava.memory.chapter.ChapterNote;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "SHINIAN_DB_URL", matches = ".*/shinian_s02_test_chapter_note(?:[?].*)?")
class MySqlChapterNoteDialogueTest {
    private static final String UPDATE = "林岚对许照说：援军改道，三天内到不了。";
    private static final String NOTE = "第二章林岚告诉许照援军已经改道，三天内到不了。这是林岚提供的消息，正文未证实援军实际何时抵达。";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicInteger extractions = new AtomicInteger();
    private static final AtomicInteger dialogueCalls = new AtomicInteger();
    private static final AtomicReference<Runnable> duringGeneration = new AtomicReference<>(() -> {});
    @TempDir Path dir;

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixed {
        @Bean @Primary ModelClient noteClient() throws Exception {
            var model = mock(ModelClient.class, invocation -> { throw new AssertionError("Unexpected real model operation"); });
            doReturn(true).when(model).supportsToolCalling();
            doReturn("chapter-note-fixture").when(model).modelName();
            doReturn(23000L).when(model).requestTimeoutMillis();
            doAnswer(call -> {
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                extractions.incrementAndGet();
                List<ChatMessage> messages = call.getArgument(1);
                var catalog = JSON.readTree(messages.get(0).content());
                String id = catalog.get(1).get("id").asText();
                assertEquals(UPDATE, catalog.get(1).get("text").asText());
                return new ModelCompletion(JSON.writeValueAsString(Map.of("note", NOTE, "evidenceIds", List.of(id))), "stop", false);
            }).when(model).completeJson(eq(BuiltinPrompt.CHAPTER_NOTE.text()), anyList(), eq(2048));
            doAnswer(call -> {
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                List<ChatMessage> sent = call.getArgument(1);
                var payload = JSON.readTree(sent.get(0).content());
                assertEquals("COMPACT", payload.path("historyMode").asText());
                assertEquals(ChapterDigest.PROTOCOL, payload.at("/earlierChapterSummaries/0/protocol").asText());
                assertEquals(ChapterNote.PROTOCOL, payload.at("/earlierChapterSummaries/1/protocol").asText());
                assertEquals(NOTE, payload.at("/earlierChapterSummaries/1/note").asText());
                assertEquals("守城人手已到位。", payload.at("/preceding/0/content").asText());
                duringGeneration.get().run();
                return new ModelCompletion("{\"title\":\"第四章\",\"content\":\"许照重新安排人手。\"}", "stop", false);
            }).when(model).completeJson(eq(BuiltinPrompt.CHAPTER_GENERATE.text()), anyList(), eq(8192));
            return model;
        }

        @Bean @Primary StudioIntentInterpreter noteRouter() {
            return input -> {
                String text = input.messages().get(input.messages().size() - 1).content();
                var route = (text.startsWith("采用") || text.startsWith("续写")) ? StudioIntentInterpreter.Route.CHAPTER : StudioIntentInterpreter.Route.CHAT;
                return new StudioIntentInterpreter.Decision(route, text, route == StudioIntentInterpreter.Route.CHAT ? "讨论" : null);
            };
        }

        @Bean @Primary ChapterModel chapterFixture(ChatChapterModel generator) {
            var model = adoptionModel();
            when(model.generate(any(), any(), anyList(), nullable(Version.class), anyInt())).thenAnswer(call ->
                    generator.generate(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3), call.getArgument(4)));
            return model;
        }

        ChapterModel adoptionModel() {
            var model = mock(ChapterModel.class);
            when(model.interpret(any())).thenAnswer(call -> {
                ChapterModel.Input input = call.getArgument(0);
                String text = input.messages().get(input.messages().size() - 1).content();
                if (text.startsWith("续写")) return new ChapterModel.Decision(ChapterModel.Action.GENERATE, text, null, false, false, false, null);
                return new ChapterModel.Decision(ChapterModel.Action.ADOPT, text, null, true, false, false, null);
            });
            return model;
        }

        @Bean @Primary DialogueAgent noteDialogue(List<DialogueTool> tools, ModelClient model) {
            ToolCallingModel replay = new ToolCallingModel() {
                public String modelName() { return "chapter-note-fixture"; }
                public String toolProtocol() { return "fixture-tools"; }
                public ToolModelCompletion completeWithTools(String prompt, List<ToolMessage> messages,
                                                            List<ToolDefinition> definitions, int tokens, long deadline) {
                    assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                    assertTrue(prompt.contains("read_chapter_note"));
                    int round = dialogueCalls.getAndIncrement();
                    if (round < 3) assertTrue(definitions.stream().anyMatch(d -> "read_chapter_note".equals(d.name())));
                    return switch (round) {
                        case 0 -> call("note", "read_chapter_note", "{\"position\":2}");
                        case 1 -> {
                            var result = JSON.readTree(messages.get(messages.size() - 1).content());
                            assertEquals(ChapterNote.PROTOCOL, result.get("protocol").asText());
                            assertEquals(NOTE, result.at("/note/note").asText());
                            var evidence = result.at("/note/evidence/0");
                            int start = evidence.get("start").asInt();
                            yield call("source", "read_chapter_source", JSON.writeValueAsString(Map.of(
                                    "chapterId", result.get("chapterId").asText(), "version", result.get("version").asInt(),
                                    "start", start, "length", evidence.get("end").asInt() - start)));
                        }
                        case 2 -> {
                            var result = JSON.readTree(messages.get(messages.size() - 1).content());
                            assertEquals("CURRENT_ADOPTED", result.get("sourceState").asText());
                            assertEquals(2, result.get("position").asInt());
                            assertEquals(1, result.get("version").asInt());
                            assertEquals(UPDATE, result.get("content").asText());
                            assertFalse(result.path("hasMore").asBoolean());
                            yield call("source-again", "read_chapter_source", JSON.writeValueAsString(Map.of(
                                    "chapterId", result.path("chapterId").asText(), "version", 1,
                                    "start", result.path("start").asInt(), "length", 400)));
                        }
                        case 3 -> {
                            assertTrue(definitions.isEmpty());
                            assertTrue(prompt.contains(ToolLoop.FINAL_ANSWER_INSTRUCTION));
                            var duplicate = JSON.readTree(messages.get(messages.size() - 1).content());
                            assertEquals("ALREADY_READ", duplicate.path("status").asText());
                            assertTrue(duplicate.path("message").asText().contains("此前的工具结果"));
                            assertTrue(messages.stream().anyMatch(m -> "source".equals(m.toolCallId()) && m.content().contains(UPDATE)));
                            yield new ToolModelCompletion(ToolMessage.assistant(NOTE + " 来源是第二章 v1 原文。"), "stop");
                        }
                        default -> throw new AssertionError("Unexpected dialogue call");
                    };
                }
            };
            return new DialogueAgent(new ToolLoop(replay, new ToolLoop.Limits(4, 3, 2, 4096, 30000, 4096),
                    System::nanoTime), model, tools);
        }

        private static ToolModelCompletion call(String id, String name, String args) {
            return new ToolModelCompletion(ToolMessage.assistant(null, List.of(new ToolCall(id, "function", name, args))), "tool_calls");
        }
    }

    private ConfigurableApplicationContext open() {
        return new SpringApplicationBuilder(ShinianJavaApplication.class, Fixed.class)
                .web(WebApplicationType.NONE).profiles("mysql").run("--spring.main.banner-mode=off",
                        "--logging.level.root=WARN", "--agent.memory.chapter-note.enabled=true",
                        "--agent.memory.chapter.enabled=true", "--agent.cases.enabled=false", "--agent.chapter.max-input-bytes=12000",
                        "--storage.snapshot-file=" + dir.resolve("unused.json"));
    }

    @Test
    void adoptionSavesIndependentNoteAndWorkbenchFindsOriginalAcrossRestart() {
        extractions.set(0);
        dialogueCalls.set(0);
        var fixture = new MySqlChapterMemoryTest();
        MySqlChapterMemoryTest.Space space;
        ChapterNoteService.View saved;
        StudioTurnResult result;
        StudioTurnRequest question;
        Object oldBefore;
        try (var app = open()) {
            space = fixture.prepare(app);
            var first = fixture.adopt(app, space, null);
            var store = app.getBean(ChapterStore.class);
            var basis = new Basis(1, 0, 1, List.of(new Ref(first.chapterId(), first.version())));
            var second = store.append(space.work(), store.read(space.work()), null, space.chat(), 0,
                    "GENERATE", "报信", "许照等着援军。" + UPDATE, basis, null, null, List.of());
            var notes = app.getBean(ChapterNoteService.class);
            assertEquals("NOT_FOUND", notes.inspect(space.work(), 2).state());
            var studio = app.getBean(StudioDialogueService.class);
            var chats = app.getBean(WorkConversationService.class);
            var adoption = new StudioTurnRequest("note-adopt", "采用第二章", chats.getMessages(space.work(), space.chat()).size(), 1,
                    new Display(second.chapterId(), second.version(), store.read(space.work()).revision()));
            var adopted = studio.turn(space.work(), space.chat(), adoption);
            assertNull(adopted.error());
            assertEquals("COMPLETED", adopted.outcome());
            saved = notes.inspect(space.work(), 2);
            assertEquals("SUCCEEDED", saved.state());
            assertEquals(NOTE, saved.note().note());
            assertEquals("NOT_EXTRACTED", notes.inspect(space.work(), 1).state());
            assertEquals("NOT_STARTED", notes.retry(space.work(), second.chapterId(), 1, "already-succeeded"));
            assertEquals(adopted, studio.turn(space.work(), space.chat(), adoption));
            assertEquals(1, extractions.get());
            oldBefore = app.getBean(ChapterMemoryStore.class).list(space.work());
            question = new StudioTurnRequest("note-ask", "回查第二章，谁把援军改道的消息告诉了谁？这消息得到证实了吗？请定位原文。",
                    chats.getMessages(space.work(), space.chat()).size(), 1);
            result = studio.turn(space.work(), space.chat(), question);
            assertNull(result.error());
            assertEquals("COMPLETED", result.outcome());
            assertEquals(2, result.dialogueTrace().toolSuccesses());
            assertEquals(4, result.dialogueTrace().modelCalls());
            assertEquals("FINAL_ANSWER_AFTER_REPEATED_READ", result.dialogueTrace().stopReason());
            assertEquals(NOTE + " 来源是第二章 v1 原文。", result.messages().get(result.messages().size() - 1).content());
            assertEquals(saved, notes.inspect(space.work(), 2));
            assertEquals(oldBefore, app.getBean(ChapterMemoryStore.class).list(space.work()));
        }
        try (var app = open()) {
            assertEquals(saved, app.getBean(ChapterNoteService.class).inspect(space.work(), 2));
            assertEquals(result, app.getBean(StudioDialogueService.class).turn(space.work(), space.chat(), question));
        }
        assertEquals(1, extractions.get());
        assertEquals(4, dialogueCalls.get());
    }
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void continuationPersistsMixedSourcesOrRejectsChangedNote(boolean changeDuringGeneration) {
        duringGeneration.set(() -> {});
        var fixture = new MySqlChapterMemoryTest();
        try (var app = open()) {
            var space = fixture.prepare(app);
            var store = app.getBean(ChapterStore.class);
            var first = fixture.adopt(app, space, null);
            var oldStore = app.getBean(ChapterMemoryStore.class);
            app.getBean(WorkCommitBoundary.class).inWork(space.work(), () -> {
                var pending = oldStore.claim(space.work(), first.chapterId(), first.version(), "seed-summary", false);
                oldStore.finish(pending, "SUCCEEDED", MySqlChapterMemoryTest.digest(first), null);
                return null;
            });
            var preceding = List.of(new Ref(first.chapterId(), 1));
            var second = store.append(space.work(), store.read(space.work()), null, space.chat(), 0, "GENERATE", "报信",
                    "许照等着援军。" + UPDATE + "守".repeat(6000), new Basis(1, 0, 1, preceding), null, null, List.of());
            var studio = app.getBean(StudioDialogueService.class);
            var chats = app.getBean(WorkConversationService.class);
            var adopt = new StudioTurnRequest("adopt-second", "采用第二章", chats.getMessages(space.work(), space.chat()).size(), 1,
                    new Display(second.chapterId(), 1, store.read(space.work()).revision()));
            assertNull(studio.turn(space.work(), space.chat(), adopt).error());
            var refs = List.of(new Ref(first.chapterId(), 1), new Ref(second.chapterId(), 1));
            var third = store.append(space.work(), store.read(space.work()), null, space.chat(), 0, "GENERATE", "布防",
                    "守城人手已到位。", new Basis(1, 0, 1, refs), null, null, List.of());
            store.adopt(space.work(), store.read(space.work()), third.chapterId(), 1);

            if (changeDuringGeneration) {
                var jdbc = new org.springframework.jdbc.core.JdbcTemplate(app.getBean(javax.sql.DataSource.class));
                duringGeneration.set(() -> assertEquals(1, jdbc.update("""
                        UPDATE chapter_memory_tasks SET state='STALE'
                        WHERE work_id=? AND chapter_id=? AND version=1 AND protocol=?
                        """, space.work(), second.chapterId(), ChapterNote.PROTOCOL)));
            }
            var generate = new StudioTurnRequest("continue-fourth", "续写第四章", chats.getMessages(space.work(), space.chat()).size(), 1,
                    new Display(null, null, store.read(space.work()).revision()));
            var result = studio.turn(space.work(), space.chat(), generate);
            var library = store.read(space.work());
            if (changeDuringGeneration) {
                assertNotNull(result.error());
                assertEquals("BASIS_CHANGED", result.error().code());
                assertEquals(3, library.chapters().size());
            } else {
                assertNull(result.error());
                var pending = library.chapters().get(3).target();
                assertEquals(List.of(
                        new HistorySource(refs.get(0), ChapterDigest.hash(first), "SUMMARY", ChapterDigest.PROTOCOL),
                        new HistorySource(refs.get(1), ChapterDigest.hash(second), "NOTE", ChapterNote.PROTOCOL),
                        new HistorySource(new Ref(third.chapterId(), 1), ChapterDigest.hash(third), "FULL_TEXT", null)
                ), pending.model().history().sources());
            }
        } finally {
            duringGeneration.set(() -> {});
        }
    }
}
