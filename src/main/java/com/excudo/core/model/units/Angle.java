package com.excudo.core.model.units;

/**
 * An angle. OOXML stores angles (ST_Angle: rotation, spin, gradient and
 * shadow directions) in 60,000ths of a degree; people give degrees. Made
 * from a named unit and written only through {@link #toOoxml}, so the
 * factor lives in one place instead of in every reader and writer.
 */
public record Angle(long sixtyThousandths) {

    public static final Angle ZERO = new Angle(0);
    private static final double UNITS_PER_DEGREE = 60000.0;

    /** From degrees: 30, -12.5. */
    public static Angle degrees(double degrees) {
        return new Angle(Math.round(degrees * UNITS_PER_DEGREE));
    }

    /** From an OOXML angle attribute ("1800000" is 30 degrees); null for an absent or empty one. */
    public static Angle ooxml(String value) {
        if (value == null || value.isBlank()) return null;
        return new Angle(Long.parseLong(value.trim()));
    }

    public double degrees() {
        return sixtyThousandths / UNITS_PER_DEGREE;
    }

    public double radians() {
        return Math.toRadians(degrees());
    }

    public boolean isZero() {
        return sixtyThousandths == 0;
    }

    /** The attribute value. */
    public String toOoxml() {
        return String.valueOf(sixtyThousandths);
    }

    @Override
    public String toString() {
        double d = degrees();
        return (d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d)) + "°";
    }
}
