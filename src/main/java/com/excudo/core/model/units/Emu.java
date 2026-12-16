package com.excudo.core.model.units;

import java.util.Locale;

/**
 * A length in EMU, OOXML's unit for positions and sizes: 914400 to the
 * inch, 12700 to the point, 9525 to a pixel (96 per inch, as PowerPoint
 * counts them), 360000 to the centimetre.
 *
 * <p>Positions and sizes are stored as EMU longs throughout (ShapeGeometry
 * and the writers all agree on the unit); what went wrong was converting to
 * and from other units by hand. Every such conversion, and parsing what a
 * person or agent typed, goes through here.
 */
public record Emu(long value) implements Comparable<Emu> {

    public static final long PER_INCH = 914400L;
    public static final long PER_POINT = 12700L;
    public static final long PER_PIXEL = 9525L;
    public static final long PER_CM = 360000L;
    public static final long PER_MM = 36000L;

    /** A bare number at least this large is EMU; a smaller one is points (see {@link #parse}). */
    public static final double BARE_EMU_THRESHOLD = 10_000;

    public static final Emu ZERO = new Emu(0);

    public static Emu inches(double inches) { return new Emu(Math.round(inches * PER_INCH)); }
    public static Emu points(double points) { return new Emu(Math.round(points * PER_POINT)); }
    public static Emu pixels(double pixels) { return new Emu(Math.round(pixels * PER_PIXEL)); }
    public static Emu cm(double cm) { return new Emu(Math.round(cm * PER_CM)); }
    public static Emu mm(double mm) { return new Emu(Math.round(mm * PER_MM)); }

    /**
     * What a person or agent typed: "1.5in", "72pt", "220px", "2.5cm", "8mm",
     * "914400emu", or a bare number, which is EMU when it's 10000 or more
     * and points below that. Commands once disagreed (one read a bare number
     * as EMU, another as points) and a width of 10515600 became 133 billion
     * EMU; no value is plausible in both, as 10,000pt is 139 inches and
     * 10,000 EMU under a point.
     */
    public static Emu parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Coordinate value cannot be null or empty");
        }
        String t = text.trim().toLowerCase(Locale.ROOT);
        if (t.endsWith("emu")) return new Emu(parseLong(t.substring(0, t.length() - 3), text));
        if (t.endsWith("in")) return inches(number(t, 2, text));
        if (t.endsWith("pt")) return points(number(t, 2, text));
        if (t.endsWith("px")) return pixels(number(t, 2, text));
        if (t.endsWith("cm")) return cm(number(t, 2, text));
        if (t.endsWith("mm")) return mm(number(t, 2, text));
        double n = number(t, 0, text);
        return Math.abs(n) >= BARE_EMU_THRESHOLD ? new Emu(Math.round(n)) : points(n);
    }

    public double inches() { return (double) value / PER_INCH; }
    public double points() { return (double) value / PER_POINT; }
    public double pixels() { return (double) value / PER_PIXEL; }

    public Emu plus(Emu other) { return new Emu(value + other.value); }
    public Emu scaled(double factor) { return new Emu(Math.round(value * factor)); }

    /** The attribute value. */
    public String toOoxml() { return String.valueOf(value); }

    @Override
    public int compareTo(Emu other) { return Long.compare(value, other.value); }

    /** "1.5in". */
    @Override
    public String toString() {
        String s = String.format(Locale.US, "%.3f", inches()).replaceAll("\\.?0+$", "");
        return s + "in";
    }

    private static double number(String t, int suffix, String original) {
        try {
            return Double.parseDouble(t.substring(0, t.length() - suffix).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid coordinate value: \"" + original + "\"");
        }
    }

    private static long parseLong(String numeric, String original) {
        try {
            return Long.parseLong(numeric.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid coordinate value: \"" + original + "\"");
        }
    }
}
