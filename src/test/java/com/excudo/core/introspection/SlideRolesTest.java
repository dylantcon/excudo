package com.excudo.core.introspection;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.model.SlideShape;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class SlideRolesTest {

    @Test
    public void aTitleItsSubtitleAndTheBodyAreGroupedApart() throws Exception {
        PPTXOrchestratorImpl orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "One", "slideLayout7");
        ToolDispatcher dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));
        String add = "{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"RECTANGLE\",\"width\":\"6in\",\"height\":\"0.6in\",";
        com.google.gson.JsonObject input = new com.google.gson.JsonObject();
        input.addProperty("commands", "["
            + add + "\"x\":\"1in\",\"y\":\"0.4in\",\"text\":\"Shape of the solution\"},"
            + add + "\"x\":\"1in\",\"y\":\"1.1in\",\"text\":\"Day one\"},"
            + add + "\"x\":\"1in\",\"y\":\"4in\",\"text\":\"Body text\"}]");
        String out = dispatcher.dispatch("execute_commands", input.toString());
        assertTrue(out, out.startsWith("OK"));

        List<SlideShape> shapes = orchestrator.getShapeRegistry(1).getData().get().getAllShapes();
        List<SlideRoles.Group> groups = SlideRoles.groups(shapes);
        assertEquals("title-group", groups.get(0).id());
        assertEquals(List.of("Shape of the solution", "Day one"),
            groups.get(0).shapes().stream().map(SlideShape::getTextContent).map(String::trim).toList());
        assertEquals("content-group", groups.get(1).id());
        assertTrue(groups.get(1).shapes().stream().anyMatch(s -> s.getTextContent().contains("Body text")));

        SlideShape body = groups.get(1).shapes().stream().filter(s -> s.getTextContent().contains("Body text")).findFirst().get();
        var wide = com.excudo.core.model.SlideSize.WIDESCREEN;
        assertEquals("middle-left", SlideRoles.region(body.getGeometry(), wide));
        // 9in across is the right third of a 13.33in slide, and off the edge of a 10in one
        var right = new com.excudo.core.model.ShapeGeometry(9 * 914400L, 0, 914400L, 914400L);
        assertEquals("top-right", SlideRoles.region(right, wide));
        var middle = new com.excudo.core.model.ShapeGeometry(7 * 914400L, 0, 914400L, 914400L);
        assertEquals("the middle third of a wide slide", "top-center", SlideRoles.region(middle, wide));
        assertEquals("the right third of a 4:3 one", "top-right",
            SlideRoles.region(middle, new com.excudo.core.model.SlideSize(9144000L, 6858000L)));
    }
}
