package com.shinianjava.agent.routing.platform;

/** Fixed, sanitized failures. Provider text and input never enter API error messages. */
public final class PlatformInterpretationException extends RuntimeException {
    private final String code;
    public PlatformInterpretationException(String code) {
        super(switch (code) {
            case "INPUT_BUDGET_EXCEEDED" -> "平台选择输入超过预算，未调用模型；请缩小会话后重新确认";
            case "OUTPUT_TRUNCATED" -> "平台选择判断被截断，未保存选择";
            case "MODEL_CALL_FAILED" -> "平台选择模型调用失败，未保存选择";
            default -> "平台选择判断结构或来源证据无效，未保存选择";
        });
        this.code = code;
    }
    public String code() { return code; }
}
