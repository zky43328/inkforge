package com.shinianjava.application.persistence;

import java.util.function.Supplier;

/** Commits changes under the work lock. Callbacks must not call the model. */
public interface WorkCommitBoundary {
    <T> T inWork(String work, Supplier<T> commit);
}
