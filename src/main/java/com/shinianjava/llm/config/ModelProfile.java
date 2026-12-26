package com.shinianjava.llm.config;

import java.net.URI;

/** Non-secret settings for an OpenAI Chat Completions compatible endpoint. */
public record ModelProfile(String label, String endpoint, String model, long requestTimeoutMillis,
        JsonOutput jsonOutput, Thinking thinking, TokenParameter tokenParameter, boolean toolCalling) {
    public enum JsonOutput { JSON_OBJECT, PROMPT_ONLY }
    public enum Thinking { OMIT, DISABLED, ENABLE_THINKING_FALSE }
    public enum TokenParameter { MAX_TOKENS, MAX_COMPLETION_TOKENS }

    public ModelProfile {
        label=clean(label,80,"配置名称");
        model=clean(model,200,"模型名称");
        try {
            var uri=URI.create(endpoint == null ? "" : endpoint.trim());
            if(!uri.isAbsolute() || uri.getHost()==null
                    || !("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getUserInfo()!=null || uri.getRawQuery()!=null || uri.getFragment()!=null
                    || uri.getPath()==null || !uri.getPath().endsWith("/chat/completions"))
                throw new IllegalArgumentException();
            endpoint=uri.toString();
        } catch(IllegalArgumentException e) {
            throw new IllegalArgumentException("请填写完整的HTTP(S) Chat Completions地址，以/chat/completions结尾，不包含密钥、查询参数或片段");
        }
        if(requestTimeoutMillis<100 || requestTimeoutMillis>300000)
            throw new IllegalArgumentException("请求超时必须为100至300000毫秒");
        if(jsonOutput==null || thinking==null || tokenParameter==null)
            throw new IllegalArgumentException("需要明确的JSON输出、思考参数及token参数选项");
    }
    private static String clean(String text,int max,String field) {
        if(text==null || text.isBlank() || text.length()>max || text.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException(field+"为空、过长或包含控制字符");
        return text.trim();
    }
    public static ModelProfile deepSeek(String model,long timeout) {
        return new ModelProfile("DeepSeek", "https://api.deepseek.com/chat/completions",model,timeout,
                JsonOutput.JSON_OBJECT,Thinking.DISABLED,TokenParameter.MAX_TOKENS,true);
    }
}
