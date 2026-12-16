package com.excudo.integration;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.components.LibraryStore;
import com.excudo.core.components.ShapeTags;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import com.google.gson.JsonObject;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;

/**
 * Components, the library, stored slide scripts, dim, glow, pulse-glow,
 * routed arrows, flow-along and undo, all in one deck: every command passes
 * the checking invoker (schema, undo, redo), and the deck saves and loads
 * back whole. (That PowerPoint opens such a deck is checked by hand, through
 * COM; this keeps the combination from breaking in between.)
 */
public class NewFeaturesTogetherTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Test
    public void allTogetherTheDeckStaysWhole() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Map", "slideLayout6");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));

        int bar = spid(ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"roundRect\",\"x\":\"1in\",\"y\":\"2in\","
            + "\"width\":\"2in\",\"height\":\"0.6in\",\"fillColor\":\"F0883E\",\"lineColor\":\"none\"}"));
        int body = spid(ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"roundRect\",\"x\":\"1.05in\",\"y\":\"2in\","
            + "\"width\":\"1.95in\",\"height\":\"0.6in\",\"fillColor\":\"161B22\",\"lineColor\":\"none\",\"text\":\"Domain\"}"));
        int g = spid(ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + bar + "," + body + "\"}"));
        ok("{\"type\":\"define-component\",\"slideNumber\":1,\"targetSpid\":" + g + ",\"name\":\"tile\",\"params\":\"{\\\"title\\\":\\\""
            + body + ".text\\\",\\\"hue\\\":\\\"" + bar + ".fill\\\"}\"}");
        ok("{\"type\":\"remove-shape\",\"slideNumber\":1,\"targetSpid\":" + g + "}");
        int a = spid(ok(place(1, "1in", "2in", "Domain", "F0883E")));
        int b = spid(ok(place(1, "4in", "2in", "Api", "3FB950")));
        int c = spid(ok(place(1, "7in", "2in", "Web", "DB61A2")));
        spid(ok(place(1, "4in", "4in", "Cli", "39C5CF")));

        int wire = spid(ok(routed(c, a)));
        ok(routed(b, a));
        ok("{\"type\":\"set-glow\",\"slideNumber\":1,\"targetSpid\":" + wire + ",\"color\":\"58A6FF\",\"radius\":\"6pt\"}");
        ok("{\"type\":\"flow-along\",\"slideNumber\":1,\"targetSpid\":" + wire + ",\"dots\":2}");
        ok("{\"type\":\"pulse-glow\",\"slideNumber\":1,\"targetSpid\":" + a + ",\"color\":\"F0883E\"}");
        ok("{\"type\":\"dim\",\"slideNumber\":1,\"targetSpid\":" + c + ",\"opacity\":25}");
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + b + ",\"animationType\":\"transparency\",\"transparency\":75}");
        assertTrue(dispatcher.dispatch("undo", "{}").startsWith("Undid 1"));
        assertTrue(dispatcher.dispatch("redo", "{}").startsWith("Redid 1"));

        ok("{\"type\":\"save-slide-script\",\"slideNumber\":1,\"name\":\"map\",\"params\":\"{\\\"core\\\":\\\"" + a + ".title\\\"}\"}");
        orchestrator.createSlide(2, "", "slideLayout6");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("name", "map");
        in.add("values", com.google.gson.JsonParser.parseString("{\"core\":\"Core\"}"));
        String ran = dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue(ran, ran.startsWith("Ran"));
        String v1 = dispatcher.dispatch("validate_layout", "{\"slideNumber\":1}");
        assertTrue(v1, v1.contains("No issues"));
        String v2 = dispatcher.dispatch("validate_layout", "{\"slideNumber\":2}");
        assertTrue(v2, v2.contains("No issues"));

        File out = Files.createTempDirectory("together").resolve("deck.pptx").toFile();
        assertTrue(orchestrator.savePresentation(out).isSuccess());
        PPTXDocument back = PPTXDocument.loadFromZip(out);
        for (String part : back.getPartNames()) {
            if (part.endsWith(".xml") || part.endsWith(".rels")) assertNotNull("well-formed: " + part, back.getXmlPart(part));
        }
        var library = LibraryStore.read(back);
        assertEquals(java.util.Set.of("tile"), library.components().keySet());
        assertEquals(java.util.Set.of("map"), library.scripts().keySet());
        for (int slide : new int[] {1, 2}) {
            int instances = 0, ids = 0;
            java.util.Set<String> seen = new java.util.HashSet<>();
            NodeList all = back.getSlideDocument(slide).getElementsByTagNameNS("*", "cNvPr");
            for (int i = 0; i < all.getLength(); i++) {
                assertTrue("unique ids on slide " + slide, seen.add(((Element) all.item(i)).getAttribute("id")));
                ids++;
            }
            NodeList groups = back.getSlideDocument(slide).getElementsByTagNameNS("*", "grpSp");
            for (int i = 0; i < groups.getLength(); i++) {
                if ("tile".equals(ShapeTags.read(back, slide, (Element) groups.item(i)).get("EXCUDO.COMPONENT"))) instances++;
            }
            assertEquals("slide " + slide + "'s tiles are still instances", 4, instances);
            assertTrue(ids > 10);
        }
        assertEquals(back.getSlideDocument(1).getElementsByTagNameNS("*", "sp").getLength(),
            back.getSlideDocument(2).getElementsByTagNameNS("*", "sp").getLength());
    }

    private String ok(String command) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", "[" + command + "]");
        String out = dispatcher.dispatch("execute_commands", input.toString());
        assertTrue(out, out.startsWith("OK"));
        return out;
    }

    private static String place(int slide, String x, String y, String title, String hue) {
        return "{\"type\":\"place-component\",\"slideNumber\":" + slide + ",\"name\":\"tile\",\"x\":\"" + x + "\",\"y\":\"" + y
            + "\",\"values\":\"{\\\"title\\\":\\\"" + title + "\\\",\\\"hue\\\":\\\"" + hue + "\\\"}\"}";
    }

    private static String routed(int from, int to) {
        return "{\"type\":\"add-connector\",\"slideNumber\":1,\"connectorType\":\"routed\",\"fromSpid\":" + from
            + ",\"toSpid\":" + to + ",\"tailEnd\":\"triangle\"}";
    }

    private static int spid(String result) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("spids? (\\d+)").matcher(result);
        if (!m.find()) throw new AssertionError("no spid in: " + result);
        return Integer.parseInt(m.group(1));
    }
}
