package com.excudo.core.mermaid;

import com.excudo.core.mermaid.ast.DiagramGraph;
import com.excudo.core.mermaid.emitter.DiagramOutput;
import com.excudo.core.mermaid.emitter.OOXMLEmitter;
import com.excudo.core.mermaid.emitter.ShapeSpec;
import com.excudo.core.mermaid.layout.LayoutConfig;
import com.excudo.core.mermaid.layout.PositionedDiagram;
import com.excudo.core.mermaid.layout.PositionedNode;
import com.excudo.core.mermaid.layout.flowchart.LayeredGraphLayout;
import com.excudo.core.mermaid.parser.flowchart.FlowchartParser;
import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Diagrams an agent drew: labels with '/' or ',' didn't parse; the diagram
 * sat in a corner of the box it was given, with text cut off; and edge labels
 * landed on nodes.
 */
public class DiagramLayoutTest {

    private static final String HOSTING = "graph LR\n"
        + "  A[Dinah publishes from Articulate] -->|copies folder| B[File share]\n"
        + "  B --> C[Static IIS training site]\n"
        + "  D[ABAR dev / test / prod] -->|links| C\n"
        + "  E[Future applications, later] -->|links| C\n"
        + "  F[Users' browsers] -->|HTTP GET| C";

    @Test
    public void labelsAreFreeText() {
        DiagramGraph graph = FlowchartParser.parse(HOSTING);
        assertEquals("ABAR dev / test / prod", graph.getNode("D").label());
        assertEquals("Future applications, later", graph.getNode("E").label());
        assertEquals("Users' browsers", graph.getNode("F").label());
        assertEquals("copies folder", graph.edges().get(0).label());
        DiagramGraph quoted = FlowchartParser.parse("graph TD\n  A[\"Already quoted\"] --> B{Is it: ok?}");
        assertEquals("Already quoted", quoted.getNode("A").label());
        assertEquals("Is it: ok?", quoted.getNode("B").label());
    }

    @Test
    public void theDiagramSpansTheBoxItIsGiven() {
        LayoutConfig box = new LayoutConfig(838200, 1900000, 10515600, 4400000);
        PositionedDiagram d = new LayeredGraphLayout().layout(FlowchartParser.parse(HOSTING), box);
        long left = Long.MAX_VALUE, right = 0;
        for (PositionedNode n : d.nodes()) {
            left = Math.min(left, n.x());
            right = Math.max(right, n.x() + n.width());
            assertTrue("inside the box", n.y() >= 1900000 && n.y() + n.height() <= 1900000 + 4400000);
        }
        assertTrue("uses most of the width: " + (right - left), right - left > 10515600 * 3 / 4);
    }

    @Test
    public void aSideInputSitsNextToItsTarget() {
        PositionedDiagram d = new LayeredGraphLayout().layout(FlowchartParser.parse(HOSTING),
            new LayoutConfig(838200, 1900000, 10515600, 4400000));
        assertEquals("D feeds C, so it's in B's column, not A's", node(d, "B").x(), node(d, "D").x());
    }

    @Test
    public void nodesAreWideEnoughForTheirWords() {
        LayoutConfig box = new LayoutConfig(838200, 1900000, 10515600, 4400000);
        PositionedDiagram d = new LayeredGraphLayout().layout(FlowchartParser.parse(HOSTING), box);
        double charW = 0.5 * box.fontSizePt() * 12700;
        assertTrue("'applications' fits on a line", node(d, "E").width() > "applications".length() * charW);
    }

    @Test
    public void edgeLabelsSitInTheGapsNotOnNodes() {
        PositionedDiagram d = new LayeredGraphLayout().layout(FlowchartParser.parse(HOSTING),
            new LayoutConfig(838200, 1900000, 10515600, 4400000));
        DiagramOutput out = OOXMLEmitter.emit(d);
        assertEquals(4, out.labelShapes().size());
        for (ShapeSpec label : out.labelShapes()) {
            for (PositionedNode n : d.nodes()) {
                boolean overlaps = label.x() < n.x() + n.width() && n.x() < label.x() + label.width()
                    && label.y() < n.y() + n.height() && n.y() < label.y() + label.height();
                assertFalse(label.label() + " overlaps " + n.node().id(), overlaps);
            }
        }
    }

    private static PositionedNode node(PositionedDiagram d, String id) {
        return d.nodes().stream().filter(n -> n.node().id().equals(id)).findFirst().orElseThrow();
    }
}
