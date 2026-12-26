package com.shinianjava.llm.config;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.shinianjava.llm.ModelClient;
import com.shinianjava.llm.openai.ChatCompletionsClient;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/** Single-user catalog. Published state is immutable; in-flight requests retain their adapter. */
public final class ModelSettingsService {
    private final Function<String,String> environment;
    private final ModelSettingsFile file;
    private volatile State state;

    public ModelSettingsService(ModelProfile initial,String apiKeyEnv,Function<String,String> environment) {
        this(initial, apiKeyEnv, environment, null);
    }
    public ModelSettingsService(ModelProfile initial,String apiKeyEnv,Function<String,String> environment, ModelSettingsFile file) {
        this.environment=environment;this.file=file;
        var saved=file==null?null:file.load();
        if(saved==null) {
            String env=validateEnv(apiKeyEnv);
            state=new State(0,"default",Map.of("default",select(initial,env,envCredentials(env))));
        } else {
            if(saved.schemaVersion()!=1 || saved.revision()<0 || saved.revision()==Long.MAX_VALUE
                    || saved.profiles()==null || saved.profiles().isEmpty() || saved.profiles().size()>64)
                throw new IllegalStateException("本机模型配置目录格式无效");
            var entries=new LinkedHashMap<String,Selection>();
            for(var entry:saved.profiles()) {
                if(entry==null || entry.id()==null || !entry.id().matches("[A-Za-z0-9-]{1,80}") || entry.profile()==null)
                    throw new IllegalStateException("本机模型配置条目无效");
                String env=validateEnv(entry.apiKeyEnv());
                if(entries.putIfAbsent(entry.id(),select(entry.profile(),env,envCredentials(env)))!=null)
                    throw new IllegalStateException("本机模型配置编号重复");
            }
            if(!entries.containsKey(saved.activeProfileId()))throw new IllegalStateException("本机当前模型配置不存在");
            state=new State(saved.revision(),saved.activeProfileId(),immutable(entries));
        }
    }
    public ModelClient currentClient(){State s=state;return s.profiles().get(s.activeId()).client();}
    public View read(){State s=state;return view(s,s.profiles().get(s.activeId()));}
    public Catalog catalog(){return catalog(state);}

