package com.ma.arkcommit;

import com.intellij.ui.JBColor;

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;

/** 自绘的 AI 星芒图标，跟随明暗主题，避免用 IDE 自带的灯泡。 */
final class ArkIcons {

    private ArkIcons() {
    }

    static final Icon GENERATE = new SparkleIcon();

    private static final class SparkleIcon implements Icon {

        private static final Color LIGHT = new JBColor(new Color(0x6C707E), new Color(0xB9BBC0));

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                g2.translate(x, y);
                g2.setColor(LIGHT);
                g2.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

                // 主星：四角尖芒
                g2.fill(sparkle(6.0, 9.8, 5.6));
                // 次星：右上角小星芒
                g2.fill(sparkle(11.9, 4.6, 3.3));
            } finally {
                g2.dispose();
            }
        }

        /** 四角星：外四点 + 45° 处的小内凹点。 */
        private static Path2D sparkle(double cx, double cy, double radius) {
            double inner = radius * 0.22;
            Path2D.Double path = new Path2D.Double();
            for (int i = 0; i < 8; i++) {
                double angle = Math.toRadians(-90 + i * 45);
                double r = (i % 2 == 0) ? radius : inner;
                double px = cx + Math.cos(angle) * r;
                double py = cy + Math.sin(angle) * r;
                if (i == 0) {
                    path.moveTo(px, py);
                } else {
                    path.lineTo(px, py);
                }
            }
            path.closePath();
            return path;
        }

        @Override
        public int getIconWidth() {
            return 16;
        }

        @Override
        public int getIconHeight() {
            return 16;
        }
    }
}