package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.google.gson.JsonObject;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static org.junit.Assert.*;

/**
 * A diagram's shapes: edge labels sat outside its group, so removing the
 * group left them behind; and nodes were a flat light grey on every theme.
 */
public class DiagramShapesTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Flow", "slideLayout6");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator));
    }

    @Test
    public void removingTheGroupRemovesTheLabelsToo() {
        String out = diagram();
        int group = Integer.parseInt(out.replaceAll("(?s).*group SPID (\\d+).*", "$1"));
        assertEquals("the labels are in the group", 0, shapesNamed("mermaid_label_", false));
        assertEquals(2, shapesNamed("mermaid_label_", true));

        JsonObject in = new JsonObject();
        in.addProperty("commands", "[{\"type\":\"remove-shape\",\"slideNumber\":1,\"targetSpid\":" + group + "}]");
        String removed = dispatcher.dispatch("execute_commands", in.toString());
        assertTrue(removed, removed.startsWith("OK"));
        assertEquals("nothing left behind", 0, shapesNamed("mermaid_", true));
    }

    @Test
    public void nodesTakeTheThemesColours() {
        diagram();
        Element node = shape("mermaid_A");
        Element fill = (Element) ((Element) node.getElementsByTagNameNS("*", "spPr").item(0))
            .getElementsByTagNameNS("*", "solidFill").item(0);
        assertEquals("bg2", ((Element) fill.getElementsByTagNameNS("*", "schemeClr").item(0)).getAttribute("val"));
        Element ln = (Element) node.getElementsByTagNameNS("*", "ln").item(0);
        assertEquals("accent1", ((Element) ln.getElementsByTagNameNS("*", "schemeClr").item(0)).getAttribute("val"));
    }

    private String diagram() {
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 1);
        in.addProperty("mermaid", "graph LR\n  A[Start] -->|go| B[Middle]\n  B -->|then| C[End]");
        String out = dispatcher.dispatch("create_diagram", in.toString());
        assertTrue(out, out.startsWith("Created diagram (group SPID"));
        return out;
    }

    /** Shapes whose name starts with the prefix: anywhere, or only at the top of the slide. */
    private int shapesNamed(String prefix, boolean anywhere) {
        Document slide = orchestrator.getContext().get().getDocument().getSlideDocument(1);
        NodeList names = slide.getElementsByTagNameNS("*", "cNvPr");
        int count = 0;
        for (int i = 0; i < names.getLength(); i++) {
            Element id = (Element) names.item(i);
            if (!id.getAttribute("name").startsWith(prefix)) continue;
            Element shape = (Element) id.getParentNode().getParentNode();
            boolean topLevel = "spTree".equals(shape.getParentNode().getLocalName());
            if (anywhere || topLevel) count++;
        }
        return count;
    }

    private Element shape(String name) {
        NodeList names = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "cNvPr");
        for (int i = 0; i < names.getLength(); i++) {
            Element id = (Element) names.item(i);
            if (name.equals(id.getAttribute("name"))) return (Element) id.getParentNode().getParentNode();
        }
        fail("no shape " + name);
        return null;
    }
}
