package com.shinianjava.application.memory;

import com.shinianjava.agent.context.ConversationMemory;
import com.shinianjava.application.persistence.MySqlOperationJournal;
import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCompletion;
import com.shinianjava.memory.chapter.*;
import com.shinianjava.memory.chapter.storage.*;
import com.shinianjava.memory.story.StoryProjection;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ChapterNoteCorrectionTest {
    private static final String WORK = "work", CHAT = "chat", CHAPTER = "chapter";
    private static final String SOURCE = "林岚告诉许照，援军改道仍未证实。";
    private static final String CORRECTED = "林岚告知许照援军改道的传闻，尚未证实。";
    private final JsonMapper json = new JsonMapper();
    private final ChapterMemoryMapper noteRows = mock(ChapterMemoryMapper.class);
    private final MemoryCorrectionMapper auditRows = mock(MemoryCorrectionMapper.class);
    private final ChapterMemoryStore structured = mock(ChapterMemoryStore.class);
    private final ChapterStore chapters = mock(ChapterStore.class);
    private final ChapterMemoryService memory = mock(ChapterMemoryService.class);
    private final ChapterMemoryRecallService recall = mock(ChapterMemoryRecallService.class);
    private final ModelClient model = mock(ModelClient.class);
    private final List<ChatMessage> messages = new ArrayList<>();
    private final WorkCommitBoundary commits = new WorkCommitBoundary() {
        public <T> T inWork(String work, Supplier<T> callback) {
            assertEquals(WORK, work);
            boolean active = TransactionSynchronizationManager.isActualTransactionActive();
            TransactionSynchronizationManager.setActualTransactionActive(true);
            try { return callback.get(); }
            finally { TransactionSynchronizationManager.setActualTransactionActive(active); }
        }
    };
    private final Version original = version(1);
    private final String evidenceId = new ChapterEvidenceCatalog(original).segments().get(0).id();
    private ChapterMemoryMapper.Row savedNote;
    private MemoryCorrectionMapper.Row savedAudit;
    private Library library = library(original);
    private boolean basisCurrent = true;
    private ChapterNoteService notes;
    private MemoryCorrectionService service;

    @BeforeEach void setup() throws Exception {
        writeNote("许照已确认改道。", "SUCCEEDED");
        when(noteRows.list(WORK)).thenAnswer(call -> List.of(savedNote));
        when(noteRows.correctNote(any(), anyString())).thenAnswer(call -> {
            ChapterMemoryMapper.Row row = call.getArgument(0);
            assertEquals(savedNote, row);
            savedNote = new ChapterMemoryMapper.Row(row.work(), row.chapter(), row.version(), row.protocol(), row.position(),
                    row.hash(), row.state(), row.attempts(), null, call.getArgument(1), null);
            return 1;
        });
        when(chapters.read(WORK)).thenAnswer(call -> library);
        when(memory.current(eq(WORK), any(), any())).thenAnswer(call -> basisCurrent
                && library.find(CHAPTER).acceptedVersion() == ((Version) call.getArgument(2)).version());
        when(recall.freeze(WORK)).thenAnswer(call -> {
            var view = new ChapterDigestView(WORK, library.revision(), List.of());
            return new ChapterMemoryRecallService.Frozen(WORK, library, view,
                    StoryProjection.build(WORK, library.revision(), List.of(library.find(CHAPTER).find(library.find(CHAPTER).acceptedVersion())), view));
        });
        doAnswer(call -> { savedAudit = call.getArgument(0); return null; }).when(auditRows).insert(any());
        when(auditRows.pending(eq(WORK), nullable(String.class))).thenAnswer(call ->
                savedAudit != null && "PROPOSED".equals(savedAudit.state()) ? savedAudit : null);
        when(auditRows.list(eq(WORK), anyInt(), anyInt())).thenAnswer(call -> savedAudit == null ? List.of() : List.of(savedAudit));
        when(auditRows.find(eq(WORK), anyString())).thenAnswer(call -> savedAudit);
        when(auditRows.decide(eq(WORK), anyString(), anyString(), anyInt())).thenAnswer(call -> {
            var row = savedAudit;
            savedAudit = new MemoryCorrectionMapper.Row(row.work(), row.id(), row.conversation(), row.operation(), row.chapter(),
                    row.version(), row.position(), row.sourceHash(), row.revision(), row.memoryHash(), row.source(), row.review(),
                    row.note(), row.reviewText(), row.beforeJson(), row.afterJson(), call.getArgument(2), call.getArgument(3));
            return 1;
        });
        when(model.completeJson(anyString(), anyList(), eq(1024))).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            List<ChatMessage> input = call.getArgument(1);
            String text = input.get(1).content();
            String action = text.startsWith("确认") ? "CONFIRM" : text.startsWith("拒绝") ? "REJECT" : "PROPOSE_NOTE";
            var decision = json.createObjectNode().put("action", action).put("quote", text);
            if ("PROPOSE_NOTE".equals(action)) decision.put("chapterPosition", 1).putNull("correctionId");
            else decision.putNull("chapterPosition").put("correctionId", savedAudit.id());
            return new ModelCompletion(json.writeValueAsString(decision), "stop", false);
        });
        when(model.completeJson(anyString(), anyList(), eq(2048))).thenAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            return new ModelCompletion(json.writeValueAsString(Map.of("note", CORRECTED, "evidenceIds", List.of(evidenceId))), "stop", false);
        });
        reopen();
    }

    @Test void proposalShowsDiffAndSourceAndRejectionKeepsOriginal() {
        var proposal = turn("纠正第一章章节笔记，援军改道仍未证实");
        assertEquals("PROPOSED", proposal.code());
        assertTrue(proposal.text().contains(SOURCE));
        assertTrue(proposal.text().contains(CORRECTED));
        assertTrue(proposal.text().contains("许照已确认改道。"));
        assertFalse(audit().effective());
        assertEquals("许照已确认改道。", note().note());
        assertEquals("REJECTED", turn("拒绝纠正").code());
        assertEquals("许照已确认改道。", note().note());
        verify(noteRows, never()).correctNote(any(), anyString());
    }

    @Test void persistedProposalAndCorrectionRestoreWithFreshServicesAndRejectDuplicateConfirmation() {
        turn("纠正第一章章节笔记");
        String id = service.pending(WORK, CHAT).id();
        reopen();
        assertEquals(id, service.pending(WORK, CHAT).id());
        assertEquals("APPLIED", turn("确认这条笔记纠正").code());
        reopen();
        assertNull(service.pending(WORK, CHAT));
        assertTrue(audit().effective());
        assertEquals("许照已确认改道。", audit().correction().beforeNote().note());
        assertEquals(CORRECTED, note().note());
        assertEquals(CORRECTED, notes.forContinuation(WORK, library, List.of(original))
                .get(new Ref(CHAPTER, 1)).note());
        assertEquals(SOURCE, library.find(CHAPTER).find(1).content());
        assertThrows(RuntimeException.class, () -> turn("确认这条笔记纠正"));
        verify(noteRows, times(1)).correctNote(any(), anyString());
        verifyNoInteractions(structured);
    }

    @Test void proposalAgainstAnObsoleteNoteCannotStart() {
        basisCurrent = false;
        assertThrows(ResponseStatusException.class, () -> turn("纠正第一章章节笔记"));
        assertNull(savedAudit);
        verify(noteRows, never()).correctNote(any(), anyString());
    }

    @Test void adoptingAnotherVersionBeforeConfirmationExpiresTheProposal() {
        turn("纠正第一章章节笔记");
        library = library(version(2));
        assertEquals("STALE", turn("确认这条笔记纠正").code());
        assertFalse(audit().effective());
        assertEquals("STALE", audit().correction().state());
        verify(noteRows, never()).correctNote(any(), anyString());
    }

    @Test void unadoptedRevisionDoesNotChangeTheCorrectionSource() {
        turn("纠正第一章章节笔记");
        library = new Library(2, List.of(new Document(WORK, CHAPTER, 1, 1, 2, List.of(original, version(2)))));
        assertEquals("APPLIED", turn("确认这条笔记纠正").code());
        assertEquals(1, audit().correction().version());
        assertEquals(CORRECTED, note().note());
    }

    @Test void changingTheNoteAtTheSameAdoptedVersionExpiresTheProposal() {
        turn("纠正第一章章节笔记");
        writeNote("现行笔记已经更新。", "SUCCEEDED");
        assertEquals("STALE", turn("确认这条笔记纠正").code());
        assertEquals("现行笔记已经更新。", note().note());
        verify(noteRows, never()).correctNote(any(), anyString());
    }

    private void reopen() {
        var generator = new ChapterNoteGenerator(model);
        notes = new ChapterNoteService(noteRows, chapters, memory, commits, generator, false);
        service = new MemoryCorrectionService(new MySqlMemoryCorrectionStore(auditRows, mock(MySqlOperationJournal.class)),
                structured, recall, memory, commits, new ChatMemoryTurnInterpreter(model), null, notes, generator);
    }

    private MemoryCorrectionService.Outcome turn(String text) {
        messages.add(new ChatMessage("user", text));
        return service.execute(WORK, CHAT, UUID.randomUUID().toString(), List.copyOf(messages), ConversationMemory.window(messages),
                Supplier::get, outcome -> { messages.add(new ChatMessage("assistant", outcome.text())); return outcome; });
    }

    private ChapterNote note() { return notes.inspect(WORK, 1).note(); }
    private MemoryCorrectionService.Audit audit() { return service.history(WORK, 0, 1).get(0); }
    private void writeNote(String note, String state) {
        var result = new ChapterNote(note, List.of(new ChapterNote.Reference(evidenceId, 0, SOURCE.length())));
        savedNote = new ChapterMemoryMapper.Row(WORK, CHAPTER, 1, ChapterNote.PROTOCOL, 1, ChapterDigest.hash(original),
                state, 1, null, json.writeValueAsString(result), null);
    }
    private static Version version(int number) {
        return new Version(WORK, CHAPTER, number, "援军", SOURCE, "GENERATE", null, null, CHAT, 0,
                new Basis(1, 0, 1, List.of()), null);
    }
    private static Library library(Version source) {
        var versions = source.version() == 1 ? List.of(source) : List.of(version(1), source);
        return new Library(source.version(), List.of(new Document(WORK, CHAPTER, 1, source.version(), null, versions)));
    }
}
