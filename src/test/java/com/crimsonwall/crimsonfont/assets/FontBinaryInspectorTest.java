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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.crimsonwall.crimsonfont.assets.FontBinaryInspector.Result;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Synthetic binary font tests for the defensive font inspector. */
class FontBinaryInspectorTest {

    private static byte[] cmapFormat12(int[][] groups) throws Exception {
        ByteArrayOutputStream sub = new ByteArrayOutputStream();
        DataOutputStream s = new DataOutputStream(sub);
        int length = 16 + groups.length * 12;
        s.writeShort(12);
        s.writeShort(0);
        s.writeInt(length);
        s.writeInt(0);
        s.writeInt(groups.length);
        for (int[] group : groups) {
            s.writeInt(group[0]);
            s.writeInt(group[1]);
            s.writeInt(group[2]);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(out);
        d.writeShort(0);
        d.writeShort(1);
        d.writeShort(3);
        d.writeShort(10);
        d.writeInt(12);
        d.write(sub.toByteArray());
        return out.toByteArray();
    }

    private static byte[] postFormat1() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(out);
        d.writeInt(0x00010000);
        d.write(new byte[28]);
        return out.toByteArray();
    }

    private static byte[] gsubLigatures(int subTables) throws Exception {
        int lookupOffset = 4;
        int lookupStart = 10 + lookupOffset;
        int subArray = 6 + subTables * 2;
        int subStart = lookupStart + subArray;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(out);
        d.writeInt(0x00010000);
        d.writeShort(0);
        d.writeShort(0);
        d.writeShort(10);
        d.writeShort(1);
        d.writeShort(lookupOffset);
        d.writeShort(4); // ligature substitution
        d.writeShort(0);
        d.writeShort(subTables);
        for (int i = 0; i < subTables; i++) {
            d.writeShort(subArray);
        }
        d.write(new byte[6]);
        assertEquals(subStart + 6, out.size());
        return out.toByteArray();
    }

    private static byte[] sfnt(Map<String, byte[]> tables) throws Exception {
        int numTables = tables.size();
        int headerSize = 12 + numTables * 16;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(out);
        d.writeInt(0x00010000);
        d.writeShort(numTables);
        d.writeShort(0);
        d.writeShort(0);
        d.writeShort(0);
        for (Map.Entry<String, byte[]> entry : tables.entrySet()) {
            int tableOffset = offsetOf(tables, entry.getKey(), headerSize);
            d.write(entry.getKey().getBytes(StandardCharsets.ISO_8859_1), 0, 4);
            d.writeInt(0);
            d.writeInt(tableOffset);
            d.writeInt(entry.getValue().length);
        }
        for (byte[] data : tables.values()) {
            d.write(data);
            int pad = ((data.length + 3) & ~3) - data.length;
            if (pad > 0) {
                d.write(new byte[pad]);
            }
        }
        return out.toByteArray();
    }

    private static int offsetOf(Map<String, byte[]> tables, String key, int headerSize) {
        int offset = headerSize;
        for (Map.Entry<String, byte[]> entry : tables.entrySet()) {
            if (entry.getKey().equals(key)) {
                return offset;
            }
            offset += (entry.getValue().length + 3) & ~3;
        }
        return offset;
    }

    @Test
    void detectsRiskyTablesGsubAndGlyphNameMismatch() throws Exception {
        Map<String, byte[]> tables = new LinkedHashMap<>();
        tables.put("cmap", cmapFormat12(new int[][] {{0x41, 0x42, 37}, {0x30, 0x39, 20}}));
        tables.put("post", postFormat1());
        tables.put("GSUB", gsubLigatures(25));
        tables.put("SVG ", new byte[8]);
        byte[] font = sfnt(tables);

        Result result = FontBinaryInspector.inspect(font);

        assertEquals("ttf", result.format());
        assertTrue(result.riskyTables().contains("SVG "));
        assertEquals(1, result.lookupCount());
        assertEquals(25, result.ligatureSubstitutions());
        assertTrue(result.cmapMappings() > 0);
        assertTrue(
                result.glyphMismatches().stream().anyMatch(m -> m.contains("U+0041 (A) -> glyph 'B'")),
                result.glyphMismatches().toString());
        assertTrue(
                result.findings().stream().anyMatch(f -> f.contains("risky/legacy/color")),
                result.findings().toString());
        assertTrue(
                result.findings().stream().anyMatch(f -> f.contains("ligature substitutions")),
                result.findings().toString());
        assertTrue(
                result.findings().stream().anyMatch(f -> f.contains("differently named glyphs")),
                result.findings().toString());
    }

    @Test
    void handlesWoff2AndMalformedInputGracefully() {
        byte[] woff2 = new byte[] {'w', 'O', 'F', '2', 0, 0, 0, 0, 0, 0, 0, 0};
        Result result = FontBinaryInspector.inspect(woff2);
        assertEquals("woff2", result.format());
        assertTrue(
                result.findings().stream().anyMatch(f -> f.contains("WOFF2")),
                result.findings().toString());

        assertNotNull(FontBinaryInspector.inspect(new byte[] {1, 2, 3}));
        assertTrue(FontBinaryInspector.inspect(new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12})
                .findings()
                .isEmpty());
        assertNotNull(FontBinaryInspector.inspect(null));
    }
}
