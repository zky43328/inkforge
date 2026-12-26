package com.shinianjava.application.publication;

public final class PublicationFailure extends RuntimeException {
    private final int status;
    private final String code, stage;
    public PublicationFailure(int status, String code, String stage) {
        super(message(code));
        this.status = status; this.code = code; this.stage = stage;
    }
    public int status() { return status; }
    public String code() { return code; }
    public String stage() { return stage; }
    private static String message(String code) {
        return switch (code) {
            case "INVALID_REQUEST" -> "请求字段或类型无效";
            case "UNSUPPORTED_PROFILE" -> "当前支持知乎盐选通用、女频和男频三种配置";
            case "INPUT_MODE_NOT_AVAILABLE" -> "当前实例没有配置自然语言平台解释器";
            case "INVALID_SOURCE" -> "平台选择来源必须是当前会话最后一条作者消息";
            case "INPUT_BUDGET_EXCEEDED" -> "平台选择输入超过预算，未调用模型；请缩小会话后重新确认";
            case "OUTPUT_TRUNCATED" -> "平台选择判断被截断，未保存选择；原编号回放失败，依据未变时可用新编号重试";
            case "MODEL_OUTPUT_INVALID" -> "平台选择判断结构或来源证据无效，未保存选择";
            case "MODEL_CALL_FAILED" -> "平台选择模型调用失败，未保存选择";
            case "OUTLINE_REQUIRED" -> "请先明确采用大纲，再选择平台配置";
            case "PLATFORM_REQUIRED" -> "请先选择平台配置，再准备正文输入";
            case "SKILL_RECONFIRM_REQUIRED" -> "写作规则已变化，请明确确认平台配置后重新准备";
            case "BASIS_CHANGED" -> "创作依据或平台设置已变化，请重新查看准备状态";
            case "OPERATION_MISMATCH" -> "操作编号已绑定另一份请求，不能更改原请求内容";
            case "OPERATION_IN_PROGRESS" -> "选择正在处理，请查询原操作";
            case "OPERATION_CAPACITY" -> "当前进程的操作登记已满，历史记录未被驱逐";
            case "OPERATION_NOT_FOUND" -> "当前进程没有此操作记录；请核查平台选择历史，不能据此判断保存结果或直接重试";
            case "PLATFORM_SAVE_FAILED" -> "平台选择保存失败，原设置保留；原编号回放失败，新编号可在依据未变时重试";
            case "COMMIT_RESULT_UNKNOWN" -> "保存阶段出现异常，无法确定持久化结果；请核查选择历史与存储，不要直接换编号重试";
            case "FORBIDDEN" -> "该会话不属于此作品";
            case "NOT_FOUND" -> "作品或会话不存在";
            default -> "平台选择未完成，请核查当前设置和操作结果";
        };
    }
}
