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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.config.CrimsonFontSettings;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.CspMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.ScopeMode;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;

/** Unit tests for HTML/CSS/JS generation and parsing in {@link FontInjector}. */
class FontInjectorTest {

    private static final String STYLE = FontInjector.buildStyleBlock("TestFont", "");

    private static CrimsonFontSettings settings(
            String family, String sourceUrl, SourceType sourceType, boolean script, boolean reveal) {
        CrimsonFontSettings d = CrimsonFontSettings.defaults();
        return new CrimsonFontSettings(
                true,
                family,
                d.fallbackFamily(),
                sourceUrl,
                sourceType,
                CspMode.RELAX,
                d.networkFontReplacement(),
                script,
                reveal,
                false,
                false,
                d.iconSelectors(),
                false,
                ScopeMode.ALL,
                "",
                "400",
                "normal");
    }

    @Test
    void injectsBeforeClosingHead() {
        String html = "<html><head><title>t</title></head><body><p>hi</p></body></html>";
        String out = FontInjector.inject(html, STYLE);

        assertTrue(out.contains("data-crimsonfont"));
        assertTrue(out.indexOf("data-crimsonfont") < out.indexOf("</head>"));
        assertTrue(out.endsWith("</html>"));
        assertTrue(out.contains("<p>hi</p>"));
    }

    @Test
    void closingHeadIsMatchedCaseInsensitively() {
        String html = "<HTML><HEAD></HEAD><BODY></BODY></HTML>";
        String out = FontInjector.inject(html, STYLE);

        assertTrue(out.indexOf("data-crimsonfont") < out.indexOf("</HEAD>"));
    }

    @Test
    void fallsBackToAfterBodyTagWhenHeadIsNotClosed() {
        String html = "<html><body><p>hi</p></body></html>";
        String out = FontInjector.inject(html, STYLE);

        assertTrue(out.indexOf("data-crimsonfont") > out.indexOf("<body>"));
        assertTrue(out.indexOf("data-crimsonfont") < out.indexOf("<p>hi</p>"));
    }

    @Test
    void fallsBackToStartForFragments() {
        String out = FontInjector.inject("<p>hi</p>", STYLE);

        assertTrue(out.startsWith("<style"));
        assertTrue(out.endsWith("<p>hi</p>"));
    }

    @Test
    void neverInsertsBeforeACharsetDeclaration() {
        String html = "<html><meta charset=\"utf-8\"><p>caf\u00e9</p>";
        String out = FontInjector.inject(html, STYLE);

        int charsetAt = html.indexOf("charset");
        int injectedAt = out.indexOf("data-crimsonfont");
        assertTrue(injectedAt > charsetAt, "style block must follow the charset declaration");
    }

    @Test
    void keepsABomAsTheFirstCharacter() {
        String out = FontInjector.inject("\uFEFF<html><body>x</body></html>", STYLE);

        assertEquals('\uFEFF', out.charAt(0));
        assertTrue(out.indexOf("data-crimsonfont") > 0);
    }

    @Test
    void doesNotInjectTwice() {
        String html = "<html><head></head><body></body></html>";
        String once = FontInjector.inject(html, STYLE);
        String twice = FontInjector.inject(once, STYLE);

        assertEquals(once, twice);
        assertTrue(FontInjector.isInjected(once));
        assertFalse(FontInjector.isInjected(html));
    }

    @Test
    void replacesAnOldInjectedBlockWithANewOne() {
        String html = "<html><head></head><body></body></html>";
        String first = FontInjector.inject(html, STYLE);
        String replacement = FontInjector.buildStyleBlock("OtherFont", "");
        String second = FontInjector.inject(first, replacement);

        assertTrue(second.contains("OtherFont"));
        assertFalse(second.contains("TestFont"));
        assertEquals(1, count(second, "data-crimsonfont=\"1\""));
    }

    @Test
    void returnsInputForNullOrEmptyDocuments() {
        assertNull(FontInjector.inject(null, STYLE));
        assertEquals("", FontInjector.inject("", STYLE));
        assertEquals("<p>x</p>", FontInjector.inject("<p>x</p>", ""));
    }

    @Test
    void styleBlockDeclaresTheChosenFamilyAndForcesItOnEveryElement() {
        String block = FontInjector.buildStyleBlock("My Font", "");

        assertFalse(block.contains("@font-face"), "no source URL means no font face");
        assertTrue(
                block.contains(
                        "*,*::before,*::after{font-family:\"My Font\",sans-serif !important;}"));
        assertTrue(block.contains(FontInjector.MARKER_ATTRIBUTE));
        assertTrue(block.contains("/*<![CDATA[*/"), "XHTML-safe CDATA wrapper");
    }

