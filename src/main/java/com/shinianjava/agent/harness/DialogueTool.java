package com.shinianjava.agent.harness;

import com.shinianjava.agent.context.DialogueContext;

/** Registers a read-only capability for ordinary Studio discussion. */
@FunctionalInterface
public interface DialogueTool {
    ToolExecutor bind(DialogueContext context);
}
