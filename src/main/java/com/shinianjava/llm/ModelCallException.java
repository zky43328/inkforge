package com.shinianjava.llm;

public class ModelCallException extends RuntimeException {
    public enum Stage { UNSPECIFIED, STUDIO_ROUTING, CREATIVE_DECISION, OUTLINE_GENERATION, CHAPTER_DECISION, CHAPTER_GENERATION, MEMORY_DECISION, MEMORY_CORRECTION }
    /** Fixed descriptions are safe for API responses; raw provider text/exception messages stay out. */
    public enum FailureCode {
        MODEL_CALL_FAILED("模型调用失败，现有异常未提供更细分类"),
        MODEL_TIMEOUT("模型请求超时"),
        MODEL_TRANSPORT_FAILED("与模型服务通信失败"),
        PROVIDER_HTTP_ERROR("模型服务返回非200状态；本地控制台记录HTTP状态码"),
        INVALID_PROVIDER_RESPONSE("模型服务响应结构不是预期的生成结果"),
        MODEL_INTERRUPTED("模型请求被中断"),
        MODEL_CAPABILITY_UNSUPPORTED("当前模型配置不支持本次任务需要的能力"),
        MODEL_CONFIGURATION_INVALID("模型凭据或接入配置无效"),
        MODEL_INPUT_TOO_LARGE("本轮输入超过任务预算，未向模型发送请求"),
        OUTPUT_TRUNCATED("模型输出达到长度上限（finish_reason=length），不能作为完整结果保存"),
        EMPTY_MODEL_OUTPUT("模型正常结束但返回内容为空"),
        TOOL_CALLS_NOT_SUPPORTED("模型返回了工具调用，本次任务只接受完整文本"),
        UNEXPECTED_FINISH_REASON("模型没有以正常stop状态结束"),
        INVALID_DECISION_JSON("创作判断不是单个有效JSON对象，或包含重复字段、尾随内容"),
        INVALID_DECISION_FIELDS("创作判断字段集合不符合约定，存在缺失或额外字段"),
        INVALID_DECISION_SCHEMA("创作判断schemaVersion不符合当前契约"),
        INVALID_DECISION_ACTION("创作判断action不在允许范围"),
        INVALID_DECISION_VALUE("创作判断字段类型、空值或长度不符合约定"),
        INVALID_DECISION_REPLY("创作判断reply不符合动作契约：生成时必须为null，其他动作需有效回复"),
        INVALID_DECISION_EVIDENCE("创作判断证据不指向当前作者消息，或引用不是连续原文"),
        INVALID_REQUIREMENT_CHANGE("创作判断中的要求变更不符合约定，例如变更数量超过上限"),
        REQUIREMENT_KEY_UNKNOWN("要求key不属于当前已确认要求"),
        REQUIREMENT_KEY_DUPLICATE("requirementKeys包含重复的要求key"),
        REQUIREMENT_KEYS_ACTION_MISMATCH("仅ASK_REQUIREMENT_CHANGE允许且必须提供非空requirementKeys"),
        REQUIREMENT_KEYS_NOT_ARRAY("requirementKeys必须是数组，不能为null"),
        REQUIREMENT_CHANGES_NOT_ARRAY("requirementChanges必须是数组，不能为null"),
        REQUIREMENT_OLD_VALUE_MISMATCH("变更oldValue与当前已确认要求值不一致"),
        REQUIREMENT_VALUE_UNCHANGED("变更newValue与oldValue相同，没有实际替换"),
        REQUIREMENT_CHANGE_QUOTE_MISMATCH("变更sourceQuote不是当前作者消息的连续原文"),
        REQUIREMENT_CHANGE_KEY_DUPLICATE("requirementChanges包含重复的要求key"),
        REQUIREMENT_CHANGE_KEYS_MISMATCH("requirementChanges中的key与requirementKeys不完全一致");
        private final String description;
        FailureCode(String description){this.description=description;}
        public String description(){return description;}
    }
    private final FailureCode failureCode;
    private final Stage stage;

    public ModelCallException(String message) {
        this(message,null,FailureCode.MODEL_CALL_FAILED,Stage.UNSPECIFIED);
    }

    public ModelCallException(String message, Throwable cause) {
        this(message,cause,FailureCode.MODEL_CALL_FAILED,Stage.UNSPECIFIED);
    }
    private ModelCallException(String message,Throwable cause,FailureCode code,Stage stage){
        super(message,cause);this.failureCode=code;this.stage=stage;
    }
    public static ModelCallException diagnosed(FailureCode code,String message){
        return diagnosed(code,message,null);
    }
    public static ModelCallException diagnosed(FailureCode code,String message,Throwable cause){
        return new ModelCallException(message,cause,code,Stage.UNSPECIFIED);
    }
    public ModelCallException atStage(Stage stage){
        return this.stage==stage?this:new ModelCallException(getMessage(),this,failureCode,stage);
    }
    public FailureCode failureCode(){return failureCode;}
    public Stage stage(){return stage;}
}