    @Test
    void styleBlockDeclaresAFaceForAFontFileUrl() {
        String block =
                FontInjector.buildStyleBlock(
                        "SansBullshitSans",
                        "https://cdn.jsdelivr.net/gh/RoelN/SansBullshitSans@master/SansBullshitSans.ttf");

        assertTrue(block.contains("@font-face{font-family:\"SansBullshitSans\";"));
        assertTrue(block.contains("format(\"truetype\")"));
        assertTrue(block.contains("font-display:swap"));
        assertTrue(block.contains("cdn.jsdelivr.net/gh/RoelN/SansBullshitSans"));
    }

    @Test
    void styleBlockImportsAStylesheetUrl() {
        String block =
                FontInjector.buildStyleBlock(
                        "Roboto", "https://fonts.googleapis.com/css2?family=Roboto&display=swap");

        assertTrue(
                block.contains(
                        "@import url(\"https://fonts.googleapis.com/css2?family=Roboto&display=swap\");"));
        assertTrue(block.contains("*,*::before,*::after{font-family:\"Roboto\",sans-serif !important;}"));
    }

    @Test
    void styleBlockSkipsFormatClauseForUnknownExtensions() {
        assertNull(FontInjector.fontFormat("https://example.com/font.bin"));
        assertEquals("woff2", FontInjector.fontFormat("https://example.com/font.WOFF2?v=1"));
        assertEquals("opentype", FontInjector.fontFormat("https://example.com/font.otf#x"));
    }

    @Test
    void familySanitisingRemovesAnythingThatCouldEscapeTheDeclaration() {
        assertEquals(FontInjector.DEFAULT_FAMILY, FontInjector.sanitizeFamily(null));
        assertEquals(FontInjector.DEFAULT_FAMILY, FontInjector.sanitizeFamily("   "));
        assertEquals("Roboto", FontInjector.sanitizeFamily("Roboto"));
        assertEquals("Roboto Mono", FontInjector.sanitizeFamily("Robo\"to' Mono"));
        assertEquals(FontInjector.DEFAULT_FAMILY, FontInjector.sanitizeFamily("x}body{color:red"));
        assertEquals(FontInjector.DEFAULT_FAMILY, FontInjector.sanitizeFamily("x*/</style><script>"));
    }

    @Test
    void unicodeFamilyNamesAreAccepted() {
        assertTrue(FontInjector.isValidFamily("\u5fae\u8f6f\u96c5\u9ed1"));
        String block = FontInjector.buildStyleBlock("\u5fae\u8f6f\u96c5\u9ed1", "");
        assertTrue(block.contains("\"\u5fae\u8f6f\u96c5\u9ed1\""));
    }

    @Test
    void sourceUrlSanitisingKeepsOnlyHttpUrls() {
        assertEquals("", FontInjector.sanitizeSourceUrl(null));
        assertEquals("", FontInjector.sanitizeSourceUrl(""));
        assertEquals("", FontInjector.sanitizeSourceUrl("   "));
        assertEquals(
                "https://example.com/f.ttf", FontInjector.sanitizeSourceUrl(" https://example.com/f.ttf "));
        assertEquals("", FontInjector.sanitizeSourceUrl("javascript:alert(1)"));
        assertEquals("", FontInjector.sanitizeSourceUrl("https://example.com/a b.ttf"));
        assertEquals("", FontInjector.sanitizeSourceUrl("https://x.com/\"</style>"));
        assertEquals("", FontInjector.sanitizeSourceUrl("https://?x"));
        assertEquals("", FontInjector.sanitizeSourceUrl("https://"));
        assertEquals(CrimsonFontSettings.BUILTIN_SOURCE, FontInjector.sanitizeSourceUrl("builtin:sansbullshit"));
    }

