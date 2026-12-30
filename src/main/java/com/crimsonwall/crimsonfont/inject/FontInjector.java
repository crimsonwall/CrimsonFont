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

import com.crimsonwall.crimsonfont.config.CrimsonFontSettings;
import com.crimsonwall.crimsonfont.config.CrimsonFontSettings.SourceType;
import java.io.File;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the injected stylesheet/script and edits HTML documents without regex parsing.
 *
 * <p>All string handling lives here so it can be unit tested without a running ZAP. The injector
 * is deliberately conservative:
 *
 * <ul>
 *   <li>HTML is parsed by {@link HtmlDocument}; tags inside comments, scripts or other raw-text
 *       elements are never mistaken for document structure.
 *   <li>CSS and JS are wrapped in CDATA comments so {@code application/xhtml+xml} documents stay
 *       well-formed.
 *   <li>The family, fallback and URL are validated before they reach the CSS context.
 * </ul>
 */
public final class FontInjector {

    /** Marker attribute written onto the injected {@code <style>} / {@code <script>} elements. */
    public static final String MARKER_ATTRIBUTE = HtmlDocument.MARKER_ATTRIBUTE;

    /** Version marker so future releases can recognise the generated block. */
    public static final String VERSION_ATTRIBUTE = "data-crimsonfont-version";

    /** Current injected-block version. */
    public static final String INJECTION_VERSION = "2";

    /** Family used when the configured one is missing or unusable. */
    public static final String DEFAULT_FAMILY = CrimsonFontSettings.DEFAULT_FAMILY;

    /** CSS generic family keywords, kept unquoted. */
    private static final Set<String> GENERIC_FAMILIES =
            Set.of(
                    "serif",
                    "sans-serif",
                    "monospace",
                    "cursive",
                    "fantasy",
                    "system-ui",
                    "ui-serif",
                    "ui-sans-serif",
                    "ui-monospace",
                    "ui-rounded",
                    "math",
                    "emoji",
                    "fangsong");

    /** A comma separated list of CSS family names. */
    private static final Pattern FAMILY =
            Pattern.compile(
                    "[\\p{L}\\p{N}][\\p{L}\\p{N} _.\\-+&]*(\\s*,\\s*[\\p{L}\\p{N}][\\p{L}\\p{N} _.\\-+&]*)*");

    /** Safe selector characters accepted in exclusion lists. */
    private static final Pattern SELECTOR_PART =
            Pattern.compile("[A-Za-z0-9_.#\\-:\\[\\]=()\\\"'* ]+");

    /**
     * A http(s) URL without whitespace or characters that would end a quoted CSS string or allow
     * CSS/HTML breakout.
     */
    private static final Pattern URL =
            Pattern.compile("https?://[^\\s\"'<>{}()\\\\]+", Pattern.CASE_INSENSITIVE);

    private static final Pattern FONT_FILE =
            Pattern.compile("\\.(ttf|otf|woff2?|svg|eot|ttc)$", Pattern.CASE_INSENSITIVE);

    private static final Pattern CSS_FILE = Pattern.compile("\\.css$", Pattern.CASE_INSENSITIVE);

    private static final Pattern CSS_ENDPOINT = Pattern.compile(".*/css[0-9]*$");

    private static final String LOCAL_PREFIX = "/__crimsonfont__/";

    private static final int MAX_URL_LENGTH = 2048;

    /** Generated injection blocks and the exact text nodes needed for CSP hashes. */
    public record Injection(
            String styleContent,
            String styleBlock,
            String scriptContent,
            String scriptBlock,
            String fontFamilyCss) {

        /** Returns whether a script block was generated. */
        public boolean hasScript() {
            return scriptBlock != null && !scriptBlock.isEmpty();
        }

        /** Returns whether anything was generated. */
        public boolean isEmpty() {
            return (styleBlock == null || styleBlock.isEmpty())
                    && (scriptBlock == null || scriptBlock.isEmpty());
        }
    }

    private FontInjector() {}

    /** Returns whether the document carries a real injected style or script element. */
    public static boolean isInjected(String html) {
        return html != null && HtmlDocument.parse(html).isInjected();
    }

