package com.shinianjava.llm;

import com.shinianjava.llm.config.*;
import com.shinianjava.common.web.GlobalExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ModelSettingsTest {
    final JsonMapper json=new JsonMapper();
    ModelProfile profile(String model,String endpoint) {
        return new ModelProfile("测试配置",endpoint,model,1000,ModelProfile.JsonOutput.JSON_OBJECT,
                ModelProfile.Thinking.OMIT,ModelProfile.TokenParameter.MAX_TOKENS,true);
    }
    ModelProfile profile(String model){return profile(model,"http://127.0.0.1:1/v1/chat/completions");}
    @Test void configurationSupportsGenericEndpointAndLegacyDefaultsWithoutADeepSeekBean() {
        new ApplicationContextRunner().withUserConfiguration(ModelConfiguration.class)
                .withPropertyValues("deepseek.model=legacy-model","deepseek.request-timeout-millis=1234")
                .run(ctx->{assertNull(ctx.getStartupFailure());
                    assertEquals("legacy-model",ctx.getBean(ModelClient.class).modelName());
                    assertEquals(1234,ctx.getBean(ModelClient.class).requestTimeoutMillis());
                    assertEquals(ModelProfile.Thinking.DISABLED,ctx.getBean(ModelSettingsService.class).read().profile().thinking());
                    assertEquals(0,ctx.getBeansOfType(DeepSeekClient.class).size());});
        new ApplicationContextRunner().withUserConfiguration(ModelConfiguration.class)
                .withPropertyValues("deepseek.model=legacy-model","llm.model=custom-model",
                        "llm.endpoint=http://127.0.0.1:1/v1/chat/completions")
                .run(ctx->{assertNull(ctx.getStartupFailure());
                    assertEquals("custom-model",ctx.getBean(ModelClient.class).modelName());
                    assertEquals(ModelProfile.Thinking.OMIT,ctx.getBean(ModelSettingsService.class).read().profile().thinking());
                    assertEquals("LLM_API_KEY",ctx.getBean(ModelSettingsService.class).read().apiKeyEnv());});
    }
    @Test void aRequestKeepsItsModelWhenConfigurationChangesAndNextRequestUsesTheNewOne() {
        var settings=new ModelSettingsService(profile("old"),"",name->null);
        var router=new ModelRouter(settings);
        try(var scope=router.openScope()) {
            assertEquals("old",router.modelName());
            settings.update(new ModelSettingsService.Update(0,profile("new"),"","placeholder-key"));
            assertEquals("old",router.modelName());
            try(var nested=router.openScope()){assertEquals("old",router.modelName());}
        }
        try(var scope=router.openScope()){assertEquals("new",router.modelName());}
    }
    @Test void scopeIsReleasedOnFailureAndDoesNotLeakToAnotherThread() throws Exception {
        var settings=new ModelSettingsService(profile("old"),"",name->null);
        var router=new ModelRouter(settings);
        assertThrows(IllegalStateException.class,()->{try(var scope=router.openScope()){
            settings.update(new ModelSettingsService.Update(0,profile("new"),"",null));
            var other=new java.util.concurrent.FutureTask<String>(router::modelName);
            new Thread(other).start();assertEquals("new",other.get());assertEquals("old",router.modelName());
            throw new IllegalStateException("fixture");
        }});
        assertEquals("new",router.modelName());
    }
    @Test void settingsApiNeverReturnsSecretsAndRejectsStaleUpdates() throws Exception {
        var settings=new ModelSettingsService(profile("old"),"TEST_KEY",Map.of("TEST_KEY","private-env-key")::get);
        var mvc=MockMvcBuilders.standaloneSetup(new ModelSettingsController(settings)).setControllerAdvice(new GlobalExceptionHandler()).build();
        String before=mvc.perform(get("/api/model-settings")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control","no-store")).andReturn().getResponse().getContentAsString();
        assertFalse(before.contains("private-env-key"));assertTrue(json.readTree(before).path("keyConfigured").asBoolean());
        var update=new ModelSettingsService.Update(0,profile("new"),"TEST_KEY","private-ui-key");
        // Update serialization is write-only; construct the browser request explicitly.
        String raw=json.writeValueAsString(Map.of("expectedRevision",0,"profile",update.profile(),"apiKeyEnv","TEST_KEY","apiKey","private-ui-key"));
        String response=mvc.perform(put("/api/model-settings").contentType(MediaType.APPLICATION_JSON).content(raw))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(response.contains("private-ui-key"));assertEquals(1,json.readTree(response).path("revision").asInt());
        assertFalse(update.toString().contains("private-ui-key"));assertFalse(json.writeValueAsString(update).contains("private-ui-key"));
        mvc.perform(put("/api/model-settings").contentType(MediaType.APPLICATION_JSON).content(raw)).andExpect(status().isConflict());
        assertEquals("new",settings.currentClient().modelName());
    }
    @Test void changingEndpointDoesNotCarryThePreviouslyEnteredKeyToAnotherProvider() {
        var settings=new ModelSettingsService(profile("one"),"",name->null);
        settings.update(new ModelSettingsService.Update(0,profile("one"),"","private-ui-key"));
        assertTrue(settings.read().keyConfigured());
        settings.update(new ModelSettingsService.Update(1,profile("two","http://127.0.0.1:2/v1/chat/completions"),"",null));
        assertFalse(settings.read().keyConfigured());
    }
    @Test void invalidEndpointOrCredentialCannotReplaceTheValidConfiguration() {
        var settings=new ModelSettingsService(profile("one"),"",name->null);
        for(String url:new String[]{"file:///etc/test","https://key@example.com/v1/chat/completions","https://example.com/v1/chat/completions?key=private","https://example.com/v1"})
            assertThrows(IllegalArgumentException.class,()->profile("two",url));
        assertThrows(IllegalArgumentException.class,()->settings.update(new ModelSettingsService.Update(0,profile("two"),"BAD NAME",null)));
        assertEquals(0,settings.read().revision());assertEquals("one",settings.currentClient().modelName());
    }
    @Test void malformedSettingsReturnASafeBadRequestWithoutSavingOrEchoingTheirInput() throws Exception {
        var settings=new ModelSettingsService(profile("one"),"",name->null);
        var mvc=MockMvcBuilders.standaloneSetup(new ModelSettingsController(settings)).build();
        var data=Map.of("expectedRevision",0,"profile",profile("two"),"apiKeyEnv","INVALID ENV","apiKey","private-placeholder-key");
        for(String raw:new String[]{json.writeValueAsString(data),"{\"apiKey\":\"private-placeholder-key\",\"apiKey\":\"duplicate\"}","{} {}"}) {
            var response=mvc.perform(put("/api/model-settings").contentType(MediaType.APPLICATION_JSON).content(raw)).andExpect(status().isBadRequest()).andReturn().getResponse();
            assertFalse(response.getErrorMessage().contains("private-placeholder-key"));
        }
        assertEquals(0,settings.read().revision());
    }
    @Test void servletFilterPinsTheModelForAllStepsAndReleasesItForTheNextRequest() throws Exception {
        var settings=new ModelSettingsService(profile("one"),"",name->null);
        var router=new ModelRouter(settings);
        var mvc=MockMvcBuilders.standaloneSetup(new ScopeProbe(router,settings))
                .addFilters(new ModelRequestScopeFilter(router)).build();
        String first=mvc.perform(get("/scope-probe")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals("one",json.readTree(first).path("before").asString());
        assertEquals("one",json.readTree(first).path("after").asString());
        String second=mvc.perform(get("/scope-probe")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals("two",json.readTree(second).path("before").asString());
        assertEquals("two",json.readTree(second).path("after").asString());
    }
    @RestController static class ScopeProbe {
        final ModelRouter router;final ModelSettingsService settings;
        ScopeProbe(ModelRouter router,ModelSettingsService settings){this.router=router;this.settings=settings;}
        @GetMapping("/scope-probe") Map<String,String> probe() {
            String before=router.modelName();
            if(settings.read().revision()==0) {
                ModelProfile p=settings.read().profile();
                settings.update(new ModelSettingsService.Update(0,new ModelProfile(p.label(),p.endpoint(),"two",
                        p.requestTimeoutMillis(),p.jsonOutput(),p.thinking(),p.tokenParameter(),p.toolCalling()),"",null));
            }
            return Map.of("before",before,"after",router.modelName());
        }
    }
}
