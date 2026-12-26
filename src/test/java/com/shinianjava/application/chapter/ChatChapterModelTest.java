package com.shinianjava.application.chapter;

import com.shinianjava.llm.*;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.chapter.ChapterModels.*;
import org.junit.jupiter.api.Test;
import com.shinianjava.memory.chapter.ChapterNote;
import com.shinianjava.memory.chapter.ChapterDigest;
import com.shinianjava.memory.chapter.ChapterDigestView;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChatChapterModelTest {
    private final ModelClient client=mock(ModelClient.class);
    private final ChatChapterModel model=new ChatChapterModel(client,8192,262144);
    private final ChapterModel.Input input=new ChapterModel.Input(List.of(new ChatMessage("user","开始写第一章")),null,new Library(0,List.of()),new Display(null,null,0));
    @ParameterizedTest @ValueSource(strings={"{}","null","[]","{} {}",
        "{\"action\":\"ADOPT\",\"quote\":\"其他人的话\",\"reply\":null,\"explicitAdoption\":true,\"hasConditions\":false,\"hasRevisionRequest\":false,\"restoreVersion\":null}",
        "{\"action\":\"GENERATE\",\"quote\":\"开始写第一章\",\"reply\":\"已经保存\",\"explicitAdoption\":false,\"hasConditions\":false,\"hasRevisionRequest\":false,\"restoreVersion\":null}",
        "{\"action\":\"RESTORE\",\"quote\":\"开始写第一章\",\"reply\":null,\"explicitAdoption\":false,\"hasConditions\":false,\"hasRevisionRequest\":false,\"restoreVersion\":1.5}",
        "{\"action\":\"GENERATE\",\"action\":\"ADOPT\",\"quote\":\"开始写第一章\",\"reply\":null,\"explicitAdoption\":false,\"hasConditions\":false,\"hasRevisionRequest\":false,\"restoreVersion\":null}"})
    void rejectsInvalidActionStructureOrEvidence(String text) throws Exception {
        when(client.completeJson(anyString(),anyList())).thenReturn(new ModelCompletion(text,"stop",false));
        assertEquals(ModelCallException.Stage.CHAPTER_DECISION,assertThrows(ModelCallException.class,()->model.interpret(input)).stage());
    }
    @Test void latestAuthorIsExplicitAndHistoricalGenerationIsNotAcceptedAsEvidence() throws Exception {
        var messages=List.of(new ChatMessage("user","开始写第一章"),new ChatMessage("assistant","第一章已采用"),
                new ChatMessage("user","请续写第二章，不要采用"));
        var request=new ChapterModel.Input(messages,null,new Library(0,List.of()),new Display(null,null,0));
        when(client.completeJson(anyString(),anyList())).thenAnswer(call -> {
            List<ChatMessage> sent=call.getArgument(1);
            assertEquals(messages.get(2),sent.get(sent.size()-1),"本轮原话须是实际末尾用户消息");
            var payload=new tools.jackson.databind.ObjectMapper().readTree(sent.get(0).content());
            assertEquals(2,payload.path("currentAuthorMessageIndex").asInt());
            assertEquals(2,payload.path("memory").path("recent").size());
            assertEquals(messages.get(0).content(),payload.path("memory").path("recent").get(0).path("message").path("content").asString());
            return new ModelCompletion("""
                    {"action":"GENERATE","quote":"开始写第一章","reply":null,"explicitAdoption":false,
                     "hasConditions":false,"hasRevisionRequest":false,"restoreVersion":null}
                    ""","stop",false);
        });
        var failure=assertThrows(ModelCallException.class,()->model.interpret(request));
        assertEquals(ModelCallException.Stage.CHAPTER_DECISION,failure.stage());
        assertEquals(ModelCallException.FailureCode.INVALID_DECISION_EVIDENCE,failure.failureCode());
        verify(client,times(1)).completeJson(anyString(),anyList());
        verifyNoMoreInteractions(client);
    }
    @Test void currentContinuationQuoteIsAcceptedWithoutReinterpretingHistory() throws Exception {
        var request=new ChapterModel.Input(List.of(new ChatMessage("user","开始写第一章"),
                new ChatMessage("user","请续写第二章，不要采用")),null,new Library(0,List.of()),new Display(null,null,0));
        when(client.completeJson(anyString(),anyList())).thenReturn(new ModelCompletion("""
                {"action":"GENERATE","quote":"请续写第二章","reply":null,"explicitAdoption":false,
                 "hasConditions":false,"hasRevisionRequest":false,"restoreVersion":null}
                ""","stop",false));
        assertEquals(ChapterModel.Action.GENERATE,model.interpret(request).action());
    }
    @Test void chapterDecisionKeepsSelectedTextButOmitsOtherDrafts() throws Exception {
        var basis = new Basis(1,0,1,List.of());
        var old = new Version("work","chapter",1,"旧稿","旧稿正文".repeat(30000),"GENERATE",null,null,"chat",0,basis,null);
        var current = new Version("work","chapter",2,"新稿","正在审阅的正文","REVISE",1,null,"chat",1,basis,null);
        var doc = new Document("work","chapter",1,null,2,List.of(old,current));
        var request = new ChapterModel.Input(List.of(new ChatMessage("user","采用这版")),null,
                new Library(2,List.of(doc)),new Display("chapter",2,2));
        when(client.completeJson(anyString(),anyList())).thenAnswer(call -> {
            List<ChatMessage> sent = call.getArgument(1);
            var payload = new tools.jackson.databind.ObjectMapper().readTree(sent.get(0).content());
            assertEquals(2,payload.path("library").path("chapters").get(0).path("versions").size());
            assertEquals(current.content(),payload.path("selected").path("content").asString());
            assertFalse(sent.get(0).content().contains("旧稿正文"));
            return new ModelCompletion("""
                    {"action":"ADOPT","quote":"采用这版","reply":null,"explicitAdoption":true,
                     "hasConditions":false,"hasRevisionRequest":false,"restoreVersion":null}
                    ""","stop",false);
        });
        assertEquals(ChapterModel.Action.ADOPT,model.interpret(request).action());
    }
    @Test void preservesTheSelectedModelAndGenerationBudget() throws Exception {
        when(client.modelName()).thenReturn("relay-qwen-test");when(client.requestTimeoutMillis()).thenReturn(23000L);
        when(client.completeJson(anyString(),anyList(),eq(8192))).thenReturn(new ModelCompletion("{\"title\":\"来信\",\"content\":\"未来寄来的一封信。\"}","stop",false));
        var result=model.generate(input,new ChapterModel.Decision(ChapterModel.Action.GENERATE,"开始写第一章",null,false,false,false,null),List.of(),null,1);
        assertEquals("未来寄来的一封信。",result.content());assertEquals(new ModelInfo("relay-qwen-test",23000,8192,"chapter-generate-8+conversation-memory-1",new HistoryUsage("FULL_TEXT",List.of())),result.model());
    }
    @ParameterizedTest @ValueSource(strings={"length","tool_calls","content_filter"})
    void refusesNonCompleteTextAsAChapter(String finish) throws Exception {
        when(client.completeJson(anyString(),anyList(),eq(8192))).thenReturn(new ModelCompletion("{\"title\":\"来信\",\"content\":\"未完成\"}",finish,finish.equals("tool_calls")));
        assertEquals(ModelCallException.Stage.CHAPTER_GENERATION,assertThrows(ModelCallException.class,()->model.generate(input,
            new ChapterModel.Decision(ChapterModel.Action.GENERATE,"开始写第一章",null,false,false,false,null),List.of(),null,1)).stage());
    }
    @Test void refusesOversizedInputWithoutCallingTheModel(){
        var limited=new ChatChapterModel(client,8192,10);
        assertThrows(ModelCallException.class,()->limited.interpret(input));verifyNoInteractions(client);
    }
    @Test void compactHistoryKeepsImmediatePredecessorAndRejectsMissingMemory() throws Exception {
        var basis = new Basis(1,0,1,List.of());
        var older = new Version("work","old",1,"旧章","旧章长正文".repeat(2000),"GENERATE",null,null,"chat",0,basis,null);
        var recent = new Version("work","recent",1,"前章","前章完整正文","GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of(new Ref("old",1))),null);
        var limited = new ChatChapterModel(client,8192,6000);
        var decision = new ChapterModel.Decision(ChapterModel.Action.GENERATE,"开始写第一章",null,false,false,false,null);
        assertThrows(ModelCallException.class,()->limited.generate(input,decision,List.of(older,recent),null,3));
        verifyNoInteractions(client);
        var item = new com.shinianjava.memory.chapter.ChapterDigest.Item(
            com.shinianjava.memory.chapter.ChapterDigest.Kind.END_STATE,com.shinianjava.memory.chapter.ChapterDigest.Frame.NARRATED,
            "旧章结束",List.of(new com.shinianjava.memory.chapter.ChapterDigest.Evidence(0,6,"旧章长正文旧")));
        var digest = new com.shinianjava.memory.chapter.ChapterDigest("work","old",1,basis,
            com.shinianjava.memory.chapter.ChapterDigest.hash(older),com.shinianjava.memory.chapter.ChapterDigest.PROTOCOL,"fixed",List.of(item));
        var view = new com.shinianjava.memory.chapter.ChapterDigestView("work",0,List.of(
            new com.shinianjava.memory.chapter.ChapterDigestView.Entry(new Ref("old",1),1,"SUCCEEDED",1,null,digest)));
        var request = new ChapterModel.Input(input.messages(),null,input.library(),input.displayed(),input.memory(),view);
        when(client.completeJson(anyString(),anyList(),eq(8192))).thenAnswer(call->{
            List<ChatMessage> sent=call.getArgument(1);
            var payload=new tools.jackson.databind.ObjectMapper().readTree(sent.get(0).content());
            assertEquals("COMPACT",payload.path("historyMode").asString());
            assertEquals(1,payload.path("preceding").size());
            assertEquals(recent.content(),payload.path("preceding").get(0).path("content").asString());
            assertEquals(1,payload.path("earlierChapterSummaries").size());
            assertFalse(sent.get(0).content().contains(older.content()));
            return new ModelCompletion("{\"title\":\"续章\",\"content\":\"继续。\"}","stop",false);
        });
        var draft=limited.generate(request,decision,List.of(older,recent),null,3);
        assertEquals("COMPACT",draft.model().history().mode());
        assertEquals("SUMMARY",draft.model().history().sources().get(0).mode());
        assertEquals("FULL_TEXT",draft.model().history().sources().get(1).mode());
        verify(client,times(1)).completeJson(anyString(),anyList(),eq(8192));
    }
    @Test void continuationRecordsOnlyWhatReachedTheModel() throws Exception {
        var basis = new Basis(1, 0, 1, List.of());
        var older = new Version("work", "old", 1, "旧章", "旧章长正文".repeat(2000), "GENERATE", null, null, "chat", 0, basis, null);
        var recent = new Version("work", "recent", 1, "前章", "前章完整正文", "GENERATE", null, null, "chat", 0, basis, null);
        var ref = new Ref("old", 1);
        var sourceHash = ChapterDigest.hash(older);
        var item = new ChapterDigest.Item(ChapterDigest.Kind.END_STATE, ChapterDigest.Frame.NARRATED,
                "兼容摘要", List.of(new ChapterDigest.Evidence(0, 4, "旧章长正")));
        var digest = new ChapterDigest("work", "old", 1, basis, sourceHash, ChapterDigest.LEGACY_PROTOCOL, "fixed", List.of(item));
        var history = new ChapterDigestView("work", 0, List.of(new ChapterDigestView.Entry(ref, 1, "FAILED", 1, null, null, digest)));
        var note = new ChapterNote.Adopted("work", "old", 1, sourceHash, ChapterNote.PROTOCOL,
                "林岚称援军改道，尚未核实。", List.of(new ChapterNote.Reference("E01", 0, 4)));
        var oversized = new ChapterNote.Adopted("work", "old", 1, sourceHash, ChapterNote.PROTOCOL,
                "长".repeat(1300), note.evidence());
        var stale = new ChapterNote.Adopted("work", "old", 1, "wrong", ChapterNote.PROTOCOL, note.note(), note.evidence());
        var decision = new ChapterModel.Decision(ChapterModel.Action.GENERATE, "开始写第一章", null, false, false, false, null);
        var payloads = new java.util.ArrayList<tools.jackson.databind.JsonNode>();
        when(client.completeJson(anyString(), anyList(), eq(8192))).thenAnswer(call -> {
            List<ChatMessage> sent = call.getArgument(1);
            payloads.add(new tools.jackson.databind.ObjectMapper().readTree(sent.get(0).content()));
            return new ModelCompletion("{\"title\":\"续章\",\"content\":\"继续。\"}", "stop", false);
        });
        var limited = new ChatChapterModel(client, 8192, 3500);
        var withNote = new ChapterModel.Input(input.messages(), null, input.library(), input.displayed(), input.memory(), history, Map.of(ref, note));
        var preceding = List.of(older, recent);
        var draft = limited.generate(withNote, decision, preceding, null, 3);
        assertEquals(new HistorySource(ref, sourceHash, "NOTE", ChapterNote.PROTOCOL), draft.model().history().sources().get(0));
        assertEquals("FULL_TEXT", draft.model().history().sources().get(1).mode());
        assertEquals(note.note(), payloads.get(0).at("/earlierChapterSummaries/0/note").asText());
        assertFalse(payloads.get(0).toString().contains("兼容摘要"));
        assertEquals(recent.content(), payloads.get(0).at("/preceding/0/content").asText());

        for (var unavailable : List.of(stale, oversized)) {
            var fallback = new ChapterModel.Input(input.messages(), null, input.library(), input.displayed(), input.memory(), history, Map.of(ref, unavailable));
            var result = limited.generate(fallback, decision, preceding, null, 3);
            assertEquals(new HistorySource(ref, sourceHash, "SUMMARY", ChapterDigest.LEGACY_PROTOCOL), result.model().history().sources().get(0));
            assertEquals(ChapterDigest.LEGACY_PROTOCOL, payloads.get(payloads.size() - 1).at("/earlierChapterSummaries/0/protocol").asText());
        }
        var full = model.generate(withNote, decision, preceding, null, 3);
        assertEquals(List.of("FULL_TEXT", "FULL_TEXT"), full.model().history().sources().stream().map(HistorySource::mode).toList());
        assertTrue(payloads.get(payloads.size() - 1).path("earlierChapterSummaries").isEmpty());
    }

    @Test void fullTextIsPreferredAndOversizedBaseIsNeverTrimmed() throws Exception {
        when(client.completeJson(anyString(),anyList(),eq(8192))).thenAnswer(call->{
            List<ChatMessage> sent=call.getArgument(1);
            var payload=new tools.jackson.databind.ObjectMapper().readTree(sent.get(0).content());
            assertEquals("FULL_TEXT",payload.path("historyMode").asString());
            assertEquals("READY",payload.path("storyMemory").path("availability").asString());
            return new ModelCompletion("{\"title\":\"续章\",\"content\":\"继续。\"}","stop",false);
        });
        var decision=new ChapterModel.Decision(ChapterModel.Action.GENERATE,"开始写第一章",null,false,false,false,null);
        model.generate(input,decision,List.of(),null,1);
        clearInvocations(client);
        var base=new Version("work","chapter",1,"基础稿","不可裁剪".repeat(3000),"GENERATE",null,null,"chat",0,new Basis(1,0,1,List.of()),null);
        assertThrows(ModelCallException.class,()->new ChatChapterModel(client,8192,2000).generate(input,decision,List.of(),base,1));
        verifyNoInteractions(client);
    }
    @Test void optionalStoryProjectionCannotDisplaceFullProseThatFits() throws Exception {
        var basis=new Basis(1,0,1,List.of());
        var source=new Version("work","first",1,"首章","甲在城门休息。","GENERATE",null,null,"chat",0,basis,null);
        String id="00000000-0000-0000-0000-000000000001";
        var quote=new com.shinianjava.memory.chapter.ChapterDigest.Evidence(0,4,"甲在城门");
        var facts=new java.util.ArrayList<com.shinianjava.memory.story.StoryDelta.Fact>();
        for(int i=0;i<10;i++)facts.add(new com.shinianjava.memory.story.StoryDelta.Fact(com.shinianjava.memory.story.StoryDelta.Kind.STATE,id,"状态"+i,null,"长".repeat(200),com.shinianjava.memory.story.StoryDelta.Frame.NARRATED,null,com.shinianjava.memory.story.StoryDelta.Time.CURRENT,null,List.of(quote)));
        var story=new com.shinianjava.memory.story.StoryDelta(List.of(new com.shinianjava.memory.story.StoryDelta.Character(id,"甲",List.of(),List.of(quote))),facts);
        var digest=new com.shinianjava.memory.chapter.ChapterDigest("work","first",1,basis,com.shinianjava.memory.chapter.ChapterDigest.hash(source),com.shinianjava.memory.chapter.ChapterDigest.PROTOCOL,"fixed",List.of(),story);
        var history=new com.shinianjava.memory.chapter.ChapterDigestView("work",0,List.of(new com.shinianjava.memory.chapter.ChapterDigestView.Entry(new Ref("first",1),1,"SUCCEEDED",1,null,digest)));
        var request=new ChapterModel.Input(input.messages(),null,input.library(),input.displayed(),input.memory(),history);
        when(client.completeJson(anyString(),anyList(),eq(8192))).thenAnswer(call->{
            List<ChatMessage> sent=call.getArgument(1);var payload=new tools.jackson.databind.ObjectMapper().readTree(sent.get(0).content());
            assertEquals("FULL_TEXT",payload.path("historyMode").asString());
            assertEquals("OMITTED",payload.path("storyMemory").path("availability").asString());
            assertEquals(source.content(),payload.path("preceding").get(0).path("content").asString());
            return new ModelCompletion("{\"title\":\"续章\",\"content\":\"继续。\"}","stop",false);
        });
        new ChatChapterModel(client,8192,2000).generate(request,new ChapterModel.Decision(ChapterModel.Action.GENERATE,"开始写第一章",null,false,false,false,null),List.of(source),null,2);
    }
    @Test void jsonBudgetReachesTheActualCompatibleTransport() throws Exception {
        var request=new java.util.concurrent.atomic.AtomicReference<String>();
        var adapter=new com.shinianjava.llm.openai.ChatCompletionsClient(com.shinianjava.llm.config.ModelProfile.deepSeek("transport-test",1000),()->"test-only"){
            @Override protected String sendCompletionPayload(String payload,long timeout){request.set(payload);return "{\"choices\":[{\"message\":{\"content\":\"{}\"},\"finish_reason\":\"stop\"}]}";}
        };
        adapter.completeJson("返回JSON",List.of(new ChatMessage("user","生成正文")),8192);
        var actual=new tools.jackson.databind.ObjectMapper().readTree(request.get());
        assertEquals(8192,actual.path("max_tokens").asInt());assertEquals("json_object",actual.path("response_format").path("type").asString());
    }
}
