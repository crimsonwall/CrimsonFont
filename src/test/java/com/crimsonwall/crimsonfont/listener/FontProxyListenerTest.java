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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.assets.FetchResult;
import com.crimsonwall.crimsonfont.assets.FontAssetService;
import com.crimsonwall.crimsonfont.config.CrimsonFontParam;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.ScopeMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import com.crimsonwall.crimsonfont.diagnostics.ModificationLog;
import com.crimsonwall.crimsonfont.inject.CspPolicy;
import com.crimsonwall.crimsonfont.inject.FontInjector;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import javax.xml.parsers.DocumentBuilderFactory;
import org.apache.commons.configuration.PropertiesConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.parosproxy.paros.core.proxy.ProxyListener;
import org.parosproxy.paros.extension.ExtensionHook;
import org.parosproxy.paros.network.HttpMessage;
import org.parosproxy.paros.network.HttpRequestHeader;
import org.parosproxy.paros.network.HttpResponseHeader;
import org.zaproxy.zap.network.HttpSenderListener;

/** Coverage for browser-bound HTML rewriting, CSP handling, cache headers and font binaries. */
class FontProxyListenerTest {

    private static final String HTML =
            "<html><head><title>t</title></head><body><p>hi</p></body></html>";

    private ExtensionCrimsonFont extension;
    private CrimsonFontParam param;
    private FontAssetService assets;
    private FontProxyListener listener;

    @BeforeEach
    void setUp() {
        extension = new ExtensionCrimsonFont();
        extension.hook(new ExtensionHook(null, null));
        param = extension.getParam();
        param.load(new PropertiesConfiguration());
        param.setEnabled(true);
        param.setFamily("TestFont");
        param.setSourceType(SourceType.LOCAL);
        param.setSourceUrl("");
        param.setCspMode(CspMode.RELAX);
        param.setInjectScript(false);
        param.setRevealHiddenText(false);
        param.setNetworkFontReplacement(true);
        param.setSkipAttachments(false);
        param.setScopeMode(ScopeMode.ALL);
        param.setExcludePatterns("");
        assets = new FontAssetService(url -> FetchResult.failure("no network in tests"));
        listener = new FontProxyListener(extension, assets);
    }

    private static HttpMessage response(String url, String... headers) throws Exception {
        HttpRequestHeader request =
                new HttpRequestHeader(
                        "GET " + url + " HTTP/1.1\r\nHost: example.com\r\nAccept: text/html\r\n\r\n");
        HttpMessage msg = new HttpMessage(request);
        StringBuilder raw = new StringBuilder("HTTP/1.1 200 OK\r\n");
        for (String header : headers) {
            raw.append(header).append("\r\n");
        }
        raw.append("\r\n");
        msg.setResponseHeader(new HttpResponseHeader(raw.toString()));
        return msg;
    }

    private void receive(HttpMessage msg) {
        listener.onHttpResponseReceive(msg);
    }

    @Test
    void listenerIsAProxyListenerOrderedAfterHistoryAndPassiveScan() {
        assertTrue(listener instanceof ProxyListener);
        assertFalse(listener instanceof HttpSenderListener);
        assertTrue(listener.getArrangeableListenerOrder() > 5001);
    }

