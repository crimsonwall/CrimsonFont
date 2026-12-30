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
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.ExtensionCrimsonFont;
import com.crimsonwall.crimsonfont.config.CrimsonFontParam;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import org.apache.commons.configuration.PropertiesConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.parosproxy.paros.extension.ExtensionHook;
import org.parosproxy.paros.network.HttpMessage;
import org.parosproxy.paros.network.HttpRequestHeader;
import org.parosproxy.paros.network.HttpResponseHeader;

/** Tests for the pre-forward remote font request firewall. */
class FontRequestFirewallTest {

    private ExtensionCrimsonFont extension;
    private CrimsonFontParam param;
    private FontRequestFirewall firewall;

    @BeforeEach
    void setUp() {
        extension = new ExtensionCrimsonFont();
        extension.hook(new ExtensionHook(null, null));
        param = extension.getParam();
        param.load(new PropertiesConfiguration());
        param.setEnabled(true);
        param.setBlockRemoteFontRequests(true);
        param.setFamily("TestFont");
        param.setSourceType(SourceType.BUILTIN);
        param.setSourceUrl("builtin:sansbullshit");
        firewall = new FontRequestFirewall(extension, extension.getAssetService());
    }

    private static HttpMessage request(String url, String... headers) throws Exception {
        StringBuilder raw =
                new StringBuilder(
                        "GET " + url + " HTTP/1.1\r\nHost: example.com\r\n");
        for (String h : headers) {
            raw.append(h).append("\r\n");
        }
        raw.append("\r\n");
        HttpMessage msg = new HttpMessage(new HttpRequestHeader(raw.toString()));
        msg.setResponseHeader(new HttpResponseHeader("HTTP/1.1 200 OK\r\n\r\n"));
        return msg;
    }

    @Test
    void blocksFontFetchAndServesReplacementBytesWithoutForwarding() throws Exception {
        HttpMessage msg =
                request(
                        "https://cdn.example/fonts/weird.woff2?token=abc",
                        "Sec-Fetch-Dest: font");
        assertTrue(firewall.onHttpRequestSend(msg));
        assertEquals(200, msg.getResponseHeader().getStatusCode());
        assertEquals("font/ttf", msg.getResponseHeader().getHeader("Content-Type"));
        assertTrue(msg.getResponseBody().length() > 1000);
        assertEquals("*", msg.getResponseHeader().getHeader("Access-Control-Allow-Origin"));
        assertTrue(
                extension.getModificationLog().entries().stream()
                        .anyMatch(
                                e ->
                                        "font-request".equals(e.reason())
                                                && e.uri().contains("cdn.example/fonts/weird.woff2")));
    }

    @Test
    void detectsFontRequestByAcceptOrExtensionAndIgnoresNormalRequests() throws Exception {
        assertTrue(
                firewall.onHttpRequestSend(
                        request("https://example.com/asset", "Accept: font/woff2")));
        assertTrue(
                firewall.onHttpRequestSend(
                        request("https://example.com/fonts/site.ttf", "Accept: */*")));
        assertFalse(
                firewall.onHttpRequestSend(
                        request("https://example.com/page.html", "Accept: text/html")));
        assertFalse(
                firewall.onHttpRequestSend(
                        request(
                                "https://example.com/__crimsonfont__/font.ttf?b=sansbullshit",
                                "Sec-Fetch-Dest: font")));
    }

    @Test
    void canBeDisabledExcludedAndReturns204WhenNoReplacementBytesExist() throws Exception {
        param.setBlockRemoteFontRequests(false);
        assertFalse(
                firewall.onHttpRequestSend(
                        request("https://cdn.example/f.woff2", "Sec-Fetch-Dest: font")));
        param.setBlockRemoteFontRequests(true);

        param.setExcludePatterns("^https://cdn\\.example/");
        assertFalse(
                firewall.onHttpRequestSend(
                        request("https://cdn.example/f.woff2", "Sec-Fetch-Dest: font")));
        param.setExcludePatterns("");

        param.setSourceType(SourceType.LOCAL);
        param.setSourceUrl("");
        HttpMessage msg =
                request("https://cdn.example/f.woff2", "Sec-Fetch-Dest: font");
        assertTrue(firewall.onHttpRequestSend(msg));
        assertEquals(204, msg.getResponseHeader().getStatusCode());
        assertEquals(0, msg.getResponseBody().length());
    }
}
