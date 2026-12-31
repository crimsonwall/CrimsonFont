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
package com.crimsonwall.crimsonfont.assets;

import javax.crypto.spec.SecretKeySpec;
import javax.crypto.Mac;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutionException;
import java.security.SecureRandom;
import java.security.GeneralSecurityException;
import java.net.UnknownHostException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.concurrent.Callable;
import java.net.InetAddress;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import com.crimsonwall.crimsonfont.inject.FontInjector;
import java.awt.GraphicsEnvironment;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Resolves the configured font into local same-origin URLs, fetches remote resources server-side,
 * serves synthetic font/stylesheet/asset responses, and can replace font binaries on the wire.
 *
 * <p>All browser-facing fonts are served from {@code /__crimsonfont__/...} on the page's own origin.
 * The synthetic endpoints are handled by {@link com.crimsonwall.crimsonfont.listener.LocalFontProxyListener}
 * before any network request, so no external CDN sees the user's browser traffic.
 */
public final class FontAssetService {

    /** Path prefix of synthetic same-origin resources. */
    public static final String LOCAL_PREFIX = "/__crimsonfont__/";

    private static final String BUILTIN_RESOURCE =
            "/com/crimsonwall/crimsonfont/resources/SansBullshitSans.ttf";

    private static final int CACHE_ENTRIES = 64;
    private static final int MAX_REMOTE_BYTES = 5_000_000;

    private static final Set<String> FONT_EXTENSIONS =
            Set.of("ttf", "otf", "woff", "woff2", "svg", "eot", "ttc");

    private static final Pattern IMPORT_STRING =
            Pattern.compile("@import\\s+(['\"])([^'\"]+)\\1", Pattern.CASE_INSENSITIVE);

    private static final Pattern CSS_FONT_FAMILY =
            Pattern.compile("font-family\\s*:\\s*['\"]?([^;'\"}]+)", Pattern.CASE_INSENSITIVE);

    private static final long FAILURE_TTL_MS = 30_000;
    private static final long FIRST_WAIT_MS = 250;
    // The largest number of different asset hosts in one stylesheet.
    static final int MAX_CSS_HOSTS = 16;
    // The largest number of files that one prefetch of a stylesheet loads.
    private static final int MAX_PREFETCH = 32;
    // Replaces a URL that is over the host limit. The browser loads nothing for it.
    private static final String BLOCKED_URL = "about:invalid";

    private static final Pattern LOCAL_REFERENCE =
            Pattern.compile(
                    Pattern.quote(LOCAL_PREFIX)
                            + "(asset|style)[.a-z0-9]*\\?u=([A-Za-z0-9_-]+)");

    private final RemoteFetcher fetcher;

    /** Failed fetches, so that a dead host is not asked for each request. */
    private final Map<String, Failure> failures = new ConcurrentHashMap<>();

    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();

    /** Stylesheets that a full prefetch loaded. A page does not prefetch them again. */
    private final Set<String> prefetched = ConcurrentHashMap.newKeySet();

    /** Runs in each CSS rewrite. A test uses it to find the thread of the rewrite. */
    volatile Runnable rewriteObserver = () -> {};

    private final ExecutorService background =
            new ThreadPoolExecutor(
                    2,
                    2,
                    30,
                    TimeUnit.SECONDS,
                    new LinkedBlockingQueue<>(128),
                    r -> {
                        Thread thread = new Thread(r, "CrimsonFont-fetch");
                        thread.setDaemon(true);
                        return thread;
                    },
                    new ThreadPoolExecutor.DiscardPolicy() {
                        @Override
                        public void rejectedExecution(Runnable r, ThreadPoolExecutor e) {
                            // A later request tries again.
                            inFlight.clear();
                        }
                    });

    private final byte[] tokenKey = randomKey();

    private record Failure(FetchResult result, long until) {}
    private final Map<String, FetchResult> fetchCache =
            Collections.synchronizedMap(
                    new LinkedHashMap<>(16, 0.75f, true) {
                        private static final long serialVersionUID = 1L;

                        @Override
                        protected boolean removeEldestEntry(Map.Entry<String, FetchResult> eldest) {
                            return size() > CACHE_ENTRIES;
                        }
                    });

    private final Map<String, String> cssCache = new ConcurrentHashMap<>();
    private final Set<String> allowedAssets = ConcurrentHashMap.newKeySet();
    private final Set<String> allowedStylesheets = ConcurrentHashMap.newKeySet();
    private volatile byte[] builtinFont;

    /** Source kind after resolution. */
    public enum Kind {
        LOCAL,
        LOCAL_FILE,
        BUILTIN,
        FONT_FILE,
        STYLESHEET
    }

