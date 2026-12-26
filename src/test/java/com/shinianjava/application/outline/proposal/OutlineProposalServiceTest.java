package com.shinianjava.application.outline.proposal;

import com.shinianjava.agent.harness.*;
import com.shinianjava.agent.tool.outline.SubmitOutlineProposalTool;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.llm.ModelCallException;
import com.shinianjava.llm.toolcalling.*;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.snapshot.*;
import com.shinianjava.writing.work.WorkService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.LongSupplier;
import static org.junit.jupiter.api.Assertions.*;

class OutlineProposalServiceTest {
    final WorkService works=new WorkService();
    final WorkConversationService conversations=new WorkConversationService(works);
    final WorkRequirementService requirements=new WorkRequirementService(conversations,works);
    final MemoryStore store=new MemoryStore();
    final OutlineVersionService outlines=new OutlineVersionService(works,new WritingSnapshotService(store));
    final String work=works.create("寻找亲人的故事").id();
    final String conversation=conversations.create(work).id();
    final AtomicInteger calls=new AtomicInteger();
    final List<String> payloads=new ArrayList<>();
    Runnable during=()->{};
    ToolCallingModel model=(p,m,t,b,d)->{
        calls.incrementAndGet();payloads.add(m.get(0).content());during.run();
        return new ToolModelCompletion(ToolMessage.assistant(null,List.of(new ToolCall("submit","function",
                SubmitOutlineProposalTool.NAME,"{\"content\":\"完整的新大纲\"}"))),"tool_calls");
    };
    OutlineProposalServiceTest() throws IOException { conversations.addUserMessage(work,conversation,"生成一份完整待审大纲，结局温暖团圆"); }
    OutlineProposalService service(){return service(1024,131072,()->0L);}
    OutlineProposalService service(int capacity,int maxInput,LongSupplier clock){
        return new OutlineProposalService(works,conversations,requirements,outlines,
                new ToolLoop(model,new ToolLoop.Limits(3,3,1,8192,120000,65536),clock),16000,capacity,maxInput);
    }
    OutlineProposalRequest request(String id,Integer target){return new OutlineProposalRequest(id,0,target);}

