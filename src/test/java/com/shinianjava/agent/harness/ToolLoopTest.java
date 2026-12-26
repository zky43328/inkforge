package com.shinianjava.agent.harness;

import com.shinianjava.llm.ModelCallException;
import com.shinianjava.llm.toolcalling.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.jupiter.api.Assertions.*;

class ToolLoopTest {
    private final ToolLoop.Limits defaults = new ToolLoop.Limits(3,3,2,2048,90000,4096);
    private final List<List<ToolMessage>> inputs = new ArrayList<>();
    private final List<List<ToolDefinition>> offered = new ArrayList<>();
    private int executions;
    private final ToolExecutor tool = new ToolExecutor() {
        public ToolDefinition definition() { return new ToolDefinition("read", "读取", "{\"type\":\"object\"}"); }
        public Result execute(String args) { executions++; return new Result("OK", "{\"status\":\"OK\",\"content\":\"固定大纲\"}"); }
    };

    @Test void twoCallsReceiveTwoResultsBeforeAnswer() {
        var loop=loop(defaults, calls("a","b"), answer());
        var result=loop.run(task("read"),Map.of("read",tool),()->{});
        assertEquals(2,result.trace().modelCalls());assertEquals(2,result.trace().toolAttempts());
        assertEquals(2,executions);assertEquals(2,result.trace().toolSuccesses());
        assertEquals("a",inputs.get(1).get(2).toolCallId());assertEquals("b",inputs.get(1).get(3).toolCallId());
        assertEquals("固定回答",result.text());assertEquals("FINAL_ANSWER",result.trace().stopReason());
    }

    @Test void directAnswerAllowedOnlyWhenTaskDoesNotRequireTool() {
        assertEquals("固定回答",loop(defaults,answer()).run(task(null),Map.of("read",tool),()->{}).text());
        var error=assertThrows(ToolRunFailure.class,()->loop(defaults,answer()).run(task("read"),Map.of("read",tool),()->{}));
        assertEquals("REQUIRED_TOOL_NOT_USED",error.code());assertEquals(1,error.trace().modelCalls());
    }

    @Test void unknownToolGetsErrorThenModelCanCorrectWithinBudget() {
        var unknown=new ToolModelCompletion(ToolMessage.assistant(null,List.of(new ToolCall("bad","function","unknown","{}"))),"tool_calls");
        var result=loop(defaults,unknown,calls("good"),answer()).run(task("read"),Map.of("read",tool),()->{});
        assertTrue(inputs.get(1).get(2).content().contains("UNKNOWN_TOOL"));
        assertEquals(2,result.trace().toolAttempts());assertEquals(1,result.trace().toolSuccesses());assertEquals(1,executions);
    }

    @Test void oversizedArgumentsAreRejectedBeforeExecutorAndCanBeCorrected() {
        var call=new ToolModelCompletion(ToolMessage.assistant(null,List.of(new ToolCall("large","function","read","字".repeat(2000)))),"tool_calls");
        var result=loop(defaults,call,calls("good"),answer()).run(task("read"),Map.of("read",tool),()->{});
        assertTrue(inputs.get(1).get(2).content().contains("INVALID_TOOL_ARGUMENTS"));assertEquals(1,executions);
        assertEquals(2,result.trace().toolAttempts());
    }

    @Test void duplicateIdAcrossTurnsStopsBeforeSecondExecution() {
        var error=assertThrows(ToolRunFailure.class,()->loop(defaults,calls("same"),calls("same"))
                .run(task("read"),Map.of("read",tool),()->{}));
        assertEquals("DUPLICATE_TOOL_CALL_ID",error.code());assertEquals(1,executions);
    }

    @Test void wholeBatchRejectedWhenItDoesNotFitRemainingToolBudget() {
        var limits=new ToolLoop.Limits(3,1,2,2048,90000,4096);
        var error=assertThrows(ToolRunFailure.class,()->loop(limits,calls("a","b")).run(task("read"),Map.of("read",tool),()->{}));
        assertEquals("TOOL_ATTEMPT_LIMIT",error.code());assertEquals(0,executions);assertEquals(0,error.trace().toolAttempts());
    }

    @Test void tooManyCallsInOneReplyAreNotPartiallyExecuted() {
        var error=assertThrows(ToolRunFailure.class,()->loop(defaults,calls("a","b","c")).run(task("read"),Map.of("read",tool),()->{}));
        assertEquals("TOOL_BATCH_LIMIT",error.code());assertEquals(0,executions);
    }

