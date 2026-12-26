package com.shinianjava.application.host;

import com.shinianjava.agent.skill.LoadedSkill;
import com.shinianjava.application.publication.PublicationSetup;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.writing.chapter.ChapterModels;
import com.shinianjava.writing.chapter.PlotPlan;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.work.Work;
import java.util.List;

public final class HostModels {
    private HostModels() {}
    public enum Action { DISCUSS, OUTLINE_DRAFT, OUTLINE_ADOPT, PLATFORM_SELECT,
                         REQUIREMENT_SET, CHAPTER_DRAFT, CHAPTER_ADOPT, CHAPTER_RESTORE }
    public record Basis(String workId,String conversationId,int messageCount,String outlineDigest,
                        long requirementVersion,long selectionRevision,long chapterRevision) {}
    public record Context(Work work,Basis basis,List<ChatMessage> messages,List<OutlineVersion> outlines,
                          WorkRequirementSnapshot requirements,PublicationSetup publication,
                          ChapterModels.Library chapters,LoadedSkill skill) {}
    public record Command(String operationId,Basis expected,Action action,String authorMessage,String content,
                          String title,String chapterId,Integer version,String profileId,String key,String value,
                          List<PlotPlan.Evidence> evidence) {}
    public record Receipt(String operationId,String outcome,Action action,Integer savedVersion,String chapterId,
                          Basis basis,String reply) {}
}
