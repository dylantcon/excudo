package com.excudo.core.geometry;

/**
 * Parses coordinate strings with unit suffixes to EMUs (English Metric Units).
 *
 * Supported formats:
 *   "100pt" or "100"  -> 100 * 12700 = 1270000 EMU (points)
 *   "1270000"         -> 1270000 EMU (a bare number of 10000 or more is EMU)
 *   "1270000emu"      -> 1270000 EMU (raw EMU passthrough)
 *   "1.5in"           -> 1.5 * 914400 = 1371600 EMU (inches)
 *   "220px"           -> 220 * 9525 EMU (96 px per inch, as PowerPoint counts them)
 *   "2.5cm", "8mm"    -> centimetres and millimetres
 */
public class UnitParser {

    public static final long EMU_PER_POINT = 12700;
    public static final long EMU_PER_INCH = 914400;
    public static final long EMU_PER_PIXEL = 9525;
    public static final long EMU_PER_CM = 360000;

    /** Bare numbers at least this large are EMU; smaller ones are points. */
    public static final double BARE_EMU_THRESHOLD = 10_000;

    /**
     * Parse a coordinate string to EMUs.
     *
     * @param value the coordinate string (e.g. "100pt", "1270000emu", "1.5in", "100")
     * @return the value in EMUs
     * @throws IllegalArgumentException if the input is null, empty, or malformed
     */
    public static long parseToEmu(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Coordinate value cannot be null or empty");
        }

        String trimmed = value.trim().toLowerCase();

        if (trimmed.endsWith("emu")) {
            return parseLong(trimmed.substring(0, trimmed.length() - 3), value);
        }

        if (trimmed.endsWith("in")) {
            double inches = parseDouble(trimmed.substring(0, trimmed.length() - 2), value);
            return Math.round(inches * EMU_PER_INCH);
        }

        if (trimmed.endsWith("pt")) {
            double points = parseDouble(trimmed.substring(0, trimmed.length() - 2), value);
            return Math.round(points * EMU_PER_POINT);
        }

        // px is PowerPoint's: 96 per inch
        if (trimmed.endsWith("px")) {
            return Math.round(parseDouble(trimmed.substring(0, trimmed.length() - 2), value) * EMU_PER_PIXEL);
        }
        if (trimmed.endsWith("cm")) {
            return Math.round(parseDouble(trimmed.substring(0, trimmed.length() - 2), value) * EMU_PER_CM);
        }
        if (trimmed.endsWith("mm")) {
            return Math.round(parseDouble(trimmed.substring(0, trimmed.length() - 2), value) * EMU_PER_CM / 10);
        }

        // A bare number is points when it's small and EMU when it's large.
        // Commands disagreed (add-shape read EMU, move-shape and resize-shape
        // points), and the agent reads EMU from every inspection tool, so a
        // width of 10515600 became 133,548,120,000 EMU. No value is
        // plausible in both: 10,000pt is 139 inches, 10,000 EMU under 1pt.
        double number = parseDouble(trimmed, value);
        if (Math.abs(number) >= BARE_EMU_THRESHOLD) {
            return Math.round(number);
        }
        return Math.round(number * EMU_PER_POINT);
    }

    private static long parseLong(String numeric, String original) {
        try {
            return Long.parseLong(numeric.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid coordinate value: \"" + original + "\"");
        }
    }

    private static double parseDouble(String numeric, String original) {
        try {
            return Double.parseDouble(numeric.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid coordinate value: \"" + original + "\"");
        }
    }
}
