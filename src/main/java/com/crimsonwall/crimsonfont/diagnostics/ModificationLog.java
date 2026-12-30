/*
 * CrimsonFont - replaces the fonts of proxied websites in ZAP.
 *
 * Renico Koen / Crimson Wall / 2026.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.crimsonwall.crimsonfont.diagnostics;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Bounded, thread-safe log of what CrimsonFont did to recent responses. Used by the diagnostics
 * panel and the API; it makes skips (charset, CSP, cache, size, scope) visible instead of silent.
 */
public final class ModificationLog {

    private static final int DEFAULT_LIMIT = 500;

    /** What happened to a response. */
    public enum Outcome {
        MODIFIED,
        SKIPPED,
        FINDING,
        ERROR
    }

    /**
     * One log entry.
     *
     * @param time timestamp
     * @param outcome outcome
     * @param reason short machine-readable reason (e.g. {@code charset}, {@code csp}, {@code font})
     * @param uri sanitized URI (no query/fragment)
     * @param detail human-readable detail
     * @param bytesBefore body size before modification
     * @param bytesAfter body size after modification
     */
    public record Entry(
            Instant time,
            Outcome outcome,
            String reason,
            String uri,
            String detail,
            int bytesBefore,
            int bytesAfter) {}

    private final int limit;
    private final Deque<Entry> entries = new ArrayDeque<>();
    private final List<Consumer<Entry>> listeners = new CopyOnWriteArrayList<>();

    /** Creates a log keeping the default number of entries. */
    public ModificationLog() {
        this(DEFAULT_LIMIT);
    }

    /** Creates a log keeping at most {@code limit} entries. */
    public ModificationLog(int limit) {
        this.limit = Math.max(1, limit);
    }

    /** Adds an entry. */
    public void record(
            Outcome outcome,
            String reason,
            String uri,
            String detail,
            int bytesBefore,
            int bytesAfter) {
        Entry entry =
                new Entry(
                        Instant.now(),
                        outcome == null ? Outcome.SKIPPED : outcome,
                        reason == null ? "" : reason,
                        uri == null ? "" : uri,
                        detail == null ? "" : detail,
                        bytesBefore,
                        bytesAfter);
        synchronized (entries) {
            entries.addFirst(entry);
            while (entries.size() > limit) {
                entries.removeLast();
            }
        }
        for (Consumer<Entry> listener : listeners) {
            try {
                listener.accept(entry);
            } catch (RuntimeException e) {
                // A broken listener must never break the proxy thread.
            }
        }
    }

    /** Returns a snapshot of the entries, newest first. */
    public List<Entry> entries() {
        synchronized (entries) {
            return new ArrayList<>(entries);
        }
    }

    /** Returns the number of recorded entries. */
    public int size() {
        synchronized (entries) {
            return entries.size();
        }
    }

    /** Clears the log. */
    public void clear() {
        synchronized (entries) {
            entries.clear();
        }
    }

    /** Registers a listener notified for each new entry; may be called from any thread. */
    public void addListener(Consumer<Entry> listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    /** Removes a listener. */
    public void removeListener(Consumer<Entry> listener) {
        listeners.remove(listener);
    }
}
