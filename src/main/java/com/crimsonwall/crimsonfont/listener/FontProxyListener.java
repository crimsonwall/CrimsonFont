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
import com.crimsonwall.crimsonfont.assets.FontAssetService.Kind;
import com.crimsonwall.crimsonfont.assets.FontBinaryInspector;
import com.crimsonwall.crimsonfont.assets.FontAssetService.SourcePlan;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.ScopeMode;
import com.crimsonwall.crimsonfont.diagnostics.ModificationLog;
import com.crimsonwall.crimsonfont.inject.CspPolicy;
import com.crimsonwall.crimsonfont.inject.FontInjector;
import com.crimsonwall.crimsonfont.inject.FontInjector.Injection;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.parosproxy.paros.core.proxy.ProxyListener;
import org.parosproxy.paros.model.Model;
import org.parosproxy.paros.network.HttpBody;
import org.parosproxy.paros.network.HttpHeader;
import org.parosproxy.paros.network.HttpMessage;
import org.parosproxy.paros.network.HttpRequestHeader;

/**
 * Modifies browser-bound responses after ZAP has recorded the original in history.
 *
 * <p>This is a {@link ProxyListener} with an order after {@code ProxyListenerLog} (5000) and the
 * passive-scan wake-up (5001), so history, the Sites tree and passive scanning keep the real server
 * response while the browser receives the font-replaced page and local font assets.
 */
public class FontProxyListener implements ProxyListener {

    private static final Logger LOGGER = LogManager.getLogger(FontProxyListener.class);

    /** Runs after history capture (5000) and passive scan wake-up (5001). */
    public static final int LISTENER_ORDER = 6000;

    /** Upper bound for HTML bodies we decode and rewrite. */
    public static final int MAX_BODY_SIZE = 5_000_000;

    private static final String[] STALE_HEADERS = {
        "Digest",
        "Content-Digest",
        "Repr-Digest",
        "Content-MD5",
        "ETag",
        "Last-Modified",
        "Expires",
        "Age",
        "Accept-Ranges"
    };

    private static final String[] ENFORCING_CSP_HEADERS = {
        "Content-Security-Policy",
        "X-Content-Security-Policy",
        "X-WebKit-CSP",
        "WebKit-CSP"
    };

    private static final Pattern DOCUMENT_CHARSET =
            Pattern.compile(
                    "<META +[^>]+charset *= *['\"]?([^>'\";]+)['\"]? *[/]?>",
                    Pattern.CASE_INSENSITIVE);

    private static final Pattern XML_ENCODING =
            Pattern.compile(
                    "<\\?xml[^>]*\\bencoding\\s*=\\s*['\"]([^'\"]+)['\"]",
                    Pattern.CASE_INSENSITIVE);

    private static final Set<String> FONT_EXTENSIONS =
            Set.of("ttf", "otf", "woff", "woff2", "eot", "ttc");

    private static final Set<String> FONT_MIME_TYPES =
            Set.of(
                    "application/font-woff",
                    "application/x-font-woff",
                    "application/x-font-ttf",
                    "application/x-font-opentype",
                    "application/font-sfnt",
                    "application/vnd.ms-fontobject");

    private final ExtensionCrimsonFont extension;
    private final FontAssetService assets;

    /** Creates the listener. */
    public FontProxyListener(ExtensionCrimsonFont extension, FontAssetService assets) {
        this.extension = extension;
        this.assets = assets;
    }

    @Override
    public int getArrangeableListenerOrder() {
        return LISTENER_ORDER;
    }

