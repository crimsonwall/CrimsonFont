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

import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.ScopeMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import com.crimsonwall.crimsonfont.inject.FontInjector;
import java.util.Locale;
import org.apache.commons.configuration.Configuration;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.parosproxy.paros.common.AbstractParam;

/**
 * Persistent configuration for the CrimsonFont add-on.
 *
 * <p>All settings live in ZAP's main {@code config.xml} under the {@code crimsonfont} node. Setters
 * update the shared in-memory configuration; ZAP writes it when options are saved or on shutdown.
 * Values are validated when loaded so hand-edited or legacy configuration cannot inject invalid CSS
 * or enable an unusable state.
 */
public class CrimsonFontParam extends AbstractParam {

    private static final Logger LOGGER = LogManager.getLogger(CrimsonFontParam.class);

    private static final String BASE_KEY = "crimsonfont";

    private static final String ENABLED_KEY = BASE_KEY + ".enabled";
    private static final String FAMILY_KEY = BASE_KEY + ".family";
    private static final String FALLBACK_KEY = BASE_KEY + ".fallbackFamily";
    private static final String SOURCE_KEY = BASE_KEY + ".sourceUrl";
    private static final String SOURCE_TYPE_KEY = BASE_KEY + ".sourceType";
    private static final String CSP_MODE_KEY = BASE_KEY + ".cspMode";
    private static final String LEGACY_STRIP_CSP_KEY = BASE_KEY + ".stripCsp";
    private static final String NETWORK_FONT_REPLACEMENT_KEY = BASE_KEY + ".networkFontReplacement";
    private static final String INJECT_SCRIPT_KEY = BASE_KEY + ".injectScript";
    private static final String REVEAL_HIDDEN_TEXT_KEY = BASE_KEY + ".revealHiddenText";
    private static final String RESET_TYPOGRAPHY_KEY = BASE_KEY + ".resetTypography";
    private static final String PRESERVE_ICON_FONTS_KEY = BASE_KEY + ".preserveIconFonts";
    private static final String ICON_SELECTORS_KEY = BASE_KEY + ".iconSelectors";
    private static final String SKIP_ATTACHMENTS_KEY = BASE_KEY + ".skipAttachments";
    private static final String SCOPE_MODE_KEY = BASE_KEY + ".scopeMode";
    private static final String EXCLUDE_PATTERNS_KEY = BASE_KEY + ".excludePatterns";
    private static final String FONT_WEIGHT_KEY = BASE_KEY + ".fontWeight";
    private static final String FONT_STYLE_KEY = BASE_KEY + ".fontStyle";
    private static final String BLOCK_REMOTE_FONT_REQUESTS_KEY = BASE_KEY + ".blockRemoteFontRequests";
    private static final String SECURITY_AUDIT_KEY = BASE_KEY + ".securityAudit";

    public static final String DEFAULT_FAMILY = CrimsonFontSettings.DEFAULT_FAMILY;
    public static final String DEFAULT_SOURCE_URL = CrimsonFontSettings.DEFAULT_SOURCE_URL;

    private volatile boolean enabled = true;
    private volatile String family = CrimsonFontSettings.DEFAULT_FAMILY;
    private volatile String fallbackFamily = CrimsonFontSettings.DEFAULT_FALLBACK_FAMILY;
    private volatile String sourceUrl = CrimsonFontSettings.DEFAULT_SOURCE_URL;
    private volatile SourceType sourceType = SourceType.BUILTIN;
    private volatile CspMode cspMode = CspMode.RELAX;
    private volatile boolean networkFontReplacement = true;
    private volatile boolean injectScript = true;
    private volatile boolean revealHiddenText = false;
    private volatile boolean resetTypography = false;
    private volatile boolean preserveIconFonts = false;
    private volatile String iconSelectors = CrimsonFontSettings.DEFAULT_ICON_SELECTORS;
    private volatile boolean skipAttachments = false;
    private volatile ScopeMode scopeMode = ScopeMode.ALL;
    private volatile String excludePatterns = "";
    private volatile String fontWeight = CrimsonFontSettings.DEFAULT_WEIGHT;
    private volatile String fontStyle = CrimsonFontSettings.DEFAULT_FONT_STYLE;
    private volatile boolean blockRemoteFontRequests =
            CrimsonFontSettings.DEFAULT_BLOCK_REMOTE_FONT_REQUESTS;
    private volatile boolean securityAudit = CrimsonFontSettings.DEFAULT_SECURITY_AUDIT;

    public CrimsonFontParam() {
        super();
    }

