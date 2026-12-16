package com.excudo.core.geometry;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Motion paths that take a shape somewhere on the slide: to another shape,
 * along a connector, or around a shape's outline.
 *
 * <p>PowerPoint's motion path is relative: each point is where the moving
 * shape's centre goes, as an offset from where it starts, in fractions of
 * the slide's width and height. These build that string from points on the
 * slide, in EMU. A route that doesn't begin at the shape's centre starts
 * with the shape jumping to the route's first point.
 */
public final class TravelPath {

    /** Control-point distance for a 90 degree arc drawn as one cubic. */
    private static final double KAPPA = 0.5522847498;

    private TravelPath() {}

    /** A path as segments on the slide: a start, then lines and cubics. */
    public static final class Route {
        private final List<double[]> points = new ArrayList<>();
        private final StringBuilder ops = new StringBuilder();

        public Route start(double x, double y) {
            ops.append('M');
            points.add(new double[] {x, y});
            return this;
        }

        public Route line(double x, double y) {
            ops.append('L');
            points.add(new double[] {x, y});
            return this;
        }

        public Route cubic(double c1x, double c1y, double c2x, double c2y, double x, double y) {
            ops.append('C');
            points.add(new double[] {c1x, c1y});
            points.add(new double[] {c2x, c2y});
            points.add(new double[] {x, y});
            return this;
        }

        /** The same route run backwards: from its end to its start. */
        public Route reversed() {
            Route back = new Route();
            String o = ops.toString();
            // Segment i (op i) ends at its last point; walking back, each segment
            // starts where it ended, its cubic controls swapped
            java.util.List<double[]> pts = points;
            back.start(pts.get(pts.size() - 1)[0], pts.get(pts.size() - 1)[1]);
            int p = pts.size() - 1;
            for (int i = o.length() - 1; i >= 1; i--) {
                char op = o.charAt(i);
                if (op == 'C') {
                    double[] c1 = pts.get(p - 2), c2 = pts.get(p - 1), prev = pts.get(p - 3);
                    back.cubic(c2[0], c2[1], c1[0], c1[1], prev[0], prev[1]);
                    p -= 3;
                } else {
                    double[] prev = pts.get(p - 1);
                    back.line(prev[0], prev[1]);
                    p -= 1;
                }
            }
            return back;
        }

        /** The first point: where the route begins. */
        public double[] start() {
            return points.get(0);
        }

        /** The last point: where the shape ends up. */
        public double[] end() {
            return points.get(points.size() - 1);
        }

        /**
         * The motion path for a shape whose centre is at ({@code cx}, {@code cy})
         * on a slide {@code slideW} by {@code slideH}.
         */
        public String relativeTo(double cx, double cy, double slideW, double slideH) {
            StringBuilder sb = new StringBuilder();
            int p = 0;
            for (char op : ops.toString().toCharArray()) {
                sb.append(op);
                int count = op == 'C' ? 3 : 1;
                for (int i = 0; i < count; i++, p++) {
                    double[] pt = points.get(p);
                    sb.append(' ').append(num((pt[0] - cx) / slideW)).append(' ').append(num((pt[1] - cy) / slideH));
                }
                sb.append(' ');
            }
            return sb.toString();
        }
    }

    /** Straight from one point to another. */
    public static Route straight(double fromX, double fromY, double toX, double toY) {
        return new Route().start(fromX, fromY).line(toX, toY);
    }

