package com.shinianjava.llm.toolcalling;

import com.shinianjava.llm.openai.ChatCompletionsProtocol;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;

/** Historical entry point; production uses the generic protocol with explicit profile options. */
public final class DeepSeekToolProtocol {
    private DeepSeekToolProtocol() {}
    public static String encodeRequest(String model,String prompt,List<ToolMessage> messages,
            List<ToolDefinition> tools,int maxOutputTokens) {
        var mapper=new JsonMapper();
        var payload=(tools.jackson.databind.node.ObjectNode)mapper.readTree(
                ChatCompletionsProtocol.encodeRequest(model,prompt,messages,tools,maxOutputTokens));
        payload.putObject("thinking").put("type","disabled");
        return mapper.writeValueAsString(payload);
    }
    public static ToolModelCompletion decodeResponse(String raw){return ChatCompletionsProtocol.decodeResponse(raw);}
}
