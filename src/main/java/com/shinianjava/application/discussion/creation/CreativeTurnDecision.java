package com.shinianjava.application.discussion.creation;

import java.util.List;
import com.shinianjava.application.requirement.change.RequirementChange;

/** 模型提出下一步；结构／证据可校验，但不能据此证明语义一定正确。 */
public record CreativeTurnDecision(String schemaVersion, Action action, String reason, String reply,
                                   List<Evidence> evidence, List<String> requirementKeys,
                                   List<RequirementChange> requirementChanges) {
    public enum Action { DISCUSS, ASK_DETAILS, ASK_REQUIREMENT_CHANGE, GENERATE_OUTLINE }
    public record Evidence(int messageIndex, String quote) {}
    public CreativeTurnDecision {
        evidence = List.copyOf(evidence);
        requirementKeys = List.copyOf(requirementKeys);
        requirementChanges = List.copyOf(requirementChanges);
    }
}
