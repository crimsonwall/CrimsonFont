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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.config.CrimsonFontParam;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.apache.commons.configuration.PropertiesConfiguration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.parosproxy.paros.Constant;
import org.parosproxy.paros.extension.ExtensionHook;
import org.parosproxy.paros.model.Model;
import org.zaproxy.addon.automation.AutomationProgress;
import org.zaproxy.zap.utils.I18N;

/** Tests for the Automation Framework job. */
class CrimsonFontAutomationJobTest {

    private ExtensionCrimsonFont extension;
    private CrimsonFontParam param;

    @BeforeAll
    static void initMessages() {
        Model.getSingleton();
        if (Constant.messages == null) {
            Constant.messages = new I18N(Locale.ENGLISH);
        }
    }

    @BeforeEach
    void setUp() {
        extension = new ExtensionCrimsonFont();
        extension.hook(new ExtensionHook(null, null));
        param = extension.getParam();
        param.load(new PropertiesConfiguration());
    }

    @Test
    void jobCanBeCopiedAndExposesTemplates() throws Exception {
        CrimsonFontAutomationJob job = new CrimsonFontAutomationJob(extension);
        assertEquals("crimsonfont", job.getType());
        assertNotNull(job.newJob());
        assertTrue(job.getTemplateDataMin().contains("type: crimsonfont"));
        assertTrue(job.getTemplateDataMax().contains("revealHiddenText"));
        assertEquals("Crimson Font", job.getSummary());
        assertEquals(CrimsonFontAutomationJob.JOB_NAME, job.getData().getType());
        assertEquals(job.getParameters(), job.getData().getParameters());
    }

    @Test
    void jobAppliesParametersToExtension() {
        CrimsonFontAutomationJob job = new CrimsonFontAutomationJob(extension);
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("enabled", false);
        parameters.put("family", "Roboto Mono");
        parameters.put("sourceUrl", "https://example.com/font.woff2");
        parameters.put("sourceType", "FONT_FILE");
        parameters.put("cspMode", "STRIP");
        parameters.put("revealHiddenText", true);
        parameters.put("networkFontReplacement", false);
        parameters.put("scopeMode", "IN_SCOPE");
        parameters.put("excludePatterns", "^https://private/");
        parameters.put("blockRemoteFontRequests", false);
        parameters.put("securityAudit", true);
        Map<String, Object> jobData = new LinkedHashMap<>();
        jobData.put("parameters", parameters);
        job.setJobData(jobData);
        AutomationProgress progress = new AutomationProgress();
        job.verifyParameters(progress);
        assertFalse(progress.hasErrors(), progress.getErrors().toString());
        job.runJob(null, progress);
        assertFalse(progress.hasErrors(), progress.getErrors().toString());

        assertEquals(false, param.isEnabled());
        assertEquals("Roboto Mono", param.getFamily());
        assertEquals("https://example.com/font.woff2", param.getSourceUrl());
        assertEquals(SourceType.FONT_FILE, param.getSourceType());
        assertEquals(CspMode.STRIP, param.getCspMode());
        assertTrue(param.isRevealHiddenText());
        assertFalse(param.isNetworkFontReplacement());
        assertEquals(
                com.crimsonwall.crimsonfont.config.CrimsonFontSettings.ScopeMode.IN_SCOPE,
                param.getScopeMode());
        assertEquals("^https://private/", param.getExcludePatterns());
        assertFalse(param.isBlockRemoteFontRequests());
        assertTrue(param.isSecurityAudit());
    }

    @Test
    void invalidParametersAreReported() {
        CrimsonFontAutomationJob job = new CrimsonFontAutomationJob(extension);
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("family", "bad}family");
        parameters.put("cspMode", "NOPE");
        parameters.put("excludePatterns", "(");
        Map<String, Object> jobData = new LinkedHashMap<>();
        jobData.put("parameters", parameters);
        job.setJobData(jobData);
        AutomationProgress progress = new AutomationProgress();
        job.verifyParameters(progress);
        assertTrue(progress.hasErrors());
    }
}
