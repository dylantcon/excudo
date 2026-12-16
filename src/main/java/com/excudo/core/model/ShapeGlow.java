package com.excudo.core.model;

import java.util.Objects;

/**
 * A shape's glow (a:effectLst/a:glow): its colour, with how opaque it is
 * carried on the colour, and how far it reaches, in EMU.
 */
public record ShapeGlow(TextColor color, long radiusEmu) {
    public ShapeGlow {
        Objects.requireNonNull(color, "color");
        if (radiusEmu <= 0) throw new IllegalArgumentException("a glow's radius must be more than 0");
    }
}
