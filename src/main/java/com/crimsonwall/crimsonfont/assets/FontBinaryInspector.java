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

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.Inflater;

/**
 * Lightweight, defensive font binary inspector for sfnt (TTF/OTF) and WOFF1 fonts. It does not
 * execute or fully parse every table; it extracts structural indicators useful for security
 * review: risky/legacy tables, GSUB substitution statistics and simple cmap/post glyph-name
 * mismatches (e.g. U+0041 mapped to a glyph named B).
 */
public final class FontBinaryInspector {

    private static final int MAX_TABLE_BYTES = 5_000_000;
    private static final int MAX_TOTAL_BYTES = 20_000_000;

    private static final Set<String> RISKY_TABLES =
            Set.of(
                    "Silf",
                    "Glat",
                    "Gloc",
                    "Feat",
                    "Sill",
                    "SVG ",
                    "COLR",
                    "CPAL",
                    "CBDT",
                    "CBLC",
                    "sbix",
                    "EBDT",
                    "EBLC");

    private static final String[] MAC_GLYPH_NAMES = {
        ".notdef", ".null", "nonmarkingreturn", "space", "exclam", "quotedbl", "numbersign",
        "dollar", "percent", "ampersand", "quotesingle", "parenleft", "parenright", "asterisk",
        "plus", "comma", "hyphen", "period", "slash", "zero", "one", "two", "three", "four",
        "five", "six", "seven", "eight", "nine", "colon", "semicolon", "less", "equal",
        "greater", "question", "at", "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K",
        "L", "M", "N", "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z",
        "bracketleft", "backslash", "bracketright", "asciicircum", "underscore", "grave", "a",
        "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m", "n", "o", "p", "q",
        "r", "s", "t", "u", "v", "w", "x", "y", "z", "braceleft", "bar", "braceright",
        "asciitilde"
    };

    /** Inspection result. */
    public record Result(
            String format,
            List<String> riskyTables,
            int lookupCount,
            int singleSubstitutions,
            int ligatureSubstitutions,
            int cmapMappings,
            List<String> glyphMismatches,
            List<String> findings) {}

    private FontBinaryInspector() {}

    private static final int MAX_MAPPED_CODE_POINTS = 200_000;

    /** Inspects font bytes and returns findings; never throws on malformed input. */
    public static Result inspect(byte[] bytes) {
        if (bytes == null || bytes.length < 12) {
            return empty("unknown");
        }
        try {
            String format;
            Map<String, byte[]> tables = new LinkedHashMap<>();
            if (startsWith(bytes, 'w', 'O', 'F', '2')) {
                format = "woff2";
                return new Result(
                        format,
                        List.of(),
                        0,
                        0,
                        0,
                        0,
                        List.of(),
                        List.of("WOFF2 font detected (offline table inspection not available)"));
            } else if (startsWith(bytes, 'w', 'O', 'F', 'F')) {
                format = "woff";
                tables = parseWoff(bytes);
            } else if (startsWith(bytes, 0, 1, 0, 0)
                    || startsWith(bytes, 'O', 'T', 'T', 'O')
                    || startsWith(bytes, 't', 'r', 'u', 'e')) {
                format = startsWith(bytes, 'O', 'T', 'T', 'O') ? "otf" : "ttf";
                tables = parseSfnt(bytes, 0);
            } else if (startsWith(bytes, 't', 't', 'c', 'f')) {
                format = "ttc";
                ByteBuffer bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
                int first = bb.getInt(12);
                tables = parseSfnt(bytes, first);
            } else {
                return empty("unknown");
            }
            if (tables.isEmpty()) {
                return empty(format);
            }
            List<String> risky = new ArrayList<>();
            for (String name : tables.keySet()) {
                if (RISKY_TABLES.contains(name)) {
                    risky.add(name);
                }
            }
            Set<String> findings = new LinkedHashSet<>();
            if (!risky.isEmpty()) {
                findings.add(
                        "Font contains risky/legacy/color or Graphite tables: "
                                + String.join(", ", risky));
            }
            GsubStats gsub = parseGsub(tables.get("GSUB"));
            if (gsub.lookupCount > 0) {
                if (gsub.singleSubstitutions > 100) {
                    findings.add(
                            "GSUB has "
                                    + gsub.singleSubstitutions
                                    + " single-substitution lookups (glyph remapping/obfuscation is likely)");
                }
                if (gsub.ligatureSubstitutions > 20) {
                    findings.add(
                            "GSUB has "
                                    + gsub.ligatureSubstitutions
                                    + " ligature substitutions (check for word/ligature obfuscation)");
                }
                if (gsub.lookupCount > 200) {
                    findings.add("GSUB has an unusually large number of lookups: " + gsub.lookupCount);
                }
            }
            CmapPost cmap = parseCmapAndPost(tables.get("cmap"), tables.get("post"));
            if (cmap.mappings > 0 && cmap.mappings < 20) {
                findings.add("Font cmap contains only " + cmap.mappings + " character mappings");
            }
            if (!cmap.mismatches.isEmpty()) {
                findings.add(
                        "Font maps characters to differently named glyphs: "
                                + String.join(", ", cmap.mismatches.subList(0, Math.min(8, cmap.mismatches.size()))));
            }
            return new Result(
                    format,
                    List.copyOf(risky),
                    gsub.lookupCount,
                    gsub.singleSubstitutions,
                    gsub.ligatureSubstitutions,
                    cmap.mappings,
                    List.copyOf(cmap.mismatches),
                    new ArrayList<>(findings));
        } catch (RuntimeException e) {
            return empty("error");
        }
    }

