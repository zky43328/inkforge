package com.shinianjava.persistence;

import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.application.persistence.*;
import com.shinianjava.conversation.service.WorkConversationService;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import java.util.Map;

/** A child JVM exits without closing Spring/Hikari; used only with the isolated test database. */
public class MySqlCrashFixture {
    public static void main(String[] args){
        if(!System.getenv("SHINIAN_DB_URL").contains("shinian_s02_test"))throw new IllegalStateException("仅限隔离验收库");
        var app=new SpringApplicationBuilder(ShinianJavaApplication.class).web(WebApplicationType.NONE).profiles("mysql")
                .properties("spring.main.banner-mode=off","logging.level.root=ERROR").run("--storage.snapshot-file="+args[3]);
        String work=args[0],conversation=args[1],mode=args[2];
        var journal=app.getBean(MySqlOperationJournal.class);
        journal.execute("CRASH",work,conversation,"crashed",Map.of("command","生成"),0,String.class,()->{
            if(!"BEFORE_EFFECT".equals(mode))app.getBean(MySqlCommitBoundary.class).inWork(work,()->{
                app.getBean(WorkConversationService.class).addAssistantMessage(work,conversation,1,"已经保存的稿件回复");
                if("RECEIPT_COMMITTED".equals(mode))journal.checkpoint("历史回执");return null;
            });
            Runtime.getRuntime().halt(23);return "不应执行";
        });
    }
}
