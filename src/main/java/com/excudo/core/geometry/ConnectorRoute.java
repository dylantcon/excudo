package com.excudo.core.geometry;

import com.excudo.core.model.ShapeGeometry;


/**
 * Where a connector goes: its box, flips and rotation, and the connection
 * sites it binds to. A connector is drawn from its box's top-left to
 * bottom-right; flips choose other corners, and an elbow or curve that
 * leaves vertically is the horizontal one turned 90 degrees, as PowerPoint
 * writes it.
 *
 * @param geometry  the connector's transform
 * @param startSite connection site on the start shape, or null when unbound
 * @param endSite   connection site on the end shape, or null when unbound
 */
public record ConnectorRoute(ShapeGeometry geometry, Integer startSite, Integer endSite) {

    /** The sides of a shape's box. */
    public static final int TOP = 0, LEFT = 1, BOTTOM = 2, RIGHT = 3;

    /** Where the middle of each side is in a preset's own terms: its x and y guides. */
    private static final String[][] SIDE_MIDDLE = {{"hc", "t"}, {"l", "vc"}, {"hc", "b"}, {"r", "vc"}};

    /**
     * The index of the preset's connection site at the middle of a side, or
     * null when it has none there (or isn't a preset). Read from the preset's
     * own definition: presets number their sites differently (a rectangle's
     * top is 0, a snipped rectangle's is 3, an ellipse's left is 2).
     */
    public static Integer siteIndex(String preset, int side) {
        if (preset == null || !PresetGeometryRegistry.contains(preset)) return null;
        var sites = PresetGeometryRegistry.get(preset).getConnectionSites();
        for (int i = 0; i < sites.size(); i++) {
            if (SIDE_MIDDLE[side][0].equals(sites.get(i).x()) && SIDE_MIDDLE[side][1].equals(sites.get(i).y())) return i;
        }
        return null;
    }

    /** A line between two points; elbows and curves leave horizontally. */
    public static ConnectorRoute between(long x1, long y1, long x2, long y2) {
        return new ConnectorRoute(box(x1, y1, x2, y2, false), null, null);
    }

    /**
     * Join two shapes on the sides that face each other: left and right when
     * they sit side by side, bottom and top when one is above the other.
     *
     * @param bent elbow or curved, which turns to leave a top or bottom side vertically
     */
    public static ConnectorRoute joining(ShapeGeometry a, String presetA, ShapeGeometry b, String presetB,
                                         boolean bent) {
        long gapX = Math.max(b.getX() - (a.getX() + a.getWidth()), a.getX() - (b.getX() + b.getWidth()));
        long gapY = Math.max(b.getY() - (a.getY() + a.getHeight()), a.getY() - (b.getY() + b.getHeight()));
        boolean sideBySide = gapX >= gapY;
        int startSite, endSite;
        if (sideBySide) {
            boolean rightward = centreX(b) >= centreX(a);
            startSite = rightward ? RIGHT : LEFT;
            endSite = rightward ? LEFT : RIGHT;
        } else {
            boolean downward = centreY(b) >= centreY(a);
            startSite = downward ? BOTTOM : TOP;
            endSite = downward ? TOP : BOTTOM;
        }
        long[] p1 = site(a, startSite), p2 = site(b, endSite);
        return new ConnectorRoute(box(p1[0], p1[1], p2[0], p2[1], bent && !sideBySide),
            siteIndex(presetA, startSite), siteIndex(presetB, endSite));
    }

    /** The middle of a side of a shape's box. */
    public static long[] site(ShapeGeometry g, int site) {
        return switch (site) {
            case TOP -> new long[] {centreX(g), g.getY()};
            case LEFT -> new long[] {g.getX(), centreY(g)};
            case BOTTOM -> new long[] {centreX(g), g.getY() + g.getHeight()};
            case RIGHT -> new long[] {g.getX() + g.getWidth(), centreY(g)};
            default -> throw new IllegalArgumentException("no site " + site);
        };
    }

    private static ShapeGeometry box(long x1, long y1, long x2, long y2, boolean vertical) {
        long w = Math.abs(x2 - x1), h = Math.abs(y2 - y1);
        if (!vertical) {
            return new ShapeGeometry(Math.min(x1, x2), Math.min(y1, y2), w, h, 0, x1 > x2, y1 > y2);
        }
        // Turned 90 degrees clockwise about its centre: the box's own x runs down the slide,
        // so its width is the vertical distance. Unflipped it runs from top-right to bottom-left.
        long cx = (x1 + x2) / 2, cy = (y1 + y2) / 2;
        return new ShapeGeometry(cx - h / 2, cy - w / 2, h, w, 5_400_000, y1 > y2, x1 < x2);
    }

    private static long centreX(ShapeGeometry g) {
        return g.getX() + g.getWidth() / 2;
    }

    private static long centreY(ShapeGeometry g) {
        return g.getY() + g.getHeight() / 2;
    }
}
