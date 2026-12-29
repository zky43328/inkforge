package com.shinianjava.application.publication;

import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.toolcalling.*;
import com.shinianjava.application.discussion.creation.*;
import com.shinianjava.application.outline.generation.*;
import com.shinianjava.application.discussion.OutlineDiscussionGenerator;
import com.shinianjava.application.requirement.*;
import com.shinianjava.application.requirement.change.*;
import com.shinianjava.agent.routing.studio.StudioIntentInterpreter;
import com.shinianjava.agent.routing.outline.classification.OutlineIntentInterpreter;
import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.agent.routing.platform.*;
import com.shinianjava.writing.outline.*;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.conversation.service.WorkConversationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
class DialogueStudioTest {
    static final Path STORAGE;
    static { try {
        STORAGE=Files.createTempDirectory("shinian-dialogue-tests-");
        Path clean=STORAGE.resolve("references/悬疑/清洗稿");
        Files.createDirectories(clean);
        Files.writeString(clean.resolve("虚构灯塔.txt"),"退休守塔人发现一封旧信，信中的时间与现实不符。");
    } catch(Exception e){throw new ExceptionInInitializerError(e);} }
    @DynamicPropertySource static void storage(DynamicPropertyRegistry p) {
        p.add("agent.cases.root",()->STORAGE.resolve("references").toString());
        p.add("storage.snapshot-file",()->STORAGE.resolve("snapshot.json").toString());
        p.add("storage.stories-file",()->STORAGE.resolve("stories.json").toString());
        p.add("storage.candidates-file",()->STORAGE.resolve("candidates.json").toString());
    }
    @Autowired WebApplicationContext context;
    @Autowired WorkService works;
    @Autowired WorkConversationService conversations;
    @MockitoBean ModelClient model;
    @MockitoBean CreativeTurnInterpreter creative;
    @MockitoBean FirstOutlineGenerator generator;
    @MockitoBean StudioIntentInterpreter domains;
    @MockitoBean OutlineIntentInterpreter outlineIntents;
    @MockitoBean OutlineRevisionGenerator revisions;
    @MockitoBean OutlineDiscussionGenerator discussions;
    @MockitoBean PlatformSelectionInterpreter platforms;
    @MockitoBean RequirementAnswerInterpreter requirementAnswers;
    @Autowired OutlineVersionService outlines;
    @Autowired WorkRequirementService requirements;
    @Autowired com.shinianjava.application.outline.session.OutlineReviewSessionService reviewSessions;
    MockMvc mvc;
    final JsonMapper json=new JsonMapper();
    @BeforeEach void defaults() {
        mvc=MockMvcBuilders.webAppContextSetup(context).build();
        when(domains.interpret(any())).thenAnswer(call->{StudioIntentInterpreter.Input i=call.getArgument(0);if(i==null)return null;
            return new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.OUTLINE_REVIEW,i.messages().get(i.messages().size()-1).content(),null);});
        when(outlineIntents.interpret(any(),any())).thenAnswer(c->outlineIntents.interpret(c.getArgument(0)));
    }
    @Test void oneChatRequestAppendsTheAuthorAndRoutesDiscussionAndReplaysWithoutAnotherMessage() throws Exception {
        var w=works.create("未来的信"); var c=conversations.create(w.id());
        when(creative.interpret(any())).thenReturn(new CreativeTurnDecision("creative-turn-v2",
                CreativeTurnDecision.Action.ASK_DETAILS,"测试","你希望什么结局？",List.of(),List.of(),List.of()));
        when(model.complete(anyString(),anyList(),anyInt())).thenReturn(
                new com.shinianjava.llm.ModelCompletion("你希望什么结局？","stop",false));
        var mvc=MockMvcBuilders.webAppContextSetup(context).build();
        String url="/works/"+w.id()+"/conversations/"+c.id()+"/turns";
        String body="{\"operationId\":\"first\",\"content\":\"我想写来自未来的信\",\"expectedMessageCount\":0,\"displayedOutlineVersion\":null}";
        mvc.perform(post(url).contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.messages.length()").value(2))
                .andExpect(jsonPath("$.messages[1].content").value("你希望什么结局？"));
        mvc.perform(post(url).contentType("application/json").content(body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(2));
        verify(creative,times(1)).interpret(any()); verify(model,times(1)).complete(anyString(),anyList(),anyInt());
    }

    String[] fixture(boolean accepted) {
        var w=works.create("测试作品");var c=conversations.create(w.id());
        conversations.addUserMessage(w.id(),c.id(),"创作灵感");outlines.createPending(w.id(),"第一版大纲",0);
        if(accepted)outlines.accept(w.id(),1);
        return new String[]{w.id(),c.id()};
    }
    String prefix(String[] f){return "/works/"+f[0]+"/conversations/"+f[1];}
    String body(String id,String text,int count,Integer version)throws Exception {
        return json.writeValueAsString(new com.shinianjava.application.studio.StudioTurnRequest(id,text,count,version));
    }
    OutlineUnderstanding intent(OutlineRoutingInput input,OutlineUnderstanding.Type type,String revision) {
        return new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION,OutlineUnderstanding.Status.UNDERSTOOD,
                List.of(new OutlineUnderstanding.Intent(type,input.targetRef(),List.of(new OutlineUnderstanding.Evidence(input.messageRef(),input.userMessage())))),
                OutlineUnderstanding.Relation.SINGLE,revision,null,.99);
    }
    @Test void adoptionUsesTheExistingV2PolicyAndAsksForPlatformInTheSameHistory()throws Exception {
        var f=fixture(false);
        when(outlineIntents.interpret(any())).thenAnswer(c->intent(c.getArgument(0),OutlineUnderstanding.Type.ACCEPT_OUTLINE,null));
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("accept","我满意，就采用这版",1,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outlines[0].status").value("ACCEPTED"))
                .andExpect(jsonPath("$.messages[2].content").value(org.hamcrest.Matchers.containsString("平台")))
                .andExpect(jsonPath("$.stage").value("SELECT_PLATFORM"));
        assertNull(publicationSelection(f));verify(outlineIntents,times(1)).interpret(any());verifyNoInteractions(model);
    }
    Object publicationSelection(String[] f)throws Exception {
        return json.readTree(mvc.perform(get(prefix(f)+"/dialogue")).andReturn().getResponse().getContentAsString()).path("publication").get("selection").isNull()?null:"selected";
    }
    @Test void platformAnswerUsesTheExistingInterpreterAndPersistsTheAssistantReply()throws Exception {
        var f=fixture(true);
        when(domains.interpret(any())).thenReturn(new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.PLATFORM_SELECTION,"知乎女频",null));
        when(platforms.interpret(any())).thenAnswer(c->{PlatformSelectionInput i=c.getArgument(0);return new PlatformSelectionDecision(
                PlatformSelectionDecision.Action.SELECT,"zhihu_yanxuan_female","作者选择",List.of(new PlatformSelectionDecision.Evidence(i.sourceMessageIndex(),"知乎女频")));});
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("platform","知乎女频",1,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.publication.selection.profileId").value("zhihu_yanxuan_female"))
                .andExpect(jsonPath("$.messages.length()").value(3));
        verifyNoInteractions(outlineIntents);verify(platforms,times(1)).interpret(any());
    }
    @Test void revisionCreatesAPendingVersionAndKeepsTheAcceptedOne()throws Exception {
        var f=fixture(true);
        when(outlineIntents.interpret(any())).thenAnswer(c->intent(c.getArgument(0),OutlineUnderstanding.Type.REQUEST_OUTLINE_REVISION,"第二幕增加误会"));
        when(revisions.generate(any(),any())).thenReturn("第二幕有误会的完整新大纲");
        when(discussions.generate(any(),any())).thenReturn("修订稿在第二幕加入误会，人物选择仍保留原来的方向。");
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("revise","第二幕增加误会",1,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outlines[0].status").value("ACCEPTED"))
                .andExpect(jsonPath("$.outlines[1].status").value("PENDING_REVIEW"));
        assertEquals(1,outlines.getCurrentAccepted(f[0]).version());
    }

    @Test void revisionReplyUsesActualOldAndNewTextThenReportsCommittedVersionAndReplaysOnce()throws Exception {
        var w=works.create("名字反差的虚构故事");var c=conversations.create(w.id());var f=new String[]{w.id(),c.id()};
        conversations.addUserMessage(w.id(),c.id(),"旧设定");
        outlines.createPending(w.id(),"男性角色黑曜掌管书院。",0);outlines.accept(w.id(),1);
        String author="把男性角色名字改得软甜一些，保留他掌管书院的身份。";
        String candidate="男性角色桃酥掌管书院。";
        String feedback="你要的是名字柔软、身份强势的反差。修订稿把黑曜改为桃酥，掌管书院的身份保留。";
        when(outlineIntents.interpret(any())).thenAnswer(call->intent(call.getArgument(0),OutlineUnderstanding.Type.REQUEST_OUTLINE_REVISION,author));
        when(revisions.generate(any(),any())).thenReturn(candidate);
        var actual=new com.shinianjava.application.discussion.DeepSeekOutlineDiscussionGenerator(model);
        when(discussions.generate(any(),any())).thenAnswer(call->actual.generate(call.getArgument(0),call.getArgument(1)));
        when(model.chat(anyString(),anyList())).thenAnswer(call->{
            List<com.shinianjava.conversation.model.ChatMessage> messages=call.getArgument(1);
            var payload=json.readTree(messages.get(0).content());
            assertEquals("男性角色黑曜掌管书院。",payload.path("outline").path("content").asString());
            assertEquals(candidate,payload.path("revisedOutlineContent").asString());
            assertEquals("REVISE",payload.path("responseBoundary").path("action").asString());
            assertEquals(author,messages.get(messages.size()-1).content());
            assertEquals(1,outlines.getHistory(w.id()).size(),"反馈模型调用时新稿尚未保存");
            return feedback;
        });
        String request=body("rename-feedback",author,1,1);
        for(int i=0;i<2;i++)mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(request))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.messages[2].content").value(feedback+"\n\n已生成第 2 版待审大纲，可在「大纲」中审阅；旧版本保留，尚未采用。"));
        var order=inOrder(revisions,discussions);order.verify(revisions).generate(any(),any());order.verify(discussions).generate(any(),any());
        verify(model,times(1)).chat(anyString(),anyList());
        assertEquals(2,outlines.getHistory(w.id()).size());assertEquals(candidate,outlines.getLatestPending(w.id()).content());
        assertEquals(1,outlines.getCurrentAccepted(w.id()).version());assertEquals(3,conversations.getMessages(w.id(),c.id()).size());
    }

    @ParameterizedTest @ValueSource(strings={"transport","blank","truncated"})
    void failedRevisionReplyKeepsOldVersionAndReplayDoesNotGenerateAgain(String failure)throws Exception {
        var f=fixture(true);
        when(outlineIntents.interpret(any())).thenAnswer(call->intent(call.getArgument(0),OutlineUnderstanding.Type.REQUEST_OUTLINE_REVISION,"改名字"));
        when(revisions.generate(any(),any())).thenReturn("候选修订稿");
        when(discussions.generate(any(),any())).thenAnswer(call->{
            if(failure.equals("blank"))return " ";
            throw com.shinianjava.llm.ModelCallException.diagnosed(failure.equals("transport")
                    ?com.shinianjava.llm.ModelCallException.FailureCode.MODEL_TRANSPORT_FAILED
                    :com.shinianjava.llm.ModelCallException.FailureCode.OUTPUT_TRUNCATED,"fixed failure");
        });
        String request=body("failed-revision-reply","改名字",1,1);
        for(int i=0;i<2;i++)mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(request))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("FAILED"))
                .andExpect(jsonPath("$.messages.length()").value(2));
        assertEquals(1,outlines.getHistory(f[0]).size());assertEquals(1,outlines.getCurrentAccepted(f[0]).version());
        verify(revisions,times(1)).generate(any(),any());verify(discussions,times(1)).generate(any(),any());
        doReturn("修订稿调整了名字。").when(discussions).generate(any(),any());
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("retry-revision-reply","继续改名字",2,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.outlines.length()").value(2));
    }

    @ParameterizedTest @ValueSource(strings={"messages","requirements","outline"})
    void basisChangesWhileExplainingCandidateRejectBothCandidateAndOldReply(String change)throws Exception {
        var f=fixture(true);
        when(outlineIntents.interpret(any())).thenAnswer(call->intent(call.getArgument(0),OutlineUnderstanding.Type.REQUEST_OUTLINE_REVISION,"改名字"));
        when(revisions.generate(any(),any())).thenReturn("不应保存的候选修订稿");
        when(discussions.generate(any(),any())).thenAnswer(call->{
            switch(change){
                case "messages" -> conversations.addUserMessage(f[0],f[1],"等等，先不改");
                case "requirements" -> requirements.confirm(f[0],"ending","悬念",f[1],1);
                case "outline" -> outlines.createPending(f[0],"并发的新大纲",1);
            }
            return "不应保存的过期回复";
        });
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("stale-revision-reply","结局悬念，改名字",1,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("FAILED"))
                .andExpect(jsonPath("$.error.code").value("BASIS_CHANGED"));
        assertTrue(outlines.getHistory(f[0]).stream().noneMatch(o->o.content().contains("不应保存")));
        assertTrue(conversations.getMessages(f[0],f[1]).stream().noneMatch(m->m.role().equals("assistant")));
        assertEquals(1,outlines.getCurrentAccepted(f[0]).version());
    }

    @Test void changedBasisAfterRevisionSkipsTheExtraReplyCall()throws Exception {
        var f=fixture(false);
        when(outlineIntents.interpret(any())).thenAnswer(call->intent(call.getArgument(0),OutlineUnderstanding.Type.REQUEST_OUTLINE_REVISION,"改名字"));
        when(revisions.generate(any(),any())).thenAnswer(call->{conversations.addUserMessage(f[0],f[1],"先停一下");return "过期候选稿";});
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("stale-before-summary","改名字",1,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("FAILED"));
        verifyNoInteractions(discussions);assertEquals(1,outlines.getHistory(f[0]).size());
    }

    @Test void suppliedRevisionIsExplainedWithoutCallingTheRevisionGenerator() {
        var f=fixture(false);conversations.addUserMessage(f[0],f[1],"以这份稿为准改名");
        when(outlineIntents.interpret(any())).thenAnswer(call->intent(call.getArgument(0),OutlineUnderstanding.Type.REQUEST_OUTLINE_REVISION,"改名"));
        when(discussions.generate(any(),any())).thenAnswer(call->{
            com.shinianjava.application.discussion.OutlineDiscussionInput input=call.getArgument(0);
            assertEquals("作者提供的完整修订稿",input.revisedOutlineContent());return "修订稿采用了你提供的人名。";
        });
        var result=reviewSessions.review(f[0],f[1],new com.shinianjava.application.outline.ReviewOutlineConversationRequest(
                1,"作者提供的完整修订稿","supplied-revision",1,null));
        assertTrue(result.assistantMessage().content().contains("采用了你提供的人名"));
        assertEquals("作者提供的完整修订稿",result.review().changedVersion().content());
        verifyNoInteractions(revisions);assertNull(outlines.getCurrentAccepted(f[0]));
    }
    @Test void clarificationIsARealMessageAndItsAnswerWindowStillWorks()throws Exception {
        var f=fixture(false);
        when(outlineIntents.interpret(any())).thenAnswer(c->{OutlineRoutingInput i=c.getArgument(0);
            if(i.clarification()!=null)return intent(i,OutlineUnderstanding.Type.REQUEST_OUTLINE_REVISION,"改成悲剧");
            return new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION,OutlineUnderstanding.Status.AMBIGUOUS,
                    List.of(new OutlineUnderstanding.Intent(OutlineUnderstanding.Type.UNKNOWN,null,List.of(new OutlineUnderstanding.Evidence(i.messageRef(),i.userMessage())))),
                    OutlineUnderstanding.Relation.SINGLE,null,OutlineUnderstanding.Ambiguity.UNSPECIFIED,.5);});
        when(revisions.generate(any(),any())).thenReturn("悲剧版完整大纲");
        when(discussions.generate(any(),any())).thenReturn("你希望怎样调整这一版？比如结局的情绪，还是人物的选择？");
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("unclear","再改一下",1,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stage").value("CLARIFY_OUTLINE"))
                .andExpect(jsonPath("$.messages.length()").value(3));
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("answer","我想改成悲剧",3,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.outlines.length()").value(2));
        verify(domains,times(1)).interpret(any()); // Follow-up goes to the active clarification, not another domain guess.
    }

    @Test void dissatisfiedFeedbackGetsAContextualQuestionAndItsActualWordingIsUsedForTheAnswer()throws Exception {
        var f=fixture(false);
        String feedback="你没理解我想要的冷幽默，这版读起来只是吵闹，先别采用。";
        String question="你想要的是人物一本正经、处境却荒诞的冷幽默，而不是靠争吵制造热闹，对吗？";
        when(outlineIntents.interpret(any())).thenAnswer(c->{OutlineRoutingInput i=c.getArgument(0);
            if(i.clarification()!=null){
                assertEquals(question,i.clarification().question());
                assertEquals(feedback,i.clarification().originalUserMessage());
                return intent(i,OutlineUnderstanding.Type.ASK_ABOUT_OUTLINE,null);
            }
            return new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION,OutlineUnderstanding.Status.AMBIGUOUS,
                    List.of(new OutlineUnderstanding.Intent(OutlineUnderstanding.Type.DEFER_OR_REJECT,i.targetRef(),
                                    List.of(new OutlineUnderstanding.Evidence(i.messageRef(),i.userMessage()))),
                            new OutlineUnderstanding.Intent(OutlineUnderstanding.Type.UNKNOWN,null,
                                    List.of(new OutlineUnderstanding.Evidence(i.messageRef(),i.userMessage())))),
                    OutlineUnderstanding.Relation.UNRESOLVED,null,OutlineUnderstanding.Ambiguity.UNSPECIFIED,.9);
        });
        when(discussions.generate(any(),any())).thenAnswer(c->{
            com.shinianjava.application.discussion.OutlineDiscussionInput i=c.getArgument(0);
            assertEquals("第一版大纲",i.outline().content());
            assertEquals(feedback,i.messages().get(i.messages().size()-1).content());
            return question;
        });
        String request=body("feedback",feedback,1,1);
        for(int repeat=0;repeat<2;repeat++)mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(request))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.stage").value("CLARIFY_OUTLINE"))
                .andExpect(jsonPath("$.messages[2].content").value(question));
        verify(discussions,times(1)).generate(any(),any());
        assertEquals(1,outlines.getHistory(f[0]).size());assertNull(outlines.getCurrentAccepted(f[0]));
        doReturn("可以先讨论如何通过人物的认真与处境的荒诞形成反差，稿件先保留。").when(discussions).generate(any(),any());
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("explain","对，先聊这种反差怎么写，不要改稿",3,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.messages.length()").value(5));
        verifyNoInteractions(revisions,generator,model);
        assertEquals(1,outlines.getHistory(f[0]).size());assertNull(outlines.getCurrentAccepted(f[0]));
    }

    @Test void explicitDeferralStillGetsAConversationalReplyWithoutInventingAPendingQuestion()throws Exception {
        var f=fixture(false);
        when(outlineIntents.interpret(any())).thenAnswer(c->intent(c.getArgument(0),OutlineUnderstanding.Type.DEFER_OR_REJECT,null));
        when(discussions.generate(any(),any())).thenReturn("好，先保留这一版。你可以想想人物动机是否贴合最初的想法，我们之后再聊。");
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("pause","我想再考虑一下，先不采用也别改",1,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.stage").value("REVIEW_OUTLINE"))
                .andExpect(jsonPath("$.messages[2].content").value(org.hamcrest.Matchers.containsString("人物动机")));
        verify(discussions,times(1)).generate(any(),any());verifyNoInteractions(revisions,generator,model);
        assertNull(outlines.getCurrentAccepted(f[0]));assertEquals(1,outlines.getHistory(f[0]).size());
    }
    @Test void earlyDiscussionUsesTheLoopAndReplaysItsDirectAnswer() throws Exception {
        var w = works.create("雨夜来信");
        var c = conversations.create(w.id());
        String[] f = {w.id(), c.id()};
        when(creative.interpret(any())).thenReturn(new CreativeTurnDecision("creative-turn-v2",
                CreativeTurnDecision.Action.DISCUSS, "作者希望发散", "可以讨论来信的张力。", List.of(), List.of(), List.of()));
        when(model.supportsToolCalling()).thenReturn(true);
        when(model.modelName()).thenReturn("test-chat");
        when(model.completeWithTools(any(), anyList(), anyList(), anyInt(), anyLong())).thenAnswer(call -> {
            List<ToolMessage> messages = call.getArgument(1);
            assertTrue(messages.get(0).content().contains("雨夜来信"));
            assertEquals("先聊几种走向", messages.get(1).content());
            return answer("来信可以救人，也可能制造新的债务。");
        });
        String request = body("early-chat", "先聊几种走向", 0, null);
        for (int i = 0; i < 2; i++) {
            mvc.perform(post(prefix(f) + "/turns").contentType("application/json").content(request))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                    .andExpect(jsonPath("$.outlines.length()").value(0))
                    .andExpect(jsonPath("$.messages[1].content").value("来信可以救人，也可能制造新的债务。"))
                    .andExpect(jsonPath("$.dialogueTrace.modelName").value("test-chat"));
        }
        verify(model, times(1)).completeWithTools(any(), anyList(), anyList(), anyInt(), anyLong());
    }

    @Test void ordinaryDiscussionReadsOnlyTheCurrentWorksAcceptedOutline() throws Exception {
        var f = fixture(true);
        var other = fixture(true);
        conversations.addUserMessage(other[0], other[1], "其他作品私密灵感");
        when(domains.interpret(any())).thenReturn(new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.CHAT,
                "给我一点灵感", "讨论走向。"));
        when(model.supportsToolCalling()).thenReturn(true);
        when(model.completeWithTools(any(), anyList(), anyList(), anyInt(), anyLong())).thenAnswer(call -> {
            List<ToolMessage> messages = call.getArgument(1);
            assertFalse(messages.toString().contains("其他作品私密灵感"));
            assertFalse(messages.toString().contains("讨论走向。"));
            var facts=json.readTree(messages.get(0).content());
            assertFalse(facts.has("discussionDirection"));
            assertEquals("APPLICATION_DERIVED",facts.path("internalTask").path("source").asString());
            assertEquals("OUTLINE_DISCUSSION",facts.path("internalTask").path("kind").asString());
            var latest = messages.get(messages.size() - 1);
            if (latest.role().equals("tool")) {
                assertEquals("read1", latest.toolCallId());
                assertTrue(latest.content().contains("第一版大纲"));
                return answer("参照已采用的第 1 版，我们可以从主角两难开始。");
            }
            return new ToolModelCompletion(ToolMessage.assistant(null,
                    List.of(new ToolCall("read1", "function", "read_accepted_outline", "{}"))), "tool_calls");
        });
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("chat-with-tool","给我一点灵感",1,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.messages[2].content").value(org.hamcrest.Matchers.containsString("第 1 版")))
                .andExpect(jsonPath("$.dialogueTrace.toolSuccesses").value(1))
                .andExpect(jsonPath("$.dialogueTrace.basisVersions.acceptedOutline").value(1));
        assertEquals(2, conversations.getMessages(other[0], other[1]).size());
        assertEquals(1, outlines.getHistory(f[0]).size());
    }

    @Test void aNewAuthorMessageWhileTheAgentRunsCannotPublishTheOldReply() throws Exception {
        var f = fixture(true);
        when(domains.interpret(any())).thenReturn(new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.CHAT,
                "讨论一下", "讨论创作方向。"));
        when(model.supportsToolCalling()).thenReturn(true);
        when(model.completeWithTools(any(), anyList(), anyList(), anyInt(), anyLong())).thenAnswer(call -> {
            conversations.addUserMessage(f[0], f[1], "先等等，我有新意见");
            return answer("过期回复");
        });
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("old-chat","讨论一下",1,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("FAILED"))
                .andExpect(jsonPath("$.error.code").value("BASIS_CHANGED"))
                .andExpect(jsonPath("$.messages.length()").value(3));
        assertEquals("先等等，我有新意见", conversations.getMessages(f[0], f[1]).get(2).content());
    }

    @Test void ordinaryChatWithoutToolSupportUsesDedicatedReplyAndReplaysWithoutCallingAgain()throws Exception {
        var f=fixture(true);
        when(domains.interpret(any())).thenReturn(new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.CHAT,
                "先聊聊", "不应显示的分类器答复"));
        when(model.supportsToolCalling()).thenReturn(false);
        when(model.complete(anyString(),anyList(),anyInt())).thenAnswer(call->{
            List<com.shinianjava.conversation.model.ChatMessage> messages=call.getArgument(1);
            assertFalse(messages.toString().contains("不应显示的分类器答复"));
            assertTrue(messages.get(0).content().contains("第一版大纲"));
            assertEquals("先聊聊",messages.get(messages.size()-1).content());
            return new com.shinianjava.llm.ModelCompletion("我们可以从人物的两难开始聊。","stop",false);
        });
        String request=body("plain-outline-chat","先聊聊",1,1);
        for(int i=0;i<2;i++)mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(request))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.messages[2].content").value("我们可以从人物的两难开始聊。"))
                .andExpect(jsonPath("$.dialogueTrace").isEmpty());
        verify(model,times(1)).complete(anyString(),anyList(),anyInt());
        verify(model,never()).completeWithTools(any(),anyList(),anyList(),anyInt(),anyLong());
        assertEquals(1,outlines.getHistory(f[0]).size());assertEquals(1,outlines.getCurrentAccepted(f[0]).version());
    }

    private ToolModelCompletion answer(String text) {
        return new ToolModelCompletion(ToolMessage.assistant(text), "stop");
    }

    @Test void staleDisplayedVersionAndStaleMessageCountAreRejectedBeforeAppend()throws Exception {
        var f=fixture(false);
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("stale","采用这版",1,2))).andExpect(status().isConflict());
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("count","采用这版",0,1))).andExpect(status().isConflict());
        assertEquals(1,conversations.getMessages(f[0],f[1]).size());verifyNoInteractions(domains,outlineIntents);
    }
    @Test void sameOperationCannotChangeItsContent()throws Exception {
        when(model.complete(anyString(),anyList(),anyInt())).thenReturn(new com.shinianjava.llm.ModelCompletion("你好，有哪些故事细节想讨论？","stop",false));
        var f=fixture(false);
        when(domains.interpret(any())).thenReturn(new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.CHAT,"你好","你好，有哪些故事细节想讨论？"));
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("same","你好",1,1))).andExpect(status().isOk());
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("same","采用这版",1,1))).andExpect(status().isConflict());
        assertEquals(3,conversations.getMessages(f[0],f[1]).size());verify(domains,times(1)).interpret(any());
    }
    @Test void invalidSemanticEvidenceCannotExecuteAWritingOperation()throws Exception {
        var f=fixture(false);
        when(domains.interpret(any())).thenReturn(new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.OUTLINE_REVIEW,"伪造证据",null));
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("invalid","采用这版",1,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("FAILED"));
        verifyNoInteractions(outlineIntents);assertNull(outlines.getCurrentAccepted(f[0]));
    }
    @Test void concurrentHistoryChangeWhileRoutingRejectsTheOldDecision()throws Exception {
        var f=fixture(false);
        when(domains.interpret(any())).thenAnswer(c->{conversations.addUserMessage(f[0],f[1],"另一个窗口的新意见");
            return new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.OUTLINE_REVIEW,"采用这版",null);});
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("concurrent","采用这版",1,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("FAILED"));
        verifyNoInteractions(outlineIntents);assertNull(outlines.getCurrentAccepted(f[0]));
    }
    @Test void readAndReceiptQueriesNeverInvokeAModel()throws Exception {
        var f=fixture(false);
        mvc.perform(get(prefix(f)+"/dialogue")).andExpect(status().isOk()).andExpect(jsonPath("$.stage").value("REVIEW_OUTLINE"));
        mvc.perform(get(prefix(f)+"/turns/not-found")).andExpect(status().isNotFound());
        verifyNoInteractions(domains,creative,model,outlineIntents);
    }
    @Test void rejectsUnknownFieldsAndDuplicateKeysBeforeAppending()throws Exception {
        var f=fixture(false);
        for(String raw:List.of("{}","{\"operationId\":\"a\",\"operationId\":\"b\",\"content\":\"x\",\"expectedMessageCount\":1,\"displayedOutlineVersion\":1}",
                "{\"operationId\":\"a\",\"content\":\"x\",\"expectedMessageCount\":1,\"displayedOutlineVersion\":1,\"mode\":\"ADOPT\"}"))
            mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(raw)).andExpect(status().isBadRequest());
        assertEquals(1,conversations.getMessages(f[0],f[1]).size());
    }
    @Test void adoptingTheThirdRevisionDoesNotResurrectEarlierPendingDrafts()throws Exception {
        var f=fixture(false);outlines.createPending(f[0],"第二版",0);outlines.createPending(f[0],"第三版",0);outlines.accept(f[0],3);
        assertNull(outlines.getLatestPending(f[0]));
        assertEquals(3,outlines.freezeReview(f[0]).target().version());
        assertNull(outlines.freezeReview(f[0]).pendingTarget());
        mvc.perform(get(prefix(f)+"/dialogue")).andExpect(status().isOk()).andExpect(jsonPath("$.stage").value("SELECT_PLATFORM"));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->outlines.accept(f[0],2));
    }
    @Test void confirmedRequirementFailureCanContinueWithoutAnotherAuthorMessageOrConfirmation()throws Exception {
        var w=works.create("未来来信");var c=conversations.create(w.id());var f=new String[]{w.id(),c.id()};
        conversations.addUserMessage(w.id(),c.id(),"温暖团圆");
        requirements.confirm(w.id(),"ending","温暖团圆",c.id(),0);
        when(creative.interpret(any())).thenAnswer(call->{FirstOutlineInput input=call.getArgument(0);
            int source=input.messages().size()-1;String text=input.messages().get(source).content();
            boolean changed=input.requirements().version()==2;
            return new CreativeTurnDecision("creative-turn-v2",changed?CreativeTurnDecision.Action.GENERATE_OUTLINE:CreativeTurnDecision.Action.ASK_REQUIREMENT_CHANGE,
                    "作者改变结局",changed?null:"要将结局改成悲剧吗？",List.of(new CreativeTurnDecision.Evidence(source,text)),
                    List.of("ending"),changed?List.of():List.of(new RequirementChange("ending","温暖团圆","悲剧",text)));});
        when(requirementAnswers.interpret(any(),any())).thenReturn(new RequirementAnswerDecision(RequirementAnswerDecision.Action.CONFIRM,
                "作者明确确认",null,List.of(new CreativeTurnDecision.Evidence(3,"是，改成悲剧"))));
        when(generator.generate(any())).thenThrow(new com.shinianjava.llm.ModelCallException("模拟外部故障")).thenReturn("悲剧完整大纲");
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("propose","改成悲剧",1,null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.stage").value("CONFIRM_REQUIREMENT"));
        String answer=body("confirm","是，改成悲剧",3,null);
        for(int n=0;n<2;n++)mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(answer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("PARTIAL"))
                .andExpect(jsonPath("$.canContinue").value(true));
        assertEquals(2,requirements.getSnapshot(w.id()).version());
        assertEquals(4,conversations.getMessages(w.id(),c.id()).size());
        verify(generator,times(1)).generate(any());
        mvc.perform(post(prefix(f)+"/turns/retry-confirmed/continue")).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.canContinue").value(false)).andExpect(jsonPath("$.outlines.length()").value(1));
        mvc.perform(post(prefix(f)+"/turns/retry-confirmed/continue")).andExpect(status().isOk());
        assertEquals(2,requirements.getSnapshot(w.id()).version());
        assertEquals(5,conversations.getMessages(w.id(),c.id()).size());
        verify(generator,times(2)).generate(any());verify(requirementAnswers,times(1)).interpret(any(),any());
        verifyNoInteractions(model);
    }
    @Test void studioDiscussionCanRetrieveAReferenceStoryThroughTheExistingToolLoop() throws Exception {
        var w=works.create("灯塔悬疑"); var c=conversations.create(w.id()); var f=new String[]{w.id(),c.id()};
        when(creative.interpret(any())).thenReturn(new CreativeTurnDecision("creative-turn-v2",
                CreativeTurnDecision.Action.DISCUSS,"作者希望参考案例","比较旧信如何制造悬念。",List.of(),List.of(),List.of()));
        when(model.supportsToolCalling()).thenReturn(true);
        when(model.completeWithTools(any(),anyList(),anyList(),anyInt(),anyLong())).thenAnswer(call -> {
            List<ToolMessage> messages=call.getArgument(1);
            List<ToolDefinition> tools=call.getArgument(2);
            assertTrue(tools.stream().anyMatch(tool->tool.name().equals("search_story_cases")));
            var latest=messages.get(messages.size()-1);
            if ("tool".equals(latest.role())) {
                var content=json.readTree(latest.content());
                assertEquals("OK",content.path("status").asString());
                assertEquals("虚构灯塔",content.path("hits").get(0).path("source").path("title").asString());
                assertTrue(content.path("hits").get(0).path("excerpt").asString().contains("旧信"));
                return answer("参考《虚构灯塔》的时间冲突，可以让主角收到不可能存在的信息。");
            }
            return new ToolModelCompletion(ToolMessage.assistant(null,List.of(new ToolCall("case-1","function",
                    "search_story_cases","{\"keywords\":[\"旧信\"],\"series\":\"悬疑\"}"))),"tool_calls");
        });
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("case-search","参考案例讨论悬念",0,null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.dialogueTrace.toolSuccesses").value(1))
                .andExpect(jsonPath("$.messages[1].content").value("参考《虚构灯塔》的时间冲突，可以让主角收到不可能存在的信息。"))
                .andExpect(jsonPath("$.outlines.length()").value(0));
        verifyNoInteractions(generator);
        assertEquals(0,requirements.getSnapshot(w.id()).version());
    }

    @Test void asksWhyAnEndingChangedAndReadsOnlyConfirmedHistoryForTheCurrentWork() throws Exception {
        var work = works.create("海岛故事").id();
        var conversation = conversations.create(work).id();
        conversations.addUserMessage(work, conversation, "结局团圆");
        requirements.confirm(work, "ending", "团圆", conversation, 0);
        conversations.addUserMessage(work, conversation, "不要团圆，分离才有代价");
        conversations.addUserMessage(work, conversation, "确认这个结局");
        requirements.confirmReplacements(work, 1,
                List.of(new RequirementChange("ending", "团圆", "不团圆", "不要团圆")), conversation, 2, 1);
        var other = works.create("另一部作品").id();
        var otherConversation = conversations.create(other).id();
        conversations.addUserMessage(other, otherConversation, "另一部作品的私有结局");
        requirements.confirm(other, "ending", "另一部作品的私有结局", otherConversation, 0);

        when(creative.interpret(any())).thenReturn(new CreativeTurnDecision("creative-turn-v2",
                CreativeTurnDecision.Action.DISCUSS, "作者询问历史", "回顾结局变更。", List.of(), List.of(), List.of()));
        when(model.supportsToolCalling()).thenReturn(true);
        when(model.completeWithTools(any(), anyList(), anyList(), anyInt(), anyLong())).thenAnswer(call -> {
            List<ToolMessage> messages = call.getArgument(1);
            var latest = messages.get(messages.size() - 1);
            if ("tool".equals(latest.role())) {
                var data = json.readTree(latest.content());
                assertEquals(2, data.path("throughVersion").asInt());
                var change = data.path("changes").get(0);
                assertEquals("团圆", change.path("previousValue").asString());
                assertEquals("不团圆", change.path("value").asString());
                assertEquals("不要团圆，分离才有代价", change.path("proposal").path("text").asString());
                assertEquals("确认这个结局", change.path("confirmation").path("text").asString());
                assertFalse(latest.content().contains("另一部作品的私有结局"));
                return answer("确认要求第2版时改为不团圆。你当时说：分离才有代价。");
            }
            return new ToolModelCompletion(ToolMessage.assistant(null, List.of(new ToolCall("history-1", "function",
                    "read_requirement_history", "{\"key\":\"ending\"}"))), "tool_calls");
        });
        mvc.perform(post(prefix(new String[]{work, conversation}) + "/turns").contentType("application/json")
                        .content(body("why-ending", "当初为什么把结局改成不团圆？", 3, null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.dialogueTrace.toolSuccesses").value(1))
                .andExpect(jsonPath("$.messages[4].content").value("确认要求第2版时改为不团圆。你当时说：分离才有代价。"));
        assertEquals(2, requirements.getSnapshot(work).version());
        verifyNoInteractions(generator);
    }

    @Test void ordinaryDiscussionCanRecallArchivedOriginalWithoutTreatingItAsANewCommand() throws Exception {
        var w=works.create("记忆测试");var c=conversations.create(w.id());
        conversations.addUserMessage(w.id(),c.id(),"先别写，主角怕雨");
        for(int i=1;i<20;i++)conversations.addUserMessage(w.id(),c.id(),"较早讨论"+i);
        when(creative.interpret(any())).thenReturn(new CreativeTurnDecision("creative-turn-v2",
                CreativeTurnDecision.Action.DISCUSS,"作者回顾","只回顾。",List.of(),List.of(),List.of()));
        when(model.supportsToolCalling()).thenReturn(true);
        when(model.completeWithTools(any(),anyList(),anyList(),anyInt(),anyLong())).thenAnswer(call->{
            List<ToolMessage> messages=call.getArgument(1);var last=messages.get(messages.size()-1);
            if("tool".equals(last.role())) {
                var result=json.readTree(last.content());
                assertEquals(w.id(),result.path("workId").asString());
                assertEquals(c.id(),result.path("conversationId").asString());
                assertEquals("先别写，主角怕雨",result.path("messages").get(0).path("content").asString());
                return answer("在本会话第0条消息，你说主角怕雨。这次仅回顾，未改稿。");
            }
            var reference=json.readTree(messages.get(0).content());
            assertEquals(12,reference.path("memory").path("archivedBeforeIndex").asInt());
            assertFalse(messages.get(0).content().contains("主角怕雨"));
            assertEquals("回顾最早的人物设定",last.content());
            return new ToolModelCompletion(ToolMessage.assistant(null,List.of(new ToolCall("archive-1","function",
                    "read_conversation_history","{\"beforeIndex\":1,\"limit\":1}"))),"tool_calls");
        });
        String request=body("recall-original","回顾最早的人物设定",20,null);
        mvc.perform(post(prefix(new String[]{w.id(),c.id()})+"/turns").contentType("application/json").content(request))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.dialogueTrace.toolSuccesses").value(1));
        mvc.perform(post(prefix(new String[]{w.id(),c.id()})+"/turns").contentType("application/json").content(request))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"));
        verify(model,times(2)).completeWithTools(any(),anyList(),anyList(),anyInt(),anyLong());
        verifyNoInteractions(generator);assertTrue(outlines.getHistory(w.id()).isEmpty());
        assertEquals(0,requirements.getSnapshot(w.id()).version());
    }

    @Test void malformedCreativeDecisionsAllowMultipleNaturalRepliesWithoutGrantingWritePermission() throws Exception {
        var w = works.create("灯塔来信"); var c = conversations.create(w.id());
        var f = new String[]{w.id(), c.id()};
        var actual = new DeepSeekCreativeTurnInterpreter(model);
        when(creative.interpret(any())).thenAnswer(call -> actual.interpret(call.getArgument(0)));
        var first = new com.shinianjava.llm.ModelCompletion("""
                {"schemaVersion":"creative-turn-v2","action":"ASK_DETAILS","reason":"确认细节",
                 "reply":"主角是谁？","evidence":[{"messageIndex":0,"quote":"灯塔"}],
                 "requirementKeys":[],"requirementChanges":[]}
                """, "stop", false);
        var invalid = new com.shinianjava.llm.ModelCompletion("{} {}", "stop", false);
        var missing = new com.shinianjava.llm.ModelCompletion("{\"action\":\"GENERATE_OUTLINE\"}", "stop", false);
        var generate = new com.shinianjava.llm.ModelCompletion("""
                {"schemaVersion":"creative-turn-v2","action":"GENERATE_OUTLINE","reason":"作者要求生成",
                 "reply":null,"evidence":[{"messageIndex":6,"quote":"生成大纲"}],
                 "requirementKeys":[],"requirementChanges":[]}
                """, "stop", false);
        when(model.completeJson(anyString(), anyList())).thenReturn(first, invalid, missing, generate);
        when(model.complete(anyString(), anyList(), anyInt())).thenReturn(
                new com.shinianjava.llm.ModelCompletion("主角是谁？", "stop", false),
                new com.shinianjava.llm.ModelCompletion("退休守塔人可以从旧信展开谜团。", "stop", false),
                new com.shinianjava.llm.ModelCompletion("可以先确定他为什么回来。", "stop", false));
        when(generator.generate(any())).thenReturn("待审大纲");
        String url = prefix(f) + "/turns";
        mvc.perform(post(url).contentType("application/json").content(body("natural-1","灯塔",0,null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.messages.length()").value(2));
        String second=body("natural-2","主角是退休守塔人",2,null);
        mvc.perform(post(url).contentType("application/json").content(second))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("PARTIAL"))
                .andExpect(jsonPath("$.error.code").value("INVALID_DECISION_JSON"))
                .andExpect(jsonPath("$.messages[3].content").value("退休守塔人可以从旧信展开谜团。"))
                .andExpect(jsonPath("$.outlines.length()").value(0));
        mvc.perform(post(url).contentType("application/json").content(second))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages.length()").value(4));
        mvc.perform(post(url).contentType("application/json").content(body("natural-3","再聊聊他的动机",4,null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("PARTIAL"))
                .andExpect(jsonPath("$.error.code").value("INVALID_DECISION_FIELDS"))
                .andExpect(jsonPath("$.messages[5].content").value("可以先确定他为什么回来。"))
                .andExpect(jsonPath("$.outlines.length()").value(0));
        verifyNoInteractions(generator);
        assertEquals(0, requirements.getSnapshot(w.id()).version());
        mvc.perform(post(url).contentType("application/json").content(body("natural-4","生成大纲",6,null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.outlines.length()").value(1))
                .andExpect(jsonPath("$.outlines[0].status").value("PENDING_REVIEW"));
        verify(model,times(4)).completeJson(anyString(),anyList());
        verify(model,times(3)).complete(anyString(),anyList(),anyInt());
        verify(generator,times(1)).generate(any());
        verify(model,never()).completeWithTools(any(),anyList(),anyList(),anyInt(),anyLong());
    }

    @Test void changedHistoryDuringNaturalFallbackPreventsPublishingTheOutdatedReply() throws Exception {
        var w = works.create("灯塔"); var c = conversations.create(w.id());
        var f = new String[]{w.id(), c.id()};
        when(creative.interpret(any())).thenThrow(com.shinianjava.llm.ModelCallException.diagnosed(
                com.shinianjava.llm.ModelCallException.FailureCode.INVALID_DECISION_JSON,"invalid")
                .atStage(com.shinianjava.llm.ModelCallException.Stage.CREATIVE_DECISION));
        when(model.complete(anyString(),anyList(),anyInt())).thenAnswer(call -> {
            conversations.addUserMessage(w.id(),c.id(),"我有新的想法");
            return new com.shinianjava.llm.ModelCompletion("过时回复","stop",false);
        });
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("stale-fallback","先讨论",0,null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("FAILED"))
                .andExpect(jsonPath("$.error.code").value("BASIS_CHANGED"))
                .andExpect(jsonPath("$.messages.length()").value(2));
        assertEquals("我有新的想法",conversations.getMessages(w.id(),c.id()).get(1).content());
        verifyNoInteractions(generator);
    }

    @Test void aFailedSecondTurnDoesNotPreventTheThirdTurnFromContinuingTheSameConversation()throws Exception {
        when(model.complete(anyString(),anyList(),anyInt())).thenReturn(new com.shinianjava.llm.ModelCompletion("你希望怎样结尾？","stop",false));
        var w=works.create("灯塔来信");var c=conversations.create(w.id());var f=new String[]{w.id(),c.id()};
        var question=new CreativeTurnDecision("creative-turn-v2",CreativeTurnDecision.Action.ASK_DETAILS,
                "需要作者补充","你希望怎样结尾？",List.of(),List.of(),List.of());
        when(creative.interpret(any())).thenReturn(question)
                .thenThrow(com.shinianjava.llm.ModelCallException.diagnosed(
                        com.shinianjava.llm.ModelCallException.FailureCode.MODEL_TRANSPORT_FAILED,"private provider fragment")
                        .atStage(com.shinianjava.llm.ModelCallException.Stage.CREATIVE_DECISION))
                .thenReturn(question);
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("multi-1","我想写灯塔来信",0,null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.messages.length()").value(2));
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("multi-2","结尾留下悬念",2,null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("FAILED"))
                .andExpect(jsonPath("$.canContinue").value(false)).andExpect(jsonPath("$.messages.length()").value(3));
        mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("multi-3","继续讨论灯塔",3,null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("COMPLETED"))
                .andExpect(jsonPath("$.messages.length()").value(5));
        verify(creative,times(3)).interpret(any());verify(model,times(2)).complete(anyString(),anyList(),anyInt());
    }
    @Test void modelFailureReportsItsSafeCauseAndStageInsteadOfAnUnexplainedGenericNotice()throws Exception {
        var w=works.create("诊断测试");var c=conversations.create(w.id());var f=new String[]{w.id(),c.id()};
        when(creative.interpret(any())).thenThrow(com.shinianjava.llm.ModelCallException.diagnosed(
                com.shinianjava.llm.ModelCallException.FailureCode.OUTPUT_TRUNCATED,"PRIVATE_PROVIDER_TEXT")
                .atStage(com.shinianjava.llm.ModelCallException.Stage.CREATIVE_DECISION));
        when(model.complete(anyString(),anyList(),anyInt())).thenReturn(
                new com.shinianjava.llm.ModelCompletion("我们可以先聊主角的动机。", "stop", false));
        String response=mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("diagnostic","讨论故事",0,null)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("PARTIAL"))
                .andExpect(jsonPath("$.messages[1].content").value("我们可以先聊主角的动机。"))
                .andExpect(jsonPath("$.error.code").value("OUTPUT_TRUNCATED"))
                .andExpect(jsonPath("$.error.stage").value("CREATIVE_DECISION"))
                .andExpect(jsonPath("$.error.detail").value(org.hamcrest.Matchers.containsString("长度上限")))
                .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.containsString("长度上限")))
                .andReturn().getResponse().getContentAsString();
        assertFalse(response.contains("PRIVATE_PROVIDER_TEXT"));
    }
    @Test void failedDomainRouteReportsItsSpecificStageAndNeverCallsTheWritingDomain()throws Exception {
        var f=fixture(true);
        when(domains.interpret(any())).thenThrow(com.shinianjava.llm.ModelCallException.diagnosed(
                com.shinianjava.llm.ModelCallException.FailureCode.INVALID_DECISION_JSON,"PRIVATE_MODEL_OUTPUT")
                .atStage(com.shinianjava.llm.ModelCallException.Stage.STUDIO_ROUTING));
        String result=mvc.perform(post(prefix(f)+"/turns").contentType("application/json").content(body("bad-domain-json","续写下一章",1,1)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("FAILED"))
                .andExpect(jsonPath("$.error.code").value("INVALID_DECISION_JSON"))
                .andExpect(jsonPath("$.error.stage").value("STUDIO_ROUTING"))
                .andReturn().getResponse().getContentAsString();
        assertFalse(result.contains("PRIVATE_MODEL_OUTPUT"));
        assertEquals(1,outlines.getHistory(f[0]).size());verifyNoInteractions(revisions,generator,model,outlineIntents);
    }
}
