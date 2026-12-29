package com.shinianjava.application.publication;

import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.toolcalling.*;
import com.shinianjava.agent.routing.studio.StudioIntentInterpreter;
import com.shinianjava.agent.routing.outline.classification.OutlineIntentInterpreter;
import com.shinianjava.agent.routing.outline.model.*;
import com.shinianjava.agent.routing.platform.*;
import com.shinianjava.application.discussion.*;
import com.shinianjava.application.discussion.creation.*;
import com.shinianjava.application.outline.generation.*;
import com.shinianjava.application.requirement.change.*;
import com.shinianjava.application.studio.StudioCapabilityService;
import com.shinianjava.agent.prompt.BuiltinPrompt;
import com.shinianjava.agent.skill.SkillCatalog;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.writing.outline.OutlineAdoptionAction;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real Spring + Chrome, all semantic/model ports are fixed test doubles; no paid API access. */
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties={"server.address=127.0.0.1","spring.main.banner-mode=off"})
class StudioBrowserIT {
    static final Path STORAGE;
    static {try{STORAGE=Files.createTempDirectory("shinian-chat-browser-");}catch(Exception e){throw new ExceptionInInitializerError(e);}}
    @DynamicPropertySource static void storage(DynamicPropertyRegistry p) {
        p.add("storage.snapshot-file",()->STORAGE.resolve("snapshot.json").toString());
        p.add("storage.stories-file",()->STORAGE.resolve("stories.json").toString());
        p.add("storage.candidates-file",()->STORAGE.resolve("candidates.json").toString());
    }
    @LocalServerPort int port;
    @MockitoBean ModelClient provider;
    @MockitoBean StudioIntentInterpreter domains;
    @MockitoBean CreativeTurnInterpreter creative;
    @Autowired WorkService works;
    @Autowired SkillCatalog skills;
    @MockitoBean OutlineIntentInterpreter outlineIntents;
    @MockitoBean OutlineRevisionGenerator revisions;
    @MockitoBean OutlineDiscussionGenerator discussions;
    @MockitoBean PlatformSelectionInterpreter platforms;
    @MockitoBean RequirementAnswerInterpreter requirementAnswers;

