package com.shinianjava.agent.context;

import com.shinianjava.agent.skill.LoadedSkill;
import com.shinianjava.writing.outline.*;
import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.work.Work;
import org.springframework.stereotype.Component;

/** Pure assembly only: no storage, model, conversation or tool permission changes. */
@Component
public final class WritingContextAssembler {
    public WritingContext assemble(Work work, OutlineVersion outline, WorkRequirementSnapshot requirements,
                                   PlatformSelection selection, LoadedSkill skill) {
        if (work == null || outline == null || requirements == null || selection == null || skill == null
                || outline.status() != OutlineVersionStatus.ACCEPTED
                || !work.id().equals(outline.workId()) || !work.id().equals(requirements.workId())
                || !work.id().equals(selection.workId()) || !selection.platformId().equals(skill.platformId())
                || !selection.profileId().equals(skill.profileId()) || !selection.skill().equals(binding(skill)))
            throw new IllegalArgumentException("正文输入必须属于同一作品，并使用已采用大纲及已确认Skill");
        return new WritingContext("PREPARED", work, outline, requirements, selection, skill,
                new WritingContext.Basis(work.id(), outline.version(), requirements.version(), selection.revision(), binding(skill)));
    }
    public static PlatformSelection.SkillBinding binding(LoadedSkill skill) {
        return new PlatformSelection.SkillBinding(skill.skillId(), skill.version(), skill.bundleSha256(),
                skill.resources().stream().map(r -> new PlatformSelection.Resource(r.path(), r.sha256(), r.bytes())).toList());
    }
}
