package com.shinianjava.application.outline.question;

import com.shinianjava.agent.harness.*;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.toolcalling.*;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OutlineQuestionHttpTest {
    private final WorkService works=new WorkService();
    private final WorkConversationService conversations=new WorkConversationService(works);
    private final MemoryStore store=new MemoryStore();
    private final String work=works.create("灵感").id(),conversation=conversations.create(work).id();
    private final ObjectMapper mapper=new ObjectMapper();
    private final List<List<ToolMessage>> inputs=new ArrayList<>();
    private int calls;
    private Runnable during=()->{};
    private String firstArgs="{}";
    private boolean noRead;
    private int argumentBytes=4096;

    private OutlineVersionService outlines() throws Exception {return new OutlineVersionService(works,new WritingSnapshotService(store));}
    private MockMvc mvc(OutlineVersionService outlines) {
        ToolCallingModel model=(prompt,messages,tools,budget,timeout)->{
            inputs.add(List.copyOf(messages));calls++;during.run();
            if(calls==1&&!noRead)return new ToolModelCompletion(ToolMessage.assistant(null,List.of(
                    new ToolCall("read-1","function","read_accepted_outline",firstArgs))),"tool_calls");
            return new ToolModelCompletion(ToolMessage.assistant("private model answer"),"stop");
        };
        var loop=new ToolLoop(model,new ToolLoop.Limits(3,3,2,2048,90000,argumentBytes),()->0L);
        return MockMvcBuilders.standaloneSetup(new OutlineQuestionController(new OutlineQuestionService(conversations,outlines,loop,16000))).build();
    }
    private String url() {return "/works/"+work+"/conversations/"+conversation+"/outline-questions";}
    private String body(String version) {return "{\"question\":\"中段冲突？\",\"expectedAcceptedVersion\":"+version+"}";}

    @Test void readsAcceptedInsteadOfNewerPendingAndNeverWrites() throws Exception {
        var outlines=outlines();outlines.createPending(work,"已采用的真实中段",0);outlines.accept(work,1);
        outlines.createPending(work,"待审稿不可冒充采用",0);int saved=store.saves;
        var mvc=mvc(outlines);
        mvc.perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body("1")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("ANSWERED"))
                .andExpect(jsonPath("$.basis.acceptedVersion").value(1)).andExpect(jsonPath("$.basis.toolRead").value(true))
                .andExpect(jsonPath("$.usage.modelCalls").value(2)).andExpect(jsonPath("$.usage.toolSuccesses").value(1));
        assertFalse(inputs.get(0).toString().contains("真实中段"));
        assertTrue(inputs.get(1).get(2).content().contains("已采用的真实中段"));
        assertFalse(inputs.get(1).get(2).content().contains("待审稿不可冒充采用"));
        assertEquals(saved,store.saves);assertTrue(conversations.getMessages(work,conversation).isEmpty());
    }

    @Test void onlyPendingIsNotAnAcceptedOutlineAndUsesFixedStatusText() throws Exception {
        var outlines=outlines();outlines.createPending(work,"待审稿",0);
        mvc(outlines).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body("null")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("NO_ACCEPTED_OUTLINE"))
                .andExpect(jsonPath("$.answer").value("当前尚无已采用大纲，请先审阅并采用一版大纲后再提问"));
        assertTrue(inputs.get(1).get(2).content().contains("NOT_FOUND"));assertEquals(2,calls);
    }

    @ParameterizedTest @ValueSource(strings={"{}","{\"question\":\"q\"}","{\"question\":\"q\",\"expectedAcceptedVersion\":0}",
            "{\"question\":\"q\",\"expectedAcceptedVersion\":1.5}","{\"question\":\"q\",\"expectedAcceptedVersion\":\"1\"}",
            "{\"question\":\" \",\"expectedAcceptedVersion\":null}"})
    void invalidRequestsDoNotCallModel(String input) throws Exception {
        mvc(outlines()).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(input)).andExpect(status().isBadRequest());assertEquals(0,calls);
    }

    @Test void staleExpectedVersionDoesNotCallModel() throws Exception {
        var outlines=outlines();outlines.createPending(work,"采用",0);outlines.accept(work,1);
        mvc(outlines).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body("null"))).andExpect(status().isConflict());assertEquals(0,calls);
    }

    @Test void conversationCannotBeUsedAcrossWorks() throws Exception {
        var other=works.create("其他作品").id();
        mvc(outlines()).perform(post("/works/"+other+"/conversations/"+conversation+"/outline-questions")
                .contentType(MediaType.APPLICATION_JSON).content(body("null"))).andExpect(status().isForbidden());assertEquals(0,calls);
    }

    @ParameterizedTest @ValueSource(ints={1,2}) void changedHistoryDuringEitherModelTurnRejectsAnswer(int when) throws Exception {
        var outlines=outlines();outlines.createPending(work,"采用",0);outlines.accept(work,1);
        during=()->{if(calls==when)outlines.createPending(work,"并发新待审稿",0);};
        mvc(outlines).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body("1")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("BASIS_CHANGED"))
                .andExpect(jsonPath("$.answer").isEmpty()).andExpect(jsonPath("$.runId").isNotEmpty());
        assertTrue(conversations.getMessages(work,conversation).isEmpty());
    }

    @ParameterizedTest @ValueSource(strings={"not json","{\"workId\":\"OTHER_SECRET\"}","{} {}","{\"x\":1,\"x\":2}","[]","null"})
    void illegalParametersCannotReadAnyOutline(String args) throws Exception {
        firstArgs=args;var outlines=outlines();outlines.createPending(work,"SECRET_OUTLINE",0);outlines.accept(work,1);
        mvc(outlines).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body("1")))
                .andExpect(status().isBadGateway()).andExpect(jsonPath("$.error.code").value("REQUIRED_TOOL_NOT_USED"));
        assertTrue(inputs.get(1).get(2).content().contains("INVALID_TOOL_ARGUMENTS"));
        assertFalse(inputs.get(1).get(2).content().contains("SECRET_OUTLINE"));
    }

    @Test void oversizedOutlineIsNotSilentlyTruncated() throws Exception {
        var outlines=outlines();outlines.createPending(work,"字".repeat(16001),0);outlines.accept(work,1);
        mvc(outlines).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body("1")))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.error.code").value("OUTLINE_TOO_LARGE"));assertEquals(1,calls);
    }

    @Test void modelCannotPretendItReadWithoutCallingTool() throws Exception {
        noRead=true;
        mvc(outlines()).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body("null")))
                .andExpect(status().isBadGateway()).andExpect(jsonPath("$.error.code").value("REQUIRED_TOOL_NOT_USED"));
    }

    @Test void configuredArgumentBudgetAppliesToTheExecutorToo() throws Exception {
        argumentBytes=8192;firstArgs=" ".repeat(5000)+"{}";
        mvc(outlines()).perform(post(url()).contentType(MediaType.APPLICATION_JSON).content(body("null")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("NO_ACCEPTED_OUTLINE"));
    }

    private static class MemoryStore implements WritingSnapshotStore {
        int saves;WritingSnapshot value=new WritingSnapshot(new StoryDate(Map.of(),Map.of()),Map.of());
        public WritingSnapshot load(){return value;}
        public void save(WritingSnapshot next){saves++;value=next;}
    }
}
