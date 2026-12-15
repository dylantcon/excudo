package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.*;

/**
 * Stacking, as an agent sees it: the overlap note told it to run a console
 * command it can't send, and nothing said which shape was on top.
 */
public class ZOrderTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Stack", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator));
    }

    @Test
    public void theOverlapNoteNamesACommandTheAgentCanSend() {
        int under = add();
        String out = ShapeUnitsTest.run(dispatcher, rect());
        assertTrue(out, out.contains("overlaps SPID " + under));
        assertTrue(out, out.contains("\"type\":\"reorder-shape\""));
        assertFalse(out, out.contains("`reorder "));
    }

    @Test
    public void theShapeListGoesBackToFrontAndFollowsAReorder() {
        int first = add();
        int second = add();
        assertTrue(order().indexOf(first) < order().indexOf(second));

        String out = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"reorder-shape\",\"slideNumber\":1,"
            + "\"targetSpid\":" + first + ",\"direction\":\"front\"}]");
        assertTrue(out, out.startsWith("OK"));
        assertTrue("the first shape is now listed last, on top: " + order(),
            order().indexOf(first) > order().indexOf(second));

        String listing = dispatcher.dispatch("get_slide_shapes", "{\"slideNumber\":1}");
        assertTrue(listing, listing.contains("back to front"));
    }

    private int add() {
        String out = ShapeUnitsTest.run(dispatcher, rect());
        assertTrue(out, out.startsWith("OK"));
        return Integer.parseInt(out.replaceAll("(?s).*spid (\\d+).*", "$1"));
    }

    private static String rect() {
        return "[{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"RECTANGLE\","
            + "\"x\":\"1in\",\"y\":\"1in\",\"width\":\"3in\",\"height\":\"2in\"}]";
    }

    /** SPIDs in the order get_slide_shapes lists them. */
    private List<Integer> order() {
        String listing = dispatcher.dispatch("get_slide_shapes", "{\"slideNumber\":1}");
        List<Integer> spids = new ArrayList<>();
        Matcher m = Pattern.compile("(?m)^\\s+(\\d+) [A-Z_]+").matcher(listing);
        while (m.find()) spids.add(Integer.parseInt(m.group(1)));
        return spids;
    }
}