    /**
     * Resolved source plan.
     *
     * @param kind source kind
     * @param originalUrl configured remote URL, or empty
     * @param effectiveUrl URL to place in the generated CSS, or empty for a local font
     * @param extension lower-case font extension, or empty
     */
    public record SourcePlan(Kind kind, String originalUrl, String effectiveUrl, String extension) {}

    /**
     * Synthetic HTTP response.
     *
     * @param statusCode HTTP status
     * @param reason reason phrase
     * @param contentType Content-Type header
     * @param body response bytes
     */
    public record AssetResponse(int statusCode, String reason, String contentType, byte[] body) {
        public AssetResponse {
            body = body == null ? new byte[0] : body.clone();
        }

        @Override
        public byte[] body() {
            return body.clone();
        }
    }

    /**
     * Result of testing a configured font source.
     *
     * @param ok whether the source looks usable
     * @param httpStatus HTTP status (0 for local/built-in)
     * @param contentType response content type
     * @param cors Access-Control-Allow-Origin value, or empty
     * @param size size in bytes
     * @param detectedFamily font-family detected in a stylesheet, or empty
     * @param message human-readable status
     */
    public record SourceProbe(
            boolean ok,
            int httpStatus,
            String contentType,
            String cors,
            long size,
            String detectedFamily,
            String message) {}

    /** Creates the service with the given fetcher. */
    public FontAssetService(RemoteFetcher fetcher) {
        this.fetcher = fetcher == null ? url -> FetchResult.failure("no fetcher") : fetcher;
    }

    /** Resolves the configured settings into a browser-facing source plan. */
    public SourcePlan plan(CrimsonFontSettings settings) {
        String raw = settings.sourceUrl() == null ? "" : settings.sourceUrl().trim();
        SourceType type = settings.sourceType() == null ? SourceType.AUTO : settings.sourceType();

        if (type == SourceType.LOCAL || raw.isEmpty()) {
            return new SourcePlan(Kind.LOCAL, "", "", "");
        }
        if (type == SourceType.LOCAL_FILE) {
            String ext = fileExtension(raw);
            String effective =
                    LOCAL_PREFIX
                            + "local"
                            + (ext.isEmpty() ? "" : "." + ext)
                            + "?l="
                            + pathToken(raw);
            return new SourcePlan(Kind.LOCAL_FILE, raw, effective, ext);
        }
        if (type == SourceType.BUILTIN || FontInjector.isBuiltinSource(raw)) {
            return new SourcePlan(
                    Kind.BUILTIN,
                    CrimsonFontSettings.BUILTIN_SOURCE,
                    LOCAL_PREFIX + "font.ttf?b=sansbullshit",
                    "ttf");
        }
        if (!FontInjector.isValidSourceUrl(raw)) {
            return new SourcePlan(Kind.LOCAL, "", "", "");
        }
        boolean stylesheet =
                type == SourceType.STYLESHEET
                        || (type == SourceType.AUTO && FontInjector.isStylesheet(raw));
        if (stylesheet) {
            return new SourcePlan(
                    Kind.STYLESHEET,
                    raw,
                    LOCAL_PREFIX + "style.css?u=" + encodeUrl(raw),
                    "");
        }
        String ext = fontExtensionOf(raw);
        String effective =
                LOCAL_PREFIX
                        + "font"
                        + (ext.isEmpty() ? "" : "." + ext)
                        + "?u="
                        + encodeUrl(raw);
        return new SourcePlan(Kind.FONT_FILE, raw, effective, ext);
    }

    /** Returns the URL that should be used in generated CSS for the configured source. */
    public String effectiveSourceUrl(CrimsonFontSettings settings) {
        return plan(settings).effectiveUrl();
    }

    /**
     * Returns the chosen font bytes for network-level font replacement, or {@code null} when the
     * source is a local installed font, a stylesheet, or could not be fetched.
     */
    public byte[] fontBytes(CrimsonFontSettings settings) {
        return fontBytes(settings, true);
    }

    /**
     * Like {@link #fontBytes} but never waits for the network. ZAP holds a global lock while a
     * proxy listener runs. A missing remote font is fetched in the background.
     */
    public byte[] cachedFontBytes(CrimsonFontSettings settings) {
        return fontBytes(settings, false);
    }

    /**
     * Starts the background fetch of the configured remote source and its fonts. It does not wait.
     * Call it at start and after a settings change.
     */
    public void prefetch(CrimsonFontSettings settings) {
        SourcePlan plan = plan(settings);
        String url = plan.originalUrl();
        if (plan.kind() == Kind.FONT_FILE) {
            if (cachedResult(url) == null) {
                submit(url, () -> download(url));
            }
        } else if (plan.kind() == Kind.STYLESHEET) {
            submit("prefetch:" + url, () -> prefetchStylesheet(url));
        }
    }

