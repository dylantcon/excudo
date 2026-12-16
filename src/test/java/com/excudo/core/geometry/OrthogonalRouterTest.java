package com.excudo.core.geometry;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

/** Routes of right angles that go round what's in the way. */
public class OrthogonalRouterTest {

    private static final OrthogonalRouter.Box FROM = OrthogonalRouter.Box.of(0, 0, 100, 50);
    private static final OrthogonalRouter.Box TO = OrthogonalRouter.Box.of(600, 0, 100, 50);

    @Test
    public void aClearLineIsStraight() {
        List<double[]> pts = OrthogonalRouter.route(FROM, TO, List.of(), 10, 40);
        assertEquals("start and end only", 2, pts.size());
        assertArrayEquals(new double[] {100, 25}, pts.get(0), 1e-9);
        assertArrayEquals(new double[] {600, 25}, pts.get(1), 1e-9);
    }

    @Test
    public void itGoesRoundWhatsInTheWay() {
        OrthogonalRouter.Box wall = OrthogonalRouter.Box.of(300, -100, 50, 250);
        List<double[]> pts = OrthogonalRouter.route(FROM, TO, List.of(wall), 10, 40);
        assertNotNull(pts);
        assertTrue("it bends to get round: " + pts.size(), pts.size() > 2);
        for (int i = 0; i + 1 < pts.size(); i++) {
            double[] a = pts.get(i), b = pts.get(i + 1);
            assertTrue("right angles only", a[0] == b[0] || a[1] == b[1]);
            assertFalse("never through the wall", wall.grow(10).crossedBy(a[0], a[1], b[0], b[1]));
        }
    }

    @Test
    public void noRouteWhenBoxedIn() {
        OrthogonalRouter.Box cage = OrthogonalRouter.Box.of(-1000, -1000, 3000, 3000);
        // An obstacle overlapping an end is left out (a glow behind it), so cage the end with four walls
        List<OrthogonalRouter.Box> walls = List.of(OrthogonalRouter.Box.of(-50, -50, 200, 30),
            OrthogonalRouter.Box.of(-50, 70, 200, 30), OrthogonalRouter.Box.of(-50, -20, 30, 90),
            OrthogonalRouter.Box.of(120, -20, 30, 90));
        assertNull(OrthogonalRouter.route(FROM, TO, walls, 10, 40));
        assertNotNull(cage);
    }

    @Test
    public void aTakenPointSendsTheNextRouteFurtherAlong() {
        List<double[]> first = OrthogonalRouter.route(FROM, TO, List.of(), 10, 40);
        double[] arrival = first.get(first.size() - 1);
        List<double[]> second = OrthogonalRouter.route(FROM, TO, List.of(), 10, 40, List.of(first.get(0), arrival));
        double[] next = second.get(second.size() - 1);
        assertEquals("still the side that faces it", 600, next[0], 1e-9);
        assertNotEquals("but not the same point", arrival[1], next[1], 1e-9);
        assertTrue("at 35% or 65% of the side: " + next[1], Math.abs(next[1] - 17.5) < 1e-9 || Math.abs(next[1] - 32.5) < 1e-9);
    }

    @Test
    public void cornersAreRounded() {
        List<double[]> pts = List.of(new double[] {0, 0}, new double[] {100, 0}, new double[] {100, 100});
        String path = OrthogonalRouter.path(pts, 0, 0, 20);
        assertEquals("M 0 0 L 80 0 C 91 0 100 9 100 20 L 100 100", path);
        String tight = OrthogonalRouter.path(List.of(new double[] {0, 0}, new double[] {10, 0}, new double[] {10, 100}), 0, 0, 20);
        assertTrue("a short run takes what radius it can: " + tight, tight.startsWith("M 0 0 L 5 0 C"));
    }
}
