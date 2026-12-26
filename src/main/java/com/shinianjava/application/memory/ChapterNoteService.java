package com.shinianjava.application.memory;

import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.chapter.ChapterNote;
import com.shinianjava.memory.chapter.storage.ChapterMemoryMapper;
import com.shinianjava.memory.chapter.storage.ChapterMemoryMapper.Row;
import com.shinianjava.writing.chapter.ChapterModels.Library;
import com.shinianjava.writing.chapter.ChapterModels.Ref;
import com.shinianjava.writing.chapter.ChapterModels.Version;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
@Profile("mysql")
public final class ChapterNoteService {
    private final ChapterMemoryMapper tasks;
    private final ChapterStore chapters;
    private final ChapterMemoryService memory;
    private final WorkCommitBoundary commits;
    private final ChapterNoteGenerator generator;
    private final boolean enabled;
    private final ObjectMapper json = new ObjectMapper();

    public ChapterNoteService(ChapterMemoryMapper tasks, ChapterStore chapters, ChapterMemoryService memory,
                              WorkCommitBoundary commits, ChapterNoteGenerator generator,
                              @Value("${agent.memory.chapter-note.enabled:false}") boolean enabled) {
        this.tasks = tasks;
        this.chapters = chapters;
        this.memory = memory;
        this.commits = commits;
        this.generator = generator;
        this.enabled = enabled;
    }

    public boolean enabled() { return enabled; }

    public void enqueue(Version source, int position) {
        if (!enabled) return;
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("章节笔记登记必须与采用在同一事务");
        }
        tasks.enqueue(new Row(source.workId(), source.chapterId(), source.version(), ChapterNote.PROTOCOL,
                position, ChapterDigest.hash(source), "PENDING", 0, null, null, null));
    }

    public void processPending(String work, String chapter, int version) {
        try {
            process(work, chapter, version, null);
        } catch (RuntimeException failure) {
            LoggerFactory.getLogger(ChapterNoteService.class).warn("章节笔记待办未完成，采用结果可继续使用", failure);
        }
    }

    public String retry(String work, String chapter, int version, String operationId) {
        if (operationId == null || !operationId.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "重试操作编号无效");
        }
        return process(work, chapter, version, operationId);
    }

    private record Claim(Row task, Version source) {}

    private String process(String work, String chapter, int version, String retryId) {
        if (!enabled) return "DISABLED";
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("章节笔记模型调用必须在事务外");
        }
        var claim = commits.inWork(work, () -> {
            var library = chapters.read(work);
            var doc = library.find(chapter);
            var source = doc == null ? null : doc.find(version);
            var row = find(work, chapter, version);
            if (source == null || row == null || !memory.current(work, library, source)
                    || !row.hash().equals(ChapterDigest.hash(source))) return null;
            // A distinct attempt namespace keeps the retry history explicit.
            String operation = retryId == null ? "!auto" : retryId;
            if (tasks.hasOperation(row, operation) > 0) return null;
            String token = UUID.randomUUID().toString();
            if (tasks.claim(row, token, retryId != null) != 1) return null;
            tasks.attempt(row, operation, token);
            return new Claim(find(work, chapter, version), source);
        });
        if (claim == null) return "NOT_STARTED";

        String noteJson;
        try {
            noteJson = json.writeValueAsString(generator.generate(claim.source()));
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            return finish(claim, null, failure instanceof InterruptedException ? "INTERRUPTED" : "EXTRACTION_FAILED");
        }
        return finish(claim, noteJson, null);
    }

    private String finish(Claim claim, String noteJson, String failure) {
        var task = claim.task();
        return commits.inWork(task.work(), () -> {
            var active = find(task.work(), task.chapter(), task.version());
            if (active == null || !"RUNNING".equals(active.state()) || !Objects.equals(active.token(), task.token())) {
                return "STALE";
            }
            boolean current = memory.current(task.work(), chapters.read(task.work()), claim.source());
            String state = !current ? "STALE" : failure == null ? "SUCCEEDED" : "FAILED";
            String code = current ? failure : "SOURCE_CHANGED";
            if (tasks.finish(task, state, current ? noteJson : null, code) != 1) return "STALE";
            tasks.finishAttempt(task, state, code);
            return state;
        });
    }

    public record View(String state, String chapterId, Integer version, int position, ChapterNote note) {}

    public View inspect(String work, int position) {
        return commits.inWork(work, () -> {
            var library = chapters.read(work);
            var doc = library.chapters().stream().filter(chapter -> chapter.position() == position).findFirst().orElse(null);
            if (doc == null || doc.acceptedVersion() == null) return new View("NOT_FOUND", null, null, position, null);
            var source = doc.find(doc.acceptedVersion());
            var row = find(work, doc.id(), source.version());
            String state = !memory.current(work, library, source) ? "STALE" : row == null ? "NOT_EXTRACTED" : row.state();
            if (row != null && !row.hash().equals(ChapterDigest.hash(source))) state = "STALE";
            var note = "SUCCEEDED".equals(state) ? json.readValue(row.digest(), ChapterNote.class) : null;
            return new View(state, doc.id(), source.version(), position, note);
        });
    }

    /** Read persisted notes for the exact adopted sources of this continuation request. */
    public Map<Ref, ChapterNote.Adopted> forContinuation(String work, Library library, List<Version> sources) {
        if (sources.isEmpty()) return Map.of();
        return commits.inWork(work, () -> {
            chapters.requireRevision(work, library.revision());
            var rows = new HashMap<Ref, Row>();
            for (var row : tasks.list(work)) {
                if (ChapterNote.PROTOCOL.equals(row.protocol()) && "SUCCEEDED".equals(row.state())) {
                    rows.put(new Ref(row.chapter(), row.version()), row);
                }
            }
            var result = new HashMap<Ref, ChapterNote.Adopted>();
            for (var source : sources) {
                var ref = new Ref(source.chapterId(), source.version());
                var row = rows.get(ref);
                if (row == null || row.digest() == null || !row.hash().equals(ChapterDigest.hash(source))
                        || !memory.current(work, library, source)) continue;
                var note = json.readValue(row.digest(), ChapterNote.class);
                var adopted = new ChapterNote.Adopted(work, row.chapter(), row.version(), row.hash(), row.protocol(),
                        note.note(), note.evidence());
                if (adopted.matches(source)) result.put(ref, adopted);
            }
            return Map.copyOf(result);
        });
    }

    void applyCorrection(Version source, ChapterNote note) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("章节笔记纠正必须在作品短事务中执行");
        }
        var row = find(source.workId(), source.chapterId(), source.version());
        if (row == null || !row.hash().equals(ChapterDigest.hash(source))
                || tasks.correctNote(row, json.writeValueAsString(note)) != 1) {
            throw new IllegalStateException("待纠正笔记已变化");
        }
    }

    private Row find(String work, String chapter, int version) {
        return tasks.list(work).stream()
                .filter(row -> ChapterNote.PROTOCOL.equals(row.protocol()) && row.chapter().equals(chapter) && row.version() == version)
                .findFirst().orElse(null);
    }
}