    /**
     * Loads the configured remote source before the browser asks for it. Each page calls this
     * method. It does not load the fonts of a stylesheet again after one full prefetch. A large
     * stylesheet does not fit in the cache, so each page would download its fonts again.
     */
    public void prefetchForPage(CrimsonFontSettings settings) {
        SourcePlan plan = plan(settings);
        String url = plan.originalUrl();
        if (plan.kind() == Kind.STYLESHEET && (prefetched.contains(url) || hasRecentFailure(url))) {
            return;
        }
        prefetch(settings);
    }

    // Returns whether the stylesheet failed a short time ago. Then no new request is necessary.
    private boolean hasRecentFailure(String url) {
        if (cssCache.containsKey(url)) {
            return false;
        }
        FetchResult known = cachedResult(url);
        return known != null && !known.isUsable();
    }

    // Loads the stylesheet, its imports and its font files. This runs in a background thread.
    private Void prefetchStylesheet(String url) {
        Deque<String> sheets = new ArrayDeque<>();
        Set<String> seen = new HashSet<>();
        sheets.add(url);
        int loaded = 0;
        while (!sheets.isEmpty() && loaded < MAX_PREFETCH) {
            String sheet = sheets.remove();
            // Do not ask a host again during the failure time.
            if (!seen.add(sheet) || hasRecentFailure(sheet)) {
                continue;
            }
            loaded++;
            String css = stylesheet(sheet, true);
            Matcher matcher = LOCAL_REFERENCE.matcher(css == null ? "" : css);
            while (matcher.find() && loaded < MAX_PREFETCH) {
                String target = decodeUrl(matcher.group(2));
                if (target == null) {
                    continue;
                }
                if ("style".equals(matcher.group(1))) {
                    sheets.add(target);
                } else if (FONT_EXTENSIONS.contains(extensionFromUrl(target))
                        && cachedResult(target) == null) {
                    loaded++;
                    download(target);
                }
            }
        }
        if (cssCache.containsKey(url)) {
            prefetched.add(url);
        }
        return null;
    }

    /** Stops the background threads. */
    public void close() {
        background.shutdownNow();
    }

    private byte[] fontBytes(CrimsonFontSettings settings, boolean wait) {
        SourcePlan plan = plan(settings);
        if (plan.kind() == Kind.BUILTIN) {
            byte[] bytes = builtinFontBytes();
            return bytes.length == 0 ? null : bytes;
        }
        if (plan.kind() == Kind.LOCAL_FILE) {
            return readLocalFont(plan.originalUrl());
        }
        if (plan.kind() == Kind.FONT_FILE) {
            FetchResult result = fetch(plan.originalUrl(), wait);
            return result != null && result.isUsable() ? result.body() : null;
        }
        return null;
    }

    /** Tests a source and reports what a user needs to know: status, type, CORS, size, family. */
    public SourceProbe testSource(CrimsonFontSettings settings) {
        SourcePlan plan = plan(settings);
        switch (plan.kind()) {
            case LOCAL:
                return probeLocal(settings);
            case LOCAL_FILE: {
                String path = plan.originalUrl();
                if (!FontInjector.isReadableLocalFontFile(path)) {
                    return new SourceProbe(
                            false,
                            0,
                            "",
                            "",
                            0,
                            settings.family(),
                            "Local font file is missing or unreadable: " + path);
                }
                byte[] bytes = readLocalFont(path);
                if (bytes == null) {
                    return new SourceProbe(
                            false,
                            0,
                            "",
                            "",
                            0,
                            settings.family(),
                            "Could not read local font file or it is too large: " + path);
                }
                String type =
                        effectiveFontContentType(bytes, "", plan.extension());
                return new SourceProbe(
                        true,
                        0,
                        type,
                        "",
                        bytes.length,
                        settings.family(),
                        "Local font file loaded"
                                + (plan.extension().isEmpty() ? "" : " (" + plan.extension() + ")"));
            }
            case BUILTIN: {
                byte[] bytes = builtinFontBytes();
                if (bytes.length == 0) {
                    return new SourceProbe(
                            false, 0, "", "", 0, settings.family(), "Bundled font resource is missing");
                }
                return new SourceProbe(
                        true,
                        0,
                        "font/ttf",
                        "",
                        bytes.length,
                        settings.family(),
                        "Bundled Sans Bullshit Sans (" + bytes.length + " bytes)");
            }
            case STYLESHEET: {
                FetchResult result = fetchRemote(plan.originalUrl());
                if (!result.isUsable()) {
                    return new SourceProbe(
                            false,
                            result.statusCode(),
                            result.mediaType(),
                            "",
                            result.body().length,
                            "",
                            describeFailure(result));
                }
                String css = new String(result.body(), StandardCharsets.UTF_8);
                String family = firstFamily(css);
                String cors = nullToEmpty(result.header("Access-Control-Allow-Origin"));
                boolean cssType =
                        result.mediaType().contains("css") || css.contains("@font-face") || css.contains("@import");
                return new SourceProbe(
                        cssType,
                        result.statusCode(),
                        result.mediaType(),
                        cors,
                        result.body().length,
                        family,
                        cssType
                                ? "Stylesheet loaded"
                                        + (family.isEmpty() ? "" : ", font-family: " + family)
                                : "URL did not return CSS");
            }
            case FONT_FILE:
            default: {
                FetchResult result = fetchRemote(plan.originalUrl());
                if (!result.isUsable()) {
                    return new SourceProbe(
                            false,
                            result.statusCode(),
                            result.mediaType(),
                            "",
                            result.body().length,
                            settings.family(),
                            describeFailure(result));
                }
                String contentType = effectiveFontContentType(result.body(), result.mediaType(), plan.extension());
                String cors = nullToEmpty(result.header("Access-Control-Allow-Origin"));
                String format = FontInjector.fontFormat(plan.originalUrl());
                String message =
                        "Font file loaded"
                                + (plan.extension().isEmpty() ? "" : " (" + plan.extension() + ")")
                                + (format == null ? "" : ", format " + format);
                return new SourceProbe(
                        true,
                        result.statusCode(),
                        contentType,
                        cors,
                        result.body().length,
                        settings.family(),
                        message);
            }
        }
    }

