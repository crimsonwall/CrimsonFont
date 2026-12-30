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
package com.crimsonwall.crimsonfont.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.ScopeMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import org.apache.commons.configuration.PropertiesConfiguration;
import org.junit.jupiter.api.Test;

/** Tests for configuration defaults, migration and validation. */
class CrimsonFontParamTest {

    private static CrimsonFontParam load(PropertiesConfiguration config) {
        CrimsonFontParam param = new CrimsonFontParam();
        param.load(config);
        return param;
    }

    @Test
    void defaultsUseBundledFontAndRelaxMode() {
        CrimsonFontParam param = load(new PropertiesConfiguration());
        CrimsonFontSettings settings = param.snapshot();

        assertTrue(settings.enabled());
        assertEquals("SansBullshitSans", settings.family());
        assertEquals("sans-serif", settings.fallbackFamily());
        assertEquals(CrimsonFontSettings.BUILTIN_SOURCE, settings.sourceUrl());
        assertEquals(SourceType.BUILTIN, settings.sourceType());
        assertEquals(CspMode.RELAX, settings.cspMode());
        assertTrue(settings.networkFontReplacement());
        assertTrue(settings.injectScript());
        assertFalse(settings.revealHiddenText());
        assertFalse(settings.resetTypography());
        assertFalse(settings.preserveIconFonts());
        assertFalse(settings.skipAttachments());
        assertEquals(ScopeMode.ALL, settings.scopeMode());
        assertEquals("400", settings.fontWeight());
        assertEquals("normal", settings.fontStyle());
        assertTrue(settings.blockRemoteFontRequests());
        assertFalse(settings.securityAudit());
    }

    @Test
    void securityOptionsRoundTrip() {
        CrimsonFontParam param = load(new PropertiesConfiguration());
        param.setBlockRemoteFontRequests(false);
        param.setSecurityAudit(true);
        assertEquals(false, param.snapshot().blockRemoteFontRequests());
        assertEquals(true, param.snapshot().securityAudit());
        assertEquals(false, param.isBlockRemoteFontRequests());
        assertEquals(true, param.isSecurityAudit());
    }

    @Test
    void legacyStripCspKeyIsMigrated() {
        PropertiesConfiguration strip = new PropertiesConfiguration();
        strip.setProperty("crimsonfont.stripCsp", true);
        assertEquals(CspMode.STRIP, load(strip).getCspMode());

        PropertiesConfiguration keep = new PropertiesConfiguration();
        keep.setProperty("crimsonfont.stripCsp", false);
        assertEquals(CspMode.LEAVE, load(keep).getCspMode());

        PropertiesConfiguration explicit = new PropertiesConfiguration();
        explicit.setProperty("crimsonfont.cspMode", "RELAX");
        explicit.setProperty("crimsonfont.stripCsp", true);
        assertEquals(CspMode.RELAX, load(explicit).getCspMode());
    }

    @Test
    void invalidStoredValuesAreNormalisedOnLoad() {
        PropertiesConfiguration config = new PropertiesConfiguration();
        config.setProperty("crimsonfont.family", "bad}family");
        config.setProperty("crimsonfont.fallbackFamily", "bad{");
        config.setProperty("crimsonfont.sourceUrl", "javascript:alert(1)");
        config.setProperty("crimsonfont.sourceType", "NOT_A_TYPE");
        config.setProperty("crimsonfont.cspMode", "BOGUS");
        config.setProperty("crimsonfont.fontWeight", "999");
        config.setProperty("crimsonfont.fontStyle", "oblique 10deg");
        config.setProperty("crimsonfont.scopeMode", "NONSENSE");
        config.setProperty("crimsonfont.iconSelectors", "{}");

        CrimsonFontParam param = load(config);
        assertEquals(CrimsonFontSettings.DEFAULT_FAMILY, param.getFamily());
        assertEquals(CrimsonFontSettings.DEFAULT_FALLBACK_FAMILY, param.getFallbackFamily());
        assertEquals("", param.getSourceUrl());
        assertEquals(SourceType.LOCAL, param.getSourceType());
        assertEquals(CspMode.RELAX, param.getCspMode());
        assertEquals("400", param.getFontWeight());
        assertEquals("normal", param.getFontStyle());
        assertEquals(ScopeMode.ALL, param.getScopeMode());
        assertEquals(CrimsonFontSettings.DEFAULT_ICON_SELECTORS, param.getIconSelectors());
    }

