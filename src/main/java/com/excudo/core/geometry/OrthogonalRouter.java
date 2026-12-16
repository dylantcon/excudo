package com.excudo.core.geometry;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.PriorityQueue;
import java.util.TreeSet;

/**
 * An orthogonal route between two boxes that goes round the others: only
 * horizontal and vertical runs, none of them through an obstacle (padded by
 * a margin), as short as it can be with as few bends as it can.
 *
 * <p>The candidate lines are the padded obstacles' edges, the ends' stubs
 * and the channels midway between them; the search is a shortest path over
 * their crossings, with each bend costing extra. A route leaves the start
 * from the middle of one of its sides, straight out, and arrives at the
 * middle of one of the end's sides, straight in.
 */
public final class OrthogonalRouter {

    /** A box: left, top, right, bottom. */
    public record Box(double l, double t, double r, double b) {
        public static Box of(double x, double y, double w, double h) {
            return new Box(x, y, x + w, y + h);
        }
        Box grow(double m) { return new Box(l - m, t - m, r + m, b + m); }
        boolean overlaps(Box o) { return l < o.r && o.l < r && t < o.b && o.t < b; }
        /** Whether the run from (x1,y1) to (x2,y2), horizontal or vertical, passes through the inside. */
        boolean crossedBy(double x1, double y1, double x2, double y2) {
            double eps = 1e-6;
            if (y1 == y2) {
                return y1 > t + eps && y1 < b - eps && Math.max(x1, x2) > l + eps && Math.min(x1, x2) < r - eps;
            }
            return x1 > l + eps && x1 < r - eps && Math.max(y1, y2) > t + eps && Math.min(y1, y2) < b - eps;
        }
        boolean contains(double x, double y) {
            double eps = 1e-6;
            return x > l + eps && x < r - eps && y > t + eps && y < b - eps;
        }
    }

    // Directions: 0 right, 1 down, 2 left, 3 up
    private static final int[] DX = {1, 0, -1, 0};
    private static final int[] DY = {0, 1, 0, -1};

    private OrthogonalRouter() {}

    /**
     * The route's points, from a side of {@code from} to a side of {@code to},
     * corners only. Obstacles that overlap either end are left out (a shape
     * behind an end, such as its glow). Null if no route exists.
     *
     * @param margin how far runs keep from every box, ends included
     * @param bendCost what a bend costs, as a length
     */
    public static List<double[]> route(Box from, Box to, List<Box> obstacles, double margin, double bendCost) {
        List<Box> blocks = new ArrayList<>();
        for (Box o : obstacles) {
            if (o.overlaps(from) || o.overlaps(to)) continue;
            blocks.add(o.grow(margin));
        }
        // The ends block too, except for their own stubs
        blocks.add(from.grow(margin));
        blocks.add(to.grow(margin));

        double[][] startPorts = ports(from), endPorts = ports(to);
        TreeSet<Double> xs = new TreeSet<>(), ys = new TreeSet<>();
        for (Box b : blocks) { xs.add(b.l); xs.add(b.r); ys.add(b.t); ys.add(b.b); }
        for (int s = 0; s < 4; s++) {
            double[] a = stub(startPorts[s], s, margin), z = stub(endPorts[s], s, margin);
            xs.add(a[0]); ys.add(a[1]); xs.add(z[0]); ys.add(z[1]);
        }
        // Channels: midway between neighbouring lines, so a route runs down the middle of a gap
        addMidpoints(xs);
        addMidpoints(ys);
        double[] X = xs.stream().mapToDouble(Double::doubleValue).toArray();
        double[] Y = ys.stream().mapToDouble(Double::doubleValue).toArray();
        int nx = X.length, ny = Y.length;

        // Dijkstra over (crossing, heading)
        double[] cost = new double[nx * ny * 4];
        int[] prev = new int[nx * ny * 4];
        Arrays.fill(cost, Double.POSITIVE_INFINITY);
        Arrays.fill(prev, -1);
        PriorityQueue<double[]> queue = new PriorityQueue<>((p, q) -> Double.compare(p[0], q[0]));
        for (int side = 0; side < 4; side++) {
            double[] st = stub(startPorts[side], side, margin);
            int i = Arrays.binarySearch(X, st[0]), j = Arrays.binarySearch(Y, st[1]);
            if (i < 0 || j < 0 || blockedPoint(blocks, st[0], st[1], from, to)) continue;
            int state = (j * nx + i) * 4 + outward(side);
            cost[state] = margin;
            queue.add(new double[] {margin, state});
        }
        int bestEnd = -1;
        double best = Double.POSITIVE_INFINITY;
        int[] endState = new int[4];
        for (int side = 0; side < 4; side++) {
            double[] en = stub(endPorts[side], side, margin);
            int i = Arrays.binarySearch(X, en[0]), j = Arrays.binarySearch(Y, en[1]);
            endState[side] = i < 0 || j < 0 ? -1 : j * nx + i;
        }
        while (!queue.isEmpty()) {
            double[] top = queue.poll();
            int state = (int) top[1];
            if (top[0] > cost[state]) continue;
            int node = state / 4, heading = state % 4;
            int i = node % nx, j = node / nx;
            // Arriving: the last run goes straight into the end's side
            for (int side = 0; side < 4; side++) {
                if (endState[side] != node) continue;
                int in = (outward(side) + 2) % 4;
                double total = top[0] + margin + (heading == in ? 0 : (heading == (in + 2) % 4 ? 2 : 1) * bendCost);
                if (total < best) { best = total; bestEnd = state * 4 + side; }
            }
            if (top[0] >= best) break;
            for (int d = 0; d < 4; d++) {
                if (d == (heading + 2) % 4) continue; // no doubling back
                int ni = i + DX[d], nj = j + DY[d];
                if (ni < 0 || nj < 0 || ni >= nx || nj >= ny) continue;
                double x1 = X[i], y1 = Y[j], x2 = X[ni], y2 = Y[nj];
                if (blockedRun(blocks, x1, y1, x2, y2)) continue;
                double c = top[0] + Math.abs(x2 - x1) + Math.abs(y2 - y1) + (d == heading ? 0 : bendCost);
                int ns = (nj * nx + ni) * 4 + d;
                if (c < cost[ns]) {
                    cost[ns] = c;
                    prev[ns] = state;
                    queue.add(new double[] {c, ns});
                }
            }
        }
        if (bestEnd < 0) return null;

        // Back from the end to the start, then the ports at either end
        int last = bestEnd / 4, endSide = bestEnd % 4;
        List<double[]> pts = new ArrayList<>();
        pts.add(endPorts[endSide]);
        for (int s = last; s >= 0; s = prev[s]) {
            int node = s / 4;
            pts.add(new double[] {X[node % nx], Y[node / nx]});
            if (prev[s] < 0) {
                // The start stub's side is the one it heads out of
                int side = sideFor(s % 4);
                pts.add(startPorts[side]);
            }
        }
        java.util.Collections.reverse(pts);
        return corners(pts);
    }

