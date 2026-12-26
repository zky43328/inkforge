package com.shinianjava.application.memory;

import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCompletion;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.chapter.ChapterNote;
import com.shinianjava.memory.chapter.storage.ChapterMemoryMapper;
import com.shinianjava.memory.chapter.storage.ChapterMemoryMapper.Row;
import com.shinianjava.memory.story.ChapterKnowledge;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.http.HttpTimeoutException;
import java.util.*;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ChapterKnowledgeServiceTest {
    private static final String WORK = "work";
    private static final String REPORT = "援军明早到";
    private static final String OTHER = "铜钥匙在井边";
    private static final String ZHOU_SOURCE = "守门时，林岚又把同一条消息告诉周简，周简也信了。";
    private static final String FIRST = "林岚先在城楼告诉许照，援军明早到，许照信了。" + ZHOU_SOURCE + "许照知道铜钥匙放在井边。";
    private static final String SECOND = "林岚把军报交给许照，许照读完，发现援军三日内到不了，撤回了援军明早到的判断。周简不在场。";
    private static final JsonMapper JSON = new JsonMapper();
    private final Map<Key, Row> rows = new LinkedHashMap<>();
    private final Map<Key, Set<String>> attempts = new HashMap<>();
    private final ChapterMemoryMapper mapper = mock(ChapterMemoryMapper.class);
    private final ChapterStore chapters = mock(ChapterStore.class);
    private final ChapterMemoryService sources = mock(ChapterMemoryService.class);
    private final ModelClient model = mock(ModelClient.class);
    private final Version first = version("first", 1, FIRST, List.of());
    private final Version second = version("second", 1, SECOND, List.of(new Ref("first", 1)));
    private Library library = new Library(2, List.of(document(first, 1), document(second, 2)));
    private final WorkCommitBoundary commits = new WorkCommitBoundary() {
        @Override public <T> T inWork(String work, Supplier<T> callback) {
            boolean previous = TransactionSynchronizationManager.isActualTransactionActive();
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try { return callback.get(); }
            finally { TransactionSynchronizationManager.setActualTransactionActive(previous); }
        }
    };
    private final ChapterNoteService notes = new ChapterNoteService(mapper, chapters, sources, commits, null, false);
    private final ChapterKnowledgeService knowledge = new ChapterKnowledgeService(mapper, chapters, sources, commits,
            new ChapterKnowledgeGenerator(model));
    private String mode = "valid";
    private Runnable duringExtraction = () -> {};

    @BeforeEach void setUp() throws Exception {
        saveNote(first, 1);
        saveNote(second, 2);
        when(chapters.read(WORK)).thenAnswer(call -> library);
        when(sources.current(eq(WORK), any(), any())).thenAnswer(call -> {
            Library captured = call.getArgument(1);
            Version source = call.getArgument(2);
            var doc = captured.find(source.chapterId());
            return doc != null && source.equals(doc.find(doc.acceptedVersion()));
        });
        when(mapper.list(WORK)).thenAnswer(call -> List.copyOf(rows.values()));
        doAnswer(call -> { Row row = call.getArgument(0); assertNull(rows.put(key(row), row)); return null; })
                .when(mapper).enqueue(any());
        when(mapper.hasOperation(any(), anyString())).thenAnswer(call -> attempts
                .getOrDefault(key(call.getArgument(0)), Set.of()).contains(call.getArgument(1)) ? 1 : 0);
        when(mapper.claim(any(), anyString(), eq(true))).thenAnswer(call -> {
            Row row = rows.get(key(call.getArgument(0)));
            if (!Set.of("PENDING", "FAILED", "STALE").contains(row.state())) return 0;
            rows.put(key(row), update(row, "RUNNING", row.attempts()+1, call.getArgument(1), row.digest(), null));
            return 1;
        });
        doAnswer(call -> {
            attempts.computeIfAbsent(key(call.getArgument(0)), ignored -> new HashSet<>()).add(call.getArgument(1));
            return null;
        }).when(mapper).attempt(any(), anyString(), anyString());
        when(mapper.finish(any(), anyString(), nullable(String.class), nullable(String.class))).thenAnswer(call -> {
            Row claim = call.getArgument(0);
            Row active = rows.get(key(claim));
            if (!"RUNNING".equals(active.state()) || !claim.token().equals(active.token())) return 0;
            rows.put(key(claim), update(active, call.getArgument(1), active.attempts(), active.token(),
                    call.getArgument(2), call.getArgument(3)));
            return 1;
        });
        when(model.completeJson(anyString(), anyList(), eq(4096))).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            List<ChatMessage> request = call.getArgument(1);
            var input = JSON.readTree(request.get(0).content());
            if (input.path("priorKnowledge").isEmpty()) return completion(firstResponse(input));
            duringExtraction.run();
            if (mode.equals("timeout")) throw new HttpTimeoutException("fixed timeout");
            return completion(secondResponse(input));
        });
    }

    @Test void retractsOnlyXuZhaosBeliefAndExposesTheAdoptedChapterEvidence() {
        assertEquals("PRIOR_UNAVAILABLE", process(second, "blocked"));
        verifyNoInteractions(model);
        assertEquals("SUCCEEDED", process(first, "first"));
        assertEquals("SUCCEEDED", process(second, "second"));
        assertEquals("NOT_STARTED", process(second, "second"));
        assertEquals("READY", knowledge.read(WORK).availability());
        assertEquals(List.of(OTHER), values("许照"));
        assertEquals(List.of(REPORT), values("周简"));
        var xu = knowledge.readCharacter(WORK, id("许照"));
        assertEquals(1, xu.withdrawals().size());
        var removed = xu.withdrawals().get(0);
        assertEquals(new Ref("second", 1), removed.source());
        assertEquals(ChapterDigest.hash(second), removed.sourceHash());
        assertEquals(REPORT, removed.fact().value());
        var quote = removed.fact().evidence().get(0);
        assertEquals(SECOND.substring(quote.start(), quote.end()), quote.quote());
        var zhou = knowledge.readCharacter(WORK, id("周简"));
        assertTrue(zhou.withdrawals().isEmpty());
        var retained = zhou.knowledge().get(0);
        assertEquals(new Ref("first", 1), retained.source());
        assertEquals(ZHOU_SOURCE, retained.fact().evidence().get(0).quote());
        assertEquals("SUCCEEDED", notes.inspect(WORK, 2).state());
    }

    @ParameterizedTest
    @ValueSource(strings = {"unknown-target", "duplicate-target", "unknown-holder", "unknown-evidence", "world-fact", "replace-without-retraction", "timeout"})
    void extractionFailureLeavesNotesAndExistingBeliefsAvailable(String failure) throws Exception {
        assertEquals("SUCCEEDED", process(first, "first"));
        mode = failure;
        var before = notes.inspect(WORK, 2);
        assertEquals("FAILED", process(second, "second"));
        assertEquals("NOT_STARTED", process(second, "second"));
        assertEquals(before, notes.inspect(WORK, 2));
        assertEquals(2, notes.forContinuation(WORK, library, List.of(first, second)).size());
        var view = knowledge.read(WORK);
        assertEquals("PARTIAL", view.availability());
        assertEquals(List.of(new Ref("second", 1)), view.missing());
        assertEquals(failure.equals("timeout") ? "MODEL_TIMEOUT" : "INVALID_OUTPUT", view.tasks().get(1).failureCode());
        assertEquals(Set.of(REPORT, OTHER), Set.copyOf(values("许照")));
        assertEquals(List.of(REPORT), values("周简"));
        verify(model, times(2)).completeJson(anyString(), anyList(), eq(4096));
        mode = "valid";
        assertEquals("SUCCEEDED", process(second, "explicit-retry"));
        assertEquals(List.of(OTHER), values("许照"));
    }

    @Test void lateResponseCannotPublishAfterAnotherVersionIsAdopted() {
        assertEquals("SUCCEEDED", process(first, "first"));
        var replacement = version("second", 2, SECOND + "军报已归档。", second.basis().preceding());
        duringExtraction = () -> {
            library = new Library(3, List.of(document(first, 1), new Document(WORK, "second", 2, 2, null,
                    List.of(second, replacement))));
            saveNote(replacement, 2);
        };
        assertEquals("STALE", process(second, "late"));
        assertEquals("STALE", rows.get(new Key("second", 1, ChapterKnowledge.PROTOCOL)).state());
        assertNull(rows.get(new Key("second", 1, ChapterKnowledge.PROTOCOL)).digest());
        assertEquals("STALE", process(second, "old"));
        assertEquals(2, notes.inspect(WORK, 2).version());
        assertEquals("SUCCEEDED", notes.inspect(WORK, 2).state());
        assertEquals(List.of(new Ref("second", 2)), knowledge.read(WORK).missing());
        assertEquals(Set.of(REPORT, OTHER), Set.copyOf(values("许照")));
    }

    private static ObjectNode firstResponse(JsonNode input) {
        String xuSource = evidence(input, 0);
        String zhouSource = evidence(input, 1);
        String separate = evidence(input, 2);
        var output = response();
        output.withArray("characters").add(person("new:xu", "许照", xuSource)).add(person("new:zhou", "周简", zhouSource));
        output.withArray("facts").add(belief("new:xu", "到达时间", REPORT, xuSource))
                .add(belief("new:zhou", "到达时间", REPORT, zhouSource)).add(belief("new:xu", "钥匙位置", OTHER, separate));
        return output;
    }

    private ObjectNode secondResponse(JsonNode input) {
        String xu = input.path("identities").valueStream().filter(n -> "许照".equals(n.path("name").asText()))
                .findFirst().orElseThrow().path("id").asText();
        var prior = input.path("priorKnowledge").valueStream().filter(n -> xu.equals(n.at("/knowledge/holder").asText())
                && REPORT.equals(n.at("/knowledge/value").asText())).findFirst().orElseThrow();
        String evidence = mode.equals("unknown-evidence") ? "other-version" : evidence(input, 0);
        var output = response();
        output.withArray("characters").add(person(xu, "许照", evidence));
        if (mode.equals("unknown-holder") || mode.equals("world-fact") || mode.equals("replace-without-retraction")) {
            var fact = belief(xu, "到达时间", "明日不来", evidence);
            if (mode.equals("unknown-holder")) fact.put("holder", "new:unknown");
            if (mode.equals("world-fact")) fact.put("kind", "STATE");
            output.withArray("facts").add(fact);
            return output;
        }
        var retraction = JSON.createObjectNode().put("targetId", mode.equals("unknown-target") ? "missing" : prior.path("id").asText());
        retraction.putArray("evidenceIds").add(evidence);
        output.withArray("retractions").add(retraction);
        if (mode.equals("duplicate-target")) output.withArray("retractions").add(retraction);
        return output;
    }

    private String process(Version version, String operation) { return knowledge.process(WORK, version.chapterId(), version.version(), operation); }
    private String id(String name) {
        return knowledge.read(WORK).characters().stream().filter(p -> name.equals(p.name())).findFirst().orElseThrow().id();
    }
    private List<String> values(String name) {
        return knowledge.readCharacter(WORK, id(name)).knowledge().stream().map(f -> f.fact().value()).toList();
    }
    private void saveNote(Version version, int position) {
        var anchor = new ChapterEvidenceCatalog(version).segments().get(0);
        var note = new ChapterNote(anchor.text(), List.of(new ChapterNote.Reference(anchor.id(), anchor.start(), anchor.end())));
        var row = new Row(WORK, version.chapterId(), version.version(), ChapterNote.PROTOCOL, position, ChapterDigest.hash(version),
                "SUCCEEDED", 1, null, JSON.writeValueAsString(note), null);
        rows.put(key(row), row);
    }
    private static ObjectNode response() {
        var value = JSON.createObjectNode();
        for (var field : List.of("characters", "facts", "retractions")) value.putArray(field);
        return value;
    }
    private static ObjectNode person(String ref, String name, String evidence) {
        var value = JSON.createObjectNode().put("ref", ref).put("name", name);
        value.putArray("aliases");value.putArray("evidenceIds").add(evidence);
        return value;
    }
    private static ObjectNode belief(String holder, String predicate, String value, String evidence) {
        var fact = JSON.createObjectNode().put("kind", "KNOWLEDGE").put("subject", holder).put("predicate", predicate)
                .putNull("target").put("value", value).put("frame", "CHARACTER_BELIEF").put("holder", holder)
                .put("time", "CURRENT").putNull("storyTime").put("change", "SET");
        fact.putArray("evidenceIds").add(evidence);
        return fact;
    }
    private static ModelCompletion completion(ObjectNode response) { return new ModelCompletion(JSON.writeValueAsString(response), "stop", false); }
    private static String evidence(JsonNode input, int index) { return input.path("evidenceSegments").get(index).path("id").asText(); }
    private static Row update(Row row, String state, int attempts, String token, String digest, String failure) {
        return new Row(row.work(), row.chapter(), row.version(), row.protocol(), row.position(), row.hash(), state, attempts, token, digest, failure);
    }
    private record Key(String chapter, int version, String protocol) {}
    private static Key key(Row row) { return new Key(row.chapter(), row.version(), row.protocol()); }
    private static Document document(Version source, int position) {
        return new Document(WORK, source.chapterId(), position, source.version(), null, List.of(source));
    }
    private static Version version(String chapter, int number, String text, List<Ref> preceding) {
        return new Version(WORK, chapter, number, "守城", text, "GENERATE", null, null, "chat", 0,
                new Basis(1, 0, 1, preceding), null);
    }
}
