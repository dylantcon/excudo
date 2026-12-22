package com.excudo.core.introspection;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import com.excudo.view.rendering.HeadlessSlideRenderer;
import com.google.gson.JsonObject;
import org.junit.Before;
import org.junit.Test;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Set;

import static org.junit.Assert.*;

/** What a slide shows after each click, and that a render at that click draws it. */
public class SlideTimelineTest {

    private static final int W = 640, H = 360;
    private static final int RED = 0xFF0000;

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "One", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));
    }

    @Test
    public void aShapeIsHiddenUntilItEntersAndAfterItExits() {
        int enters = box("1in"), follows = box("4in"), leaves = box("7in"), stays = box("10in");
        animate(enters, "in", "on-click");
        animate(follows, "in", "after-previous");
        animate(leaves, "out", "on-click");

        SlideTimeline timeline = timeline();
        assertEquals(2, timeline.clicks());
        assertEquals("as the slide opens", Set.of(enters, follows), timeline.hiddenAfter(0));
        assertEquals("both effects of the first click have played", Set.of(), timeline.hiddenAfter(1));
        assertEquals(Set.of(leaves), timeline.hiddenAfter(2));
        assertEquals("past the end is the end", Set.of(leaves), timeline.hiddenAfter(9));
        assertFalse(timeline.hiddenAfter(0).contains(stays));
    }

    @Test
    public void anEffectThatStartsWithTheSlideHasPlayedBeforeAnyClick() {
        int opens = box("1in"), clicked = box("4in");
        animate(opens, "in", "with-previous");
        animate(clicked, "in", "on-click");

        SlideTimeline timeline = timeline();
        assertEquals(1, timeline.clicks());
        assertEquals(Set.of(clicked), timeline.hiddenAfter(0));
        assertEquals(Set.of(), timeline.hiddenAfter(1));
    }

    @Test
    public void aSlideWithNoAnimationHidesNothing() {
        box("1in");
        assertEquals(0, timeline().clicks());
        assertEquals(Set.of(), timeline().hiddenAfter(0));
    }

    @Test
    public void aRenderAtAClickDrawsOnlyWhatShowsThen() throws Exception {
        int enters = box("1in"), leaves = box("7in");
        animate(enters, "in", "on-click");
        animate(leaves, "out", "on-click");
        // Centres of the two boxes on a 13.333in-wide slide
        int entersX = (int) (2.0 / 13.333 * W), leavesX = (int) (8.0 / 13.333 * W), y = (int) (2.0 / 7.5 * H);

        BufferedImage all = render(null);
        assertEquals("every shape at once", RED, all.getRGB(entersX, y) & 0xFFFFFF);
        assertEquals(RED, all.getRGB(leavesX, y) & 0xFFFFFF);

        BufferedImage opening = render(0);
        assertNotEquals("not entered yet", RED, opening.getRGB(entersX, y) & 0xFFFFFF);
        assertEquals(RED, opening.getRGB(leavesX, y) & 0xFFFFFF);

        BufferedImage end = render(2);
        assertEquals(RED, end.getRGB(entersX, y) & 0xFFFFFF);
        assertNotEquals("gone", RED, end.getRGB(leavesX, y) & 0xFFFFFF);
    }

    /** A motion path was written with a set of visibility too, and was taken for an entrance: the shape vanished at click 0. */
    @Test
    public void aShapeThatOnlyMovesIsThereFromTheStartAndEndsWhereItsPathDoes() throws Exception {
        int target = box("9in"), mover = box("1in");
        ok("{\"type\":\"set-style\",\"slideNumber\":1,\"targetSpid\":" + target + ",\"fillColor\":\"00FF00\"}");
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + mover + ",\"animationType\":\"travel\",\"toSpid\":" + target + "}");
        assertEquals("a path isn't an entrance", Set.of(), timeline().hiddenAfter(0));

        int startX = (int) (2.0 / 13.333 * W), endX = (int) (10.0 / 13.333 * W), y = (int) (2.0 / 7.5 * H);
        BufferedImage opening = render(0);
        assertEquals("where it's laid out", RED, opening.getRGB(startX, y) & 0xFFFFFF);
        assertEquals(0x00FF00, opening.getRGB(endX, y) & 0xFFFFFF);
        BufferedImage after = render(1);
        assertNotEquals("it has left", RED, after.getRGB(startX, y) & 0xFFFFFF);
        assertEquals("and is on the shape it travelled to", RED, after.getRGB(endX, y) & 0xFFFFFF);
    }

    /**
     * PowerPoint measures every motion path from where the shape is laid out, not from where the last
     * path left it. Each was written from "M 0 0", so a second move snapped the shape back first.
     */
    @Test
    public void aSecondMoveStartsWhereTheFirstEnded() throws Exception {
        int first = box("5in"), second = box("9in"), mover = box("1in");
        String move = "{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + mover + ",\"animationType\":\"travel\",";
        ok(move + "\"toSpid\":" + first + "}");
        ok(move + "\"toSpid\":" + second + "}");
        ok(move + "\"path\":\"M 0 0 L 0 0.2\"}");
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + mover + ",\"animationType\":\"shake\"}");

        java.util.List<String> paths = new java.util.ArrayList<>();
        org.w3c.dom.NodeList motions = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "animMotion");
        for (int i = 0; i < motions.getLength(); i++) paths.add(((org.w3c.dom.Element) motions.item(i)).getAttribute("path").trim());
        // 4in and 8in across a 13.333in slide
        assertEquals("from where it's laid out", "M 0 0 L 0.3 0", paths.get(0));
        assertEquals("from where the first left it, to the second shape", "M 0.3 0 L 0.6 0", paths.get(1));
        assertEquals("a path of the caller's sets off from there too", "M 0.6 0 L 0.6 0.2", paths.get(2));
        assertTrue("and a shake shakes it where it is: " + paths.get(3),
            paths.get(3).startsWith("M 0.6 0.2 L ") && paths.get(3).endsWith("L 0.6 0.2"));

        int y = (int) (2.0 / 7.5 * H);
        assertEquals("after the second click it's on the second shape", RED,
            render(2).getRGB((int) (10.0 / 13.333 * W), y) & 0xFFFFFF);
    }

    /**
     * A move put into the middle of a shape's moves started from where the whole sequence ended,
     * and the move after it still started from the old spot.
     */
    @Test
    public void aMovePutBetweenTwoOthersJoinsThemUp() {
        int first = box("5in"), second = box("9in"), detour = box("7in"), mover = box("1in");
        String move = "{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + mover + ",\"animationType\":\"travel\",";
        ok(move + "\"toSpid\":" + first + "}");
        ok(move + "\"toSpid\":" + second + "}");
        assertEquals(java.util.List.of("M 0 0 L 0.3 0", "M 0.3 0 L 0.6 0"), motionPaths());
        int firstId = motionIds().get(0);

        // Between the two: from the first stop to the detour, and the last move leaves from the detour
        ok(move + "\"toSpid\":" + detour + ",\"withAnimationId\":" + firstId + ",\"animationGroup\":\"after-previous\"}");
        assertEquals("the chain is unbroken",
            java.util.List.of("M 0 0 L 0.3 0", "M 0.3 0 L 0.45 0", "M 0.45 0 L 0.6 0"), motionPaths());
        assertEquals("and the shape still ends on the second stop", 0.6, timeline().restingOffset(mover)[0], 1e-9);

        // Ahead of them all, in a click of its own: from where it's laid out, and the first move leaves from there
        ok(move + "\"path\":\"M 0 0 L 0 0.2\",\"beforeAnimationId\":" + firstId + "}");
        assertEquals(java.util.List.of("M 0 0 L 0 0.2", "M 0 0.2 L 0.3 0", "M 0.3 0 L 0.45 0", "M 0.45 0 L 0.6 0"), motionPaths());

        // After the first move's click, by its id: from where that click leaves it
        ok(move + "\"path\":\"M 0 0 L 0.1 0.1\",\"afterAnimationId\":" + firstId + "}");
        java.util.List<String> paths = motionPaths();
        assertEquals("from the end of that click, the detour", "M 0.45 0 L 0.55 0.1", paths.get(3));
        assertEquals("and the last move from there", "M 0.55 0.1 L 0.6 0", paths.get(4));
    }

    private java.util.List<String> motionPaths() {
        java.util.List<String> paths = new java.util.ArrayList<>();
        org.w3c.dom.NodeList motions = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "animMotion");
        for (int i = 0; i < motions.getLength(); i++) paths.add(((org.w3c.dom.Element) motions.item(i)).getAttribute("path").trim());
        return paths;
    }

    private java.util.List<Integer> motionIds() {
        java.util.List<Integer> ids = new java.util.ArrayList<>();
        org.w3c.dom.NodeList cTns = orchestrator.getContext().get().getDocument().getSlideDocument(1).getElementsByTagNameNS("*", "cTn");
        for (int i = 0; i < cTns.getLength(); i++) {
            org.w3c.dom.Element c = (org.w3c.dom.Element) cTns.item(i);
            if ("path".equals(c.getAttribute("presetClass"))) ids.add(Integer.parseInt(c.getAttribute("id")));
        }
        return ids;
    }

    @Test
    public void colourChangesShowOnceTheirClickHasPlayed() throws Exception {
        int filled = box("1in"), lettered = box("5in");
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + filled + ",\"animationType\":\"fill-color-change\",\"color\":\"0000FF\"}");
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + lettered + ",\"animationType\":\"font-color-change\",\"color\":\"FFFF00\"}");
        int x = (int) (2.0 / 13.333 * W), x2 = (int) (5.2 / 13.333 * W), y = (int) (2.0 / 7.5 * H);
        assertEquals(RED, render(0).getRGB(x, y) & 0xFFFFFF);
        BufferedImage one = render(1);
        assertEquals("its fill is the colour it changed to", 0x0000FF, one.getRGB(x, y) & 0xFFFFFF);
        assertEquals("the second hasn't played", RED, one.getRGB(x2, y) & 0xFFFFFF);
        assertEquals("a font colour change leaves the fill alone", RED, render(2).getRGB(x2, y) & 0xFFFFFF);
        assertEquals("every shape at once is the slide as it's laid out", RED, render(null).getRGB(x, y) & 0xFFFFFF);
    }

    @Test
    public void aShapeInAHiddenGroupIsHiddenWithIt() throws Exception {
        int a = box("1in"), b = box("4in");
        String grouped = ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + a + "," + b + "\"}");
        int group = Integer.parseInt(grouped.replaceAll("(?s).*spids? (\\d+).*", "$1"));
        animate(group, "in", "on-click");
        assertEquals(Set.of(group), timeline().hiddenAfter(0));

        int x = (int) (2.0 / 13.333 * W), y = (int) (2.0 / 7.5 * H);
        assertNotEquals("its shapes aren't drawn", RED, render(0).getRGB(x, y) & 0xFFFFFF);
        assertEquals(RED, render(1).getRGB(x, y) & 0xFFFFFF);
    }

    /** The render drew every highlight-code step at once, so a walked-through code box looked fully dimmed. */
    @Test
    public void codeHighlightsShowOneStepAtATime() {
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 1);
        in.addProperty("code", "int a = 1;\nint b = 2;\nint c = 3;\nreturn a + b + c;");
        in.addProperty("language", "csharp");
        in.addProperty("x", 457200);
        in.addProperty("y", 457200);
        String made = dispatcher.dispatch("create_code_box", in.toString());
        assertTrue(made, made.startsWith("Created code box"));
        int box = Integer.parseInt(made.replaceAll("(?s).*group SPID (\\d+).*", "$1"));
        int first = highlight(box, "1"), second = highlight(box, "2-3");

        SlideTimeline timeline = timeline();
        assertEquals(2, timeline.clicks());
        assertTrue("no step shows as the slide opens: " + timeline.hiddenAfter(0),
            timeline.hiddenAfter(0).containsAll(Set.of(first, second)));
        assertFalse(timeline.hiddenAfter(1).contains(first));
        assertTrue("the second isn't there yet", timeline.hiddenAfter(1).contains(second));
        assertTrue("the first has gone", timeline.hiddenAfter(2).contains(first));
        assertFalse(timeline.hiddenAfter(2).contains(second));
    }

    private int highlight(int box, String lines) {
        String out = ok("{\"type\":\"highlight-code\",\"slideNumber\":1,\"targetSpid\":" + box + ",\"lines\":\"" + lines + "\"}");
        return Integer.parseInt(out.replaceAll("(?s).*spid (\\d+).*", "$1"));
    }

    // ========== Helpers ==========

    private SlideTimeline timeline() {
        return SlideTimeline.of(orchestrator.getContext().get().getDocument().getSlideDocument(1));
    }

    private BufferedImage render(Integer clicks) throws Exception {
        File out = File.createTempFile("timeline-", ".png");
        out.deleteOnExit();
        HeadlessSlideRenderer renderer = new HeadlessSlideRenderer(W, H);
        renderer.setClicks(clicks);
        renderer.renderToFile(orchestrator.getContext().get().getDocument(), 1, out,
            com.excudo.core.themes.ThemeLoader.get("excudo"), orchestrator.getClrMap(),
            orchestrator.getBackgroundColorHex(1), orchestrator.getMasterStyles());
        return javax.imageio.ImageIO.read(out);
    }

    /** A red 2in square at y = 1in. */
    private int box(String x) {
        String out = ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"RECTANGLE\",\"x\":\"" + x
            + "\",\"y\":\"1in\",\"width\":\"2in\",\"height\":\"2in\",\"fillColor\":\"FF0000\",\"lineColor\":\"none\"}");
        return Integer.parseInt(out.replaceAll("(?s).*spids? (\\d+).*", "$1"));
    }

    private void animate(int spid, String direction, String trigger) {
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + spid
            + ",\"animationType\":\"fade\",\"direction\":\"" + direction + "\",\"animationGroup\":\"" + trigger + "\"}");
    }

    private String ok(String command) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", "[" + command + "]");
        String out = dispatcher.dispatch("execute_commands", input.toString());
        assertTrue(out, out.startsWith("OK"));
        return out;
    }

    /** The render gave the text a smaller box, so it wrapped onto a second line; PowerPoint shrinks the shape as drawn. */
    @Test
    public void aShrunkShapeIsDrawnSmallerTextAndAll() throws Exception {
        String made = ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"RECTANGLE\",\"x\":\"2in\",\"y\":\"2in\","
            + "\"width\":\"6in\",\"height\":\"2in\",\"text\":\"Goes on one line\",\"fillColor\":\"FFFFFF\",\"lineColor\":\"none\"}");
        int spid = Integer.parseInt(made.replaceAll("(?s).*spids? (\\d+).*", "$1"));
        ok("{\"type\":\"set-font\",\"slideNumber\":1,\"targetSpid\":" + spid + ",\"size\":44,\"color\":\"000000\"}");
        int[] full = dark(render(null), 2, 2, 6, 2);
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + spid
            + ",\"animationType\":\"grow-shrink\",\"scalePercent\":50}");
        int[] half = dark(render(1), 3.5, 2.5, 3, 1);
        assertEquals("half as wide", full[0] / 2.0, half[0], 4);
        assertEquals("and half as tall, on one line still", full[1] / 2.0, half[1], 3);
    }

    /** How wide and tall the dark pixels are within an area given in inches. */
    private static int[] dark(BufferedImage image, double x, double y, double w, double h) {
        double px = W / 13.333;
        int left = W, right = -1, top = H, bottom = -1;
        for (int i = (int) (x * px) + 1; i < (x + w) * px - 1; i++) {
            for (int j = (int) (y * px) + 1; j < (y + h) * px - 1; j++) {
                if ((image.getRGB(i, j) >> 8 & 0xFF) > 128) continue;
                left = Math.min(left, i); right = Math.max(right, i);
                top = Math.min(top, j); bottom = Math.max(bottom, j);
            }
        }
        return new int[] {right - left + 1, bottom - top + 1};
    }

    @Test
    public void aShrunkGroupTakesItsShapesWithIt() throws Exception {
        int a = box("1in"), b = box("9in");
        String made = ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + a + "," + b + "\"}");
        int group = Integer.parseInt(made.replaceAll("(?s).*spids? (\\d+).*", "$1"));
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + group
            + ",\"animationType\":\"grow-shrink\",\"scalePercent\":50}");
        BufferedImage after = render(1);
        double px = W / 13.333;
        // The group is 1in to 11in, 1in to 3in: halved about 6in, 2in it's 3.5in to 8.5in, 1.5in to 2.5in
        assertEquals(RED, after.getRGB((int) (4 * px), (int) (2 * px)) & 0xFFFFFF);
        assertEquals(RED, after.getRGB((int) (8 * px), (int) (2 * px)) & 0xFFFFFF);
        assertNotEquals(RED, after.getRGB((int) (2 * px), (int) (2 * px)) & 0xFFFFFF);
        assertNotEquals(RED, after.getRGB((int) (4 * px), (int) (1.2 * px)) & 0xFFFFFF);
    }
}