    @Test
    void replacesFontsInHtmlRelaxesCspAndDropsCacheValidators() throws Exception {
        HttpMessage msg =
                response(
                        "https://example.com/page.html",
                        "Content-Type: text/html; charset=UTF-8",
                        "Content-Length: 4",
                        "Content-Security-Policy: default-src 'self'; script-src 'self'",
                        "Content-Security-Policy-Report-Only: default-src 'none'",
                        "ETag: \"abc\"",
                        "Last-Modified: Wed, 21 Oct 2015 07:28:00 GMT",
                        "Cache-Control: max-age=3600",
                        "Content-MD5: stale");
        msg.setResponseBody(HTML);

        receive(msg);

        String body = msg.getResponseBody().toString();
        assertTrue(body.contains("data-crimsonfont=\"1\""), body);
        assertFalse(body.contains("<script data-crimsonfont"), "script injection is disabled");
        assertEquals(
                msg.getResponseBody().length(),
                msg.getResponseHeader().getContentLength(),
                "Content-Length has to describe the body that is sent");
        assertNull(msg.getResponseHeader().getHeader("ETag"));
        assertNull(msg.getResponseHeader().getHeader("Last-Modified"));
        assertNull(msg.getResponseHeader().getHeader("Content-MD5"));
        assertEquals("no-store, no-cache, must-revalidate", msg.getResponseHeader().getHeader("Cache-Control"));

        String csp = msg.getResponseHeader().getHeader("Content-Security-Policy");
        assertNotNull(csp);
        assertTrue(csp.contains("style-src 'self' 'sha256-"), csp);
        assertTrue(csp.contains("script-src 'self'"), csp);
        assertTrue(csp.contains("default-src 'self'"), csp);
        assertEquals(
                "default-src 'none'",
                msg.getResponseHeader().getHeader("Content-Security-Policy-Report-Only"),
                "Report-Only must never be modified");
    }

    @Test
    void relaxModeAddsStyleAndScriptHashesToCspMetaTag() throws Exception {
        param.setInjectScript(true);
        String html =
                "<html><head>"
                        + "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'self'\">"
                        + "<meta http-equiv=\"Content-Security-Policy-Report-Only\" content=\"default-src 'none'\">"
                        + "<script>var keep = '<meta http-equiv=\"Content-Security-Policy\" content=\"x\">';</script>"
                        + "</head><body>hi</body></html>";
        HttpMessage msg = response("https://example.com/", "Content-Type: text/html; charset=UTF-8");
        msg.setResponseBody(html);

        receive(msg);

        String body = msg.getResponseBody().toString();
        assertTrue(body.contains("style-src 'self' 'sha256-"), body);
        assertTrue(body.contains("script-src 'self' 'sha256-"), body);
        assertTrue(body.contains("Content-Security-Policy-Report-Only\" content=\"default-src 'none'\""), body);
        assertTrue(body.contains("var keep = '<meta http-equiv=\"Content-Security-Policy\" content=\"x\">'"), body);
        assertTrue(body.contains("REVEAL=false"), body);
    }

    @Test
    void stripModeRemovesEnforcingCspHeadersAndMetaButKeepsReportOnly() throws Exception {
        param.setCspMode(CspMode.STRIP);
        HttpMessage msg =
                response(
                        "https://example.com/",
                        "Content-Type: text/html; charset=UTF-8",
                        "Content-Security-Policy: style-src 'self'",
                        "Content-Security-Policy-Report-Only: default-src 'self'");
        msg.setResponseBody(
                "<html><head>"
                        + "<meta http-equiv=\"Content-Security-Policy\" content=\"style-src 'self'\">"
                        + "<meta http-equiv=\"Content-Security-Policy-Report-Only\" content=\"default-src 'self'\">"
                        + "</head><body>x</body></html>");

        receive(msg);

        String body = msg.getResponseBody().toString();
        assertFalse(body.contains("http-equiv=\"Content-Security-Policy\""), body);
        assertTrue(body.contains("Content-Security-Policy-Report-Only"), body);
        assertNull(msg.getResponseHeader().getHeader("Content-Security-Policy"));
        assertEquals(
                "default-src 'self'",
                msg.getResponseHeader().getHeader("Content-Security-Policy-Report-Only"));
    }

    @Test
    void leaveModeDoesNotChangeCspButStillInjects() throws Exception {
        param.setCspMode(CspMode.LEAVE);
        param.setInjectScript(false);
        String meta = "<meta http-equiv=\"Content-Security-Policy\" content=\"style-src 'self'\">";
        HttpMessage msg =
                response(
                        "https://example.com/",
                        "Content-Type: text/html; charset=UTF-8",
                        "Content-Security-Policy: style-src 'self'");
        msg.setResponseBody("<html><head>" + meta + "</head><body>x</body></html>");

        receive(msg);

        assertTrue(msg.getResponseBody().toString().contains("data-crimsonfont"));
        assertTrue(msg.getResponseBody().toString().contains(meta));
        assertEquals("style-src 'self'", msg.getResponseHeader().getHeader("Content-Security-Policy"));
    }

