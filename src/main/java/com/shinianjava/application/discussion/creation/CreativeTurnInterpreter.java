package com.shinianjava.application.discussion.creation;

import com.shinianjava.application.outline.generation.FirstOutlineInput;

public interface CreativeTurnInterpreter {
    CreativeTurnDecision interpret(FirstOutlineInput input);
}
