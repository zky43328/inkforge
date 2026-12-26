package com.shinianjava.runtime.tool;

import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Returned with this attempt only. Does not retain question, outline or model text. */
public record ToolRunTrace(String runId, String workId, String conversationId,
        Map<String, Long> basisVersions, String taskType, String modelName, String promptVersion,
        String protocolVersion, String toolVersion, String startedAt, String finishedAt,
        long elapsedMillis, int questionChars, String questionSha256, int modelCalls,
        int toolAttempts, int toolSuccesses, String stopReason, List<Step> steps) {
    public ToolRunTrace { steps = List.copyOf(steps); basisVersions = Map.copyOf(basisVersions); }
    public record Step(String stage, String callId, String toolName, String status, long elapsedMillis,
                       int inputChars, String inputSha256, int outputChars, String outputSha256) {}
    public ToolRunTrace withStopReason(String reason) {
        return new ToolRunTrace(runId,workId,conversationId,basisVersions,taskType,modelName,promptVersion,
                protocolVersion,toolVersion,startedAt,finishedAt,elapsedMillis,questionChars,questionSha256,
                modelCalls,toolAttempts,toolSuccesses,reason,steps);
    }
    public static String digest(String text) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256不可用",e); }
    }
}
