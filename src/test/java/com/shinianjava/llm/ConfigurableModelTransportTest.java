package com.shinianjava.llm;

import com.shinianjava.conversation.model.ChatMessage;
import com.shinianjava.llm.config.ModelProfile;
import com.shinianjava.llm.config.ModelRouter;
import com.shinianjava.llm.config.ModelSettingsService;
import com.shinianjava.llm.openai.ChatCompletionsClient;
import com.shinianjava.llm.toolcalling.*;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real local HTTP server; no external provider access or real credentials. */
class ConfigurableModelTransportTest {
    final JsonMapper json=new JsonMapper();
    final List<JsonNode> bodies=new ArrayList<>();
    final List<String> authorizations=new ArrayList<>();
    HttpServer server;
    String endpoint;
    String reply="ok",finish="stop";
    int status=200;
    @BeforeEach void start() throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/v1/chat/completions",exchange->{
            bodies.add(json.readTree(new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8)));
            authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] output=(status==200?json.writeValueAsString(Map.of("choices",List.of(Map.of("finish_reason",finish,
                    "message",Map.of("role","assistant","content",reply))))):"PRIVATE_PROVIDER_ERROR").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status,output.length);
            try(var out=exchange.getResponseBody()){out.write(output);}
        });
        server.start();
        endpoint="http://127.0.0.1:"+server.getAddress().getPort()+"/v1/chat/completions";
    }
    @AfterEach void stop(){server.stop(0);}
    ModelProfile profile(ModelProfile.JsonOutput format,ModelProfile.Thinking thinking,
            ModelProfile.TokenParameter tokens,boolean tools) {
        return new ModelProfile("兼容接口",endpoint,"other-model",2000,format,thinking,tokens,tools);
    }
    ChatCompletionsClient client(ModelProfile p){return new ChatCompletionsClient(p,()->"test-placeholder-key");}

    @Test void alternateEndpointModelAndKeyReachTheActualHttpRequestWithoutDeepSeekParameters() throws Exception {
        var model=client(profile(ModelProfile.JsonOutput.JSON_OBJECT,ModelProfile.Thinking.OMIT,ModelProfile.TokenParameter.MAX_TOKENS,true));
        assertEquals("ok",model.completeJson("返回JSON对象",List.of(new ChatMessage("user","输入"))).requireCompleteText());
        var body=bodies.get(0);
        assertEquals("other-model",body.path("model").asString());
        assertEquals("Bearer test-placeholder-key",authorizations.get(0));
        assertEquals("json_object",body.path("response_format").path("type").asString());
        assertFalse(body.has("thinking"));assertFalse(body.has("tools"));
    }
    @Test void promptOnlyModeStillReturnsContentForTheTasksOwnStrictValidation() throws Exception {
        var model=client(profile(ModelProfile.JsonOutput.PROMPT_ONLY,ModelProfile.Thinking.OMIT,ModelProfile.TokenParameter.MAX_TOKENS,true));
        reply="not-json";
        assertEquals("not-json",model.completeJson("JSON",List.of()).requireCompleteText());
        assertFalse(bodies.get(0).has("response_format"));
    }
    @Test void tokenParameterAndThinkingChoiceApplyToTextAndTools() throws Exception {
        var model=client(profile(ModelProfile.JsonOutput.JSON_OBJECT,ModelProfile.Thinking.OMIT,ModelProfile.TokenParameter.MAX_COMPLETION_TOKENS,true));
        model.complete("文字",List.of(),4096);
        model.completeWithTools("工具",List.of(ToolMessage.user("读取")),
                List.of(new ToolDefinition("read_outline","只读","{\"type\":\"object\"}")),2048,1500);
        assertEquals(4096,bodies.get(0).path("max_completion_tokens").asInt());
        assertEquals(2048,bodies.get(1).path("max_completion_tokens").asInt());
        for(var body:bodies){assertFalse(body.has("max_tokens"));assertFalse(body.has("thinking"));assertFalse(body.has("response_format"));}
        assertEquals("read_outline",bodies.get(1).path("tools").get(0).path("function").path("name").asString());
    }
    @Test void unsupportedToolsFailBeforeMakingAnHttpRequest() {
        var model=client(profile(ModelProfile.JsonOutput.JSON_OBJECT,ModelProfile.Thinking.OMIT,ModelProfile.TokenParameter.MAX_TOKENS,false));
        var error=assertThrows(ModelCallException.class,()->model.completeWithTools("工具",List.of(ToolMessage.user("读")),
                List.of(new ToolDefinition("read","读","{\"type\":\"object\"}")),1000,1000));
        assertEquals("MODEL_CAPABILITY_UNSUPPORTED",error.failureCode().name());assertTrue(bodies.isEmpty());
    }
    @Test void qwenThinkingOptionAppliesToTextJsonAndToolRequestsWithoutDeepSeekThinking() throws Exception {
        var model=client(profile(ModelProfile.JsonOutput.JSON_OBJECT,ModelProfile.Thinking.ENABLE_THINKING_FALSE,
                ModelProfile.TokenParameter.MAX_TOKENS,true));
        model.complete("text",List.of());model.completeJson("JSON",List.of());
        model.completeWithTools("tools",List.of(ToolMessage.user("read")),
                List.of(new ToolDefinition("read","read","{\"type\":\"object\"}")),1000,1000);
        assertEquals(3,bodies.size());
        for(var body:bodies){assertFalse(body.has("thinking"));assertTrue(body.has("enable_thinking"));assertFalse(body.path("enable_thinking").asBoolean());}
    }
    @Test void providerErrorDoesNotExposeBodyOrCredentialAndDoesNotRetry() {
        status=401;
        var model=client(profile(ModelProfile.JsonOutput.JSON_OBJECT,ModelProfile.Thinking.OMIT,ModelProfile.TokenParameter.MAX_TOKENS,true));
        var error=assertThrows(ModelCallException.class,()->model.complete("text",List.of()));
        assertEquals(ModelCallException.FailureCode.PROVIDER_HTTP_ERROR,error.failureCode());
        assertFalse(error.getMessage().contains("PRIVATE_PROVIDER_ERROR"));assertFalse(error.getMessage().contains("test-placeholder-key"));
        assertEquals(1,bodies.size());
    }
    @Test void connectionFailureAfterSuccessfulRequestRetainsSafeDiagnostics() throws Exception {
        var model=client(profile(ModelProfile.JsonOutput.JSON_OBJECT,ModelProfile.Thinking.OMIT,ModelProfile.TokenParameter.MAX_TOKENS,true));
        var logger=(ch.qos.logback.classic.Logger)org.slf4j.LoggerFactory.getLogger(ChatCompletionsClient.class);
        var events=new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            assertEquals("ok",model.completeJson("PRIVATE_PROMPT",List.of()).requireCompleteText());
            server.stop(0);
            var error=assertThrows(ModelCallException.class,()->model.completeJson("PRIVATE_PROMPT",List.of()));
            assertEquals(ModelCallException.FailureCode.MODEL_TRANSPORT_FAILED,error.failureCode());
            var failure=events.list.stream().filter(event->event.getFormattedMessage().contains("MODEL_TRANSPORT_FAILED"))
                    .findFirst().orElseThrow();
            String log=failure.getFormattedMessage();
            assertTrue(log.contains("host=127.0.0.1"));
            assertTrue(log.contains("elapsedMs="));
            assertTrue(log.contains("exceptions=java.net.ConnectException"));
            assertFalse(log.contains("PRIVATE_PROMPT"));
            assertFalse(log.contains("test-placeholder-key"));
            assertNull(failure.getThrowableProxy());
            assertEquals(1,bodies.size());
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }
    @Test void endpointWithoutKeyDoesNotSendAnEmptyBearerHeader() throws Exception {
        var model=new ChatCompletionsClient(profile(ModelProfile.JsonOutput.JSON_OBJECT,ModelProfile.Thinking.OMIT,ModelProfile.TokenParameter.MAX_TOKENS,true),()->null);
        model.complete("text",List.of());assertNull(authorizations.get(0));
    }
    @Test void modelAndCredentialsStayPinnedAcrossActualRequestsWithinOneScope() throws Exception {
        var initial=profile(ModelProfile.JsonOutput.JSON_OBJECT,ModelProfile.Thinking.OMIT,ModelProfile.TokenParameter.MAX_TOKENS,true);
        var settings=new ModelSettingsService(initial,"TEST_KEY",name->"old-placeholder-key");
        var router=new ModelRouter(settings);
        try(var scope=router.openScope()) {
            router.completeJson("JSON",List.of());
            settings.update(new ModelSettingsService.Update(0,new ModelProfile("新配置",endpoint,"new-model",2000,
                    initial.jsonOutput(),initial.thinking(),initial.tokenParameter(),true),"TEST_KEY","new-placeholder-key"));
            router.complete("生成大纲",List.of(),8192);
        }
        try(var scope=router.openScope()){router.complete("下一轮",List.of());}
        assertEquals(List.of("other-model","other-model","new-model"),bodies.stream().map(b->b.path("model").asString()).toList());
        assertEquals(List.of("Bearer old-placeholder-key","Bearer old-placeholder-key","Bearer new-placeholder-key"),authorizations);
    }
    @Test void malformedEnvironmentCredentialFailsWithoutExposingTheValueOrSendingIt() {
        var model=new ChatCompletionsClient(profile(ModelProfile.JsonOutput.JSON_OBJECT,ModelProfile.Thinking.OMIT,ModelProfile.TokenParameter.MAX_TOKENS,true),()->"private\nkey");
        var error=assertThrows(ModelCallException.class,()->model.complete("text",List.of()));
        assertFalse(error.getMessage().contains("private"));assertTrue(bodies.isEmpty());
    }
    @Test void savedProfilesSwitchActualModelsAndSeparateCredentialsOnlyForTheNextScope() throws Exception {
        var initial=profile(ModelProfile.JsonOutput.JSON_OBJECT,ModelProfile.Thinking.OMIT,ModelProfile.TokenParameter.MAX_TOKENS,true);
        var settings=new ModelSettingsService(initial,"FIRST",name->"first-placeholder");
        var second=new ModelProfile("second",endpoint,"second-model",2000,initial.jsonOutput(),initial.thinking(),initial.tokenParameter(),true);
        String id=settings.save(new ModelSettingsService.Save(0,null,second,"","second-placeholder"))
                .profiles().get(1).id();
        var router=new ModelRouter(settings);
        try(var scope=router.openScope()) {
            router.complete("first",List.of());settings.activate(id,settings.read().revision());router.completeJson("JSON",List.of());
        }
        try(var scope=router.openScope()){router.complete("next",List.of());}
        settings.activate("default",settings.read().revision());router.complete("back",List.of());
        assertEquals(List.of("other-model","other-model","second-model","other-model"),bodies.stream().map(b->b.path("model").asString()).toList());
        assertEquals(List.of("Bearer first-placeholder","Bearer first-placeholder","Bearer second-placeholder","Bearer first-placeholder"),authorizations);
    }
}
