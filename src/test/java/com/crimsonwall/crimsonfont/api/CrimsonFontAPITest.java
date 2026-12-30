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
package com.crimsonwall.crimsonfont.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.config.CrimsonFontParam;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import com.crimsonwall.crimsonfont.diagnostics.ModificationLog;
import net.sf.json.JSONObject;
import org.apache.commons.configuration.PropertiesConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.parosproxy.paros.extension.ExtensionHook;
import org.zaproxy.zap.extension.api.ApiException;

/** Tests for the CrimsonFont API views and actions. */
class CrimsonFontAPITest {

    private ExtensionCrimsonFont extension;
    private CrimsonFontParam param;
    private CrimsonFontAPI api;

    @BeforeEach
    void setUp() {
        extension = new ExtensionCrimsonFont();
        extension.hook(new ExtensionHook(null, null));
        param = extension.getParam();
        param.load(new PropertiesConfiguration());
        api = new CrimsonFontAPI(extension);
    }

    @Test
    void exposesViewsAndActions() {
        assertEquals("crimsonfont", api.getPrefix());
        assertEquals(3, api.getApiViews().size());
        assertEquals(6, api.getApiActions().size());
        assertNotNull(api.getApiView("status"));
        assertNotNull(api.getApiAction("setOption"));
    }

    @Test
    void statusReflectsConfigurationAndCounters() throws Exception {
        param.setFamily("Roboto");
        extension.getModificationLog().record(
                ModificationLog.Outcome.MODIFIED, "html", "https://example.com/", "ok", 10, 20);
        JSONObject status = (JSONObject) api.handleApiView("status", new JSONObject()).toJSON();
        assertEquals("Roboto", status.getString("family"));
        assertEquals("RELAX", status.getString("cspMode"));
        assertEquals("1", status.getString("modified"));
        assertEquals("0", status.getString("skipped"));
    }

    @Test
    void setFontAndCspActionsUpdateConfiguration() throws Exception {
        JSONObject font = new JSONObject();
        font.put("family", "Roboto Mono");
        font.put("sourceUrl", "https://example.com/f.woff2");
        font.put("sourceType", "FONT_FILE");
        api.handleApiAction("setFont", font);
        assertEquals("Roboto Mono", param.getFamily());
        assertEquals("https://example.com/f.woff2", param.getSourceUrl());
        assertEquals(SourceType.FONT_FILE, param.getSourceType());

        JSONObject csp = new JSONObject();
        csp.put("mode", "strip");
        api.handleApiAction("setCspMode", csp);
        assertEquals(CspMode.STRIP, param.getCspMode());

        JSONObject enabled = new JSONObject();
        enabled.put("enabled", false);
        api.handleApiAction("setEnabled", enabled);
        assertFalse(param.isEnabled());
    }

    @Test
    void setOptionValidatesAndAppliesBooleansEnumsAndText() throws Exception {
        JSONObject option = new JSONObject();
        option.put("name", "revealHiddenText");
        option.put("value", "TRUE");
        api.handleApiAction("setOption", option);
        assertTrue(param.isRevealHiddenText());

        option.put("name", "scopeMode");
        option.put("value", "IN_SCOPE");
        api.handleApiAction("setOption", option);
        assertEquals(
                com.crimsonwall.crimsonfont.config.CrimsonFontSettings.ScopeMode.IN_SCOPE,
                param.getScopeMode());

        option.put("name", "excludePatterns");
        option.put("value", "^https://example\\.com/private");
        api.handleApiAction("setOption", option);
        assertEquals("^https://example\\.com/private", param.getExcludePatterns());

        option.put("name", "preserveIconFonts");
        option.put("value", "not-a-boolean");
        assertThrows(ApiException.class, () -> api.handleApiAction("setOption", option));

        option.put("name", "securityAudit");
        option.put("value", "true");
        api.handleApiAction("setOption", option);
        assertTrue(param.isSecurityAudit());
        option.put("name", "blockRemoteFontRequests");
        option.put("value", "false");
        api.handleApiAction("setOption", option);
        assertFalse(param.isBlockRemoteFontRequests());
    }

    @Test
    void setFontAndLogActionsValidateAndClear() throws Exception {
        JSONObject bad = new JSONObject();
        bad.put("family", "bad}family");
        assertThrows(ApiException.class, () -> api.handleApiAction("setFont", bad));

        extension.getModificationLog().record(
                ModificationLog.Outcome.SKIPPED, "charset", "https://x/", "skip", 1, 1);
        JSONObject logJson = (JSONObject) api.handleApiView("log", new JSONObject()).toJSON();
        assertEquals(1, logJson.getJSONArray("log").size());
        api.handleApiAction("clearLog", new JSONObject());
        assertTrue(extension.getModificationLog().entries().isEmpty());
        assertThrows(
                ApiException.class,
                () -> api.handleApiView("unknown", new JSONObject()));
        assertThrows(
                ApiException.class,
                () -> api.handleApiAction("unknown", new JSONObject()));
    }

    @Test
    void presetsAndSourceTestAreAvailable() throws Exception {
        JSONObject presets = (JSONObject) api.handleApiView("presets", new JSONObject()).toJSON();
        assertEquals(extension.getPresets().size(), presets.getJSONArray("presets").size());
        JSONObject source =
                (JSONObject) api.handleApiAction("testSource", new JSONObject()).toJSON();
        assertEquals("true", source.getString("ok"));
    }
}
