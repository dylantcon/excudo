package com.excudo.core.model.units;

import org.junit.Test;

import static org.junit.Assert.*;

/** Angles and percentages are made from a named unit and written only in OOXML's. */
public class AngleAndPercentTest {

    @Test
    public void anglesAreSixtyThousandthsOfADegree() {
        assertEquals("1800000", Angle.degrees(30).toOoxml());
        assertEquals("-750000", Angle.degrees(-12.5).toOoxml());
        assertEquals("43200000", Angle.degrees(720).toOoxml());
        assertEquals(30.0, Angle.ooxml("1800000").degrees(), 0);
        assertEquals(Math.PI / 2, Angle.degrees(90).radians(), 1e-12);
        assertNull(Angle.ooxml(""));
        assertEquals("30°", Angle.degrees(30).toString());
    }

    @Test
    public void percentsAreThousandthsOfAPercent() {
        assertEquals("50000", Percent.of(50).toOoxml());
        assertEquals("12500", Percent.of(12.5).toOoxml());
        assertEquals("50000", Percent.fraction(0.5).toOoxml());
        assertEquals(0.5, Percent.ooxml("50000").fraction(), 0);
        assertEquals(350.0, Percent.ooxml("350000").percent(), 0);
        assertEquals(-25.0, Percent.ooxml("-25000").percent(), 0);
        assertEquals("50%", Percent.of(50).toString());
    }

    @Test
    public void fractionsRoundRatherThanTruncate() {
        // (int) (1.15 * 100000) is 114999: grow-shrink to 115% was written as 114.999%
        assertEquals("115000", Percent.fraction(1.15).toOoxml());
    }
}
