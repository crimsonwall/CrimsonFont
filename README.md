# Crimson Font

A [ZAP](https://www.zaproxy.org/) add-on that **replaces every font on websites you browse through
ZAP with a font of your choice**, and can reveal text hidden with CSS tricks.

By default it uses the bundled [Sans Bullshit Sans](https://github.com/RoelN/SansBullshitSans) — a
Droid Sans derivative (Apache 2.0, licence text included in the add-on) that turns marketing copy
into what it actually says. No third-party CDN is contacted by the browser.

Part of the CrimsonWall plugin family (`crimsonsocks`, `crimsonjwt`, `crimsoncaptcha`,
`crimsonview`, …).

## What it does

Crimson Font works on browser-bound proxy traffic only:

- **HTML/XHTML responses** get a small `<style>` block and, by default, a small `<script>` block
  before the real `</head>`. HTML is parsed by a linear tokenizer (not regexes), so tags inside
  scripts, comments, CDATA or raw-text elements are never mistaken for document structure. CSS and
  JS are wrapped in CDATA comments so `application/xhtml+xml` stays well-formed.
- **The stylesheet** uses both the classic `*` rule and a higher-specificity rule, quotes every
  family name, supports a fallback list, typography reset, icon-font exclusions and a built-in
  `Reveal hidden text` mode.
- **The script** sets inline `font-family: ... !important` on elements, walks open shadow roots,
  wraps `attachShadow` for future roots and watches DOM mutations. This covers pages with inline
  `!important` and shadow DOM that a stylesheet alone cannot beat.
- **Network-level font replacement** (on by default) replaces proxied font file responses with the
  chosen font bytes when the source is a font file or the bundled font. That covers canvas text,
  SVG loaded as an image and pages that otherwise keep their fonts.
- **Fonts are served locally by ZAP** from same-origin `/__crimsonfont__/...` URLs. Remote font
  files and stylesheets are fetched server-side through ZAP, cached in memory, and stylesheet URLs
  are rewritten to local synthetic asset URLs. The browser does not need CORS or contact the font
  provider.
- **Remote font requests are blocked before forwarding** (default on). Page-declared font requests
  (`Sec-Fetch-Dest: font`, font `Accept`, font file extensions) are answered locally with the
  chosen font bytes when available (otherwise 204) so third-party tracking/exfiltration beacons
  and malicious font downloads never leave ZAP; blocked requests are recorded in diagnostics.
- **Automatic security analysis**:
  - a ZAP passive scan rule (`CrimsonFontPassiveScanner`, plugin id 60400) analyses HTML/XHTML/CSS
    for hidden-text CSS and invisible Unicode, `unicode-range` exfiltration oracles, `local()`
    font probes, font fingerprinting APIs, font obfuscation combinations and legacy/embedded font
    formats, and raises ZAP alerts with evidence/solution/references;
  - an opt-in **Browser security audit** script checks computed hidden text (including
    `text-security`, filters/masks/transform/SVG fill/background-clip, pseudo-elements), CSSOM
    `@font-face` declarations and unicode-range/local() patterns, and instruments `measureText`/
    `document.fonts.check`/`queryLocalFonts` usage, reporting findings through a same-origin
    synthetic `/__crimsonfont__/audit` endpoint into the Crimson Font diagnostics tab;
  - proxied font binaries are inspected defensively (TTF/OTF/WOFF) for risky/legacy/color/Graphite
    tables, excessive GSUB single/ligature substitutions and simple `cmap`/`post` glyph-name
    mismatches (e.g. U+0041 mapped to glyph B), with findings recorded in diagnostics.
- **Reveal hardening** covers `text-security`/`-webkit-text-security`, filters, masks, transforms,
  mix-blend-mode, SVG fill/stroke, background-clip:text, pseudo-elements and ligature reset in
  addition to the earlier hidden-text patterns.
- **CSP is relaxed minimally by default**: the SHA-256 hash of the injected style/script and
  `'self'` for local font assets are added to the existing directives; every other directive is
  kept. `Strip` (enforcing policies only; Report-Only is always kept) and `Leave` modes are also
  available.
- **History stays clean**: modifications run in a proxy listener ordered after ZAP's history
  capture and passive-scan listener. History, the Sites tree and passive scanning see the real
  target response; only the browser receives the modified page. Synthetic font assets are served
  before forwarding and are not recorded in history.
- **Cache-safe**: modified responses drop `ETag`, `Last-Modified`, `Expires` and digest headers and
  are sent with `Cache-Control: no-store, no-cache, must-revalidate`; conditional request headers
  are stripped for HTML navigation requests so old unmodified pages cannot be reused via 304.
- **Conservative about encoding**: bodies that ZAP cannot decode, bodies whose charset does not
  round-trip losslessly, bodies larger than 5 MB, `Content-Disposition: attachment` responses (when
  enabled) and partial/304 responses are left byte-for-byte alone. XHTML XML declarations are
  honoured.
- **Diagnostics**: every modification, skip (charset, encoding, size, attachment, cache-304,
  unsupported font encoding) and error is recorded in a bounded log and shown in the
  **Crimson Font** tab, with counters in the API.

## Behaviour worth knowing about

- **Only proxied browsing is rewritten.** Spider, active scan, fuzzer and AJAX spider traffic does
  not pass through the proxy listener, so scan results and reports keep reflecting the real target.
- **Icon fonts are replaced unless "Preserve icon fonts" is enabled.** The default exclusion
  selectors cover Font Awesome, Material Icons, Glyphicons and Bootstrap Icons; customize them in
  Options.
- **Shadow DOM, inline `!important`, canvas and SVG-as-image** need the script and/or network font
  replacement, which are on by default. With the script disabled or CSP left untouched on a strict
  page, those cases fall back to the normal stylesheet behaviour.
- **Font files are fetched by ZAP, not the browser.** The bundled font needs no network access; a
  remote source URL is fetched through ZAP's connection settings (proxy chain, TLS, timeouts) and
  cached in memory. ZAP writes each download to a temporary file and deletes it after the read.
- **ZAP contacts a remote font host early.** When Crimson Font is enabled, ZAP loads the remote
  source at start and after each settings change. It does not wait for the first page.
- **A remote stylesheet can name at most 16 different asset hosts.** Other URLs load nothing.
- **The asset address check is not tied to the connection.** A host name that changes its address
  between the check and the request can pass the check.
- **The icon font check is a heuristic.** It reads the path of the font URL. It can miss an icon
  font or match a text font. With an installed font source, a missed icon font gets 204.
- **HTML attachments** are rewritten unless "Skip HTML attachments" is enabled.
- **Reveal hidden text** marks elements hidden by display/opacity/visibility, tiny font size,
  transparent or same-as-background colour, negative text-indent, off-screen positioning, clipping
  or zero-size overflow, and overrides them with a visible highlight. It automatically enables the
  script.
- **CSP Report-Only is never changed or removed.** In `Strip` mode only enforcing policies are
  removed for the browser; the stored history entry still has the original headers.
- **Relax mode** adds hashes plus `'self'` only. A page whose CSP is a Report-Only policy, or that
  has no CSP, needs no change.

## Configuration (Tools → Options → Crimson Font)

The panel has three tabs: **Font**, **Behaviour and scope**, and **Preview** (live validation and
the exact CSS that will be injected).

| Setting | Default | Notes |
|---|---|---|
| Replace fonts on proxied pages | on | Master switch; also Tools menu, **CF** toolbar button, and API. |
| Preset | Custom | Sans Bullshit Sans (built-in), Sans-serif, Monospace, Comic Sans MS (installed). |
| Font family | `SansBullshitSans` | CSS family list; Unicode names, spaces, dots, dashes, plus and ampersand are accepted and quoted safely. |
| Fallback family | `sans-serif` | Appended when the family list has no generic family. |
| Source type | Bundled font | Locally installed, local font file (with file chooser), font file URL, stylesheet URL, bundled font or auto-detect. |
| Font source URL | `builtin:sansbullshit` | Font file (`.ttf`, `.otf`, `.woff`, `.woff2`, `.svg`, `.eot`, `.ttc`), local path or stylesheet (`.css`, Google Fonts `/css2`). Empty means an installed font. |
| Test source | — | Fetches the source through ZAP and reports HTTP status, content type, size, CORS, detected family and errors. |
| Weight / Style | `400` / `normal` | Emitted in the `@font-face` rule. |
| Content-Security-Policy | Relax | Relax (hashes + `'self'`), Strip enforcing headers/meta, Leave untouched. |
| Apply to | All proxied HTML | Or only URLs in ZAP scope. |
| Exclude URL patterns | empty | One Java regex per line, matched against `scheme://host[:port]/path`. |
| Replace font files on the wire | on | Replace proxied font binaries with the chosen font and inspect the original binary. |
| Block remote font requests | on | Stop page font requests before forwarding; serve local bytes or 204. |
| Browser security audit | off | Inject opt-in audit script; findings go to diagnostics as **Finding** entries. |
| Inject script | on | Inline `!important`, shadow DOM and DOM mutations. |
| Reveal hidden text | off | Mark/reveal CSS-hidden text; enables the script. |
| Reset typography | off | Force spacing, case transform, feature settings and variants to normal. |
| Preserve icon fonts | off | Exclude the configured selectors from replacement. |
| Icon selectors | Font Awesome, Material Icons, Glyphicons, Bootstrap Icons | Comma-separated CSS selectors. |
| Skip HTML attachments | off | Leave `Content-Disposition: attachment` HTML unchanged. |

Anything invalid is rejected by the Options panel and validated again when configuration is loaded.
Configuration is stored in ZAP's `config.xml` under the `crimsonfont` node. The legacy
`stripCsp` key is migrated to `cspMode`. Messages are available in English and Dutch
(`Messages_nl_NL.properties`); add further `Messages_<locale>.properties` files to translate the UI.

## Tools and UI

- **Tools → Replace fonts (Crimson Font)**: global toggle.
- **Tools → Crimson Font font presets**: quick font switching; names are localised.
- **Tools → Crimson Font options...**: opens ZAP Options directly on the Crimson Font panel.
- **Crimson A toolbar button**: toggle with an icon instead of cryptic text; tooltip shows the
  active font and state. Right-click for a quick menu (toggle, presets, Options..., Diagnostics).
- **Right-click a message → Exclude/Include this site**: label reflects the current state;
  adds/removes a host-level host regex (`https?://host...`) in `excludePatterns`.
- **Crimson Font tab**: quick status row (replace-fonts checkbox, active font, **Options...**
  button); diagnostics table (time, result, reason, URL, detail, byte counts) with localised
  outcomes/reasons (including FINDING audit results and blocked font requests), colour-coded
  outcome column, outcome filter (including **Finding**), search, empty/no-match states, a detail
  pane for long URLs/details, **Copy URL** / **Copy details** buttons, tooltips, and coalesced
  live refresh. ZAP **Alerts** also receive the passive scan rule findings.
- **Options → Crimson Font**: three tabs (Font, Behaviour and scope, Effective CSS) with titled
  sections and tab tooltips; preset picker that switches to Custom on manual edits; sample preview
  for bundled, installed and local file fonts; always-available local file chooser; Test source
  with localised colour-coded status; always-visible validation footer; Reveal hidden text
  automatically enables and locks the script option; Copy CSS button and effective CSS preview;
  Clear exclusion patterns button; reload hint; accessible labels, tooltips and theme-aware
  colours (light/dark).

## API and Automation Framework

API prefix: `crimsonfont`.

- Views: `status`, `log`, `presets`.
- Actions: `setEnabled`, `setFont`, `setCspMode`, `setOption` (any option by name), `clearLog`,
  `testSource`.
- Automation Framework job type: `crimsonfont` (loaded only when the automation add-on is
  installed). Parameters mirror the options; see the max template or
  `af/CrimsonFontAutomationJob.java`.

Example automation plan:

```yaml
- type: crimsonfont
  parameters:
    enabled: true
    family: SansBullshitSans
    sourceUrl: builtin:sansbullshit
    sourceType: BUILTIN
    cspMode: RELAX
    revealHiddenText: false
```

## Building

```bash
./gradlew build
```

The add-on is written to `build/zapAddOn/bin/crimsonfont-beta-0.2.1.zap`. Load it in ZAP via
**File > Load Add-on File...** (or **Tools > Manage Add-ons**, then **Load Add-on from File**).

The optional Automation Framework job is compiled against the automation add-on. The build looks
for `~/.ZAP/plugin/automation-beta-0.62.0.zap` by default; override it with
`-PautomationAddonJar=/path/to/automation-beta-0.62.0.zap`. If automation is not installed in ZAP,
Crimson Font still loads and the job extension is simply skipped.

If `~/.gradle/gradle.properties` points `org.gradle.java.home` at an invalid path, pass
`-Dorg.gradle.java.home=/usr/lib/jvm/java-17-openjdk-amd64`.

## Layout

```
src/main/java/com/crimsonwall/crimsonfont/
├── ExtensionCrimsonFont.java        extension entry point, UI, presets, menu/toolbar wiring
├── config/CrimsonFontParam.java     persisted settings + legacy migration/validation
├── config/CrimsonFontSettings.java  immutable per-response snapshot + defaults/enums
├── inject/HtmlDocument.java         linear HTML tokenizer (tags, attributes, raw text, comments)
├── inject/FontInjector.java         CSS/JS generation, HTML splicing, CSP meta rewriting
├── inject/CspPolicy.java            minimal CSP hash/origin relaxation
├── assets/FontAssetService.java     local synthetic font/css/asset serving, caching, probing
├── assets/RemoteFetcher.java        server-side fetch abstraction
├── assets/ZapRemoteFetcher.java     fetch through ZAP HttpSender
├── listener/FontProxyListener.java  response rewrite after history, network font replacement
├── listener/LocalFontProxyListener.java  same-origin synthetic asset server
├── diagnostics/ModificationLog.java bounded log of modified/skipped responses
├── api/CrimsonFontAPI.java          ZAP API views/actions
├── af/CrimsonFontAutomationJob.java optional Automation Framework job
├── af/ExtensionCrimsonFontAutomation.java optional job registration
├── ui/OptionsCrimsonFontPanel.java  three-tab options panel with preview/test/validation
├── ui/CrimsonFontLogPanel.java      diagnostics tab
└── ui/ExcludeSitePopupMenu.java     right-click site include/exclude
src/main/resources/com/crimsonwall/crimsonfont/resources/
├── Messages.properties              English messages (UI, API, help keys)
├── SansBullshitSans.ttf             bundled default font
└── SansBullshitSans-LICENSE.txt     Apache 2.0 licence text
src/main/javahelp/com/crimsonwall/crimsonfont/resources/help/  JavaHelp helpset
```

## Tests

```bash
./gradlew test
```

The suite covers the HTML tokenizer (hostile quote input/linear time, scripts, comments,
doctype, XHTML/CDATA), CSS/JS generation, CSP relaxation, source planning/caching/CSS rewriting/
SSRF guards, proxy rewriting (headers, cache, CSP modes, charset losslessness, gzip, attachments,
exclusions, size cap), synthetic asset serving, diagnostics, options panel round-trip/validation,
API and Automation Framework job.