    private SourceProbe probeLocal(CrimsonFontSettings settings) {
        String family = settings.family();
        boolean available = true;
        String note;
        try {
            String first = firstFamilyName(family);
            String[] names =
                    GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
            available = false;
            for (String name : names) {
                if (name.equalsIgnoreCase(first)) {
                    available = true;
                    break;
                }
            }
            note =
                    available
                            ? "Installed font family found: " + first
                            : "Font family '" + first + "' was not found among installed fonts; the browser will use its fallback";
        } catch (RuntimeException e) {
            note = "Could not inspect installed fonts: " + e.getMessage();
        }
        return new SourceProbe(available, 0, "", "", 0, family, note);
    }

    private static String describeFailure(FetchResult result) {
        if (!result.error().isEmpty()) {
            return "Fetch failed: " + result.error();
        }
        return "HTTP " + result.statusCode()
                + (result.mediaType().isEmpty() ? "" : " (" + result.mediaType() + ")");
    }

    /** Serves a synthetic local font/stylesheet/asset request. */
    public AssetResponse serveSynthetic(
            String path, String query, CrimsonFontSettings settings) {
        return serve(path, query, settings, true);
    }

    /** Like {@link #serveSynthetic} but answers 503 instead of a wait for the network. */
    public AssetResponse serveCached(String path, String query, CrimsonFontSettings settings) {
        return serve(path, query, settings, false);
    }

    private AssetResponse serve(
            String path, String query, CrimsonFontSettings settings, boolean wait) {
        String prefix = LOCAL_PREFIX;
        String normalized = path == null ? "" : path;
        int idx = normalized.indexOf(prefix);
        if (idx < 0) {
            return error(404, "Not Found", "Not a Crimson Font resource");
        }
        String name = normalized.substring(idx + prefix.length());
        if (name.startsWith("/")) {
            name = name.substring(1);
        }
        Map<String, String> params = parseQuery(query);
        SourcePlan current = settings == null ? null : plan(settings);

        if (name.startsWith("local")) {
            String requestedPath = settings == null ? null : settings.sourceUrl();
            if (requestedPath == null
                    || settings.sourceType() != SourceType.LOCAL_FILE
                    || !pathToken(requestedPath).equals(params.get("l"))) {
                return error(404, "Not Found", "Local font path was not configured");
            }
            byte[] bytes = readLocalFont(requestedPath);
            if (bytes == null) {
                return error(404, "Not Found", "Local font file is missing or unreadable");
            }
            String contentType =
                    effectiveFontContentType(bytes, "", extensionFromPath(path));
            return new AssetResponse(200, "OK", contentType, bytes);
        }

        if (name.startsWith("font")) {
            String builtin = params.get("b");
            if ("sansbullshit".equalsIgnoreCase(builtin)) {
                byte[] bytes = builtinFontBytes();
                if (bytes.length == 0) {
                    return error(500, "Internal Server Error", "Bundled font is missing");
                }
                return new AssetResponse(200, "OK", "font/ttf", bytes);
            }
            String url = decodeUrl(params.get("u"));
            if (!isFetchableUrl(url)) {
                return error(404, "Not Found", "Invalid font URL");
            }
            boolean allowedBySettings =
                    current != null
                            && current.kind() == Kind.FONT_FILE
                            && url.equals(current.originalUrl());
            if (!allowedBySettings && !allowedAssets.contains(url)) {
                return error(404, "Not Found", "Font URL was not requested by Crimson Font");
            }
            FetchResult result = fetch(url, wait);
            if (result == null) {
                return pending();
            }
            if (!result.isUsable()) {
                return error(502, "Bad Gateway", describeFailure(result));
            }
            String ext = extensionFromPath(path);
            String contentType = effectiveFontContentType(result.body(), result.mediaType(), ext);
            return new AssetResponse(200, "OK", contentType, result.body());
        }

        if (name.equals("style.css") || (name.startsWith("style") && name.endsWith(".css"))) {
            String url = decodeUrl(params.get("u"));
            if (!isFetchableUrl(url)) {
                return error(404, "Not Found", "Invalid stylesheet URL");
            }
            boolean allowedBySettings =
                    current != null
                            && current.kind() == Kind.STYLESHEET
                            && url.equals(current.originalUrl());
            if (!allowedBySettings && !allowedStylesheets.contains(url)) {
                return error(404, "Not Found", "Stylesheet URL was not requested by Crimson Font");
            }
            String css = stylesheet(url, wait);
            if (css == null) {
                if (!wait && !failures.containsKey(url)) {
                    return pending();
                }
                return error(502, "Bad Gateway", "Could not fetch stylesheet");
            }
            return new AssetResponse(
                    200, "OK", "text/css; charset=utf-8", css.getBytes(StandardCharsets.UTF_8));
        }

        if (name.startsWith("asset")) {
            String url = decodeUrl(params.get("u"));
            if (!isFetchableUrl(url) || !allowedAssets.contains(url)) {
                return error(404, "Not Found", "Asset URL was not registered by Crimson Font");
            }
            FetchResult result = fetch(url, wait);
            if (result == null) {
                return pending();
            }
            if (!result.isUsable()) {
                return error(502, "Bad Gateway", describeFailure(result));
            }
            String contentType = result.mediaType();
            if (contentType.isEmpty()) {
                contentType = contentTypeForExtension(extensionFromPath(path));
            }
            return new AssetResponse(200, "OK", contentType, result.body());
        }

        return error(404, "Not Found", "Unknown Crimson Font resource");
    }