    private static Result empty(String format) {
        return new Result(format, List.of(), 0, 0, 0, 0, List.of(), List.of());
    }

    private static Map<String, byte[]> parseSfnt(byte[] bytes, int base) {
        Map<String, byte[]> tables = new LinkedHashMap<>();
        if (base < 0 || base + 12 > bytes.length) {
            return tables;
        }
        ByteBuffer bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        int numTables = bb.getShort(base + 4) & 0xffff;
        int dir = base + 12;
        int total = 0;
        for (int i = 0; i < numTables; i++) {
            int rec = dir + i * 16;
            if (rec + 16 > bytes.length) {
                break;
            }
            String tag = new String(bytes, rec, 4, StandardCharsets.ISO_8859_1);
            int offset = bb.getInt(rec + 8);
            int length = bb.getInt(rec + 12);
            if (offset < 0
                    || length < 0
                    || offset > bytes.length
                    || length > MAX_TABLE_BYTES
                    || offset > bytes.length - length) {
                continue;
            }
            int end = offset + length;
            total += end - offset;
            if (total > MAX_TOTAL_BYTES) {
                break;
            }
            byte[] data = new byte[end - offset];
            System.arraycopy(bytes, offset, data, 0, data.length);
            tables.putIfAbsent(tag, data);
        }
        return tables;
    }

    private static Map<String, byte[]> parseWoff(byte[] bytes) {
        Map<String, byte[]> tables = new LinkedHashMap<>();
        if (bytes.length < 44) {
            return tables;
        }
        ByteBuffer bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
        int numTables = bb.getShort(12) & 0xffff;
        int total = 0;
        for (int i = 0; i < numTables; i++) {
            int rec = 44 + i * 20;
            if (rec + 20 > bytes.length) {
                break;
            }
            String tag = new String(bytes, rec, 4, StandardCharsets.ISO_8859_1);
            int offset = bb.getInt(rec + 4);
            int compLength = bb.getInt(rec + 8);
            int origLength = bb.getInt(rec + 12);
            if (offset < 0
                    || compLength < 0
                    || origLength < 0
                    || origLength > MAX_TABLE_BYTES
                    || offset > bytes.length
                    || compLength > bytes.length - offset) {
                continue;
            }
            int end = offset + compLength;
            byte[] raw = new byte[compLength];
            System.arraycopy(bytes, offset, raw, 0, compLength);
            byte[] data;
            try {
                if (compLength < origLength) {
                    data = inflate(raw, origLength);
                } else {
                    data = raw;
                }
            } catch (RuntimeException e) {
                continue;
            }
            total += data.length;
            if (total > MAX_TOTAL_BYTES) {
                break;
            }
            tables.putIfAbsent(tag, data);
        }
        return tables;
    }