    @Test
    void ignoresNonHtmlResponsesEvenWhenAParameterMentionsHtml() throws Exception {
        HttpMessage json =
                response(
                        "https://example.com/api",
                        "Content-Type: application/json; profile=\"text/html\"");
        json.setResponseBody("{\"a\":\"<html><head></head></html>\"}");
        receive(json);
        assertEquals("{\"a\":\"<html><head></head></html>\"}", json.getResponseBody().toString());
    }

    @Test
    void skipsAttachmentsOnlyWhenConfigured() throws Exception {
        String html = "<!DOCTYPE html><html><head></head><body>x</body></html>";
        param.setSkipAttachments(true);
        HttpMessage skipped =
                response(
                        "https://example.com/download.html",
                        "Content-Type: text/html",
                        "Content-Disposition: attachment; filename=\"x.html\"");
        skipped.setResponseBody(html);
        receive(skipped);
        assertFalse(skipped.getResponseBody().toString().contains("data-crimsonfont"));

        param.setSkipAttachments(false);
        HttpMessage rewritten =
                response(
                        "https://example.com/download.html",
                        "Content-Type: text/html",
                        "Content-Disposition: attachment; filename=\"x.html\"");
        rewritten.setResponseBody(html);
        receive(rewritten);
        assertTrue(rewritten.getResponseBody().toString().contains("data-crimsonfont"));
    }

    @Test
    void xhtmlWithExternalStylesheetStaysWellFormedAndRelaxed() throws Exception {
        param.setFamily("Roboto");
        param.setSourceType(SourceType.STYLESHEET);
        param.setSourceUrl("https://fonts.googleapis.com/css2?family=Roboto&display=swap");
        param.setInjectScript(true);
        String xhtml =
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                        + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>t</title></head>"
                        + "<body>hi</body></html>";
        HttpMessage msg =
                response(
                        "https://example.com/",
                        "Content-Type: application/xhtml+xml; charset=UTF-8",
                        "Content-Security-Policy: default-src 'self'");
        msg.setResponseBody(xhtml);

        receive(msg);

        String body = msg.getResponseBody().toString();
        DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        assertTrue(body.contains("@import url(\"/__crimsonfont__/style.css?u="), body);
        String csp = msg.getResponseHeader().getHeader("Content-Security-Policy");
        assertTrue(csp.contains("style-src 'self'"), csp);
        assertTrue(csp.contains("font-src 'self'"), csp);
        assertTrue(csp.contains("script-src 'self'"), csp);
    }

    @Test
    void replacesFontBinaryInNetworkReplacementMode() throws Exception {
        String fontUrl = "https://example.com/font.woff2";
        byte[] chosen = new byte[] {'w', 'O', 'F', '2', 9, 8, 7, 6};
        FontAssetService fontAssets =
                new FontAssetService(
                        url ->
                                new FetchResult(
                                        200,
                                        "font/woff2",
                                        Map.of(),
                                        new byte[] {'w', 'O', 'F', '2', 1, 2, 3, 4},
                                        ""));
        FontProxyListener fontListener = new FontProxyListener(extension, fontAssets);
        param.setFamily("Roboto");
        param.setSourceType(SourceType.FONT_FILE);
        param.setSourceUrl(fontUrl);
        param.setNetworkFontReplacement(true);
        HttpMessage msg =
                response(
                        "https://example.com/fonts/other.woff2?a=1",
                        "Content-Type: font/woff2",
                        "Content-Length: 8",
                        "ETag: \"font\"");
        msg.setResponseBody(chosen);

        fontListener.onHttpResponseReceive(msg);

        assertArrayEquals(new byte[] {'w', 'O', 'F', '2', 1, 2, 3, 4}, msg.getResponseBody().getContent());
        assertEquals("font/woff2", msg.getResponseHeader().getHeader("Content-Type"));
        assertEquals(msg.getResponseBody().length(), msg.getResponseHeader().getContentLength());
        assertNull(msg.getResponseHeader().getHeader("ETag"));
        assertTrue(
                extension.getModificationLog().entries().stream()
                        .anyMatch(
                                e ->
                                        e.outcome() == ModificationLog.Outcome.MODIFIED
                                                && "font".equals(e.reason())));
    }

