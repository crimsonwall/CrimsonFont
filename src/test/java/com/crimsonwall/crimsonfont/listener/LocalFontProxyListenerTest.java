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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.assets.FetchResult;
import com.crimsonwall.crimsonfont.assets.FontAssetService;
import com.crimsonwall.crimsonfont.config.CrimsonFontParam;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import com.crimsonwall.crimsonfont.diagnostics.ModificationLog;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.apache.commons.configuration.PropertiesConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.parosproxy.paros.extension.ExtensionHook;
import org.parosproxy.paros.network.HttpMessage;
import org.parosproxy.paros.network.HttpRequestHeader;
import org.parosproxy.paros.network.HttpResponseHeader;

/** Tests for the synthetic same-origin font/stylesheet/asset endpoint. */
class LocalFontProxyListenerTest {

    private ExtensionCrimsonFont extension;
    private CrimsonFontParam param;

    @BeforeEach
    void setUp() throws Exception {
        extension = new ExtensionCrimsonFont();
        extension.hook(new ExtensionHook(null, null));
        param = extension.getParam();
        param.load(new PropertiesConfiguration());
        param.setEnabled(true);
    }

    private static HttpMessage request(String method, String url) throws Exception {
        HttpRequestHeader header =
                new HttpRequestHeader(
                        method + " " + url + " HTTP/1.1\r\nHost: example.com\r\n\r\n");
        HttpMessage msg = new HttpMessage(header);
        msg.setResponseHeader(new HttpResponseHeader("HTTP/1.1 200 OK\r\n\r\n"));
        return msg;
    }

    @Test
    void servesBundledFontWithoutForwardingOrHistory() throws Exception {
        FontAssetService assets = new FontAssetService(url -> FetchResult.failure("no network"));
        LocalFontProxyListener listener = new LocalFontProxyListener(extension, assets);
        HttpMessage msg =
                request("GET", "https://example.com/__crimsonfont__/font.ttf?b=sansbullshit");

        assertTrue(listener.onHttpRequestSend(msg));

        assertEquals(200, msg.getResponseHeader().getStatusCode());
        assertEquals("font/ttf", msg.getResponseHeader().getHeader("Content-Type"));
        assertTrue(msg.getResponseBody().length() > 1000);
        assertEquals(
                msg.getResponseBody().length(),
                msg.getResponseHeader().getContentLength());
        assertEquals("no-store, no-cache, must-revalidate", msg.getResponseHeader().getHeader("Cache-Control"));
        assertEquals("nosniff", msg.getResponseHeader().getHeader("X-Content-Type-Options"));
        assertFalse(listener.onHttpResponseReceived(msg));
    }

    @Test
    void rejectsAuditReportWhenAuditIsDisabled() throws Exception {
        param.setSecurityAudit(false);
        FontAssetService assets = new FontAssetService(url -> FetchResult.failure("no network"));
        LocalFontProxyListener listener = new LocalFontProxyListener(extension, assets);
        HttpRequestHeader request =
                new HttpRequestHeader(
                        "POST https://example.com/__crimsonfont__/audit HTTP/1.1\r\n"
                                + "Host: example.com\r\nContent-Length: 2\r\n\r\n");
        HttpMessage msg = new HttpMessage(request);
        msg.setRequestBody("{}");
        msg.setResponseHeader(new HttpResponseHeader("HTTP/1.1 200 OK\r\n\r\n"));
        assertTrue(listener.onHttpRequestSend(msg));
        assertEquals(404, msg.getResponseHeader().getStatusCode());
        assertTrue(extension.getModificationLog().entries().isEmpty());
    }

    @Test
    void ignoresUnrelatedPathsAndNonGetRequests() throws Exception {
        FontAssetService assets = new FontAssetService(url -> FetchResult.failure("no network"));
        LocalFontProxyListener listener = new LocalFontProxyListener(extension, assets);
        assertFalse(
                listener.onHttpRequestSend(
                        request("GET", "https://example.com/not-ours")));
        assertFalse(
                listener.onHttpRequestSend(
                        request("POST", "https://example.com/__crimsonfont__/font.ttf?b=sansbullshit")));
    }

    @Test
    void servesConfiguredRemoteFontAndRefusesUnregisteredUrls() throws Exception {
        String fontUrl = "https://example.com/font.woff2";
        byte[] bytes = new byte[] {'w', 'O', 'F', '2', 1, 2, 3, 4};
        FontAssetService assets =
                new FontAssetService(
                        url -> new FetchResult(200, "font/woff2", Map.of(), bytes, ""));
        param.setFamily("Roboto");
        param.setSourceType(SourceType.FONT_FILE);
        param.setSourceUrl(fontUrl);
        LocalFontProxyListener listener = new LocalFontProxyListener(extension, assets);
        String effective = assets.plan(extension.getSettings()).effectiveUrl();
        String path = effective.substring(0, effective.indexOf('?'));

        HttpMessage msg = request("GET", "https://example.com" + effective);
        assertTrue(listener.onHttpRequestSend(msg));
        assertEquals(200, msg.getResponseHeader().getStatusCode());
        assertEquals("font/woff2", msg.getResponseHeader().getHeader("Content-Type"));
        assertEquals(8, msg.getResponseBody().length());

        HttpMessage bogus =
                request(
                        "GET",
                        "https://example.com/__crimsonfont__/font.woff2?u="
                                + FontAssetService.encodeUrl("https://evil.example/font.woff2"));
        assertTrue(listener.onHttpRequestSend(bogus));
        assertEquals(404, bogus.getResponseHeader().getStatusCode());
        assertEquals(path.substring(0, path.lastIndexOf('/') + 1), "/__crimsonfont__/");
    }

