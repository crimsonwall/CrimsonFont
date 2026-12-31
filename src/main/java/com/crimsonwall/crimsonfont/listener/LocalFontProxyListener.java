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
import com.crimsonwall.crimsonfont.assets.FontAssetService.AssetResponse;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings;
import com.crimsonwall.crimsonfont.diagnostics.ModificationLog;
import java.util.Locale;
import net.sf.json.JSONArray;
import net.sf.json.JSONObject;
import org.apache.commons.httpclient.URI;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.parosproxy.paros.core.proxy.OverrideMessageProxyListener;
import org.parosproxy.paros.network.HttpMessage;

/**
 * Serves CrimsonFont's same-origin synthetic font/stylesheet/asset URLs without forwarding them to
 * the target and without recording them in ZAP history.
 */
public class LocalFontProxyListener implements OverrideMessageProxyListener {

    private static final Logger LOGGER = LogManager.getLogger(LocalFontProxyListener.class);

    private final ExtensionCrimsonFont extension;
    private final FontAssetService assets;

    /** Creates the listener. */
    public LocalFontProxyListener(ExtensionCrimsonFont extension, FontAssetService assets) {
        this.extension = extension;
        this.assets = assets;
    }

    @Override
    public int getArrangeableListenerOrder() {
        return 0;
    }

    @Override
    public boolean onHttpRequestSend(HttpMessage msg) {
        try {
            if (extension == null || assets == null) {
                return false;
            }
            CrimsonFontSettings settings = extension.getSettings();
            if (settings == null || !settings.enabled()) {
                return false;
            }
            URI uri = msg.getRequestHeader().getURI();
            String path = uri.getPath();
            if (path == null || !path.contains(FontAssetService.LOCAL_PREFIX)) {
                return false;
            }
            String method = msg.getRequestHeader().getMethod();
            if ("POST".equalsIgnoreCase(method) && path.endsWith("/__crimsonfont__/audit")) {
                if (!settings.securityAudit()) {
                    msg.setResponseHeader("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n");
                    msg.setResponseBody(new byte[0]);
                    return true;
                }
                handleAuditReport(msg);
                return true;
            }
            if (!"GET".equalsIgnoreCase(method)) {
                return false;
            }
            AssetResponse response = assets.serveCached(path, uri.getQuery(), settings);
            String header =
                    "HTTP/1.1 "
                            + response.statusCode()
                            + " "
                            + response.reason()
                            + "\r\nContent-Type: "
                            + response.contentType()
                            + "\r\nContent-Length: "
                            + response.body().length
                            + "\r\nCache-Control: no-store, no-cache, must-revalidate\r\n"
                            + "X-Content-Type-Options: nosniff\r\n"
                            + "Cross-Origin-Resource-Policy: same-origin\r\n"
                            + "\r\n";
            msg.setResponseHeader(header);
            msg.setResponseBody(response.body());
            return true;
        } catch (Exception e) {
            LOGGER.debug("Crimson Font could not serve local resource: {}", e.getMessage());
            return false;
        }
    }

    private void handleAuditReport(HttpMessage msg) {
        try {
            String raw = msg.getRequestBody() == null ? "" : msg.getRequestBody().toString();
            if (raw.length() > 200_000) {
                throw new IllegalArgumentException("audit report too large");
            }
            JSONObject report = JSONObject.fromObject(raw);
            String page = sanitizePage(report.optString("page", ""));
            // A page cannot report findings for another site.
            if (page.isEmpty() || !isSameHost(page, msg)) {
                page = pageFromHeaders(msg);
            }
            JSONArray findings = report.optJSONArray("findings");
            ModificationLog log = extension.getModificationLog();
            int recorded = 0;
            if (findings != null && log != null) {
                for (int i = 0; i < findings.size() && recorded < 25; i++) {
                    Object item = findings.get(i);
                    if (!(item instanceof JSONObject)) {
                        continue;
                    }
                    JSONObject finding = (JSONObject) item;
                    String type = sanitizeType(finding.optString("type", "finding"));
                    String detail = limit(finding.optString("detail", ""), 400);
                    String sample = limit(finding.optString("sample", ""), 160);
                    String reason = "audit-" + type;
                    String text = sample.isEmpty() ? detail : detail + " | sample: " + sample;
                    log.record(
                            ModificationLog.Outcome.FINDING,
                            reason,
                            page,
                            text,
                            0,
                            0);
                    recorded++;
                }
            }
            String response =
                    "HTTP/1.1 204 No Content\r\nContent-Length: 0\r\n"
                            + "Cache-Control: no-store\r\n\r\n";
            msg.setResponseHeader(response);
            msg.setResponseBody(new byte[0]);
        } catch (Exception e) {
            LOGGER.debug("Crimson Font could not process audit report: {}", e.getMessage());
            try {
                msg.setResponseHeader(
                        "HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n");
                msg.setResponseBody(new byte[0]);
            } catch (Exception ignored) {
                // Ignore malformed response setup; the proxy will handle the failed override.
            }
        }
    }

    private static boolean isSameHost(String page, HttpMessage msg) {
        try {
            String host = java.net.URI.create(page).getHost();
            return host != null && host.equalsIgnoreCase(msg.getRequestHeader().getURI().getHost());
        } catch (Exception e) {
            return false;
        }
    }

    private static String pageFromHeaders(HttpMessage msg) {
        String referer = msg.getRequestHeader().getHeader("Referer");
        if (referer != null && !referer.isBlank()) {
            return sanitizePage(referer);
        }
        try {
            URI uri = msg.getRequestHeader().getURI();
            String host = uri.getHost();
            if (host != null) {
                return (uri.getScheme() == null ? "https" : uri.getScheme())
                        + "://"
                        + host
                        + (uri.getPort() > 0 ? ":" + uri.getPort() : "")
                        + "/";
            }
        } catch (Exception ignored) {
            // Fall through.
        }
        return "<unknown page>";
    }

    private static String sanitizePage(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        int q = trimmed.indexOf('?');
        int h = trimmed.indexOf('#');
        int cut = trimmed.length();
        if (q >= 0) {
            cut = Math.min(cut, q);
        }
        if (h >= 0) {
            cut = Math.min(cut, h);
        }
        String sanitized = trimmed.substring(0, cut);
        return limit(sanitized, 500);
    }

    private static String sanitizeType(String raw) {
        String value = raw == null ? "finding" : raw.toLowerCase(Locale.ROOT);
        value = value.replaceAll("[^a-z0-9-]", "-");
        if (value.length() > 40) {
            value = value.substring(0, 40);
        }
        return value.isEmpty() ? "finding" : value;
    }

    private static String limit(String value, int max) {
        if (value == null) {
            return "";
        }
        String cleaned = value.replaceAll("[\\r\\n\\t]+", " ").trim();
        return cleaned.length() <= max ? cleaned : cleaned.substring(0, max);
    }

    @Override
    public boolean onHttpResponseReceived(HttpMessage msg) {
        return false;
    }
}