    private static AssetResponse pending() {
        return error(503, "Service Unavailable", "The font is still loading. Reload the page.");
    }

    // The page must not learn the local path. This token stands for it.
    private String pathToken(String path) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(tokenKey, "HmacSHA256"));
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString(mac.doFinal(path.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] randomKey() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        return key;
    }

    private static AssetResponse error(int status, String reason, String message) {
        return new AssetResponse(
                status,
                reason,
                "text/plain; charset=utf-8",
                message.getBytes(StandardCharsets.UTF_8));
    }

    /** Returns the CSS for a remote stylesheet, rewriting asset URLs to local synthetic URLs. */
    public String stylesheet(String url) {
        return stylesheet(url, true);
    }

    // The rewrite resolves host names. Without a wait it must run in a background thread.
    private String stylesheet(String url, boolean wait) {
        String cached = cssCache.get(url);
        if (cached != null) {
            return cached;
        }
        if (wait) {
            return loadStylesheet(url);
        }
        Failure failure = failures.get(url);
        if (failure != null && failure.until() > System.currentTimeMillis()) {
            return null;
        }
        return awaitBriefly(submit("css:" + url, () -> loadStylesheet(url)));
    }

    private String loadStylesheet(String url) {
        FetchResult result = fetch(url, true);
        if (result == null || !result.isUsable()) {
            return null;
        }
        String css = new String(result.body(), StandardCharsets.UTF_8);
        String rewritten = rewriteCss(css, url);
        cssCache.put(url, rewritten);
        return rewritten;
    }

    /** Rewrites URL references in a stylesheet to synthetic local endpoints. */
    public String rewriteCss(String css, String baseUrl) {
        if (css == null || css.isEmpty()) {
            return css;
        }
        rewriteObserver.run();
        // Holds the answer for each asset host. It also limits the number of name lookups.
        Map<String, Boolean> hosts = new HashMap<>();
        String afterUrl = rewriteUrlFunctions(css, baseUrl, hosts);
        Matcher imp = IMPORT_STRING.matcher(afterUrl);
        StringBuffer out2 = new StringBuffer(afterUrl.length() + 64);
        while (imp.find()) {
            String rawUrl = imp.group(2).trim();
            String resolved = resolveUrl(baseUrl, rawUrl);
            String replacement = imp.group(0);
            if (resolved != null && isFetchableUrl(resolved) && isOverHostLimit(resolved, hosts)) {
                replacement = "@import url(\"" + BLOCKED_URL + "\")";
            } else if (resolved != null
                    && isFetchableUrl(resolved)
                    && isAllowedHost(resolved, baseUrl, hosts)) {
                allowedStylesheets.add(resolved);
                replacement =
                        "@import url(\""
                                + LOCAL_PREFIX
                                + "style.css?u="
                                + encodeUrl(resolved)
                                + "\")";
            }
            imp.appendReplacement(out2, Matcher.quoteReplacement(replacement));
        }
        imp.appendTail(out2);
        return out2.toString();
    }

    /**
     * Rewrites each {@code url()} value. The run time is linear. A pattern search can take minutes
     * when a value has many spaces and no closing bracket.
     */
    private String rewriteUrlFunctions(String css, String baseUrl, Map<String, Boolean> hosts) {
        int n = css.length();
        StringBuilder out = new StringBuilder(n + 128);
        int copied = 0;
        // The index of the next quote or closing bracket. It is kept to prevent a second scan.
        int stop = -1;
        int from = 0;
        for (int start = indexOfUrl(css, from); start >= 0; start = indexOfUrl(css, from)) {
            from = start + 1;
            int value = skipCssSpace(css, start + 4);
            if (value >= n) {
                break;
            }
            char quote = css.charAt(value);
            boolean quoted = quote == '\'' || quote == '"';
            int first = quoted ? value + 1 : value;
            if (stop < first) {
                stop = first;
                while (stop < n && "'\")".indexOf(css.charAt(stop)) < 0) {
                    stop++;
                }
            }
            if (stop >= n) {
                continue;
            }
            int close = stop;
            if (quoted) {
                if (stop == first || css.charAt(stop) != quote) {
                    continue;
                }
                close = skipCssSpace(css, stop + 1);
            }
            if (close >= n || css.charAt(close) != ')') {
                continue;
            }
            String synthetic = localAssetUrl(css.substring(first, stop).trim(), baseUrl, hosts);
            if (synthetic != null) {
                out.append(css, copied, start).append("url(\"").append(synthetic).append("\")");
                copied = close + 1;
            }
            from = close + 1;
        }
        return out.append(css, copied, n).toString();
    }

    // Returns the index of the next "url(" in any letter case, or -1.
    private static int indexOfUrl(String css, int from) {
        for (int i = from; i <= css.length() - 4; i++) {
            if (css.regionMatches(true, i, "url(", 0, 4)) {
                return i;
            }
        }
        return -1;
    }

    // Returns the index of the first character that is not white space.
    private static int skipCssSpace(String css, int from) {
        int i = from;
        while (i < css.length() && " \t\n\u000B\f\r".indexOf(css.charAt(i)) >= 0) {
            i++;
        }
        return i;
    }

    private String localAssetUrl(String rawUrl, String baseUrl, Map<String, Boolean> hosts) {
        if (rawUrl.isEmpty()
                || rawUrl.startsWith("data:")
                || rawUrl.startsWith("#")
                || rawUrl.startsWith("blob:")
                || rawUrl.startsWith("about:")
                || rawUrl.startsWith("javascript:")) {
            return null;
        }
        String resolved = resolveUrl(baseUrl, rawUrl);
        if (resolved == null || !isFetchableUrl(resolved)) {
            return null;
        }
        if (isOverHostLimit(resolved, hosts)) {
            return BLOCKED_URL;
        }
        if (!isAllowedHost(resolved, baseUrl, hosts)) {
            return null;
        }
        allowedAssets.add(resolved);
        String ext = extensionFromUrl(resolved);
        return LOCAL_PREFIX
                + "asset"
                + (ext.isEmpty() ? "" : "." + ext)
                + "?u="
                + encodeUrl(resolved);
    }

    private static boolean isOverHostLimit(String url, Map<String, Boolean> hosts) {
        return hosts.size() >= MAX_CSS_HOSTS && !hosts.containsKey(hostKey(url));
    }

    private static boolean isAllowedHost(String url, String baseUrl, Map<String, Boolean> hosts) {
        return hosts.computeIfAbsent(hostKey(url), k -> isSafeAssetUrl(url, baseUrl));
    }

    private static String hostKey(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private static String resolveUrl(String baseUrl, String rawUrl) {
        try {
            URI base = URI.create(baseUrl);
            URI resolved = base.resolve(rawUrl.trim());
            return resolved.toString();
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** Fetches a remote URL with caching and size/URL checks. */
    public FetchResult fetchRemote(String url) {
        if (!isFetchableUrl(url)) {
            return FetchResult.failure("invalid URL");
        }
        FetchResult cached = fetchCache.get(url);
        if (cached != null) {
            return cached;
        }
        return download(url);
    }

    // Returns the cached answer. Without one it waits, or starts a background fetch.
    private FetchResult fetch(String url, boolean wait) {
        if (wait || !isFetchableUrl(url)) {
            return fetchRemote(url);
        }
        FetchResult cached = cachedResult(url);
        if (cached != null) {
            return cached;
        }
        return awaitBriefly(submit(url, () -> download(url)));
    }

    // A good answer, or a recent failure. Null when there is none.
    private FetchResult cachedResult(String url) {
        FetchResult cached = fetchCache.get(url);
        if (cached != null) {
            return cached;
        }
        Failure failure = failures.get(url);
        return failure != null && failure.until() > System.currentTimeMillis()
                ? failure.result()
                : null;
    }

    // Starts a background task. Returns null when the same task runs already.
    private <T> Future<T> submit(String key, Callable<T> job) {
        if (background.isShutdown() || !inFlight.add(key)) {
            return null;
        }
        return background.submit(
                () -> {
                    try {
                        return job.call();
                    } finally {
                        inFlight.remove(key);
                    }
                });
    }

    // Only the first request waits, and only a short time. A fast host then works at once.
    private static <T> T awaitBriefly(Future<T> task) {
        if (task == null) {
            return null;
        }
        try {
            return task.get(FIRST_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // The task continues in the background.
        }
        return null;
    }

    private FetchResult download(String url) {
        FetchResult result = fetcher.fetch(url);
        if (result == null) {
            result = FetchResult.failure("no response");
        } else if (result.body().length > MAX_REMOTE_BYTES) {
            result = FetchResult.failure("response exceeds " + MAX_REMOTE_BYTES + " bytes");
        }
        if (result.isUsable()) {
            failures.remove(url);
            fetchCache.put(url, result);
        } else {
            if (failures.size() > CACHE_ENTRIES) {
                failures.clear();
            }
            failures.put(url, new Failure(result, System.currentTimeMillis() + FAILURE_TTL_MS));
        }
        return result;
    }

    private static boolean isFetchableUrl(String url) {
        return url != null && FontInjector.isValidSourceUrl(url) && !FontInjector.isBuiltinSource(url);
    }

    /**
     * Blocks stylesheet-discovered assets on loopback/private/link-local hosts unless they are on
     * the same host as the configured stylesheet itself. Prevents a malicious remote stylesheet
     * from making ZAP fetch internal services (SSRF).
     */
    static boolean isSafeRedirect(org.apache.commons.httpclient.URI target, String source) {
        return isSafeAssetUrl(target.toString(), source);
    }

    static boolean isSafeAssetUrl(String url, String baseUrl) {
        try {
            URI candidate = URI.create(url);
            URI base = URI.create(baseUrl);
            String host = candidate.getHost();
            if (host == null || host.isBlank()) {
                return false;
            }
            // An IPv6 literal has brackets.
            String normalised = host.toLowerCase(Locale.ROOT).replace("[", "").replace("]", "");
            String baseHost = base.getHost() == null ? "" : base.getHost();
            if (normalised.equals(
                    baseHost.toLowerCase(Locale.ROOT).replace("[", "").replace("]", ""))) {
                return true;
            }
            if (normalised.equals("localhost")
                    || normalised.endsWith(".localhost")
                    || normalised.endsWith(".local")
                    || normalised.endsWith(".internal")
                    || normalised.equals("0.0.0.0")
                    || normalised.equals("::1")
                    || normalised.startsWith("127.")
                    || normalised.startsWith("10.")
                    || normalised.startsWith("192.168.")
                    || normalised.startsWith("169.254.")) {
                return false;
            }
            if (normalised.startsWith("172.")) {
                String[] parts = normalised.split("\\.");
                if (parts.length == 4) {
                    try {
                        int second = Integer.parseInt(parts[1]);
                        if (second >= 16 && second <= 31) {
                            return false;
                        }
                    } catch (NumberFormatException e) {
                        return false;
                    }
                }
            }
            return !resolvesToLocalAddress(normalised);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    // A public name can point to an internal address. An unknown name is not local.
    private static boolean resolvesToLocalAddress(String host) {
        try {
            for (InetAddress address : InetAddress.getAllByName(host)) {
                byte[] raw = address.getAddress();
                if (address.isLoopbackAddress()
                        || address.isAnyLocalAddress()
                        || address.isLinkLocalAddress()
                        || address.isSiteLocalAddress()
                        || (raw.length == 16 && (raw[0] & 0xfe) == 0xfc)) {
                    return true;
                }
            }
            return false;
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /** Returns bytes of the bundled Sans Bullshit Sans font, or an empty array if missing. */
    public byte[] builtinFontBytes() {
        byte[] local = builtinFont;
        if (local != null) {
            return local.clone();
        }
        synchronized (this) {
            if (builtinFont == null) {
                try (InputStream in = FontAssetService.class.getResourceAsStream(BUILTIN_RESOURCE)) {
                    builtinFont = in == null ? new byte[0] : in.readAllBytes();
                } catch (IOException e) {
                    builtinFont = new byte[0];
                }
            }
            return builtinFont.clone();
        }
    }

    /** Encodes a URL for a synthetic query parameter. */
    public static String encodeUrl(String url) {
        return Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(url.getBytes(StandardCharsets.UTF_8));
    }

    /** Decodes a synthetic query parameter. */
    public static String decodeUrl(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return null;
        }
        try {
            return new String(
                    Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Map<String, String> parseQuery(String query) {
        if (query == null || query.isEmpty()) {
            return Map.of();
        }
        Map<String, String> params = new HashMap<>();
        for (String pair : query.split("&")) {
            int eq = pair.indexOf('=');
            String key = eq < 0 ? pair : pair.substring(0, eq);
            String value = eq < 0 ? "" : pair.substring(eq + 1);
            try {
                key = URLDecoder.decode(key, StandardCharsets.UTF_8);
                value = URLDecoder.decode(value, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException e) {
                continue;
            }
            params.putIfAbsent(key, value);
        }
        return params;
    }

    private static String extensionFromUrl(String url) {
        try {
            String path = URI.create(url).getPath();
            return extensionFromPath(path == null ? "" : path);
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private static String fontExtensionOf(String url) {
        String ext = extensionFromUrl(url);
        return FONT_EXTENSIONS.contains(ext) ? ext : "";
    }

    private static String fileExtension(String path) {
        String ext = extensionFromPath(path == null ? "" : path);
        return FONT_EXTENSIONS.contains(ext) ? ext : "";
    }

    private byte[] readLocalFont(String path) {
        if (!FontInjector.isValidLocalFontPath(path)) {
            return null;
        }
        File file = new File(path.trim());
        if (!file.isFile() || !file.canRead() || file.length() > MAX_REMOTE_BYTES) {
            return null;
        }
        try {
            return java.nio.file.Files.readAllBytes(file.toPath());
        } catch (IOException e) {
            return null;
        }
    }

    private static String extensionFromPath(String path) {
        if (path == null) {
            return "";
        }
        int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot < slash || dot == path.length() - 1) {
            return "";
        }
        String ext = path.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (ext.length() > 5 || !ext.matches("[a-z0-9]+")) {
            return "";
        }
        return ext;
    }

    private static String contentTypeForExtension(String ext) {
        switch (ext == null ? "" : ext.toLowerCase(Locale.ROOT)) {
            case "ttf":
                return "font/ttf";
            case "otf":
                return "font/otf";
            case "woff":
                return "font/woff";
            case "woff2":
                return "font/woff2";
            case "svg":
                return "image/svg+xml";
            case "css":
                return "text/css; charset=utf-8";
            case "png":
                return "image/png";
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "gif":
                return "image/gif";
            case "webp":
                return "image/webp";
            default:
                return "application/octet-stream";
        }
    }

    /** Determines the font Content-Type from magic bytes, with header/extension fallback. */
    public static String effectiveFontContentType(
            byte[] bytes, String headerType, String extension) {
        String detected = detectFontMime(bytes);
        if (detected != null) {
            return detected;
        }
        if (headerType != null && headerType.toLowerCase(Locale.ROOT).startsWith("font/")) {
            return headerType;
        }
        return contentTypeForExtension(extension);
    }

    private static String detectFontMime(byte[] bytes) {
        if (bytes == null || bytes.length < 4) {
            return null;
        }
        int b0 = bytes[0] & 0xff;
        int b1 = bytes[1] & 0xff;
        int b2 = bytes[2] & 0xff;
        int b3 = bytes[3] & 0xff;
        if (b0 == 'w' && b1 == 'O' && b2 == 'F' && b3 == '2') {
            return "font/woff2";
        }
        if (b0 == 'w' && b1 == 'O' && b2 == 'F' && b3 == 'F') {
            return "font/woff";
        }
        if (b0 == 'O' && b1 == 'T' && b2 == 'T' && b3 == 'O') {
            return "font/otf";
        }
        if ((b0 == 0 && b1 == 1 && b2 == 0 && b3 == 0)
                || (b0 == 't' && b1 == 'r' && b2 == 'u' && b3 == 'e')) {
            return "font/ttf";
        }
        if (b0 == 0x4c && b1 == 0x50) {
            return "application/vnd.ms-fontobject";
        }
        return null;
    }

    private static String firstFamily(String css) {
        Matcher matcher = CSS_FONT_FAMILY.matcher(css);
        if (matcher.find()) {
            String family = matcher.group(1).trim();
            int comma = family.indexOf(',');
            return (comma < 0 ? family : family.substring(0, comma)).trim();
        }
        return "";
    }

    private static String firstFamilyName(String families) {
        if (families == null) {
            return "";
        }
        int comma = families.indexOf(',');
        return (comma < 0 ? families : families.substring(0, comma)).trim();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** Returns a list of configured remote assets (for tests and diagnostics). */
    public List<String> allowedAssets() {
        return new ArrayList<>(allowedAssets);
    }
}
