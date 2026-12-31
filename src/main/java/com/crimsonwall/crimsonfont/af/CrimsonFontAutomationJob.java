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
package com.crimsonwall.crimsonfont.af;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.config.CrimsonFontParam;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.ScopeMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import com.crimsonwall.crimsonfont.inject.FontInjector;
import java.util.Locale;
import java.util.Map;
import org.zaproxy.addon.automation.AutomationData;
import org.zaproxy.addon.automation.AutomationEnvironment;
import org.zaproxy.addon.automation.AutomationJob;
import org.zaproxy.addon.automation.AutomationJobException;
import org.zaproxy.addon.automation.AutomationProgress;
import org.zaproxy.addon.automation.jobs.JobData;
import org.zaproxy.addon.automation.jobs.JobUtils;

/**
 * Automation Framework job that configures CrimsonFont before browsing/scans run.
 *
 * <p>Plan example:
 *
 * <pre>
 * - type: crimsonfont
 *   parameters:
 *     family: SansBullshitSans
 *     sourceUrl: builtin:sansbullshit
 *     sourceType: BUILTIN
 *     cspMode: RELAX
 *     revealHiddenText: false
 * </pre>
 */
public class CrimsonFontAutomationJob extends AutomationJob {

    /** The job type name in a plan. */
    public static final String JOB_NAME = "crimsonfont";

    private final ExtensionCrimsonFont extension;
    private final Parameters parameters = new Parameters();
    private final Data data;

    /** Creates the job. */
    public CrimsonFontAutomationJob(ExtensionCrimsonFont extension) {
        this.extension = extension;
        this.data = new Data(this, parameters);
    }

    @Override
    public AutomationJob newJob() throws AutomationJobException {
        return new CrimsonFontAutomationJob(extension);
    }

    @Override
    public String getTemplateDataMin() {
        return "- type: " + JOB_NAME + "\n"
                + "  parameters:\n"
                + "    enabled: true\n"
                + "    family: SansBullshitSans\n"
                + "    sourceUrl: builtin:sansbullshit\n";
    }

    @Override
    public String getTemplateDataMax() {
        return "- type: " + JOB_NAME + "\n"
                + "  name: \"\"\n"
                + "  parameters:\n"
                + "    enabled: true\n"
                + "    family: SansBullshitSans\n"
                + "    fallbackFamily: sans-serif\n"
                + "    sourceUrl: builtin:sansbullshit\n"
                + "    sourceType: BUILTIN\n"
                + "    cspMode: RELAX\n"
                + "    networkFontReplacement: true\n"
                + "    injectScript: true\n"
                + "    revealHiddenText: false\n"
                + "    resetTypography: false\n"
                + "    preserveIconFonts: false\n"
                + "    iconSelectors: \"\"\n"
                + "    skipAttachments: false\n"
                + "    scopeMode: ALL\n"
                + "    excludePatterns: \"\"\n"
                + "    fontWeight: \"400\"\n"
                + "    fontStyle: normal\n"
                + "    blockRemoteFontRequests: true\n"
                + "    securityAudit: false\n";
    }

    @Override
    public void verifyParameters(AutomationProgress progress) {
        Map<?, ?> jobData = getJobData();
        if (jobData == null) {
            return;
        }
        Object rawParameters = jobData.get("parameters");
        if (rawParameters instanceof Map<?, ?> map) {
            JobUtils.applyParamsToObject(map, parameters, getName(), null, progress);
        }
        validate(progress);
    }

    private void validate(AutomationProgress progress) {
        if (parameters.getFamily() != null && !FontInjector.isValidFamily(parameters.getFamily())) {
            progress.error("Invalid family: " + parameters.getFamily());
        }
        if (parameters.getFallbackFamily() != null
                && !FontInjector.isValidFallback(parameters.getFallbackFamily())) {
            progress.error("Invalid fallbackFamily: " + parameters.getFallbackFamily());
        }
        SourceType requestedType =
                parameters.getSourceType() == null
                        ? null
                        : parseEnum(SourceType.class, parameters.getSourceType());
        if (parameters.getSourceUrl() != null) {
            boolean valid =
                    requestedType == SourceType.LOCAL_FILE
                            ? FontInjector.isValidLocalFontPath(parameters.getSourceUrl())
                            : FontInjector.isValidSourceUrl(parameters.getSourceUrl());
            if (!valid) {
                progress.error("Invalid sourceUrl: " + parameters.getSourceUrl());
            }
        }
        if (parameters.getSourceType() != null
                && parseEnum(SourceType.class, parameters.getSourceType()) == null) {
            progress.error("Invalid sourceType: " + parameters.getSourceType());
        }
        if (parameters.getCspMode() != null
                && parseEnum(CspMode.class, parameters.getCspMode()) == null) {
            progress.error("Invalid cspMode: " + parameters.getCspMode());
        }
        if (parameters.getScopeMode() != null
                && parseEnum(ScopeMode.class, parameters.getScopeMode()) == null) {
            progress.error("Invalid scopeMode: " + parameters.getScopeMode());
        }
        if (parameters.getExcludePatterns() != null
                && !FontInjector.isValidExcludePatterns(parameters.getExcludePatterns())) {
            progress.error("Invalid excludePatterns");
        }
        if (parameters.getFontWeight() != null
                && !FontInjector.isValidWeight(parameters.getFontWeight())) {
            progress.error("Invalid fontWeight: " + parameters.getFontWeight());
        }
        if (parameters.getFontStyle() != null
                && !FontInjector.isValidStyle(parameters.getFontStyle())) {
            progress.error("Invalid fontStyle: " + parameters.getFontStyle());
        }
    }