    /** Compatibility endpoint: edit the active entry, preserving all other presets. */
    public synchronized View update(Update request) {
        if(request==null)throw new IllegalArgumentException("需要模型配置");
        State before=expected(request.expectedRevision());
        Selection next=edited(before.profiles().get(before.activeId()),request.profile(),request.apiKeyEnv(),request.apiKey());
        var entries=new LinkedHashMap<>(before.profiles());entries.put(before.activeId(),next);
        publish(before.revision()+1,before.activeId(),entries);
        return read();
    }
    public synchronized Catalog save(Save request) {
        if(request==null)throw new IllegalArgumentException("需要模型配置");
        State before=expected(request.expectedRevision());
        String id=request.profileId();Selection previous=null;
        if(id==null) {
            if(before.profiles().size()>=64)throw new IllegalArgumentException("最多保存64套模型配置");
            id=UUID.randomUUID().toString();
        } else previous=find(before,id);
        Selection next=edited(previous,request.profile(),request.apiKeyEnv(),request.apiKey());
        var entries=new LinkedHashMap<>(before.profiles());entries.put(id,next);
        publish(before.revision()+1,before.activeId(),entries);
        return catalog(state);
    }
    public synchronized Catalog activate(String id,long revision) {
        State before=expected(revision);find(before,id);
        if(!before.activeId().equals(id))publish(before.revision()+1,id,before.profiles());
        return catalog(state);
    }
    public synchronized Catalog delete(String id,long revision) {
        State before=expected(revision);find(before,id);
        if(before.activeId().equals(id))throw new ResponseStatusException(HttpStatus.CONFLICT,"请先切换到其他模型，再删除当前配置");
        var entries=new LinkedHashMap<>(before.profiles());entries.remove(id);
        publish(before.revision()+1,before.activeId(),entries);
        return catalog(state);
    }
    private State expected(long revision) {
        State before=state;
        if(revision<0 || revision!=before.revision() || revision==Long.MAX_VALUE)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"模型配置已变化，请重新读取后操作");
        return before;
    }
    private Selection find(State s,String id) {
        var found=s.profiles().get(id);
        if(found==null)throw new ResponseStatusException(HttpStatus.NOT_FOUND,"这套模型配置不存在，请重新读取列表");
        return found;
    }
    private Selection edited(Selection previous,ModelProfile profile,String apiKeyEnv,String secret) {
        if(profile==null)throw new IllegalArgumentException("需要模型配置");
        String env=validateEnv(apiKeyEnv);
        if(secret!=null && (secret.length()>8192 || secret.chars().anyMatch(Character::isISOControl)))
            throw new IllegalArgumentException("API Key过长或包含控制字符");
        Supplier<String> credentials;
        if(secret!=null && !secret.isBlank())credentials=()->secret;
        else if(previous!=null && previous.profile().endpoint().equals(profile.endpoint()) && previous.apiKeyEnv().equals(env))
            credentials=previous.credentials();
        else credentials=envCredentials(env);
        return select(profile,env,credentials);
    }
    private void publish(long revision,String active,Map<String,Selection> entries) {
        State next=new State(revision,active,immutable(entries));
        if(file!=null)file.save(new ModelSettingsFile.Document(1,revision,active,next.profiles().entrySet().stream()
                .map(e->new ModelSettingsFile.Entry(e.getKey(),e.getValue().profile(),e.getValue().apiKeyEnv())).toList()));
        state=next; // Persist first: failed disk writes never change the running selection.
    }
    private static Map<String,Selection> immutable(Map<String,Selection> map){return Collections.unmodifiableMap(new LinkedHashMap<>(map));}
    private Selection select(ModelProfile profile,String env,Supplier<String> credentials) {
        return new Selection(profile,env,credentials,new ChatCompletionsClient(profile,credentials));
    }
    private Supplier<String> envCredentials(String name){return name.isEmpty()?()->null:()->environment.apply(name);}
    private static String validateEnv(String name) {
        String value=name==null?"":name.trim();
        if(!value.isEmpty() && !value.matches("[A-Za-z_][A-Za-z0-9_]{0,127}"))throw new IllegalArgumentException("密钥环境变量名称无效");
        return value;
    }
    private View view(State s,Selection selection) {
        String key=selection.credentials().get();
        return new View(s.revision(),selection.profile(),selection.apiKeyEnv(),key!=null&&!key.isBlank(),file==null?"PROCESS_MEMORY":"LOCAL_FILE_WITHOUT_SECRETS");
    }
    private Catalog catalog(State s){return new Catalog(s.revision(),s.activeId(),s.profiles().entrySet().stream()
            .map(e->new Preset(e.getKey(),view(s,e.getValue()))).toList());}
    private record State(long revision,String activeId,Map<String,Selection> profiles) {}
    private record Selection(ModelProfile profile,String apiKeyEnv,Supplier<String> credentials,ModelClient client) {}
    public record View(long revision,ModelProfile profile,String apiKeyEnv,boolean keyConfigured,String persistence) {}
    public record Preset(String id,View settings) {}
    public record Catalog(long revision,String activeProfileId,List<Preset> profiles) {}
    public record Update(long expectedRevision,ModelProfile profile,String apiKeyEnv,
            @JsonProperty(access=JsonProperty.Access.WRITE_ONLY) String apiKey) {
        @Override public String toString(){return "ModelUpdate[revision="+expectedRevision+", credentials=REDACTED]";}
    }
    public record Save(long expectedRevision,String profileId,ModelProfile profile,String apiKeyEnv,
            @JsonProperty(access=JsonProperty.Access.WRITE_ONLY) String apiKey) {
        @Override public String toString(){return "ModelPresetSave[credentials=REDACTED]";}
    }
}
