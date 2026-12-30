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
package com.crimsonwall.crimsonfont.ui;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.config.CrimsonFontParam;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.parosproxy.paros.Constant;
import org.parosproxy.paros.network.HttpMessage;
import org.zaproxy.zap.view.popup.PopupMenuItemHttpMessageContainer;

/** Right-click action that excludes or re-includes the selected message's host. */
public class ExcludeSitePopupMenu extends PopupMenuItemHttpMessageContainer {

    private static final long serialVersionUID = 1L;
    private final transient ExtensionCrimsonFont extension;

    /** Creates the popup menu item. */
    public ExcludeSitePopupMenu(ExtensionCrimsonFont extension) {
        super(Constant.messages.getString("crimsonfont.popup.excludeSite"));
        this.extension = extension;
    }

    @Override
    protected boolean isButtonEnabledForSelectedHttpMessage(HttpMessage message) {
        CrimsonFontParam param = extension.getParam();
        HostPatterns patterns = hostPatterns(message);
        if (param == null || patterns == null) {
            return false;
        }
        boolean excluded = isExcluded(param, patterns);
        setText(
                Constant.messages.getString(
                        excluded ? "crimsonfont.popup.includeSite" : "crimsonfont.popup.excludeSite"));
        return true;
    }

    @Override
    protected void performAction(HttpMessage message) {
        CrimsonFontParam param = extension.getParam();
        HostPatterns patterns = hostPatterns(message);
        if (param == null || patterns == null) {
            return;
        }
        List<String> lines = new ArrayList<>();
        boolean removed = false;
        for (String line : param.getExcludePatterns().split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            if (patterns.variants().contains(trimmed)) {
                removed = true;
            } else {
                lines.add(trimmed);
            }
        }
        if (!removed) {
            lines.add(patterns.wildcard());
        }
        param.setExcludePatterns(String.join("\n", lines));
        extension.applyConfig();
    }

    private static boolean isExcluded(CrimsonFontParam param, HostPatterns patterns) {
        for (String line : param.getExcludePatterns().split("\\R")) {
            if (patterns.variants().contains(line.trim())) {
                return true;
            }
        }
        return false;
    }

    private static HostPatterns hostPatterns(HttpMessage message) {
        if (message == null) {
            return null;
        }
        String host;
        String scheme;
        try {
            host = message.getRequestHeader().getURI().getHost();
            scheme = message.getRequestHeader().getURI().getScheme();
        } catch (Exception e) {
            return null;
        }
        if (host == null || host.isEmpty()) {
            return null;
        }
        String quotedHost = Pattern.quote(host);
        String suffix = "(?::\\d+)?(?:/|$)";
        String wildcard = "^https?://" + quotedHost + suffix;
        String http = "^http://" + quotedHost + suffix;
        String https = "^https://" + quotedHost + suffix;
        Set<String> variants = new LinkedHashSet<>();
        variants.add(wildcard);
        variants.add(http);
        variants.add(https);
        if (scheme != null && !scheme.isEmpty() && !scheme.contains("?")) {
            variants.add("^" + Pattern.quote(scheme) + "://" + quotedHost + suffix);
        }
        return new HostPatterns(wildcard, variants);
    }

    private record HostPatterns(String wildcard, Set<String> variants) {}
}
