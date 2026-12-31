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
package com.crimsonwall.crimsonfont;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.analyze.FontSecurityAnalyzer;
import com.crimsonwall.crimsonfont.assets.FetchResult;
import com.crimsonwall.crimsonfont.assets.FontAssetService;
import com.crimsonwall.crimsonfont.assets.FontBinaryInspector;
import com.crimsonwall.crimsonfont.config.CrimsonFontParam;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import com.crimsonwall.crimsonfont.inject.CspPolicy;
import com.crimsonwall.crimsonfont.inject.HtmlDocument;
import com.crimsonwall.crimsonfont.listener.FontRequestFirewall;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.apache.commons.configuration.PropertiesConfiguration;
import org.junit.jupiter.api.Test;
import org.parosproxy.paros.extension.ExtensionHook;
import org.parosproxy.paros.network.HttpMessage;
import org.parosproxy.paros.network.HttpRequestHeader;

/** Regression tests for the review findings. No test opens a network connection. */
class ReviewFixTest {

    private static final String HASH = "'sha256-CWhash='";

    @Test
    void cspHashDoesNotDisableUnsafeInline() {
        String policy = "script-src 'self' 'unsafe-inline'; style-src 'unsafe-inline'";
        String out = CspPolicy.relax(policy, Set.of(HASH), Set.of(HASH), Set.of(), Set.of());
        assertFalse(out.contains("sha256-"), out);
        String strict = CspPolicy.relax("script-src 'self'", Set.of(), Set.of(HASH), Set.of(), Set.of());
        assertTrue(strict.contains(HASH), strict);
    }

    // A format 12 cmap whose groups name a billion code points.
    private static byte[] hostileFont() {
        int groups = 10_000;
        int cmapLength = 4 + 8 + 16 + groups * 12;
        ByteBuffer font = ByteBuffer.allocate(12 + 16 + cmapLength);
        font.putInt(0x00010000).putShort((short) 1).putShort((short) 0).putInt(0);
        font.put("cmap".getBytes(StandardCharsets.US_ASCII)).putInt(0).putInt(28).putInt(cmapLength);
        font.putShort((short) 0).putShort((short) 1);
        font.putShort((short) 3).putShort((short) 10).putInt(12);
        font.putShort((short) 12).putShort((short) 0).putInt(16 + groups * 12).putInt(0);
        font.putInt(groups);
        for (int i = 0; i < groups; i++) {
            font.putInt(i * 100_001).putInt(i * 100_001 + 100_000).putInt(1);
        }
        return font.array();
    }

    @Test
    void hostileCmapHasATotalLimit() {
        byte[] font = hostileFont();
        assertTimeoutPreemptively(Duration.ofSeconds(10), () -> FontBinaryInspector.inspect(font));
    }

    @Test
    void unclosedStyleTagsDoNotHangTheAnalyzer() {
        String html = "<style>".repeat(40_000) + "<script>".repeat(30_000);
        assertTimeoutPreemptively(
                Duration.ofSeconds(10), () -> FontSecurityAnalyzer.analyzeHtml(html));
    }

    @Test
    void manyAmpersandsDoNotHangTheParser() {
        String value = "&".repeat(1_500_000);
        assertTimeoutPreemptively(
                Duration.ofSeconds(10), () -> HtmlDocument.decodeEntities(value));
        assertEquals("a&b", HtmlDocument.decodeEntities("a&amp;b"));
    }

    @Test
    void slowFontHostDoesNotHoldTheProxyListener() throws Exception {
        FontAssetService assets =
                new FontAssetService(
                        url -> {
                            try {
                                Thread.sleep(30_000);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            return FetchResult.failure("slow");
                        });
        ExtensionCrimsonFont extension = new ExtensionCrimsonFont();
        extension.hook(new ExtensionHook(null, null));
        CrimsonFontParam param = extension.getParam();
        param.load(new PropertiesConfiguration());
        param.setEnabled(true);
        param.setBlockRemoteFontRequests(true);
        param.setSourceType(SourceType.FONT_FILE);
        param.setSourceUrl("https://crimsonwall.com/crimson.woff2");
        FontRequestFirewall firewall = new FontRequestFirewall(extension, assets);
        HttpMessage msg =
                new HttpMessage(
                        new HttpRequestHeader("GET https://crimsonwall.com/a.woff2 HTTP/1.1"));
        assertTimeoutPreemptively(
                Duration.ofSeconds(5), () -> firewall.onHttpRequestSend(msg));
        assets.close();
    }

    @Test
    void scriptDoesNotAddAnObserverForEachAddedNode() throws Exception {
        String source =
                java.nio.file.Files.readString(
                        java.nio.file.Path.of(
                                "src/main/java/com/crimsonwall/crimsonfont/inject/FontInjector.java"));
        assertFalse(source.contains("processTree(n);observe(n)"));
        assertTrue(source.contains("__crimsonfontObserved"));
    }

    @Test
    void normalCssIsNotHiddenText() {
        String html =
                "<style>@font-face{font-family:a;src:url(a.woff2)} p{font-size:0.875rem;opacity:0.5}</style>";
        assertTrue(
                FontSecurityAnalyzer.analyzeHtml(html).stream()
                        .noneMatch(f -> f.signal().name().equals("HIDDEN_TEXT")));
    }

    @Test
    void localFontPathIsNotInTheUrl() {
        FontAssetService assets = new FontAssetService(url -> FetchResult.ok(200, "", Map.of(), new byte[1]));
        ExtensionCrimsonFont extension = new ExtensionCrimsonFont();
        extension.hook(new ExtensionHook(null, null));
        CrimsonFontParam param = extension.getParam();
        param.load(new PropertiesConfiguration());
        param.setSourceType(SourceType.LOCAL_FILE);
        param.setSourceUrl("/home/crimson-user/font.ttf");
        String url = assets.plan(extension.getSettings()).effectiveUrl();
        assertFalse(url.contains(FontAssetService.encodeUrl("/home/crimson-user/font.ttf")), url);
        param.setSourceUrl("https://crimsonwall.com/a.woff2");
        assertEquals(SourceType.AUTO, param.getSourceType());
        assets.close();
    }

    // A host name or a query must not make a font an icon font.
    @Test
    void iconCheckReadsOnlyThePath() throws Exception {
        java.lang.reflect.Method method =
                FontRequestFirewall.class.getDeclaredMethod("isIconFont", String.class);
        method.setAccessible(true);
        assertEquals(false, method.invoke(null, "https://crimson-icons.crimsonwall.com/a.woff2"));
        assertEquals(true, method.invoke(null, "https://crimsonwall.com/x-icons.woff2"));
        assertEquals(true, method.invoke(null, "https://crimsonwall.com/fa-solid-900.woff2?v=1"));
    }
}
