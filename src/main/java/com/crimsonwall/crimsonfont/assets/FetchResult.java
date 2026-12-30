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

import java.util.Locale;
import java.util.Map;

/**
 * Result of a server-side resource fetch.
 *
 * @param statusCode HTTP status code, or 0 on a transport error
 * @param contentType response Content-Type, lower-case, or empty
 * @param headers response headers (lower-case names)
 * @param body response bytes
 * @param error error message, or empty
 */
public record FetchResult(
        int statusCode,
        String contentType,
        Map<String, String> headers,
        byte[] body,
        String error) {

    public FetchResult {
        contentType = contentType == null ? "" : contentType;
        headers = headers == null ? Map.of() : Map.copyOf(headers);
        body = body == null ? new byte[0] : body.clone();
        error = error == null ? "" : error;
    }

    /** Creates a successful result. */
    public static FetchResult ok(int statusCode, String contentType, Map<String, String> headers, byte[] body) {
        return new FetchResult(statusCode, contentType, headers, body, "");
    }

    /** Creates a failed result. */
    public static FetchResult failure(String error) {
        return new FetchResult(0, "", Map.of(), new byte[0], error);
    }

    /** Returns whether the response is a usable 2xx response without transport error. */
    public boolean isUsable() {
        return error.isEmpty() && statusCode >= 200 && statusCode < 300 && body.length > 0;
    }

    /** Returns a response header value or {@code null}. */
    public String header(String name) {
        if (name == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    /** Returns the media type part of the content type, lower-case. */
    public String mediaType() {
        int semi = contentType.indexOf(';');
        return (semi < 0 ? contentType : contentType.substring(0, semi)).trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public byte[] body() {
        return body.clone();
    }
}
