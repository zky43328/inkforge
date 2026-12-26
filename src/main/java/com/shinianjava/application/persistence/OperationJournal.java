package com.shinianjava.application.persistence;

import java.util.function.Supplier;
import java.util.function.Predicate;

/** Associates a command with its durable result and replays duplicate requests. */
public interface OperationJournal {
    <T> T execute(String kind, String work, String conversation, String id, Object payload,
                  Integer source, Class<T> type, Supplier<T> action);

    <T> T execute(String kind, String work, String conversation, String id, Object payload,
                  Integer source, Class<T> type, Predicate<T> releaseSource, Supplier<T> action);

    <T> T read(String kind, String work, String conversation, String id, Class<T> type);

    /** Save the result in the same transaction as the business changes. */
    <T> T checkpoint(T result);

    <T> T checkpoint(T result, boolean releaseSource);
}