    @Test
    void inspectsFontBinaryBeforeReplacingIt() throws Exception {
        String fontUrl = "https://example.com/font.woff2";
        FontAssetService fontAssets =
                new FontAssetService(
                        url ->
                                new FetchResult(
                                        200,
                                        "font/woff2",
                                        Map.of(),
                                        new byte[] {'w', 'O', 'F', '2', 1, 2, 3, 4},
                                        ""));
        FontProxyListener fontListener = new FontProxyListener(extension, fontAssets);
        param.setFamily("Roboto");
        param.setSourceType(SourceType.FONT_FILE);
        param.setSourceUrl(fontUrl);
        param.setNetworkFontReplacement(true);
        HttpMessage msg =
                response("https://example.com/fonts/original.woff2", "Content-Type: font/woff2");
        msg.setResponseBody(new byte[] {'w', 'O', 'F', '2', 0, 0, 0, 0, 0, 0, 0, 0});

        fontListener.onHttpResponseReceive(msg);

        assertTrue(
                extension.getModificationLog().entries().stream()
                        .anyMatch(
                                e ->
                                        e.outcome() == ModificationLog.Outcome.FINDING
                                                && "font-binary".equals(e.reason())
                                                && e.detail().contains("WOFF2")),
                extension.getModificationLog().entries().toString());
    }

    @Test
    void doesNotReplaceFontBinaryForLocalSourceOrUnsupportedEncoding() throws Exception {
        param.setFamily("TestFont");
        param.setSourceType(SourceType.LOCAL);
        param.setSourceUrl("");
        byte[] original = new byte[] {'w', 'O', 'F', '2', 5, 5, 5, 5};
        HttpMessage local =
                response("https://example.com/font.woff2", "Content-Type: font/woff2");
        local.setResponseBody(original);
        receive(local);
        assertArrayEquals(original, local.getResponseBody().getContent());

        String fontUrl = "https://example.com/font.woff2";
        FontAssetService fontAssets =
                new FontAssetService(
                        url ->
                                new FetchResult(
                                        200,
                                        "font/woff2",
                                        Map.of(),
                                        new byte[] {'w', 'O', 'F', '2', 1, 2, 3, 4},
                                        ""));
        FontProxyListener fontListener = new FontProxyListener(extension, fontAssets);
        param.setSourceType(SourceType.FONT_FILE);
        param.setSourceUrl(fontUrl);
        HttpMessage br =
                response(
                        "https://example.com/font.woff2",
                        "Content-Type: font/woff2",
                        "Content-Encoding: br");
        br.setResponseBody(original);
        fontListener.onHttpResponseReceive(br);
        assertArrayEquals(original, br.getResponseBody().getContent());
        assertTrue(
                extension.getModificationLog().entries().stream()
                        .anyMatch(e -> "font-encoding".equals(e.reason())));
    }

    @Test
    void stripsConditionalRequestHeadersForHtmlRequests() throws Exception {
        HttpMessage msg =
                response("https://example.com/page", "Content-Type: text/html; charset=UTF-8");
        msg.getRequestHeader().setHeader("If-None-Match", "\"abc\"");
        msg.getRequestHeader().setHeader("If-Modified-Since", "Wed, 21 Oct 2015 07:28:00 GMT");
        listener.onHttpRequestSend(msg);
        assertNull(msg.getRequestHeader().getHeader("If-None-Match"));
        assertNull(msg.getRequestHeader().getHeader("If-Modified-Since"));

        HttpMessage api =
                response("https://example.com/api", "Content-Type: application/json");
        api.getRequestHeader().setHeader("Accept", "application/json");
        api.getRequestHeader().setHeader("If-None-Match", "\"keep\"");
        listener.onHttpRequestSend(api);
        assertEquals("\"keep\"", api.getRequestHeader().getHeader("If-None-Match"));
    }

