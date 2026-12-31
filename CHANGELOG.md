# Changelog

## [0.2.2] - 2026-12-31

### Changed

- The add-on display name now reads "Crimson Font" (a space after "Crimson") everywhere it is shown: menus, tabs, dialogs, help and the options title.

### Fixed

- The options page shows no HTML source. Long text wraps and tabs scroll.
- Font API, obfuscation and risky format alerts show again. ZAP marked them as false positives.
- The other font alerts have Medium confidence, as intended.
- The passive scan rule does not slow down on large CSS without closing characters.
- The log table does not render page text as HTML in any column.
- Hidden CSS without another signal does not raise "font obfuscation".
- Fonts on an IPv6 literal host load again.
- ZAP loads a remote source at start and after a settings change.
- ZAP rewrites remote CSS in the background. One stylesheet can name at most 16 asset hosts.
- The icon font check reads only the URL path.
- A very large remote response does not fill the memory.
- The Tools menu items no longer log a `MissingResourceException`, and they show the correct text.
- Pages do not ask a failed stylesheet host again during the failure time.
- Pages do not download the fonts of a large stylesheet again.
- A remote `url()` value with many spaces no longer keeps the CSS rewrite busy for minutes.

## [0.2.1] - 2026-12-30

### Fixed
- CSP relax mode no longer adds hashes to a policy that allows inline code.
- Proxy listeners no longer wait for a remote font. A first request can answer 503 while it loads.
  Failed fetches are remembered for a short time.
- The injected script no longer adds one observer for each added node.
- Hostile fonts, unclosed style or script tags and many ampersands no longer exhaust ZAP.
- Page text is not rendered as HTML in the log table. Audit reports are limited to their own site.
- The local font path is no longer in the page CSS.
- Known icon fonts pass through when "Preserve icon fonts" is on.
- JSON answers and script requests with an HTML type are not changed.
- Normal font-size and opacity values are no longer "hidden text".
- Redirects and resolved addresses of asset URLs are checked.
- A URL given to the API or automation replaces a local file source.

## 0.2.0 (2026-12-29)

Security, correctness, UI and feature overhaul following the 29 December review.

- Replaced all regex HTML splicing with a linear HTML tokenizer (`HtmlDocument`): scripts, comments,
  CDATA and raw-text elements are never parsed as tags, doctypes stay first, and hostile unterminated
  `<meta` input no longer causes exponential backtracking (ReDoS).
- XHTML-safe CSS/JS injection with CDATA wrappers; CSP meta rewriting uses real attributes only and
  keeps Report-Only policies.
- Modifications moved to a proxy listener ordered after ZAP history capture and passive scan, so
  history, Sites tree and passive scanning keep the original response; synthetic font assets are
  served without forwarding or history entries.
- Cache safety: modified responses drop validators/digests, send no-store headers, and HTML
  navigation requests drop conditional headers so 304s cannot keep unmodified/old-font pages.
- CSP modes: Relax (default; SHA-256 hashes of injected style/script plus `'self'` only), Strip
  enforcing policies, or Leave; Report-Only is never changed.
- Bundled Sans Bullshit Sans (Apache 2.0) and serve all fonts locally from same-origin
  `/__crimsonfont__/` endpoints; remote fonts/stylesheets are fetched server-side through ZAP and
  cached in memory, with CSS asset rewriting and SSRF guards.
- Network-level font replacement for proxied font binaries (covers canvas, SVG images, page
  `!important` and shadow DOM when a font file/bundled source is used).
- Injected script sets inline `font-family: ... !important`, walks open shadow roots and observes
  DOM mutations; higher-specificity CSS rules added as a fallback.
- Reveal hidden text mode (CSS-hidden text detection and visible highlight), reset typography and
  icon-font preservation selectors.
- Configurable weight/style, fallback family, explicit source type, Unicode family names, strict
  URI validation, exclude URL patterns, in-scope-only scope, attachment skipping, body size cap
  and XML declaration charset support.
- Diagnostics: bounded modification/skip log, CrimsonFont tab, counters, sanitized URL logging.
- Options panel redesigned into Font / Behaviour and scope / Preview tabs with presets, sample
  preview, Test source (HTTP status, type, size, CORS, detected family), live CSS preview, inline
  validation, tooltips, label associations and CSP warnings.