    /** Midpoints of each side: top, left, bottom, right (ConnectorRoute's site order). */
    private static double[][] ports(Box b) {
        double cx = (b.l + b.r) / 2, cy = (b.t + b.b) / 2;
        return new double[][] {{cx, b.t}, {b.l, cy}, {cx, b.b}, {b.r, cy}};
    }

    /** The heading out of a side: top up, left left, bottom down, right right. */
    private static int outward(int side) {
        return switch (side) { case 0 -> 3; case 1 -> 2; case 2 -> 1; default -> 0; };
    }

    private static int sideFor(int heading) {
        return switch (heading) { case 3 -> 0; case 2 -> 1; case 1 -> 2; default -> 3; };
    }

    private static double[] stub(double[] port, int side, double margin) {
        int h = outward(side);
        return new double[] {port[0] + DX[h] * margin, port[1] + DY[h] * margin};
    }

    private static void addMidpoints(TreeSet<Double> values) {
        Double[] v = values.toArray(new Double[0]);
        for (int k = 0; k + 1 < v.length; k++) values.add((v[k] + v[k + 1]) / 2);
    }

    private static boolean blockedRun(List<Box> blocks, double x1, double y1, double x2, double y2) {
        for (Box b : blocks) if (b.crossedBy(x1, y1, x2, y2)) return true;
        return false;
    }

    private static boolean blockedPoint(List<Box> blocks, double x, double y, Box from, Box to) {
        for (Box b : blocks) if (b.contains(x, y)) return true;
        return false;
    }

    /** Only the points where the route turns, and its two ends. */
    private static List<double[]> corners(List<double[]> pts) {
        List<double[]> out = new ArrayList<>();
        for (double[] p : pts) {
            if (!out.isEmpty() && out.get(out.size() - 1)[0] == p[0] && out.get(out.size() - 1)[1] == p[1]) continue;
            while (out.size() >= 2) {
                double[] a = out.get(out.size() - 2), b = out.get(out.size() - 1);
                boolean straight = (a[0] == b[0] && b[0] == p[0]) || (a[1] == b[1] && b[1] == p[1]);
                if (!straight) break;
                out.remove(out.size() - 1);
            }
            out.add(p);
        }
        return out;
    }

    /**
     * The route as a path in a box's own coordinates (M, L and C, as a custom
     * connector path takes them), with each corner rounded to {@code radius}
     * (less where a run is too short for it).
     */
    public static String path(List<double[]> pts, double originX, double originY, double radius) {
        StringBuilder sb = new StringBuilder();
        double k = 0.5523; // a quarter circle as a cubic
        sb.append("M ").append(fmt(pts.get(0)[0] - originX)).append(' ').append(fmt(pts.get(0)[1] - originY));
        for (int n = 1; n < pts.size(); n++) {
            double[] p = pts.get(n);
            if (n == pts.size() - 1) {
                sb.append(" L ").append(fmt(p[0] - originX)).append(' ').append(fmt(p[1] - originY));
                break;
            }
            double[] a = pts.get(n - 1), b = pts.get(n + 1);
            double la = Math.hypot(p[0] - a[0], p[1] - a[1]), lb = Math.hypot(b[0] - p[0], b[1] - p[1]);
            double r = Math.min(radius, Math.min(la, lb) / 2);
            double[] p1 = {p[0] + (a[0] - p[0]) / la * r, p[1] + (a[1] - p[1]) / la * r};
            double[] p2 = {p[0] + (b[0] - p[0]) / lb * r, p[1] + (b[1] - p[1]) / lb * r};
            sb.append(" L ").append(fmt(p1[0] - originX)).append(' ').append(fmt(p1[1] - originY));
            sb.append(" C ").append(fmt(p1[0] + (p[0] - p1[0]) * k - originX)).append(' ').append(fmt(p1[1] + (p[1] - p1[1]) * k - originY))
              .append(' ').append(fmt(p2[0] + (p[0] - p2[0]) * k - originX)).append(' ').append(fmt(p2[1] + (p[1] - p2[1]) * k - originY))
              .append(' ').append(fmt(p2[0] - originX)).append(' ').append(fmt(p2[1] - originY));
        }
        return sb.toString();
    }

    private static String fmt(double v) {
        return Long.toString(Math.round(v));
    }
}
