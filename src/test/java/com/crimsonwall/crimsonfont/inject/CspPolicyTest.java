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
package com.crimsonwall.crimsonfont.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Tests for minimal CSP relaxation. */
class CspPolicyTest {

    private static final String STYLE_HASH = "'sha256-style'";
    private static final String SCRIPT_HASH = "'sha256-script'";

    @Test
    void relaxAddsHashesAndFontSelfWithoutDroppingOtherDirectives() {
        String policy = "default-src 'self'; style-src 'self' https://cdn.example; script-src 'self'";
        String out =
                CspPolicy.relax(
                        policy,
                        Set.of(STYLE_HASH),
                        Set.of(SCRIPT_HASH),
                        Set.of("'self'"),
                        Set.of("'self'"));

        assertTrue(out.contains("style-src 'self' https://cdn.example " + STYLE_HASH), out);
        assertTrue(out.contains("script-src 'self' " + SCRIPT_HASH), out);
        assertTrue(out.contains("font-src 'self'"), out);
        assertTrue(out.contains("default-src 'self'"), out);
    }

    @Test
    void relaxUsesStyleSrcElemAndScriptSrcElemWhenPresent() {
        String policy = "style-src-elem 'self'; style-src 'self'; script-src-elem 'self'; script-src 'self'";
        String out = CspPolicy.relax(policy, Set.of(STYLE_HASH), Set.of(SCRIPT_HASH), Set.of(), Set.of());

        assertTrue(out.contains("style-src-elem 'self' " + STYLE_HASH), out);
        assertFalse(out.contains("style-src 'self' " + STYLE_HASH), out);
        assertTrue(out.contains("script-src-elem 'self' " + SCRIPT_HASH), out);
        assertFalse(out.contains("script-src 'self' " + SCRIPT_HASH), out);
    }

    @Test
    void relaxCreatesStyleAndFontDirectivesFromDefaultSrc() {
        String policy = "default-src 'none'";
        String out =
                CspPolicy.relax(
                        policy, Set.of(STYLE_HASH), Set.of(), Set.of(), Set.of("'self'"));

        assertTrue(out.contains("style-src " + STYLE_HASH), out);
        assertTrue(out.contains("font-src 'self'"), out);
        assertTrue(out.startsWith("default-src 'none'"), out);
    }

    @Test
    void relaxLeavesUnrestrictedPolicyAlone() {
        String policy = "img-src 'self'";
        String out = CspPolicy.relax(policy, Set.of(STYLE_HASH), Set.of(SCRIPT_HASH), Set.of(), Set.of());

        assertEquals(policy, out);
        assertEquals("", CspPolicy.relax("", Set.of(STYLE_HASH), Set.of(), Set.of(), Set.of()));
    }

    @Test
    void relaxHandlesMultiplePoliciesSeparatedByComma() {
        String policy = "default-src 'self', script-src 'none'";
        String out = CspPolicy.relax(policy, Set.of(STYLE_HASH), Set.of(SCRIPT_HASH), Set.of(), Set.of());

        String[] parts = out.split(",");
        assertEquals(2, parts.length, out);
        assertTrue(parts[0].contains("style-src 'self' 'sha256-style'"), out);
        assertTrue(parts[1].contains("script-src " + SCRIPT_HASH), out);
        assertTrue(parts[0].contains("default-src 'self'"), out);
    }

    @Test
    void relaxRemovesNoneWhenAddingASource() {
        String out =
                CspPolicy.relax(
                        "style-src 'none'", Set.of(STYLE_HASH), Set.of(), Set.of(), Set.of());
        assertFalse(out.contains("'none'"), out);
        assertTrue(out.contains("style-src " + STYLE_HASH), out);
        assertEquals("style-src " + STYLE_HASH, out);
    }

    @Test
    void originForHandlesRelativeHttpAndInvalidValues() {
        assertEquals("'self'", CspPolicy.originFor("/__crimsonfont__/font.ttf"));
        assertEquals("https://example.com", CspPolicy.originFor("https://example.com/f.ttf"));
        assertEquals("http://example.com:8080", CspPolicy.originFor("http://example.com:8080/f"));
        assertEquals(null, CspPolicy.originFor(""));
        assertEquals(null, CspPolicy.originFor("not a url"));
    }

    @Test
    void sha256SourceIsQuotedCspHash() {
        assertEquals(
                "'sha256-ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0='",
                CspPolicy.sha256Source("abc"));
    }

    @Test
    void relaxIsIdempotentForAlreadyAddedSources() {
        String policy = "style-src 'self'; font-src 'self'";
        List<String> style = List.of(STYLE_HASH);
        List<String> font = List.of("'self'");
        String once = CspPolicy.relax(policy, style, List.of(), style, font);
        String twice = CspPolicy.relax(once, style, List.of(), style, font);
        assertEquals(once, twice);
    }
}
