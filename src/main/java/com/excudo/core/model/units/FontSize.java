package com.excudo.core.model.units;

import java.util.Locale;

/**
 * A font size. OOXML stores it in hundredths of a point (sz="1600" is 16pt);
 * people and agents give it in points. Two plain ints with different units
 * kept being mixed up (set-text once wrote sz="16", a 0.16pt run), so a size
 * is made from a named unit and written out only through {@link #toOoxml}.
 *
 * <p>Range is OOXML's ST_TextFontSize: 1 to 4000 points.
 */
public record FontSize(int hundredths) implements Comparable<FontSize> {

    public static final int MIN_HUNDREDTHS = 100;
    public static final int MAX_HUNDREDTHS = 400000;

    public FontSize {
        if (hundredths < MIN_HUNDREDTHS || hundredths > MAX_HUNDREDTHS) {
            throw new IllegalArgumentException("A font size is 1 to 4000 points, not "
                + format(hundredths / 100.0) + "pt");
        }
    }

    /** From points: 16, 10.5. */
    public static FontSize points(double points) {
        return new FontSize((int) Math.round(points * 100));
    }

    /** From hundredths of a point, OOXML's unit: 1600 is 16pt. */
    public static FontSize hundredths(int hundredths) {
        return new FontSize(hundredths);
    }

    /** From an OOXML sz attribute ("1600"); null for an absent or empty one. */
    public static FontSize ooxml(String sz) {
        if (sz == null || sz.isBlank()) return null;
        return new FontSize(Integer.parseInt(sz.trim()));
    }

    /** From what a person typed, in points ("16", "10.5", "16pt"), with a message saying what's wrong. */
    public static FontSize parsePoints(String raw) {
        String v = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT).replaceFirst("pt$", "").trim();
        double points;
        try {
            points = Double.parseDouble(v);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Font size must be a number of points, not '" + raw + "'");
        }
        if (points < 1 || points > 4000) {
            throw new IllegalArgumentException("Font size must be 1 to 4000 points, not " + raw);
        }
        return points(points);
    }

    public double points() {
        return hundredths / 100.0;
    }

    /** The sz attribute value. */
    public String toOoxml() {
        return String.valueOf(hundredths);
    }

    /** This size times {@code factor}, e.g. 0.7 for a title strip's smaller text. */
    public FontSize scaled(double factor) {
        return new FontSize((int) Math.round(hundredths * factor));
    }

    @Override
    public int compareTo(FontSize other) {
        return Integer.compare(hundredths, other.hundredths);
    }

    @Override
    public String toString() {
        return format(points()) + "pt";
    }

    private static String format(double points) {
        return points == Math.rint(points) ? String.valueOf((long) points) : String.valueOf(points);
    }
}