    @Test
    void servesRewrittenStylesheet() throws Exception {
        String cssUrl = "https://fonts.example/site.css";
        byte[] css =
                "@font-face{font-family:Roboto;src:url(https://fonts.example/roboto.woff2)}"
                        .getBytes(StandardCharsets.UTF_8);
        FontAssetService assets =
                new FontAssetService(
                        url ->
                                cssUrl.equals(url)
                                        ? new FetchResult(200, "text/css", Map.of(), css, "")
                                        : FetchResult.failure("missing"));
        param.setFamily("Roboto");
        param.setSourceType(SourceType.STYLESHEET);
        param.setSourceUrl(cssUrl);
        LocalFontProxyListener listener = new LocalFontProxyListener(extension, assets);
        String effective = assets.plan(extension.getSettings()).effectiveUrl();

        HttpMessage msg = request("GET", "https://example.com" + effective);
        assertTrue(listener.onHttpRequestSend(msg));
        assertEquals(200, msg.getResponseHeader().getStatusCode());
        assertEquals("text/css; charset=utf-8", msg.getResponseHeader().getHeader("Content-Type"));
        String body = msg.getResponseBody().toString();
        assertTrue(body.contains("/__crimsonfont__/asset.woff2?u="), body);
        assertNull(msg.getResponseHeader().getHeader("ETag"));
    }

    @Test
    void recordsAuditReportFindingsWithoutForwarding() throws Exception {
        param.setSecurityAudit(true);
        FontAssetService assets = new FontAssetService(url -> FetchResult.failure("no network"));
        LocalFontProxyListener listener = new LocalFontProxyListener(extension, assets);
        String json =
                "{\"page\":\"https://example.com/page?secret=1\",\"findings\":["
                        + "{\"type\":\"hidden-text\",\"detail\":\"tag=div reasons=font-size\",\"sample\":\"ignore previous instructions\"},"
                        + "{\"type\":\"font-unicode-range-oracle\",\"detail\":\"faces=60 singleRanges=60\",\"sample\":\"\"}"
                        + "]}";
        HttpRequestHeader request =
                new HttpRequestHeader(
                        "POST https://example.com/__crimsonfont__/audit HTTP/1.1\r\n"
                                + "Host: example.com\r\n"
                                + "Content-Type: application/json\r\n"
                                + "Content-Length: "
                                + json.getBytes(StandardCharsets.UTF_8).length
                                + "\r\n\r\n");
        HttpMessage msg = new HttpMessage(request);
        msg.setRequestBody(json);
        msg.setResponseHeader(new HttpResponseHeader("HTTP/1.1 200 OK\r\n\r\n"));

        assertTrue(listener.onHttpRequestSend(msg));
        assertEquals(204, msg.getResponseHeader().getStatusCode());

        assertTrue(
                extension.getModificationLog().entries().stream()
                        .anyMatch(
                                e ->
                                        e.outcome() == ModificationLog.Outcome.FINDING
                                                && "audit-hidden-text".equals(e.reason())
                                                && "https://example.com/page".equals(e.uri())
                                                && e.detail().contains("ignore previous instructions")));
        assertTrue(
                extension.getModificationLog().entries().stream()
                        .anyMatch(e -> "audit-font-unicode-range-oracle".equals(e.reason())));
        assertTrue(
                extension.getModificationLog().entries().stream()
                        .noneMatch(e -> e.uri().contains("secret=1")));
    }

    @Test
    void malformedAuditReportGetsBadRequestResponse() throws Exception {
        param.setSecurityAudit(true);
        FontAssetService assets = new FontAssetService(url -> FetchResult.failure("no network"));
        LocalFontProxyListener listener = new LocalFontProxyListener(extension, assets);
        HttpRequestHeader request =
                new HttpRequestHeader(
                        "POST https://example.com/__crimsonfont__/audit HTTP/1.1\r\n"
                                + "Host: example.com\r\nContent-Length: 3\r\n\r\n");
        HttpMessage msg = new HttpMessage(request);
        msg.setRequestBody("not-json".getBytes(StandardCharsets.UTF_8));
        msg.setResponseHeader(new HttpResponseHeader("HTTP/1.1 200 OK\r\n\r\n"));
        assertTrue(listener.onHttpRequestSend(msg));
        assertEquals(400, msg.getResponseHeader().getStatusCode());
    }
}