    private static byte[] inflate(byte[] raw, int expected) {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(raw);
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(expected, MAX_TABLE_BYTES));
            byte[] buf = new byte[4096];
            int remaining = Math.min(expected, MAX_TABLE_BYTES);
            while (!inflater.finished() && remaining > 0) {
                int n = inflater.inflate(buf, 0, Math.min(buf.length, remaining));
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) {
                        break;
                    }
                } else {
                    out.write(buf, 0, n);
                    remaining -= n;
                }
            }
            return out.toByteArray();
        } catch (Exception e) {
            return new byte[0];
        } finally {
            inflater.end();
        }
    }

    private record GsubStats(
            int lookupCount, int singleSubstitutions, int ligatureSubstitutions) {}

    private static GsubStats parseGsub(byte[] gsub) {
        if (gsub == null || gsub.length < 10) {
            return new GsubStats(0, 0, 0);
        }
        try {
            ByteBuffer bb = ByteBuffer.wrap(gsub).order(ByteOrder.BIG_ENDIAN);
            int lookupListOffset = bb.getShort(8) & 0xffff;
            if (lookupListOffset + 2 > gsub.length) {
                return new GsubStats(0, 0, 0);
            }
            int lookupCount = bb.getShort(lookupListOffset) & 0xffff;
            int single = 0;
            int ligature = 0;
            for (int i = 0; i < lookupCount && i < 2000; i++) {
                int offPos = lookupListOffset + 2 + i * 2;
                if (offPos + 2 > gsub.length) {
                    break;
                }
                int lookupOffset = lookupListOffset + (bb.getShort(offPos) & 0xffff);
                if (lookupOffset + 6 > gsub.length) {
                    continue;
                }
                int type = bb.getShort(lookupOffset) & 0xffff;
                int subCount = bb.getShort(lookupOffset + 4) & 0xffff;
                for (int j = 0; j < subCount && j < 1000; j++) {
                    int subPos = lookupOffset + 6 + j * 2;
                    if (subPos + 2 > gsub.length) {
                        break;
                    }
                    int subOffset = lookupOffset + (bb.getShort(subPos) & 0xffff);
                    if (subOffset + 6 > gsub.length) {
                        continue;
                    }
                    if (type == 1) {
                        single++;
                    } else if (type == 4) {
                        ligature++;
                    } else if (type == 7) {
                        // Extension substitution: format(2), extensionLookupType(2), extensionOffset(4)
                        if (subOffset + 8 <= gsub.length) {
                            int extType = bb.getShort(subOffset + 2) & 0xffff;
                            if (extType == 1) {
                                single++;
                            } else if (extType == 4) {
                                ligature++;
                            }
                        }
                    }
                }
            }
            return new GsubStats(lookupCount, single, ligature);
        } catch (RuntimeException e) {
            return new GsubStats(0, 0, 0);
        }
    }

    private record CmapPost(int mappings, List<String> mismatches) {}

    private static CmapPost parseCmapAndPost(byte[] cmap, byte[] post) {
        if (cmap == null || cmap.length < 4) {
            return new CmapPost(0, List.of());
        }
        try {
            Map<Integer, Integer> codepointToGlyph = parseCmap(cmap);
            if (codepointToGlyph.isEmpty()) {
                return new CmapPost(0, List.of());
            }
            Map<Integer, String> glyphNames = parsePost(post);
            if (glyphNames.isEmpty()) {
                return new CmapPost(codepointToGlyph.size(), List.of());
            }
            List<String> mismatches = new ArrayList<>();
            for (int cp = 0x20; cp <= 0x7e; cp++) {
                Integer glyph = codepointToGlyph.get(cp);
                if (glyph == null) {
                    continue;
                }
                String actual = glyphNames.get(glyph);
                String expected = expectedGlyphName(cp);
                if (actual == null || expected == null) {
                    continue;
                }
                String normalised = normaliseGlyphName(actual);
                if (normalised == null || normalised.isEmpty()) {
                    continue;
                }
                if (!normalised.equals(expected)
                        && normalised.length() <= 20
                        && !normalised.startsWith("g")
                        && !normalised.startsWith("glyph")) {
                    mismatches.add(
                            String.format(
                                    Locale.ROOT,
                                    "U+%04X (%s) -> glyph '%s'",
                                    cp,
                                    printable(cp),
                                    normalised));
                }
            }
            return new CmapPost(codepointToGlyph.size(), mismatches);
        } catch (RuntimeException e) {
            return new CmapPost(0, List.of());
        }
    }

    private static Map<Integer, Integer> parseCmap(byte[] cmap) {
        Map<Integer, Integer> map = new HashMap<>();
        if (cmap.length < 4) {
            return map;
        }
        ByteBuffer bb = ByteBuffer.wrap(cmap).order(ByteOrder.BIG_ENDIAN);
        int numTables = bb.getShort(2) & 0xffff;
        int chosen = -1;
        int chosenScore = -1;
        for (int i = 0; i < numTables; i++) {
            int rec = 4 + i * 8;
            if (rec + 8 > cmap.length) {
                break;
            }
            int platform = bb.getShort(rec) & 0xffff;
            int encoding = bb.getShort(rec + 2) & 0xffff;
            int offset = bb.getInt(rec + 4);
            if (offset < 0 || offset + 2 > cmap.length) {
                continue;
            }
            int format = bb.getShort(offset) & 0xffff;
            int score = 0;
            if (platform == 3 && encoding == 10) {
                score = 4;
            } else if (platform == 3 && encoding == 1) {
                score = 3;
            } else if (platform == 0 && format == 12) {
                score = 4;
            } else if (platform == 0) {
                score = 2;
            } else if (platform == 3 && encoding == 0) {
                score = 1;
            }
            if (score > chosenScore && (format == 4 || format == 12)) {
                chosenScore = score;
                chosen = offset;
            }
        }
        if (chosen < 0) {
            return map;
        }
        // A small hostile font can name billions of code points. Stop at a fixed total.
        int budget = MAX_MAPPED_CODE_POINTS;
        try {
            int format = bb.getShort(chosen) & 0xffff;
            if (format == 4) {
                int segCount = (bb.getShort(chosen + 6) & 0xffff) / 2;
                int endCodes = chosen + 14;
                int startCodes = endCodes + segCount * 2 + 2;
                int idDeltas = startCodes + segCount * 2;
                int idRangeOffsets = idDeltas + segCount * 2;
                for (int i = 0; i < segCount && budget > 0; i++) {
                    int end = bb.getShort(endCodes + i * 2) & 0xffff;
                    int start = bb.getShort(startCodes + i * 2) & 0xffff;
                    int delta = bb.getShort(idDeltas + i * 2);
                    int rangeOffsetPos = idRangeOffsets + i * 2;
                    int rangeOffset = bb.getShort(rangeOffsetPos) & 0xffff;
                    if (start > end || end == 0xffff) {
                        continue;
                    }
                    // The budget covers all segments. Segments can overlap.
                    for (int cp = start; cp <= end && cp <= 0xffff && budget-- > 0; cp++) {
                        int glyph;
                        if (rangeOffset == 0) {
                            glyph = (cp + delta) & 0xffff;
                        } else {
                            int glyphPos = rangeOffsetPos + rangeOffset + (cp - start) * 2;
                            if (glyphPos + 2 > cmap.length) {
                                continue;
                            }
                            glyph = bb.getShort(glyphPos) & 0xffff;
                            if (glyph != 0) {
                                glyph = (glyph + delta) & 0xffff;
                            }
                        }
                        if (glyph != 0) {
                            map.put(cp, glyph);
                        }
                    }
                }
            } else if (format == 12) {
                long groups = bb.getInt(chosen + 12) & 0xffffffffL;
                int pos = chosen + 16;
                for (long g = 0; g < groups && g < 10000 && budget > 0; g++) {
                    if (pos + 12 > cmap.length) {
                        break;
                    }
                    int start = bb.getInt(pos);
                    int end = bb.getInt(pos + 4);
                    int startGlyph = bb.getInt(pos + 8);
                    pos += 12;
                    if (start < 0 || end < start || end - start > 100000) {
                        continue;
                    }
                    for (int cp = start; cp <= end && budget-- > 0; cp++) {
                        map.put(cp, startGlyph + (cp - start));
                    }
                }
            }
        } catch (RuntimeException e) {
            // Malformed subtable: keep what was parsed.
        }
        return map;
    }

    private static Map<Integer, String> parsePost(byte[] post) {
        Map<Integer, String> names = new HashMap<>();
        if (post == null || post.length < 32) {
            return names;
        }
        ByteBuffer bb = ByteBuffer.wrap(post).order(ByteOrder.BIG_ENDIAN);
        int version = bb.getInt(0);
        if (version == 0x00010000) {
            for (int i = 0; i < MAC_GLYPH_NAMES.length; i++) {
                names.put(i, MAC_GLYPH_NAMES[i]);
            }
        } else if (version == 0x00020000) {
            if (post.length < 34) {
                return names;
            }
            int numGlyphs = bb.getShort(32) & 0xffff;
            if (post.length < 34 + numGlyphs * 2) {
                return names;
            }
            int[] indices = new int[numGlyphs];
            int maxIndex = 0;
            for (int i = 0; i < numGlyphs; i++) {
                indices[i] = bb.getShort(34 + i * 2) & 0xffff;
                if (indices[i] < 258) {
                    if (indices[i] < MAC_GLYPH_NAMES.length) {
                        names.put(i, MAC_GLYPH_NAMES[indices[i]]);
                    }
                } else {
                    maxIndex = Math.max(maxIndex, indices[i] - 258);
                }
            }
            int pos = 34 + numGlyphs * 2;
            String[] custom = new String[maxIndex + 1];
            for (int i = 0; i <= maxIndex; i++) {
                if (pos >= post.length) {
                    break;
                }
                int len = post[pos] & 0xff;
                pos++;
                if (pos + len > post.length) {
                    break;
                }
                custom[i] = new String(post, pos, len, StandardCharsets.ISO_8859_1);
                pos += len;
            }
            for (int i = 0; i < numGlyphs; i++) {
                if (indices[i] >= 258) {
                    int idx = indices[i] - 258;
                    if (idx >= 0 && idx < custom.length && custom[idx] != null) {
                        names.put(i, custom[idx]);
                    }
                }
            }
        }
        return names;
    }

    private static String expectedGlyphName(int cp) {
        if (cp == 0x20) {
            return "space";
        }
        if (cp >= 0x41 && cp <= 0x5a) {
            return String.valueOf((char) cp);
        }
        if (cp >= 0x61 && cp <= 0x7a) {
            return String.valueOf((char) cp);
        }
        if (cp >= 0x30 && cp <= 0x39) {
            String[] digits = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine"};
            return digits[cp - 0x30];
        }
        return switch (cp) {
            case 0x21 -> "exclam";
            case 0x22 -> "quotedbl";
            case 0x23 -> "numbersign";
            case 0x24 -> "dollar";
            case 0x25 -> "percent";
            case 0x26 -> "ampersand";
            case 0x27 -> "quotesingle";
            case 0x28 -> "parenleft";
            case 0x29 -> "parenright";
            case 0x2a -> "asterisk";
            case 0x2b -> "plus";
            case 0x2c -> "comma";
            case 0x2d -> "hyphen";
            case 0x2e -> "period";
            case 0x2f -> "slash";
            case 0x3a -> "colon";
            case 0x3b -> "semicolon";
            case 0x3c -> "less";
            case 0x3d -> "equal";
            case 0x3e -> "greater";
            case 0x3f -> "question";
            case 0x40 -> "at";
            case 0x5b -> "bracketleft";
            case 0x5c -> "backslash";
            case 0x5d -> "bracketright";
            case 0x5e -> "asciicircum";
            case 0x5f -> "underscore";
            case 0x60 -> "grave";
            case 0x7b -> "braceleft";
            case 0x7c -> "bar";
            case 0x7d -> "braceright";
            case 0x7e -> "asciitilde";
            default -> null;
        };
    }

    private static String normaliseGlyphName(String name) {
        if (name == null) {
            return null;
        }
        String value = name.trim();
        if (value.regionMatches(true, 0, "uni", 0, 3) && value.length() >= 7) {
            try {
                int cp = Integer.parseInt(value.substring(3, 7), 16);
                if (cp >= 0x20 && cp <= 0x7e) {
                    String expected = expectedGlyphName(cp);
                    if (expected != null) {
                        return expected;
                    }
                }
                return String.valueOf((char) cp);
            } catch (NumberFormatException e) {
                // Treat as a normal glyph name below.
            }
        }
        return value;
    }

    private static String printable(int cp) {
        return cp >= 0x20 && cp <= 0x7e ? String.valueOf((char) cp) : "?";
    }

    private static boolean startsWith(byte[] data, int... expected) {
        if (data.length < expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if ((data[i] & 0xff) != (expected[i] & 0xff)) {
                return false;
            }
        }
        return true;
    }
}