    @Override
    public void applyParameters(AutomationProgress progress) {
        verifyParameters(progress);
    }

    @Override
    public void runJob(AutomationEnvironment env, AutomationProgress progress) {
        if (extension == null || extension.getParam() == null) {
            progress.error("Crimson Font extension is not loaded");
            return;
        }
        CrimsonFontParam param = extension.getParam();
        if (parameters.getEnabled() != null) {
            param.setEnabled(parameters.getEnabled());
        }
        if (parameters.getFamily() != null) {
            param.setFamily(parameters.getFamily());
        }
        if (parameters.getFallbackFamily() != null) {
            param.setFallbackFamily(parameters.getFallbackFamily());
        }
        if (parameters.getSourceType() != null) {
            SourceType type = parseEnum(SourceType.class, parameters.getSourceType());
            if (type != null) {
                param.setSourceType(type);
            }
        }
        if (parameters.getSourceUrl() != null) {
            param.setSourceUrl(parameters.getSourceUrl());
        } else if (parameters.getSourceType() != null) {
            SourceType type = parseEnum(SourceType.class, parameters.getSourceType());
            if (type == SourceType.BUILTIN) {
                param.setSourceUrl(com.crimsonwall.crimsonfont.config.CrimsonFontSettings.BUILTIN_SOURCE);
            } else if (type == SourceType.LOCAL) {
                param.setSourceUrl("");
            }
        }
        if (parameters.getCspMode() != null) {
            CspMode mode = parseEnum(CspMode.class, parameters.getCspMode());
            if (mode != null) {
                param.setCspMode(mode);
            }
        }
        if (parameters.getNetworkFontReplacement() != null) {
            param.setNetworkFontReplacement(parameters.getNetworkFontReplacement());
        }
        if (parameters.getInjectScript() != null) {
            param.setInjectScript(parameters.getInjectScript());
        }
        if (parameters.getRevealHiddenText() != null) {
            param.setRevealHiddenText(parameters.getRevealHiddenText());
        }
        if (parameters.getResetTypography() != null) {
            param.setResetTypography(parameters.getResetTypography());
        }
        if (parameters.getPreserveIconFonts() != null) {
            param.setPreserveIconFonts(parameters.getPreserveIconFonts());
        }
        if (parameters.getIconSelectors() != null) {
            param.setIconSelectors(parameters.getIconSelectors());
        }
        if (parameters.getSkipAttachments() != null) {
            param.setSkipAttachments(parameters.getSkipAttachments());
        }
        if (parameters.getScopeMode() != null) {
            ScopeMode scope = parseEnum(ScopeMode.class, parameters.getScopeMode());
            if (scope != null) {
                param.setScopeMode(scope);
            }
        }
        if (parameters.getExcludePatterns() != null) {
            param.setExcludePatterns(parameters.getExcludePatterns());
        }
        if (parameters.getFontWeight() != null) {
            param.setFontWeight(parameters.getFontWeight());
        }
        if (parameters.getFontStyle() != null) {
            param.setFontStyle(parameters.getFontStyle());
        }
        if (parameters.getBlockRemoteFontRequests() != null) {
            param.setBlockRemoteFontRequests(parameters.getBlockRemoteFontRequests());
        }
        if (parameters.getSecurityAudit() != null) {
            param.setSecurityAudit(parameters.getSecurityAudit());
        }
        extension.applyConfig();
        progress.info(
                "Crimson Font configured: family="
                        + param.getFamily()
                        + ", sourceType="
                        + param.getSourceType()
                        + ", cspMode="
                        + param.getCspMode()
                        + ", enabled="
                        + param.isEnabled());
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String raw) {
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public String getType() {
        return JOB_NAME;
    }

    @Override
    public Order getOrder() {
        return Order.CONFIGS;
    }

    @Override
    public Object getParamMethodObject() {
        return null;
    }

    @Override
    public String getParamMethodName() {
        return null;
    }

    @Override
    public String getSummary() {
        return "Crimson Font";
    }

    @Override
    public Data getData() {
        return data;
    }

    @Override
    public Parameters getParameters() {
        return parameters;
    }

    /** Job data. */
    public static class Data extends JobData {
        private final Parameters parameters;

        /** Creates the data. */
        public Data(AutomationJob job, Parameters parameters) {
            super(job);
            this.parameters = parameters;
        }

        /** Returns the parameters. */
        public Parameters getParameters() {
            return parameters;
        }
    }

    /** Job parameters; null means keep the current setting. */
    public static class Parameters extends AutomationData {
        private Boolean enabled;
        private String family;
        private String fallbackFamily;
        private String sourceUrl;
        private String sourceType;
        private String cspMode;
        private Boolean networkFontReplacement;
        private Boolean injectScript;
        private Boolean revealHiddenText;
        private Boolean resetTypography;
        private Boolean preserveIconFonts;
        private String iconSelectors;
        private Boolean skipAttachments;
        private String scopeMode;
        private String excludePatterns;
        private String fontWeight;
        private String fontStyle;
        private Boolean blockRemoteFontRequests;
        private Boolean securityAudit;

        public Boolean getEnabled() {
            return enabled;
        }

        public void setEnabled(Boolean enabled) {
            this.enabled = enabled;
        }

        public String getFamily() {
            return family;
        }

        public void setFamily(String family) {
            this.family = family;
        }

        public String getFallbackFamily() {
            return fallbackFamily;
        }

        public void setFallbackFamily(String fallbackFamily) {
            this.fallbackFamily = fallbackFamily;
        }

        public String getSourceUrl() {
            return sourceUrl;
        }

        public void setSourceUrl(String sourceUrl) {
            this.sourceUrl = sourceUrl;
        }

        public String getSourceType() {
            return sourceType;
        }

        public void setSourceType(String sourceType) {
            this.sourceType = sourceType;
        }

        public String getCspMode() {
            return cspMode;
        }

        public void setCspMode(String cspMode) {
            this.cspMode = cspMode;
        }

        public Boolean getNetworkFontReplacement() {
            return networkFontReplacement;
        }

        public void setNetworkFontReplacement(Boolean networkFontReplacement) {
            this.networkFontReplacement = networkFontReplacement;
        }

        public Boolean getInjectScript() {
            return injectScript;
        }

        public void setInjectScript(Boolean injectScript) {
            this.injectScript = injectScript;
        }

        public Boolean getRevealHiddenText() {
            return revealHiddenText;
        }

        public void setRevealHiddenText(Boolean revealHiddenText) {
            this.revealHiddenText = revealHiddenText;
        }

        public Boolean getResetTypography() {
            return resetTypography;
        }

        public void setResetTypography(Boolean resetTypography) {
            this.resetTypography = resetTypography;
        }

        public Boolean getPreserveIconFonts() {
            return preserveIconFonts;
        }

        public void setPreserveIconFonts(Boolean preserveIconFonts) {
            this.preserveIconFonts = preserveIconFonts;
        }

        public String getIconSelectors() {
            return iconSelectors;
        }

        public void setIconSelectors(String iconSelectors) {
            this.iconSelectors = iconSelectors;
        }

        public Boolean getSkipAttachments() {
            return skipAttachments;
        }

        public void setSkipAttachments(Boolean skipAttachments) {
            this.skipAttachments = skipAttachments;
        }

        public String getScopeMode() {
            return scopeMode;
        }

        public void setScopeMode(String scopeMode) {
            this.scopeMode = scopeMode;
        }

        public String getExcludePatterns() {
            return excludePatterns;
        }

        public void setExcludePatterns(String excludePatterns) {
            this.excludePatterns = excludePatterns;
        }

        public String getFontWeight() {
            return fontWeight;
        }

        public void setFontWeight(String fontWeight) {
            this.fontWeight = fontWeight;
        }

        public String getFontStyle() {
            return fontStyle;
        }

        public void setFontStyle(String fontStyle) {
            this.fontStyle = fontStyle;
        }

        public Boolean getBlockRemoteFontRequests() {
            return blockRemoteFontRequests;
        }

        public void setBlockRemoteFontRequests(Boolean blockRemoteFontRequests) {
            this.blockRemoteFontRequests = blockRemoteFontRequests;
        }

        public Boolean getSecurityAudit() {
            return securityAudit;
        }

        public void setSecurityAudit(Boolean securityAudit) {
            this.securityAudit = securityAudit;
        }
    }
}
