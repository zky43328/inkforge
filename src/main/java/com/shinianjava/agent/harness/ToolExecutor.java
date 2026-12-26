package com.shinianjava.agent.harness;

import com.shinianjava.llm.toolcalling.ToolDefinition;

public interface ToolExecutor {
    ToolDefinition definition();
    Result execute(String arguments);
    /** Read capabilities may freeze additional business versions; check again before the final reply commit. */
    default void verifyBasis() {}
    /** A write tool calls this check inside its commit lock, immediately before persistence. */
    default Result execute(String arguments, Runnable beforeCommit) { return execute(arguments); }
    record Result(String status, String content) {
        public static final String ALREADY_READ = "ALREADY_READ";

        public Result {
            if (status == null || status.isBlank() || content == null || content.isBlank()) {
                throw new IllegalArgumentException("工具结果必须包含状态和内容");
            }
        }
    }
}
