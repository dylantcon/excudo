package com.excudo.core.geometry;

import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.units.Emu;

import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;

/**
 * A line's path as someone writes it, "M 1in 2in L 4in 2in", read into the box
 * it fills and the same path inside that box in EMU, which is how a freeform
 * shape holds it.
 *
 * @param box  where the path runs on the slide
 * @param path the path from the box's top left corner, as M, L and C
 */
public record DrawnPath(ShapeGeometry box, String path) {

    private static final String FORM = "a path is M x y, then L x y, H x, V y or C x1 y1 x2 y2 x y, "
        + "with positions like 1in, 72pt or 914400 (EMU)";

    /** Read {@code text}, whose 0 0 is at {@code originX}, {@code originY} on the slide. */
    public static DrawnPath parse(String text, long originX, long originY) {
        String[] t = text.trim().split("[\\s,]+");
        Path2D.Double drawn = new Path2D.Double();
        StringBuilder all = new StringBuilder();
        java.util.List<Object> parts = new java.util.ArrayList<>(); // letters, and points as long[]
        long x = 0, y = 0;
        for (int i = 0; i < t.length; ) {
            String letter = t[i++];
            int numbers = switch (letter) {
                case "M", "L" -> 2;
                case "H", "V" -> 1;
                case "C" -> 6;
                default -> throw new IllegalArgumentException("'" + letter + "' in the path isn't understood: " + FORM);
            };
            if (parts.isEmpty() && !letter.equals("M")) throw new IllegalArgumentException("the path must start with M: " + FORM);
            long[] n = new long[numbers];
            for (int k = 0; k < numbers; k++) {
                if (i >= t.length) throw new IllegalArgumentException("the path's last " + letter + " is missing a number: " + FORM);
                try {
                    n[k] = Emu.parse(t[i++]).value();
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("'" + t[i - 1] + "' in the path isn't a position: " + FORM);
                }
            }
            if (letter.equals("H")) n = new long[] {n[0], y};
            if (letter.equals("V")) n = new long[] {x, n[0]};
            x = n[n.length - 2];
            y = n[n.length - 1];
            switch (letter) {
                case "M" -> drawn.moveTo(x, y);
                case "C" -> drawn.curveTo(n[0], n[1], n[2], n[3], x, y);
                default -> drawn.lineTo(x, y);
            }
            parts.add(letter.equals("H") || letter.equals("V") ? "L" : letter);
            parts.add(n);
        }
        Rectangle2D bounds = drawn.getBounds2D();
        if (Math.max(bounds.getWidth(), bounds.getHeight()) <= Emu.PER_POINT) {
            throw new IllegalArgumentException("the path is a point long or less, too small to see. Its numbers are positions, "
                + "not fractions: " + FORM);
        }
        long left = Math.round(bounds.getMinX()), top = Math.round(bounds.getMinY());
        for (Object part : parts) {
            if (part instanceof String letter) {
                all.append(all.isEmpty() ? "" : " ").append(letter);
            } else {
                long[] n = (long[]) part;
                for (int k = 0; k < n.length; k++) all.append(' ').append(n[k] - (k % 2 == 0 ? left : top));
            }
        }
        return new DrawnPath(new ShapeGeometry(originX + left, originY + top,
            Math.round(bounds.getMaxX()) - left, Math.round(bounds.getMaxY()) - top, 0), all.toString());
    }
}
