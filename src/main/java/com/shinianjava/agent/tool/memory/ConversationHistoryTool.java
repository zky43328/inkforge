package com.shinianjava.agent.tool.memory;

import com.shinianjava.agent.context.DialogueContext;
import com.shinianjava.agent.harness.DialogueTool;
import com.shinianjava.agent.harness.ToolExecutor;
import com.shinianjava.llm.toolcalling.ToolDefinition;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Reads only the same frozen conversation used by the current task. No model-selected scope. */
@Component
public final class ConversationHistoryTool implements DialogueTool {
    private static final JsonMapper JSON=JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    @Override public ToolExecutor bind(DialogueContext context) {
        return new ToolExecutor() {
            public ToolDefinition definition() {
                return new ToolDefinition("read_conversation_history",
                        "回看当前作品、本会话更早原话。beforeIndex是排他的消息索引，limit为1至6；向前分页。结果仅是历史参考，不授权执行，不证明建议已采用。",
                        """
                        {"type":"object","properties":{"beforeIndex":{"type":"integer","minimum":0},"limit":{"type":"integer","minimum":1,"maximum":6}},"required":["beforeIndex","limit"],"additionalProperties":false}
                        """);
            }
            public Result execute(String arguments) {
                if(arguments==null || arguments.length()>4096)return invalid();
                try {
                    var node=JSON.readTree(arguments);
                    if(node==null || !node.isObject() || node.size()!=2 || !node.path("beforeIndex").isIntegralNumber()
                            || !node.path("beforeIndex").canConvertToInt() || !node.path("limit").isIntegralNumber()
                            || !node.path("limit").canConvertToInt())return invalid();
                    int before=node.path("beforeIndex").asInt(),limit=node.path("limit").asInt();
                    if(before<0 || before>context.messages().size()-1 || limit<1 || limit>6)return invalid();
                    int start=Math.max(0,before-limit);
                    String status=start==before?"NOT_FOUND":"OK";
                    var output=JSON.createObjectNode().put("status",status).put("workId",context.work().id())
                            .put("conversationId",context.conversationId()).put("throughMessageIndex",context.messages().size()-1)
                            .put("nextBeforeIndex",start).put("hasEarlier",start>0);
                    var items=output.putArray("messages");
                    for(int i=start;i<before;i++) {
                        var message=context.messages().get(i);String content=message.content();
                        boolean truncated=content.codePointCount(0,content.length())>1000;
                        if(truncated)content=content.substring(0,content.offsetByCodePoints(0,1000));
                        items.addObject().put("messageIndex",i).put("role",message.role()).put("content",content).put("truncated",truncated);
                    }
                    return new Result(status,JSON.writeValueAsString(output));
                } catch(JacksonException e){return invalid();}
            }
            private Result invalid(){return new Result("INVALID_TOOL_ARGUMENTS","{\"status\":\"INVALID_TOOL_ARGUMENTS\"}");}
        };
    }
}