    @Test void firstProposalIsPendingAndReplayOrAliasDoesNotRegenerate() {
        var service=service();var first=service.submit(work,conversation,request("op1",null));
        assertEquals("SUBMITTED",first.outcome());assertEquals(1,first.receipt().proposalVersion());
        assertEquals("PENDING_REVIEW",first.receipt().statusAtCommit());
        assertNull(outlines.getCurrentAccepted(work));assertEquals(1,conversations.getMessages(work,conversation).size());
        assertEquals(first,service.submit(work,conversation,request("op1",null)));
        var alias=service.submit(work,conversation,request("alias",null));
        assertEquals("alias",alias.operationId());assertEquals(first.runId(),alias.runId());
        assertEquals(1,calls.get());assertEquals(1,store.saves);assertEquals(1,outlines.getHistory(work).size());
        assertEquals(first,service.get(work,conversation,"op1"));
    }
    @Test void revisionAppendsAndKeepsAcceptedVersionWhileUsingCurrentPendingTarget() {
        outlines.createPending(work,"正式大纲",0);outlines.accept(work,1);outlines.createPending(work,"待审目标",0);
        var service=service();var result=service.submit(work,conversation,request("rev",2));
        assertEquals(3,result.receipt().proposalVersion());assertEquals(1,outlines.getCurrentAccepted(work).version());
        assertTrue(payloads.get(0).contains("待审目标"));assertFalse(payloads.get(0).contains("正式大纲"));
        assertEquals(2,result.basis().targetOutlineVersion());
        assertEquals("outline-proposal-v1",result.trace().promptVersion());
    }
    @Test void staleTargetRejectedBeforeModelAndNoOperationCreated() {
        outlines.createPending(work,"版本1",0);
        var service=service();var error=assertThrows(ToolRunFailure.class,()->service.submit(work,conversation,request("old",null)));
        assertEquals("BASIS_CHANGED",error.code());assertEquals(0,calls.get());
        assertThrows(ToolRunFailure.class,()->service.get(work,conversation,"old"));
    }
    @Test void sameIdCannotChangeTargetAndReplayRemainsHistoricalAfterLaterEdits() {
        var service=service();var first=service.submit(work,conversation,request("op",null));
        var error=assertThrows(ToolRunFailure.class,()->service.submit(work,conversation,request("op",1)));
        assertEquals("OPERATION_MISMATCH",error.code());
        conversations.addUserMessage(work,conversation,"后来再修改");outlines.accept(work,1);
        assertEquals(first,service.submit(work,conversation,request("op",null)));
        assertEquals("PENDING_REVIEW",service.get(work,conversation,"op").receipt().statusAtCommit());
        assertEquals(1,calls.get());
    }
    @ParameterizedTest @ValueSource(strings={"message","requirement","outline","accepted"})
    void concurrentChangesRejectOldGeneration(String change) {
        outlines.createPending(work,"待审原稿",0);
        during=()->{switch(change){
            case "message" -> conversations.addUserMessage(work,conversation,"增加新意见");
            case "requirement" -> requirements.confirm(work,"ending","温暖团圆",conversation,0);
            case "outline" -> outlines.createPending(work,"并发新稿",0);
            case "accepted" -> outlines.accept(work,1);
        }};
        var result=service().submit(work,conversation,request("changed",1));
        assertEquals("FAILED",result.outcome());assertNull(result.receipt());assertEquals("BASIS_CHANGED",result.error().code());
        assertEquals(change.equals("outline")?2:1,outlines.getHistory(work).size());
    }
    @Test void failedSaveDoesNotPublishAndNewIdCanRetryWhileOriginalReplaysFailure() {
        var service=service();store.fail=true;
        var failed=service.submit(work,conversation,request("bad",null));
        assertEquals(500,failed.error().status());assertEquals("PROPOSAL_SAVE_FAILED",failed.error().code());
        assertTrue(outlines.getHistory(work).isEmpty());
        store.fail=false;assertEquals(failed,service.submit(work,conversation,request("bad",null)));
        assertEquals("SUBMITTED",service.submit(work,conversation,request("retry",null)).outcome());
        assertEquals(2,calls.get());assertEquals(1,outlines.getHistory(work).size());
    }
    @Test void providerTruncationCannotProduceVersionOrLeakOriginalText() {
        model=(p,m,t,b,d)->{throw ModelCallException.diagnosed(ModelCallException.FailureCode.OUTPUT_TRUNCATED,"PRIVATE");};
        var result=service().submit(work,conversation,request("length",null));
        assertEquals("OUTPUT_TRUNCATED",result.error().code());assertFalse(result.toString().contains("PRIVATE"));
        assertTrue(outlines.getHistory(work).isEmpty());assertEquals(1,result.trace().modelCalls());
    }
    @Test void failureAfterCommitCannotEraseReceiptAndQueryStillFindsIt() {
        var once=new AtomicBoolean(true);
        var service=service(1024,131072,()->{
            if(store.saves>0&&once.getAndSet(false))throw new IllegalStateException("post-commit trace fault");
            return 0L;
        });
        var result=service.submit(work,conversation,request("saved",null));
        assertEquals("SUBMITTED",result.outcome());assertEquals(1,result.receipt().proposalVersion());
        assertNull(result.error());assertEquals(result,service.get(work,conversation,"saved"));
        assertEquals(1,service.submit(work,conversation,request("saved",null)).receipt().proposalVersion());
        assertEquals(1,store.saves);
        if(result.trace()!=null)assertEquals(1,result.trace().toolSuccesses());
    }
    @Test void inputLimitAndCapacityDoNotCauseExtraModelCalls() {
        var tiny=service(1,32,()->0L);
        assertEquals("INPUT_TOO_LARGE",assertThrows(ToolRunFailure.class,()->tiny.submit(work,conversation,request("large",null))).code());
        assertEquals(0,calls.get());
        var service=service(1,131072,()->0L);var result=service.submit(work,conversation,request("one",null));
        assertEquals("OPERATION_CAPACITY",assertThrows(ToolRunFailure.class,()->service.submit(work,conversation,request("alias",null))).code());
        assertEquals(result,service.get(work,conversation,"one"));assertEquals(1,calls.get());
    }
    @Test void secondOperationOnNewAuthorMessageCanCreateAnotherPendingVersion() {
        var service=service();service.submit(work,conversation,request("one",null));
        conversations.addUserMessage(work,conversation,"修改中段");
        var result=service.submit(work,conversation,new OutlineProposalRequest("two",1,1));
        assertEquals(2,result.receipt().proposalVersion());assertEquals(2,calls.get());
    }
    @Test void concurrentRepeatAndAliasObserveRunningWithoutStartingSecondModel() throws Exception {
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        during=()->{entered.countDown();try{assertTrue(release.await(5,TimeUnit.SECONDS));}catch(InterruptedException e){throw new RuntimeException(e);}};
        var service=service();
        var pool=Executors.newSingleThreadExecutor();
        try {
            var future=pool.submit(()->service.submit(work,conversation,request("owner",null)));
            try {
                assertTrue(entered.await(5,TimeUnit.SECONDS));
                assertEquals("RUNNING",service.get(work,conversation,"owner").outcome());
                assertEquals("OPERATION_IN_PROGRESS",service.submit(work,conversation,request("owner",null)).error().code());
                assertEquals("OPERATION_IN_PROGRESS",service.submit(work,conversation,request("alias",null)).error().code());
                assertEquals(1,calls.get());
            } finally {release.countDown();}
            assertEquals("SUBMITTED",future.get(5,TimeUnit.SECONDS).outcome());
            assertEquals("SUBMITTED",service.get(work,conversation,"alias").outcome());
        } finally {release.countDown();pool.shutdownNow();}
        assertEquals(1,store.saves);
    }
    @Test void twoConversationsFrozenAtEmptyHistoryCannotBothSaveFirstVersion() throws Exception {
        var second=conversations.create(work).id();
        conversations.addUserMessage(work,second,"生成另一份大纲");
        var arrived=new CountDownLatch(2);var release=new CountDownLatch(1);
        model=(p,m,t,b,d)->{
            calls.incrementAndGet();arrived.countDown();
            if(!release.await(5,TimeUnit.SECONDS))throw new IOException("test barrier timeout");
            return new ToolModelCompletion(ToolMessage.assistant(null,List.of(new ToolCall("save","function",
                    SubmitOutlineProposalTool.NAME,"{\"content\":\"并发完整稿\"}"))),"tool_calls");
        };
        var service=service();var pool=Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(()->service.submit(work,conversation,request("a",null)));
            var b=pool.submit(()->service.submit(work,second,request("b",null)));
            try {assertTrue(arrived.await(5,TimeUnit.SECONDS));} finally {release.countDown();}
            var results=List.of(a.get(5,TimeUnit.SECONDS),b.get(5,TimeUnit.SECONDS));
            assertEquals(1,results.stream().filter(r->"SUBMITTED".equals(r.outcome())).count());
            var failed=results.stream().filter(r->"FAILED".equals(r.outcome())).findFirst().orElseThrow();
            assertEquals("BASIS_CHANGED",failed.error().code());
            assertEquals(1,store.saves);assertEquals(1,outlines.getHistory(work).size());
        } finally {release.countDown();pool.shutdownNow();}
    }
    @Test void actualSnapshotContainsPendingProposalAndPreservesAcceptedHistory(@TempDir Path directory)throws Exception {
        var disk=new FileWritingSnapshotStore(directory.resolve("snapshot.json").toString());
        var versions=new OutlineVersionService(works,new WritingSnapshotService(disk));
        versions.createPending(work,"原采用稿",0);versions.accept(work,1);
        var service=new OutlineProposalService(works,conversations,requirements,versions,
                new ToolLoop(model,new ToolLoop.Limits(3,3,1,8192,120000,65536),()->0L),16000,1024,131072);
        var result=service.submit(work,conversation,request("disk",1));
        assertEquals(2,result.receipt().proposalVersion());
        var loaded=new OutlineVersionService(works,new WritingSnapshotService(disk));
        assertEquals(1,loaded.getCurrentAccepted(work).version());
        assertEquals("原采用稿",loaded.getCurrentAccepted(work).content());
        assertEquals("完整的新大纲",loaded.getLatestPending(work).content());
        assertEquals(2,loaded.getHistory(work).size());
    }
    @Test void nonLatestSourceAndNewOperationAtCapacityNeverStartModel() {
        conversations.addUserMessage(work,conversation,"后来的意见");
        var service=service(1,131072,()->0L);
        assertEquals("BASIS_CHANGED",assertThrows(ToolRunFailure.class,()->service.submit(work,conversation,request("old",null))).code());
        assertEquals(0,calls.get());
        service.submit(work,conversation,new OutlineProposalRequest("one",1,null));
        conversations.addUserMessage(work,conversation,"再改");
        assertEquals("OPERATION_CAPACITY",assertThrows(ToolRunFailure.class,()->service.submit(work,conversation,
                new OutlineProposalRequest("two",2,1))).code());
        assertEquals(1,calls.get());assertEquals(1,store.saves);
    }
    static class MemoryStore implements WritingSnapshotStore {
        volatile int saves;boolean fail;
        WritingSnapshot value=new WritingSnapshot(new StoryDate(Map.of(),Map.of()),Map.of());
        public WritingSnapshot load(){return value;}
        public void save(WritingSnapshot next)throws IOException{if(fail)throw new IOException("private path");saves++;value=next;}
    }
}
