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
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Small, linear-time HTML scanner used for all document edits.
 *
 * <p>It is deliberately not a full DOM, but it parses tags with quoted attributes, skips comments,
 * doctypes, processing instructions, CDATA and raw-text elements ({@code script}, {@code style},
 * {@code textarea}, etc.). That prevents the earlier regex bugs where text inside JavaScript or a
 * comment was treated as markup, and it avoids backtracking regexes over untrusted HTML.
 */
public final class HtmlDocument {

    /** Marker attribute written on the injected style (value {@code 1}) and script elements. */
    public static final String MARKER_ATTRIBUTE = "data-crimsonfont";

    private static final Set<String> RAW_TEXT_ELEMENTS =
            Set.of(
                    "script",
                    "style",
                    "textarea",
                    "title",
                    "xmp",
                    "iframe",
                    "noembed",
                    "noframes",
                    "noscript",
                    "template",
                    "plaintext");

    private static final Set<String> ENFORCING_CSP_EQUIV =
            Set.of(
                    "content-security-policy",
                    "x-content-security-policy",
                    "x-webkit-csp",
                    "webkit-csp");

    private static final Set<String> REPORT_ONLY_CSP_EQUIV =
            Set.of("content-security-policy-report-only");

    private final String html;
    private final List<Tag> tags;
    private final int doctypeEnd;

    /**
     * One HTML attribute.
     *
     * @param name lower-case attribute name
     * @param value decoded attribute value
     * @param rawStart start of the whole attribute in the document
     * @param rawEnd end of the whole attribute in the document
     * @param valueStart start of the value (inside quotes when quoted), or -1 if absent
     * @param valueEnd end of the value (inside quotes when quoted), or -1 if absent
     * @param quote quote character, or 0 when unquoted/absent
     */
    public record Attribute(
            String name,
            String value,
            int rawStart,
            int rawEnd,
            int valueStart,
            int valueEnd,
            char quote) {}

    /**
     * One parsed tag.
     *
     * @param name lower-case tag name
     * @param closing whether it is an end tag
     * @param start start offset in the document
     * @param end end offset (after {@code >}), or document length if unterminated
     * @param attributes attributes keyed by lower-case name
     */
    public record Tag(
            String name, boolean closing, int start, int end, Map<String, Attribute> attributes) {

        /** Returns an attribute value or {@code null}. */
        public String attr(String attrName) {
            Attribute attribute = attributes.get(attrName);
            return attribute == null ? null : attribute.value();
        }

        /** Returns whether the tag carries an attribute. */
        public boolean hasAttr(String attrName) {
            return attributes.containsKey(attrName);
        }
    }

    private HtmlDocument(String html, List<Tag> tags, int doctypeEnd) {
        this.html = html;
        this.tags = tags;
        this.doctypeEnd = doctypeEnd;
    }

