package com.shinianjava.application.memory;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.memory.conversation.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ConversationMemoryServiceTest {
    private final InMemoryConversationDigestStore store=new InMemoryConversationDigestStore();
    private final AtomicInteger calls=new AtomicInteger();
    private final ConversationDigestGenerator generator=(work,conversation,messages,from,through)-> {
        calls.incrementAndGet();return new ConversationDigest(work,conversation,from,through,ConversationDigest.hash(messages,from,through),
                "conversation-digest-1","fake",List.of(new ConversationDigest.Item(ConversationDigest.Kind.AUTHOR_INTENT,
                "保留含蓄和情感温度",List.of(new ConversationDigest.Evidence(from,messages.get(from).content())))));
    };
    private List<ChatMessage> history() {
        var result=new ArrayList<ChatMessage>();
        for(int i=0;i<12;i++)result.add(new ChatMessage(i%2==0?"user":"assistant",i==0?"含蓄但不要冷淡":"原话"+i));
        result.add(new ChatMessage("user","继续讨论，不改稿"));return List.copyOf(result);
    }
    @Test void oneFrozenTurnGeneratesOnceAndNeverSummarizesItsCurrentAuthor() {
        var service=new ConversationMemoryService(store,generator,true,24576,8);var originals=history();
        var view=service.prepare("work","chat",originals,java.util.function.Supplier::get);
        assertEquals("READY",view.summaryStatus());assertTrue(view.gaps().isEmpty());
        assertEquals(0,view.summaries().get(0).fromIndex());assertEquals(4,view.summaries().get(0).throughIndex());
        assertEquals(12,view.currentAuthorMessageIndex());assertEquals(13,originals.size());
        assertEquals(view,service.prepare("work","chat",originals,java.util.function.Supplier::get));assertEquals(1,calls.get());
        var reopened=new ConversationMemoryService(store,generator,true,24576,8);
        assertEquals(view.summaries(),reopened.prepare("work","chat",originals,java.util.function.Supplier::get).summaries());
        assertEquals(1,calls.get());
    }
    @Test void failedGenerationDoesNotAdvanceCoverageOrRetryWithinTheSameTurn() {
        var service=new ConversationMemoryService(store,(w,c,m,f,t)->{calls.incrementAndGet();throw new IllegalStateException("fake error");},true,24576,8);
        var view=service.prepare("work","chat",history(),java.util.function.Supplier::get);
        assertEquals("FAILED",view.summaryStatus());assertEquals(0,view.gaps().get(0).fromIndex());
        assertTrue(store.list("work","chat").isEmpty());
        service.prepare("work","chat",history(),java.util.function.Supplier::get);assertEquals(1,calls.get());
    }
    @Test void aLateSummaryCannotCommitAfterMessagesChange() {
        var service=new ConversationMemoryService(store,generator,true,24576,8);
        var view=service.prepare("work","chat",history(),commit->{throw new IllegalStateException("changed source");});
        assertEquals("FAILED",view.summaryStatus());assertTrue(store.list("work","chat").isEmpty());assertFalse(view.gaps().isEmpty());
    }
    @Test void disabledSummaryDoesNotMakePaidCallsAndKeepsTheGapExplicit() {
        var service=new ConversationMemoryService(store,generator,false,24576,8);
        assertEquals("DISABLED",service.prepare("work","chat",history(),java.util.function.Supplier::get).summaryStatus());
        assertEquals(0,calls.get());
    }
    @Test void oversizedOriginalIsNotSilentlyClippedOrSentToTheModel() {
        var messages=new ArrayList<>(history());messages.set(0,new ChatMessage("user","中".repeat(9000)));
        var service=new ConversationMemoryService(store,generator,true,1000,8);
        assertEquals("SOURCE_TOO_LARGE",service.prepare("work","chat",messages,java.util.function.Supplier::get).summaryStatus());
        assertEquals(0,calls.get());assertEquals(9000,messages.get(0).content().length());
    }
    @Test void aLongBacklogIsOnlyProcessedOneSegmentPerFrozenTurn() {
        var messages=new ArrayList<ChatMessage>();for(int i=0;i<30;i++)messages.add(new ChatMessage(i%2==0?"user":"assistant","原话"+i));
        messages.add(new ChatMessage("user","继续"));
        var service=new ConversationMemoryService(store,generator,true,24576,8);
        var view=service.prepare("work","chat",messages,java.util.function.Supplier::get);
        assertEquals("PARTIAL",view.summaryStatus());assertEquals(8,view.summaries().get(0).throughIndex());assertEquals(1,calls.get());
    }
    @Test void anotherWorksDigestCannotLeakEvenIfTheStoreReturnsIt() throws Exception {
        var originals=history();var wrong=generator.generate("other","chat",originals,0,4);
        var unsafe=new ConversationDigestStore(){public List<ConversationDigest> list(String w,String c){return List.of(wrong);}public ConversationDigest append(ConversationDigest d){return d;}};
        var service=new ConversationMemoryService(unsafe,generator,false,24576,8);
        assertTrue(service.prepare("work","chat",originals,java.util.function.Supplier::get).summaries().isEmpty());
    }
    @Test void concurrentPreparationSharesOneGenerationWithoutHoldingABusinessLock() throws Exception {
        var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        var service=new ConversationMemoryService(store,(w,c,m,f,t)->{
            entered.countDown();assertTrue(release.await(5,java.util.concurrent.TimeUnit.SECONDS));return generator.generate(w,c,m,f,t);
        },true,24576,8);
        var executor=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var a=executor.submit(()->service.prepare("work","chat",history(),java.util.function.Supplier::get));
            assertTrue(entered.await(5,java.util.concurrent.TimeUnit.SECONDS));
            var b=executor.submit(()->service.prepare("work","chat",history(),java.util.function.Supplier::get));
            release.countDown();assertEquals(a.get(5,java.util.concurrent.TimeUnit.SECONDS),b.get(5,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(1,calls.get());assertEquals(1,store.list("work","chat").size());
        }finally{release.countDown();executor.shutdownNow();}
    }
    @Test void generationInterruptPreservesTheThreadFlagWithoutSaving() {
        var service=new ConversationMemoryService(store,(w,c,m,f,t)->{throw new InterruptedException();},true,24576,8);
        try {
            assertEquals("INTERRUPTED",service.prepare("work","chat",history(),java.util.function.Supplier::get).summaryStatus());
            assertTrue(Thread.currentThread().isInterrupted());assertTrue(store.list("work","chat").isEmpty());
        }finally{Thread.interrupted();}
    }
    @Test void existingValidCoverageSurvivesAFailedNextSegment() throws Exception {
        var messages=new ArrayList<>(history());messages.remove(messages.size()-1);
        for(int i=12;i<24;i++)messages.add(new ChatMessage(i%2==0?"user":"assistant","原文"+i));
        messages.add(new ChatMessage("user","继续"));
        var first=generator.generate("work","chat",messages,0,4);store.append(first);
        var service=new ConversationMemoryService(store,(w,c,m,f,t)->{throw new IllegalArgumentException("bad JSON");},true,24576,8);
        var view=service.prepare("work","chat",messages,java.util.function.Supplier::get);
        assertEquals("FAILED",view.summaryStatus());assertEquals(List.of(first),view.summaries());
        assertEquals(4,view.gaps().get(0).fromIndex());
    }
    @Test void aSummaryOmittedByTheViewBudgetIsNotRegeneratedAsIfItWereMissing() {
        var messages=new ArrayList<ChatMessage>();for(int i=0;i<40;i++)messages.add(new ChatMessage(i%2==0?"user":"assistant","原文"+i));
        messages.add(new ChatMessage("user","继续"));
        for(int from=0;from<32;from+=8) {
            var items=new ArrayList<ConversationDigest.Item>();
            for(int i=0;i<8;i++)items.add(new ConversationDigest.Item(ConversationDigest.Kind.AUTHOR_INTENT,"摘要".repeat(300),List.of(new ConversationDigest.Evidence(from,messages.get(from).content()))));
            store.append(new ConversationDigest("work","chat",from,from+8,ConversationDigest.hash(messages,from,from+8),"conversation-digest-1","fake",items));
        }
        var service=new ConversationMemoryService(store,generator,true,24576,8);
        var view=service.prepare("work","chat",messages,java.util.function.Supplier::get);
        assertEquals("PARTIAL",view.summaryStatus());assertFalse(view.gaps().isEmpty());assertEquals(0,calls.get());
    }
}
