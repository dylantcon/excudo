package com.excudo.core.model.units;

import org.junit.Test;

import static org.junit.Assert.*;

/** A font size is made from a named unit and written only in OOXML's. */
public class FontSizeTest {

    @Test
    public void pointsAndHundredthsAreTheSameSize() {
        assertEquals(FontSize.points(16), FontSize.hundredths(1600));
        assertEquals("1600", FontSize.points(16).toOoxml());
        assertEquals("1050", FontSize.points(10.5).toOoxml());
        assertEquals(16.0, FontSize.ooxml("1600").points(), 0);
        assertNull(FontSize.ooxml(""));
        assertEquals("16pt", FontSize.points(16).toString());
        assertEquals(FontSize.points(11.2), FontSize.points(16).scaled(0.7));
    }

    @Test
    public void typedInputIsPoints() {
        assertEquals(FontSize.points(16), FontSize.parsePoints("16"));
        assertEquals(FontSize.points(16), FontSize.parsePoints("16pt"));
        assertEquals(FontSize.points(10.5), FontSize.parsePoints(" 10.5 "));
        assertTrue(message(() -> FontSize.parsePoints("big")).contains("number of points"));
        assertTrue(message(() -> FontSize.parsePoints("5000")).contains("1 to 4000"));
    }

    @Test
    public void aSizeOutsideOoxmlsRangeIsRefused() {
        // The slip this type exists for: points passed as hundredths
        assertTrue(message(() -> FontSize.hundredths(16)).contains("0.16pt"));
        assertTrue(message(() -> FontSize.points(4001)).contains("1 to 4000"));
    }

    private static String message(Runnable r) {
        try {
            r.run();
            fail("expected a refusal");
            return null;
        } catch (IllegalArgumentException e) {
            return e.getMessage();
        }
    }
}
