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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.assets.FontAssetService.AssetResponse;
import com.crimsonwall.crimsonfont.assets.FontAssetService.Kind;
import com.crimsonwall.crimsonfont.assets.FontAssetService.SourcePlan;
import com.crimsonwall.crimsonfont.assets.FontAssetService.SourceProbe;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Tests for local synthetic assets, remote fetching, CSS rewriting and source probing. */
class FontAssetServiceTest {

    private static CrimsonFontSettings settings(String family, String source, SourceType type) {
        CrimsonFontSettings d = CrimsonFontSettings.defaults();
        return new CrimsonFontSettings(
                true,
                family,
                d.fallbackFamily(),
                source,
                type,
                d.cspMode(),
                d.networkFontReplacement(),
                d.injectScript(),
                d.revealHiddenText(),
                d.resetTypography(),
                d.preserveIconFonts(),
                d.iconSelectors(),
                d.skipAttachments(),
                d.scopeMode(),
                d.excludePatterns(),
                d.fontWeight(),
                d.fontStyle());
    }

    private static FetchResult ok(String contentType, String body, Map<String, String> headers) {
        return FetchResult.ok(200, contentType, headers, body.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void builtinFontIsBundledAndServedLocally() {
        FontAssetService service = new FontAssetService(url -> FetchResult.failure("unused"));
        byte[] bytes = service.builtinFontBytes();
        assertTrue(bytes.length > 1000, "bundled Sans Bullshit Sans must be present");
        assertEquals("font/ttf", FontAssetService.effectiveFontContentType(bytes, "", "ttf"));

        CrimsonFontSettings defaults = CrimsonFontSettings.defaults();
        SourcePlan plan = service.plan(defaults);
        assertEquals(Kind.BUILTIN, plan.kind());
        assertEquals("/__crimsonfont__/font.ttf?b=sansbullshit", plan.effectiveUrl());

        Map<String, String> query = new HashMap<>();
        AssetResponse response =
                service.serveSynthetic(
                        "/__crimsonfont__/font.ttf", "b=sansbullshit", defaults);
        assertEquals(200, response.statusCode());
        assertEquals("font/ttf", response.contentType());
        assertTrue(response.body().length > 1000);
        assertTrue(query.isEmpty());
    }

    @Test
    void sourcePlansCoverLocalFontFileAndStylesheet() {
        FontAssetService service = new FontAssetService(url -> FetchResult.failure("unused"));
        CrimsonFontSettings local = settings("Arial", "", SourceType.LOCAL);
        assertEquals(Kind.LOCAL, service.plan(local).kind());
        assertEquals("", service.effectiveSourceUrl(local));

        CrimsonFontSettings file =
                settings("Roboto", "https://example.com/fonts/roboto.woff2?v=1", SourceType.AUTO);
        SourcePlan filePlan = service.plan(file);
        assertEquals(Kind.FONT_FILE, filePlan.kind());
        assertEquals("woff2", filePlan.extension());
        assertTrue(filePlan.effectiveUrl().startsWith("/__crimsonfont__/font.woff2?u="));

        CrimsonFontSettings css =
                settings("Roboto", "https://fonts.googleapis.com/css2?family=Roboto", SourceType.STYLESHEET);
        SourcePlan cssPlan = service.plan(css);
        assertEquals(Kind.STYLESHEET, cssPlan.kind());
        assertTrue(cssPlan.effectiveUrl().startsWith("/__crimsonfont__/style.css?u="));
        assertTrue(FontInjectorIsStylesheet(cssPlan.effectiveUrl()));
    }

    private static boolean FontInjectorIsStylesheet(String url) {
        return com.crimsonwall.crimsonfont.inject.FontInjector.isStylesheet(url);
    }

    @Test
    void invalidSourcePlansFallBackToLocal() {
        FontAssetService service = new FontAssetService(url -> FetchResult.failure("unused"));
        CrimsonFontSettings invalid = settings("Arial", "file:///etc/passwd", SourceType.FONT_FILE);
        assertEquals(Kind.LOCAL, service.plan(invalid).kind());
    }

    @Test
    void servesConfiguredRemoteFontAndBlocksUnrelatedUrls() {
        String fontUrl = "https://example.com/font.woff2";
        byte[] woff2 = new byte[] {'w', 'O', 'F', '2', 0, 1, 0, 0};
        AtomicInteger calls = new AtomicInteger();
        FontAssetService service =
                new FontAssetService(
                        url -> {
                            calls.incrementAndGet();
                            return new FetchResult(
                                    200, "font/woff2", Map.of(), woff2, "");
                        });
        CrimsonFontSettings settings = settings("Roboto", fontUrl, SourceType.FONT_FILE);
        SourcePlan plan = service.plan(settings);
        String query = plan.effectiveUrl().substring(plan.effectiveUrl().indexOf('?') + 1);

        AssetResponse response = service.serveSynthetic("/__crimsonfont__/font.woff2", query, settings);
        assertEquals(200, response.statusCode());
        assertEquals("font/woff2", response.contentType());
        assertEquals(8, response.body().length);
        assertEquals(1, calls.get());

        // Cached second request
        service.serveSynthetic("/__crimsonfont__/font.woff2", query, settings);
        assertEquals(1, calls.get());

        // A different URL in the query is refused instead of being fetched (no open proxy/SSRF).
        String otherQuery = "u=" + FontAssetService.encodeUrl("http://127.0.0.1:9999/secret");
        assertEquals(404, service.serveSynthetic("/__crimsonfont__/font.ttf", otherQuery, settings).statusCode());
        assertEquals(1, calls.get());
    }

    @Test
    void stylesheetRewritesFontAndRelativeUrlsToLocalAssets() {
        String cssUrl = "https://fonts.example/css/site.css";
        String fontUrl = "https://fonts.gstatic.com/s/roboto.woff2";
        String imgUrl = "https://fonts.example/img/bg.png";
        Map<String, FetchResult> remote = new HashMap<>();
        remote.put(
                cssUrl,
                ok(
                        "text/css; charset=utf-8",
                        "@font-face{font-family:'Roboto';src:url(https://fonts.gstatic.com/s/roboto.woff2) format('woff2');}\n"
                                + "body{background:url('../img/bg.png')}\n"
                                + ".x{background:url(http://127.0.0.1:8080/secret)}",
                        Map.of("access-control-allow-origin", "*")));
        remote.put(fontUrl, ok("font/woff2", "FONTBYTES", Map.of()));
        remote.put(imgUrl, ok("image/png", "PNGDATA", Map.of()));
        FontAssetService service = new FontAssetService(remote::get);
        CrimsonFontSettings settings = settings("Roboto", cssUrl, SourceType.STYLESHEET);

        String css = service.stylesheet(cssUrl);
        assertNotNull(css);
        assertTrue(css.contains("/__crimsonfont__/asset.woff2?u="), css);
        assertTrue(css.contains("/__crimsonfont__/asset.png?u="), css);
        assertFalse(css.contains("fonts.gstatic.com"), css);
        assertTrue(css.contains("http://127.0.0.1:8080/secret"), "private asset must not be proxied");
        assertEquals(2, service.allowedAssets().size());

        String fontQuery = css.substring(css.indexOf("asset.woff2?u=") + "asset.woff2?".length());
        fontQuery = fontQuery.substring(0, fontQuery.indexOf('"'));
        AssetResponse fontResponse =
                service.serveSynthetic("/__crimsonfont__/asset.woff2", fontQuery, settings);
        assertEquals(200, fontResponse.statusCode());
        assertEquals("font/woff2", fontResponse.contentType());

        // Unregistered asset request stays blocked.
        String bogus = "u=" + FontAssetService.encodeUrl("https://evil.example/x.png");
        assertEquals(404, service.serveSynthetic("/__crimsonfont__/asset.png", bogus, settings).statusCode());
    }

    @Test
    void probeReportsFontFileStatusCorsAndStylesheetFamily() {
        String fontUrl = "https://example.com/font.ttf";
        String cssUrl = "https://fonts.example/style.css";
        Map<String, FetchResult> remote = new HashMap<>();
        remote.put(
                fontUrl,
                FetchResult.ok(
                        200,
                        "font/ttf",
                        Map.of("access-control-allow-origin", "*"),
                        "FONTDATA".getBytes(StandardCharsets.UTF_8)));
        remote.put(
                cssUrl,
                ok(
                        "text/css",
                        "@font-face{font-family: 'Roboto Mono', monospace;src:url(x)}",
                        Map.of("access-control-allow-origin", "*")));
        FontAssetService service = new FontAssetService(remote::get);

        SourceProbe font = service.testSource(settings("Roboto", fontUrl, SourceType.FONT_FILE));
        assertTrue(font.ok());
        assertEquals(200, font.httpStatus());
        assertEquals("*", font.cors());
        assertEquals(8, font.size());

        SourceProbe css = service.testSource(settings("Roboto", cssUrl, SourceType.STYLESHEET));
        assertTrue(css.ok(), css.message());
        assertEquals("Roboto Mono", css.detectedFamily());

        SourceProbe missing = service.testSource(settings("Roboto", "https://missing.example/f.ttf", SourceType.FONT_FILE));
        assertFalse(missing.ok());
        assertTrue(missing.message().contains("Fetch failed") || missing.message().contains("HTTP 0"));
    }

    @Test
    void builtinProbeAndNetworkBytesWorkWithoutFetcher() {
        FontAssetService service = new FontAssetService(url -> FetchResult.failure("should not fetch"));
        CrimsonFontSettings defaults = CrimsonFontSettings.defaults();
        SourceProbe probe = service.testSource(defaults);
        assertTrue(probe.ok(), probe.message());
        assertTrue(probe.size() > 1000);
        assertNotNull(service.fontBytes(defaults));
    }

    @Test
    void fetchFailureIsReportedAndNotCached() {
        AtomicInteger calls = new AtomicInteger();
        FontAssetService service =
                new FontAssetService(
                        url -> {
                            calls.incrementAndGet();
                            return FetchResult.failure("boom");
                        });
        assertEquals(0, service.fetchRemote("https://example.com/f.ttf").statusCode());
        assertEquals(0, service.fetchRemote("https://example.com/f.ttf").statusCode());
        assertEquals(2, calls.get());
        assertEquals(0, service.fetchRemote("javascript:alert(1)").statusCode());
        assertNull(FontAssetService.decodeUrl("not*base64"));
    }

    @Test
    void localFontFileIsServedOnlyForConfiguredPath() throws Exception {
        java.nio.file.Path temp = java.nio.file.Files.createTempFile("crimsonfont-", ".ttf");
        try {
            byte[] font = new byte[] {0, 1, 0, 0, 9, 8, 7, 6};
            java.nio.file.Files.write(temp, font);
            FontAssetService service = new FontAssetService(url -> FetchResult.failure("unused"));
            CrimsonFontSettings settings =
                    settings("MyLocal", temp.toAbsolutePath().toString(), SourceType.LOCAL_FILE);
            SourcePlan plan = service.plan(settings);
            assertEquals(Kind.LOCAL_FILE, plan.kind());
            assertTrue(plan.effectiveUrl().startsWith("/__crimsonfont__/local.ttf?l="));
            assertEquals("ttf", plan.extension());
            assertTrue(service.testSource(settings).ok());
            org.junit.jupiter.api.Assertions.assertNotNull(service.fontBytes(settings));

            String query = plan.effectiveUrl().substring(plan.effectiveUrl().indexOf('?') + 1);
            AssetResponse response =
                    service.serveSynthetic("/__crimsonfont__/local.ttf", query, settings);
            assertEquals(200, response.statusCode());
            assertEquals("font/ttf", response.contentType());
            org.junit.jupiter.api.Assertions.assertArrayEquals(font, response.body());

            String otherQuery =
                    "l=" + FontAssetService.encodeUrl("/etc/passwd");
            assertEquals(
                    404,
                    service.serveSynthetic("/__crimsonfont__/local.ttf", otherQuery, settings)
                            .statusCode());

            CrimsonFontSettings missing =
                    settings("Missing", temp.toAbsolutePath() + ".missing.ttf", SourceType.LOCAL_FILE);
            assertFalse(service.testSource(missing).ok());
            org.junit.jupiter.api.Assertions.assertNull(service.fontBytes(missing));
        } finally {
            java.nio.file.Files.deleteIfExists(temp);
        }
    }

    @Test
    void contentTypesAreDetectedFromMagicBytes() {
        assertEquals("font/woff2", FontAssetService.effectiveFontContentType(new byte[] {'w', 'O', 'F', '2'}, "", "ttf"));
        assertEquals("font/woff", FontAssetService.effectiveFontContentType(new byte[] {'w', 'O', 'F', 'F'}, "", ""));
        assertEquals("font/otf", FontAssetService.effectiveFontContentType(new byte[] {'O', 'T', 'T', 'O'}, "", ""));
        assertEquals("font/ttf", FontAssetService.effectiveFontContentType(new byte[] {0, 1, 0, 0}, "", ""));
        assertEquals("font/woff2", FontAssetService.effectiveFontContentType(new byte[] {1, 2, 3, 4}, "font/woff2", "ttf"));
    }

    @Test
    void relativeAssetsOnAnIpv6SourceAreAllowed() {
        String base = "http://[fd00::5]/crimson.css";
        assertTrue(FontAssetService.isSafeAssetUrl("http://[fd00::5]/a.woff2", base));
        assertFalse(FontAssetService.isSafeAssetUrl("http://[fd00::6]/a.woff2", base));
    }

    @Test
    void redirectToAnInternalHostIsRefused() throws Exception {
        String source = "https://crimsonwall.com/crimson.css";
        assertFalse(
                FontAssetService.isSafeRedirect(
                        new org.apache.commons.httpclient.URI("http://127.0.0.1/a", true), source));
    }

    @Test
    void prefetchLoadsTheStylesheetAndItsFontsBeforeTheFirstPage() throws Exception {
        String cssUrl = "https://crimsonwall.com/crimson.css";
        String fontUrl = "https://crimsonwall.com/crimson.woff2";
        java.util.Set<String> asked = java.util.concurrent.ConcurrentHashMap.newKeySet();
        java.util.concurrent.CountDownLatch font = new java.util.concurrent.CountDownLatch(1);
        FontAssetService service =
                new FontAssetService(
                        url -> {
                            asked.add(url);
                            if (url.equals(fontUrl)) {
                                font.countDown();
                                return ok("font/woff2", "CW-font", Map.of());
                            }
                            return ok("text/css", "@font-face{src:url(crimson.woff2)}", Map.of());
                        });
        service.prefetch(settings("Roboto", cssUrl, SourceType.STYLESHEET));
        assertTrue(font.await(10, java.util.concurrent.TimeUnit.SECONDS), asked.toString());
        service.close();
    }

    @Test
    void cssRewriteRunsOutsideTheCallerThread() {
        String cssUrl = "https://crimsonwall.com/crimson.css";
        java.util.concurrent.atomic.AtomicReference<String> thread =
                new java.util.concurrent.atomic.AtomicReference<>();
        FontAssetService service =
                new FontAssetService(
                        url -> {
                            thread.set(Thread.currentThread().getName());
                            return ok("text/css", "p{}", Map.of());
                        });
        CrimsonFontSettings settings = settings("Roboto", cssUrl, SourceType.STYLESHEET);
        String query = "u=" + FontAssetService.encodeUrl(cssUrl);
        java.util.concurrent.atomic.AtomicReference<String> rewriteThread =
                new java.util.concurrent.atomic.AtomicReference<>();
        service.rewriteObserver = () -> rewriteThread.set(Thread.currentThread().getName());
        assertEquals(
                200,
                service.serveCached("/__crimsonfont__/style.css", query, settings).statusCode());
        assertTrue(thread.get().startsWith("CrimsonFont-fetch"), thread.get());
        assertTrue(rewriteThread.get().startsWith("CrimsonFont-fetch"), rewriteThread.get());
        service.close();
    }

    // Waits until the background threads have no more work.
    private static void settle() throws InterruptedException {
        Thread.sleep(150);
    }

    @Test
    void aDeadStylesheetHostIsNotAskedForEachPage() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        FontAssetService service =
                new FontAssetService(
                        url -> {
                            calls.incrementAndGet();
                            return FetchResult.failure("CW-down");
                        });
        CrimsonFontSettings settings =
                settings("Roboto", "https://crimsonwall.com/crimson.css", SourceType.STYLESHEET);
        for (int i = 0; i < 5; i++) {
            service.prefetch(settings);
            settle();
            service.prefetchForPage(settings);
            settle();
        }
        assertEquals(1, calls.get());
        service.close();
    }

    @Test
    void aLargeStylesheetIsNotDownloadedForEachPage() throws Exception {
        StringBuilder css = new StringBuilder();
        for (int i = 0; i < 120; i++) {
            css.append("@font-face{src:url(crimson").append(i).append(".woff2)}");
        }
        AtomicInteger calls = new AtomicInteger();
        FontAssetService service =
                new FontAssetService(
                        url -> {
                            calls.incrementAndGet();
                            return url.endsWith(".css")
                                    ? ok("text/css", css.toString(), Map.of())
                                    : ok("font/woff2", "CW-font", Map.of());
                        });
        CrimsonFontSettings settings =
                settings("Roboto", "https://crimsonwall.com/crimson.css", SourceType.STYLESHEET);
        service.prefetchForPage(settings);
        settle();
        settle();
        int afterFirstPage = calls.get();
        assertEquals(32, afterFirstPage, "the first page loads the stylesheet and its fonts");
        for (int i = 0; i < 5; i++) {
            service.prefetchForPage(settings);
            settle();
        }
        assertEquals(afterFirstPage, calls.get());
        service.close();
    }

    @Test
    void manySpacesInAnOpenUrlValueDoNotStallTheRewrite() {
        FontAssetService service = new FontAssetService(url -> FetchResult.failure("unused"));
        String spaces = " ".repeat(200_000);
        for (String css :
                new String[] {
                    "url(" + spaces,
                    "url(" + spaces + "x",
                    "url(\"" + spaces,
                    "url(".repeat(100_000),
                    "url(a ".repeat(100_000) + "'"
                }) {
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(
                    java.time.Duration.ofSeconds(5),
                    () -> assertEquals(css, service.rewriteCss(css, "https://crimsonwall.com/")));
        }
    }

    @Test
    void eachUrlValueFormIsRewritten() {
        FontAssetService service = new FontAssetService(url -> FetchResult.failure("unused"));
        String base = "https://crimsonwall.com/c.css";
        for (String value :
                new String[] {
                    "url(f.woff)",
                    "URL( f.woff )",
                    "url('f.woff')",
                    "url(\n\"f.woff\"\t)",
                    "url(\"url(f.woff)"
                }) {
            assertTrue(service.rewriteCss(value, base).contains("url(\"/__crimsonfont__/"), value);
        }
        for (String value :
                new String[] {"url()", "url( )", "url('')", "url('f.woff)", "url(f.woff"}) {
            assertEquals(value, service.rewriteCss(value, base));
        }
    }

    @Test
    void oneStylesheetHasALimitOnDifferentHosts() {
        FontAssetService service = new FontAssetService(url -> FetchResult.failure("unused"));
        StringBuilder css = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            css.append("a{src:url(https://crimson").append(i).append(".invalid/f.woff)}");
        }
        String out = service.rewriteCss(css.toString(), "https://crimsonwall.com/c.css");
        assertEquals(FontAssetService.MAX_CSS_HOSTS, service.allowedAssets().size());
        assertTrue(out.contains("about:invalid"), out);
        assertFalse(out.contains("crimson39.invalid"), out);
    }
}
