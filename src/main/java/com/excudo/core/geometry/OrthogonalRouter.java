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

    /** Where a route may meet a box: on a side, at a point, costing a little more off the middle. */
    private record Port(int side, double x, double y, double penalty) {}

    /** Where along a side a route may meet it, best first. */
    private static final double[] SPOTS = {0.5, 0.35, 0.65, 0.2, 0.8};

    /** As {@link #route(Box, Box, List, double, double, List)} with no points taken. */
    public static List<double[]> route(Box from, Box to, List<Box> obstacles, double margin, double bendCost) {
        return route(from, to, obstacles, margin, bendCost, List.of());
    }

    /**
     * The route's points, from a side of {@code from} to a side of {@code to},
     * corners only. It meets each box at the middle of a side if it can, else
     * further along, never at a point in {@code taken} (where other lines
     * already meet it), so arrows into the same side spread out. Obstacles
     * that overlap either end are left out (a shape behind an end, such as its
     * glow). Null if no route exists.
     *
     * @param margin how far runs keep from every box, ends included
     * @param bendCost what a bend costs, as a length
     */
    public static List<double[]> route(Box from, Box to, List<Box> obstacles, double margin, double bendCost,
                                       List<double[]> taken) {
        return route(from, to, obstacles, margin, bendCost, taken, List.of());
    }

    /** What running along another line costs, per unit of length, on top of the length. */
    private static final double ALONGSIDE = 4;

    /**
     * As above, keeping off other lines too: {@code runs} are their straight
     * stretches ({x1, y1, x2, y2}). Running along one closer than a margin
     * costs extra, so two arrows don't read as one; crossing it doesn't.
     */
    public static List<double[]> route(Box from, Box to, List<Box> obstacles, double margin, double bendCost,
                                       List<double[]> taken, List<double[]> runs) {
        List<Box> blocks = new ArrayList<>();
        for (Box o : obstacles) {
            if (o.overlaps(from) || o.overlaps(to)) continue;
            blocks.add(o.grow(margin));
        }
        // The ends block too, except for their own stubs
        blocks.add(from.grow(margin));
        blocks.add(to.grow(margin));

        List<Port> startPorts = ports(from, taken, margin), endPorts = ports(to, taken, margin);
        TreeSet<Double> xs = new TreeSet<>(), ys = new TreeSet<>();
        for (Box b : blocks) { xs.add(b.l); xs.add(b.r); ys.add(b.t); ys.add(b.b); }
        for (Port p : startPorts) { double[] a = stub(p, margin); xs.add(a[0]); ys.add(a[1]); }
        for (Port p : endPorts) { double[] z = stub(p, margin); xs.add(z[0]); ys.add(z[1]); }
        // Channels: midway between neighbouring lines, so a route runs down the middle of a gap
        addMidpoints(xs);
        addMidpoints(ys);
        // Beside each other line, to run next to it rather than on it
        for (double[] r : runs) {
            if (r[0] == r[2]) { xs.add(r[0] - margin); xs.add(r[0] + margin); }
            else if (r[1] == r[3]) { ys.add(r[1] - margin); ys.add(r[1] + margin); }
        }
        double[] X = xs.stream().mapToDouble(Double::doubleValue).toArray();
        double[] Y = ys.stream().mapToDouble(Double::doubleValue).toArray();
        int nx = X.length, ny = Y.length;

        // Dijkstra over (crossing, heading)
        double[] cost = new double[nx * ny * 4];
        int[] prev = new int[nx * ny * 4];
        Port[] startOf = new Port[nx * ny * 4];
        Arrays.fill(cost, Double.POSITIVE_INFINITY);
        Arrays.fill(prev, -1);
        PriorityQueue<double[]> queue = new PriorityQueue<>((p, q) -> Double.compare(p[0], q[0]));
        for (Port p : startPorts) {
            double[] st = stub(p, margin);
            int i = Arrays.binarySearch(X, st[0]), j = Arrays.binarySearch(Y, st[1]);
            if (i < 0 || j < 0 || blockedPoint(blocks, st[0], st[1])) continue;
            int state = (j * nx + i) * 4 + outward(p.side());
            double c = margin + p.penalty();
            if (c < cost[state]) {
                cost[state] = c;
                startOf[state] = p;
                queue.add(new double[] {c, state});
            }
        }
        java.util.Map<Integer, List<Port>> arrivals = new java.util.HashMap<>();
        for (Port p : endPorts) {
            double[] en = stub(p, margin);
            int i = Arrays.binarySearch(X, en[0]), j = Arrays.binarySearch(Y, en[1]);
            if (i >= 0 && j >= 0) arrivals.computeIfAbsent(j * nx + i, k -> new ArrayList<>()).add(p);
        }
        int bestState = -1;
        Port bestPort = null;
        double best = Double.POSITIVE_INFINITY;
        while (!queue.isEmpty()) {
            double[] top = queue.poll();
            int state = (int) top[1];
            if (top[0] > cost[state]) continue;
            if (top[0] >= best) break;
            int node = state / 4, heading = state % 4;
            int i = node % nx, j = node / nx;
            // Arriving: the last run goes straight into the end's side
            for (Port p : arrivals.getOrDefault(node, List.of())) {
                int in = (outward(p.side()) + 2) % 4;
                double total = top[0] + margin + p.penalty()
                    + (heading == in ? 0 : (heading == (in + 2) % 4 ? 2 : 1) * bendCost);
                if (total < best) { best = total; bestState = state; bestPort = p; }
            }
            for (int d = 0; d < 4; d++) {
                if (d == (heading + 2) % 4) continue; // no doubling back
                int ni = i + DX[d], nj = j + DY[d];
                if (ni < 0 || nj < 0 || ni >= nx || nj >= ny) continue;
                double x1 = X[i], y1 = Y[j], x2 = X[ni], y2 = Y[nj];
                if (blockedRun(blocks, x1, y1, x2, y2)) continue;
                double c = top[0] + Math.abs(x2 - x1) + Math.abs(y2 - y1) + (d == heading ? 0 : bendCost)
                    + ALONGSIDE * alongside(runs, x1, y1, x2, y2, margin * 0.9);
                int ns = (nj * nx + ni) * 4 + d;
                if (c < cost[ns]) {
                    cost[ns] = c;
                    prev[ns] = state;
                    startOf[ns] = startOf[state];
                    queue.add(new double[] {c, ns});
                }
            }
        }
        if (bestPort == null) return null;

        // Back from the end to the start, then the ports at either end
        List<double[]> pts = new ArrayList<>();
        pts.add(new double[] {bestPort.x(), bestPort.y()});
        for (int s = bestState; s >= 0; s = prev[s]) {
            int node = s / 4;
            pts.add(new double[] {X[node % nx], Y[node / nx]});
        }
        Port start = startOf[bestState];
        pts.add(new double[] {start.x(), start.y()});
        java.util.Collections.reverse(pts);
        return corners(pts);
    }

    /**
     * Where a route may meet the box: spots along each side (top, left,
     * bottom, right), the middle best, leaving out any within half a margin of
     * a point already taken.
     */
    private static List<Port> ports(Box b, List<double[]> taken, double margin) {
        List<Port> out = new ArrayList<>();
        double w = b.r - b.l, h = b.b - b.t;
        for (int side = 0; side < 4; side++) {
            boolean across = side == 0 || side == 2;
            double len = across ? w : h;
            for (double f : SPOTS) {
                double x = across ? b.l + w * f : (side == 1 ? b.l : b.r);
                double y = across ? (side == 0 ? b.t : b.b) : b.t + h * f;
                boolean free = true;
                for (double[] t : taken) {
                    if (Math.abs(t[0] - x) < margin / 2 && Math.abs(t[1] - y) < margin / 2) free = false;
                }
                if (free) out.add(new Port(side, x, y, Math.abs(f - 0.5) * len * 0.3));
            }
        }
        return out;
    }

    /** The heading out of a side: top up, left left, bottom down, right right. */
    private static int outward(int side) {
        return switch (side) { case 0 -> 3; case 1 -> 2; case 2 -> 1; default -> 0; };
    }

    private static double[] stub(Port p, double margin) {
        int h = outward(p.side());
        return new double[] {p.x() + DX[h] * margin, p.y() + DY[h] * margin};
    }

    private static void addMidpoints(TreeSet<Double> values) {
        Double[] v = values.toArray(new Double[0]);
        for (int k = 0; k + 1 < v.length; k++) values.add((v[k] + v[k + 1]) / 2);
    }

    /** How much of this run lies along another line, closer than {@code gap}. */
    private static double alongside(List<double[]> runs, double x1, double y1, double x2, double y2, double gap) {
        double total = 0;
        for (double[] r : runs) {
            if (y1 == y2 && r[1] == r[3] && Math.abs(r[1] - y1) < gap) {
                total += Math.max(0, Math.min(Math.max(x1, x2), Math.max(r[0], r[2]))
                    - Math.max(Math.min(x1, x2), Math.min(r[0], r[2])));
            } else if (x1 == x2 && r[0] == r[2] && Math.abs(r[0] - x1) < gap) {
                total += Math.max(0, Math.min(Math.max(y1, y2), Math.max(r[1], r[3]))
                    - Math.max(Math.min(y1, y2), Math.min(r[1], r[3])));
            }
        }
        return total;
    }

    private static boolean blockedRun(List<Box> blocks, double x1, double y1, double x2, double y2) {
        for (Box b : blocks) if (b.crossedBy(x1, y1, x2, y2)) return true;
        return false;
    }

    private static boolean blockedPoint(List<Box> blocks, double x, double y) {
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