    @Override
    protected void parse() {
        Configuration config = getConfig();

        enabled = config.getBoolean(ENABLED_KEY, true);
        family = validatedFamily(config.getString(FAMILY_KEY, DEFAULT_FAMILY), DEFAULT_FAMILY);
        fallbackFamily =
                validatedFamily(
                        config.getString(FALLBACK_KEY, CrimsonFontSettings.DEFAULT_FALLBACK_FAMILY),
                        CrimsonFontSettings.DEFAULT_FALLBACK_FAMILY);

        String rawSource = config.getString(SOURCE_KEY, DEFAULT_SOURCE_URL);
        if (config.containsKey(SOURCE_TYPE_KEY)) {
            sourceType = parseEnum(SourceType.class, config.getString(SOURCE_TYPE_KEY), null);
        } else {
            sourceType = null;
        }
        if (sourceType == SourceType.LOCAL_FILE) {
            sourceUrl = sanitizeLocalPath(rawSource);
        } else {
            sourceUrl = sanitizeLoadedSource(rawSource);
        }
        if (sourceType == null) {
            sourceType = inferLoadedSourceType(sourceUrl);
        }

        if (config.containsKey(CSP_MODE_KEY)) {
            cspMode = parseEnum(CspMode.class, config.getString(CSP_MODE_KEY), CspMode.RELAX);
        } else if (config.containsKey(LEGACY_STRIP_CSP_KEY)) {
            cspMode = config.getBoolean(LEGACY_STRIP_CSP_KEY, true) ? CspMode.STRIP : CspMode.LEAVE;
        } else {
            cspMode = CspMode.RELAX;
        }

        networkFontReplacement = config.getBoolean(NETWORK_FONT_REPLACEMENT_KEY, true);
        injectScript = config.getBoolean(INJECT_SCRIPT_KEY, true);
        revealHiddenText = config.getBoolean(REVEAL_HIDDEN_TEXT_KEY, false);
        resetTypography = config.getBoolean(RESET_TYPOGRAPHY_KEY, false);
        preserveIconFonts = config.getBoolean(PRESERVE_ICON_FONTS_KEY, false);
        iconSelectors = safeSelectors(config.getString(ICON_SELECTORS_KEY, CrimsonFontSettings.DEFAULT_ICON_SELECTORS));
        skipAttachments = config.getBoolean(SKIP_ATTACHMENTS_KEY, false);
        scopeMode = parseEnum(ScopeMode.class, config.getString(SCOPE_MODE_KEY), ScopeMode.ALL);
        excludePatterns = config.getString(EXCLUDE_PATTERNS_KEY, "");
        fontWeight = validatedWeight(config.getString(FONT_WEIGHT_KEY, CrimsonFontSettings.DEFAULT_WEIGHT));
        fontStyle = validatedStyle(config.getString(FONT_STYLE_KEY, CrimsonFontSettings.DEFAULT_FONT_STYLE));
        blockRemoteFontRequests =
                config.getBoolean(BLOCK_REMOTE_FONT_REQUESTS_KEY, true);
        securityAudit = config.getBoolean(SECURITY_AUDIT_KEY, false);

        LOGGER.debug(
                "Crimson Font config loaded: enabled={}, family={}, sourceType={}, cspMode={}",
                enabled,
                family,
                sourceType,
                cspMode);
    }

    private static String validatedFamily(String raw, String fallback) {
        if (FontInjector.isValidFamily(raw)) {
            return raw.trim();
        }
        LOGGER.warn("Crimson Font ignored invalid configured font family '{}'", raw);
        return fallback;
    }

    private static String sanitizeLoadedSource(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (FontInjector.isBuiltinSource(trimmed)) {
            return CrimsonFontSettings.BUILTIN_SOURCE;
        }
        if (FontInjector.isValidSourceUrl(trimmed)) {
            return trimmed;
        }
        LOGGER.warn("Crimson Font ignored invalid configured source URL '{}'", raw);
        return "";
    }

