package com.shinianjava.agent.routing.outline.classification;

import java.util.function.Supplier;

/** 只接收执行事实；不提供模型、稿件或授权能力。 */
public interface OutlineRoutingObservation {
    OutlineRoutingObservation NONE = new OutlineRoutingObservation() {};
    record Metadata(String adapterVersion, String model, String promptVersion, String promptSha256,
                    Integer maxOutputTokens, Long requestTimeoutMillis) {}
    default void metadata(Metadata metadata) {}
    default void rawOutput(String output) {}
    default <T> T measure(String phase, Supplier<T> action) { return action.get(); }
}
