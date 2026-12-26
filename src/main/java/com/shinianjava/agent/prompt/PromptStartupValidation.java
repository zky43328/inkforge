package com.shinianjava.agent.prompt;

import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.stream.Collectors;

@Component
final class PromptStartupValidation {
    PromptStartupValidation() {
        // Initializing the registry validates every resource, including lazy or legacy paths.
        String versions = Arrays.stream(BuiltinPrompt.values()).map(BuiltinPrompt::path)
                .collect(Collectors.joining(", "));
        LoggerFactory.getLogger(PromptStartupValidation.class).info("Loaded Prompt resources {}", versions);
    }
}