    @Test
    void validationMatchesSanitising() {
        assertTrue(FontInjector.isValidFamily("SansBullshitSans"));
        assertTrue(FontInjector.isValidFamily("Roboto Mono, sans-serif"));
        assertFalse(FontInjector.isValidFamily(""));
        assertFalse(FontInjector.isValidFamily("a}b"));
        assertTrue(FontInjector.isValidSourceUrl(""));
        assertTrue(FontInjector.isValidSourceUrl("https://example.com/a.ttf"));
        assertFalse(FontInjector.isValidSourceUrl("file:///etc/passwd"));
        assertFalse(FontInjector.isValidSourceUrl("https://?x"));
        assertTrue(FontInjector.isValidSourceUrl(CrimsonFontSettings.BUILTIN_SOURCE));
        assertTrue(FontInjector.isValidWeight("bold"));
        assertTrue(FontInjector.isValidWeight("700"));
        assertFalse(FontInjector.isValidWeight("999"));
        assertTrue(FontInjector.isValidStyle("italic"));
        assertFalse(FontInjector.isValidStyle("oblique 10deg"));
        assertTrue(FontInjector.isValidExcludePatterns("^https://example\\.com/.*\n\n^https://other/.*$"));
        assertFalse(FontInjector.isValidExcludePatterns("("));
    }

    @Test
    void familyListsAreQuotedOneNameAtATime() {
        String block = FontInjector.buildStyleBlock("Roboto Mono, sans-serif", "");

        assertTrue(
                block.contains(
                        "*,*::before,*::after{font-family:\"Roboto Mono\",sans-serif !important;}"),
                "each name has to be quoted on its own: " + block);
        assertFalse(block.contains("\"Roboto Mono, sans-serif\""));
    }

    @Test
    void familyListsWithoutAGenericFamilyKeepTheSansSerifFallback() {
        String block = FontInjector.buildStyleBlock("Font A, Font B", "");

        assertTrue(
                block.contains(
                        "*,*::before,*::after{font-family:\"Font A\",\"Font B\",sans-serif !important;}"));
    }

    @Test
    void fontFaceDeclaresTheFirstFamilyOfTheList() {
        String block =
                FontInjector.buildStyleBlock(
                        "Roboto Mono, sans-serif", "https://example.com/f.woff2");

        assertTrue(block.contains("@font-face{font-family:\"Roboto Mono\";"));
        assertFalse(block.contains("font-family:\"Roboto Mono, sans-serif\""));
    }

    @Test
    void genericPrimaryFamilyDoesNotProduceFontFace() {
        String block = FontInjector.buildStyleBlock("sans-serif, Foo", "https://example.com/f.woff2");

        assertFalse(block.contains("@font-face"), block);
        assertTrue(block.contains("font-family:sans-serif,\"Foo\""));
    }

    @Test
    void sourceUrlSanitisingRejectsCssEscapes() {
        assertEquals("", FontInjector.sanitizeSourceUrl("https://example.com/a\\.ttf"));
        assertEquals("", FontInjector.sanitizeSourceUrl("https://example.com/a\\"));
        assertFalse(FontInjector.isValidSourceUrl("https://example.com/a\\.ttf"));
        assertEquals(
                "https://example.com/a%5Cb.ttf",
                FontInjector.sanitizeSourceUrl("https://example.com/a%5Cb.ttf"));
    }

    @Test
    void stripCspMetaRemovesEnforcingPoliciesButKeepsReportOnlyAndUnrelatedTags() {
        String html =
                "<html><head>"
                        + "<meta http-equiv=\"Content-Security-Policy\" content=\"style-src 'self'\">"
                        + "<meta http-equiv=content-security-policy content=\"default-src none\">"
                        + "<meta http-equiv=\"Content-Security-Policy-Report-Only\" content=\"style-src 'self'\">"
                        + "<meta charset=\"utf-8\">"
                        + "<meta http-equiv=\"refresh\" content=\"5\">"
                        + "</head><body>x</body></html>";

        String out = FontInjector.stripCspMeta(html);

        assertFalse(out.contains("http-equiv=\"Content-Security-Policy\""), out);
        assertFalse(out.contains("http-equiv=content-security-policy"), out);
        assertTrue(out.contains("Content-Security-Policy-Report-Only"), out);
        assertTrue(out.contains("<meta charset=\"utf-8\">"), out);
        assertTrue(out.contains("http-equiv=\"refresh\""), out);
        assertEquals(out, FontInjector.stripCspMeta(out), "stripping has to be idempotent");
    }

    @Test
    void stripCspMetaKeepsEverythingElse() {
        String html =
                "<meta name=\"content-security-policy\" content=\"not an http-equiv\">"
                        + "<meta data-http-equiv=\"Content-Security-Policy\" content=\"x\">"
                        + "<meta http-equiv=\"X-UA-Compatible\" content=\"IE=edge\">"
                        + "<meta http-equiv=\"refresh\" content=\"0;url=http://x/?a=1>2\">";

        assertEquals(html, FontInjector.stripCspMeta(html));
        assertEquals("", FontInjector.stripCspMeta(""));
        assertNull(FontInjector.stripCspMeta(null));
    }