    /**
     * Along a connector or line from its start to its end, as it's drawn:
     * {@code prst} its preset, (x, y, w, h) its box on the slide, the flips
     * and rotation from its xfrm, {@code adj} the elbow's bend as a fraction
     * of the box (0.5 unless adjusted).
     */
    public static Route alongConnector(String prst, double x, double y, double w, double h,
                                       boolean flipH, boolean flipV, double rotDegrees, double adj) {
        // The route in the box's own frame: from (0,0) to (w,h)
        List<double[]> local = new ArrayList<>();
        StringBuilder ops = new StringBuilder("M");
        local.add(new double[] {0, 0});
        String p = prst == null ? "" : prst;
        if (p.startsWith("bentConnector2")) {
            ops.append("LL");
            local.add(new double[] {w, 0});
            local.add(new double[] {w, h});
        } else if (p.startsWith("bentConnector")) {
            double bend = adj * w;
            ops.append("LLL");
            local.add(new double[] {bend, 0});
            local.add(new double[] {bend, h});
            local.add(new double[] {w, h});
        } else if (p.startsWith("curvedConnector2")) {
            ops.append("C");
            local.add(new double[] {w / 2, 0});
            local.add(new double[] {w, h / 2});
            local.add(new double[] {w, h});
        } else if (p.startsWith("curvedConnector")) {
            double bend = adj * w;
            ops.append("C");
            local.add(new double[] {bend, 0});
            local.add(new double[] {bend, h});
            local.add(new double[] {w, h});
        } else {
            ops.append("L");
            local.add(new double[] {w, h});
        }

        // Flip within the box, then turn about its centre
        double cx = x + w / 2, cy = y + h / 2;
        double a = Math.toRadians(rotDegrees), cos = Math.cos(a), sin = Math.sin(a);
        Route route = new Route();
        int i = 0;
        for (char op : ops.toString().toCharArray()) {
            int count = op == 'C' ? 3 : 1;
            double[] pts = new double[count * 2];
            for (int k = 0; k < count; k++, i++) {
                double px = flipH ? w - local.get(i)[0] : local.get(i)[0];
                double py = flipV ? h - local.get(i)[1] : local.get(i)[1];
                double dx = x + px - cx, dy = y + py - cy;
                pts[k * 2] = cx + dx * cos - dy * sin;
                pts[k * 2 + 1] = cy + dx * sin + dy * cos;
            }
            switch (op) {
                case 'M' -> route.start(pts[0], pts[1]);
                case 'L' -> route.line(pts[0], pts[1]);
                default -> route.cubic(pts[0], pts[1], pts[2], pts[3], pts[4], pts[5]);
            }
        }
        return route;
    }

    /**
     * Once around an ellipse with box (x, y, w, h), clockwise, starting at
     * the point of it nearest (nearX, nearY).
     */
    public static Route aroundEllipse(double x, double y, double w, double h, double nearX, double nearY) {
        double cx = x + w / 2, cy = y + h / 2, rx = w / 2, ry = h / 2;
        double t0 = Math.atan2((nearY - cy) / Math.max(ry, 1), (nearX - cx) / Math.max(rx, 1));
        Route route = new Route().start(cx + rx * Math.cos(t0), cy + ry * Math.sin(t0));
        for (int q = 0; q < 4; q++) {
            double a = t0 + q * Math.PI / 2, b = a + Math.PI / 2;
            double x0 = cx + rx * Math.cos(a), y0 = cy + ry * Math.sin(a);
            double x1 = cx + rx * Math.cos(b), y1 = cy + ry * Math.sin(b);
            route.cubic(x0 - KAPPA * rx * Math.sin(a), y0 + KAPPA * ry * Math.cos(a),
                x1 + KAPPA * rx * Math.sin(b), y1 - KAPPA * ry * Math.cos(b), x1, y1);
        }
        return route;
    }

    /**
     * Once around a box's edge, clockwise, starting at the corner nearest
     * (nearX, nearY).
     */
    public static Route aroundBox(double x, double y, double w, double h, double nearX, double nearY) {
        double[][] corners = {{x, y}, {x + w, y}, {x + w, y + h}, {x, y + h}};
        int first = 0;
        double best = Double.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            double d = Math.hypot(corners[i][0] - nearX, corners[i][1] - nearY);
            if (d < best) {
                best = d;
                first = i;
            }
        }
        Route route = new Route().start(corners[first][0], corners[first][1]);
        for (int i = 1; i <= 4; i++) {
            double[] c = corners[(first + i) % 4];
            route.line(c[0], c[1]);
        }
        return route;
    }

    private static String num(double v) {
        if (Math.abs(v) < 0.000005) return "0";
        String s = String.format(Locale.US, "%.5f", v);
        s = s.replaceAll("0+$", "");
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }
}