    @Test
    void excludePatternsAndScopeAreHonoured() throws Exception {
        param.setExcludePatterns("^https://example\\.com/private/");
        HttpMessage excluded =
                response("https://example.com/private/page", "Content-Type: text/html; charset=UTF-8");
        excluded.setResponseBody(HTML);
        receive(excluded);
        assertFalse(excluded.getResponseBody().toString().contains("data-crimsonfont"));

        HttpMessage included =
                response("https://example.com/public/page", "Content-Type: text/html; charset=UTF-8");
        included.setResponseBody(HTML);
        receive(included);
        assertTrue(included.getResponseBody().toString().contains("data-crimsonfont"));
    }

    @Test
    void pageWithMarkerTextIsStillModifiedAndOldBlockIsReplaced() throws Exception {
        String html =
                "<html><head></head><body><code>data-crimsonfont</code></body></html>";
        HttpMessage msg = response("https://example.com/", "Content-Type: text/html; charset=UTF-8");
        msg.setResponseBody(html);
        receive(msg);
        String once = msg.getResponseBody().toString();
        assertTrue(once.contains("<style data-crimsonfont=\"1\""), once);

        param.setFamily("OtherFont");
        HttpMessage second = response("https://example.com/", "Content-Type: text/html; charset=UTF-8");
        second.setResponseBody(once);
        receive(second);
        String twice = second.getResponseBody().toString();
        assertTrue(twice.contains("OtherFont"), twice);
        assertFalse(twice.contains("TestFont"), twice);
        assertEquals(1, twice.split("data-crimsonfont=\"1\"", -1).length - 1);
    }

    @Test
    void onlyProxyTrafficIsHandledByDesign() {
        // The listener is a ProxyListener, so HttpSender-based spider/scanner/fuzzer/AJAX traffic
        // never reaches it; this test documents the architectural guarantee.
        assertTrue(listener instanceof ProxyListener);
        assertFalse(listener instanceof HttpSenderListener);
    }

    @Test
    void doesNotModifyBodiesThatWouldBeReEncoded() throws Exception {
        HttpMessage msg =
                response(
                        "https://example.com/",
                        "Content-Type: text/html; charset=UTF-8");
        byte[] sent =
                "<html><head></head><body>caf\u00e9</body></html>".getBytes(StandardCharsets.ISO_8859_1);
        msg.getResponseBody().setCharset("UTF-8");
        msg.getResponseBody().setBody(sent);

        receive(msg);

        assertArrayEquals(sent, msg.getResponseBody().getContent());
        assertFalse(msg.getResponseBody().toString().contains("data-crimsonfont"));
        assertTrue(
                extension.getModificationLog().entries().stream()
                        .anyMatch(e -> "charset".equals(e.reason())));
    }

    @Test
    void doesNotModifyPagesWithoutACharsetThatAreNotUtf8() throws Exception {
        HttpMessage msg = response("https://example.com/", "Content-Type: text/html");
        byte[] sent =
                "<html><head></head><body>caf\u00e9</body></html>".getBytes(StandardCharsets.ISO_8859_1);
        msg.getResponseBody().setBody(sent);

        receive(msg);

        assertArrayEquals(sent, msg.getResponseBody().getContent());
    }

    @Test
    void modifiesPagesThatDeclareTheirCharsetInTheDocument() throws Exception {
        HttpMessage msg = response("https://example.com/", "Content-Type: text/html");
        byte[] sent =
                "<html><head><meta charset=\"utf-8\"></head><body>caf\u00e9</body></html>"
                        .getBytes(StandardCharsets.UTF_8);
        msg.getResponseBody().setBody(sent);

        receive(msg);

        String body = msg.getResponseBody().toString();
        assertTrue(body.contains("data-crimsonfont"), body);
        assertTrue(body.contains("<meta charset=\"utf-8\">"), body);
        assertTrue(body.contains("caf\u00e9"), body);
    }

