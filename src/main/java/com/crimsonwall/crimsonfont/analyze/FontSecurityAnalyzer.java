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
package com.crimsonwall.crimsonfont.analyze;

import org.parosproxy.paros.core.scanner.Alert;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Static, bounded analyzer for font-based attack indicators in HTML and CSS responses. It is
 * side-effect free and never fetches remote fonts; ZAP's passive scanner uses it to raise alerts.
 */
public final class FontSecurityAnalyzer {

    /** Signal family with risk/confidence metadata. */
    public enum Signal {
        HIDDEN_TEXT("hidden-text", 1, Alert.CONFIDENCE_MEDIUM, 451),
        INVISIBLE_UNICODE("invisible-unicode", 0, Alert.CONFIDENCE_MEDIUM, 451),
        FONT_ORACLE("font-unicode-range-oracle", 2, Alert.CONFIDENCE_MEDIUM, 200),
        FONT_LOCAL_PROBE("font-local-probe", 1, Alert.CONFIDENCE_MEDIUM, 200),
        FONT_FINGERPRINT_API("font-fingerprinting-api", 1, Alert.CONFIDENCE_LOW, 200),
        FONT_OBFUSCATION("font-obfuscation-signals", 2, Alert.CONFIDENCE_LOW, 1007),
        FONT_RISKY_FORMAT("font-risky-format", 1, Alert.CONFIDENCE_LOW, 693);

        private final String key;
        private final int risk;
        private final int confidence;
        private final int cweId;

        Signal(String key, int risk, int confidence, int cweId) {
            this.key = key;
            this.risk = risk;
            this.confidence = confidence;
            this.cweId = cweId;
        }

        public String key() {
            return key;
        }

        /** ZAP risk constants: 0 info, 1 low, 2 medium, 3 high. */
        public int risk() {
            return risk;
        }

        /** A ZAP confidence constant. Zero means false positive in ZAP, so do not use it. */
        public int confidence() {
            return confidence;
        }

        public int cweId() {
            return cweId;
        }

        public String alertRef() {
            return "60400-" + key;
        }

        public String i18n(String suffix) {
            return "crimsonfont.alert." + key + "." + suffix;
        }
    }

    /**
     * One analyzer finding.
     *
     * @param signal signal family
     * @param detail short summary inserted into the alert description
     * @param evidence matched evidence snippet (bounded)
     */
    public record Finding(Signal signal, String detail, String evidence) {}

    private static final int MAX_INPUT = 1_000_000;

