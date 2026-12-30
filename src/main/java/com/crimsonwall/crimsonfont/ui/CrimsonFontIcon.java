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
package com.crimsonwall.crimsonfont.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import org.zaproxy.zap.utils.DisplayUtils;

/** Small crimson square with a white serif letter used as the add-on icon. */
public final class CrimsonFontIcon implements Icon {

    private final ImageIcon delegate;

    private CrimsonFontIcon(int size) {
        int scaled = Math.max(12, DisplayUtils.getScaledSize(size));
        BufferedImage image = new BufferedImage(scaled, scaled, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(
                    RenderingHints.KEY_TEXT_ANTIALIASING,
                    RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int inset = Math.max(1, scaled / 16);
            int arc = Math.max(3, scaled / 3);
            g.setColor(new Color(0xB7, 0x1C, 0x1C));
            g.fillRoundRect(inset, inset, scaled - 2 * inset, scaled - 2 * inset, arc, arc);
            g.setColor(new Color(0x7F, 0x0D, 0x0D));
            g.setStroke(new BasicStroke(Math.max(1f, scaled / 14f)));
            g.drawRoundRect(inset, inset, scaled - 2 * inset, scaled - 2 * inset, arc, arc);
            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SERIF, Font.BOLD, Math.max(9, Math.round(scaled * 0.82f))));
            String letter = "A";
            var metrics = g.getFontMetrics();
            int x = (scaled - metrics.stringWidth(letter)) / 2;
            int y = (scaled - metrics.getHeight()) / 2 + metrics.getAscent();
            g.drawString(letter, x, y);
        } finally {
            g.dispose();
        }
        delegate = new ImageIcon(image);
    }

    /** Returns the default 16px icon. */
    public static Icon icon() {
        return new CrimsonFontIcon(16);
    }

    @Override
    public int getIconWidth() {
        return delegate.getIconWidth();
    }

    @Override
    public int getIconHeight() {
        return delegate.getIconHeight();
    }

    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        delegate.paintIcon(c, g, x, y);
    }
}
