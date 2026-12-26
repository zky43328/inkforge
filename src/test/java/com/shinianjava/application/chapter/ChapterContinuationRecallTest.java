package com.shinianjava.application.chapter;

import com.shinianjava.agent.context.WritingContext;
import com.shinianjava.application.memory.ChapterMemoryService;
import com.shinianjava.application.memory.ChapterNoteService;
import com.shinianjava.application.persistence.OperationJournal;
import com.shinianjava.application.persistence.WorkCommitBoundary;
import com.shinianjava.application.publication.WritingContextService;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.ModelCompletion;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.chapter.ChapterDigestView;
import com.shinianjava.memory.chapter.ChapterNote;
import com.shinianjava.writing.chapter.ChapterModels.*;
import com.shinianjava.writing.chapter.ChapterSourceRange;
import com.shinianjava.writing.chapter.storage.ChapterStore;
import com.shinianjava.writing.outline.OutlineReviewSnapshot;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.outline.OutlineVersionStatus;
import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChapterContinuationRecallTest {
    private static final String WORK = "work";
    private static final String CHAT = "chat";
    private static final String EXCERPT = "许照把铜钥匙放进废沙漏。";
    private static final String AUTHOR = "续写第三章，用闸钥。";
    private static final String CLARIFICATION = "请确认铜钥匙最后放在什么地方。";
    private static final ObjectMapper JSON = new ObjectMapper();
    private final ModelClient client = mock(ModelClient.class);
    private final ChatChapterModel generator = new ChatChapterModel(client, 8192, 8500);
    private final Basis basis = new Basis(1, 0, 1, List.of());
    private final Ref olderRef = new Ref("older", 1);
    private final Version older = new Version(WORK, "older", 1, "雨夜", EXCERPT + "🗝" + "雨落屋檐。".repeat(1200),
            "GENERATE", null, null, CHAT, 0, basis, null);
    private final Version latest = new Version(WORK, "latest", 1, "议事", "周简握笔等令。", "GENERATE", null, null, CHAT, 0,
            new Basis(1, 0, 1, List.of(olderRef)), null);
    private final Library library = new Library(4, List.of(new Document(WORK,"older",1,1,null,List.of(older)),
            new Document(WORK,"latest",2,1,null,List.of(latest))));
    private final String hash = ChapterDigest.hash(older);
    private final Display display = new Display(null,null,4);
    private final ChapterDigest.Item item = new ChapterDigest.Item(ChapterDigest.Kind.END_STATE, ChapterDigest.Frame.NARRATED,
            "铜钥匙在废沙漏", List.of(new ChapterDigest.Evidence(0, EXCERPT.length(), EXCERPT)));
    private final ChapterDigest digest = new ChapterDigest(WORK,"older",1,basis,hash,ChapterDigest.LEGACY_PROTOCOL,"fixture",List.of(item));
    private final ChapterDigestView history = new ChapterDigestView(WORK,4,List.of(new ChapterDigestView.Entry(olderRef,1,"SUCCEEDED",1,null,digest)));
    private final ChapterNote.Adopted note = note(0, EXCERPT.length());

    private ChapterNote.Adopted note(int start,int end) {
        return new ChapterNote.Adopted(WORK,"older",1,hash,ChapterNote.PROTOCOL,"铜钥匙藏了起来。",
                List.of(new ChapterNote.Reference("E01",start,end)));
    }

    private WritingContext context(String chapter) {
        var outline = new OutlineVersion(WORK,1,"物件：铜钥匙（别名：闸钥）\n第二章 议事\n第三章 " + chapter,
                OutlineVersionStatus.ACCEPTED,0);
        var skill = new PlatformSelection.SkillBinding("skill","1","0".repeat(64),
                List.of(new PlatformSelection.Resource("skill.md","0".repeat(64),1)));
        return new WritingContext("READY",null,outline,new WorkRequirementSnapshot(WORK,0,List.of()),
                new PlatformSelection(WORK,1,"platform","profile",skill,1,0,
                        new PlatformSelection.Source("OPTION",CHAT,null,"select")),null,new WritingContext.Basis(WORK,1,0,1,skill));
    }

    private ChapterModel.Decision decision(String author) {
        return new ChapterModel.Decision(ChapterModel.Action.GENERATE,author,null,false,false,false,null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"NOTE", "SUMMARY", "BOTH"})
    void aliasTriggersLocatorsButSendsOneAdoptedRange(String locators) throws Exception {
        boolean withNote = !locators.equals("SUMMARY");
        boolean withSummary = !locators.equals("NOTE");
        var input = new ChapterModel.Input(List.of(new ChatMessage("user",AUTHOR)),context("出发"),library,display,null,
                withSummary ? history : null,withNote ? Map.of(olderRef,note) : Map.of());
        when(client.completeJson(anyString(),anyList(),eq(8192))).thenAnswer(call -> {
            List<ChatMessage> sent = call.getArgument(1);
            var payload = JSON.readTree(sent.get(0).content());
            assertEquals("COMPACT",payload.path("historyMode").asText());
            assertEquals(withNote ? ChapterNote.PROTOCOL : ChapterDigest.LEGACY_PROTOCOL,
                    payload.at("/earlierChapterSummaries/0/protocol").asText());
            assertEquals(latest.content(),payload.at("/preceding/0/content").asText());
            assertEquals(2,sent.size(),"物件位置没有转述线索，不追加口信提示");
            assertEquals(1,payload.at("/sourceRecall/excerpts").size());
            assertEquals(EXCERPT,payload.at("/sourceRecall/excerpts/0/content").asText());
            assertFalse(payload.at("/sourceRecall/incomplete").asBoolean());
            assertFalse(sent.get(0).content().contains("雨落屋檐"));
            return new ModelCompletion("{\"title\":\"出发\",\"content\":\"周简去取钥匙。\"}","stop",false);
        });
        var usage = generator.generate(input,decision(AUTHOR),List.of(older,latest),null,3).model().history();
        var modes = locators.equals("BOTH") ? List.of("NOTE","SUMMARY") : List.of(locators);
        assertEquals(List.of(new RecallMatch(olderRef,modes)),usage.recallMatches());
        assertEquals(List.of(new SourceRange(olderRef,hash,0,EXCERPT.length())),usage.recallReads());
        assertEquals(usage,JSON.readValue(JSON.writeValueAsString(usage),HistoryUsage.class));
        assertTrue(JSON.readValue("{\"mode\":\"COMPACT\",\"sources\":[]}",HistoryUsage.class).recallReads().isEmpty());
        verify(client,times(1)).completeJson(anyString(),anyList(),eq(8192));
    }

    @Test void addsPlainTextWordingCuesWithoutReplacingAdoptedSourceOrAuthorMessage() throws Exception {
        String source = "林岚对许照说：“我只听送信人说援军改道。”她没见过军报，许照也没有第二个消息来源。";
        var first = new Version(WORK,"older",1,"雨夜",source + "雨落屋檐。".repeat(1200),"GENERATE",null,null,CHAT,0,basis,null);
        var adopted = new Library(4,List.of(new Document(WORK,"older",1,1,null,List.of(first)),library.chapters().get(1)));
        var note = new ChapterNote.Adopted(WORK,"older",1,ChapterDigest.hash(first),ChapterNote.PROTOCOL,"林岚带来口信。",
                List.of(new ChapterNote.Reference("E01",0,source.length())));
        String author = "续写第三章，用林岚的口信决定是否封门。";
        var authorMessage = new ChatMessage("user",author);
        var input = new ChapterModel.Input(List.of(authorMessage),context("取军令\n角色：林岚"),adopted,display,null,null,Map.of(olderRef,note));
        var sentMessages = new AtomicReference<List<ChatMessage>>();
        when(client.completeJson(anyString(),anyList(),eq(8192))).thenAnswer(call -> {
            sentMessages.set(call.getArgument(1));
            return new ModelCompletion("{\"title\":\"军令\",\"content\":\"离线占位稿。\"}","stop",false);
        });
        var wide = generator.generate(input,decision(author),List.of(first,latest),null,3);
        var sent = sentMessages.get();
        assertEquals(3,sent.size());
        assertEquals(authorMessage,sent.get(2));
        assertEquals(source,JSON.readTree(sent.get(0).content()).at("/sourceRecall/excerpts/0/content").asText());
        assertTrue(sent.get(1).content().contains("林岚对许照说：“我只听送信人说"));
        assertTrue(sent.get(1).content().contains("她没见过军报"));
        assertTrue(sent.get(1).content().contains("许照也没有第二个消息来源"));
        assertTrue(sent.get(1).content().contains("消息来源是否在本场交代，由叙事视角、节奏和作者要求决定"));
        assertTrue(sent.get(1).content().contains("偶遇或新线索自然揭晓"));
        assertTrue(wide.model().promptVersion().endsWith("+recall-wording-2"));

        int evidenceOnlyBudget = sent.get(0).content().getBytes(StandardCharsets.UTF_8).length
                + author.getBytes(StandardCharsets.UTF_8).length;
        var tight = new ChatChapterModel(client,8192,evidenceOnlyBudget).generate(input,decision(author),List.of(first,latest),null,3);
        assertEquals(List.of(sent.get(0),authorMessage),sentMessages.get());
        assertEquals(wide.model().history(),tight.model().history());
        assertFalse(tight.model().promptVersion().contains("recall-wording"));
    }

    @Test void noLiteralMatchKeepsExistingCompactInput() throws Exception {
        String author = "续写第三章。";
        var input = new ChapterModel.Input(List.of(new ChatMessage("user",author)),context("巡城"),library,display,null,
                history,Map.of(olderRef,note));
        when(client.completeJson(anyString(),anyList(),eq(8192))).thenAnswer(call -> {
            List<ChatMessage> sent = call.getArgument(1);
            var payload=JSON.readTree(sent.get(0).content());
            assertTrue(payload.path("sourceRecall").isMissingNode());
            assertEquals(ChapterNote.PROTOCOL,payload.at("/earlierChapterSummaries/0/protocol").asText());
            return new ModelCompletion("{\"title\":\"巡城\",\"content\":\"周简上了城楼。\"}","stop",false);
        });
        var usage = generator.generate(input,decision(author),List.of(older,latest),null,3).model().history();
        assertTrue(usage.recallMatches().isEmpty());
        assertTrue(usage.recallReads().isEmpty());
    }

    @Test void invalidRangeCannotBeSentAndMissingEvidenceAllowsAQuestion() throws Exception {
        int split = EXCERPT.length() + 1;
        assertThrows(IllegalArgumentException.class,() -> ChapterSourceRange.read(older,split,2));
        var range = ChapterSourceRange.read(older,0,split);
        assertEquals(EXCERPT,range.content());
        var input = new ChapterModel.Input(List.of(new ChatMessage("user",AUTHOR)),context("出发"),library,display,null,
                null,Map.of(olderRef,note(split,split+2)));
        when(client.completeJson(anyString(),anyList(),eq(8192))).thenAnswer(call -> {
            List<ChatMessage> sent = call.getArgument(1);
            var payload = JSON.readTree(sent.get(0).content());
            assertTrue(payload.at("/sourceRecall/incomplete").asBoolean());
            assertTrue(payload.at("/sourceRecall/excerpts").isEmpty());
            return new ModelCompletion(JSON.writeValueAsString(Map.of("clarification",CLARIFICATION)),"stop",false);
        });
        var draft = generator.generate(input,decision(AUTHOR),List.of(older,latest),null,3);
        assertEquals(List.of(new RecallMatch(olderRef,List.of("NOTE"))),draft.model().history().recallMatches());
        assertTrue(draft.model().history().recallReads().isEmpty());
        assertNull(draft.content());
        assertEquals(CLARIFICATION,draft.clarification());
    }

    @Test void currentOutlineCanTriggerLookupButUnadoptedVersionCannotBeRead() {
        String author = "续写第三章。";
        var messages = List.of(new ChatMessage("user",author));
        var input = new ChapterModel.Input(messages,context("取铜钥匙"),library,display,null,history,Map.of());
        assertEquals(List.of(new RecallMatch(olderRef,List.of("SUMMARY"))),
                ChapterContinuationRecall.locate(input,List.of(older,latest),3,author).matches());
        var draftLibrary = new Library(4,List.of(new Document(WORK,"older",1,null,1,List.of(older)),library.chapters().get(1)));
        var draftInput = new ChapterModel.Input(messages,input.context(),draftLibrary,display,null,history,Map.of(olderRef,note));
        var result = ChapterContinuationRecall.locate(draftInput,List.of(older,latest),3,author);
        assertTrue(result.matches().isEmpty());
        assertTrue(result.excerpts().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"source", "note", "clarify"})
    void commitRechecksUsedSourcesOrSavesOnlyTheQuestion(String outcome) throws Exception {
        var store = mock(ChapterStore.class);
        var journal = mock(OperationJournal.class);
        var contexts = mock(WritingContextService.class);
        var chats = mock(WorkConversationService.class);
        var outlines = mock(OutlineVersionService.class);
        var memory = mock(ChapterMemoryService.class);
        var notes = mock(ChapterNoteService.class);
        var model = mock(ChapterModel.class);
        WorkCommitBoundary commits = new WorkCommitBoundary() {
            @Override public <T> T inWork(String work,Supplier<T> commit) { return commit.get(); }
        };
        var service = new ChapterService(store,commits,journal,contexts,chats,outlines,model);
        service.useMemory(memory);
        service.useNotes(notes);
        var context = context("取闸钥");
        var messages = List.of(new ChatMessage("user",AUTHOR));
        var current = new AtomicReference<>(library);
        var currentNotes = new AtomicReference<>(Map.of(olderRef,note));
        when(store.read(WORK)).thenAnswer(call -> current.get());
        when(notes.forContinuation(WORK,library,List.of(older))).thenAnswer(call -> currentNotes.get());
        when(memory.read(WORK,library)).thenReturn(history);
        when(memory.inspect(WORK,library)).thenReturn(history);
        when(contexts.prepare(WORK,CHAT)).thenReturn(context);
        when(chats.getMessages(WORK,CHAT)).thenReturn(messages);
        when(outlines.freezeReview(WORK)).thenReturn(new OutlineReviewSnapshot(WORK,List.of(context.outline())));
        when(contexts.commitIfCurrent(eq(WORK),eq(CHAT),eq(context),any())).thenAnswer(call -> ((Supplier<?>)call.getArgument(3)).get());
        when(chats.commitIfMessagesUnchanged(eq(WORK),eq(CHAT),eq(messages),any())).thenAnswer(call -> ((Supplier<?>)call.getArgument(3)).get());
        when(journal.execute(eq("CHAPTER"),eq(WORK),eq(CHAT),eq("turn"),any(),eq(0),eq(ChapterService.Result.class),any()))
                .thenAnswer(call -> ((Supplier<?>)call.getArgument(7)).get());
        when(journal.checkpoint(any())).thenAnswer(call -> call.getArgument(0));
        when(model.interpret(any())).thenReturn(decision(AUTHOR));
        when(model.generate(any(),any(),anyList(),isNull(),eq(3))).thenAnswer(call ->
                generator.generate(call.getArgument(0),call.getArgument(1),call.getArgument(2),null,3));
        when(client.completeJson(anyString(),anyList(),eq(8192))).thenAnswer(call -> {
            List<ChatMessage> sent = call.getArgument(1);
            assertEquals(EXCERPT,JSON.readTree(sent.get(0).content()).at("/sourceRecall/excerpts/0/content").asText());
            if (outcome.equals("source")) {
                var other = new Version(WORK,"older",1,"不同正文","改过了", "GENERATE",null,null,CHAT,0,basis,null);
                current.set(new Library(library.revision(),List.of(new Document(WORK,"older",1,1,null,List.of(other)),library.chapters().get(1))));
            }
            if (outcome.equals("note")) currentNotes.set(Map.of());
            return new ModelCompletion(outcome.equals("clarify") ? JSON.writeValueAsString(Map.of("clarification",CLARIFICATION)) :
                    "{\"title\":\"出发\",\"content\":\"周简去取钥匙。\"}","stop",false);
        });
        var command = new ChapterService.Command("turn",0,display);
        if (outcome.equals("clarify")) {
            var result = service.execute(WORK,CHAT,command);
            assertEquals(CLARIFICATION,result.reply());
            assertEquals(List.of(new SourceRange(olderRef,hash,0,EXCERPT.length())),result.clarificationHistory().recallReads());
            verify(chats).addAssistantMessage(WORK,CHAT,1,CLARIFICATION);
        } else {
            var conflict = assertThrows(ResponseStatusException.class,() -> service.execute(WORK,CHAT,command));
            assertEquals(409,conflict.getStatusCode().value());
            assertTrue(conflict.getReason().contains(outcome.equals("source") ? "采用版原文" : "章节笔记"));
            verify(chats,never()).addAssistantMessage(anyString(),anyString(),anyInt(),anyString());
        }
        verify(store,never()).append(anyString(),any(),nullable(String.class),anyString(),anyInt(),anyString(),
                anyString(),anyString(),any(),any(),any(),anyList());
    }
}
