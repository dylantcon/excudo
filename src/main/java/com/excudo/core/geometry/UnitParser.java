package com.excudo.core.geometry;

import com.excudo.core.model.units.Emu;

/**
 * Parses coordinate strings with unit suffixes to EMU: "1.5in", "72pt",
 * "220px", "2.5cm", "8mm", "914400emu", or a bare number (EMU from 10000,
 * points below). The rules live in {@link Emu#parse}; this keeps the
 * long-returning form commands' unit parameters use.
 */
public final class UnitParser {

    private UnitParser() {}

    /** The coordinate in EMU; see {@link Emu#parse}. */
    public static long parseToEmu(String value) {
        return Emu.parse(value).value();
    }
}