    @Test void lastModelRoundDoesNotExecuteToolsThatCannotBeConsumed() {
        var limits=new ToolLoop.Limits(1,3,2,2048,90000,4096);
        var error=assertThrows(ToolRunFailure.class,()->loop(limits,calls("a")).run(task("read"),Map.of("read",tool),()->{}));
        assertEquals("MODEL_CALL_LIMIT",error.code());assertEquals(0,executions);
    }

    @Test void repeatedDifferentIdsStopAtModelLimitWithoutHiddenRetry() {
        var error=assertThrows(ToolRunFailure.class,()->loop(defaults,calls("a"),calls("b"),calls("c"))
                .run(task("read"),Map.of("read",tool),()->{}));
        assertEquals("MODEL_CALL_LIMIT",error.code());assertEquals(3,error.trace().modelCalls());assertEquals(2,executions);
    }

    @Test void repeatedReadEndsRetrievalAndPassesBothEvidenceAndAlreadyReadNotice() {
        var reader = repeatAwareReader();
        var limits = new ToolLoop.Limits(4, 4, 2, 2048, 90000, 4096);
        var result = loop(limits, calls("initial"), calls("duplicate"), answer())
                .run(task(null), Map.of("read", reader), () -> {});
        assertEquals("FINAL_ANSWER_AFTER_REPEATED_READ", result.trace().stopReason());
        assertEquals(3, result.trace().modelCalls());
        assertTrue(offered.get(2).isEmpty());
        assertTrue(inputs.get(2).get(2).content().contains("原文"));
        assertTrue(inputs.get(2).get(4).content().contains("此前的工具结果"));
        assertEquals(1, result.trace().toolSuccesses());
    }

    @Test void mixedBatchKeepsNewReadAndOffersToolsOnTheNextTurn() {
        var limits = new ToolLoop.Limits(5, 4, 2, 2048, 90000, 4096);
        var result = loop(limits, calls("initial"), calls("duplicate", "new-range"), answer())
                .run(task(null), Map.of("read", repeatAwareReader()), () -> {});
        assertEquals("FINAL_ANSWER", result.trace().stopReason());
        assertFalse(offered.get(2).isEmpty());
        assertEquals(2, result.trace().toolSuccesses());
        assertTrue(inputs.get(2).get(4).content().contains("ALREADY_READ"));
        assertTrue(inputs.get(2).get(5).content().contains("原文"));
    }

    @Test void reservesFinalRequestWithinExistingModelLimitAndKeepsEvidence() {
        var result = loop(defaults, calls("one"), calls("two"), answer())
                .run(task(null), Map.of("read", tool), () -> {});
        assertEquals("FINAL_ANSWER_AT_MODEL_LIMIT", result.trace().stopReason());
        assertEquals(3, result.trace().modelCalls());
        assertEquals(2, executions);
        assertTrue(offered.get(2).isEmpty());
        assertTrue(inputs.get(2).get(4).content().contains("固定大纲"));
    }

    @Test void finalRequestCannotExecuteUnexpectedToolCalls() {
        var limits = new ToolLoop.Limits(1, 3, 2, 2048, 90000, 4096);
        var error = assertThrows(ToolRunFailure.class, () -> loop(limits, calls("unexpected"))
                .run(task(null), Map.of("read", tool), () -> {}));
        assertEquals("UNEXPECTED_TOOL_CALL", error.code());
        assertTrue(offered.get(0).isEmpty());
        assertEquals(0, executions);
    }

    private ToolExecutor repeatAwareReader() {
        return new ToolExecutor() {
            private int reads;
            public ToolDefinition definition() { return tool.definition(); }
            public Result execute(String arguments) {
                if (++reads == 2) return new Result(Result.ALREADY_READ,
                        "{\"status\":\"ALREADY_READ\",\"message\":\"请使用此前的工具结果\"}");
                return new Result("OK", "{\"status\":\"OK\",\"content\":\"原文\"}");
            }
        };
    }