    @Test
    void stripCspMetaDoesNotTouchScriptsOrComments() {
        String html =
                "<html><head>"
                        + "<script>var s = '<meta http-equiv=\"Content-Security-Policy\" content=\"x\">';</script>"
                        + "<!-- <meta http-equiv=\"Content-Security-Policy\" content=\"x\"> -->"
                        + "</head><body></body></html>";

        assertEquals(html, FontInjector.stripCspMeta(html));
    }

    @Test
    void hostileQuoteInputIsHandledInLinearTime() {
        String hostile = "<meta " + "\"\"".repeat(500);
        long start = System.nanoTime();
        String out = FontInjector.stripCspMeta(hostile);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        assertEquals(hostile, out);
        assertTrue(elapsedMs < 1000, "stripCspMeta took " + elapsedMs + " ms");
    }

    @Test
    void injectionDoesNotBreakScriptsOrComments() {
        String html =
                "<html><head><script>var s = '</head><body><meta http-equiv=\"Content-Security-Policy\">';</script>"
                        + "</head><body>x</body></html>";
        String out = FontInjector.inject(html, STYLE);

        assertTrue(out.contains("<script>var s = '</head>"), out);
        assertTrue(out.indexOf("data-crimsonfont") > out.indexOf("</script>"), out);
        assertTrue(out.indexOf("data-crimsonfont") < out.lastIndexOf("</head>"), out);
    }

    @Test
    void doctypeStaysBeforeTheInjectedStyle() {
        String out = FontInjector.inject("<!DOCTYPE html><p>hi</p>", STYLE);

        assertTrue(out.startsWith("<!DOCTYPE html>"), out);
        assertTrue(out.indexOf("data-crimsonfont") > out.indexOf("<!DOCTYPE html>"), out);
    }

    @Test
    void markerTextInThePageDoesNotMakeItLookInjected() {
        String html =
                "<html><head></head><body><code>data-crimsonfont</code>"
                        + "<div data-crimsonfont=\"not-a-style\"></div></body></html>";

        assertFalse(FontInjector.isInjected(html));
        String out = FontInjector.inject(html, STYLE);
        assertTrue(out.contains("<style data-crimsonfont=\"1\""));
    }

    @Test
    void rewriteCspMetaOnlyTouchesRealEnforcingMetaTags() {
        String html =
                "<html><head>"
                        + "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'self'\">"
                        + "<meta http-equiv=\"Content-Security-Policy-Report-Only\" content=\"default-src 'self'\">"
                        + "<meta data-http-equiv=\"Content-Security-Policy\" content=\"keep\">"
                        + "<script>var x = '<meta http-equiv=\"Content-Security-Policy\" content=\"keep\">';</script>"
                        + "</head><body></body></html>";

        String out =
                FontInjector.rewriteCspMeta(
                        html, policy -> policy.replace("default-src", "default-src 'self'"));
        assertTrue(out.contains("content=\"default-src 'self' 'self'\""), out);
        assertTrue(out.contains("Report-Only\" content=\"default-src 'self'\""), out);
        assertTrue(out.contains("data-http-equiv=\"Content-Security-Policy\" content=\"keep\""), out);
        assertTrue(out.contains("var x = '<meta http-equiv=\"Content-Security-Policy\" content=\"keep\">'"), out);
    }

    @Test
    void xhtmlWithStylesheetAndScriptStaysWellFormed() throws Exception {
        CrimsonFontSettings settings =
                settings(
                        "Roboto",
                        "https://fonts.googleapis.com/css2?family=Roboto&display=swap",
                        SourceType.STYLESHEET,
                        true,
                        false);
        FontInjector.Injection injection =
                FontInjector.buildInjection(settings, settings.sourceUrl());
        String xhtml =
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                        + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>t</title></head>"
                        + "<body>hi</body></html>";
        String out =
                FontInjector.applyToDocument(
                        xhtml, injection.styleBlock(), injection.scriptBlock(), null);
        assertNotNull(injection.scriptBlock());
        DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(new ByteArrayInputStream(out.getBytes(StandardCharsets.UTF_8)));
        assertTrue(out.contains("/*<![CDATA[*/"));
        assertTrue(out.contains("//<![CDATA["));
        assertTrue(out.contains("display=swap"));
    }