    /**
     * Parses a document.
     *
     * @param html the document, may be {@code null}
     * @return the parsed document
     */
    public static HtmlDocument parse(String html) {
        String source = html == null ? "" : html;
        List<Tag> tags = new ArrayList<>();
        int doctypeEnd = -1;
        int n = source.length();
        int i = 0;
        while (i < n) {
            int lt = source.indexOf('<', i);
            if (lt < 0 || lt + 1 >= n) {
                break;
            }
            char next = source.charAt(lt + 1);
            if (next == '!') {
                if (source.startsWith("<!--", lt)) {
                    int end = source.indexOf("-->", lt + 4);
                    i = end < 0 ? n : end + 3;
                    continue;
                }
                if (source.startsWith("<![CDATA[", lt)) {
                    int end = source.indexOf("]]>", lt + 9);
                    i = end < 0 ? n : end + 3;
                    continue;
                }
                int end = scanTagEnd(source, lt + 2);
                if (doctypeEnd < 0 && lt + 9 <= n
                        && source.regionMatches(true, lt, "<!DOCTYPE", 0, 9)) {
                    doctypeEnd = end;
                }
                i = end;
                continue;
            }
            if (next == '?') {
                int end = source.indexOf("?>", lt + 2);
                i = end < 0 ? scanTagEnd(source, lt + 2) : end + 2;
                continue;
            }
            if (next == '/') {
                if (lt + 2 >= n || !isNameStart(source.charAt(lt + 2))) {
                    i = lt + 2;
                    continue;
                }
                int end = scanTagEnd(source, lt + 2);
                String name = readName(source, lt + 2, end);
                tags.add(
                        new Tag(
                                name.toLowerCase(Locale.ROOT),
                                true,
                                lt,
                                end,
                                Collections.emptyMap()));
                i = end;
                continue;
            }
            if (!isNameStart(next)) {
                i = lt + 1;
                continue;
            }

            int cursor = lt + 1;
            int nameEnd = cursor;
            while (nameEnd < n && isNameChar(source.charAt(nameEnd))) {
                nameEnd++;
            }
            String name = source.substring(cursor, nameEnd).toLowerCase(Locale.ROOT);
            int tagEnd = scanTagEnd(source, nameEnd);
            Map<String, Attribute> attributes = new HashMap<>();
            boolean selfClosing = parseAttributes(source, nameEnd, tagEnd, attributes);
            tags.add(new Tag(name, false, lt, tagEnd, attributes));
            i = tagEnd;
            if (RAW_TEXT_ELEMENTS.contains(name) && !selfClosing) {
                i = findRawTextEnd(source, tagEnd, name);
            }
        }
        return new HtmlDocument(source, tags, doctypeEnd);
    }

    /** Returns the parsed tags in document order. */
    public List<Tag> tags() {
        return Collections.unmodifiableList(tags);
    }

    /** Returns the document text. */
    public String html() {
        return html;
    }