    @Test
    void legacyValidSourceUrlWithoutSourceTypeIsInferred() {
        PropertiesConfiguration config = new PropertiesConfiguration();
        config.setProperty(
                "crimsonfont.sourceUrl",
                "https://cdn.jsdelivr.net/gh/RoelN/SansBullshitSans@v1/SansBullshitSans.ttf");
        CrimsonFontParam param = load(config);
        assertEquals(SourceType.AUTO, param.getSourceType());
        assertEquals(
                "https://cdn.jsdelivr.net/gh/RoelN/SansBullshitSans@v1/SansBullshitSans.ttf",
                param.getSourceUrl());
    }

    @Test
    void settersUpdateSnapshotAndInferSourceType() {
        CrimsonFontParam param = load(new PropertiesConfiguration());
        param.setFamily("Roboto Mono");
        param.setFallbackFamily("monospace");
        param.setSourceType(SourceType.FONT_FILE);
        param.setSourceUrl("https://example.com/f.woff2");
        param.setCspMode(CspMode.STRIP);
        param.setEnabled(false);
        param.setRevealHiddenText(true);
        param.setScopeMode(ScopeMode.IN_SCOPE);
        param.setExcludePatterns("^https://private/.*");
        param.setFontWeight("700");
        param.setFontStyle("italic");

        CrimsonFontSettings settings = param.snapshot();
        assertFalse(settings.enabled());
        assertEquals("Roboto Mono", settings.family());
        assertEquals(SourceType.FONT_FILE, settings.sourceType());
        assertEquals("https://example.com/f.woff2", settings.sourceUrl());
        assertEquals(CspMode.STRIP, settings.cspMode());
        assertTrue(settings.revealHiddenText());
        assertEquals(ScopeMode.IN_SCOPE, settings.scopeMode());
        assertEquals("^https://private/.*", settings.excludePatterns());
        assertEquals("700", settings.fontWeight());
        assertEquals("italic", settings.fontStyle());

        // An explicit FONT_FILE type survives a URL change; builtin/local URLs set their type.
        param.setSourceUrl("https://example.com/other.ttf");
        assertEquals(SourceType.FONT_FILE, param.getSourceType());
        param.setSourceType(SourceType.AUTO);
        param.setSourceUrl("https://example.com/another.ttf");
        assertEquals(SourceType.AUTO, param.getSourceType());
        param.setSourceUrl(CrimsonFontSettings.BUILTIN_SOURCE);
        assertEquals(SourceType.BUILTIN, param.getSourceType());
        param.setSourceUrl("");
        assertEquals(SourceType.LOCAL, param.getSourceType());
    }

    @Test
    void localFontFilePathRoundTrips() {
        CrimsonFontParam param = load(new PropertiesConfiguration());
        param.setSourceType(SourceType.LOCAL_FILE);
        param.setSourceUrl("/tmp/my-font.ttf");
        assertEquals(SourceType.LOCAL_FILE, param.getSourceType());
        assertEquals("/tmp/my-font.ttf", param.getSourceUrl());
        assertEquals("/tmp/my-font.ttf", param.snapshot().sourceUrl());
    }

    @Test
    void legacyStripCspAccessorMapsToModes() {
        CrimsonFontParam param = load(new PropertiesConfiguration());
        param.setStripCsp(true);
        assertTrue(param.isStripCsp());
        assertEquals(CspMode.STRIP, param.getCspMode());
        param.setStripCsp(false);
        assertFalse(param.isStripCsp());
        assertEquals(CspMode.LEAVE, param.getCspMode());
    }
}
