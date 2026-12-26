package com.shinianjava.persistence;

import com.shinianjava.ShinianJavaApplication;
import com.shinianjava.writing.work.WorkService;
import com.shinianjava.conversation.service.WorkConversationService;
import com.shinianjava.application.requirement.WorkRequirementService;
import com.shinianjava.writing.outline.OutlineVersionService;
import com.shinianjava.writing.snapshot.WritingSnapshotService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import java.nio.file.Path;
import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.application.publication.PlatformProfileCatalog;
import com.shinianjava.agent.context.WritingContextAssembler;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="SHINIAN_DB_URL", matches=".*shinian_s02_test.*")
class MySqlStorageTest {
    @TempDir Path directory;
    private ConfigurableApplicationContext open() {
        return new SpringApplicationBuilder(ShinianJavaApplication.class)
                .web(WebApplicationType.NONE).profiles("mysql")
                .properties("storage.snapshot-file="+directory.resolve("legacy.json"),
                        "spring.main.banner-mode=off", "logging.level.root=WARN")
                .run("--storage.snapshot-file="+directory.resolve("legacy.json"));
    }
    @Test void workConversationAndConfirmedRequirementsSurviveNewApplicationContext() {
        String work, conversation;
        try(var first=open()) {
            work=first.getBean(WorkService.class).create("未来的来信🌟").id();
            var chats=first.getBean(WorkConversationService.class);
            conversation=chats.create(work).id();
            chats.addUserMessage(work,conversation,"结局应当温暖");
            first.getBean(WorkRequirementService.class).confirm(work,"ending","温暖",conversation,0);
        }
        try(var second=open()) {
            assertNotNull(second.getBean(WorkService.class).getById(work),"作品必须从数据库恢复");
            assertEquals("未来的来信🌟",second.getBean(WorkService.class).getById(work).idea());
            assertEquals("结局应当温暖",second.getBean(WorkConversationService.class).getMessages(work,conversation).get(0).content());
            var snapshot=second.getBean(WorkRequirementService.class).getSnapshot(work);
            assertEquals(1,snapshot.version());
            assertEquals("温暖",snapshot.requirements().get(0).value());
        }
    }
    @Test void adoptedAndPendingOutlinesRemainDistinctAfterRestart() {
        String work;
        try(var first=open()) {
            work=first.getBean(WorkService.class).create("城市里的未来信箱").id();
            var chats=first.getBean(WorkConversationService.class);
            String conversation=chats.create(work).id();
            chats.addUserMessage(work,conversation,"先写一版，再调整结局");
            var outlines=first.getBean(OutlineVersionService.class);
            chats.commitIfMessagesUnchanged(work,conversation,chats.getMessages(work,conversation),0,
                    ()->outlines.createPending(work,"第一幕：收到信。第二幕：重逢。",0));
            outlines.accept(work,1);
            chats.commitIfMessagesUnchanged(work,conversation,chats.getMessages(work,conversation),0,
                    ()->outlines.createPending(work,"第一幕：收到信。第二幕：等待。",0));
        }
        try(var second=open()) {
            var outlines=second.getBean(OutlineVersionService.class);
            assertFalse(java.nio.file.Files.exists(directory.resolve("legacy.json")),"mysql模式不能把大纲偷偷写回旧JSON");
            assertEquals(2,outlines.getHistory(work).size());
            assertEquals(1,outlines.getCurrentAccepted(work).version());
            assertEquals(2,outlines.getLatestPending(work).version());
        }
    }
    @Test void platformChoiceAndExactSkillBindingSurviveRestart() throws Exception {
        String work; PlatformSelection selection;
        try(var first=open()) {
            work=first.getBean(WorkService.class).create("未来信件测试").id();
            var chats=first.getBean(WorkConversationService.class);
            String conversation=chats.create(work).id();chats.addUserMessage(work,conversation,"给我大纲");
            var outlines=first.getBean(OutlineVersionService.class);
            chats.commitIfMessagesUnchanged(work,conversation,chats.getMessages(work,conversation),0,()->outlines.createPending(work,"收到信，寻找寄信人。",0));outlines.accept(work,1);
            var binding=WritingContextAssembler.binding(first.getBean(PlatformProfileCatalog.class).load("zhihu_yanxuan_female"));
            selection=new PlatformSelection(work,1,"zhihu","zhihu_yanxuan_female",binding,1,0,new PlatformSelection.Source("OPTION",conversation,null,"sql-platform"));
            first.getBean(WritingSnapshotService.class).selectPlatformIfUnchanged(work,outlines.getHistory(work),0,selection);
        }
        try(var second=open()) {
            assertEquals(selection,second.getBean(WritingSnapshotService.class).getCurrentPlatformSelection(work));
            assertFalse(java.nio.file.Files.exists(directory.resolve("legacy.json")));
        }
    }
    @Test void failedAdoptionCommitRollsBackStatusHeadsAndAssistantMessage() {
        try(var app=open()) {
            String work=app.getBean(WorkService.class).create("事务回滚").id();
            var chats=app.getBean(WorkConversationService.class);String conversation=chats.create(work).id();
            chats.addUserMessage(work,conversation,"采用这版");
            var outlines=app.getBean(OutlineVersionService.class);
            chats.commitIfMessagesUnchanged(work,conversation,chats.getMessages(work,conversation),0,()->outlines.createPending(work,"一封来自未来的信。",0));
            var requirements=app.getBean(WorkRequirementService.class);
            assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->requirements.commitIfRequirementsUnchanged(work,0,()->chats.commitIfMessagesUnchanged(work,conversation,chats.getMessages(work,conversation),0,()->{
                outlines.accept(work,1);chats.addAssistantMessage(work,conversation,1,"已经采用");
                app.getBean(com.shinianjava.application.persistence.WorkflowMapper.class).workflow(work,conversation,"{}",java.util.UUID.randomUUID().toString(),null,null);
                return null; // The actual foreign-key violation above must roll back the adoption and reply.
            })));
            assertNull(outlines.getCurrentAccepted(work));assertEquals(1,outlines.getLatestPending(work).version());
            assertEquals(1,chats.getMessages(work,conversation).size());
        }
    }
    @Test void crossWorkSourceIsRejectedWithoutPublishingRequirements() {
        try(var app=open()) {
            var works=app.getBean(WorkService.class);String a=works.create("A").id(),b=works.create("B").id();
            var chats=app.getBean(WorkConversationService.class);String conversation=chats.create(a).id();chats.addUserMessage(a,conversation,"温暖结局");
            var requirements=app.getBean(WorkRequirementService.class);
            assertThrows(org.springframework.web.server.ResponseStatusException.class,()->requirements.confirm(b,"ending","温暖",conversation,0));
            assertEquals(0,requirements.getSnapshot(b).version());
        }
    }
    @Test void changedMessagesAndOutlineBasisRejectLateCommit() {
        try(var app=open()) {
            String work=app.getBean(WorkService.class).create("依据变化").id();
            var chats=app.getBean(WorkConversationService.class);String conversation=chats.create(work).id();chats.addUserMessage(work,conversation,"首稿");
            var before=chats.getMessages(work,conversation);var outlines=app.getBean(OutlineVersionService.class);var basis=outlines.freezeReview(work);
            chats.addUserMessage(work,conversation,"改要求");
            assertThrows(org.springframework.web.server.ResponseStatusException.class,()->chats.commitIfMessagesUnchanged(work,conversation,before,0,()->outlines.createPending(work,"不能保存",0)));
            chats.commitIfMessagesUnchanged(work,conversation,chats.getMessages(work,conversation),1,()->outlines.createPending(work,"新的待审稿",1));
            assertThrows(org.springframework.web.server.ResponseStatusException.class,()->outlines.createPendingIfUnchanged(basis,"旧判断",0));
            assertEquals(1,outlines.getHistory(work).size());
        }
    }
}
