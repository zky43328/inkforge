package com.shinianjava.llm;

import org.junit.jupiter.api.Test;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ModelPortBoundaryTest {
    @Test void writingServicesAndHarnessConfigurationDoNotRequireAVendorClient() throws Exception {
        var consumers=List.of(
            "application.discussion.creation.DeepSeekCreativeTurnInterpreter",
            "application.outline.generation.DeepSeekFirstOutlineGenerator",
            "application.outline.generation.DeepSeekOutlineRevisionGenerator",
            "application.discussion.DeepSeekOutlineDiscussionGenerator",
            "application.discussion.WorkReplyService",
            "application.requirement.change.RequirementAnswerInterpreter",
            "agent.routing.studio.DeepSeekStudioIntentInterpreter",
            "agent.routing.platform.DeepSeekPlatformSelectionInterpreter",
            "agent.routing.outline.classification.DeepSeekOutlineIntentInterpreter",
            "agent.routing.outline.classification.DeepSeekOutlineIntentClassifier");
        var bound=new ArrayList<String>();
        for(String name:consumers) {
            for(Constructor<?> constructor:Class.forName("com.shinianjava."+name).getDeclaredConstructors()) {
                for(Class<?> dependency:constructor.getParameterTypes()) {
                    if(dependency==DeepSeekClient.class) bound.add(name);
                }
            }
        }
        assertEquals(List.of(),bound,"Business constructors must depend on the model port, not DeepSeekClient");
    }
}
