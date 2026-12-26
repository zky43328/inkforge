package com.shinianjava.application.outline.proposal;

import com.shinianjava.agent.harness.*;
import com.shinianjava.agent.tool.outline.SubmitOutlineProposalTool;
import com.shinianjava.application.requirement.WorkRequirementService;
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
import java.io.IOException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OutlineProposalHttpTest {
    final WorkService works=new WorkService();
    final WorkConversationService conversations=new WorkConversationService(works);
    final String work=works.create("寻找亲人").id();
    final String conversation=conversations.create(work).id();
    final OutlineProposalServiceTest.MemoryStore store=new OutlineProposalServiceTest.MemoryStore();
    final OutlineVersionService outlines;
    final MockMvc mvc;
    int calls;
    OutlineProposalHttpTest()throws IOException {
        conversations.addUserMessage(work,conversation,"生成完整大纲，不要直接采用");
        outlines=new OutlineVersionService(works,new WritingSnapshotService(store));
        ToolCallingModel model=(p,m,t,b,d)->{
            calls++;
            return new ToolModelCompletion(ToolMessage.assistant(null,List.of(new ToolCall("save","function",
                    SubmitOutlineProposalTool.NAME,"{\"content\":\"完整的新大纲\"}"))),"tool_calls");
        };
        var loop=new ToolLoop(model,new ToolLoop.Limits(3,3,1,8192,120000,65536),()->0L);
        var service=new OutlineProposalService(works,conversations,new WorkRequirementService(conversations,works),outlines,loop,16000,1024,131072);
        mvc=MockMvcBuilders.standaloneSetup(new OutlineProposalController(service)).build();
    }
    String prefix(){return "/works/"+work+"/conversations/"+conversation;}
    String body(){return "{\"operationId\":\"http1\",\"sourceMessageIndex\":0,\"targetOutlineVersion\":null}";}
    @Test void submitAndQueryReturnActualVersionWithOneModelCallAndNoAdoption()throws Exception {
        mvc.perform(post(prefix()+"/outline-proposals").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("SUBMITTED"))
                .andExpect(jsonPath("$.receipt.proposalVersion").value(1))
                .andExpect(jsonPath("$.receipt.statusAtCommit").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.trace.modelCalls").value(1)).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(get(prefix()+"/outline-proposal-operations/http1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.receipt.proposalVersion").value(1))
                .andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(post(prefix()+"/outline-proposals").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.receipt.proposalVersion").value(1));
        assertEquals(1,calls);assertEquals(1,store.saves);assertNull(outlines.getCurrentAccepted(work));
    }
    @ParameterizedTest @ValueSource(strings={"{}","null","[]","{","{} {}",
            "{\"operationId\":\"x\",\"sourceMessageIndex\":0}",
            "{\"operationId\":\"x\",\"sourceMessageIndex\":0,\"targetOutlineVersion\":null,\"workId\":\"other\"}",
            "{\"operationId\":\"x\",\"sourceMessageIndex\":0,\"sourceMessageIndex\":1,\"targetOutlineVersion\":null}",
            "{\"operationId\":\"x\",\"sourceMessageIndex\":\"0\",\"targetOutlineVersion\":null}",
            "{\"operationId\":\"x\",\"sourceMessageIndex\":0.5,\"targetOutlineVersion\":null}",
            "{\"operationId\":\"x\",\"sourceMessageIndex\":0,\"targetOutlineVersion\":\"1\"}",
            "{\"operationId\":\"x\",\"sourceMessageIndex\":0,\"targetOutlineVersion\":1.5}",
            "{\"operationId\":\"x\",\"sourceMessageIndex\":0,\"targetOutlineVersion\":2147483648}",
            "{\"operationId\":\"x\",\"sourceMessageIndex\":0,\"targetOutlineVersion\":0}",
            "{\"operationId\":\"\",\"sourceMessageIndex\":0,\"targetOutlineVersion\":null}",
            "{\"operationId\":\"x\",\"sourceMessageIndex\":-1,\"targetOutlineVersion\":null}"})
    void strictRequestsFailBeforeAnyModelCall(String body)throws Exception {
        mvc.perform(post(prefix()+"/outline-proposals").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"));
        assertEquals(0,calls);assertEquals(0,store.saves);
    }
    @Test void staleTargetAndUnknownOperationHaveStableErrorsWithoutModel()throws Exception {
        outlines.createPending(work,"已有大纲",0);
        mvc.perform(post(prefix()+"/outline-proposals").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("BASIS_CHANGED"));
        mvc.perform(get(prefix()+"/outline-proposal-operations/missing"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error.code").value("OPERATION_NOT_FOUND"));
        assertEquals(0,calls);
    }
    @Test void differentWorkCannotSubmitOrQueryAnotherConversation()throws Exception {
        var other=works.create("另一个作品").id();
        var foreign="/works/"+other+"/conversations/"+conversation;
        mvc.perform(post(foreign+"/outline-proposals").contentType(MediaType.APPLICATION_JSON).content(body())).andExpect(status().isForbidden());
        mvc.perform(get(foreign+"/outline-proposal-operations/http1")).andExpect(status().isForbidden());
        assertEquals(0,calls);assertEquals(0,store.saves);
    }
    @Test void failedSaveIsReportedAs500AndCannotBeConfusedWithSuccessfulSubmission()throws Exception {
        store.fail=true;
        mvc.perform(post(prefix()+"/outline-proposals").contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.outcome").value("FAILED"))
                .andExpect(jsonPath("$.receipt").isEmpty()).andExpect(jsonPath("$.error.code").value("PROPOSAL_SAVE_FAILED"));
        mvc.perform(get(prefix()+"/outline-proposal-operations/http1"))
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.error.code").value("PROPOSAL_SAVE_FAILED"));
    }
    @Test void missingProcessRecordMustNotClaimThatNoManuscriptWasSaved()throws Exception {
        var result=mvc.perform(get(prefix()+"/outline-proposal-operations/lost-after-restart"))
                .andExpect(status().isNotFound()).andReturn();
        var json=new tools.jackson.databind.ObjectMapper().readTree(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8));
        assertFalse(json.path("message").asString().contains("本次未提交"));
        assertFalse(json.path("error").path("message").asString().contains("本次未提交"));
        assertEquals(0,calls);
    }
}
