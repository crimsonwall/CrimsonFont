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
package com.crimsonwall.crimsonfont.listener;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.assets.FontAssetService;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.ScopeMode;
import com.crimsonwall.crimsonfont.diagnostics.ModificationLog;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.parosproxy.paros.core.proxy.OverrideMessageProxyListener;
import org.parosproxy.paros.model.Model;
import org.parosproxy.paros.network.HttpMessage;

/**
 * Blocks page-declared font requests before they are forwarded to the target or a third-party font
 * host. Depending on the configured source, it serves the chosen font bytes locally (preventing
 * third-party tracking/exfiltration and malicious font delivery) or returns an empty 204 so the
 * browser does not download the remote font. CrimsonFont's own synthetic assets are handled by
 * {@link LocalFontProxyListener} first.
 */
public class FontRequestFirewall implements OverrideMessageProxyListener {

    private static final Logger LOGGER = LogManager.getLogger(FontRequestFirewall.class);

    private static final Set<String> FONT_EXTENSIONS =
            Set.of("woff2", "woff", "ttf", "otf", "eot", "ttc");

    private final ExtensionCrimsonFont extension;
    private final FontAssetService assets;

    /** Creates the firewall. */
    public FontRequestFirewall(ExtensionCrimsonFont extension, FontAssetService assets) {
        this.extension = extension;
        this.assets = assets;
    }

    @Override
    public int getArrangeableListenerOrder() {
        return 10;
    }

    @Override
    public boolean onHttpRequestSend(HttpMessage msg) {
        try {
            if (extension == null || assets == null || msg == null) {
                return false;
            }
            CrimsonFontSettings settings = extension.getSettings();
            if (settings == null || !settings.enabled() || !settings.blockRemoteFontRequests()) {
                return false;
            }
            String path = msg.getRequestHeader().getURI().getPath();
            if (path == null || path.contains(FontAssetService.LOCAL_PREFIX)) {
                return false;
            }
            String uri = FontProxyListener.safeUri(msg);
            if (isExcluded(uri, settings.excludePatterns()) || !isInScope(settings, uri)) {
                return false;
            }
            if (!"GET".equalsIgnoreCase(msg.getRequestHeader().getMethod())
                    || !isFontRequest(msg)) {
                return false;
            }
            // Icon fonts carry the icons of the page. A replacement would break them.
            if (settings.preserveIconFonts() && isIconFont(uri)) {
                return false;
            }

            byte[] bytes = assets.cachedFontBytes(settings);
            boolean replaced = bytes != null && bytes.length > 0;
            String header;
            if (replaced) {
                String extension = assets.plan(settings).extension();
                String contentType =
                        FontAssetService.effectiveFontContentType(bytes, "", extension);
                header =
                        "HTTP/1.1 200 OK\r\nContent-Type: "
                                + contentType
                                + "\r\nContent-Length: "
                                + bytes.length
                                + "\r\nCache-Control: no-store, no-cache, must-revalidate\r\n"
                                + "X-Content-Type-Options: nosniff\r\n"
                                + "Access-Control-Allow-Origin: *\r\n"
                                + "Cross-Origin-Resource-Policy: cross-origin\r\n\r\n";
                msg.setResponseHeader(header);
                msg.setResponseBody(bytes);
            } else {
                header =
                        "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n"
                                + "Cache-Control: no-store, no-cache, must-revalidate\r\n"
                                + "X-Content-Type-Options: nosniff\r\n"
                                + "Access-Control-Allow-Origin: *\r\n"
                                + "Cross-Origin-Resource-Policy: cross-origin\r\n\r\n";
                msg.setResponseHeader(header);
                msg.setResponseBody(new byte[0]);
            }
            ModificationLog log = extension.getModificationLog();
            if (log != null) {
                log.record(
                        ModificationLog.Outcome.SKIPPED,
                        "font-request",
                        uri,
                        replaced
                                ? "Blocked remote font request and served local replacement"
                                : "Blocked remote font request (no replacement bytes available)",
                        0,
                        replaced ? bytes.length : 0);
            }
            return true;
        } catch (Exception e) {
            LOGGER.debug("Crimson Font font firewall error: {}", e.getMessage());
            return false;
        }
    }

    @Override
    public boolean onHttpResponseReceived(HttpMessage msg) {
        return false;
    }

    private static final Pattern ICON_FONT =
            Pattern.compile(
                    "font-?awesome|fa-(?:solid|regular|brands|light|duotone)|material-?(?:design)?-?(?:icons|symbols)"
                            + "|glyphicons|icomoon|ionicons|octicons|bootstrap-icons|feather|remixicon"
                            + "|boxicons|line-awesome|themify|codicon|[-_/]icons?[-_.]",
                    Pattern.CASE_INSENSITIVE);

    // The scheme and the host part of an absolute URL.
    private static final Pattern AUTHORITY =
            Pattern.compile("^[a-z][a-z0-9+.-]*://[^/?#]*", Pattern.CASE_INSENSITIVE);

    /** True when the URL path names a known icon font. The list is a heuristic. */
    static boolean isIconFont(String uri) {
        // A host name must not make a font an icon font.
        String path = AUTHORITY.matcher(uri == null ? "" : uri).replaceFirst("");
        int query = path.indexOf('?');
        return ICON_FONT.matcher(query < 0 ? path : path.substring(0, query)).find();
    }

    /** Returns whether the request looks like a font fetch. */
    public static boolean isFontRequest(HttpMessage msg) {
        if (msg == null) {
            return false;
        }
        var header = msg.getRequestHeader();
        String dest = header.getHeader("Sec-Fetch-Dest");
        if (dest != null && "font".equalsIgnoreCase(dest.trim())) {
            return true;
        }
        String accept = header.getHeader("Accept");
        if (accept != null) {
            String lower = accept.toLowerCase(Locale.ROOT);
            if (lower.contains("font/") || lower.contains("application/font")) {
                return true;
            }
        }
        String path;
        try {
            path = header.getURI().getPath();
        } catch (Exception e) {
            return false;
        }
        if (path == null) {
            return false;
        }
        int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot < slash || dot == path.length() - 1) {
            return false;
        }
        return FONT_EXTENSIONS.contains(path.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private static boolean isExcluded(String uri, String patterns) {
        if (patterns == null || patterns.isBlank()) {
            return false;
        }
        for (String line : patterns.split("\\R")) {
            String candidate = line.trim();
            if (candidate.isEmpty()) {
                continue;
            }
            try {
                if (Pattern.compile(candidate).matcher(uri).find()) {
                    return true;
                }
            } catch (RuntimeException e) {
                // Invalid patterns are rejected by the Options panel.
            }
        }
        return false;
    }

    private static boolean isInScope(CrimsonFontSettings settings, String uri) {
        if (settings.scopeMode() != ScopeMode.IN_SCOPE) {
            return true;
        }
        try {
            return Model.getSingleton().getSession().isInScope(uri);
        } catch (RuntimeException e) {
            return true;
        }
    }
}
