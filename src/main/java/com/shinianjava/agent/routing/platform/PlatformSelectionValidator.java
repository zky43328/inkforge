package com.shinianjava.agent.routing.platform;

import java.util.Set;

/** Evidence validation proves provenance, not the semantic correctness of a selection. */
public final class PlatformSelectionValidator {
    private static final Set<String> PROFILES = Set.of("zhihu_yanxuan", "zhihu_yanxuan_female", "zhihu_yanxuan_male");
    private PlatformSelectionValidator() {}
    public static PlatformSelectionDecision validate(PlatformSelectionInput input, PlatformSelectionDecision decision) {
        int index = input.sourceMessageIndex();
        if (index < 0 || index != input.messages().size() - 1 || !"user".equals(input.messages().get(index).role())
                || decision == null || decision.action() == null || !text(decision.reason(), 1000)
                || decision.evidence().isEmpty() || decision.evidence().size() > 3) throw invalid();
        if (decision.action() == PlatformSelectionDecision.Action.SELECT) {
            if (decision.profileId() == null || !PROFILES.contains(decision.profileId())
                    || input.options().stream().noneMatch(o -> o.profileId().equals(decision.profileId()))) throw invalid();
        } else if (decision.profileId() != null) throw invalid();
        for (var evidence : decision.evidence()) {
            if (evidence.messageIndex() != index || !text(evidence.quote(), 2000)
                    || !input.messages().get(index).content().contains(evidence.quote())) throw invalid();
        }
        return decision;
    }
    private static boolean text(String value, int maximum) {
        return value != null && !value.isBlank() && value.length() <= maximum;
    }
    private static PlatformInterpretationException invalid() { return new PlatformInterpretationException("MODEL_OUTPUT_INVALID"); }
}
