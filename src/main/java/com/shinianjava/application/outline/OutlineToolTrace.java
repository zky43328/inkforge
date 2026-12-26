package com.shinianjava.application.outline;

import com.shinianjava.runtime.tool.ToolRunTrace;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Keeps the outline HTTP and stored receipt fields compatible with earlier runs. */
public record OutlineToolTrace(String runId, String workId, String conversationId,
        Integer expectedAcceptedVersion, Integer acceptedVersion, String promptVersion,
        String protocolVersion, String toolVersion, String startedAt, String finishedAt,
        long elapsedMillis, int questionChars, String questionSha256, int modelCalls,
        int toolAttempts, int toolSuccesses, String stopReason, List<ToolRunTrace.Step> steps,
        String taskType, String modelName) {
    private static final String EXPECTED = "expectedAcceptedVersion";
    private static final String ACCEPTED = "acceptedVersion";

    public static Map<String, Long> basisVersions(Integer expected, Integer accepted) {
        var versions = new HashMap<String, Long>();
        if (expected != null) versions.put(EXPECTED, expected.longValue());
        if (accepted != null) versions.put(ACCEPTED, accepted.longValue());
        return versions;
    }

    private static Integer version(ToolRunTrace trace, String name) {
        Long value = trace.basisVersions().get(name);
        return value == null ? null : Math.toIntExact(value);
    }

    public static OutlineToolTrace from(ToolRunTrace trace) {
        return from(trace, false);
    }

    public static OutlineToolTrace from(ToolRunTrace trace, boolean recoveredCommit) {
        if (trace == null) return null;
        return new OutlineToolTrace(trace.runId(), trace.workId(), trace.conversationId(),
                version(trace, EXPECTED), version(trace, ACCEPTED),
                trace.promptVersion(), trace.protocolVersion(), trace.toolVersion(), trace.startedAt(),
                trace.finishedAt(), trace.elapsedMillis(), trace.questionChars(), trace.questionSha256(),
                trace.modelCalls(), trace.toolAttempts(), recoveredCommit ? Math.max(1, trace.toolSuccesses()) : trace.toolSuccesses(),
                recoveredCommit ? "TOOL_COMMITTED_RESULT_RECOVERED" : trace.stopReason(), trace.steps(),
                trace.taskType(), trace.modelName());
    }
}
