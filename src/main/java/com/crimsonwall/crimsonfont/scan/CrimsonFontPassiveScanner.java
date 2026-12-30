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
package com.crimsonwall.crimsonfont.scan;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.analyze.FontSecurityAnalyzer;
import com.crimsonwall.crimsonfont.analyze.FontSecurityAnalyzer.Finding;
import com.crimsonwall.crimsonfont.analyze.FontSecurityAnalyzer.Signal;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings;
import java.util.List;
import java.util.Locale;
import net.htmlparser.jericho.Source;
import org.parosproxy.paros.Constant;
import org.parosproxy.paros.control.Control;
import org.parosproxy.paros.network.HttpMessage;
import org.zaproxy.zap.extension.pscan.PluginPassiveScanner;

/**
 * Passive scan rule that raises alerts for static font-based attack indicators in HTML/XHTML/CSS
 * responses: hidden text CSS/invisible Unicode, unicode-range exfiltration oracles, local() font
 * probes, fingerprinting APIs, obfuscation indicators and risky/legacy font formats.
 */
public class CrimsonFontPassiveScanner extends PluginPassiveScanner {

    /** Unique plugin id for the CrimsonFont passive rule family. */
    public static final int PLUGIN_ID = 60400;

    private static final int MAX_BODY = 1_000_000;

    /** Required by ZAP add-on manifest reflection. */
    public CrimsonFontPassiveScanner() {}

    @Override
    public int getPluginId() {
        return PLUGIN_ID;
    }

    @Override
    public String getName() {
        return Constant.messages.getString("crimsonfont.pscan.name");
    }

    @Override
    public void scanHttpRequestSend(HttpMessage msg, int id) {
        // Response-side only.
    }

    @Override
    public void scanHttpResponseReceive(HttpMessage msg, int id, Source source) {
        if (msg == null || msg.getResponseHeader() == null || msg.getResponseBody() == null) {
            return;
        }
        if (extensionDisabled()) {
            return;
        }
        String contentType = msg.getResponseHeader().getHeader("Content-Type");
        String lower = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (!lower.contains("text/html")
                && !lower.contains("application/xhtml+xml")
                && !lower.contains("text/css")) {
            return;
        }
        String body = msg.getResponseBody().toString();
        if (body == null || body.isEmpty() || body.length() > MAX_BODY) {
            return;
        }
        List<Finding> findings = FontSecurityAnalyzer.analyze(body, contentType);
        for (Finding finding : findings) {
            raise(msg, finding);
        }
    }

    private static boolean extensionDisabled() {
        try {
            ExtensionCrimsonFont ext =
                    Control.getSingleton()
                            .getExtensionLoader()
                            .getExtension(ExtensionCrimsonFont.class);
            if (ext == null) {
                return false;
            }
            CrimsonFontSettings settings = ext.getSettings();
            return settings != null && !settings.enabled();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void raise(HttpMessage msg, Finding finding) {
        Signal signal = finding.signal();
        String name = Constant.messages.getString(signal.i18n("name"));
        String description = Constant.messages.getString(signal.i18n("desc"), finding.detail());
        String solution = Constant.messages.getString(signal.i18n("sol"));
        String reference = Constant.messages.getString(signal.i18n("ref"));
        newAlert()
                .setAlertRef(signal.alertRef())
                .setRisk(signal.risk())
                .setConfidence(signal.confidence())
                .setCweId(signal.cweId())
                .setName(name)
                .setDescription(description)
                .setSolution(solution)
                .setReference(reference)
                .setEvidence(truncate(finding.evidence(), 240))
                .setOtherInfo(finding.detail())
                .addTag("CWE-" + signal.cweId())
                .raise();
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return "";
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
