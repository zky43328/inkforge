package com.shinianjava.agent.context;

import com.shinianjava.agent.skill.LoadedSkill;
import com.shinianjava.writing.outline.OutlineVersion;
import com.shinianjava.writing.platform.PlatformSelection;
import com.shinianjava.writing.requirement.WorkRequirementSnapshot;
import com.shinianjava.writing.work.Work;

/** An immutable preparation receipt. It has not been sent to a model. */
public record WritingContext(String stage, Work work, OutlineVersion outline,
                             WorkRequirementSnapshot requirements, PlatformSelection selection,
                             LoadedSkill skill, Basis basis) {
    public record Basis(String workId, int acceptedOutlineVersion, long requirementVersion,
                        long selectionRevision, PlatformSelection.SkillBinding skill) {}
}