    /** Returns whether the document has a real injected style or script element. */
    public boolean isInjected() {
        for (Tag tag : tags) {
            if (!tag.closing() && tag.hasAttr(MARKER_ATTRIBUTE)
                    && ("style".equals(tag.name()) || "script".equals(tag.name()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns where an injection belongs: before the real {@code </head>}, otherwise after
     * {@code <body>}, {@code <html>}, the doctype, or at the start. The position is moved after a
     * real charset declaration when needed and never before a leading BOM.
     */
    public int insertionIndex() {
        int index = -1;
        for (Tag tag : tags) {
            if (tag.closing() && "head".equals(tag.name())) {
                index = tag.start();
                break;
            }
        }
        if (index < 0) {
            for (Tag tag : tags) {
                if (!tag.closing() && "body".equals(tag.name())) {
                    index = tag.end();
                    break;
                }
            }
        }
        if (index < 0) {
            for (Tag tag : tags) {
                if (!tag.closing() && "html".equals(tag.name())) {
                    index = tag.end();
                    break;
                }
            }
        }
        if (index < 0) {
            index = doctypeEnd >= 0 ? doctypeEnd : 0;
        }

        for (Tag tag : tags) {
            if (isCharsetMeta(tag)) {
                if (tag.end() > index) {
                    index = tag.end();
                }
                break;
            }
        }

        if (index == 0 && !html.isEmpty() && html.charAt(0) == '\uFEFF') {
            index = 1;
        }
        return index;
    }

    /** Returns the first real meta charset declaration, or {@code null}. */
    public Tag charsetMeta() {
        for (Tag tag : tags) {
            if (isCharsetMeta(tag)) {
                return tag;
            }
        }
        return null;
    }

    /** Returns whether the tag is a real charset-declaring meta tag. */
    public static boolean isCharsetMeta(Tag tag) {
        if (tag.closing() || !"meta".equals(tag.name())) {
            return false;
        }
        String charset = tag.attr("charset");
        if (charset != null && !charset.trim().isEmpty()) {
            return true;
        }
        String equiv = tag.attr("http-equiv");
        String content = tag.attr("content");
        return equiv != null
                && "content-type".equalsIgnoreCase(equiv.trim())
                && content != null
                && content.toLowerCase(Locale.ROOT).contains("charset");
    }

    /** Returns whether the tag is a real enforcing CSP meta declaration. */
    public static boolean isEnforcingCspMeta(Tag tag) {
        if (tag.closing() || !"meta".equals(tag.name())) {
            return false;
        }
        String equiv = tag.attr("http-equiv");
        return equiv != null
                && ENFORCING_CSP_EQUIV.contains(equiv.trim().toLowerCase(Locale.ROOT));
    }

    /** Returns whether the tag is a real Report-Only CSP meta declaration. */
    public static boolean isReportOnlyCspMeta(Tag tag) {
        if (tag.closing() || !"meta".equals(tag.name())) {
            return false;
        }
        String equiv = tag.attr("http-equiv");
        return equiv != null
                && REPORT_ONLY_CSP_EQUIV.contains(equiv.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * Removes all real enforcing CSP meta tags. Report-Only meta tags are kept. Tags inside
     * comments, scripts or other raw-text elements are not parsed and are never touched.
     */
    public String stripCspMeta() {
        return rewriteCspMetas(policy -> null);
    }

    /**
     * Rewrites every real enforcing CSP meta tag through the function. Returning {@code null}
     * removes the tag; returning the same text leaves it unchanged. Report-Only meta tags are not
     * touched.
     */
    public String rewriteCspMetas(Function<String, String> transform) {
        List<Edit> edits = new ArrayList<>();
        for (Tag tag : tags) {
            if (!isEnforcingCspMeta(tag)) {
                continue;
            }
            Attribute content = tag.attributes().get("content");
            if (content == null) {
                continue;
            }
            String replacement = transform.apply(content.value());
            if (replacement == null) {
                edits.add(new Edit(tag.start(), tag.end(), ""));
            } else if (!replacement.equals(content.value())) {
                String raw = html.substring(tag.start(), tag.end());
                int relStart = content.rawStart() - tag.start();
                int relEnd = content.rawEnd() - tag.start();
                String attrText = "content=\"" + escapeAttribute(replacement) + "\"";
                String newTag = raw.substring(0, relStart) + attrText + raw.substring(relEnd);
                edits.add(new Edit(tag.start(), tag.end(), newTag));
            }
        }
        return applyEdits(html, edits);
    }

    /**
     * Removes an earlier injected style/script element and inserts the supplied blocks at the
     * correct place in the remaining document.
     */
    public String replaceInjection(String styleBlock, String scriptBlock) {
        return replaceInjection(styleBlock, scriptBlock, null);
    }

    /**
     * Removes an earlier injected style/script element and inserts the supplied blocks at the
     * correct place, optionally rewriting CSP meta tags in the same pass.
     */
    public String replaceInjection(
            String styleBlock,
            String scriptBlock,
            Function<String, String> cspMetaTransform) {
        String working = this.html;
        if (cspMetaTransform != null) {
            working = rewriteCspMetas(cspMetaTransform);
        }

        // Remove previous injected elements (possibly more than one from older versions).
        HtmlDocument forRemoval = parse(working);
        List<Edit> removals = new ArrayList<>();
        for (Tag tag : forRemoval.tags) {
            if (!tag.closing()
                    && tag.hasAttr(MARKER_ATTRIBUTE)
                    && ("style".equals(tag.name()) || "script".equals(tag.name()))) {
                Tag closing = forRemoval.closingTagFor(tag);
                int end = closing != null ? closing.end() : tag.end();
                removals.add(new Edit(tag.start(), end, ""));
            }
        }
        working = applyEdits(working, removals);

        HtmlDocument clean = parse(working);
        int index = clean.insertionIndex();
        StringBuilder out = new StringBuilder(working.length() + 512);
        out.append(working, 0, index);
        if (styleBlock != null && !styleBlock.isEmpty()) {
            out.append(styleBlock);
        }
        if (scriptBlock != null && !scriptBlock.isEmpty()) {
            out.append(scriptBlock);
        }
        out.append(working, index, working.length());
        return out.toString();
    }

    /** Returns the matching closing tag for an opening raw-text tag, or {@code null}. */
    Tag closingTagFor(Tag opening) {
        for (Tag tag : tags) {
            if (tag.closing() && tag.name().equals(opening.name()) && tag.start() >= opening.end()) {
                return tag;
            }
        }
        return null;
    }

    /** Removes the given tags and their raw-text bodies. */
    public static String removeTags(String html, Collection<Tag> openingTags) {
        HtmlDocument doc = parse(html);
        List<Edit> edits = new ArrayList<>();
        for (Tag opening : openingTags) {
            if (opening.closing()) {
                continue;
            }
            Tag actual = findTagAt(doc, opening.start());
            if (actual == null) {
                continue;
            }
            Tag closing = doc.closingTagFor(actual);
            int end = closing != null ? closing.end() : actual.end();
            edits.add(new Edit(actual.start(), end, ""));
        }
        return applyEdits(html, edits);
    }

    private static Tag findTagAt(HtmlDocument doc, int start) {
        for (Tag tag : doc.tags) {
            if (tag.start() == start && !tag.closing()) {
                return tag;
            }
        }
        return null;
    }

    private record Edit(int start, int end, String replacement) {}

    private static String applyEdits(String source, List<Edit> edits) {
        if (edits.isEmpty()) {
            return source;
        }
        List<Edit> sorted = new ArrayList<>(edits);
        sorted.sort(Comparator.comparingInt(Edit::start).reversed());
        StringBuilder out = new StringBuilder(source);
        int lastStart = Integer.MAX_VALUE;
        for (Edit edit : sorted) {
            if (edit.end() > lastStart) {
                continue; // overlapping edit; outer edit already removed this range
            }
            out.replace(edit.start(), edit.end(), edit.replacement());
            lastStart = edit.start();
        }
        return out.toString();
    }

    /** Escapes a value for a double-quoted HTML attribute. */
    public static String escapeAttribute(String value) {
        StringBuilder out = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&':
                    out.append("&amp;");
                    break;
                case '"':
                    out.append("&quot;");
                    break;
                case '<':
                    out.append("&lt;");
                    break;
                case '>':
                    out.append("&gt;");
                    break;
                default:
                    out.append(c);
                    break;
            }
        }
        return out.toString();
    }

    private static int scanTagEnd(String source, int from) {
        int n = source.length();
        char quote = 0;
        int i = from;
        while (i < n) {
            char c = source.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '>') {
                return i + 1;
            }
            i++;
        }
        return n;
    }

    private static boolean parseAttributes(
            String source, int from, int tagEnd, Map<String, Attribute> attributes) {
        int limit = tagEnd > 0 && source.charAt(tagEnd - 1) == '>' ? tagEnd - 1 : tagEnd;
        int i = from;
        boolean selfClosing = false;
        while (i < limit) {
            char c = source.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '/') {
                selfClosing = true;
                i++;
                continue;
            }
            int attrStart = i;
            while (i < limit && isAttrNameChar(source.charAt(i))) {
                i++;
            }
            if (i == attrStart) {
                i++;
                continue;
            }
            String name = source.substring(attrStart, i).toLowerCase(Locale.ROOT);
            while (i < limit && Character.isWhitespace(source.charAt(i))) {
                i++;
            }
            int valueStart = -1;
            int valueEnd = -1;
            char quote = 0;
            String value = "";
            if (i < limit && source.charAt(i) == '=') {
                i++;
                while (i < limit && Character.isWhitespace(source.charAt(i))) {
                    i++;
                }
                if (i < limit && (source.charAt(i) == '"' || source.charAt(i) == '\'')) {
                    quote = source.charAt(i);
                    i++;
                    valueStart = i;
                    int close = source.indexOf(quote, i);
                    if (close < 0 || close > limit) {
                        close = limit;
                    }
                    valueEnd = close;
                    value = decodeEntities(source.substring(valueStart, valueEnd));
                    i = close < limit ? close + 1 : limit;
                } else {
                    valueStart = i;
                    while (i < limit
                            && !Character.isWhitespace(source.charAt(i))
                            && source.charAt(i) != '>') {
                        i++;
                    }
                    valueEnd = i;
                    value = decodeEntities(source.substring(valueStart, valueEnd));
                }
            }
            int attrEnd = i;
            if (!attributes.containsKey(name)) {
                attributes.put(
                        name,
                        new Attribute(
                                name,
                                value,
                                attrStart,
                                attrEnd,
                                valueStart,
                                valueEnd,
                                quote));
            }
        }
        return selfClosing;
    }

    private static boolean isNameStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    private static boolean isNameChar(char c) {
        return isNameStart(c)
                || (c >= '0' && c <= '9')
                || c == ':'
                || c == '-'
                || c == '_'
                || c == '.';
    }

    private static boolean isAttrNameChar(char c) {
        return !Character.isWhitespace(c)
                && c != '='
                && c != '>'
                && c != '/'
                && c != '"'
                && c != '\''
                && c != '<';
    }

    private static String readName(String source, int from, int end) {
        int limit = end > 0 && end <= source.length() && source.charAt(end - 1) == '>' ? end - 1 : end;
        int i = from;
        while (i < limit && isNameChar(source.charAt(i))) {
            i++;
        }
        return source.substring(from, i);
    }

    private static int findRawTextEnd(String source, int from, String name) {
        if ("plaintext".equals(name)) {
            return source.length();
        }
        int n = source.length();
        int i = from;
        String needle = "</" + name;
        while (i < n) {
            int found = indexOfIgnoreCase(source, needle, i);
            if (found < 0) {
                return n;
            }
            int after = found + needle.length();
            if (after >= n) {
                return n;
            }
            char c = source.charAt(after);
            if (c == '>' || c == '/' || c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f') {
                return found;
            }
            i = after;
        }
        return n;
    }

    private static int indexOfIgnoreCase(String source, String needle, int from) {
        int max = source.length() - needle.length();
        for (int i = Math.max(0, from); i <= max; i++) {
            if (source.regionMatches(true, i, needle, 0, needle.length())) {
                return i;
            }
        }
        return -1;
    }

    /** Decodes the small set of HTML character references used in attributes. */
    public static String decodeEntities(String value) {
        if (value == null || value.indexOf('&') < 0) {
            return value == null ? "" : value;
        }
        StringBuilder out = new StringBuilder(value.length());
        int i = 0;
        int n = value.length();
        while (i < n) {
            char c = value.charAt(i);
            if (c != '&') {
                out.append(c);
                i++;
                continue;
            }
            // Look only a short distance. A full search for each '&' is quadratic.
            int semi = -1;
            for (int j = i + 1; j < n && j - i <= 10; j++) {
                if (value.charAt(j) == ';') {
                    semi = j;
                    break;
                }
            }
            if (semi < 0) {
                out.append(c);
                i++;
                continue;
            }
            String entity = value.substring(i + 1, semi);
            String decoded = decodeEntity(entity);
            if (decoded == null) {
                out.append(c);
                i++;
            } else {
                out.append(decoded);
                i = semi + 1;
            }
        }
        return out.toString();
    }

    private static String decodeEntity(String entity) {
        switch (entity.toLowerCase(Locale.ROOT)) {
            case "amp":
                return "&";
            case "lt":
                return "<";
            case "gt":
                return ">";
            case "quot":
                return "\"";
            case "apos":
                return "'";
            case "nbsp":
                return "\u00A0";
            default:
                try {
                    if (entity.startsWith("#x") || entity.startsWith("#X")) {
                        return new String(Character.toChars(Integer.parseInt(entity.substring(2), 16)));
                    }
                    if (entity.startsWith("#")) {
                        return new String(Character.toChars(Integer.parseInt(entity.substring(1))));
                    }
                } catch (IllegalArgumentException e) {
                    return null;
                }
                return null;
        }
    }
}
