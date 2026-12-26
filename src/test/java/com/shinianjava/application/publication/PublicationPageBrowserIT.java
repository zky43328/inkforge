package com.shinianjava.application.publication;

import com.shinianjava.llm.ModelClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;

/** Opt-in browser acceptance: mvnw -Dtest=PublicationPageBrowserIT test. Never uses the user's backend. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "spring.main.banner-mode=off"})
class PublicationPageBrowserIT {
    private static final Path STORAGE;
    static {
        try { STORAGE = Files.createTempDirectory("shinian-page-real-http-"); }
        catch (Exception e) { throw new ExceptionInInitializerError(e); }
    }
    @DynamicPropertySource static void storage(DynamicPropertyRegistry properties) {
        properties.add("storage.snapshot-file", () -> STORAGE.resolve("snapshot.json").toString());
        properties.add("storage.stories-file", () -> STORAGE.resolve("stories.json").toString());
        properties.add("storage.candidates-file", () -> STORAGE.resolve("candidates.json").toString());
    }
    @LocalServerPort int port;
    @MockitoBean ModelClient model;
    @Test void browserCanSelectAPlatformAndPrepareInputOverActualSpringHttp() throws Exception {
        Path evidence = Path.of(System.getProperty("publication.browser.evidence-path", STORAGE.resolve("evidence").toString()));
        Files.createDirectories(evidence);
        Path log = evidence.resolve("spring-browser.log");
        Process browser = new ProcessBuilder("node", "src/test/resources/publication-page-browser.mjs",
                Integer.toString(port), evidence.toAbsolutePath().toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        boolean completed = browser.waitFor(45, TimeUnit.SECONDS);
        if (!completed) browser.destroyForcibly();
        assertTrue(completed, "Browser acceptance timed out; see " + log);
        assertEquals(0, browser.exitValue(), () -> {
            try { return Files.readString(log); } catch (Exception e) { return log.toString(); }
        });
        verifyNoInteractions(model);
    }
}
