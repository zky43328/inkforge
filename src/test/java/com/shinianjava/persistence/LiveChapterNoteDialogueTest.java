package com.shinianjava.persistence;

import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.agent.routing.studio.DeepSeekStudioIntentInterpreter;
import com.shinianjava.agent.routing.studio.StudioIntentInterpreter;
import com.shinianjava.application.chapter.ChapterModel;
import com.shinianjava.application.memory.ChapterNoteService;
import com.shinianjava.application.studio.*;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Operator-run acceptance using a local, capped gateway and an isolated database. */
@EnabledIfEnvironmentVariable(named = "SHINIAN_DB_URL", matches = ".*/shinian_s02_test_chapter_note_live(?:[?].*)?")
@EnabledIfEnvironmentVariable(named = "SHINIAN_CHAPTER_NOTE_ACCEPTANCE", matches = ".+")
class LiveChapterNoteDialogueTest {
    private static final String SOURCE = "林岚对许照说：援军改道，三天内到不了。";
    private final Path output = Path.of(System.getenv().getOrDefault("SHINIAN_CHAPTER_NOTE_ACCEPTANCE", "."));
    private final ObjectMapper json = new ObjectMapper();

    @TestConfiguration(proxyBeanMethods = false)
    static class AdoptionFixture {
        @Bean @Primary ChapterModel fixtureAdoption() {
            return new MySqlChapterNoteDialogueTest.Fixed().adoptionModel();
        }

        @Bean @Primary StudioIntentInterpreter fixtureAdoptionRoute(DeepSeekStudioIntentInterpreter live) {
            return input -> {
                String text = input.messages().get(input.messages().size() - 1).content();
                if ("采用第二章".equals(text)) return new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.CHAPTER, text, null);
                return live.interpret(input);
            };
        }
    }

    @Test
    void adoptionThenRealNoteAndWorkbenchSourceQuestion() throws Exception {
        assertTrue(Files.isRegularFile(output.resolve("model-profiles.json")));
        try (var app = open()) {
            var fixture = new MySqlChapterMemoryTest();
            var space = fixture.prepare(app);
            var store = app.getBean(ChapterStore.class);
            var first = store.append(space.work(), store.read(space.work()), null, space.chat(), 0, "GENERATE", "守城",
                    "许照相信援军明早会来。他把消息写进守城安排。", new Basis(1, 0, 1, List.of()), null, null, List.of());
            store.adopt(space.work(), store.read(space.work()), first.chapterId(), first.version());
            var second = store.append(space.work(), store.read(space.work()), null, space.chat(), 0, "GENERATE", "报信",
                    "许照还在等援军。" + SOURCE + "许照放下作战图，开始重新安排守城的人手。",
                    new Basis(1, 0, 1, List.of(new Ref(first.chapterId(), 1))), null, null, List.of());
            var studio = app.getBean(StudioDialogueService.class);
            var chats = app.getBean(WorkConversationService.class);
            var adoption = studio.turn(space.work(), space.chat(), new StudioTurnRequest("note-live-adopt", "采用第二章",
                    chats.getMessages(space.work(), space.chat()).size(), 1,
                    new Display(second.chapterId(), second.version(), store.read(space.work()).revision())));
            assertNull(adoption.error());
            var note = app.getBean(ChapterNoteService.class).inspect(space.work(), 2);
            save("note", note);
            assertEquals("SUCCEEDED", note.state(), "Stop after the first failed extraction");
            assertTrue(note.note().evidence().stream().anyMatch(ref -> SOURCE.equals(second.content().substring(ref.start(), ref.end()))),
                    "Stop if the note does not point to the source statement");
            var question = studio.turn(space.work(), space.chat(), new StudioTurnRequest("note-live-question",
                    "核对第二章援军改道的消息。谁说的、谁获知的？原文能确认这就是真相吗？请按笔记回查本章采用版原文，标出来源。",
                    chats.getMessages(space.work(), space.chat()).size(), 1));
            save("answer", question);
            assertNull(question.error(), "Stop after the first failed reply");
            assertNotNull(question.dialogueTrace());
            var tools = question.dialogueTrace().steps().stream().filter(step -> "OK".equals(step.status()))
                    .map(step -> step.toolName()).toList();
            assertEquals(List.of("read_chapter_note", "read_chapter_source"), tools);
        }
    }

    @Test
    void recheckSavedNoteWithoutReExtraction() throws Exception {
        var prior = json.readTree(Files.readString(output.resolve("../answer.json")));
        String work = prior.at("/dialogueTrace/workId").asText();
        String chat = prior.at("/dialogueTrace/conversationId").asText();
        assertFalse(work.isBlank());
        assertFalse(chat.isBlank());
        try (var app = open()) {
            var notes = app.getBean(ChapterNoteService.class);
            var store = app.getBean(ChapterStore.class);
            var prose = store.read(work);
            var frozen = notes.inspect(work, 2);
            assertEquals("SUCCEEDED", frozen.state());
            var studio = app.getBean(StudioDialogueService.class);
            var chats = app.getBean(WorkConversationService.class);
            var question = studio.turn(work, chat, new StudioTurnRequest("note-live-recheck", "再次核对第二章援军改道的消息。谁说的、谁获知的？原文能确认这就是真相吗？请按笔记回查第二章采用版原文，标出来源。",
                    chats.getMessages(work, chat).size(), 1));
            save("answer", question);
            assertNull(question.error(), "Stop after a failed reply");
            assertNotNull(question.dialogueTrace());
            var tools = question.dialogueTrace().steps().stream().filter(step -> "OK".equals(step.status()))
                    .map(step -> step.toolName()).toList();
            assertEquals(List.of("read_chapter_note", "read_chapter_source"), tools);
            assertEquals(prose, store.read(work));
            assertEquals(frozen, notes.inspect(work, 2));
        }
    }

    private org.springframework.context.ConfigurableApplicationContext open() {
        return new SpringApplicationBuilder(ShinianJavaApplication.class, AdoptionFixture.class)
                .web(WebApplicationType.NONE).profiles("mysql").run("--spring.main.banner-mode=off", "--logging.level.root=WARN",
                        "--agent.memory.chapter-note.enabled=true", "--agent.memory.chapter.enabled=false",
                        "--agent.memory.digest.enabled=false", "--agent.cases.enabled=false",
                        "--storage.model-profiles-file=" + output.resolve("model-profiles.json"),
                        "--storage.snapshot-file=" + output.resolve("unused.json"));
    }

    private void save(String name, Object value) throws Exception {
        Files.writeString(output.resolve(name + ".json"), json.writerWithDefaultPrettyPrinter().writeValueAsString(value));
    }
}
