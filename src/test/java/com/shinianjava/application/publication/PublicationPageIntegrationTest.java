package com.shinianjava.application.publication;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Exercises the actual Spring static resource chain, not the browser mock server. */
@SpringBootTest
class PublicationPageIntegrationTest {
    private static final Path SNAPSHOT;
    static {
        try { SNAPSHOT = Files.createTempDirectory("shinian-page-bootstrap-").resolve("snapshot.json"); }
        catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }
    @DynamicPropertySource static void storage(DynamicPropertyRegistry properties) {
        properties.add("storage.snapshot-file", SNAPSHOT::toString);
    }
    @Autowired WebApplicationContext application;
    @Test void springServesPageAndExecutableJavascriptFromTheSameOrigin() throws Exception {
        var mvc = MockMvcBuilders.webAppContextSetup(application).build();
        mvc.perform(get("/publication-setup.html")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("publication-setup.js")));
        mvc.perform(get("/publication-setup.js")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.valueOf("text/javascript")))
                .andExpect(content().string(containsString("document.getElementById")))
                .andExpect(header().doesNotExist("Content-Disposition"));
    }
}
