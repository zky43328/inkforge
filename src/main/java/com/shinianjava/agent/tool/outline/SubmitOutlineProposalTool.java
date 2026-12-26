package com.shinianjava.agent.tool.outline;

import com.shinianjava.agent.harness.ToolExecutor;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;

/** The application supplies scope, basis and operation identity; the model supplies content only. */
public final class SubmitOutlineProposalTool implements ToolExecutor {
    public static final String NAME = "submit_outline_proposal";
    @FunctionalInterface public interface Submitter { String submit(String content, Runnable beforeCommit); }
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final Submitter submitter;
    private final int maxChars, maxArgumentBytes;

    public SubmitOutlineProposalTool(Submitter submitter, int maxChars, int maxArgumentBytes) {
        if (maxChars <= 0 || maxArgumentBytes <= 0) throw new IllegalArgumentException("提案工具预算必须为正数");
        this.submitter = java.util.Objects.requireNonNull(submitter);
        this.maxChars = maxChars;
        this.maxArgumentBytes = maxArgumentBytes;
    }
    public ToolDefinition definition() {
        return new ToolDefinition(NAME, "提交当前任务的完整待审大纲；只保存待审版本，不采用或覆盖旧稿",
                "{\"type\":\"object\",\"properties\":{\"content\":{\"type\":\"string\"}},\"required\":[\"content\"],\"additionalProperties\":false}");
    }
    public Result execute(String arguments) { return execute(arguments, () -> {}); }
    @Override public Result execute(String arguments, Runnable beforeCommit) {
        String content;
        try {
            if (arguments == null || arguments.getBytes(StandardCharsets.UTF_8).length > maxArgumentBytes) return invalid();
            var args = JSON.readTree(arguments);
            if (args == null || !args.isObject() || args.size() != 1 || !args.path("content").isTextual()) return invalid();
            content = args.path("content").asString();
            if (content.isBlank() || content.length() > maxChars) return invalid();
        } catch (JacksonException e) { return invalid(); }
        return new Result("OK", submitter.submit(content, beforeCommit));
    }
    private static Result invalid() {
        return new Result("INVALID_TOOL_ARGUMENTS", "{\"status\":\"INVALID_TOOL_ARGUMENTS\",\"message\":\"仅允许指定大小范围内的非空content字符串\"}");
    }
}