    /**
     * Builds the stylesheet block for a family/source pair using default behaviour. Kept as a
     * convenient API for previews and tests.
     */
    public static String buildStyleBlock(String family, String sourceUrl) {
        CrimsonFontSettings defaults = CrimsonFontSettings.defaults();
        String safeSource = sourceUrl == null ? "" : sourceUrl.trim();
        SourceType type;
        if (safeSource.isEmpty()) {
            type = SourceType.LOCAL;
        } else if (isBuiltinSource(safeSource)) {
            type = SourceType.BUILTIN;
        } else {
            type = SourceType.AUTO;
        }
        CrimsonFontSettings settings =
                new CrimsonFontSettings(
                        true,
                        family,
                        defaults.fallbackFamily(),
                        safeSource,
                        type,
                        defaults.cspMode(),
                        defaults.networkFontReplacement(),
                        false,
                        false,
                        defaults.resetTypography(),
                        defaults.preserveIconFonts(),
                        defaults.iconSelectors(),
                        defaults.skipAttachments(),
                        defaults.scopeMode(),
                        defaults.excludePatterns(),
                        defaults.fontWeight(),
                        defaults.fontStyle());
        return buildInjection(settings, safeSource).styleBlock();
    }

    /**
     * Builds the style/script blocks for the given settings.
     *
     * @param settings the settings snapshot
     * @param effectiveSourceUrl the URL the browser should load (usually a local synthetic URL),
     *     empty for a locally installed font
     * @return the generated injection
     */
    public static Injection buildInjection(
            CrimsonFontSettings settings, String effectiveSourceUrl) {
        CrimsonFontSettings safeSettings =
                settings == null ? CrimsonFontSettings.defaults() : settings;
        String name = sanitizeFamily(safeSettings.family());
        String fallback = sanitizeFamily(safeSettings.fallbackFamily());
        String url = sanitizeEffectiveSourceUrl(effectiveSourceUrl);
        boolean stylesheet =
                safeSettings.sourceType() == SourceType.STYLESHEET
                        || (!url.isEmpty()
                                && safeSettings.sourceType() != SourceType.FONT_FILE
                                && isStylesheet(url));

        String familyCss = cssFamilyList(name);
        if (!hasGenericFamily(name)) {
            familyCss = familyCss + "," + cssFamilyList(fallback);
        }

        StringBuilder css = new StringBuilder(640);
        css.append("/* crimsonfont: page fonts replaced with ").append(name).append(" */\n");

        if (!url.isEmpty()) {
            if (stylesheet) {
                css.append("@import url(\"").append(url).append("\");\n");
            } else {
                String primary = primaryFamily(name);
                if (primary != null && !isGenericFamily(primary)) {
                    css.append("@font-face{font-family:\"")
                            .append(primary)
                            .append("\";src:url(\"")
                            .append(url)
                            .append("\")");
                    String format = fontFormat(url);
                    if (format != null) {
                        css.append(" format(\"").append(format).append("\")");
                    }
                    css.append(";font-style:")
                            .append(safeSettings.fontStyle())
                            .append(";font-weight:")
                            .append(safeSettings.fontWeight())
                            .append(";font-display:swap;}\n");
                }
            }
        }

        List<String> exclusions =
                safeSettings.preserveIconFonts()
                        ? splitSelectors(safeSettings.iconSelectors())
                        : List.of();
        String suffix = exclusionSuffix(exclusions);
        String base = "*" + suffix;

        // Keep the simple universal rule for pages without exclusions; the higher-specificity rule
        // below beats ordinary author declarations with ID selectors.
        if (exclusions.isEmpty()) {
            css.append("*,*::before,*::after{font-family:")
                    .append(familyCss)
                    .append(" !important;}\n");
        }
        String high = "html:not(#crimsonfont-a#crimsonfont-b#crimsonfont-c) " + base;
        css.append(high)
                .append(",")
                .append(high)
                .append("::before,")
                .append(high)
                .append("::after{font-family:")
                .append(familyCss)
                .append(" !important;}\n");

        if (safeSettings.resetTypography()) {
            css.append(high)
                    .append(",")
                    .append(high)
                    .append("::before,")
                    .append(high)
                    .append("::after{letter-spacing:normal !important;word-spacing:normal !important;"
                            + "text-transform:none !important;font-feature-settings:normal !important;"
                            + "font-variant:normal !important;font-variant-ligatures:none !important;"
                            + "font-variant-alternates:normal !important;"
                            + "font-variant-position:normal !important;"
                            + "font-kerning:auto !important;}\n");
        }

        boolean scriptNeeded =
                safeSettings.injectScript()
                        || safeSettings.revealHiddenText()
                        || safeSettings.securityAudit();
        if (safeSettings.revealHiddenText()) {
            css.append(
                    ".crimsonfont-revealed{display:block !important;visibility:visible !important;"
                            + "opacity:1 !important;color:#000 !important;"
                            + "-webkit-text-fill-color:#000 !important;"
                            + "background:#fff59d !important;font-size:max(12px,1em) !important;"
                            + "text-shadow:none !important;text-indent:0 !important;"
                            + "letter-spacing:normal !important;word-spacing:normal !important;"
                            + "text-transform:none !important;font-feature-settings:normal !important;"
                            + "font-variant:normal !important;font-variant-ligatures:none !important;"
                            + "clip:auto !important;clip-path:none !important;"
                            + "overflow:visible !important;max-height:none !important;"
                            + "height:auto !important;width:auto !important;"
                            + "position:static !important;left:auto !important;top:auto !important;"
                            + "filter:none !important;-webkit-filter:none !important;"
                            + "mask:none !important;-webkit-mask:none !important;"
                            + "transform:none !important;mix-blend-mode:normal !important;"
                            + "-webkit-text-security:none !important;text-security:none !important;"
                            + "background-clip:border-box !important;"
                            + "-webkit-background-clip:border-box !important;"
                            + "fill:#000 !important;fill-opacity:1 !important;"
                            + "stroke:#000 !important;stroke-opacity:1 !important;"
                            + "outline:2px dashed #d32f2f !important;}\n");
            css.append(
                    ".crimsonfont-revealed *{color:#000 !important;"
                            + "-webkit-text-fill-color:#000 !important;opacity:1 !important;"
                            + "visibility:visible !important;text-shadow:none !important;"
                            + "filter:none !important;mask:none !important;"
                            + "transform:none !important;-webkit-text-security:none !important;"
                            + "text-security:none !important;fill:#000 !important;fill-opacity:1 !important;"
                            + "stroke:#000 !important;stroke-opacity:1 !important;}\n");
            css.append(
                    ".crimsonfont-revealed::before,.crimsonfont-revealed::after{"
                            + "display:inline !important;visibility:visible !important;"
                            + "opacity:1 !important;color:#000 !important;"
                            + "-webkit-text-fill-color:#000 !important;"
                            + "font-size:max(12px,1em) !important;"
                            + "filter:none !important;transform:none !important;"
                            + "text-shadow:none !important;}\n");
        }

        String styleContent = "/*<![CDATA[*/\n" + css + "/*]]>*/";
        String styleBlock =
                "<style "
                        + MARKER_ATTRIBUTE
                        + "=\"1\" "
                        + VERSION_ATTRIBUTE
                        + "=\""
                        + INJECTION_VERSION
                        + "\">"
                        + styleContent
                        + "</style>";

        String scriptContent = null;
        String scriptBlock = null;
        if (scriptNeeded) {
            boolean applyFont =
                    safeSettings.injectScript() || safeSettings.revealHiddenText();
            String script =
                    buildScript(
                            familyCss,
                            exclusions,
                            applyFont,
                            safeSettings.revealHiddenText(),
                            safeSettings.securityAudit());
            scriptContent = "//<![CDATA[\n" + script + "\n//]]>";
            scriptBlock =
                    "<script "
                            + MARKER_ATTRIBUTE
                            + "=\"script\" "
                            + VERSION_ATTRIBUTE
                            + "=\""
                            + INJECTION_VERSION
                            + "\">"
                            + scriptContent
                            + "</script>";
        }
        return new Injection(styleContent, styleBlock, scriptContent, scriptBlock, familyCss);
    }

