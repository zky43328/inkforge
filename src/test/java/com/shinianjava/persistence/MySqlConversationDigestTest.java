package com.shinianjava.persistence;
import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.application.memory.*;
import com.shinianjava.memory.conversation.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.*;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test_memory_m1_1225.*")
class MySqlConversationDigestTest {
 @TempDir Path directory;
 private ConfigurableApplicationContext open(){
  return new SpringApplicationBuilder(ShinianJavaApplication.class).web(WebApplicationType.NONE).profiles("mysql")
   .properties("spring.main.banner-mode=off","logging.level.root=WARN")
   .run("--storage.snapshot-file="+directory.resolve("legacy.json"),"--agent.memory.digest.enabled=false");
 }
 private String[] seed(ConfigurableApplicationContext app){
  var work=app.getBean(WorkService.class).create("虚构灯塔测试").id();var chats=app.getBean(WorkConversationService.class);var chat=chats.create(work).id();
  for(int i=0;i<12;i++) {
   if(i%2==0)chats.addUserMessage(work,chat,i==0?"含蓄但不要冷淡":"作者原文"+i);
   else chats.addAssistantMessage(work,chat,i,"助手建议"+i);
  }
  chats.addUserMessage(work,chat,"继续讨论，不要改稿");return new String[]{work,chat};
 }
 private ConversationDigest digest(String w,String c,List<ChatMessage> m,int from,int through){
  return new ConversationDigest(w,c,from,through,ConversationDigest.hash(m,from,through),ConversationMemoryService.PROTOCOL,"offline-fake",
    List.of(new ConversationDigest.Item(ConversationDigest.Kind.AUTHOR_FEEDBACK,"保持含蓄与温度",List.of(new ConversationDigest.Evidence(from,m.get(from).content())))));
 }
 @Test void sourceGuardedSummaryAndOriginalsSurviveRestartWithoutAnotherModelCall(){
  String[] scope;List<ChatMessage> originals;ConversationDigest saved;var calls=new AtomicInteger();
  try(var app=open()) {
   scope=seed(app);var chats=app.getBean(WorkConversationService.class);originals=chats.getMessages(scope[0],scope[1]);
   var store=app.getBean(ConversationDigestStore.class);
   var service=new ConversationMemoryService(store,(w,c,m,f,t)->{assertFalse(TransactionSynchronizationManager.isActualTransactionActive());calls.incrementAndGet();return digest(w,c,m,f,t);},true,24576,8);
   chats.useMemory(service);var view=chats.prepareMemory(scope[0],scope[1],originals);
   assertEquals("READY",view.summaryStatus());saved=view.summaries().get(0);assertEquals(1,calls.get());
   assertEquals(originals,chats.getMessages(scope[0],scope[1]));
   chats.commitIfMessagesUnchanged(scope[0],scope[1],originals,()->store.append(saved));
   assertEquals(1,store.list(scope[0],scope[1]).size());
  }
  try(var app=open()) {
   var chats=app.getBean(WorkConversationService.class);assertEquals(originals,chats.getMessages(scope[0],scope[1]));
   var store=app.getBean(ConversationDigestStore.class);assertEquals(List.of(saved),store.list(scope[0],scope[1]));
   var service=new ConversationMemoryService(store,(w,c,m,f,t)->{fail("restart must not regenerate");return null;},true,24576,8);
   chats.useMemory(service);assertEquals(List.of(saved),chats.prepareMemory(scope[0],scope[1],originals).summaries());
   assertFalse(java.nio.file.Files.exists(directory.resolve("legacy.json")));
  }
 }
 @Test void lateSummaryDoesNotSaveAndOldOriginalsRemainIntact(){
  try(var app=open()) {
   var scope=seed(app);var chats=app.getBean(WorkConversationService.class);var originals=chats.getMessages(scope[0],scope[1]);var store=app.getBean(ConversationDigestStore.class);
   chats.useMemory(new ConversationMemoryService(store,(w,c,m,f,t)->{chats.addUserMessage(w,c,"新消息改变依据");return digest(w,c,m,f,t);},true,24576,8));
   assertEquals("FAILED",chats.prepareMemory(scope[0],scope[1],originals).summaryStatus());assertTrue(store.list(scope[0],scope[1]).isEmpty());
   assertEquals(originals,chats.getMessages(scope[0],scope[1]).subList(0,originals.size()));
  }
 }
 @Test void transactionRollbackAndScopeIsolationAreEnforced(){
  try(var app=open()) {
   var scope=seed(app);var chats=app.getBean(WorkConversationService.class);var originals=chats.getMessages(scope[0],scope[1]);var store=app.getBean(ConversationDigestStore.class);
   var d=digest(scope[0],scope[1],originals,0,4);
   assertThrows(IllegalStateException.class,()->store.append(d));
   assertThrows(IllegalStateException.class,()->chats.commitIfMessagesUnchanged(scope[0],scope[1],originals,()->{store.append(d);throw new IllegalStateException("rollback");}));
   assertTrue(store.list(scope[0],scope[1]).isEmpty());
   chats.commitIfMessagesUnchanged(scope[0],scope[1],originals,()->store.append(d));
   var other=seed(app);assertTrue(store.list(other[0],scope[1]).isEmpty());assertTrue(store.list(scope[0],other[1]).isEmpty());
   assertThrows(IllegalStateException.class,()->chats.commitIfMessagesUnchanged(other[0],other[1],chats.getMessages(other[0],other[1]),()->store.append(d)));
   assertEquals(1,store.list(scope[0],scope[1]).size());
  }
 }
 @Test void preparationRefusesToCallTheModelInsideABusinessTransaction(){
  try(var app=open()) {
   var scope=seed(app);var chats=app.getBean(WorkConversationService.class);var originals=chats.getMessages(scope[0],scope[1]);
   assertThrows(IllegalStateException.class,()->chats.commitIfMessagesUnchanged(scope[0],scope[1],originals,()->chats.prepareMemory(scope[0],scope[1],originals)));
  }
 }
}
