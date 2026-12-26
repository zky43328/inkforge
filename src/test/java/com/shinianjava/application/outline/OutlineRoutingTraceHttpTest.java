package com.shinianjava.application.outline;

import com.shinianjava.application.outline.trace.OutlineRoutingTraceController;
import com.shinianjava.common.web.GlobalExceptionHandler;
import com.shinianjava.evaluation.outline.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class OutlineRoutingTraceHttpTest {
    OutlineRoutingTraceTest fixture;
    MockMvc mvc;
    ObjectMapper mapper = new ObjectMapper();
    @BeforeEach void configureMvc() throws Exception {
        fixture = new OutlineRoutingTraceTest();
        fixture.setup();
        mvc = MockMvcBuilders.standaloneSetup(new OutlineConversationReviewController(fixture.service),
                        new OutlineRoutingTraceController(fixture.service))
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }
    @Test void successReturnsTraceIdAndQueriesAndExportAreScopedAndNotCached() throws Exception {
        var response = mvc.perform(post(base() + "/outline-review").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetOutlineVersion\":1,\"operationId\":\"http-op\",\"sourceMessageIndex\":0}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.routingTraceId").isString())
                .andReturn().getResponse().getContentAsString();
        String traceId = mapper.readTree(response).get("routingTraceId").asText();
        mvc.perform(get(base() + "/outline-routing-traces/" + traceId)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.input.userMessage").value("采用第一版"))
                .andExpect(jsonPath("$.execution.outcome").value("ADOPTED"));
        mvc.perform(get(base() + "/outline-routing-operations/http-op/trace")).andExpect(status().isOk())
                .andExpect(jsonPath("$.traceId").value(traceId));
        var sample = mvc.perform(get(base() + "/outline-routing-traces/" + traceId + "/sample"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=outline-routing-sample.json"))
                .andReturn().getResponse().getContentAsString();
        int saves = fixture.store.saves;
        mvc.perform(post("/outline-routing-replay").contentType(MediaType.APPLICATION_JSON).content(sample))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mode").value("RAW_PARSE_AND_POLICY"))
                .andExpect(jsonPath("$.matchesRecorded").value(true))
                .andExpect(jsonPath("$.executionReplayed").value(false));
        assertEquals(1, fixture.calls.get()); assertEquals(saves, fixture.store.saves);
        mvc.perform(get(base() + "/outline-routing-summary")).andExpect(status().isOk())
                .andExpect(jsonPath("$.operations").value(1)).andExpect(jsonPath("$.observedModelCalls").value(1));
        var other = fixture.conversations.create(fixture.work.id());
        mvc.perform(get("/works/" + fixture.work.id() + "/conversations/" + other.id() + "/outline-routing-traces/" + traceId))
                .andExpect(status().isNotFound());
    }

    @Test void failedOperationCanBeQueriedWithoutReceivingASuccessResult() throws Exception {
        fixture.raw = "not-json";
        mvc.perform(post(base() + "/outline-review").contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetOutlineVersion\":1,\"operationId\":\"http-failure\",\"sourceMessageIndex\":0}"))
                .andExpect(status().isBadGateway());
        mvc.perform(get(base() + "/outline-routing-operations/http-failure/trace"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.execution.errorCode").value("MODEL_OUTPUT_INVALID"));
        mvc.perform(get(base() + "/outline-routing-operations/missing/trace")).andExpect(status().isNotFound());
    }

    @Test void rejectsInvalidExportedSamplesWithoutCallingModel() throws Exception {
        for (String sample : new String[] {"not-json", "{}", "[]", "null", "{}{}", "{\"sampleVersion\":\"x\",\"sampleVersion\":\"y\"}"}) {
            mvc.perform(post("/outline-routing-replay").contentType(MediaType.APPLICATION_JSON).content(sample))
                    .andExpect(status().isBadRequest());
        }
        assertEquals(0, fixture.calls.get());
    }
    @Test void rejectedBeforeOperationRegistrationDoesNotClaimToHaveATrace() throws Exception {
        mvc.perform(post(base() + "/outline-review").contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetOutlineVersion\":99,\"operationId\":\"bad-target\",\"sourceMessageIndex\":0}"))
                .andExpect(status().isConflict());
        mvc.perform(get(base() + "/outline-routing-operations/bad-target/trace")).andExpect(status().isNotFound());
        assertEquals(0, fixture.calls.get());
    }
    @Test void replayWorksWithNewEmptyApplicationServicesAfterExport() throws Exception {
        var result = fixture.review("export-first");
        String json = mapper.writeValueAsString(fixture.service.routingSample(fixture.work.id(), fixture.conversation.id(), result.routingTraceId()));
        var fresh = new OutlineRoutingTraceTest(); fresh.setup();
        fresh.transportFailure = new java.io.IOException("must not call model");
        MockMvc newMvc = MockMvcBuilders.standaloneSetup(new OutlineRoutingTraceController(fresh.service)).build();
        newMvc.perform(post("/outline-routing-replay").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().isOk()).andExpect(jsonPath("$.matchesRecorded").value(true));
        assertEquals(0, fresh.calls.get());
        assertNull(fresh.versions.getCurrentAccepted(fresh.work.id()));
    }
    String base() { return "/works/" + fixture.work.id() + "/conversations/" + fixture.conversation.id(); }
}