    private static String buildScript(
            String familyCss,
            List<String> exclusions,
            boolean applyFont,
            boolean reveal,
            boolean audit) {
        StringBuilder js = new StringBuilder(8192);
        js.append("(function(){\n");
        js.append("  if(window.__crimsonfontApplied)return;window.__crimsonfontApplied=true;\n");
        js.append("  var F=").append(jsString(familyCss)).append(";\n");
        js.append("  var EX=[");
        for (int i = 0; i < exclusions.size(); i++) {
            if (i > 0) {
                js.append(',');
            }
            js.append(jsString(exclusions.get(i)));
        }
        js.append("];\n");
        js.append("  var APPLY_FONT=").append(applyFont ? "true" : "false").append(";\n");
        js.append("  var REVEAL=").append(reveal ? "true" : "false").append(";\n");
        js.append("  var AUDIT=").append(audit ? "true" : "false").append(";\n");
        js.append(
                """
                  var auditFindings=[],auditSeen={},probes={measureText:0,fontsCheck:0,queryLocalFonts:0},auditSent=false;
                  function shortText(s){return String(s||'').replace(/\\s+/g,' ').trim().slice(0,120);}
                  function addAudit(type,detail,sample){
                    if(!AUDIT||auditFindings.length>=40)return;
                    var d=String(detail||'').slice(0,300),s=shortText(sample),k=type+'|'+d+'|'+s;
                    if(auditSeen[k])return;auditSeen[k]=1;
                    auditFindings.push({type:type,detail:d,sample:s});
                  }
                  function allowed(el){
                    for(var i=0;i<EX.length;i++){try{if(el.matches(EX[i]))return false;}catch(e){}}
                    return true;
                  }
                  function applyFont(el){
                    if(!APPLY_FONT||!el||el.nodeType!==1||!allowed(el))return;
                    try{el.style.setProperty('font-family',F,'important');}catch(e){}
                  }
                  function parsedColor(s){
                    if(!s)return null;
                    var m=s.match(/rgba?\\(([^)]+)\\)/);
                    if(!m)return null;
                    var p=m[1].replace('/',' ').split(/[ ,]+/);
                    var r=parseFloat(p[0]),g=parseFloat(p[1]),b=parseFloat(p[2]);
                    var a=p.length>3?parseFloat(p[3]):1;
                    if(isNaN(r)||isNaN(g)||isNaN(b)||isNaN(a))return null;
                    return {r:r,g:g,b:b,a:a};
                  }
                  function sameRgb(a,b){return a&&b&&a.r===b.r&&a.g===b.g&&a.b===b.b;}
                  function effectiveBg(el){
                    var n=el;
                    while(n&&n.nodeType===1){
                      var c=parsedColor(getComputedStyle(n).backgroundColor);
                      if(c&&c.a>0.05)return c;
                      n=n.parentElement;
                    }
                    var body=document.body?parsedColor(getComputedStyle(document.body).backgroundColor):null;
                    return body&&body.a>0.05?body:{r:255,g:255,b:255,a:1};
                  }
                  function hiddenReasons(el){
                    try{
                      if(!el||!el.textContent||!el.textContent.trim())return [];
                      var tag=el.tagName;
                      if(/^(SCRIPT|STYLE|HEAD|META|LINK|TITLE|NOSCRIPT|TEMPLATE|HTML|BODY)$/.test(tag))return [];
                      var r=[],cs=getComputedStyle(el);
                      if(cs.display==='none')r.push('display');
                      if(cs.visibility==='hidden'||cs.visibility==='collapse')r.push('visibility');
                      if(parseFloat(cs.opacity)<0.1)r.push('opacity');
                      var fs=parseFloat(cs.fontSize);
                      if(!isNaN(fs)&&fs<4)r.push('tiny-font');
                      var col=parsedColor(cs.color),bg=effectiveBg(el);
                      if(col&&col.a<0.05)r.push('transparent-color');
                      if(col&&bg&&col.a>0.05&&bg.a>0.05&&sameRgb(col,bg))r.push('same-color');
                      if(cs.textIndent&&parseFloat(cs.textIndent)<-500)r.push('offscreen-indent');
                      if((cs.position==='absolute'||cs.position==='fixed')&&(parseFloat(cs.left)<-500||parseFloat(cs.top)<-500))r.push('offscreen-position');
                      if(cs.clip&&cs.clip!=='auto'&&cs.clip.replace(/\\s/g,'')==='rect(0px,0px,0px,0px)')r.push('clip');
                      if(cs.clipPath&&cs.clipPath.indexOf('inset(50%')>=0)r.push('clip-path');
                      if((cs.overflow==='hidden'||cs.overflowX==='hidden'||cs.overflowY==='hidden')&&el.getBoundingClientRect&&(el.getBoundingClientRect().width<=1||el.getBoundingClientRect().height<=1))r.push('zero-overflow');
                      var ts=cs.getPropertyValue('-webkit-text-security')||cs.getPropertyValue('text-security')||'';
                      if(ts&&ts!=='none')r.push('text-security');
                      var filt=cs.filter||cs.webkitFilter||'';
                      if(/opacity\\(0(\\.0+)?\\)|blur\\(/i.test(filt))r.push('filter');
                      var mask=cs.maskImage||cs.webkitMaskImage||'';
                      if(mask&&mask!=='none')r.push('mask');
                      var tf=cs.transform||'';
                      if(/matrix\\(0[, ]/.test(tf)||/scale\\(0\\)/.test(tf))r.push('transform');
                      if(typeof SVGElement!=='undefined'&&el instanceof SVGElement){
                        var fill=cs.fill||'',fo=parseFloat(cs.fillOpacity),fc=parsedColor(fill);
                        if(fill==='none'||(fc&&fc.a<0.05)||(!isNaN(fo)&&fo<0.05))r.push('svg-fill');
                        var stroke=cs.stroke||'',so=parseFloat(cs.strokeOpacity),sc=parsedColor(stroke);
                        if(stroke==='none'||(sc&&sc.a<0.05)||(!isNaN(so)&&so<0.05))r.push('svg-stroke');
                      }
                      if(cs.backgroundClip==='text'||cs.webkitBackgroundClip==='text')r.push('background-clip-text');
                      return r;
                    }catch(e){return [];}
                  }
                  function hiddenPseudoReasons(el,pseudo){
                    try{
                      var cs=getComputedStyle(el,pseudo),content=cs.content;
                      if(!content||content==='none'||content==='normal'||content==='""'||content==="''")return [];
                      var r=[];
                      if(cs.display==='none')r.push('display');
                      if(cs.visibility==='hidden'||cs.visibility==='collapse')r.push('visibility');
                      if(parseFloat(cs.opacity)<0.1)r.push('opacity');
                      var fs=parseFloat(cs.fontSize);
                      if(!isNaN(fs)&&fs<4)r.push('tiny-font');
                      var col=parsedColor(cs.color);
                      if(col&&col.a<0.05)r.push('transparent-color');
                      var ts=cs.getPropertyValue('-webkit-text-security')||cs.getPropertyValue('text-security')||'';
                      if(ts&&ts!=='none')r.push('text-security');
                      return r;
                    }catch(e){return [];}
                  }
                  function inspectHidden(el){
                    if(!el||el.nodeType!==1||(!REVEAL&&!AUDIT))return;
                    var reasons=hiddenReasons(el);
                    if(reasons.length){
                      if(REVEAL){try{el.classList.add('crimsonfont-revealed');}catch(e){}}
                      if(AUDIT)addAudit('hidden-text','tag='+el.tagName.toLowerCase()+' reasons='+reasons.join(','),el.textContent);
                    }
                    var pr=hiddenPseudoReasons(el,'::before'),ar=hiddenPseudoReasons(el,'::after');
                    if(pr.length||ar.length){
                      if(REVEAL){try{el.classList.add('crimsonfont-revealed');}catch(e){}}
                      if(AUDIT)addAudit('hidden-pseudo','tag='+el.tagName.toLowerCase()+' reasons='+pr.concat(ar).join(','),'');
                    }
                  }
                  function auditFonts(){
                    if(!AUDIT)return;
                    var faces=0,families={},local=0,data=0,rangeFaces=0,singleRanges=0,urls={};
                    try{
                      for(var s=0;s<document.styleSheets.length;s++){
                        var rules=null;
                        try{rules=document.styleSheets[s].cssRules;}catch(e){continue;}
                        if(!rules)continue;
                        for(var r=0;r<rules.length;r++){
                          var rule=rules[r];
                          if(!rule||!rule.style||!rule.style.getPropertyValue)continue;
                          var src=rule.style.getPropertyValue('src');
                          if(!src)continue;
                          faces++;
                          var fam=(rule.style.getPropertyValue('font-family')||'').replace(/["']/g,'').trim();
                          if(fam)families[fam]=1;
                          if(/local\\s*\\(/i.test(src))local++;
                          if(/data:/i.test(src))data++;
                          var ur=rule.style.getPropertyValue('unicode-range');
                          if(ur){
                            rangeFaces++;
                            ur.split(',').forEach(function(x){
                              var v=x.trim().toLowerCase();
                              if(/^u\\+[0-9a-f]{1,6}$/.test(v))singleRanges++;
                            });
                          }
                          var mm=src.match(/url\\(([^)]+)\\)/g)||[];
                          for(var u=0;u<mm.length;u++)urls[mm[u]]=1;
                        }
                      }
                    }catch(e){}
                    if(faces>0){
                      var fams=Object.keys(families);
                      addAudit('font-face','count='+faces+' families='+fams.slice(0,6).join(',')+' local='+local+' dataUri='+data+' unicodeRangeFaces='+rangeFaces+' singleCodepointRanges='+singleRanges+' distinctUrls='+Object.keys(urls).length,'');
                      if(singleRanges>=4&&rangeFaces>=4)addAudit('font-unicode-range-oracle','faces='+faces+' singleCodepointRanges='+singleRanges+' distinctUrls='+Object.keys(urls).length,'');
                      if(local>0)addAudit('font-local-probe','localFaces='+local,'');
                    }
                  }
                  function sendAudit(){
                    if(!AUDIT||auditSent)return;
                    auditSent=true;
                    auditFonts();
                    if(probes.measureText>0||probes.fontsCheck>0||probes.queryLocalFonts>0){
                      addAudit('font-fingerprint-api','measureText='+probes.measureText+' fontsCheck='+probes.fontsCheck+' queryLocalFonts='+probes.queryLocalFonts,'');
                    }
                    if(!auditFindings.length)return;
                    try{
                      var body=JSON.stringify({page:location.origin+location.pathname,findings:auditFindings.slice(0,40)});
                      var sent=false;
                      if(navigator.sendBeacon){
                        sent=navigator.sendBeacon('/__crimsonfont__/audit',new Blob([body],{type:'application/json'}));
                      }
                      if(!sent&&window.fetch){
                        fetch('/__crimsonfont__/audit',{method:'POST',body:body,headers:{'Content-Type':'application/json'},keepalive:true});
                      }
                    }catch(e){}
                  }
                  function installProbeHooks(){
                    if(!AUDIT)return;
                    try{
                      if(typeof CanvasRenderingContext2D!=='undefined'&&CanvasRenderingContext2D.prototype.measureText&&!CanvasRenderingContext2D.prototype.measureText.__cf){
                        var origMT=CanvasRenderingContext2D.prototype.measureText;
                        var wrappedMT=function(){probes.measureText++;return origMT.apply(this,arguments);};
                        wrappedMT.__cf=true;
                        CanvasRenderingContext2D.prototype.measureText=wrappedMT;
                      }
                    }catch(e){}
                    try{
                      if(document.fonts&&document.fonts.check&&!document.fonts.check.__cf){
                        var origCheck=document.fonts.check;
                        var wrappedCheck=function(){probes.fontsCheck++;return origCheck.apply(this,arguments);};
                        wrappedCheck.__cf=true;
                        document.fonts.check=wrappedCheck;
                      }
                    }catch(e){}
                    try{
                      if(typeof window.queryLocalFonts==='function'&&!window.queryLocalFonts.__cf){
                        var origQLF=window.queryLocalFonts;
                        var wrappedQLF=function(){probes.queryLocalFonts++;return origQLF.apply(this,arguments);};
                        wrappedQLF.__cf=true;
                        window.queryLocalFonts=wrappedQLF;
                      }
                    }catch(e){}
                  }
                  function processFrame(el){
                    if(!el||el.nodeType!==1)return;
                    var tag=el.tagName;
                    if(tag!=='IFRAME'&&tag!=='FRAME')return;
                    try{
                      var doc=el.contentDocument;
                      if(doc&&doc.documentElement){processTree(doc.documentElement);observe(doc.documentElement);}
                      if(!el.__crimsonfontFrame){
                        el.__crimsonfontFrame=true;
                        el.addEventListener('load',function(){
                          try{var d=el.contentDocument;if(d&&d.documentElement){processTree(d.documentElement);observe(d.documentElement);}}catch(e){}
                        });
                      }
                    }catch(e){}
                  }
                  function processTree(root){
                    if(!root)return;
                    if(root.nodeType===1){applyFont(root);inspectHidden(root);processFrame(root);}
                    if(!root.querySelectorAll)return;
                    var all=root.querySelectorAll('*');
                    for(var i=0;i<all.length;i++){
                      var el=all[i];
                      applyFont(el);inspectHidden(el);
                      if(el.shadowRoot)processTree(el.shadowRoot);
                      processFrame(el);
                    }
                  }
                  function observe(root){
                    if(!root||!window.MutationObserver||root.__crimsonfontObserved)return;
                    root.__crimsonfontObserved=true;
                    try{
                      var o=new MutationObserver(function(muts){
                        for(var i=0;i<muts.length;i++){
                          var added=muts[i].addedNodes;
                          for(var j=0;j<added.length;j++){
                            var n=added[j];
                            if(n.nodeType===1){processTree(n);}
                          }
                        }
                      });
                      o.observe(root,{childList:true,subtree:true});
                    }catch(e){}
                  }
                  function init(){
                    var root=document.documentElement;
                    if(!root)return;
                    installProbeHooks();
                    processTree(root);observe(root);
                    try{
                      var orig=Element.prototype.attachShadow;
                      if(orig&&!orig.__crimsonfontWrapped){
                        var wrapped=function(init){var r=orig.call(this,init);try{processTree(r);observe(r);}catch(e){}return r;};
                        wrapped.__crimsonfontWrapped=true;
                        Element.prototype.attachShadow=wrapped;
                      }
                    }catch(e){}
                    if(AUDIT)setTimeout(sendAudit,2500);
                  }
                  if(document.readyState==='loading'){
                    document.addEventListener('DOMContentLoaded',init,{once:true});
                  }
                  init();
                })();
                """);
        return js.toString();
    }

