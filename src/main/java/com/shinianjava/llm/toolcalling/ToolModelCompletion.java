package com.shinianjava.llm.toolcalling;

import com.shinianjava.llm.ModelCallException;

import static com.shinianjava.llm.ModelCallException.FailureCode.*;

/** A validated model turn: a final answer or a request for tools, never tool execution. */
public record ToolModelCompletion(ToolMessage assistantMessage, String finishReason) {
    public ToolModelCompletion {
        if ("length".equals(finishReason)) {
            throw ModelCallException.diagnosed(OUTPUT_TRUNCATED, OUTPUT_TRUNCATED.description());
        }
        if (assistantMessage == null || !"assistant".equals(assistantMessage.role())) {
            throw ModelCallException.diagnosed(INVALID_PROVIDER_RESPONSE, INVALID_PROVIDER_RESPONSE.description());
        }
        boolean hasCalls = !assistantMessage.toolCalls().isEmpty();
        if (("stop".equals(finishReason) && hasCalls) || ("tool_calls".equals(finishReason) && !hasCalls)) {
            throw ModelCallException.diagnosed(INVALID_PROVIDER_RESPONSE, "模型结束状态与工具调用不一致");
        }
        if (!"stop".equals(finishReason) && !"tool_calls".equals(finishReason)) {
            throw ModelCallException.diagnosed(UNEXPECTED_FINISH_REASON, UNEXPECTED_FINISH_REASON.description());
        }
    }
}