    @Test void deadlineAfterModelResponseRejectsEvenACompleteAnswer() {
        var clock=new AtomicLong();
        ToolCallingModel slow=(prompt,messages,tools,budget,timeout)->{clock.set(91_000_000_000L);return answer();};
        var error=assertThrows(ToolRunFailure.class,()->new ToolLoop(slow,defaults,clock::get).run(task(null),Map.of("read",tool),()->{}));
        assertEquals("RUN_DEADLINE",error.code());assertEquals(504,error.status());assertEquals(1,error.trace().modelCalls());
    }

    @Test void modelFailureIsCountedAndNeverRetriedOrLeaked() {
        ToolCallingModel bad=(prompt,messages,tools,budget,timeout)->{throw ModelCallException.diagnosed(
                ModelCallException.FailureCode.OUTPUT_TRUNCATED,"private provider text");};
        var error=assertThrows(ToolRunFailure.class,()->new ToolLoop(bad,defaults,()->0L).run(task("read"),Map.of("read",tool),()->{}));
        assertEquals("OUTPUT_TRUNCATED",error.code());assertEquals(1,error.trace().modelCalls());assertEquals(0,executions);
        assertFalse(error.getMessage().contains("private"));
    }

    @Test void deadlineReachedWhileCheckingBasisDoesNotStartModelCall() {
        var clock=new AtomicLong();
        ToolCallingModel model=(prompt,messages,tools,budget,timeout)->answer();
        var error=assertThrows(ToolRunFailure.class,()->new ToolLoop(model,defaults,clock::get)
                .run(task(null),Map.of("read",tool),()->clock.set(91_000_000_000L)));
        assertEquals("RUN_DEADLINE",error.code());assertEquals(0,error.trace().modelCalls());
    }

    @Test void modelInterruptionRestoresInterruptFlag() {
        ToolCallingModel interrupted=(prompt,messages,tools,budget,timeout)->{throw new InterruptedException("private");};
        try {
            var error=assertThrows(ToolRunFailure.class,()->new ToolLoop(interrupted,defaults,()->0L).run(task(null),Map.of("read",tool),()->{}));
            assertEquals("MODEL_INTERRUPTED",error.code());assertTrue(Thread.currentThread().isInterrupted());
        } finally {Thread.interrupted();}
    }

    @Test void successfulReadIsStillCountedWhenBasisChangesBeforeUsingIt() {
        var error=assertThrows(ToolRunFailure.class,()->loop(defaults,calls("a"))
                .run(task("read"),Map.of("read",tool),()->{
                    if(executions>0)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT);
                }));
        assertEquals("BASIS_CHANGED",error.code());assertEquals(1,error.trace().toolAttempts());
        assertEquals(1,error.trace().toolSuccesses());assertEquals(1,error.trace().modelCalls());
    }

    @ParameterizedTest @ValueSource(ints={0,-1}) void invalidLimitsRejected(int value) {
        assertThrows(IllegalArgumentException.class,()->new ToolLoop.Limits(value,3,2,2048,90000,4096));
        assertThrows(IllegalArgumentException.class,()->new ToolLoop.Limits(3,value,2,2048,90000,4096));
        assertThrows(IllegalArgumentException.class,()->new ToolLoop.Limits(3,3,value,2048,90000,4096));
        assertThrows(IllegalArgumentException.class,()->new ToolLoop.Limits(3,3,2,value,90000,4096));
        assertThrows(IllegalArgumentException.class,()->new ToolLoop.Limits(3,3,2,2048,value,4096));
        assertThrows(IllegalArgumentException.class,()->new ToolLoop.Limits(3,3,2,2048,90000,value));
    }

    private ToolLoop loop(ToolLoop.Limits limits,ToolModelCompletion... replies) {
        var queue=new ArrayDeque<>(List.of(replies));
        return new ToolLoop((prompt,messages,tools,budget,timeout)->{
            inputs.add(List.copyOf(messages));offered.add(List.copyOf(tools));return queue.removeFirst();
        },limits,()->0L);
    }
    private ToolLoop.Task task(String required) {return new ToolLoop.Task("run","work","conversation","问题","只读",List.of(ToolMessage.user("问题")),required,"test","test-v1","test-tool-v1",Map.of());}
    private ToolModelCompletion calls(String... ids) {return new ToolModelCompletion(ToolMessage.assistant(null,
            Arrays.stream(ids).map(id->new ToolCall(id,"function","read","{}")).toList()),"tool_calls");}
    private ToolModelCompletion answer() {return new ToolModelCompletion(ToolMessage.assistant("固定回答"),"stop");}
}