    /** Splices the style block into the document, replacing an earlier injected block. */
    public static String inject(String html, String styleBlock) {
        return inject(html, styleBlock, null);
    }

    /** Splices the style and optional script blocks into the document. */
    public static String inject(String html, String styleBlock, String scriptBlock) {
        if (html == null || html.isEmpty()) {
            return html;
        }
        if ((styleBlock == null || styleBlock.isEmpty())
                && (scriptBlock == null || scriptBlock.isEmpty())) {
            return html;
        }
        return HtmlDocument.parse(html).replaceInjection(styleBlock, scriptBlock);
    }

    /** Removes real enforcing CSP meta tags; report-only declarations are kept. */
    public static String stripCspMeta(String html) {
        if (html == null || html.isEmpty()) {
            return html;
        }
        return HtmlDocument.parse(html).stripCspMeta();
    }

    /** Rewrites real enforcing CSP meta tags through the given function. */
    public static String rewriteCspMeta(String html, Function<String, String> transform) {
        if (html == null || html.isEmpty() || transform == null) {
            return html;
        }
        return HtmlDocument.parse(html).rewriteCspMetas(transform);
    }

    /**
     * Parses and injects in one pass, applying the CSP meta transform at the same time. Returns
     * the original document if nothing changed.
     */
    public static String applyToDocument(
            String html,
            String styleBlock,
            String scriptBlock,
            Function<String, String> cspMetaTransform) {
        if (html == null || html.isEmpty()) {
            return html;
        }
        return HtmlDocument.parse(html).replaceInjection(styleBlock, scriptBlock, cspMetaTransform);
    }

