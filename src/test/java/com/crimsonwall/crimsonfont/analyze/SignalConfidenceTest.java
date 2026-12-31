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
package com.crimsonwall.crimsonfont.analyze;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.parosproxy.paros.core.scanner.Alert;

/** ZAP hides an alert that has the false positive confidence. */
class SignalConfidenceTest {

    @Test
    void noSignalIsMarkedAsAFalsePositive() {
        for (FontSecurityAnalyzer.Signal signal : FontSecurityAnalyzer.Signal.values()) {
            assertTrue(signal.confidence() > Alert.CONFIDENCE_FALSE_POSITIVE, signal.name());
        }
    }
}