    private static final Pattern STYLE_ATTR =
            Pattern.compile("\\bstyle\\s*=\\s*(\"([^\"]*)\"|'([^']*)')", Pattern.CASE_INSENSITIVE);
    private static final Pattern SRC_DECL =
            Pattern.compile("(?:^|[;{])\\s*src\\s*:\\s*([^;}]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern FONT_FAMILY_DECL =
            Pattern.compile("font-family\\s*:\\s*([^;}]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNICODE_RANGE_DECL =
            Pattern.compile("unicode-range\\s*:\\s*([^;}]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern SINGLE_RANGE =
            Pattern.compile("^u\\+[0-9a-f]{1,6}$", Pattern.CASE_INSENSITIVE);
    private static final Pattern FINGERPRINT_API =
            Pattern.compile(
                    "measureText\\s*\\(|document\\.fonts\\.check\\s*\\(|queryLocalFonts\\s*\\(",
                    Pattern.CASE_INSENSITIVE);
    // Matches the text before an opening brace. Only a bounded part of that text is examined.
    private static final Pattern INPUT_ORACLE_HEAD =
            Pattern.compile(
                    "input\\s*\\[[^\\]]*(?:value|placeholder)|::placeholder|textarea\\s*\\[|input\\s*$",
                    Pattern.CASE_INSENSITIVE);

    // The longest selector text that the oracle check examines.
    private static final int MAX_SELECTOR = 500;

    // Matches one declaration value. The match consumes the value, so the search stays linear.
    private static final Pattern FEATURE_SETTINGS =
            Pattern.compile("font-feature-settings\\s*:\\s*([^;}]*)", Pattern.CASE_INSENSITIVE);

    private static final Pattern FEATURE_TAG =
            Pattern.compile("liga|dlig|calt|salt|ss0[1-9]|swsh|titl", Pattern.CASE_INSENSITIVE);

    private static final Map<String, Pattern> HIDDEN_PATTERNS = new LinkedHashMap<>();
    private static final Map<String, Pattern> LIGATURE_PATTERNS = new LinkedHashMap<>();

    static {
        HIDDEN_PATTERNS.put("font-size-zero", Pattern.compile("font-size\\s*:\\s*(?:0|0px|1px|2px|3px)(?![\\w.%])", Pattern.CASE_INSENSITIVE));
        HIDDEN_PATTERNS.put("transparent-color", Pattern.compile("(?:^|[;{\\s])(?:color|-webkit-text-fill-color)\\s*:\\s*transparent\\b", Pattern.CASE_INSENSITIVE));
        HIDDEN_PATTERNS.put("text-security", Pattern.compile("(?:-webkit-)?text-security\\s*:\\s*(?!none\\b)[a-z-]+", Pattern.CASE_INSENSITIVE));
        HIDDEN_PATTERNS.put("text-indent-negative", Pattern.compile("text-indent\\s*:\\s*-\\s*\\d{3,}", Pattern.CASE_INSENSITIVE));
        HIDDEN_PATTERNS.put("clip-zero", Pattern.compile("clip\\s*:\\s*rect\\s*\\(\\s*0(?:px)?[ ,]+0(?:px)?[ ,]+0(?:px)?[ ,]+0(?:px)?\\s*\\)", Pattern.CASE_INSENSITIVE));
        HIDDEN_PATTERNS.put("opacity-zero", Pattern.compile("(?:^|[;{\\s])opacity\\s*:\\s*0(?:\\.0+)?(?![\\d.])", Pattern.CASE_INSENSITIVE));
        HIDDEN_PATTERNS.put("filter-hide", Pattern.compile("filter\\s*:\\s*(?:opacity\\s*\\(\\s*0(?:\\.0+)?\\s*\\)|blur\\s*\\()", Pattern.CASE_INSENSITIVE));
        HIDDEN_PATTERNS.put("transform-zero", Pattern.compile("transform\\s*:\\s*scale\\s*\\(\\s*0(?:\\.0+)?\\s*\\)", Pattern.CASE_INSENSITIVE));
        HIDDEN_PATTERNS.put("mask-hide", Pattern.compile("(?:-webkit-)?mask(?:-image)?\\s*:\\s*(?!none\\b)[^;}{]+", Pattern.CASE_INSENSITIVE));
        HIDDEN_PATTERNS.put("svg-fill-transparent", Pattern.compile("(?:^|[;{\\s])(?:fill|stroke)\\s*:\\s*transparent\\b", Pattern.CASE_INSENSITIVE));
        HIDDEN_PATTERNS.put("low-display-none", Pattern.compile("display\\s*:\\s*none\\b", Pattern.CASE_INSENSITIVE));
        HIDDEN_PATTERNS.put("low-visibility-hidden", Pattern.compile("visibility\\s*:\\s*hidden\\b", Pattern.CASE_INSENSITIVE));

        LIGATURE_PATTERNS.put("font-variant-ligatures", Pattern.compile("font-variant-ligatures\\s*:\\s*(?:common-ligatures|discretionary-ligatures|contextual|historical-ligatures|no-common-ligatures)[^;}]*", Pattern.CASE_INSENSITIVE));
    }

    private FontSecurityAnalyzer() {}

    /** Analyzes a response body if its content type is HTML, XHTML or CSS. */
    public static List<Finding> analyze(String body, String contentType) {
        if (body == null || body.isEmpty() || body.length() > MAX_INPUT) {
            return List.of();
        }
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        if (type.contains("text/css")) {
            return analyzeCss(body);
        }
        if (type.isEmpty() || type.contains("html")) {
            return analyzeHtml(body);
        }
        return List.of();
    }

    /** Analyzes an HTML/XHTML response including inline styles and scripts. */
    public static List<Finding> analyzeHtml(String html) {
        if (html == null || html.isEmpty() || html.length() > MAX_INPUT) {
            return List.of();
        }
        StringBuilder css = new StringBuilder();
        for (String block : blocks(html, "style")) {
            css.append('\n').append(block);
        }
        Matcher attrMatcher = STYLE_ATTR.matcher(html);
        while (attrMatcher.find()) {
            String value = attrMatcher.group(2) != null ? attrMatcher.group(2) : attrMatcher.group(3);
            if (value != null) {
                css.append("\n*{").append(value).append('}');
            }
        }
        StringBuilder scripts = new StringBuilder();
        for (String block : blocks(html, "script")) {
            scripts.append('\n').append(block);
        }
        String bodyWithoutLeadingBom =
                !html.isEmpty() && html.charAt(0) == '\uFEFF' ? html.substring(1) : html;
        List<Finding> findings = new ArrayList<>();
        Analysis analysis = analyzeCssInternal(css.toString());
        addCommonFindings(findings, analysis, scripts.toString(), bodyWithoutLeadingBom, true);
        return findings;
    }

    // Returns the text of each closed element. Each search continues where the last one ended.
    private static List<String> blocks(String html, String name) {
        List<String> out = new ArrayList<>();
        int from = 0;
        while (true) {
            int start = indexOfIgnoreCase(html, "<" + name, from);
            if (start < 0) {
                return out;
            }
            int after = start + name.length() + 1;
            int open = html.indexOf('>', after);
            if (open < 0) {
                return out;
            }
            if (after < html.length() && Character.isLetterOrDigit(html.charAt(after))) {
                from = after;
                continue;
            }
            int close = indexOfIgnoreCase(html, "</" + name, open + 1);
            if (close < 0) {
                return out;
            }
            out.add(html.substring(open + 1, close));
            from = close + name.length() + 2;
        }
    }

    private static int indexOfIgnoreCase(String text, String needle, int from) {
        int last = text.length() - needle.length();
        for (int i = from; i <= last; i++) {
            if (text.regionMatches(true, i, needle, 0, needle.length())) {
                return i;
            }
        }
        return -1;
    }

    /** Analyzes CSS text (inline or standalone stylesheet). */
    public static List<Finding> analyzeCss(String css) {
        if (css == null || css.isEmpty() || css.length() > MAX_INPUT) {
            return List.of();
        }
        List<Finding> findings = new ArrayList<>();
        Analysis analysis = analyzeCssInternal(css);
        addCommonFindings(findings, analysis, "", "", false);
        return findings;
    }

    private static final class Analysis {
        private int fontFaces;
        private int localFaces;
        private int dataFaces;
        private int rangeFaces;
        private int singleRanges;
        private int riskyFormatFaces;
        private final Set<String> distinctUrls = new LinkedHashSet<>();
        private final Set<String> families = new LinkedHashSet<>();
        private final Set<String> hiddenEvidence = new LinkedHashSet<>();
        private final Set<String> lowHiddenEvidence = new LinkedHashSet<>();
        private final Set<String> ligatureEvidence = new LinkedHashSet<>();
        private boolean oracleSelectors;
    }

    private static Analysis analyzeCssInternal(String css) {
        Analysis analysis = new Analysis();
        if (css == null || css.isEmpty()) {
            return analysis;
        }
        parseFontFaces(css, analysis);
        for (Map.Entry<String, Pattern> entry : HIDDEN_PATTERNS.entrySet()) {
            Matcher matcher = entry.getValue().matcher(css);
            while (matcher.find()) {
                String text = compact(matcher.group());
                if (entry.getKey().startsWith("low-")) {
                    analysis.lowHiddenEvidence.add(text);
                } else {
                    analysis.hiddenEvidence.add(text);
                }
            }
        }
        for (Pattern pattern : LIGATURE_PATTERNS.values()) {
            Matcher matcher = pattern.matcher(css);
            while (matcher.find()) {
                analysis.ligatureEvidence.add(compact(matcher.group()));
            }
        }
        Matcher settings = FEATURE_SETTINGS.matcher(css);
        while (settings.find()) {
            if (FEATURE_TAG.matcher(settings.group(1)).find()) {
                analysis.ligatureEvidence.add(compact(settings.group()));
            }
        }
        analysis.oracleSelectors = hasOracleSelector(css);
        return analysis;
    }

    // Examines the selector before each opening brace. The search stops at the previous brace.
    private static boolean hasOracleSelector(String css) {
        Matcher head = INPUT_ORACLE_HEAD.matcher(css);
        int previous = -1;
        for (int i = 0; i < css.length(); i++) {
            char c = css.charAt(i);
            if (c == '{') {
                if (head.region(Math.max(previous + 1, i - MAX_SELECTOR), i).find()) {
                    return true;
                }
                previous = i;
            } else if (c == '}') {
                previous = i;
            }
        }
        return false;
    }

    // Returns the contents of each url() function. Each search starts where the last one ended.
    private static List<String> urlArguments(String text) {
        List<String> out = new ArrayList<>();
        int from = 0;
        while (true) {
            int start = indexOfIgnoreCase(text, "url(", from);
            if (start < 0) {
                return out;
            }
            int close = text.indexOf(')', start + 4);
            if (close < 0) {
                return out;
            }
            out.add(text.substring(start + 4, close));
            from = close + 1;
        }
    }

    private static void parseFontFaces(String css, Analysis analysis) {
        String lower = css.toLowerCase(Locale.ROOT);
        int from = 0;
        while (from < lower.length()) {
            int idx = lower.indexOf("@font-face", from);
            if (idx < 0) {
                break;
            }
            int open = css.indexOf('{', idx + 10);
            if (open < 0) {
                break;
            }
            int close = findBlockEnd(css, open);
            String block = css.substring(open + 1, close);
            from = close + 1;
            analysis.fontFaces++;
            String src = firstGroup(SRC_DECL, block);
            if (src == null) {
                src = "";
            }
            String family = firstGroup(FONT_FAMILY_DECL, block);
            if (family != null) {
                analysis.families.add(family.replace("\"", "").replace("'", "").trim());
            }
            if (src.toLowerCase(Locale.ROOT).contains("local(")) {
                analysis.localFaces++;
            }
            if (src.toLowerCase(Locale.ROOT).contains("data:")) {
                analysis.dataFaces++;
            }
            for (String argument : urlArguments(src)) {
                String url = argument.trim().replace("\"", "").replace("'", "");
                if (!url.isEmpty()) {
                    analysis.distinctUrls.add(url);
                    String lowerUrl = url.toLowerCase(Locale.ROOT);
                    if (lowerUrl.contains(".eot") || lowerUrl.contains(".svg")) {
                        analysis.riskyFormatFaces++;
                    }
                    if (url.startsWith("data:")) {
                        analysis.dataFaces++;
                    }
                }
            }
            String range = firstGroup(UNICODE_RANGE_DECL, block);
            if (range != null) {
                boolean anySingle = false;
                for (String part : range.split(",")) {
                    if (SINGLE_RANGE.matcher(part.trim()).matches()) {
                        analysis.singleRanges++;
                        anySingle = true;
                    }
                }
                if (anySingle) {
                    analysis.rangeFaces++;
                }
            }
        }
    }

    private static int findBlockEnd(String text, int open) {
        int depth = 0;
        char quote = 0;
        boolean comment = false;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (comment) {
                if (c == '*' && i + 1 < text.length() && text.charAt(i + 1) == '/') {
                    comment = false;
                    i++;
                }
                continue;
            }
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '/' && i + 1 < text.length() && text.charAt(i + 1) == '*') {
                comment = true;
                i++;
                continue;
            }
            if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return text.length();
    }

    private static String firstGroup(Pattern pattern, String text) {
        Matcher matcher = pattern.matcher(text);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static void addCommonFindings(
            List<Finding> findings,
            Analysis analysis,
            String scripts,
            String text,
            boolean html) {
        int invisible = countInvisibleUnicode(text);
        boolean customFont = analysis.fontFaces > 0;
        boolean highHidden = !analysis.hiddenEvidence.isEmpty();
        boolean lowHidden = !analysis.lowHiddenEvidence.isEmpty();

        if (analysis.singleRanges >= 4 && analysis.distinctUrls.size() >= 4
                || (analysis.singleRanges >= 2 && analysis.oracleSelectors && analysis.rangeFaces >= 2)) {
            findings.add(
                    new Finding(
                            Signal.FONT_ORACLE,
                            "single-codepoint unicode-range faces="
                                    + analysis.singleRanges
                                    + ", distinct font URLs="
                                    + analysis.distinctUrls.size()
                                    + (analysis.oracleSelectors ? ", input/placeholder selectors present" : ""),
                            compact(
                                    "facets="
                                            + analysis.rangeFaces
                                            + " urls="
                                            + analysis.distinctUrls.size()
                                            + " selectors="
                                            + analysis.oracleSelectors)));
        }
        if (analysis.localFaces > 0) {
            findings.add(
                    new Finding(
                            Signal.FONT_LOCAL_PROBE,
                            "local() font faces=" + analysis.localFaces,
                            compact("@font-face local() count=" + analysis.localFaces)));
        }
        if (scripts != null && !scripts.isEmpty()) {
            Matcher fp = FINGERPRINT_API.matcher(scripts);
            if (fp.find()) {
                findings.add(
                        new Finding(
                                Signal.FONT_FINGERPRINT_API,
                                "font measuring/probing API referenced in page script",
                                compact(fp.group())));
            }
        }
        if (highHidden || invisible > 0 || (lowHidden && customFont)) {
            Set<String> evidence = new LinkedHashSet<>(analysis.hiddenEvidence);
            if (invisible > 0) {
                evidence.add("invisible Unicode code points=" + invisible);
            }
            if (lowHidden) {
                evidence.addAll(analysis.lowHiddenEvidence);
            }
            findings.add(
                    new Finding(
                            Signal.HIDDEN_TEXT,
                            "hidden-text CSS patterns="
                                    + analysis.hiddenEvidence.size()
                                    + ", low-signal hiding patterns="
                                    + analysis.lowHiddenEvidence.size()
                                    + ", invisible Unicode="
                                    + invisible
                                    + (customFont ? ", custom @font-face present" : ""),
                            compact(String.join("; ", evidence))));
        }
        if (invisible > 0) {
            findings.add(
                    new Finding(
                            Signal.INVISIBLE_UNICODE,
                            "invisible/bidi/zero-width Unicode code points=" + invisible,
                            "invisible Unicode characters in document text"));
        }
        // Hidden CSS alone is normal, for example at the start of an animation.
        if (customFont
                && (!analysis.ligatureEvidence.isEmpty()
                        || invisible > 0
                        || analysis.localFaces > 0
                        || analysis.dataFaces > 0
                        || analysis.singleRanges > 0)) {
            List<String> reasons = new ArrayList<>();
            if (!analysis.ligatureEvidence.isEmpty()) {
                reasons.add("ligature/font features=" + analysis.ligatureEvidence.size());
            }
            if (highHidden) {
                reasons.add("hidden CSS text");
            }
            if (invisible > 0) {
                reasons.add("invisible Unicode=" + invisible);
            }
            if (analysis.localFaces > 0) {
                reasons.add("local() faces=" + analysis.localFaces);
            }
            if (analysis.dataFaces > 0) {
                reasons.add("data-URI faces=" + analysis.dataFaces);
            }
            if (analysis.singleRanges > 0) {
                reasons.add("single-codepoint unicode-range=" + analysis.singleRanges);
            }
            String evidence =
                    String.join(
                            "; ",
                            !analysis.ligatureEvidence.isEmpty()
                                    ? analysis.ligatureEvidence
                                    : analysis.hiddenEvidence);
            if (evidence.isEmpty()) {
                evidence =
                        compact(
                                "font faces="
                                        + analysis.fontFaces
                                        + " families="
                                        + String.join(",", analysis.families));
            }
            findings.add(
                    new Finding(
                            Signal.FONT_OBFUSCATION,
                            "custom @font-face faces="
                                    + analysis.fontFaces
                                    + " with "
                                    + String.join(", ", reasons),
                            compact(evidence)));
        }
        if (analysis.riskyFormatFaces > 0 || analysis.dataFaces > 0) {
            findings.add(
                    new Finding(
                            Signal.FONT_RISKY_FORMAT,
                            "legacy/formatted font faces: .eot/.svg="
                                    + analysis.riskyFormatFaces
                                    + ", data-URI="
                                    + analysis.dataFaces,
                            compact(
                                    "fontFaces="
                                            + analysis.fontFaces
                                            + " dataUri="
                                            + analysis.dataFaces
                                            + " legacy="
                                            + analysis.riskyFormatFaces)));
        }
    }

    private static int countInvisibleUnicode(String text) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if ((c >= '\u200B' && c <= '\u200F')
                    || (c >= '\u202A' && c <= '\u202E')
                    || (c >= '\u2060' && c <= '\u206F')
                    || c == '\uFEFF') {
                count++;
            } else if (Character.isHighSurrogate(c)
                    && i + 1 < text.length()
                    && Character.isLowSurrogate(text.charAt(i + 1))) {
                int cp = Character.toCodePoint(c, text.charAt(i + 1));
                if ((cp >= 0xE0000 && cp <= 0xE007F)
                        || (cp >= 0xFE00 && cp <= 0xFE0F)
                        || (cp >= 0xE0100 && cp <= 0xE01EF)) {
                    count++;
                }
                i++;
            }
        }
        return count;
    }

    private static String compact(String text) {
        if (text == null) {
            return "";
        }
        String cleaned = text.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
        return cleaned.length() <= 240 ? cleaned : cleaned.substring(0, 240);
    }
}
