package com.shinianjava.persistence;

import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.application.memory.ChapterKnowledgeService;
import com.shinianjava.application.memory.ChapterNoteService;
import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCompletion;
import com.shinianjava.memory.chapter.ChapterMemoryStore;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.net.http.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@EnabledIfEnvironmentVariable(named = "SHINIAN_DB_URL", matches = ".*/shinian_s02_test_memory_m4b_1225(?:[?].*)?")
class MySqlIndependentKnowledgeTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String ZHOU_SOURCE = "守门时，林岚又把同一条消息告诉周简，周简也信了。";
    private static final String FIRST = "林岚先在城楼告诉许照，援军明早到，许照信了。" + ZHOU_SOURCE + "许照知道铜钥匙放在井边。";
    private static final String SECOND = "许照独自看完军报，发现援军三日内到不了，撤回援军明早到的判断。周简不在场。";
    private static final AtomicInteger calls = new AtomicInteger();
    private static final AtomicBoolean timeoutNext = new AtomicBoolean();
    private final MySqlChapterMemoryTest fixture = new MySqlChapterMemoryTest();
    @TempDir Path dir;

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixed {
        @Bean @Primary ModelClient client() throws Exception {
            var model = mock(ModelClient.class, call -> { throw new AssertionError("Unexpected model operation: " + call.getMethod()); });
            doReturn("fixed-knowledge-fixture").when(model).modelName();
            doReturn(20000L).when(model).requestTimeoutMillis();
            doReturn(false).when(model).supportsToolCalling();
            doAnswer(call -> {
                List<ChatMessage> request = call.getArgument(1);
                var first = JSON.readTree(request.get(0).content()).get(0);
                return response(Map.of("note", first.path("text").asText(), "evidenceIds", List.of(first.path("id").asText())));
            }).when(model).completeJson(eq(BuiltinPrompt.CHAPTER_NOTE.text()), anyList(), eq(2048));
            doAnswer(call -> {
                calls.incrementAndGet();
                if (timeoutNext.getAndSet(false)) throw new HttpTimeoutException("fixed timeout");
                List<ChatMessage> request = call.getArgument(1);
                var input = JSON.readTree(request.get(0).content());
                String evidence = input.at("/evidenceSegments/0/id").asText();
                var characters = new ArrayList<ObjectNode>();
                var facts = new ArrayList<ObjectNode>();
                var retractions = new ArrayList<ObjectNode>();
                if (input.path("priorKnowledge").isEmpty()) {
                    characters.add(person("new:xu", "许照", evidence));
                    String zhouSource = input.at("/evidenceSegments/1/id").asText();
                    characters.add(person("new:zhou", "周简", zhouSource));
                    facts.add(belief("new:xu", "援军", "明早到", evidence));
                    facts.add(belief("new:zhou", "援军", "明早到", zhouSource));
                    facts.add(belief("new:xu", "钥匙", "在井边", input.at("/evidenceSegments/2/id").asText()));
                } else {
                    String xu = input.path("identities").valueStream().filter(node -> "许照".equals(node.path("name").asText()))
                            .findFirst().orElseThrow().path("id").asText();
                    var prior = input.path("priorKnowledge").valueStream().filter(node -> xu.equals(node.at("/knowledge/holder").asText())
                            && "明早到".equals(node.at("/knowledge/value").asText())).findFirst().orElseThrow();
                    characters.add(person(xu, "许照", evidence));
                    var removed = JSON.createObjectNode().put("targetId", prior.path("id").asText());
                    removed.putArray("evidenceIds").add(evidence);
                    retractions.add(removed);
                }
                return response(Map.of("characters", characters, "facts", facts, "retractions", retractions));
            }).when(model).completeJson(eq(BuiltinPrompt.CHAPTER_KNOWLEDGE.text()), anyList(), eq(4096));
            return model;
        }

        private static ObjectNode person(String ref, String name, String evidence) {
            var node = JSON.createObjectNode().put("ref", ref).put("name", name);
            node.putArray("aliases");
            node.putArray("evidenceIds").add(evidence);
            return node;
        }

        private static ObjectNode belief(String holder, String predicate, String value, String evidence) {
            var node = JSON.createObjectNode().put("kind", "KNOWLEDGE").put("subject", holder).putNull("target")
                    .put("predicate", predicate).put("value", value).put("frame", "CHARACTER_BELIEF").put("holder", holder)
                    .put("time", "CURRENT").putNull("storyTime").put("change", "SET");
            node.putArray("evidenceIds").add(evidence);
            return node;
        }

        private static ModelCompletion response(Object value) { return new ModelCompletion(JSON.writeValueAsString(value), "stop", false); }
    }

    @Test void persistsIndependentStateAndRecoversAfterARealApplicationRestart() throws Exception {
        calls.set(0);
        timeoutNext.set(false);
        MySqlChapterMemoryTest.Space space;
        Version second;
        String xuId;
        ChapterKnowledgeService.CharacterView xuView;
        try (var app = open(true)) {
            space = fixture.prepare(app);
            var first = adopt(app, space, null, FIRST);
            second = adopt(app, space, null, SECOND);
            var chapters = app.getBean(ChapterStore.class);
            var notes = app.getBean(ChapterNoteService.class);
            app.getBean(WorkCommitBoundary.class).inWork(space.work(), () -> { notes.enqueue(second, 2); return null; });
            notes.processPending(space.work(), second.chapterId(), 1);
            var savedNote = notes.inspect(space.work(), 2);
            assertEquals("SUCCEEDED", savedNote.state());
            var legacy = app.getBean(ChapterMemoryStore.class);
            var legacyBefore = legacy.list(space.work());
            var before = chapters.read(space.work());
            int port = ((WebServerApplicationContext) app).getWebServer().getPort();
            String root = "http://127.0.0.1:" + port + "/works/" + space.work() + "/chapter-knowledge";
            var client = HttpClient.newHttpClient();
            assertEquals("SUCCEEDED", process(client, root, first, "first"));
            timeoutNext.set(true);
            assertEquals("FAILED", process(client, root, second, "timeout"));
            assertEquals("NOT_STARTED", process(client, root, second, "timeout"));
            assertEquals(savedNote, notes.inspect(space.work(), 2));
            assertEquals("PARTIAL", request(client, root, null).path("availability").asText());
            assertEquals("SUCCEEDED", process(client, root, second, "manual-retry"));
            assertEquals(3, calls.get());
            assertEquals(legacyBefore, legacy.list(space.work()));
            assertEquals(before, chapters.read(space.work()));
            var view = request(client, root, null);
            assertEquals("READY", view.path("availability").asText());
            xuId = id(view, "许照");
            var xu = request(client, root + "/characters/" + xuId, null);
            var zhou = request(client, root + "/characters/" + id(view, "周简"), null);
            assertEquals("在井边", xu.at("/knowledge/0/fact/value").asText());
            assertEquals("明早到", xu.at("/withdrawals/0/fact/value").asText());
            assertEquals(second.chapterId(), xu.at("/withdrawals/0/source/chapterId").asText());
            assertEquals("明早到", zhou.at("/knowledge/0/fact/value").asText());
            assertEquals(0, zhou.path("withdrawals").size());
            assertEquals(first.chapterId(), zhou.at("/knowledge/0/source/chapterId").asText());
            assertEquals(1, zhou.at("/knowledge/0/source/version").asInt());
            assertEquals(ZHOU_SOURCE, zhou.at("/knowledge/0/fact/evidence/0/quote").asText());
            var service = app.getBean(ChapterKnowledgeService.class);
            xuView = service.readCharacter(space.work(), xuId);
            app.getBean(WorkCommitBoundary.class).inWork(space.work(), () -> { legacy.invalidateStructuredFrom(space.work(), 1); return null; });
            assertEquals(xuView, service.readCharacter(space.work(), xuId));
            assertEquals(savedNote, notes.inspect(space.work(), 2));
        }
        try (var app = open(false)) {
            var service = app.getBean(ChapterKnowledgeService.class);
            assertEquals(xuView, service.readCharacter(space.work(), xuId));
            assertEquals(3, calls.get());
            var replacement = adopt(app, space, second.chapterId(), SECOND + "军报已经归档。");
            assertEquals(List.of(new Ref(second.chapterId(), replacement.version())), service.read(space.work()).missing());
            assertEquals("STALE", service.process(space.work(), second.chapterId(), second.version(), "old-version"));
            assertEquals(0, service.readCharacter(space.work(), xuId).withdrawals().size());
            assertEquals(3, calls.get());
        }
    }

    private ConfigurableApplicationContext open(boolean web) {
        return new SpringApplicationBuilder(ShinianJavaApplication.class, Fixed.class)
                .web(web ? WebApplicationType.SERVLET : WebApplicationType.NONE).profiles("mysql")
                .run("--server.port=0", "--spring.flyway.enabled=false", "--spring.main.banner-mode=off", "--logging.level.root=WARN",
                        "--agent.cases.enabled=false", "--agent.memory.chapter-note.enabled=true", "--storage.snapshot-file=" + dir.resolve("unused.json"));
    }

    private static Version adopt(ConfigurableApplicationContext app, MySqlChapterMemoryTest.Space space, String chapter, String text) {
        var store = app.getBean(ChapterStore.class);
        var library = store.read(space.work());
        var refs = library.chapters().stream().takeWhile(doc -> !doc.id().equals(chapter))
                .map(doc -> new Ref(doc.id(), doc.acceptedVersion())).toList();
        var pending = store.append(space.work(), library, chapter, space.chat(), 0, chapter == null ? "GENERATE" : "REVISE",
                "守城", text, new Basis(1, 0, 1, refs), null, null, List.of());
        return store.adopt(space.work(), store.read(space.work()), pending.chapterId(), pending.version());
    }

    private static String process(HttpClient client, String root, Version chapter, String operation) throws Exception {
        String uri = root + "/" + chapter.chapterId() + "/" + chapter.version() + "/process";
        return request(client, uri, JSON.writeValueAsString(Map.of("operationId", operation))).path("outcome").asText();
    }

    private static JsonNode request(HttpClient client, String uri, String payload) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(uri));
        if (payload != null) request.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(payload));
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), response.body());
        return JSON.readTree(response.body());
    }

    private static String id(JsonNode view, String name) {
        return view.path("characters").valueStream().filter(node -> name.equals(node.path("name").asText()))
                .findFirst().orElseThrow().path("id").asText();
    }
}
