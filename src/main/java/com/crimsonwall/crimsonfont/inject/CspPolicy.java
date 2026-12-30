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
package com.crimsonwall.crimsonfont.inject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Minimal Content-Security-Policy editor.
 *
 * <p>The "relax" mode keeps every existing directive and only adds the hash of the injected
 * style/script and the origin of the locally served font/stylesheet. Report-Only policies are never
 * blocking and are left alone by the caller.
 */
public final class CspPolicy {

    private CspPolicy() {}

    private static final class Directive {
        private final String name;
        private final List<String> sources;

        private Directive(String name, List<String> sources) {
            this.name = name;
            this.sources = new ArrayList<>(sources);
        }
    }

    /**
     * Adds the supplied style/script hashes and style/font origins to a CSP policy.
     *
     * @param policy one CSP policy (no comma-separated policy list)
     * @param styleHashes SHA-256 hashes of the injected style text nodes
     * @param scriptHashes SHA-256 hashes of the injected script text nodes
     * @param styleOrigins origins needed in style-src (for example {@code 'self'})
     * @param fontOrigins origins needed in font-src (for example {@code 'self'})
     * @return the relaxed policy, or the original policy when no directive restricts the resource
     */
    public static String relax(
            String policy,
            Collection<String> styleHashes,
            Collection<String> scriptHashes,
            Collection<String> styleOrigins,
            Collection<String> fontOrigins) {
        if (policy == null || policy.trim().isEmpty()) {
            return policy;
        }
        String[] policyParts = policy.split(",", -1);
        StringBuilder whole = new StringBuilder(policy.length() + 128);
        for (int p = 0; p < policyParts.length; p++) {
            if (p > 0) {
                whole.append(',');
            }
            whole.append(relaxSingle(policyParts[p], styleHashes, scriptHashes, styleOrigins, fontOrigins));
        }
        return whole.toString();
    }

    private static String relaxSingle(
            String policy,
            Collection<String> styleHashes,
            Collection<String> scriptHashes,
            Collection<String> styleOrigins,
            Collection<String> fontOrigins) {
        if (policy == null || policy.trim().isEmpty()) {
            return policy;
        }
        String trimmed = policy.trim();
        int lead = policy.indexOf(trimmed);
        String leading = lead < 0 ? "" : policy.substring(0, lead);
        String trailing = lead < 0 ? "" : policy.substring(lead + trimmed.length());

        List<Directive> directives = parseDirectives(trimmed);
        if (directives.isEmpty()) {
            return policy;
        }

        Set<String> styleAdditions = new LinkedHashSet<>();
        styleAdditions.addAll(styleOrigins);
        styleAdditions.addAll(styleHashes);
        applyDirective(directives, "style-src-elem", "style-src", styleAdditions);

        if (scriptHashes != null && !scriptHashes.isEmpty()) {
            Set<String> scriptAdditions = new LinkedHashSet<>(scriptHashes);
            applyDirective(directives, "script-src-elem", "script-src", scriptAdditions);
        }

        if (fontOrigins != null && !fontOrigins.isEmpty()) {
            Set<String> fontAdditions = new LinkedHashSet<>(fontOrigins);
            applyDirective(directives, "font-src", "font-src", fontAdditions);
        }

        StringBuilder out = new StringBuilder(trimmed.length() + 64);
        for (int i = 0; i < directives.size(); i++) {
            if (i > 0) {
                out.append(';');
            }
            Directive d = directives.get(i);
            out.append(d.name);
            for (String source : d.sources) {
                out.append(' ').append(source);
            }
        }
        return leading + out + trailing;
    }

    private static List<Directive> parseDirectives(String policy) {
        List<Directive> directives = new ArrayList<>();
        for (String part : policy.split(";")) {
            String text = part.trim();
            if (text.isEmpty()) {
                continue;
            }
            String[] tokens = text.split("\\s+");
            if (tokens.length == 0 || tokens[0].isEmpty()) {
                continue;
            }
            String name = tokens[0].toLowerCase(Locale.ROOT);
            List<String> sources = new ArrayList<>();
            for (int i = 1; i < tokens.length; i++) {
                sources.add(tokens[i]);
            }
            directives.add(new Directive(name, sources));
        }
        return directives;
    }

    private static void applyDirective(
            List<Directive> directives,
            String preferredName,
            String fallbackName,
            Set<String> additions) {
        if (additions == null || additions.isEmpty()) {
            return;
        }
        Directive target = find(directives, preferredName);
        if (target == null && !preferredName.equals(fallbackName)) {
            target = find(directives, fallbackName);
        }
        if (target == null) {
            Directive defaultSrc = find(directives, "default-src");
            if (defaultSrc == null) {
                // No directive restricts this resource type, so there is nothing to relax.
                return;
            }
            List<String> copied = new ArrayList<>();
            for (String source : defaultSrc.sources) {
                if (!"'none'".equalsIgnoreCase(source)) {
                    copied.add(source);
                }
            }
            if (copied.isEmpty() && !defaultSrc.sources.contains("'none'")) {
                return;
            }
            target = new Directive(fallbackName, copied);
            directives.add(target);
        }
        for (String addition : additions) {
            addSource(target, addition);
        }
    }

    private static Directive find(List<Directive> directives, String name) {
        for (Directive d : directives) {
            if (d.name.equals(name)) {
                return d;
            }
        }
        return null;
    }

    private static boolean allowsInline(Directive directive) {
        boolean inline = false;
        for (String source : directive.sources) {
            String lower = source.toLowerCase(Locale.ROOT);
            if (lower.startsWith("'nonce-") || lower.startsWith("'sha")) {
                return false;
            }
            inline = inline || lower.equals("'unsafe-inline'");
        }
        return inline;
    }

    private static void addSource(Directive directive, String source) {
        if (source == null || source.isBlank()) {
            return;
        }
        // A hash or nonce makes the browser ignore 'unsafe-inline'. Inline code is allowed
        // already, so a hash would only break the inline code of the page.
        if (source.startsWith("'sha256-") && allowsInline(directive)) {
            return;
        }
        directive.sources.removeIf(s -> "'none'".equalsIgnoreCase(s));
        for (String existing : directive.sources) {
            if (existing.equalsIgnoreCase(source)) {
                return;
            }
        }
        directive.sources.add(source);
    }

    /** Returns a {@code 'sha256-...'} source expression for an injected text node. */
    public static String sha256Source(String content) {
        return "'sha256-" + FontInjector.sha256Base64(content) + "'";
    }

    /** Returns the origin expression for a URL, or {@code 'self'} for a document-relative path. */
    public static String originFor(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String trimmed = url.trim();
        if (trimmed.startsWith("/")) {
            return "'self'";
        }
        try {
            java.net.URI uri = java.net.URI.create(trimmed);
            String scheme = uri.getScheme();
            String host = uri.getHost();
            if (scheme == null || host == null) {
                return null;
            }
            String origin = scheme.toLowerCase(Locale.ROOT) + "://" + host;
            if (uri.getPort() > 0) {
                origin += ":" + uri.getPort();
            }
            return origin;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
