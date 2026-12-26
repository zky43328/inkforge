package com.shinianjava.persistence;

import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.application.persistence.*;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.conversation.service.WorkConversationService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test.*")
class MySqlOperationTest {
    @TempDir Path directory;
    ConfigurableApplicationContext open(){return new SpringApplicationBuilder(ShinianJavaApplication.class)
            .profiles("mysql").web(WebApplicationType.NONE).properties("spring.main.banner-mode=off","logging.level.root=WARN")
            .run("--storage.snapshot-file="+directory.resolve("legacy.json"));}
    @Test void originalIdAndSourceAliasReplayAcrossRestartWithoutCallingModelAgain(){
        String work,conversation;var calls=new AtomicInteger();
        try(var app=open()){
            work=app.getBean(WorkService.class).create("重启幂等").id();
            conversation=app.getBean(WorkConversationService.class).create(work).id();
            app.getBean(WorkConversationService.class).addUserMessage(work,conversation,"生成大纲");
            assertEquals("第一版",app.getBean(MySqlOperationJournal.class).execute("TEST",work,conversation,"one",Map.of("text","生成"),0,String.class,()->{calls.incrementAndGet();return "第一版";}));
        }
        try(var app=open()){
            var journal=app.getBean(MySqlOperationJournal.class);
            assertEquals("第一版",journal.execute("TEST",work,conversation,"one",Map.of("text","生成"),0,String.class,()->{calls.incrementAndGet();return "错误";}));
            assertEquals("第一版",journal.execute("TEST",work,conversation,"alias",Map.of("text","生成"),0,String.class,()->{calls.incrementAndGet();return "错误";}));
            assertThrows(org.springframework.web.server.ResponseStatusException.class,()->journal.execute("TEST",work,conversation,"one",Map.of("text","改内容"),0,String.class,()->"错误"));
            assertEquals(1,calls.get());
        }
    }
    @Test void domainWriteAndReceiptRollbackTogether(){
        try(var app=open()){
            String work=app.getBean(WorkService.class).create("回执原子性").id();
            var chats=app.getBean(WorkConversationService.class);String conversation=chats.create(work).id();
            var journal=app.getBean(MySqlOperationJournal.class);
            assertThrows(IllegalStateException.class,()->journal.execute("TEST",work,conversation,"fail",Map.of(),null,String.class,()->
                app.getBean(MySqlCommitBoundary.class).inWork(work,()->{
                    chats.addUserMessage(work,conversation,"应回滚");journal.checkpoint("不能回放");throw new IllegalStateException("提交前失败");
                })));
            assertTrue(chats.getMessages(work,conversation).isEmpty());
            assertThrows(org.springframework.web.server.ResponseStatusException.class,()->journal.read("TEST",work,conversation,"fail",String.class));
        }
    }
}
