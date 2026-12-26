package com.shinianjava.agent.routing.platform;

@FunctionalInterface
public interface PlatformSelectionInterpreter {
    String PROMPT_VERSION = com.shinianjava.agent.prompt.BuiltinPrompt.PLATFORM_SELECTION.version();
    PlatformSelectionDecision interpret(PlatformSelectionInput input);
    default String modelName() { return null; }
}
