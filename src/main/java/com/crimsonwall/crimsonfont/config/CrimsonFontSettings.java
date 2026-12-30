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

/**
 * Immutable snapshot of the CrimsonFont settings, taken once per response so a mid-flight option
 * change cannot mix two configurations.
 */
public record CrimsonFontSettings(
        boolean enabled,
        String family,
        String fallbackFamily,
        String sourceUrl,
        SourceType sourceType,
        CspMode cspMode,
        boolean networkFontReplacement,
        boolean injectScript,
        boolean revealHiddenText,
        boolean resetTypography,
        boolean preserveIconFonts,
        String iconSelectors,
        boolean skipAttachments,
        ScopeMode scopeMode,
        String excludePatterns,
        String fontWeight,
        String fontStyle,
        boolean blockRemoteFontRequests,
        boolean securityAudit) {

    /** Default: block page-declared font requests before they leave ZAP. */
    public static final boolean DEFAULT_BLOCK_REMOTE_FONT_REQUESTS = true;

    /** Default: browser audit script is opt-in. */
    public static final boolean DEFAULT_SECURITY_AUDIT = false;

    /** Default family: Sans Bullshit Sans, bundled with the add-on under Apache 2.0. */
    public static final String DEFAULT_FAMILY = "SansBullshitSans";

    /** Default generic fallback appended when the configured family list has none. */
    public static final String DEFAULT_FALLBACK_FAMILY = "sans-serif";

    /** Identifier of the bundled Sans Bullshit Sans font. */
    public static final String BUILTIN_SOURCE = "builtin:sansbullshit";

    /** Default source: the bundled font, so no page visit leaks out to a third-party CDN. */
    public static final String DEFAULT_SOURCE_URL = BUILTIN_SOURCE;

    /** Default CSS font weight. */
    public static final String DEFAULT_WEIGHT = "400";

    /** Default CSS font style. */
    public static final String DEFAULT_FONT_STYLE = "normal";

    /** Known icon-font selectors kept intact when "preserve icon fonts" is enabled. */
    public static final String DEFAULT_ICON_SELECTORS =
            ".fa,.fas,.far,.fab,.fal,.fad,.material-icons,.material-icons-outlined,"
                    + ".material-icons-round,.material-icons-sharp,.material-icons-two-tone,"
                    + ".glyphicon,.bi";

    /** How a font source is interpreted. */
    public enum SourceType {
        AUTO,
        LOCAL,
        LOCAL_FILE,
        FONT_FILE,
        STYLESHEET,
        BUILTIN
    }

    /** How Content-Security-Policy is handled on modified pages. */
    public enum CspMode {
        /** Add hashes/origins for the injected assets and keep every other directive. */
        RELAX,
        /** Remove enforcing CSP headers and meta tags (Report-Only is never removed). */
        STRIP,
        /** Leave CSP untouched. */
        LEAVE
    }

    /** Which proxied responses are modified. */
    public enum ScopeMode {
        ALL,
        IN_SCOPE
    }

    /** Backwards-compatible 17-argument constructor using the security defaults. */
    public CrimsonFontSettings(
            boolean enabled,
            String family,
            String fallbackFamily,
            String sourceUrl,
            SourceType sourceType,
            CspMode cspMode,
            boolean networkFontReplacement,
            boolean injectScript,
            boolean revealHiddenText,
            boolean resetTypography,
            boolean preserveIconFonts,
            String iconSelectors,
            boolean skipAttachments,
            ScopeMode scopeMode,
            String excludePatterns,
            String fontWeight,
            String fontStyle) {
        this(
                enabled,
                family,
                fallbackFamily,
                sourceUrl,
                sourceType,
                cspMode,
                networkFontReplacement,
                injectScript,
                revealHiddenText,
                resetTypography,
                preserveIconFonts,
                iconSelectors,
                skipAttachments,
                scopeMode,
                excludePatterns,
                fontWeight,
                fontStyle,
                DEFAULT_BLOCK_REMOTE_FONT_REQUESTS,
                DEFAULT_SECURITY_AUDIT);
    }

    public CrimsonFontSettings {
        family = family == null || family.isBlank() ? DEFAULT_FAMILY : family;
        fallbackFamily =
                fallbackFamily == null || fallbackFamily.isBlank()
                        ? DEFAULT_FALLBACK_FAMILY
                        : fallbackFamily;
        sourceUrl = sourceUrl == null ? "" : sourceUrl;
        if (sourceType == null) {
            sourceType = inferSourceType(sourceUrl);
        }
        if (cspMode == null) {
            cspMode = CspMode.RELAX;
        }
        iconSelectors = iconSelectors == null ? DEFAULT_ICON_SELECTORS : iconSelectors;
        scopeMode = scopeMode == null ? ScopeMode.ALL : scopeMode;
        excludePatterns = excludePatterns == null ? "" : excludePatterns;
        fontWeight = fontWeight == null || fontWeight.isBlank() ? DEFAULT_WEIGHT : fontWeight;
        fontStyle = fontStyle == null || fontStyle.isBlank() ? DEFAULT_FONT_STYLE : fontStyle;
    }

    /** Default settings for a newly installed add-on. */
    public static CrimsonFontSettings defaults() {
        return new CrimsonFontSettings(
                true,
                DEFAULT_FAMILY,
                DEFAULT_FALLBACK_FAMILY,
                DEFAULT_SOURCE_URL,
                SourceType.BUILTIN,
                CspMode.RELAX,
                true,
                true,
                false,
                false,
                false,
                DEFAULT_ICON_SELECTORS,
                false,
                ScopeMode.ALL,
                "",
                DEFAULT_WEIGHT,
                DEFAULT_FONT_STYLE,
                DEFAULT_BLOCK_REMOTE_FONT_REQUESTS,
                DEFAULT_SECURITY_AUDIT);
    }

    /** Infers the source type from a raw source URL when none was explicitly configured. */
    public static SourceType inferSourceType(String sourceUrl) {
        if (sourceUrl == null || sourceUrl.isBlank()) {
            return SourceType.LOCAL;
        }
        String trimmed = sourceUrl.trim();
        if (BUILTIN_SOURCE.equalsIgnoreCase(trimmed)) {
            return SourceType.BUILTIN;
        }
        return SourceType.AUTO;
    }
}
