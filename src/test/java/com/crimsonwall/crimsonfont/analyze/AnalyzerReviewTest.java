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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.analyze.FontSecurityAnalyzer.Signal;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** Regression tests for the second review of the analyzer. */
class AnalyzerReviewTest {

    // Each input took many seconds before the fix.
    private static void assertFast(String css) {
        assertTimeoutPreemptively(
                Duration.ofSeconds(5), () -> FontSecurityAnalyzer.analyzeCss(css));
    }

    private static boolean has(String css, Signal signal) {
        return FontSecurityAnalyzer.analyzeCss(css).stream().anyMatch(f -> f.signal() == signal);
    }

    @Test
    void hostileCssDoesNotHangTheRule() {
        assertFast("font-feature-settings:".repeat(40_000));
        assertFast("::placeholder".repeat(70_000));
        assertFast("input[value".repeat(80_000));
        assertFast("::placeholder{".repeat(60_000));
        assertFast("@font-face{src:" + "url(".repeat(200_000) + "}");
        assertFast("@font-face{src:url(" + " ".repeat(500_000) + "}");
    }

    @Test
    void inputSelectorsAreStillFound() {
        String faces =
                "@font-face{font-family:a;src:url(a.woff);unicode-range:U+41}"
                        + "@font-face{font-family:a;src:url(b.woff);unicode-range:U+42}";
        assertTrue(has(faces + "input[value^=a]{color:red}", Signal.FONT_ORACLE));
        assertTrue(has(faces + "input {color:red}", Signal.FONT_ORACLE));
        assertFalse(has(faces + "p{color:red}", Signal.FONT_ORACLE));
    }

    @Test
    void hiddenCssAloneIsNotObfuscation() {
        String css = "@font-face{font-family:a;src:url(a.woff2)} .fade{opacity:0}";
        assertFalse(has(css, Signal.FONT_OBFUSCATION));
        assertTrue(has(css, Signal.HIDDEN_TEXT));
        assertTrue(has(css + "p{font-feature-settings:'liga' 1}", Signal.FONT_OBFUSCATION));
    }
}
