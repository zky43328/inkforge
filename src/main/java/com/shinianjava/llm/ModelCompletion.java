package com.shinianjava.llm;

/** 本轮只承载完整性判断需要的信息；工具请求存在不等于工具已被执行。 */
public record ModelCompletion(String text, String finishReason, boolean hasToolCalls) {
    public String requireCompleteText() {
        if ("length".equals(finishReason)) {
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.OUTPUT_TRUNCATED,
                    "模型输出达到长度上限，未生成完整稿件");
        }
        if(hasToolCalls || "tool_calls".equals(finishReason)){
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.TOOL_CALLS_NOT_SUPPORTED,
                    "模型输出包含工具请求，不能作为完整稿件使用");
        }
        if (!"stop".equals(finishReason)) {
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.UNEXPECTED_FINISH_REASON,
                    "模型输出未正常完整结束，不能作为完整稿件使用");
        }
        if (text == null || text.isBlank()) {
            throw ModelCallException.diagnosed(ModelCallException.FailureCode.EMPTY_MODEL_OUTPUT,
                    "模型返回内容为空，未生成完整稿件");
        }
        return text;
    }
}
