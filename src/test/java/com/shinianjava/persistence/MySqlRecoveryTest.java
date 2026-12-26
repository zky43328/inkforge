package com.shinianjava.persistence;

import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.application.persistence.*;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.conversation.service.WorkConversationService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL",matches=".*shinian_s02_test.*")
class MySqlRecoveryTest {
    @TempDir Path directory;
    ConfigurableApplicationContext open(){return new SpringApplicationBuilder(ShinianJavaApplication.class)
            .profiles("mysql").web(WebApplicationType.NONE).properties("spring.main.banner-mode=off","logging.level.root=WARN")
            .run("--storage.snapshot-file="+directory.resolve("legacy.json"));}
    @Test void idleStudioRetainsItsOriginalMysqlSessionAcrossTheServerIdleTimeout() throws Exception {
        try(var app = new SpringApplicationBuilder(ShinianJavaApplication.class)
                .profiles("mysql").web(WebApplicationType.NONE)
                .run("--spring.main.banner-mode=off", "--logging.level.root=WARN",
                     "--storage.snapshot-file=" + directory.resolve("idle.json"),
                     "--spring.datasource.hikari.connection-init-sql=SET SESSION wait_timeout=3",
                     "--storage.runtime-lease.check-interval-ms=500")) {
            var jdbc = app.getBean(org.springframework.jdbc.core.JdbcTemplate.class);
            String owner = "SELECT IS_USED_LOCK(CONCAT(DATABASE(),':shinian-runtime'))";
            Long before = jdbc.queryForObject(owner, Long.class);
            assertNotNull(before);
            // Leave the studio idle beyond the server's session timeout. No work request may refresh the lease.
            TimeUnit.SECONDS.sleep(5);
            assertEquals(before, jdbc.queryForObject(owner, Long.class));
            app.getBean(MySqlRuntimeLease.class).requireAlive();
        }
    }
    @ParameterizedTest @ValueSource(strings={"BEFORE_EFFECT","RECEIPT_COMMITTED","EFFECT_WITHOUT_RECEIPT"})
    void abruptProcessExitRecoversKnownCommitOrReportsInterruptionWithoutAutomaticRetry(String mode)throws Exception{
        String work,conversation;
        try(var app=open()){
            work=app.getBean(WorkService.class).create("进程退出验收").id();
            var chats=app.getBean(WorkConversationService.class);conversation=chats.create(work).id();chats.addUserMessage(work,conversation,"生成");
        }
        String java=Path.of(System.getProperty("java.home"),"bin","java.exe").toString();
        var child=new ProcessBuilder(java,"-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),
                MySqlCrashFixture.class.getName(),work,conversation,mode,directory.resolve("child.json").toString())
                .redirectErrorStream(true).redirectOutput(directory.resolve("child.log").toFile()).start();
        assertTrue(child.waitFor(45,TimeUnit.SECONDS),"隔离子进程应在45秒内完成");assertEquals(23,child.exitValue());
        var calls=new AtomicInteger();
        try(var app=open()){
            var journal=app.getBean(MySqlOperationJournal.class);
            if("RECEIPT_COMMITTED".equals(mode)){
                assertEquals("历史回执",journal.execute("CRASH",work,conversation,"crashed",Map.of("command","生成"),0,String.class,()->{calls.incrementAndGet();return "重复";}));
            }else{
                var failed=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->journal.execute("CRASH",work,conversation,"crashed",Map.of("command","生成"),0,String.class,()->{calls.incrementAndGet();return "重复";}));
                assertTrue(failed.getReason().contains("OPERATION_INTERRUPTED"));
                if("BEFORE_EFFECT".equals(mode))assertEquals("显式重试",journal.execute("CRASH",work,conversation,"retry",Map.of("command","生成"),0,String.class,()->{calls.incrementAndGet();return "显式重试";}));
                else assertThrows(org.springframework.web.server.ResponseStatusException.class,()->journal.execute("CRASH",work,conversation,"retry",Map.of("command","生成"),0,String.class,()->{calls.incrementAndGet();return "重复";}));
            }
            assertEquals("BEFORE_EFFECT".equals(mode)?1:0,calls.get());
            assertEquals("BEFORE_EFFECT".equals(mode)?1:2,app.getBean(WorkConversationService.class).getMessages(work,conversation).size());
        }
    }
    @Test void concurrentSourceDuplicateDoesNotCallSupplierTwiceOrHoldSqlTransactionAcrossModelWait()throws Exception{
        var pool=Executors.newFixedThreadPool(2);
        try(var app=open()){
            String work=app.getBean(WorkService.class).create("并发重试").id();var chats=app.getBean(WorkConversationService.class);String conversation=chats.create(work).id();chats.addUserMessage(work,conversation,"生成");
            var journal=app.getBean(MySqlOperationJournal.class);var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var calls=new AtomicInteger();
            var first=pool.submit(()->journal.execute("PARALLEL",work,conversation,"one",Map.of(),0,String.class,()->{
                assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());calls.incrementAndGet();entered.countDown();
                try{assertTrue(release.await(15,TimeUnit.SECONDS));}catch(InterruptedException e){throw new RuntimeException(e);}return "完成";
            }));
            assertTrue(entered.await(15,TimeUnit.SECONDS));
            try{
                assertThrows(org.springframework.web.server.ResponseStatusException.class,()->journal.execute("PARALLEL",work,conversation,"alias",Map.of(),0,String.class,()->{calls.incrementAndGet();return "重复";}));
                assertEquals("补充要求",pool.submit(()->chats.addUserMessage(work,conversation,"补充要求")).get(5,TimeUnit.SECONDS).content(),"慢模型不阻挡作者补充消息");
            }finally{release.countDown();}
            assertEquals("完成",first.get(10,TimeUnit.SECONDS));assertEquals(1,calls.get());
        }finally{pool.shutdownNow();}
    }
}
