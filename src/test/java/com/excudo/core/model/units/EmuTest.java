package com.excudo.core.model.units;

import org.junit.Test;

import static org.junit.Assert.*;

/** Lengths are made from a named unit; typed ones follow one set of rules. */
public class EmuTest {

    @Test
    public void unitsConvert() {
        assertEquals(914400, Emu.inches(1).value());
        assertEquals(12700, Emu.points(1).value());
        assertEquals(9525, Emu.pixels(1).value());
        assertEquals(360000, Emu.cm(1).value());
        assertEquals(36000, Emu.mm(1).value());
        assertEquals(1.5, Emu.inches(1.5).inches(), 0);
        assertEquals(72.0, Emu.inches(1).points(), 0);
        assertEquals(96.0, Emu.inches(1).pixels(), 0);
        assertEquals("1.5in", Emu.inches(1.5).toString());
    }

    @Test
    public void typedLengths() {
        assertEquals(Emu.inches(1.5), Emu.parse("1.5in"));
        assertEquals(Emu.points(72), Emu.parse("72pt"));
        assertEquals(Emu.pixels(220), Emu.parse("220px"));
        assertEquals(Emu.cm(2.5), Emu.parse("2.5cm"));
        assertEquals(new Emu(914400), Emu.parse("914400emu"));
        assertEquals("a bare number from 10000 is EMU", new Emu(10515600), Emu.parse("10515600"));
        assertEquals("below that, points", Emu.points(72), Emu.parse("72"));
        try {
            Emu.parse("wide");
            fail("expected a refusal");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage().contains("wide"));
        }
    }
}
