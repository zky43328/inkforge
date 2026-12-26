package com.shinianjava.application.memory;

import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.chapter.storage.ChapterMemoryMapper;
import com.shinianjava.memory.chapter.storage.ChapterMemoryMapper.Row;
import com.shinianjava.memory.story.ChapterKnowledge;
import com.shinianjava.memory.story.StoryDelta;
import com.shinianjava.memory.story.StoryIdentityCatalog.Identity;
import com.shinianjava.memory.story.StoryProjection;
import com.shinianjava.writing.chapter.ChapterModels.Library;
import com.shinianjava.writing.chapter.ChapterModels.Ref;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** An explicit extraction lane. Reads, chapter adoption and note handling do not schedule model work here. */
@Service
@Profile("mysql")
public final class ChapterKnowledgeService {
    public record TaskStatus(Ref source, String state, String failureCode) {}
    public record View(String protocol, String availability, List<StoryProjection.Person> characters,
                       List<Ref> covered, List<Ref> missing, List<TaskStatus> tasks) {}
    public record CharacterView(String protocol, String availability, String characterId,
                                List<StoryProjection.SourcedFact> knowledge, List<StoryProjection.SourcedFact> withdrawals,
                                List<Ref> covered, List<Ref> missing) {}

    private record Snapshot(Library library, List<Version> adopted, Map<Ref, Row> rows,
                            Map<Ref, ChapterKnowledge> results, List<TaskStatus> statuses) {
        StoryProjection project(String work, List<Version> sources) {
            var deltas = new HashMap<Ref, StoryDelta>();
            results.forEach((ref, result) -> deltas.put(ref, result.delta()));
            return StoryProjection.fromDeltas(work, library.revision(), sources, deltas);
        }
    }
    private record Input(KnowledgeTransitionContext prior, List<Identity> identities) {}
    private record Claim(Row row, Version source, Input input) {}
    private record Start(String outcome, Claim claim) {}
    private final ChapterMemoryMapper tasks;
    private final ChapterStore chapters;
    private final ChapterMemoryService sources;
    private final WorkCommitBoundary commits;
    private final ChapterKnowledgeGenerator generator;
    private final JsonMapper json = new JsonMapper();

    public ChapterKnowledgeService(ChapterMemoryMapper tasks, ChapterStore chapters, ChapterMemoryService sources,
                                   WorkCommitBoundary commits, ChapterKnowledgeGenerator generator) {
        this.tasks = tasks;
        this.chapters = chapters;
        this.sources = sources;
        this.commits = commits;
        this.generator = generator;
    }

    public View read(String work) {
        return commits.inWork(work, () -> {
            var snapshot = snapshot(work);
            var projection = snapshot.project(work, snapshot.adopted());
            return new View(ChapterKnowledge.PROTOCOL, projection.availability(), projection.characters(),
                    projection.covered(), projection.missing(), snapshot.statuses());
        });
    }