    @Test
    void modifiesPagesThatRoundTripLosslessly() throws Exception {
        HttpMessage msg =
                response(
                        "https://example.com/",
                        "Content-Type: text/html; charset=ISO-8859-1");
        byte[] sent =
                "<html><head></head><body>caf\u00e9</body></html>".getBytes(StandardCharsets.ISO_8859_1);
        msg.getResponseBody().setCharset("ISO-8859-1");
        msg.getResponseBody().setBody(sent);

        receive(msg);

        assertTrue(msg.getResponseBody().toString().contains("data-crimsonfont"));
        String written = new String(msg.getResponseBody().getContent(), StandardCharsets.ISO_8859_1);
        assertTrue(written.contains("caf\u00e9"));
        assertTrue(written.contains("<body>caf\u00e9</body></html>"), written);
    }

    @Test
    void recompressesGzippedResponses() throws Exception {
        HttpMessage msg =
                response(
                        "https://example.com/",
                        "Content-Type: text/html; charset=UTF-8",
                        "Content-Encoding: gzip");
        msg.setResponseBody(HTML);

        receive(msg);

        assertFalse(msg.getResponseBody().hasContentEncodingErrors());
        assertEquals("gzip", msg.getResponseHeader().getHeader("Content-Encoding"));
        assertTrue(msg.getResponseBody().toString().contains("data-crimsonfont"));
        assertEquals(
                msg.getResponseBody().length(),
                msg.getResponseHeader().getContentLength());
    }

    @Test
    void leavesBodiesItCannotDecodeAlone() throws Exception {
        HttpMessage msg =
                response(
                        "https://example.com/",
                        "Content-Type: text/html; charset=UTF-8",
                        "Content-Encoding: gzip");
        byte[] sent =
                "<html><head></head><body>not gzip at all</body></html>"
                        .getBytes(StandardCharsets.UTF_8);
        HttpMessage.setContentEncodings(msg.getResponseHeader(), msg.getResponseBody());
        msg.getResponseBody().setBody(sent);
        msg.getResponseBody().toString();
        assertTrue(msg.getResponseBody().hasContentEncodingErrors());

        receive(msg);

        assertArrayEquals(sent, msg.getResponseBody().getContent());
    }

    @Test
    void revealHiddenTextAddsScriptAndCss() throws Exception {
        param.setRevealHiddenText(true);
        StringBuilder big = new StringBuilder("<html><head></head><body>");
        for (int i = 0; i < 100; i++) {
            big.append("<p style=\"color:transparent\">hidden ").append(i).append("</p>");
        }
        big.append("</body></html>");
        HttpMessage msg = response("https://example.com/", "Content-Type: text/html; charset=UTF-8");
        msg.setResponseBody(big.toString());
        receive(msg);
        String body = msg.getResponseBody().toString();
        assertTrue(body.contains("REVEAL=true"), body);
        assertTrue(body.contains(".crimsonfont-revealed"), body);
    }

    @Test
    void tooLargeBodyIsSkippedAndLogged() throws Exception {
        HttpMessage msg = response("https://example.com/", "Content-Type: text/html; charset=UTF-8");
        byte[] big = new byte[FontProxyListener.MAX_BODY_SIZE + 1];
        java.util.Arrays.fill(big, (byte) ' ');
        msg.setResponseBody(big);
        receive(msg);
        assertEquals(FontProxyListener.MAX_BODY_SIZE + 1, msg.getResponseBody().length());
        assertTrue(
                extension.getModificationLog().entries().stream()
                        .anyMatch(e -> "too-large".equals(e.reason())));
    }

    @Test
    void cspRelaxHashMatchesInjectedStyleContent() throws Exception {
        HttpMessage msg =
                response(
                        "https://example.com/",
                        "Content-Type: text/html; charset=UTF-8",
                        "Content-Security-Policy: default-src 'self'");
        msg.setResponseBody(HTML);
        receive(msg);
        String body = msg.getResponseBody().toString();
        int start = body.indexOf("/*<![CDATA[*/");
        int end = body.indexOf("</style>");
        assertTrue(start > 0 && end > start);
        String content = body.substring(start, end);
        String hash = "'sha256-" + FontInjector.sha256Base64(content) + "'";
        assertEquals(
                CspPolicy.sha256Source(content),
                hash);
        assertTrue(
                msg.getResponseHeader().getHeader("Content-Security-Policy").contains(hash),
                msg.getResponseHeader().getHeader("Content-Security-Policy"));
    }
}