    @Test
    void scriptRevealResetAndPreserveOptionsFeedTheGeneratedCssAndJs() {
        CrimsonFontSettings defaults = CrimsonFontSettings.defaults();
        CrimsonFontSettings settings =
                new CrimsonFontSettings(
                        true,
                        "TestFont",
                        "sans-serif",
                        "",
                        SourceType.LOCAL,
                        CspMode.RELAX,
                        true,
                        true,
                        true,
                        true,
                        true,
                        ".fa,.custom-icon",
                        false,
                        ScopeMode.ALL,
                        "",
                        "700",
                        "italic");
        FontInjector.Injection injection = FontInjector.buildInjection(settings, "");
        String css = injection.styleBlock();
        assertTrue(css.contains(":not(.fa):not(.custom-icon)"), css);
        assertFalse(css.contains("*,*::before,*::after{font-family:"), css);
        assertTrue(css.contains("letter-spacing:normal !important"));
        assertTrue(css.contains(".crimsonfont-revealed"));
        assertTrue(injection.hasScript());
        assertTrue(injection.scriptBlock().contains("REVEAL=true"));
        assertTrue(injection.scriptBlock().contains(".fa"));
        assertTrue(defaults.fallbackFamily().equals("sans-serif"));
    }

    @Test
    void scriptIsNotGeneratedWhenDisabledAndRevealIsOff() {
        CrimsonFontSettings settings = settings("TestFont", "", SourceType.LOCAL, false, false);
        FontInjector.Injection injection = FontInjector.buildInjection(settings, "");
        assertFalse(injection.hasScript());
        assertNull(injection.scriptBlock());
        assertNull(injection.scriptContent());
    }

    @Test
    void revealCssCoversTextSecuritySvgFilterLigaturesAndAuditScript() {
        CrimsonFontSettings defaults = CrimsonFontSettings.defaults();
        CrimsonFontSettings settings =
                new CrimsonFontSettings(
                        true,
                        "TestFont",
                        "sans-serif",
                        "",
                        SourceType.LOCAL,
                        CspMode.RELAX,
                        true,
                        false,
                        true,
                        true,
                        false,
                        defaults.iconSelectors(),
                        false,
                        ScopeMode.ALL,
                        "",
                        "400",
                        "normal",
                        true,
                        true);
        FontInjector.Injection injection = FontInjector.buildInjection(settings, "");
        String css = injection.styleBlock();
        assertTrue(css.contains("-webkit-text-security:none !important"), css);
        assertTrue(css.contains("text-security:none !important"), css);
        assertTrue(css.contains("filter:none !important"), css);
        assertTrue(css.contains("mask:none !important"), css);
        assertTrue(css.contains("fill:#000 !important"), css);
        assertTrue(css.contains("font-variant-ligatures:none !important"), css);
        assertTrue(injection.hasScript());
        String js = injection.scriptBlock();
        assertTrue(js.contains("AUDIT=true"), js);
        assertTrue(js.contains("text-security"), js);
        assertTrue(js.contains("svg-fill"), js);
        assertTrue(js.contains("font-unicode-range-oracle"), js);
        assertTrue(js.contains("/__crimsonfont__/audit"), js);
        assertTrue(js.contains("measureText"), js);
    }

    @Test
    void auditOnlyStillInjectsScriptWithoutApplyingInlineFont() {
        CrimsonFontSettings defaults = CrimsonFontSettings.defaults();
        CrimsonFontSettings settings =
                new CrimsonFontSettings(
                        true,
                        "TestFont",
                        "sans-serif",
                        "",
                        SourceType.LOCAL,
                        CspMode.RELAX,
                        true,
                        false,
                        false,
                        false,
                        false,
                        defaults.iconSelectors(),
                        false,
                        ScopeMode.ALL,
                        "",
                        "400",
                        "normal",
                        true,
                        true);
        FontInjector.Injection injection = FontInjector.buildInjection(settings, "");
        assertTrue(injection.hasScript());
        assertTrue(injection.scriptBlock().contains("APPLY_FONT=false"));
        assertTrue(injection.scriptBlock().contains("REVEAL=false"));
        assertTrue(injection.scriptBlock().contains("AUDIT=true"));
    }

    @Test
    void sha256HashMatchesKnownValue() {
        assertEquals(
                "ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0=",
                FontInjector.sha256Base64("abc"));
    }

    private static int count(String haystack, String needle) {
        int count = 0;
        int from = 0;
        while ((from = haystack.indexOf(needle, from)) >= 0) {
            count++;
            from += needle.length();
        }
        return count;
    }
}
