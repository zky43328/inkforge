package com.shinianjava.llm.config;

import com.shinianjava.llm.*;
import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.toolcalling.*;
import java.io.IOException;
import java.util.List;

/** A request pins one immutable adapter even when another request changes the active settings. */
public final class ModelRouter implements ModelClient {
    private final ModelSettingsService settings;
    private final ThreadLocal<ModelClient> pinned=new ThreadLocal<>();
    public ModelRouter(ModelSettingsService settings){this.settings=settings;}
    private ModelClient selected(){var client=pinned.get();return client==null?settings.currentClient():client;}
    public Scope openScope() {
        ModelClient previous=pinned.get();
        if(previous==null)pinned.set(settings.currentClient());
        return ()->{if(previous==null)pinned.remove();else pinned.set(previous);};
    }
    public interface Scope extends AutoCloseable { @Override void close(); }
    @Override public boolean supportsToolCalling(){return selected().supportsToolCalling();}
    @Override public String toolProtocol(){return selected().toolProtocol();}
    @Override public String modelName(){return selected().modelName();}
    @Override public long requestTimeoutMillis(){return selected().requestTimeoutMillis();}
    @Override public String chat(List<ChatMessage> messages)throws IOException,InterruptedException{return selected().chat(messages);}
    @Override public String chat(String prompt,List<ChatMessage> messages)throws IOException,InterruptedException{return selected().chat(prompt,messages);}
    @Override public ModelCompletion complete(String prompt,List<ChatMessage> messages)throws IOException,InterruptedException{return selected().complete(prompt,messages);}
    @Override public ModelCompletion complete(String prompt,List<ChatMessage> messages,int budget)throws IOException,InterruptedException{return selected().complete(prompt,messages,budget);}
    @Override public ModelCompletion completeJson(String prompt,List<ChatMessage> messages)throws IOException,InterruptedException{return selected().completeJson(prompt,messages);}
    @Override public ModelCompletion completeJson(String prompt,List<ChatMessage> messages,int budget)throws IOException,InterruptedException{return selected().completeJson(prompt,messages,budget);}
    @Override public ToolModelCompletion completeWithTools(String prompt,List<ToolMessage> messages,List<ToolDefinition> tools,int budget,long timeout)
            throws IOException,InterruptedException{return selected().completeWithTools(prompt,messages,tools,budget,timeout);}
}
