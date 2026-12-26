package com.shinianjava.agent.routing.platform;

import java.util.List;

public record PlatformSelectionDecision(Action action, String profileId, String reason, List<Evidence> evidence) {
    public static final String SCHEMA_VERSION = "platform-selection-v1";
    public enum Action { SELECT, ASK_DETAILS }
    public record Evidence(int messageIndex, String quote) {}
    public PlatformSelectionDecision { evidence = evidence == null ? List.of() : List.copyOf(evidence); }
}