    @Override
    public boolean onHttpRequestSend(HttpMessage msg) {
        try {
            CrimsonFontSettings settings = snapshot();
            if (settings == null || !settings.enabled()) {
                return true;
            }
            HttpRequestHeader header = msg.getRequestHeader();
            String method = header.getMethod();
            String uri = safeUri(msg);
            if (isExcluded(uri, settings.excludePatterns()) || !isInScope(settings, uri)) {
                return true;
            }
            if ("GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method)) {
                String accept = header.getHeader("Accept");
                if (accept != null
                        && (accept.toLowerCase(Locale.ROOT).contains("text/html")
                                || accept.toLowerCase(Locale.ROOT).contains("application/xhtml+xml"))) {
                    // Cached unmodified/old pages would otherwise be reused after a 304, which
                    // this listener never sees a body for.
                    header.setHeader("If-None-Match", null);
                    header.setHeader("If-Modified-Since", null);
                }
            }
        } catch (RuntimeException e) {
            LOGGER.debug("Crimson Font request handling failed: {}", e.getMessage());
        }
        return true;
    }

    @Override
    public boolean onHttpResponseReceive(HttpMessage msg) {
        if (msg == null) {
            return true;
        }
        try {
            handleResponse(msg);
        } catch (RuntimeException e) {
            LOGGER.warn("Crimson Font could not modify {}: {}", safeUri(msg), e.getMessage());
            LOGGER.debug("Crimson Font modification failure", e);
            log(ModificationLog.Outcome.ERROR, "exception", msg, e.getMessage(), 0, 0);
        }
        return true;
    }

    private void handleResponse(HttpMessage msg) {
        CrimsonFontSettings settings = snapshot();
        if (settings == null || !settings.enabled()) {
            return;
        }
        String uri = safeUri(msg);
        if (isExcluded(uri, settings.excludePatterns()) || !isInScope(settings, uri)) {
            return;
        }

        if (settings.networkFontReplacement() && isFontResponse(msg)) {
            replaceFontBinary(msg, settings);
            return;
        }

        var header = msg.getResponseHeader();
        if (!isHtml(header)) {
            return;
        }
        int status = header.getStatusCode();
        if (status == 204 || status == 206 || status == 304 || status < 200) {
            if (status == 304) {
                log(ModificationLog.Outcome.SKIPPED, "cache-304", msg, "Not modified response has no body", 0, 0);
            }
            return;
        }
        if (settings.skipAttachments() && isAttachment(header)) {
            log(ModificationLog.Outcome.SKIPPED, "attachment", msg, "Content-Disposition is attachment", 0, 0);
            return;
        }

        if (!isDocumentLoad(msg)) {
            return;
        }

        HttpBody body = msg.getResponseBody();
        if (body == null || body.length() == 0) {
            return;
        }
        int rawLength = body.length();
        if (rawLength > MAX_BODY_SIZE) {
            log(
                    ModificationLog.Outcome.SKIPPED,
                    "too-large",
                    msg,
                    "Body exceeds " + MAX_BODY_SIZE + " bytes",
                    rawLength,
                    rawLength);
            return;
        }

        String html = body.toString();
        if (html == null || html.isEmpty()) {
            return;
        }
        if (body.hasContentEncodingErrors()) {
            log(
                    ModificationLog.Outcome.SKIPPED,
                    "encoding",
                    msg,
                    "Body could not be decoded",
                    rawLength,
                    rawLength);
            return;
        }
        if (!isLosslessWrite(header, body, html)) {
            log(
                    ModificationLog.Outcome.SKIPPED,
                    "charset",
                    msg,
                    "Charset '" + body.getCharset() + "' would not round-trip losslessly",
                    rawLength,
                    rawLength);
            return;
        }

        // JSON with an HTML content type must stay valid JSON.
        if (looksLikeData(html)) {
            return;
        }

        SourcePlan plan = assets.plan(settings);
        // Load a remote font now, before the browser asks for it.
        assets.prefetchForPage(settings);
        Injection injection = FontInjector.buildInjection(settings, plan.effectiveUrl());
        if (injection.isEmpty()) {
            return;
        }

        Set<String> styleHashes = new LinkedHashSet<>();
        Set<String> scriptHashes = new LinkedHashSet<>();
        Set<String> styleOrigins = new LinkedHashSet<>();
        Set<String> fontOrigins = new LinkedHashSet<>();
        styleHashes.add(CspPolicy.sha256Source(injection.styleContent()));
        if (injection.hasScript()) {
            scriptHashes.add(CspPolicy.sha256Source(injection.scriptContent()));
        }
        String origin = CspPolicy.originFor(plan.effectiveUrl());
        if (plan.kind() == Kind.STYLESHEET) {
            if (origin != null) {
                styleOrigins.add(origin);
                fontOrigins.add(origin);
            }
        } else if (plan.kind() == Kind.BUILTIN
                || plan.kind() == Kind.FONT_FILE
                || plan.kind() == Kind.LOCAL_FILE) {
            if (origin != null) {
                fontOrigins.add(origin);
            }
        }

        CspMode cspMode = settings.cspMode();
        Function<String, String> metaTransform = null;
        if (cspMode == CspMode.RELAX) {
            metaTransform =
                    policy -> CspPolicy.relax(policy, styleHashes, scriptHashes, styleOrigins, fontOrigins);
        } else if (cspMode == CspMode.STRIP) {
            metaTransform = policy -> null;
        }

        String modified =
                FontInjector.applyToDocument(
                        html, injection.styleBlock(), injection.scriptBlock(), metaTransform);

        boolean cspHeaderChanged = false;
        if (cspMode == CspMode.RELAX) {
            cspHeaderChanged =
                    relaxCspHeaders(header, styleHashes, scriptHashes, styleOrigins, fontOrigins);
        } else if (cspMode == CspMode.STRIP) {
            cspHeaderChanged = stripCspHeaders(header);
        }

        if (modified.equals(html) && !cspHeaderChanged) {
            return;
        }

        if (!modified.equals(html)) {
            msg.setResponseBody(modified);
            header.setContentLength(msg.getResponseBody().length());
        }
        applyNoCacheHeaders(header);

        StringBuilder detail = new StringBuilder();
        detail.append("family=").append(settings.family());
        detail.append(", csp=").append(cspMode);
        detail.append(", source=").append(plan.kind());
        if (settings.revealHiddenText()) {
            detail.append(", reveal");
        }
        if (injection.hasScript()) {
            detail.append(", script");
        }
        log(
                ModificationLog.Outcome.MODIFIED,
                "html",
                msg,
                detail.toString(),
                html.length(),
                modified.length());
    }

