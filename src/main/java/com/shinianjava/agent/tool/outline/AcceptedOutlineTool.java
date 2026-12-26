package com.shinianjava.agent.tool.outline;

import com.shinianjava.agent.harness.ToolExecutor;
import com.shinianjava.agent.harness.ToolRunFailure;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import com.shinianjava.writing.outline.*;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import java.nio.charset.StandardCharsets;

/** Scope is bound by the application, never taken from model arguments. */
public final class AcceptedOutlineTool implements ToolExecutor {
    public static final String NAME="read_accepted_outline";
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final OutlineVersionService outlines;
    private final OutlineReviewSnapshot basis;
    private final int maxChars, maxArgumentBytes;
    public AcceptedOutlineTool(OutlineVersionService outlines,OutlineReviewSnapshot basis,int maxChars,int maxArgumentBytes) {
        this.outlines=outlines;this.basis=basis;this.maxChars=maxChars;this.maxArgumentBytes=maxArgumentBytes;
    }
    public ToolDefinition definition(){return new ToolDefinition(NAME,
            "读取当前任务绑定作品的已采用大纲；无采用稿返回NOT_FOUND，不读取待审或其他作品",
            "{\"type\":\"object\",\"properties\":{},\"additionalProperties\":false}");}
    public Result execute(String arguments) {
        try {
            if(arguments==null||arguments.getBytes(StandardCharsets.UTF_8).length>maxArgumentBytes)return invalid();
            var args=JSON.readTree(arguments);
            if(args==null||!args.isObject()||!args.isEmpty())return invalid();
        } catch(JacksonException e){return invalid();}
        return outlines.commitIfUnchanged(basis,()->{
            var accepted=accepted(basis);
            if(accepted==null)return new Result("NOT_FOUND","{\"status\":\"NOT_FOUND\",\"outline\":null}");
            if(accepted.content().length()>maxChars)throw new ToolRunFailure(422,"OUTLINE_TOO_LARGE","TOOL");
            var result=JSON.createObjectNode().put("status","OK");
            result.putObject("outline").put("version",accepted.version()).put("status","ACCEPTED").put("content",accepted.content());
            return new Result("OK",JSON.writeValueAsString(result));
        });
    }
    public static OutlineVersion accepted(OutlineReviewSnapshot basis) {
        for(int i=basis.history().size()-1;i>=0;i--){
            var item=basis.history().get(i);if(item.status()==OutlineVersionStatus.ACCEPTED)return item;
        }
        return null;
    }
    private Result invalid(){return new Result("INVALID_TOOL_ARGUMENTS",
            "{\"status\":\"INVALID_TOOL_ARGUMENTS\",\"message\":\"参数必须是空JSON对象\"}");}
}
