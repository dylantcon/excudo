package com.excudo.core.model.units;

/**
 * A percentage. OOXML stores them (ST_Percentage and its kin: alpha, scale,
 * easing, shape adjustments, gradient stops, colour modifiers) in
 * thousandths of a percent, so 100000 is 100%; people give percents.
 * Made from a named unit and written only through {@link #toOoxml}.
 *
 * <p>Unbounded on purpose: OOXML percentages can be negative (lumOff) or
 * over 100% (satMod 350000). Callers check the range their attribute takes.
 */
public record Percent(int thousandths) implements Comparable<Percent> {

    public static final Percent ZERO = new Percent(0);
    public static final Percent HUNDRED = new Percent(100000);

    /** From a percent: 50, 12.5. */
    public static Percent of(double percent) {
        return new Percent((int) Math.round(percent * 1000));
    }

    /** From a fraction: 0.5 is 50%. */
    public static Percent fraction(double fraction) {
        return new Percent((int) Math.round(fraction * 100000));
    }

    /** From an OOXML percentage attribute ("50000" is 50%); null for an absent or empty one. */
    public static Percent ooxml(String value) {
        if (value == null || value.isBlank()) return null;
        return new Percent(Integer.parseInt(value.trim()));
    }

    /** 50 for 50%. */
    public double percent() {
        return thousandths / 1000.0;
    }

    /** 0.5 for 50%. */
    public double fraction() {
        return thousandths / 100000.0;
    }

    public boolean isZero() {
        return thousandths == 0;
    }

    /** The attribute value. */
    public String toOoxml() {
        return String.valueOf(thousandths);
    }

    @Override
    public int compareTo(Percent other) {
        return Integer.compare(thousandths, other.thousandths);
    }

    @Override
    public String toString() {
        double p = percent();
        return (p == Math.rint(p) ? String.valueOf((long) p) : String.valueOf(p)) + "%";
    }
}