    /** Computes the base64 SHA-256 CSP hash source for a text node. */
    public static String sha256Base64(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return Base64.getEncoder().encodeToString(digest.digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    /** Returns whether a source URL identifies the bundled font. */
    public static boolean isBuiltinSource(String raw) {
        return raw != null
                && CrimsonFontSettings.BUILTIN_SOURCE.equalsIgnoreCase(raw.trim());
    }

    /** Returns whether a family name can be used as configured. */
    public static boolean isValidFamily(String raw) {
        if (raw == null) {
            return false;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > 200) {
            return false;
        }
        if (trimmed.indexOf('\n') >= 0 || trimmed.indexOf('\r') >= 0 || trimmed.indexOf('\t') >= 0) {
            return false;
        }
        return FAMILY.matcher(trimmed).matches();
    }

    /** Returns whether a CSS fallback family list is valid. */
    public static boolean isValidFallback(String raw) {
        return isValidFamily(raw);
    }

    /** Returns whether a local font path has a usable format (the file itself may not exist yet). */
    public static boolean isValidLocalFontPath(String raw) {
        if (raw == null) {
            return false;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()
                || trimmed.length() > 1024
                || trimmed.indexOf('\n') >= 0
                || trimmed.indexOf('\r') >= 0
                || trimmed.indexOf('\0') >= 0) {
            return false;
        }
        return new File(trimmed).isAbsolute();
    }

    /** Returns whether a local font path exists and is a readable regular file. */
    public static boolean isReadableLocalFontFile(String raw) {
        if (!isValidLocalFontPath(raw)) {
            return false;
        }
        File file = new File(raw.trim());
        return file.isFile() && file.canRead();
    }

    /** Returns whether a source URL is empty, the bundled font, or an http(s) URL with a host. */
    public static boolean isValidSourceUrl(String raw) {
        if (raw == null) {
            return true;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || isBuiltinSource(trimmed)) {
            return true;
        }
        if (trimmed.length() > MAX_URL_LENGTH || !URL.matcher(trimmed).matches()) {
            return false;
        }
        try {
            URI uri = URI.create(trimmed);
            String scheme = uri.getScheme();
            if (scheme == null
                    || (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme))) {
                return false;
            }
            String host = uri.getHost();
            return host != null && !host.isEmpty();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Returns whether a selector list is safe to place in CSS. */
    public static String sanitizeSelectorList(String raw) {
        if (raw == null) {
            return "";
        }
        List<String> valid = new ArrayList<>();
        for (String part : raw.split(",")) {
            String candidate = part.trim();
            if (!candidate.isEmpty()
                    && candidate.length() <= 200
                    && SELECTOR_PART.matcher(candidate).matches()) {
                valid.add(candidate);
            }
        }
        return String.join(",", valid);
    }

    /** Splits a sanitized selector list into entries. */
    public static List<String> splitSelectors(String raw) {
        List<String> out = new ArrayList<>();
        String cleaned = sanitizeSelectorList(raw);
        if (cleaned.isEmpty()) {
            return out;
        }
        for (String part : cleaned.split(",")) {
            String candidate = part.trim();
            if (!candidate.isEmpty()) {
                out.add(candidate);
            }
        }
        return out;
    }

    /** Returns whether all non-empty lines of an exclusion-pattern list are valid regexes. */
    public static boolean isValidExcludePatterns(String raw) {
        if (raw == null || raw.isBlank()) {
            return true;
        }
        for (String line : raw.split("\\R")) {
            String candidate = line.trim();
            if (candidate.isEmpty()) {
                continue;
            }
            try {
                Pattern.compile(candidate);
            } catch (RuntimeException e) {
                return false;
            }
        }
        return true;
    }

    /** Returns whether a font weight value is supported. */
    public static boolean isValidWeight(String raw) {
        return raw != null && raw.trim().toLowerCase(Locale.ROOT).matches("normal|bold|bolder|lighter|[1-9]00");
    }

    /** Returns whether a font style value is supported. */
    public static boolean isValidStyle(String raw) {
        return raw != null && raw.trim().toLowerCase(Locale.ROOT).matches("normal|italic|oblique");
    }

    /** Removes anything that could escape a CSS family string; falls back to the default. */
    public static String sanitizeFamily(String raw) {
        if (raw == null) {
            return DEFAULT_FAMILY;
        }
        String cleaned =
                raw.replace("\"", "")
                        .replace("'", "")
                        .replace("\\", "")
                        .replace("/*", "")
                        .replace("*/", "")
                        .replace("{", "")
                        .replace("}", "")
                        .replace(";", "")
                        .replace("<", "")
                        .replace(">", "")
                        .replaceAll("[\\r\\n\\t]+", " ")
                        .trim();
        if (cleaned.isEmpty()) {
            return DEFAULT_FAMILY;
        }
        return isValidFamily(cleaned) ? cleaned : DEFAULT_FAMILY;
    }

    /** Validates a source URL, returning an empty string when absent or unusable. */
    public static String sanitizeSourceUrl(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (isBuiltinSource(trimmed)) {
            return CrimsonFontSettings.BUILTIN_SOURCE;
        }
        return isValidSourceUrl(trimmed) ? trimmed : "";
    }

    private static String sanitizeEffectiveSourceUrl(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith(LOCAL_PREFIX)) {
            // Local synthetic URLs are generated by FontAssetService; reject control characters
            // and quote/attribute breakouts just in case.
            if (trimmed.indexOf('"') >= 0
                    || trimmed.indexOf('\'') >= 0
                    || trimmed.indexOf('<') >= 0
                    || trimmed.indexOf('>') >= 0
                    || trimmed.indexOf('\\') >= 0
                    || trimmed.indexOf(' ') >= 0) {
                return "";
            }
            return trimmed;
        }
        return sanitizeSourceUrl(trimmed);
    }

    /** Returns whether the source URL points at a stylesheet. */
    public static boolean isStylesheet(String url) {
        if (url == null) {
            return false;
        }
        String path = pathOf(url).toLowerCase(Locale.ROOT);
        return CSS_FILE.matcher(path).find() || CSS_ENDPOINT.matcher(path).find();
    }

    /** Returns the OpenType format hint for a font file URL, or {@code null}. */
    public static String fontFormat(String url) {
        if (url == null) {
            return null;
        }
        Matcher matcher = FONT_FILE.matcher(pathOf(url));
        if (!matcher.find()) {
            return null;
        }
        switch (matcher.group(1).toLowerCase(Locale.ROOT)) {
            case "ttf":
            case "ttc":
                return "truetype";
            case "otf":
                return "opentype";
            case "woff":
                return "woff";
            case "woff2":
                return "woff2";
            case "svg":
                return "svg";
            case "eot":
                return "embedded-opentype";
            default:
                return null;
        }
    }

    private static String primaryFamily(String families) {
        int comma = families.indexOf(',');
        String first = (comma < 0 ? families : families.substring(0, comma)).trim();
        return first.isEmpty() ? null : first;
    }

    private static String cssFamilyList(String families) {
        String[] parts = families.split(",");
        StringBuilder out = new StringBuilder(families.length() + 16);
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                out.append(',');
            }
            String part = parts[i].trim();
            if (isGenericFamily(part)) {
                out.append(part);
            } else {
                out.append('"').append(part).append('"');
            }
        }
        return out.toString();
    }

    private static boolean hasGenericFamily(String families) {
        for (String part : families.split(",")) {
            if (isGenericFamily(part.trim())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isGenericFamily(String part) {
        return GENERIC_FAMILIES.contains(part.toLowerCase(Locale.ROOT));
    }

    private static String exclusionSuffix(List<String> exclusions) {
        StringBuilder suffix = new StringBuilder();
        for (String selector : exclusions) {
            suffix.append(":not(").append(selector).append(')');
        }
        return suffix.toString();
    }

    private static String jsString(String value) {
        StringBuilder out = new StringBuilder(value.length() + 8);
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\':
                    out.append("\\\\");
                    break;
                case '"':
                    out.append("\\\"");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                case '<':
                    out.append("\\u003c");
                    break;
                case '>':
                    out.append("\\u003e");
                    break;
                case '&':
                    out.append("\\u0026");
                    break;
                default:
                    if (c < 0x20) {
                        out.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                    break;
            }
        }
        out.append('"');
        return out.toString();
    }

    private static String pathOf(String url) {
        int end = url.length();
        for (int i = 0; i < url.length(); i++) {
            char c = url.charAt(i);
            if (c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        return url.substring(0, end);
    }
}