    // Script requests load data or fragments. Only a document load gets the injection.
    private static boolean isDocumentLoad(HttpMessage msg) {
        String destination = msg.getRequestHeader().getHeader("Sec-Fetch-Dest");
        if (destination != null && "empty".equalsIgnoreCase(destination.trim())) {
            return false;
        }
        return !"XMLHttpRequest"
                .equalsIgnoreCase(msg.getRequestHeader().getHeader("X-Requested-With"));
    }

    static boolean looksLikeData(String body) {
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (!Character.isWhitespace(c) && c != '\uFEFF') {
                return c == '{' || c == '[';
            }
        }
        return false;
    }

    private void replaceFontBinary(HttpMessage msg, CrimsonFontSettings settings) {
        var header = msg.getResponseHeader();
        if (header.getStatusCode() != 200 && header.getStatusCode() != 203) {
            return;
        }
        String encoding = header.getHeader(HttpHeader.CONTENT_ENCODING);
        if (encoding != null
                && !encoding.isBlank()
                && !encoding.toLowerCase(Locale.ROOT).matches("(identity|gzip|deflate)(\\s*,\\s*(gzip|deflate|identity))*")) {
            // ZAP 2.17 only decodes gzip/deflate; replacing a br/zstd body would corrupt it.
            log(
                    ModificationLog.Outcome.SKIPPED,
                    "font-encoding",
                    msg,
                    "Unsupported Content-Encoding: " + encoding,
                    msg.getResponseBody().length(),
                    msg.getResponseBody().length());
            return;
        }
        if (settings.preserveIconFonts() && FontRequestFirewall.isIconFont(safeUri(msg))) {
            return;
        }
        byte[] fontBytes = assets.cachedFontBytes(settings);
        if (fontBytes == null || fontBytes.length == 0) {
            return;
        }
        HttpBody body = msg.getResponseBody();
        if (body == null || body.length() == 0) {
            return;
        }
        byte[] current = body.getContent();
        FontBinaryInspector.Result inspection = FontBinaryInspector.inspect(current);
        for (String finding : inspection.findings()) {
            log(
                    ModificationLog.Outcome.FINDING,
                    "font-binary",
                    msg,
                    finding,
                    current.length,
                    current.length);
        }
        if (Arrays.equals(current, fontBytes)) {
            return;
        }
        int before = current.length;
        HttpMessage.setContentEncodings(header, body);
        body.setContent(fontBytes);
        header.setHeader(HttpHeader.CONTENT_TYPE, contentMimeForFont(fontBytes, settings));
        header.setContentLength(body.length());
        applyNoCacheHeaders(header);
        log(
                ModificationLog.Outcome.MODIFIED,
                "font",
                msg,
                "Replaced font binary with " + settings.family(),
                before,
                body.length());
    }

    private String contentMimeForFont(byte[] bytes, CrimsonFontSettings settings) {
        SourcePlan plan = assets.plan(settings);
        return FontAssetService.effectiveFontContentType(bytes, "", plan.extension());
    }

    private static boolean relaxCspHeaders(
            HttpHeader header,
            Set<String> styleHashes,
            Set<String> scriptHashes,
            Set<String> styleOrigins,
            Set<String> fontOrigins) {
        boolean changed = false;
        for (String name : ENFORCING_CSP_HEADERS) {
            List<String> original = new ArrayList<>(header.getHeaderValues(name));
            if (original.isEmpty()) {
                continue;
            }
            List<String> relaxed = new ArrayList<>(original.size());
            for (String value : original) {
                relaxed.add(
                        CspPolicy.relax(value, styleHashes, scriptHashes, styleOrigins, fontOrigins));
            }
            if (!relaxed.equals(original)) {
                header.setHeader(name, null);
                for (String value : relaxed) {
                    header.addHeader(name, value);
                }
                changed = true;
            }
        }
        return changed;
    }

    private static boolean stripCspHeaders(HttpHeader header) {
        boolean changed = false;
        for (String name : ENFORCING_CSP_HEADERS) {
            if (!header.getHeaderValues(name).isEmpty()) {
                header.setHeader(name, null);
                changed = true;
            }
        }
        return changed;
    }

    private static void applyNoCacheHeaders(HttpHeader header) {
        for (String name : STALE_HEADERS) {
            header.setHeader(name, null);
        }
        header.setHeader(HttpHeader.CACHE_CONTROL, "no-store, no-cache, must-revalidate");
        header.setHeader("Pragma", "no-cache");
    }

    private CrimsonFontSettings snapshot() {
        return extension == null ? null : extension.getSettings();
    }

    private void log(
            ModificationLog.Outcome outcome,
            String reason,
            HttpMessage msg,
            String detail,
            int before,
            int after) {
        if (extension == null) {
            return;
        }
        ModificationLog log = extension.getModificationLog();
        if (log != null) {
            log.record(outcome, reason, safeUri(msg), detail, before, after);
        }
    }

    private static boolean isLosslessWrite(HttpHeader header, HttpBody body, String html) {
        try {
            byte[] received = body.getContent();
            String bodyCharset = body.getCharset();
            if (bodyCharset == null) {
                return false;
            }
            Charset bodyCs = Charset.forName(bodyCharset);
            byte[] decodedBytes = html.getBytes(bodyCs);
            if (!Arrays.equals(received, decodedBytes)) {
                return false;
            }
            Charset writeCs = writeCharset(header, html);
            return writeCs.equals(bodyCs) || Arrays.equals(decodedBytes, html.getBytes(writeCs));
        } catch (RuntimeException e) {
            LOGGER.debug("Crimson Font could not resolve a charset: {}", e.getMessage());
            return false;
        }
    }

    private static Charset writeCharset(HttpHeader header, String html) {
        String charset = header.getCharset();
        if (charset == null || charset.isEmpty()) {
            Matcher matcher = DOCUMENT_CHARSET.matcher(html);
            if (matcher.find()) {
                charset = matcher.group(1);
            }
        }
        if (charset == null || charset.isEmpty()) {
            Matcher xml = XML_ENCODING.matcher(html);
            if (xml.find()) {
                charset = xml.group(1);
            }
        }
        if (charset == null || charset.isEmpty()) {
            return StandardCharsets.UTF_8;
        }
        return Charset.forName(charset.trim());
    }

    /** Returns whether the response is a real HTML/XHTML document. */
    public static boolean isHtml(HttpHeader header) {
        String mediaType = mediaType(header);
        return "text/html".equals(mediaType) || "application/xhtml+xml".equals(mediaType);
    }

    private static String mediaType(HttpHeader header) {
        String contentType = header.getHeader(HttpHeader.CONTENT_TYPE);
        if (contentType == null) {
            return "";
        }
        int semi = contentType.indexOf(';');
        return (semi < 0 ? contentType : contentType.substring(0, semi))
                .trim()
                .toLowerCase(Locale.ROOT);
    }

    private static boolean isAttachment(HttpHeader header) {
        String disposition = header.getHeader("Content-Disposition");
        return disposition != null
                && disposition.toLowerCase(Locale.ROOT).contains("attachment");
    }

    /** Returns whether the response is a font file eligible for network replacement. */
    public static boolean isFontResponse(HttpMessage msg) {
        var header = msg.getResponseHeader();
        String mediaType = mediaType(header);
        if (mediaType.startsWith("font/") || FONT_MIME_TYPES.contains(mediaType)) {
            return true;
        }
        if (!mediaType.isEmpty()
                && !mediaType.equals("application/octet-stream")
                && !mediaType.equals("binary/octet-stream")) {
            return false;
        }
        String path = pathOf(msg);
        int dot = path.lastIndexOf('.');
        if (dot < 0) {
            return false;
        }
        String ext = path.substring(dot + 1).toLowerCase(Locale.ROOT);
        return FONT_EXTENSIONS.contains(ext);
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
                // Invalid patterns are rejected by the Options panel; ignore them at runtime.
            }
        }
        return false;
    }

    private boolean isInScope(CrimsonFontSettings settings, String uri) {
        if (settings.scopeMode() != ScopeMode.IN_SCOPE) {
            return true;
        }
        try {
            return Model.getSingleton().getSession().isInScope(uri);
        } catch (RuntimeException e) {
            return true;
        }
    }

    private static String pathOf(HttpMessage msg) {
        try {
            return msg.getRequestHeader().getURI().getPath();
        } catch (Exception e) {
            return "";
        }
    }

    /** Returns a sanitized URI (scheme://host[:port]/path, no query/fragment/userinfo). */
    public static String safeUri(HttpMessage msg) {
        try {
            var uri = msg.getRequestHeader().getURI();
            StringBuilder out = new StringBuilder();
            if (uri.getScheme() != null) {
                out.append(uri.getScheme().toLowerCase(Locale.ROOT)).append("://");
            }
            if (uri.getHost() != null) {
                out.append(uri.getHost());
            }
            if (uri.getPort() > 0) {
                out.append(':').append(uri.getPort());
            }
            if (uri.getPath() != null) {
                out.append(uri.getPath());
            }
            String value = out.toString();
            return value.isEmpty() ? "<unknown uri>" : value;
        } catch (Exception e) {
            return "<unknown uri>";
        }
    }
}
