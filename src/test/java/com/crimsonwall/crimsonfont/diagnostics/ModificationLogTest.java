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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Tests for the bounded modification log. */
class ModificationLogTest {

    @Test
    void keepsNewestFirstAndHonoursLimit() {
        ModificationLog log = new ModificationLog(3);
        for (int i = 0; i < 5; i++) {
            log.record(
                    ModificationLog.Outcome.MODIFIED,
                    "html",
                    "https://example.com/" + i,
                    "detail " + i,
                    i,
                    i + 1);
        }
        List<ModificationLog.Entry> entries = log.entries();
        assertEquals(3, entries.size());
        assertEquals("https://example.com/4", entries.get(0).uri());
        assertEquals("https://example.com/2", entries.get(2).uri());
        assertEquals(3, log.size());
    }

    @Test
    void notifiesAndRemovesListenersAndSurvivesBrokenListener() {
        ModificationLog log = new ModificationLog();
        List<ModificationLog.Entry> seen = new ArrayList<>();
        log.addListener(entry -> {
            throw new RuntimeException("broken");
        });
        log.addListener(seen::add);
        log.record(ModificationLog.Outcome.SKIPPED, "charset", "https://x/", "bad charset", 10, 10);
        assertEquals(1, seen.size());
        assertEquals("charset", seen.get(0).reason());
        assertNotNull(seen.get(0).time());
        assertTrue(log.entries().get(0).outcome() == ModificationLog.Outcome.SKIPPED);

        log.clear();
        assertTrue(log.entries().isEmpty());
    }
}