- Tools menu presets, CF toolbar toggle with status tooltip, right-click site include/exclude.
- ZAP API (`status`, `log`, `presets`, `setEnabled`, `setFont`, `setCspMode`, `setOption`,
  `clearLog`, `testSource`) and optional Automation Framework job type `crimsonfont`.
- UI/usability follow-up: always-enabled local font chooser, global validation status footer,
  preset auto-sync to localised Custom, Reveal-hidden-text/script dependency, localised and
  colour-coded Test source status (stale results invalidated), local font sample preview, global
  reset restoring all options, titled Behaviour sections, Copy CSS with feedback, additional
  tooltips/accessible names/label associations, theme-aware colours, crimson "A" toolbar/tab icon,
  localised preset names, dynamic Exclude/Include site popup, and diagnostics filter/search/detail
  pane/empty states/colour-coded localised outcomes.
- Ease-of-use follow-up: direct **CrimsonFont options...** Tools menu entry and toolbar right-click
  quick menu (toggle, presets, options, diagnostics); diagnostics quick status row with replace-fonts
  checkbox, active font and Options... button plus Copy URL / Copy details actions; Clear
  exclusion-patterns button; clearer "Effective CSS" tab name, tab tooltips and reload hint;
  localised sample text. Full review in `easeofuse.md`.
- Font-attack automation (research in `font-attacks.md`): ZAP passive scan rule
  `CrimsonFontPassiveScanner` (plugin id 60400) for hidden text/invisible Unicode, unicode-range
  exfiltration oracles, local() probes, font fingerprinting APIs, obfuscation combinations and
  risky/legacy font formats; pre-forward remote font request firewall (serves chosen font bytes or
  204, logs blocked requests); opt-in browser security audit script with synthetic
  `/__crimsonfont__/audit` beacon, computed hidden-text/text-security/pseudo-element/SVG/filter
  detection, CSSOM @font-face/unicode-range analysis and measureText/fonts.check/queryLocalFonts
  instrumentation; defensive TTF/OTF/WOFF binary inspector (risky tables, GSUB statistics,
  cmap/post glyph-name mismatch findings) integrated with response replacement; extended reveal
  CSS/typography reset; new config/UI/API/AF options `blockRemoteFontRequests` and `securityAudit`;
  diagnostics FINDING outcome/filter/localisation and API findings/audit counters.
- JavaHelp documentation for the add-on and options panel; configuration validation/migration on
  load (legacy `stripCsp` migrates to `cspMode`).
- Test suite expanded to cover the tokenizer/ReDoS, XHTML, CSP modes/hashes, cache headers,
  network font replacement, asset service/SSRF guards, diagnostics, options panel, API and
  Automation job.

## 0.1.0 (2026-11-10)

Initial release.

- Replaces every font on HTML responses proxied through ZAP with a user-chosen font, using an
  injected `@font-face` plus a `* { font-family: … !important }` rule that outranks the page's
  own declarations, including inline styles.
- Default font: [Sans Bullshit Sans](https://github.com/RoelN/SansBullshitSans), served from
  jsDelivr (CORS-enabled) with `font-display: swap`.
- Configurable font family and source: font files are declared with `@font-face`, `.css` and
  Google Fonts `/css2` URLs are pulled in with `@import`, and an empty source uses a locally
  installed font. A comma separated family list keeps its structure, with every name quoted on its
  own and only the first one registered by `@font-face`.
- Proxied browsing only: spider, scanner and fuzzer responses are never modified.
- Transparent handling of compressed responses (`Content-Encoding` preserved, `Content-Length`
  recalculated, stale `Digest`/`Content-MD5` headers dropped).
- Optional stripping of Content-Security-Policy on modified pages so the injected style is not
  blocked — response headers as well as `<meta http-equiv="Content-Security-Policy">`
  declarations (on by default).
- Injection is placed after any `charset` declaration in the first 1024 bytes, never before it,
  and is marked `data-crimsonfont` so a document is only modified once.
- Responses that would not survive being written back are left byte for byte alone: bodies ZAP
  cannot decompress, and bodies whose charset would re-encode the page differently than the server
  sent it (an undeclared legacy encoding, or a page claiming UTF-8 that is not).
- Tools → Options panel plus a Tools menu toggle for switching replacement on and off.
