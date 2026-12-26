package com.shinianjava.application.memory;

import com.shinianjava.agent.context.ConversationMemory;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.memory.conversation.*;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;

/** One bounded raw-source segment per frozen turn. No business lock is held while generating. */
@Service
public final class ConversationMemoryService {
 public static final String PROTOCOL="conversation-digest-1";
 private record Key(String work,String conversation,String source) {}
 private final ConversationDigestStore store;
 private final ConversationDigestGenerator generator;
 private final boolean enabled;
 private final int maxBytes,maxMessages;
 private final LinkedHashMap<Key,CompletableFuture<ConversationMemory.Window>> turns=new LinkedHashMap<>();
 public ConversationMemoryService(ConversationDigestStore store,ConversationDigestGenerator generator,
   @Value("${agent.memory.digest.enabled:false}") boolean enabled,
   @Value("${agent.memory.digest.max-source-bytes:24576}") int maxBytes,
   @Value("${agent.memory.digest.max-segment-messages:8}") int maxMessages) {
  if(maxBytes<1||maxMessages<1)throw new IllegalArgumentException("摘要预算必须为正数");
  this.store=store;this.generator=generator;this.enabled=enabled;this.maxBytes=maxBytes;this.maxMessages=maxMessages;
 }
 public ConversationMemory.Window prepare(String work,String conversation,List<ChatMessage> messages,
    Function<Supplier<ConversationDigest>,ConversationDigest> guard) {
  var frozen=List.copyOf(messages);ConversationMemory.window(frozen);
  var key=new Key(work,conversation,ConversationDigest.hash(frozen,0,frozen.size()));
  CompletableFuture<ConversationMemory.Window> future;boolean owner=false;
  synchronized(turns) {
   future=turns.get(key);
   if(future==null) {
    // Never evict in-flight entries, and bound admission instead of growing without limit.
    if(turns.size()>=128)turns.entrySet().removeIf(e->e.getValue().isDone());
    if(turns.size()>=128)return ConversationMemory.window(frozen,List.of(),"BUSY");
    future=new CompletableFuture<>();turns.put(key,future);owner=true;
   }
  }
  if(owner) {
   try {future.complete(build(work,conversation,frozen,guard));}
   catch(Exception failure){future.complete(ConversationMemory.window(frozen,List.of(),"FAILED"));}
   catch(Error failure){future.completeExceptionally(failure);throw failure;}
  }
  try{return future.get();}
  catch(InterruptedException e){Thread.currentThread().interrupt();return ConversationMemory.window(frozen,List.of(),"INTERRUPTED");}
  catch(ExecutionException e){throw new IllegalStateException("摘要准备异常",e.getCause());}
 }
 private ConversationMemory.Window build(String work,String conversation,List<ChatMessage> messages,
     Function<Supplier<ConversationDigest>,ConversationDigest> guard) {
  var saved=new ArrayList<ConversationDigest>();
  try {
   saved.addAll(store.list(work,conversation).stream().filter(d->work.equals(d.workId())&&conversation.equals(d.conversationId())
    &&PROTOCOL.equals(d.promptVersion())&&d.matches(messages)).toList());
   var view=ConversationMemory.window(messages,saved,"READY");
   if(view.gaps().isEmpty())return view;
   if(!enabled)return ConversationMemory.window(messages,saved,"DISABLED");
   int covered=coveredBoundary(saved,view.archivedBeforeIndex());
   if(covered>=view.archivedBeforeIndex())return ConversationMemory.window(messages,saved,"PARTIAL");
   int limit=saved.stream().filter(d->d.fromIndex()>covered)
      .mapToInt(ConversationDigest::fromIndex).min().orElse(view.archivedBeforeIndex());
   int from=covered,through=from,bytes=0;
   while(through<limit&&through-from<maxMessages) {
    int next=messages.get(through).content().getBytes(StandardCharsets.UTF_8).length+64;
    if(next>maxBytes-bytes)break;bytes+=next;through++;
   }
   if(through==from)return ConversationMemory.window(messages,saved,"SOURCE_TOO_LARGE");
   var digest=generator.generate(work,conversation,messages,from,through);
   if(digest==null||!work.equals(digest.workId())||!conversation.equals(digest.conversationId())
     ||digest.fromIndex()!=from||digest.throughIndex()!=through||!PROTOCOL.equals(digest.promptVersion())||!digest.matches(messages))
     throw new IllegalArgumentException("摘要来源校验失败");
   if(new tools.jackson.databind.ObjectMapper().writeValueAsBytes(digest).length>ConversationMemory.MAX_SUMMARY_BYTES)
     throw new IllegalArgumentException("摘要条目超过窗口预算");
   saved.add(guard.apply(()->store.append(digest)));
   var result=ConversationMemory.window(messages,saved,"READY");
   return result.gaps().isEmpty()?result:ConversationMemory.window(messages,saved,"PARTIAL");
  } catch(InterruptedException e){Thread.currentThread().interrupt();return ConversationMemory.window(messages,saved,"INTERRUPTED");}
    catch(Exception e){return ConversationMemory.window(messages,saved,"FAILED");}
 }
 private static int coveredBoundary(List<ConversationDigest> saved,int archiveEnd) {
  int end=0;for(var d:saved.stream().sorted(Comparator.comparingInt(ConversationDigest::fromIndex)).toList()){
   if(d.throughIndex()>archiveEnd)continue;if(d.fromIndex()>end)break;end=Math.max(end,d.throughIndex());
  }return end;
 }
}
