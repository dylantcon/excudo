package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.model.MediaElement;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import com.google.gson.JsonObject;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** dim: a group and everything in it fainter, as PowerPoint writes transparency. */
public class DimCommandTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;
    private int muted, plain, label, picture, group;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Dim", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));

        PPTXDocument doc = orchestrator.getContext().get().getDocument();
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", png);
        MediaElement media = new MediaElement("ppt/media/image1.png", "image/png", png.toByteArray());
        doc.putMediaPart(media);
        doc.getContentTypes().ensureMediaType(media);

        // A node at 20% with a full outline, a plain box, a text box with the theme's colour, a picture
        muted = spid(run("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"rect\",\"x\":\"1in\",\"y\":\"1in\","
            + "\"width\":\"2in\",\"height\":\"1in\",\"fillColor\":\"58A6FF\",\"fillAlpha\":20,\"lineColor\":\"58A6FF\","
            + "\"text\":\"Api\",\"fontColor\":\"E6EDF3\"}"));
        plain = spid(run("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"rect\",\"x\":\"4in\",\"y\":\"1in\","
            + "\"width\":\"2in\",\"height\":\"1in\",\"fillColor\":\"accent2\"}"));
        label = spid(run("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"textBox\",\"x\":\"1in\",\"y\":\"3in\","
            + "\"width\":\"3in\",\"height\":\"0.5in\",\"text\":\"Inherited colour\"}"));
        picture = spid(run("{\"type\":\"add-picture\",\"slideNumber\":1,\"mediaPartName\":\"ppt/media/image1.png\","
            + "\"x\":\"5in\",\"y\":\"3in\",\"width\":\"1in\",\"height\":\"1in\"}"));
        group = spid(run("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + muted + "," + plain + "," + label
            + "," + picture + "\"}"));
    }

    @Test
    public void dimsEverythingInTheGroupRelatively() {
        String out = run(dim(group, 25));
        assertTrue(out, out.contains("dim: SPID " + group + " at 25% of its opacity (4 shapes)"));

        assertEquals("a 20% fill is 5%", List.of("5000"), alphas(muted, "spPr", "solidFill"));
        assertEquals("its outline", List.of("25000"), alphas(muted, "ln", "solidFill"));
        assertEquals("its text", List.of("25000"), alphas(muted, "txBody", "solidFill"));
        assertEquals(List.of("25000"), alphas(plain, "spPr", "solidFill"));
        List<String> inherited = alphas(label, "txBody", "solidFill");
        assertEquals("inherited text gets its colour written out, dimmed: " + inherited, List.of("25000"), inherited);
        assertEquals("25000", ((Element) shape(picture).getElementsByTagNameNS("*", "alphaModFix").item(0)).getAttribute("amt"));

        run(dim(group, 50));
        assertEquals("50 is half of how it was designed, not half of now", List.of("10000"), alphas(muted, "spPr", "solidFill"));
        assertEquals(List.of("50000"), alphas(plain, "spPr", "solidFill"));
        assertEquals("50", tags().get("EXCUDO.DIM"));

        String back = run(dim(group, 100));
        assertTrue(back, back.contains("back to full opacity"));
        assertEquals("the 20% fill is 20% again", List.of("20000"), alphas(muted, "spPr", "solidFill"));
        assertEquals(List.of("none"), alphas(muted, "ln", "solidFill"));
        assertEquals(List.of("none"), alphas(plain, "spPr", "solidFill"));
        assertEquals(List.of("none"), alphas(label, "txBody", "solidFill"));
        assertEquals(0, shape(picture).getElementsByTagNameNS("*", "alphaModFix").getLength());
        assertTrue("no dim level left", tags().isEmpty());
        assertTrue(run(dim(group, 100)).contains("is already at 100%; nothing changed"));
    }

    @Test
    public void anInstanceKeepsItsOtherTags() {
        // A tagged shape (as a component instance is) gets the dim level beside its own tags
        var ctx = orchestrator.getContext().get();
        try {
            com.excudo.core.components.ShapeTags.write(ctx.getDocument(), ctx.getRelationshipManager(), 1, shape(group),
                java.util.Map.of("EXCUDO.COMPONENT", "tile"));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        run(dim(group, 25));
        assertEquals(java.util.Map.of("EXCUDO.COMPONENT", "tile", "EXCUDO.DIM", "25"), tags());
        run(dim(group, 100));
        assertEquals(java.util.Map.of("EXCUDO.COMPONENT", "tile"), tags());
    }

    @Test
    public void aClonedSlideStaysDimmed() {
        run(dim(group, 25));
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")), synth.lastIndexOf(']') + 1);
        assertTrue("text keeps its alpha in the script: " + json, json.contains("\"alpha\":25000"));
        orchestrator.createSlide(2, "Copy", "slideLayout7");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("script", json);
        String ran = dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue(ran, ran.startsWith("Ran"));
        String copy = new String(orchestrator.getContext().get().getDocument().getSlideDocument(2)
            .getDocumentElement().getElementsByTagNameNS("*", "txBody").item(0).getTextContent());
        NodeList alphas = ((Element) orchestrator.getContext().get().getDocument().getSlideDocument(2)
            .getElementsByTagNameNS("*", "txBody").item(0)).getElementsByTagNameNS("*", "alpha");
        assertTrue("the copy's text is dimmed too (" + copy + ")", alphas.getLength() > 0
            && ((Element) alphas.item(0)).getAttribute("val").equals("25000"));

        // The copy knows how dimmed it is, so it can be brought back
        PPTXDocument doc = orchestrator.getContext().get().getDocument();
        Element copyGroup = (Element) doc.getSlideDocument(2).getElementsByTagNameNS("*", "grpSp").item(0);
        assertEquals("25", com.excudo.core.components.ShapeTags.read(doc, 2, copyGroup).get("EXCUDO.DIM"));
        int copySpid = Integer.parseInt(((Element) copyGroup.getElementsByTagNameNS("*", "cNvPr").item(0)).getAttribute("id"));
        String back = run("{\"type\":\"dim\",\"slideNumber\":2,\"targetSpid\":" + copySpid + ",\"opacity\":100}");
        assertTrue(back, back.contains("back to full opacity"));
        assertEquals(0, ((Element) doc.getSlideDocument(2).getElementsByTagNameNS("*", "txBody").item(0))
            .getElementsByTagNameNS("*", "alpha").getLength());
    }

    @Test
    public void anAddInsTagsSurviveCloning() {
        var ctx = orchestrator.getContext().get();
        try {
            com.excudo.core.components.ShapeTags.write(ctx.getDocument(), ctx.getRelationshipManager(), 1, shape(plain),
                java.util.Map.of("THINKCELL.ID", "abc"));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")), synth.lastIndexOf(']') + 1);
        assertTrue(json, json.contains("SetShapeTagsSpec"));
        orchestrator.createSlide(2, "Copy", "slideLayout7");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("script", json);
        assertTrue(dispatcher.dispatch("run_slide_script", in.toString()).startsWith("Ran"));
        boolean found = false;
        NodeList sps = ctx.getDocument().getSlideDocument(2).getElementsByTagNameNS("*", "sp");
        for (int i = 0; i < sps.getLength(); i++) {
            if ("abc".equals(com.excudo.core.components.ShapeTags.read(ctx.getDocument(), 2, (Element) sps.item(i))
                .get("THINKCELL.ID"))) found = true;
        }
        assertTrue("the add-in's tag came along", found);
    }

    @Test
    public void mistakesSayWhatIsWrong() {
        assertTrue(run(dim(group, 0)).contains("opacity is a percent from 1 to 100"));
        assertTrue(run(dim(999, 25)).contains("No shape with SPID 999"));
    }

    @Test
    public void aGroupCanDimOnAClick() {
        String out = run("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + group
            + ",\"animationType\":\"transparency\",\"transparency\":75}");
        assertTrue(out, out.startsWith("OK"));
        String timing = new String(orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "timing").item(0).getTextContent());
        NodeList targets = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "spTgt");
        assertTrue("the effect is on the group", targets.getLength() > 0
            && ((Element) targets.item(0)).getAttribute("spid").equals(Integer.toString(group)));
        NodeList vals = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "strVal");
        assertEquals("to 25% opaque", "0.25", ((Element) vals.item(0)).getAttribute("val"));
    }

    // ========== Helpers ==========

    /** The alpha values under the shape's {@code part} (spPr, ln, txBody) in {@code fill} elements. */
    private List<String> alphas(int spid, String part, String fill) {
        Element within = (Element) shape(spid).getElementsByTagNameNS("*", part).item(0);
        List<String> out = new ArrayList<>();
        NodeList fills = within.getElementsByTagNameNS("*", fill);
        for (int i = 0; i < fills.getLength(); i++) {
            Element f = (Element) fills.item(i);
            if (part.equals("spPr") && "ln".equals(((Element) f.getParentNode()).getLocalName())) continue;
            NodeList a = f.getElementsByTagNameNS("*", "alpha");
            out.add(a.getLength() == 0 ? "none" : ((Element) a.item(0)).getAttribute("val"));
        }
        return out;
    }

    private java.util.Map<String, String> tags() {
        return com.excudo.core.components.ShapeTags.read(orchestrator.getContext().get().getDocument(), 1, shape(group));
    }

    private Element shape(int spid) {
        NodeList ids = orchestrator.getContext().get().getDocument().getSlideDocument(1).getElementsByTagNameNS("*", "cNvPr");
        for (int i = 0; i < ids.getLength(); i++) {
            Element e = (Element) ids.item(i);
            if (e.getAttribute("id").equals(Integer.toString(spid))) return (Element) e.getParentNode().getParentNode();
        }
        throw new AssertionError("no SPID " + spid);
    }

    private static String dim(int spid, int opacity) {
        return "{\"type\":\"dim\",\"slideNumber\":1,\"targetSpid\":" + spid + ",\"opacity\":" + opacity + "}";
    }

    private String run(String command) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", "[" + command + "]");
        return dispatcher.dispatch("execute_commands", input.toString());
    }

    private static int spid(String result) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("spids? (\\d+)").matcher(result);
        if (!m.find()) throw new AssertionError("no spid in: " + result);
        return Integer.parseInt(m.group(1));
    }
}
