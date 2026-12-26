package com.shinianjava.llm;

import com.shinianjava.llm.config.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.http.MediaType;
import tools.jackson.databind.json.JsonMapper;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ModelPresetsTest {
    @TempDir Path dir;
    final JsonMapper json=new JsonMapper();
    ModelProfile profile(String name) {return new ModelProfile(name,"http://127.0.0.1:1/v1/chat/completions",name,1000,
            ModelProfile.JsonOutput.JSON_OBJECT,ModelProfile.Thinking.OMIT,ModelProfile.TokenParameter.MAX_TOKENS,true);}
    ModelSettingsService service(ModelSettingsFile file){return new ModelSettingsService(profile("initial"),"FIRST_KEY",
            Map.of("FIRST_KEY","first-placeholder","SECOND_KEY","second-placeholder")::get,file);}
    String add(ModelSettingsService s,String name,String env,String key){
        Set<String> before=new HashSet<>();s.catalog().profiles().forEach(p->before.add(p.id()));
        return s.save(new ModelSettingsService.Save(s.read().revision(),null,profile(name),env,key)).profiles().stream()
                .filter(p->!before.contains(p.id())).findFirst().orElseThrow().id();
    }
    @Test void savingDoesNotSwitchAndExplicitSwitchKeepsAnInFlightRequestPinned() {
        var s=service(null);String id=add(s,"second","SECOND_KEY",null);var router=new ModelRouter(s);
        assertEquals("initial",router.modelName());
        try(var scope=router.openScope()) {
            s.activate(id,s.read().revision());assertEquals("initial",router.modelName());
        }
        assertEquals("second",router.modelName());
        assertEquals("second",s.read().profile().model());
    }
    @Test void restartRestoresProfilesSelectionAndEnvironmentReferencesButNeverTemporaryKeys() throws Exception {
        var file=new ModelSettingsFile(dir.resolve("models.json"));var s=service(file);
        String envId=add(s,"second","SECOND_KEY",null);String tempId=add(s,"temporary","","temporary-private-placeholder");
        s.activate(envId,s.read().revision());
        String raw=Files.readString(dir.resolve("models.json"));
        assertFalse(raw.contains("temporary-private-placeholder"));assertFalse(raw.contains("first-placeholder"));
        assertFalse(raw.contains("second-placeholder"));assertFalse(raw.contains("apiKey\""));
        assertFalse(json.writeValueAsString(s.catalog()).contains("temporary-private-placeholder"));
        var restored=service(file);assertEquals(envId,restored.catalog().activeProfileId());
        assertEquals(3,restored.catalog().profiles().size());assertTrue(restored.read().keyConfigured());
        restored.activate(tempId,restored.read().revision());assertFalse(restored.read().keyConfigured());
        assertEquals("temporary",restored.currentClient().modelName());
    }
    @Test void failedDiskWriteLeavesTheWholeCatalogAndActiveAdapterUntouched() throws Exception {
        Path parent=dir.resolve("blocked");var s=service(new ModelSettingsFile(parent.resolve("models.json")));
        Files.writeString(parent,"not-a-directory");var before=s.catalog();var client=s.currentClient();
        var error=assertThrows(ResponseStatusException.class,()->add(s,"new","","private-placeholder"));
        assertEquals(503,error.getStatusCode().value());assertEquals(before,s.catalog());assertSame(client,s.currentClient());
    }
    @Test void credentialsBelongToAnEntryEvenWhenTwoModelsUseTheSameEndpoint() {
        var s=service(null);String id=add(s,"temporary","","private-placeholder");
        String other=add(s,"no-key","",null);s.activate(other,s.read().revision());assertFalse(s.read().keyConfigured());
        s.activate(id,s.read().revision());assertTrue(s.read().keyConfigured());
        var old=profile("temporary");var moved=new ModelProfile(old.label(),"http://127.0.0.1:2/v1/chat/completions",old.model(),1000,
                old.jsonOutput(),old.thinking(),old.tokenParameter(),true);
        s.save(new ModelSettingsService.Save(s.read().revision(),id,moved,"",null));assertFalse(s.read().keyConfigured());
    }
    @Test void staleMutationsAndDeletingActiveProfileAreRejectedWithoutChangingTheCatalog() {
        var s=service(null);String id=add(s,"second","",null);var before=s.catalog();
        assertThrows(ResponseStatusException.class,()->s.activate(id,0));
        assertThrows(ResponseStatusException.class,()->s.delete("default",s.read().revision()));
        assertThrows(ResponseStatusException.class,()->s.activate("missing",s.read().revision()));
        assertEquals(before,s.catalog());s.delete(id,s.read().revision());assertEquals(1,s.catalog().profiles().size());
    }
    @Test void corruptedCatalogFailsClosedWithoutOverwritingIt() throws Exception {
        Path path=dir.resolve("models.json");String broken="{\"schemaVersion\":1,\"apiKey\":\"private-placeholder\"}";Files.writeString(path,broken);
        var error=assertThrows(IllegalStateException.class,()->service(new ModelSettingsFile(path)));
        assertFalse(error.getMessage().contains("private-placeholder"));assertEquals(broken,Files.readString(path));
    }
    @Test void catalogHttpLifecycleValidatesRevisionsAndNeverEchoesSecrets() throws Exception {
        var s=service(null);var mvc=MockMvcBuilders.standaloneSetup(new ModelSettingsController(s)).build();
        var body=new LinkedHashMap<String,Object>();body.put("expectedRevision",0);body.put("profileId",null);
        body.put("profile",profile("second"));body.put("apiKeyEnv","");body.put("apiKey","private-placeholder");
        String raw=json.writeValueAsString(body);
        var result=mvc.perform(post("/api/model-settings/profiles").contentType(MediaType.APPLICATION_JSON).content(raw))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn().getResponse().getContentAsString();
        assertFalse(result.contains("private-placeholder"));String id=json.readTree(result).path("profiles").get(1).path("id").asString();
        mvc.perform(post("/api/model-settings/profiles").contentType(MediaType.APPLICATION_JSON).content(raw)).andExpect(status().isConflict());
        mvc.perform(post("/api/model-settings/profiles/"+id+"/activate").contentType(MediaType.APPLICATION_JSON).content("{\"expectedRevision\":1}"))
                .andExpect(status().isOk());assertEquals("second",s.currentClient().modelName());
        for(String malformed:new String[]{"{} {}","{\"expectedRevision\":2,\"expectedRevision\":2}","{\"expectedRevision\":2.5}","{\"expectedRevision\":2,\"extra\":true}"})
            mvc.perform(post("/api/model-settings/profiles/default/activate").contentType(MediaType.APPLICATION_JSON).content(malformed))
                    .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/model-settings/profiles/default").contentType(MediaType.APPLICATION_JSON).content("{\"expectedRevision\":2}"))
                .andExpect(status().isOk());assertEquals(1,s.catalog().profiles().size());
        mvc.perform(get("/api/model-settings/profiles")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"));
    }
}