    private static String sanitizeLocalPath(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.indexOf('\n') >= 0 || trimmed.indexOf('\r') >= 0 || trimmed.indexOf('\0') >= 0) {
            return "";
        }
        return trimmed;
    }

    private static SourceType inferLoadedSourceType(String source) {
        if (source == null || source.isBlank()) {
            return SourceType.LOCAL;
        }
        if (FontInjector.isBuiltinSource(source)) {
            return SourceType.BUILTIN;
        }
        if (FontInjector.isValidLocalFontPath(source)) {
            return SourceType.LOCAL_FILE;
        }
        return SourceType.AUTO;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String raw, E fallback) {
        if (raw == null) {
            return fallback;
        }
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            LOGGER.warn("Crimson Font ignored invalid {} value '{}'", type.getSimpleName(), raw);
            return fallback;
        }
    }

    private static String safeSelectors(String raw) {
        if (raw == null) {
            return CrimsonFontSettings.DEFAULT_ICON_SELECTORS;
        }
        String cleaned = FontInjector.sanitizeSelectorList(raw);
        return cleaned.isEmpty() ? CrimsonFontSettings.DEFAULT_ICON_SELECTORS : cleaned;
    }

    private static String validatedWeight(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (value.matches("normal|bold|bolder|lighter|[1-9]00")) {
            return value;
        }
        return CrimsonFontSettings.DEFAULT_WEIGHT;
    }

    private static String validatedStyle(String raw) {
        String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
        if (value.matches("normal|italic|oblique")) {
            return value;
        }
        return CrimsonFontSettings.DEFAULT_FONT_STYLE;
    }

    /** Returns an immutable snapshot of all settings. */
    public CrimsonFontSettings snapshot() {
        return new CrimsonFontSettings(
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
                blockRemoteFontRequests,
                securityAudit);
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        getConfig().setProperty(ENABLED_KEY, enabled);
    }

    public String getFamily() {
        return family;
    }

    public void setFamily(String family) {
        String value = family == null ? "" : family.trim();
        this.family = FontInjector.isValidFamily(value) ? value : CrimsonFontSettings.DEFAULT_FAMILY;
        getConfig().setProperty(FAMILY_KEY, this.family);
    }

    public String getFallbackFamily() {
        return fallbackFamily;
    }

    public void setFallbackFamily(String fallbackFamily) {
        String value = fallbackFamily == null ? "" : fallbackFamily.trim();
        this.fallbackFamily =
                FontInjector.isValidFamily(value)
                        ? value
                        : CrimsonFontSettings.DEFAULT_FALLBACK_FAMILY;
        getConfig().setProperty(FALLBACK_KEY, this.fallbackFamily);
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public void setSourceUrl(String sourceUrl) {
        String value = sourceUrl == null ? "" : sourceUrl.trim();
        // A URL or a built-in name replaces a local file source.
        if (this.sourceType == SourceType.LOCAL_FILE
                && (FontInjector.isBuiltinSource(value)
                        || value.regionMatches(true, 0, "http://", 0, 7)
                        || value.regionMatches(true, 0, "https://", 0, 8))) {
            this.sourceType = SourceType.AUTO;
        }
        if (this.sourceType == SourceType.LOCAL_FILE) {
            this.sourceUrl = sanitizeLocalPath(value);
            getConfig().setProperty(SOURCE_KEY, this.sourceUrl);
            getConfig().setProperty(SOURCE_TYPE_KEY, this.sourceType.name());
            return;
        }
        if (FontInjector.isBuiltinSource(value)) {
            this.sourceUrl = CrimsonFontSettings.BUILTIN_SOURCE;
            this.sourceType = SourceType.BUILTIN;
        } else if (value.isEmpty()) {
            this.sourceUrl = "";
            if (this.sourceType == SourceType.BUILTIN || this.sourceType == SourceType.AUTO) {
                this.sourceType = SourceType.LOCAL;
            }
        } else if (FontInjector.isValidSourceUrl(value)) {
            this.sourceUrl = value;
            if (this.sourceType == SourceType.BUILTIN || this.sourceType == SourceType.LOCAL) {
                this.sourceType = SourceType.AUTO;
            }
        } else {
            this.sourceUrl = "";
        }
        getConfig().setProperty(SOURCE_KEY, this.sourceUrl);
        getConfig().setProperty(SOURCE_TYPE_KEY, this.sourceType.name());
    }

    public SourceType getSourceType() {
        return sourceType;
    }

    public void setSourceType(SourceType sourceType) {
        this.sourceType = sourceType == null ? SourceType.AUTO : sourceType;
        getConfig().setProperty(SOURCE_TYPE_KEY, this.sourceType.name());
    }

    public CspMode getCspMode() {
        return cspMode;
    }

    public void setCspMode(CspMode cspMode) {
        this.cspMode = cspMode == null ? CspMode.RELAX : cspMode;
        getConfig().setProperty(CSP_MODE_KEY, this.cspMode.name());
    }

    /** Legacy accessor: true only when the CSP mode is {@link CspMode#STRIP}. */
    public boolean isStripCsp() {
        return cspMode == CspMode.STRIP;
    }

    /** Legacy setter: maps true to STRIP and false to LEAVE. */
    public void setStripCsp(boolean stripCsp) {
        setCspMode(stripCsp ? CspMode.STRIP : CspMode.LEAVE);
    }

    public boolean isNetworkFontReplacement() {
        return networkFontReplacement;
    }

    public void setNetworkFontReplacement(boolean networkFontReplacement) {
        this.networkFontReplacement = networkFontReplacement;
        getConfig().setProperty(NETWORK_FONT_REPLACEMENT_KEY, networkFontReplacement);
    }

    public boolean isInjectScript() {
        return injectScript;
    }

    public void setInjectScript(boolean injectScript) {
        this.injectScript = injectScript;
        getConfig().setProperty(INJECT_SCRIPT_KEY, injectScript);
    }

    public boolean isRevealHiddenText() {
        return revealHiddenText;
    }

    public void setRevealHiddenText(boolean revealHiddenText) {
        this.revealHiddenText = revealHiddenText;
        getConfig().setProperty(REVEAL_HIDDEN_TEXT_KEY, revealHiddenText);
    }

    public boolean isResetTypography() {
        return resetTypography;
    }

    public void setResetTypography(boolean resetTypography) {
        this.resetTypography = resetTypography;
        getConfig().setProperty(RESET_TYPOGRAPHY_KEY, resetTypography);
    }

    public boolean isPreserveIconFonts() {
        return preserveIconFonts;
    }

    public void setPreserveIconFonts(boolean preserveIconFonts) {
        this.preserveIconFonts = preserveIconFonts;
        getConfig().setProperty(PRESERVE_ICON_FONTS_KEY, preserveIconFonts);
    }

    public String getIconSelectors() {
        return iconSelectors;
    }

    public void setIconSelectors(String iconSelectors) {
        String cleaned = FontInjector.sanitizeSelectorList(iconSelectors);
        this.iconSelectors =
                cleaned.isEmpty()
                        ? CrimsonFontSettings.DEFAULT_ICON_SELECTORS
                        : cleaned;
        getConfig().setProperty(ICON_SELECTORS_KEY, this.iconSelectors);
    }

    public boolean isSkipAttachments() {
        return skipAttachments;
    }

    public void setSkipAttachments(boolean skipAttachments) {
        this.skipAttachments = skipAttachments;
        getConfig().setProperty(SKIP_ATTACHMENTS_KEY, skipAttachments);
    }

    public ScopeMode getScopeMode() {
        return scopeMode;
    }

    public void setScopeMode(ScopeMode scopeMode) {
        this.scopeMode = scopeMode == null ? ScopeMode.ALL : scopeMode;
        getConfig().setProperty(SCOPE_MODE_KEY, this.scopeMode.name());
    }

    public String getExcludePatterns() {
        return excludePatterns;
    }

    public void setExcludePatterns(String excludePatterns) {
        this.excludePatterns = excludePatterns == null ? "" : excludePatterns.trim();
        getConfig().setProperty(EXCLUDE_PATTERNS_KEY, this.excludePatterns);
    }

    public String getFontWeight() {
        return fontWeight;
    }

    public void setFontWeight(String fontWeight) {
        this.fontWeight = validatedWeight(fontWeight);
        getConfig().setProperty(FONT_WEIGHT_KEY, this.fontWeight);
    }

    public String getFontStyle() {
        return fontStyle;
    }

    public void setFontStyle(String fontStyle) {
        this.fontStyle = validatedStyle(fontStyle);
        getConfig().setProperty(FONT_STYLE_KEY, this.fontStyle);
    }

    /** Returns whether page-declared font requests are blocked before being forwarded. */
    public boolean isBlockRemoteFontRequests() {
        return blockRemoteFontRequests;
    }

    /** Sets whether page-declared font requests are blocked before being forwarded. */
    public void setBlockRemoteFontRequests(boolean blockRemoteFontRequests) {
        this.blockRemoteFontRequests = blockRemoteFontRequests;
        getConfig().setProperty(BLOCK_REMOTE_FONT_REQUESTS_KEY, blockRemoteFontRequests);
    }

    /** Returns whether the opt-in browser audit script is injected. */
    public boolean isSecurityAudit() {
        return securityAudit;
    }

    /** Sets whether the opt-in browser audit script is injected. */
    public void setSecurityAudit(boolean securityAudit) {
        this.securityAudit = securityAudit;
        getConfig().setProperty(SECURITY_AUDIT_KEY, securityAudit);
    }
}
