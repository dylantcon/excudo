package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Before;
import org.junit.Test;

import java.io.StringWriter;

import static org.junit.Assert.*;

/**
 * Every command an agent can send undoes to exactly the slide it found and
 * redoes to exactly what it made: redo runs the command again, so both its
 * undo and a second run are checked against the XML.
 */
public class UndoRedoTest {

    private PPTXOrchestratorImpl orchestrator;
    private CommandInvoker invoker;
    private ToolDispatcher dispatcher;
    private int a, b, numeral, line, box;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "One", "slideLayout7");
        orchestrator.createSlide(2, "Two", "slideLayout7");
        invoker = new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator);
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), invoker);
        a = add("\"x\":\"1in\",\"y\":\"1in\",\"width\":\"2in\",\"height\":\"1in\",\"text\":\"A\"");
        b = add("\"x\":\"5in\",\"y\":\"3in\",\"width\":\"2in\",\"height\":\"1in\",\"text\":\"B\"");
        numeral = add("\"x\":\"1in\",\"y\":\"5in\",\"width\":\"2in\",\"height\":\"1in\",\"text\":\"**3,387**\"");
        line = spid(run("{\"type\":\"add-connector\",\"slideNumber\":1,\"connectorType\":\"elbow\",\"fromSpid\":" + a
            + ",\"toSpid\":" + b + "}"));
        String code = dispatcher.dispatch("create_code_box", "{\"slideNumber\":1,\"code\":\"int a = 1;\\nint b = 2;\","
            + "\"language\":\"java\",\"x\":\"8in\",\"y\":\"5in\",\"style\":\"github-dark\"}");
        box = Integer.parseInt(code.replaceAll("(?s).*group SPID (\\d+).*", "$1"));
        ok("{\"type\":\"set-transition\",\"slideNumber\":2,\"transitionType\":\"fade\"}");
    }

    @Test
    public void animations() {
        roundTrip(anim(a, "fade", ",\"easing\":\"ease-out\",\"repeat\":3,\"autoReverse\":true"));
        roundTrip(anim(a, "spin", ",\"direction\":\"emphasis\",\"degrees\":720,\"repeat\":\"until-end\""));
        roundTrip(anim(b, "appear", ",\"textBy\":\"letter\",\"textDelayMs\":40"));
        roundTrip(anim(b, "fill-color-change", ",\"direction\":\"emphasis\",\"color\":\"E5484D\""));
        roundTrip(anim(line, "draw", ""));
        roundTrip(anim(numeral, "travel", ",\"alongSpid\":" + line));
        roundTrip(anim(numeral, "travel", ",\"toSpid\":" + b));
    }

    @Test
    public void compoundCommands() {
        roundTrip("{\"type\":\"count-up\",\"slideNumber\":1,\"targetSpid\":" + numeral + "}");
        roundTrip("{\"type\":\"highlight-code\",\"slideNumber\":1,\"targetSpid\":" + box + ",\"lines\":\"2\"}");
    }

    @Test
    public void transitions() {
        roundTrip("{\"type\":\"set-transition\",\"slideNumber\":2,\"transitionType\":\"morph\",\"durationMs\":1000}");
        roundTrip("{\"type\":\"set-transition\",\"slideNumber\":1,\"transitionType\":\"push-left\"}");
    }

    @Test
    public void shapesAndText() {
        roundTrip("{\"type\":\"add-shape\",\"slideNumber\":1,\"x\":\"4in\",\"y\":\"5in\",\"width\":\"1in\","
            + "\"height\":\"1in\",\"fillColor\":\"none\",\"lineColor\":\"none\",\"rotation\":15}");
        roundTrip("{\"type\":\"set-style\",\"slideNumber\":1,\"targetSpid\":" + a + ",\"fillColor\":\"none\","
            + "\"lineWidth\":\"3px\",\"lineDash\":\"dash\"}");
        roundTrip("{\"type\":\"rotate-shape\",\"slideNumber\":1,\"targetSpid\":" + b + ",\"degrees\":30}");
        roundTrip("{\"type\":\"add-connector\",\"slideNumber\":1,\"x1\":\"1in\",\"y1\":\"7in\",\"x2\":\"6in\","
            + "\"y2\":\"7in\",\"tailEnd\":\"triangle\"}");
        roundTrip("{\"type\":\"set-text\",\"slideNumber\":1,\"targetSpid\":" + a + ",\"paragraphs\":"
            + "\"[{\\\"runs\\\":[{\\\"text\\\":\\\"Api\\\",\\\"b\\\":true,\\\"color\\\":\\\"58A6FF\\\"}]}]\"}");
        roundTrip("{\"type\":\"copy-style\",\"slideNumber\":1,\"sourceSpid\":" + a + ",\"targetSpids\":[" + b + "]}");
        roundTrip("{\"type\":\"reorder-shape\",\"slideNumber\":1,\"targetSpid\":" + a + ",\"direction\":\"front\"}");
        // From the middle of the stack: undo must put it back there, not at the back
        roundTrip("{\"type\":\"reorder-shape\",\"slideNumber\":1,\"targetSpid\":" + b + ",\"direction\":\"front\"}");
        roundTrip("{\"type\":\"reorder-shape\",\"slideNumber\":1,\"targetSpid\":" + box + ",\"direction\":\"back\"}");
    }

    // ========== Helpers ==========

    /** Execute, undo (back to before), redo (back to after). */
    private void roundTrip(String command) {
        String before = state();
        ok(command);
        String after = state();
        assertNotEquals("it changed something: " + command, before, after);
        assertTrue(invoker.undo());
        same("undo restores the slide: " + command, before, state());
        assertTrue(invoker.redo());
        same("redo makes it again: " + command, after, state());
    }

    /** Equal, or a failure showing where they part. */
    private static void same(String what, String expected, String actual) {
        if (expected.equals(actual)) return;
        int i = 0;
        while (i < Math.min(expected.length(), actual.length()) && expected.charAt(i) == actual.charAt(i)) i++;
        int from = Math.max(0, i - 80);
        fail(what + "\n  expected: " + expected.substring(from, Math.min(expected.length(), i + 300))
            + "\n  actual:   " + actual.substring(from, Math.min(actual.length(), i + 300)));
    }

    private String state() {
        var doc = orchestrator.getContext().get().getDocument();
        StringBuilder sb = new StringBuilder();
        for (int s = 1; s <= doc.getSlideCount(); s++) sb.append(xml(doc.getSlideDocument(s))).append('\n');
        return sb.toString();
    }

    private static String xml(org.w3c.dom.Node node) {
        try {
            var t = javax.xml.transform.TransformerFactory.newInstance().newTransformer();
            StringWriter w = new StringWriter();
            t.transform(new javax.xml.transform.dom.DOMSource(node), new javax.xml.transform.stream.StreamResult(w));
            return w.toString();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static String anim(int spid, String type, String extra) {
        return "{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + spid
            + ",\"animationType\":\"" + type + "\"" + extra + "}";
    }

    private int add(String fields) {
        return spid(run("{\"type\":\"add-shape\",\"slideNumber\":1," + fields + "}"));
    }

    private static int spid(String out) {
        assertTrue(out, out.startsWith("OK"));
        return Integer.parseInt(out.replaceAll("(?s).*spid (\\d+).*", "$1"));
    }

    private String run(String command) {
        return ShapeUnitsTest.run(dispatcher, "[" + command + "]");
    }

    private void ok(String command) {
        String out = run(command);
        assertTrue(out, out.startsWith("OK"));
    }
}
