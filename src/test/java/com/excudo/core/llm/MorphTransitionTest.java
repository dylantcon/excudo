package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.xml.parsers.MarkupCompatibilityUnwrapper;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

/**
 * Morph, written as PowerPoint writes it (checked against a deck PowerPoint
 * saved), and transitions PowerPoint wraps in mc:AlternateContent kept
 * through a load and save rather than replaced by their fade fallback.
 */
public class MorphTransitionTest {

    private static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String P14 = "http://schemas.microsoft.com/office/powerpoint/2010/main";
    private static final String P159 = "http://schemas.microsoft.com/office/powerpoint/2015/09/main";

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Before", "slideLayout7");
        orchestrator.createSlide(2, "After", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator));
    }

    @Test
    public void morphIsWrittenAsPowerPointWritesIt() {
        ok("{\"type\":\"set-transition\",\"slideNumber\":2,\"transitionType\":\"morph\",\"durationMs\":1000}");
        Element ac = slideLevel(2, "AlternateContent");
        assertNotNull("in an mc:AlternateContent", ac);
        Element choice = child(ac, "Choice");
        assertEquals("p159", choice.getAttribute("Requires"));
        assertEquals("p159 is declared where Requires names it", P159, choice.lookupNamespaceURI("p159"));
        Element t = child(choice, "transition");
        assertEquals("1000", t.getAttributeNS(P14, "dur"));
        Element morph = child(t, "morph");
        assertEquals(P159, morph.getNamespaceURI());
        assertEquals("byObject", morph.getAttribute("option"));
        assertNotNull("a fade for readers without Morph", child(child(child(ac, "Fallback"), "transition"), "fade"));

        String read = dispatcher.dispatch("get_transition", "{\"slideNumber\":2}");
        assertTrue(read, read.contains("type: morph"));
    }

    @Test
    public void aClonedSlideKeepsMorphAndItsLength() {
        ok("{\"type\":\"set-transition\",\"slideNumber\":2,\"transitionType\":\"morph\",\"durationMs\":1000}");
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":2}");
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")),
            synth.lastIndexOf(']') + 1);
        orchestrator.createSlide(3, "Copy", "slideLayout7");
        com.google.gson.JsonObject in = new com.google.gson.JsonObject();
        in.addProperty("slideNumber", 3);
        in.addProperty("script", json);
        String ran = dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue(ran, ran.startsWith("Ran"));
        Element t = child(child(slideLevel(3, "AlternateContent"), "Choice"), "transition");
        assertEquals("1000", t.getAttributeNS(P14, "dur"));
    }

    @Test
    public void anotherTransitionReplacesTheWrapperWhole() {
        ok("{\"type\":\"set-transition\",\"slideNumber\":2,\"transitionType\":\"morph-by-word\"}");
        ok("{\"type\":\"set-transition\",\"slideNumber\":2,\"transitionType\":\"fade\"}");
        assertNull(slideLevel(2, "AlternateContent"));
        assertEquals(1, orchestrator.getContext().get().getDocument().getSlideDocument(2)
            .getElementsByTagNameNS("*", "transition").getLength());
        assertTrue(dispatcher.dispatch("get_transition", "{\"slideNumber\":2}").contains("type: fade"));
    }

    @Test
    public void durationIsForMorph() {
        String out = ShapeUnitsTest.run(dispatcher,
            "[{\"type\":\"set-transition\",\"slideNumber\":2,\"transitionType\":\"fade\",\"durationMs\":1000}]");
        assertTrue(out, out.contains("durationMs is for morph"));
    }

    @Test
    public void loadingKeepsAWrappedTransition() throws Exception {
        String xml = "<p:sld xmlns:p=\"http://schemas.openxmlformats.org/presentationml/2006/main\" "
            + "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\">"
            + "<p:cSld><p:spTree/></p:cSld>"
            + "<mc:AlternateContent xmlns:mc=\"" + MC + "\"><mc:Choice xmlns:p159=\"" + P159 + "\" Requires=\"p159\">"
            + "<p:transition spd=\"slow\" xmlns:p14=\"" + P14 + "\" p14:dur=\"2000\"><p159:morph option=\"byChar\"/>"
            + "</p:transition></mc:Choice><mc:Fallback><p:transition spd=\"slow\"><p:fade/></p:transition>"
            + "</mc:Fallback></mc:AlternateContent></p:sld>";
        javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        Document doc = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        MarkupCompatibilityUnwrapper.unwrap(doc);
        assertEquals("the Morph is still there, not its fade fallback", 1,
            doc.getElementsByTagNameNS(P159, "morph").getLength());
    }

    // ========== Helpers ==========

    private void ok(String command) {
        String out = ShapeUnitsTest.run(dispatcher, "[" + command + "]");
        assertTrue(out, out.startsWith("OK"));
    }

    private Element slideLevel(int slide, String local) {
        Element root = orchestrator.getContext().get().getDocument().getSlideDocument(slide).getDocumentElement();
        return child(root, local);
    }

    private static Element child(Element parent, String local) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && local.equals(e.getLocalName())) return e;
        }
        return null;
    }
}
