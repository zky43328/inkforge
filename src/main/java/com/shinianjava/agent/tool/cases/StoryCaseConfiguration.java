package com.shinianjava.agent.tool.cases;

import com.shinianjava.agent.harness.DialogueTool;
import com.shinianjava.agent.knowledge.StoryCaseLibrary;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.io.IOException;
import java.nio.file.Path;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "agent.cases.root")
public class StoryCaseConfiguration {
    @Bean StoryCaseLibrary storyCaseLibrary(@Value("${agent.cases.root}") String root) throws IOException {
        var library = new StoryCaseLibrary(Path.of(root));
        LoggerFactory.getLogger(StoryCaseConfiguration.class).info("Reference stories loaded: sources={}, rejected={}, version={}",
                library.sources().size(), library.rejected().size(), library.version());
        return library;
    }

    @Bean DialogueTool dialogueStoryCases(StoryCaseLibrary library) {
        return context -> new SearchStoryCasesTool(library);
    }
}
