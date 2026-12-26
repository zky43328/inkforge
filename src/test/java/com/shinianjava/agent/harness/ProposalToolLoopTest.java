package com.shinianjava.agent.harness;

import com.shinianjava.agent.tool.outline.SubmitOutlineProposalTool;
import com.shinianjava.llm.toolcalling.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class ProposalToolLoopTest {
    private final AtomicLong clock = new AtomicLong();
    private int models, saves;
    private boolean committed;
    private final ToolLoop.Task task = new ToolLoop.Task("run", "work", "conv", "改中段", "写待审稿", List.of(ToolMessage.user("改中段")),
            SubmitOutlineProposalTool.NAME, "outline-proposal", "outline-proposal-v1", "submit-outline-proposal-v1", Map.of());
    private ToolLoop loop(int rounds, ToolModelCompletion... replies) {
        var queue = new ArrayDeque<>(List.of(replies));
        return new ToolLoop((p,m,t,b,d)->{ models++; return queue.removeFirst(); },
                new ToolLoop.Limits(rounds,3,2,8192,1000,65536), clock::get);
    }
    private SubmitOutlineProposalTool tool() {
        return new SubmitOutlineProposalTool((content,deadline)->{
            deadline.run(); saves++; committed=true; return "{\"version\":3}";
        },16000,65536);
    }
    private ToolModelCompletion calls(String name,String args,String... ids) {
        return new ToolModelCompletion(ToolMessage.assistant(null,Arrays.stream(ids)
                .map(id->new ToolCall(id,"function",name,args)).toList()),"tool_calls");
    }
    private ToolModelCompletion submit(String... ids) {
        return calls(SubmitOutlineProposalTool.NAME,"{\"content\":\"完整修订稿\"}",ids);
    }

    @Test void finalModelRoundCanSubmitAndNeverCallsModelAgainOrChecksOldBasis() {
        var result=loop(1,submit("a")).runUntilSubmitted(task,tool(),()->{
            if(committed)throw new IllegalStateException("own write changed history");
        });
        assertEquals(1,saves);assertEquals(1,models);
        assertEquals("TOOL_COMMITTED",result.trace().stopReason());
        assertEquals(1,result.trace().toolSuccesses());
        assertEquals("outline-proposal-v1",result.trace().promptVersion());
        assertEquals("submit-outline-proposal-v1",result.trace().toolVersion());
    }
    @Test void twoSubmissionsRejectedBeforeEitherExecutesEvenWithLargerGeneralBatchLimit() {
        var error=assertThrows(ToolRunFailure.class,()->loop(3,submit("a","b")).runUntilSubmitted(task,tool(),()->{}));
        assertEquals("TOOL_BATCH_LIMIT",error.code());assertEquals(0,saves);
    }
    @Test void invalidArgumentsCanBeCorrectedInNextTurn() {
        var result=loop(2,calls(SubmitOutlineProposalTool.NAME,"{}","bad"),submit("good"))
                .runUntilSubmitted(task,tool(),()->{});
        assertEquals(2,models);assertEquals(1,saves);assertEquals(2,result.trace().toolAttempts());
    }
    @Test void unknownToolCannotWriteAndCanBeCorrected() {
        var result=loop(2,calls("accept_outline","{}","bad"),submit("good"))
                .runUntilSubmitted(task,tool(),()->{});
        assertEquals(1,saves);assertEquals(2,result.trace().toolAttempts());
    }
    @Test void duplicateCallIdAfterInvalidAttemptCannotSubmit() {
        var error=assertThrows(ToolRunFailure.class,()->loop(3,calls(SubmitOutlineProposalTool.NAME,"{}","same"),submit("same"))
                .runUntilSubmitted(task,tool(),()->{}));
        assertEquals("DUPLICATE_TOOL_CALL_ID",error.code());assertEquals(0,saves);
    }
    @Test void claimingSavedWithoutToolDoesNotSubmit() {
        var answer=new ToolModelCompletion(ToolMessage.assistant("已保存"),"stop");
        var error=assertThrows(ToolRunFailure.class,()->loop(3,answer).runUntilSubmitted(task,tool(),()->{}));
        assertEquals("REQUIRED_TOOL_NOT_USED",error.code());assertEquals(0,saves);
    }
    @Test void commitThatFinishesAfterDeadlineIsStillSuccessful() {
        var slow=new SubmitOutlineProposalTool((content,deadline)->{
            deadline.run();saves++;clock.set(1_100_000_000L);return "{\"version\":3}";
        },16000,65536);
        var result=loop(1,submit("a")).runUntilSubmitted(task,slow,()->{});
        assertEquals(1,saves);assertEquals("DEADLINE_EXCEEDED_AFTER_COMMIT",result.trace().stopReason());
        assertEquals(1,result.trace().toolSuccesses());
    }
    @Test void deadlineCallbackCanRejectAfterWaitingForCommitLock() {
        var waiting=new SubmitOutlineProposalTool((content,deadline)->{
            clock.set(1_100_000_000L);deadline.run();saves++;return "saved";
        },16000,65536);
        var error=assertThrows(ToolRunFailure.class,()->loop(1,submit("a")).runUntilSubmitted(task,waiting,()->{}));
        assertEquals("RUN_DEADLINE",error.code());assertEquals(0,saves);
    }
    @ParameterizedTest @ValueSource(strings={"{}","[]","null","{\"content\":1}","{\"content\":\" \"}",
            "{\"content\":\"x\",\"workId\":\"OTHER\"}","{\"content\":\"a\",\"content\":\"b\"}","{\"content\":\"a\"} {}"})
    void invalidToolInputNeverReachesSubmitter(String input) {
        assertEquals("INVALID_TOOL_ARGUMENTS",tool().execute(input).status());assertEquals(0,saves);
    }
    @Test void textAndWireSizeLimitsAreBothEnforcedWithoutTruncating() {
        assertEquals("INVALID_TOOL_ARGUMENTS",tool().execute("{\"content\":\""+"字".repeat(16001)+"\"}").status());
        var small=new SubmitOutlineProposalTool((c,d)->{saves++;return "saved";},16000,32);
        assertEquals("INVALID_TOOL_ARGUMENTS",small.execute("{\"content\":\""+"字".repeat(20)+"\"}").status());
        assertEquals(0,saves);
    }
}
