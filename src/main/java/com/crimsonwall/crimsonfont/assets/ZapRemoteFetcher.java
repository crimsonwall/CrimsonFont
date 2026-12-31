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

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;
import org.apache.commons.httpclient.URI;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.parosproxy.paros.network.HttpHeaderField;
import org.parosproxy.paros.network.HttpMessage;
import org.parosproxy.paros.network.HttpSender;
import org.zaproxy.zap.network.HttpRequestConfig;

/**
 * Fetches remote fonts/stylesheets through ZAP's {@link HttpSender}, so proxy chain, TLS
 * certificates and timeouts follow ZAP's connection settings. The request is not sent through the
 * local proxy listener chain and is not recorded in history.
 */
public final class ZapRemoteFetcher implements RemoteFetcher {

    private static final Logger LOGGER = LogManager.getLogger(ZapRemoteFetcher.class);

    private static final int TIMEOUT_MS = 10_000;
    private static final int MAX_BYTES = 5_000_000;

    /** Browser-like UA so Google Fonts returns modern woff2 CSS rather than an empty response. */
    private static final String USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/124.0 Safari/537.36 CrimsonFont/2";

    // Reads the file and removes the content encoding. Returns null when the data is too large.
    private static byte[] readLimited(Path file, String encoding) throws IOException {
        String name = encoding == null ? "" : encoding.trim().toLowerCase(java.util.Locale.ROOT);
        try (InputStream raw = Files.newInputStream(file);
                InputStream in =
                        switch (name) {
                            case "", "identity" -> raw;
                            case "gzip" -> new GZIPInputStream(raw);
                            case "deflate" -> new InflaterInputStream(raw);
                            default -> throw new IOException("unsupported encoding: " + name);
                        }) {
            byte[] body = in.readNBytes(MAX_BYTES + 1);
            return body.length > MAX_BYTES ? null : body;
        }
    }

    @Override
    public FetchResult fetch(String url) {
        try {
            HttpMessage msg = new HttpMessage(new URI(url, true));
            msg.getRequestHeader().setHeader("User-Agent", USER_AGENT);
            msg.getRequestHeader().setHeader("Accept", "*/*");
            msg.getRequestHeader().setHeader("Accept-Encoding", "identity");
            HttpSender sender = new HttpSender(HttpSender.MANUAL_REQUEST_INITIATOR);
            // Never leak ZAP session cookies or user auth headers to a font/stylesheet host.
            sender.setUseCookies(false);
            sender.setRemoveUserDefinedAuthHeaders(true);
            HttpRequestConfig config =
                    HttpRequestConfig.builder()
                            .setFollowRedirects(true)
                            // A redirect must not lead ZAP to an internal address.
                            .setRedirectionValidator(
                                    target -> FontAssetService.isSafeRedirect(target, url))
                            .setNotifyListeners(false)
                            .setSoTimeout(TIMEOUT_MS)
                            .build();
            // ZAP writes the body to a file. A very large body then does not fill the memory.
            Path file = Files.createTempFile("crimsonfont-", ".tmp");
            byte[] body;
            try {
                sender.sendAndReceive(msg, config, file);
                body = readLimited(file, msg.getResponseHeader().getHeader("Content-Encoding"));
            } finally {
                Files.deleteIfExists(file);
            }
            int status = msg.getResponseHeader().getStatusCode();
            if (body == null) {
                return FetchResult.failure("response exceeds " + MAX_BYTES + " bytes");
            }
            Map<String, String> headers = new HashMap<>();
            for (HttpHeaderField field : msg.getResponseHeader().getHeaders()) {
                headers.putIfAbsent(field.getName().toLowerCase(java.util.Locale.ROOT), field.getValue());
            }
            return FetchResult.ok(
                    status,
                    msg.getResponseHeader().getHeader("Content-Type"),
                    headers,
                    body);
        } catch (Exception e) {
            LOGGER.debug("Crimson Font could not fetch {}: {}", url, e.getMessage());
            return FetchResult.failure(e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }
}