    public CharacterView readCharacter(String work, String id) {
        try { StoryDelta.requireId(id); }
        catch (IllegalArgumentException e) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "人物编号无效"); }
        return commits.inWork(work, () -> {
            var snapshot = snapshot(work);
            var projection = snapshot.project(work, snapshot.adopted());
            var character = projection.forCharacter(id);
            var knowledge = projection.perspectives().stream().filter(fact -> id.equals(fact.fact().holder())).toList();
            var withdrawals = new ArrayList<StoryProjection.SourcedFact>();
            for (var ref : projection.covered()) {
                var result = snapshot.results().get(ref);
                for (var fact : result.delta().facts()) {
                    if (fact.change() == StoryDelta.Change.REMOVE && id.equals(fact.holder())) {
                        withdrawals.add(new StoryProjection.SourcedFact(ref, result.sourceHash(), fact));
                    }
                }
            }
            return new CharacterView(ChapterKnowledge.PROTOCOL, projection.availability(), character.characterId(), knowledge,
                    List.copyOf(withdrawals), projection.covered(), projection.missing());
        });
    }

    /** An operation can claim a current chapter once. A fresh operation explicitly retries a failed task. */
    public String process(String work, String chapter, int version, String operation) {
        if (operation == null || !operation.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}") || version < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "认知提取操作编号或版本无效");
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("认知提取必须在作品事务外调用模型");
        }
        var start = commits.inWork(work, () -> start(work, chapter, version, operation));
        if (start.claim() == null) return start.outcome();
        var claim = start.claim();
        ChapterKnowledge result;
        try {
            result = generator.generate(claim.source(), claim.input().identities(), claim.input().prior());
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            return finish(claim, null, failureCode(failure));
        }
        return finish(claim, json.writeValueAsString(result), null);
    }

    private Start start(String work, String chapter, int version, String operation) {
        var snapshot = snapshot(work);
        var ref = new Ref(chapter, version);
        var doc = snapshot.library().find(chapter);
        var source = doc == null ? null : doc.find(doc.acceptedVersion());
        if (source == null || source.version() != version || !sources.current(work, snapshot.library(), source)) return new Start("STALE", null);
        var input = input(work, snapshot, source);
        if (input == null) return new Start("PRIOR_UNAVAILABLE", null);
        var row = snapshot.rows().get(ref);
        if (row == null) {
            row = new Row(work, chapter, version, ChapterKnowledge.PROTOCOL, snapshot.library().find(chapter).position(),
                    ChapterDigest.hash(source), "PENDING", 0, null, null, null);
            tasks.enqueue(row);
        }
        if (!row.hash().equals(ChapterDigest.hash(source))) return new Start("STALE", null);
        if (tasks.hasOperation(row, operation) > 0) return new Start("NOT_STARTED", null);
        String token = UUID.randomUUID().toString();
        if (tasks.claim(row, token, true) != 1) return new Start("NOT_STARTED", null);
        tasks.attempt(row, operation, token);
        var active = new Row(work, chapter, version, row.protocol(), row.position(), row.hash(), "RUNNING",
                row.attempts() + 1, token, row.digest(), null);
        return new Start("RUNNING", new Claim(active, source, input));
    }

    private String finish(Claim claim, String payload, String failure) {
        var task = claim.row();
        return commits.inWork(task.work(), () -> {
            var snapshot = snapshot(task.work());
            var active = snapshot.rows().get(ref(claim.source()));
            if (active == null || !"RUNNING".equals(active.state()) || !task.token().equals(active.token())) return "STALE";
            boolean current = sources.current(task.work(), snapshot.library(), claim.source())
                    && claim.input().equals(input(task.work(), snapshot, claim.source()));
            String state = !current ? "STALE" : failure == null ? "SUCCEEDED" : "FAILED";
            String code = current ? failure : "SOURCE_CHANGED";
            if (tasks.finish(task, state, current ? payload : null, code) != 1) return "STALE";
            tasks.finishAttempt(task, state, code);
            return state;
        });
    }

    private Snapshot snapshot(String work) {
        var library = chapters.read(work);
        var adopted = library.chapters().stream().map(chapter -> chapter.find(chapter.acceptedVersion()))
                .filter(Objects::nonNull).toList();
        var rows = new HashMap<Ref, Row>();
        for (var row : tasks.list(work)) {
            if (work.equals(row.work()) && ChapterKnowledge.PROTOCOL.equals(row.protocol())) {
                rows.put(new Ref(row.chapter(), row.version()), row);
            }
        }
        var results = new HashMap<Ref, ChapterKnowledge>();
        var statuses = new ArrayList<TaskStatus>();
        for (var source : adopted) {
            var ref = ref(source);
            var row = rows.get(ref);
            if (!sources.current(work, library, source) || (row != null && !row.hash().equals(ChapterDigest.hash(source)))) {
                statuses.add(new TaskStatus(ref, "STALE", "SOURCE_CHANGED"));
            } else if (row == null) {
                statuses.add(new TaskStatus(ref, "NOT_EXTRACTED", null));
            } else {
                String state = row.state();
                if ("SUCCEEDED".equals(state)) {
                    var result = row.digest() == null ? null : json.readValue(row.digest(), ChapterKnowledge.class);
                    if (result != null && result.matches(source)) results.put(ref, result);
                    else state = "INVALID";
                }
                statuses.add(new TaskStatus(ref, state, row.failure()));
            }
        }
        return new Snapshot(library, adopted, Map.copyOf(rows), Map.copyOf(results), List.copyOf(statuses));
    }

    private static Input input(String work, Snapshot snapshot, Version source) {
        var prefix = snapshot.adopted().stream().takeWhile(previous -> !previous.chapterId().equals(source.chapterId())).toList();
        var projection = snapshot.project(work, prefix);
        if (!"READY".equals(projection.availability()) || !source.basis().preceding().equals(projection.covered())) return null;
        var identities = projection.characters().stream().map(person -> new Identity(person.id(), person.name(), person.aliases())).toList();
        return new Input(KnowledgeTransitionContext.fromProjection(source, projection), identities);
    }

    private static Ref ref(Version source) { return new Ref(source.chapterId(), source.version()); }

    private static String failureCode(Exception failure) {
        if (failure instanceof InterruptedException) return "INTERRUPTED";
        if (failure instanceof ModelCallException modelFailure) return modelFailure.failureCode().name();
        if (failure instanceof HttpTimeoutException || failure instanceof SocketTimeoutException) return "MODEL_TIMEOUT";
        if (failure instanceof IllegalArgumentException || failure instanceof tools.jackson.core.JacksonException) return "INVALID_OUTPUT";
        return "EXTRACTION_FAILED";
    }
}
