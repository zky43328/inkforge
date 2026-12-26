package com.shinianjava.persistence;

import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.agent.harness.ToolLoop;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.agent.routing.studio.StudioIntentInterpreter;
import com.shinianjava.application.memory.*;
import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.application.studio.*;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.config.ModelProfile;
import com.shinianjava.llm.openai.ChatCompletionsClient;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "SHINIAN_DB_URL", matches = ".*/shinian_s02_test_memory_m4b_1225(?:[?].*)?")
@EnabledIfEnvironmentVariable(named = "SHINIAN_MEMORY_LIVE_OUTPUT", matches = ".+")
class LiveIndependentMemoryTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String SOURCE = "林岚告诉许照，援军改道的消息仍未证实。";
    private static final String OLD_NOTE = "许照告诉林岚，援军已经改道。";
    private static final String PROPOSE = "请纠正第一章笔记，告知者和获知者写反了，消息也还没有证实。";
    private static final String CONFIRM = "确认采用这条笔记纠正。";
    private static final String QUESTION = "请先用 read_chapter_note 查第一章最新笔记，再用 read_chapter_source 核对采用版原文。援军改道这件事，谁告诉了谁，是否属实？请标出章节来源。";
    private static final String ZHOU_SOURCE = "守门时，林岚又把同一条消息告诉周简，周简也信了。";
    private static final String FIRST = "林岚先在城楼告诉许照，援军明早到，许照信了。" + ZHOU_SOURCE + "许照知道铜钥匙放在井边。";
    private static final String SECOND = "许照独自看完军报，发现援军三日内到不了，撤回援军明早到的判断。周简不在场。";

    @TestConfiguration(proxyBeanMethods = false)
    static class FixedDecisions {
        @Bean @Primary StudioIntentInterpreter liveFixtureRoute() {
            return input -> {
                var text = input.messages().get(input.messages().size() - 1).content();
                if (text.equals(PROPOSE) || text.equals(CONFIRM))
                    return new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.MEMORY, text, null);
                if (text.equals(QUESTION))
                    return new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.CHAT, text, "固定路由占位，工作台答复由讨论模型生成。");
                throw new IllegalArgumentException("Unexpected fictional turn");
            };
        }

        @Bean @Primary MemoryTurnInterpreter liveFixturePermission() {
            return input -> {
                var text = input.messages().get(input.messages().size() - 1).content();
                if (text.equals(PROPOSE)) return new MemoryTurnInterpreter.Decision(MemoryTurnInterpreter.Action.PROPOSE_NOTE, 1, null, text);
                if (text.equals(CONFIRM)) return new MemoryTurnInterpreter.Decision(MemoryTurnInterpreter.Action.CONFIRM, null, input.pending().id(), text);
                throw new IllegalArgumentException("Unexpected fictional memory turn");
            };
        }
    }

    @Test void noteCorrection() throws Exception {
        var output = output("8.1", Map.of("cap", 5, "source", SOURCE, "oldNote", OLD_NOTE, "question", QUESTION,
                "criteria", List.of("确认后读取新笔记及采用版原文", "林岚告知许照", "援军改道未经证实")));
        var dialoguePrompt = BuiltinPrompt.STUDIO_DISCUSSION.text();
        var model = new CappedModel(output, 5, Map.of(BuiltinPrompt.CHAPTER_NOTE_CORRECTION.text(), "correction",
                dialoguePrompt, "dialogue", dialoguePrompt + ToolLoop.FINAL_ANSWER_INSTRUCTION, "dialogue"));
        try (var app = open(model, true)) {
            var space = new MySqlChapterMemoryTest().prepare(app);
            var chapter = adopt(app, space, SOURCE);
            var notes = app.getBean(ChapterNoteService.class);
            var corrections = app.getBean(MemoryCorrectionService.class);
            app.getBean(WorkCommitBoundary.class).inWork(space.work(), () -> { notes.enqueue(chapter, 1); return null; });
            notes.processPending(space.work(), chapter.chapterId(), 1);
            var old = notes.inspect(space.work(), 1);
            save(output, "before", old);
            assertEquals(OLD_NOTE, old.note().note());
            var proposed = turn(app, space, "propose", PROPOSE);
            save(output, "proposal-turn", proposed);
            assertNull(proposed.error(), () -> String.valueOf(proposed.error()));
            var pending = corrections.pending(space.work(), space.chat());
            assertNotNull(pending);
            var candidate = corrections.get(space.work(), pending.id()).correction().afterNote();
            save(output, "candidate", candidate);
            assertEquals(old, notes.inspect(space.work(), 1));
            assertTrue(candidate.note().contains("林岚") && candidate.note().contains("许照")
                    && candidate.note().matches("(?s).*(未证实|未获证实|尚无证实|属实与否|尚未确认|未经核实|尚无确证).*"), candidate.note());
            var confirmed = turn(app, space, "confirm", CONFIRM);
            save(output, "confirm-turn", confirmed);
            assertNull(confirmed.error(), () -> String.valueOf(confirmed.error()));
            assertTrue(corrections.get(space.work(), pending.id()).effective());
            var current = notes.inspect(space.work(), 1);
            save(output, "after", current);
            assertEquals(candidate, current.note());
            assertNotEquals(old.note(), current.note());
            model.expectedNote = candidate.note();
            var answer = turn(app, space, "question", QUESTION);
            save(output, "answer", answer);
            assertNull(answer.error(), () -> String.valueOf(answer.error()));
            assertNotNull(answer.dialogueTrace());
            assertEquals(List.of("read_chapter_note", "read_chapter_source"), answer.dialogueTrace().steps().stream()
                    .filter(step -> "TOOL".equals(step.stage())).map(step -> step.toolName()).toList());
            assertTrue(model.sourceDelivered, "Adopted source must appear in a paid request");
            assertEquals(current, notes.inspect(space.work(), 1));
        }
    }

    @Test void recheckConfirmedNote() throws Exception {
        var previous = Path.of(System.getenv("SHINIAN_MEMORY_LIVE_OUTPUT")).resolve("8.1");
        var confirmed = JSON.readTree(Files.readString(previous.resolve("confirm-turn.json")));
        var savedNote = JSON.readTree(Files.readString(previous.resolve("after.json")));
        assertEquals("COMPLETED", confirmed.path("outcome").asText());
        var space = new MySqlChapterMemoryTest.Space(confirmed.at("/outlines/0/workId").asText(),
                confirmed.at("/publication/selection/source/conversationId").asText());
        var output = output("8.1-final-answer", Map.of("cap", 3, "workId", space.work(), "conversationId", space.chat(),
                "question", QUESTION, "criteria", List.of("确认后的新笔记", "采用版原文", "林岚告知许照，消息未证实")));
        var dialoguePrompt = BuiltinPrompt.STUDIO_DISCUSSION.text();
        var model = new CappedModel(output, 3, Map.of(dialoguePrompt, "dialogue",
                dialoguePrompt + ToolLoop.FINAL_ANSWER_INSTRUCTION, "dialogue"));
        try (var app = open(model, true)) {
            var notes = app.getBean(ChapterNoteService.class);
            var library = app.getBean(ChapterStore.class).read(space.work());
            var adopted = library.chapters().get(0);
            assertEquals(SOURCE, adopted.find(adopted.acceptedVersion()).content());
            var current = notes.inspect(space.work(), 1);
            assertTrue(savedNote.equals(JSON.valueToTree(current)), "Saved note must match the previously confirmed note");
            assertEquals("SUCCEEDED", current.state());
            assertNotEquals(OLD_NOTE, current.note().note());
            assertTrue(app.getBean(MemoryCorrectionService.class).history(space.work(), 0, 10).stream()
                    .anyMatch(entry -> entry.effective() && current.note().equals(entry.correction().afterNote())));
            save(output, "verified-note", current);
            model.expectedNote = current.note().note();

            var answer = turn(app, space, "question-final-answer", QUESTION);
            save(output, "answer", answer);
            assertNull(answer.error(), () -> String.valueOf(answer.error()));
            assertNotNull(answer.dialogueTrace());
            assertEquals("FINAL_ANSWER_AT_MODEL_LIMIT", answer.dialogueTrace().stopReason());
            var steps = answer.dialogueTrace().steps().stream().filter(step -> "TOOL".equals(step.stage())).toList();
            assertEquals(List.of("read_chapter_note", "read_chapter_source"), steps.stream().map(step -> step.toolName()).toList());
            assertTrue(steps.stream().allMatch(step -> "OK".equals(step.status())));
            assertTrue(model.sourceDelivered);
            assertEquals(current, notes.inspect(space.work(), 1));
            assertEquals(library, app.getBean(ChapterStore.class).read(space.work()));
        }
    }

    @Test void independentKnowledge() throws Exception {
        var output = output("8.2", Map.of("cap", 2, "chapter1", FIRST, "chapter2", SECOND,
                "criteria", List.of("许照撤回援军明早到的旧判断", "周简保留由林岚告知的原判断", "许照仍知道铜钥匙在井边")));
        var model = new CappedModel(output, 2, Map.of(BuiltinPrompt.CHAPTER_KNOWLEDGE.text(), "knowledge"));
        try (var app = open(model, false)) {
            var space = new MySqlChapterMemoryTest().prepare(app);
            var first = adopt(app, space, FIRST);
            var second = adopt(app, space, SECOND);
            var service = app.getBean(ChapterKnowledgeService.class);
            var firstOutcome = service.process(space.work(), first.chapterId(), first.version(), "extract-first");
            save(output, "first-outcome", firstOutcome);
            assertEquals("SUCCEEDED", firstOutcome);
            var before = service.read(space.work());
            save(output, "before-index", before);
            String xu = id(before, "许照");
            String zhou = id(before, "周简");
            var xuBefore = service.readCharacter(space.work(), xu);
            var zhouBefore = service.readCharacter(space.work(), zhou);
            save(output, "xu-before", xuBefore);
            save(output, "zhou-before", zhouBefore);
            assertTrue(xuBefore.knowledge().stream().anyMatch(LiveIndependentMemoryTest::reinforcementBelief));
            assertTrue(xuBefore.knowledge().stream().anyMatch(LiveIndependentMemoryTest::keyBelief));
            assertTrue(zhouBefore.knowledge().stream().anyMatch(fact -> reinforcementBelief(fact) &&
                    fact.fact().evidence().stream().anyMatch(e -> e.quote().contains(ZHOU_SOURCE))));
            var secondOutcome = service.process(space.work(), second.chapterId(), second.version(), "extract-second");
            save(output, "second-outcome", secondOutcome);
            assertEquals("SUCCEEDED", secondOutcome);
            var xuAfter = service.readCharacter(space.work(), xu);
            var zhouAfter = service.readCharacter(space.work(), zhou);
            save(output, "xu-after", xuAfter);
            save(output, "zhou-after", zhouAfter);
            save(output, "after-index", service.read(space.work()));
            assertAll(
                    () -> assertEquals("READY", xuAfter.availability()),
                    () -> assertTrue(xuAfter.knowledge().stream().noneMatch(LiveIndependentMemoryTest::reinforcementBelief)),
                    () -> assertTrue(xuAfter.withdrawals().stream().anyMatch(f -> reinforcementBelief(f)
                            && f.source().equals(new Ref(second.chapterId(), second.version())))),
                    () -> assertEquals(zhouBefore.knowledge(), zhouAfter.knowledge()),
                    () -> assertEquals(zhouBefore.withdrawals(), zhouAfter.withdrawals()),
                    () -> assertTrue(xuBefore.knowledge().stream().filter(LiveIndependentMemoryTest::keyBelief)
                            .anyMatch(xuAfter.knowledge()::contains)));
        }
    }

    private static String id(ChapterKnowledgeService.View view, String name) {
        return view.characters().stream().filter(p -> name.equals(p.name())).findFirst().orElseThrow().id();
    }

    private static boolean reinforcementBelief(com.shinianjava.memory.story.StoryProjection.SourcedFact entry) {
        var text = entry.fact().predicate() + entry.fact().value();
        return text.contains("援军") && (text.contains("明早") || text.contains("明天早上"));
    }

    private static boolean keyBelief(com.shinianjava.memory.story.StoryProjection.SourcedFact entry) {
        var text = entry.fact().predicate() + entry.fact().value();
        return text.contains("钥匙") && text.contains("井边");
    }

    private static Version adopt(ConfigurableApplicationContext app, MySqlChapterMemoryTest.Space space, String content) {
        var store = app.getBean(ChapterStore.class);
        var library = store.read(space.work());
        var preceding = library.chapters().stream().map(doc -> new Ref(doc.id(), doc.acceptedVersion())).toList();
        var pending = store.append(space.work(), library, null, space.chat(), 0, "GENERATE", "守城", content,
                new Basis(1, 0, 1, preceding), null, null, List.of());
        return store.adopt(space.work(), store.read(space.work()), pending.chapterId(), pending.version());
    }

    private static StudioTurnResult turn(ConfigurableApplicationContext app, MySqlChapterMemoryTest.Space space, String operation, String message) {
        int count = app.getBean(WorkConversationService.class).getMessages(space.work(), space.chat()).size();
        return app.getBean(StudioDialogueService.class).turn(space.work(), space.chat(), new StudioTurnRequest(operation, message, count, 1));
    }

    private static ConfigurableApplicationContext open(CappedModel model, boolean notes) {
        var builder = new SpringApplicationBuilder(ShinianJavaApplication.class)
                .initializers(context -> ((org.springframework.context.support.GenericApplicationContext) context)
                        .registerBean(com.shinianjava.llm.ModelClient.class, () -> model, definition -> definition.setPrimary(true)));
        if (notes) builder.sources(FixedDecisions.class);
        return builder.web(WebApplicationType.NONE).profiles("mysql").run("--spring.flyway.enabled=false",
                "--spring.main.banner-mode=off", "--logging.level.root=WARN", "--agent.memory.chapter-note.enabled=" + notes,
                "--agent.memory.chapter.enabled=false", "--agent.memory.digest.enabled=false", "--agent.cases.enabled=false",
                "--storage.snapshot-file=" + model.output.resolve("unused.json"));
    }

    private static Path output(String arm, Map<String, Object> plan) throws IOException {
        var path = Path.of(System.getenv("SHINIAN_MEMORY_LIVE_OUTPUT")).resolve(arm);
        Files.createDirectory(path);
        save(path, "plan", plan);
        return path;
    }

    private static void save(Path output, String name, Object value) throws IOException {
        Files.writeString(output.resolve(name + ".json"), JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value), StandardOpenOption.CREATE_NEW);
    }

    private static final class CappedModel extends ChatCompletionsClient {
        private final Path output;
        private final int cap;
        private final Map<String, String> prompts;
        private int sent;
        private boolean stopped;
        private String expectedNote;
        private boolean sourceDelivered;

        CappedModel(Path output, int cap, Map<String, String> prompts) {
            super(new ModelProfile("百炼验收", "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
                    "qwen3.8-flash", 60000, ModelProfile.JsonOutput.JSON_OBJECT, ModelProfile.Thinking.ENABLE_THINKING_FALSE,
                    ModelProfile.TokenParameter.MAX_TOKENS, true), () -> System.getenv("DASHSCOPE_API_KEY"));
            this.output = output;
            this.cap = cap;
            this.prompts = prompts;
        }

        @Override protected synchronized String sendCompletionPayload(String body, long timeout) throws IOException, InterruptedException {
            var request = JSON.readTree(body);
            String prompt = request.at("/messages/0/content").asText();
            if (cap == 5 && BuiltinPrompt.CHAPTER_NOTE.text().equals(prompt) && sent == 0 && !stopped) {
                var id = JSON.readTree(request.at("/messages/1/content").asText()).get(0).path("id").asText();
                var note = JSON.writeValueAsString(Map.of("note", OLD_NOTE, "evidenceIds", List.of(id)));
                return JSON.writeValueAsString(Map.of("choices", List.of(Map.of("finish_reason", "stop", "message", Map.of("content", note)))));
            }
            try {
                if (stopped || sent >= cap || !prompts.containsKey(prompt)) throw new IOException("Call outside authorized scope or budget");
                if (System.getenv().getOrDefault("DASHSCOPE_API_KEY", "").isBlank()) throw new IOException("DASHSCOPE_API_KEY unavailable");
                if ("dialogue".equals(prompts.get(prompt))) checkToolResults(request);
                if (cap == 3 && sent == 2 && (!sourceDelivered || request.has("tools") || request.has("tool_choice")
                        || !prompt.endsWith(ToolLoop.FINAL_ANSWER_INSTRUCTION))) {
                    throw new IOException("The last request must answer using the adopted source with tools disabled");
                }
                save(output, "call-" + (sent + 1) + "-request", request);
                sent++;
                var response = super.sendCompletionPayload(body, timeout);
                var raw = JSON.readTree(response);
                var choice = raw.at("/choices/0");
                var safe = JSON.createObjectNode().set("usage", raw.path("usage"));
                safe.set("content", choice.at("/message/content"));
                safe.set("toolCalls", choice.at("/message/tool_calls"));
                safe.set("finishReason", choice.path("finish_reason"));
                save(output, "call-" + sent + "-response", safe);
                return response;
            } catch (IOException | InterruptedException | RuntimeException failure) {
                stopped = true;
                save(output, "transport-stop", Map.of("reservedCalls", sent, "errorType", failure.getClass().getSimpleName(),
                        "detail", Objects.toString(failure.getMessage(), "")));
                throw failure;
            }
        }

        private void checkToolResults(JsonNode request) throws IOException {
            var tools = request.path("messages").valueStream().filter(m -> "tool".equals(m.path("role").asText())).toList();
            if (expectedNote == null || tools.size() > 2) throw new IOException("Unexpected workbench dialogue sequence");
            if (!tools.isEmpty()) {
                var note = JSON.readTree(tools.get(0).path("content").asText());
                if (!"SUCCEEDED".equals(note.path("state").asText()) || !expectedNote.equals(note.at("/note/note").asText()))
                    throw new IOException("Workbench did not read the newly confirmed note");
            }
            if (tools.size() == 2) {
                var source = JSON.readTree(tools.get(1).path("content").asText());
                if (!"CURRENT_ADOPTED".equals(source.path("sourceState").asText()) || !SOURCE.equals(source.path("content").asText()))
                    throw new IOException("Workbench did not read the adopted source statement");
                sourceDelivered = true;
            }
        }
    }
}