    @Test void everyImplementedCreativeStepRunsThroughOneConversation()throws Exception {
        when(creative.interpret(any())).thenAnswer(call->{
            FirstOutlineInput i=call.getArgument(0);int index=i.messages().size()-1;
            if(i.messages().get(index).content().equals("先讨论结局，不要生成"))
                throw com.shinianjava.llm.ModelCallException.diagnosed(
                        com.shinianjava.llm.ModelCallException.FailureCode.OUTPUT_TRUNCATED,"PRIVATE_PROVIDER_TEXT")
                        .atStage(com.shinianjava.llm.ModelCallException.Stage.CREATIVE_DECISION);
            return new CreativeTurnDecision("creative-turn-v2",index==0?CreativeTurnDecision.Action.ASK_DETAILS:CreativeTurnDecision.Action.GENERATE_OUTLINE,
                    "固定浏览器夹具",index==0?"希望这个寻找亲人的故事怎样结尾？":null,List.of(),List.of(),List.of());
        });
        // Exact phrases below are TEST FIXTURES, not production keyword classifiers.
        when(domains.interpret(any())).thenAnswer(call->{StudioIntentInterpreter.Input i=call.getArgument(0);
            String text=i.messages().get(i.messages().size()-1).content();
            if(text.equals("知乎") || text.equals("知乎女频"))return new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.PLATFORM_SELECTION,text,null);
            if(text.equals("先参考已采用稿，聊聊还有什么走向") || text.equals("参考所引旧版，查一下旧城档案，只讨论"))
                return new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.CHAT,text,"先讨论已有大纲。");
            return new StudioIntentInterpreter.Decision(StudioIntentInterpreter.Route.OUTLINE_REVIEW,text,null);
        });
        when(outlineIntents.interpret(any(),any())).thenAnswer(call->outlineIntents.interpret(call.getArgument(0)));
        when(outlineIntents.interpret(any())).thenAnswer(call->{OutlineRoutingInput i=call.getArgument(0);
            if(i.userMessage().equals("再调整一下"))return new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION,OutlineUnderstanding.Status.AMBIGUOUS,
                    List.of(new OutlineUnderstanding.Intent(OutlineUnderstanding.Type.UNKNOWN,null,List.of(new OutlineUnderstanding.Evidence(i.messageRef(),i.userMessage())))),
                    OutlineUnderstanding.Relation.SINGLE,null,OutlineUnderstanding.Ambiguity.UNSPECIFIED,.5);
            var type=i.userMessage().equals("这版可以，就采用这版")?OutlineUnderstanding.Type.ACCEPT_OUTLINE
                    :i.userMessage().equals("为什么要在旧城寻找？")?OutlineUnderstanding.Type.ASK_ABOUT_OUTLINE:OutlineUnderstanding.Type.REQUEST_OUTLINE_REVISION;
            return new OutlineUnderstanding(OutlineUnderstanding.SCHEMA_VERSION,OutlineUnderstanding.Status.UNDERSTOOD,
                    List.of(new OutlineUnderstanding.Intent(type,i.targetRef(),List.of(new OutlineUnderstanding.Evidence(i.messageRef(),i.userMessage())))),
                    OutlineUnderstanding.Relation.SINGLE,type==OutlineUnderstanding.Type.REQUEST_OUTLINE_REVISION?i.userMessage():null,null,.99);
        });
        when(discussions.generate(any(),any())).thenAnswer(call->{
            OutlineDiscussionInput input=call.getArgument(0);
            return input.responseBoundary()!=null && input.responseBoundary().action()==OutlineAdoptionAction.ASK_CONFIRMATION
                    ? "你想调整第二幕的误会，还是兄妹重逢时的情绪？"
                    : "旧城既是兄妹共有的记忆，也能让寻找过程自然揭示人物过去；如果与你的设想不同，我们可以调整。";
        });
        var revisionCalls=new java.util.concurrent.atomic.AtomicInteger();
        when(revisions.generate(any(),any())).thenAnswer(call->"# 来自未来的信\n\n## 第一幕 · 一封旧信\n邮递员林舟收到来自未来的信。\n\n## 第二幕 · 被误读的线索\n在旧城寻找时，一次误会让兄妹擦肩而过。林舟重新理解了信中的线索。\n\n## 第三幕 · 温暖重逢\n老车站的钟声响起，兄妹终于相认。\n\n**保留的方向**：寻找亲人的主线与温暖结局。"+(revisionCalls.incrementAndGet()==1?"\n\n<script>window.injected=true</script>":""));
        when(platforms.interpret(any())).thenAnswer(call->{PlatformSelectionInput i=call.getArgument(0);
            String text=i.messages().get(i.sourceMessageIndex()).content();
            boolean selected=text.equals("知乎女频");return new PlatformSelectionDecision(selected?PlatformSelectionDecision.Action.SELECT:PlatformSelectionDecision.Action.ASK_DETAILS,
                    selected?"zhihu_yanxuan_female":null,"固定选择夹具",List.of(new PlatformSelectionDecision.Evidence(i.sourceMessageIndex(),text)));
        });
        var json = new JsonMapper();
        when(provider.complete(anyString(),anyList(),anyInt())).thenAnswer(call -> {
            String prompt = call.getArgument(0);
            List<ChatMessage> messages = call.getArgument(1);
            if (prompt.startsWith(BuiltinPrompt.OUTLINE_FIRST.text())) {
                assertTrue(prompt.contains("authorSelectedOutlineSkill"));
                var skill = json.readTree(messages.get(0).content()).path("authorSelectedOutlineSkill");
                assertEquals("browser-emotion", skill.path("skillId").asString());
                assertEquals("1", skill.path("version").asString());
                assertTrue(skill.path("instructions").asString().contains("先列出每幕情绪落点"));
                return new com.shinianjava.llm.ModelCompletion("# 来自未来的信\n\n## 第一幕 · 一封旧信\n邮递员林舟收到了一封来自未来的信。信里提到了他失散多年的妹妹。\n\n## 第二幕 · 沿着记忆寻找\n林舟走进旧城，沿着信上的线索寻找妹妹。\n\n## 第三幕 · 再次重逢\n在老车站，兄妹终于相认。\n\n**故事基调**：温暖，克制，带一点悬念。", "stop", false);
            }
            String reply = messages.get(messages.size()-1).content().equals("先讨论结局，不要生成")
                    ? "可以先讨论兄妹重逢时的情绪。" : "希望这个寻找亲人的故事怎样结尾？";
            return new com.shinianjava.llm.ModelCompletion(reply, "stop", false);
        });
        when(provider.supportsToolCalling()).thenReturn(true);
        when(provider.completeWithTools(any(), anyList(), anyList(), anyInt(), anyLong())).thenAnswer(call -> {
            List<ToolMessage> messages = call.getArgument(1);
            List<ToolDefinition> tools = call.getArgument(2);
            var latest = messages.get(messages.size() - 1);
            if ("tool".equals(latest.role())) {
                if(latest.content().contains("旧城档案只在周一开放"))
                    return new ToolModelCompletion(ToolMessage.assistant("旧城档案只在周一开放，可以用原版车站保留一次错过。"), "stop");
                assertTrue(latest.content().contains("被误读的线索"));
                return new ToolModelCompletion(ToolMessage.assistant("参考已采用的第 3 版，可以先让误会加深，再在重逢前揭开。"), "stop");
            }
            var facts=json.readTree(messages.get(0).content());
            assertTrue(facts.path("authorSelectedOutlineSkill").isMissingNode());
            var mcp=tools.stream().filter(tool->tool.name().startsWith("mcp_")).toList();
            if(latest.content().equals("参考所引旧版，查一下旧城档案，只讨论")){
                var reference=facts.path("authorSelectedReference");
                assertEquals(1,reference.path("id").path("version").asInt());
                assertTrue(reference.path("content").asString().contains("沿着记忆寻找"));
                assertEquals(3,facts.path("displayedOutline").path("version").asInt());
                assertEquals(1,mcp.size());
                assertTrue(mcp.get(0).description().contains("lookup"));
                return new ToolModelCompletion(ToolMessage.assistant(null,
                        List.of(new ToolCall("browser-mcp", "function", mcp.get(0).name(), "{\"q\":\"旧城\"}"))), "tool_calls");
            }
            assertTrue(facts.path("authorSelectedReference").isMissingNode());
            assertTrue(mcp.isEmpty());
            return new ToolModelCompletion(ToolMessage.assistant(null,
                    List.of(new ToolCall("browser-accepted", "function", "read_accepted_outline", "{}"))), "tool_calls");
        });
        Path evidence=Path.of(System.getProperty("studio.browser.evidence-path",STORAGE.resolve("evidence").toString()));Files.createDirectories(evidence);
        Path log=evidence.resolve("spring-browser.log");
        Process browser=new ProcessBuilder("node","src/test/resources/studio-browser.mjs",Integer.toString(port),evidence.toAbsolutePath().toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        boolean completed=browser.waitFor(90,TimeUnit.SECONDS);if(!completed)browser.destroyForcibly();
        assertTrue(completed,"Browser timed out: "+log);
        assertEquals(0,browser.exitValue(),()->{try{return Files.readString(log);}catch(Exception e){return log.toString();}});
        verify(creative,times(3)).interpret(any());
        verify(platforms,times(2)).interpret(any());verify(revisions,times(3)).generate(any(),any());
        verify(discussions,times(5)).generate(any(),any());
        verify(provider, times(6)).completeWithTools(any(), anyList(), anyList(), anyInt(), anyLong());
        verify(provider,times(3)).complete(anyString(),anyList(),anyInt());
        verifyNoInteractions(requirementAnswers);
        var reloaded=new StudioCapabilityService(skills,works,STORAGE.resolve("snapshot.json.capabilities.json").toString());
        assertEquals("1",reloaded.catalog().skills().stream().filter(skill->skill.id().equals("browser-emotion")).findFirst().orElseThrow().version());
        assertEquals(1,reloaded.catalog().servers().size());
    }
}
