package com.excudo.integration;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.components.ShapeTags;
import com.excudo.core.geometry.OrthogonalRouter;
import com.excudo.core.geometry.TextArea;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import com.google.gson.JsonObject;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.List;

import static org.junit.Assert.*;

/** What building the first real slides found, each kept from coming back. */
public class RealDeckFindingsTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "One", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));
    }

    /** PowerPoint won't open a file where two shapes share a tags part (the harness checks each step for it). */
    @Test
    public void copiesOfAComponentInstanceHaveTagsOfTheirOwn() {
        int instance = instance();
        int twin = spid(ok("{\"type\":\"duplicate-shape\",\"slideNumber\":1,\"targetSpid\":" + instance + "}"));
        assertEquals("a duplicate is an instance too", "tile", component(1, twin));
        ok("{\"type\":\"copy-slide\",\"sourceSlide\":1,\"targetPosition\":2}");
        assertEquals("tile", component(2, instance));
        assertEquals(4, doc().getPartNamesByPrefix("ppt/tags/").size());
        ok("{\"type\":\"delete-slide\",\"slideNumber\":2}");
        assertEquals("a deleted slide's tags go with it", 2, doc().getPartNamesByPrefix("ppt/tags/").size());
        assertEquals("tile", component(1, instance));
    }

    @Test
    public void drawStartsWhereARoutedArrowDoes() {
        int left = box("1in", "1in"), right = box("6in", "1in"), below = box("6in", "5in");
        assertEquals("right to left", "wipe(right)", drawn(right, left));
        assertEquals("left to right", "wipe(left)", drawn(left, right));
        assertEquals("bottom to top", "wipe(down)", drawn(below, right));
    }

    @Test
    public void plainTextHasTheThemesFont() {
        Element style = (Element) doc().getXmlPart("ppt/presentation.xml").getElementsByTagNameNS("*", "defaultTextStyle").item(0);
        NodeList latin = style.getElementsByTagNameNS("*", "latin");
        assertEquals("every level", 9, latin.getLength());
        assertEquals("+mn-lt", ((Element) latin.item(0)).getAttribute("typeface"));
    }

    /** PowerPoint calls a deck corrupt if a round2SameRect has adj1 and no adj2. */
    @Test
    public void aCornerRadiusWritesEveryAdjustValue() {
        ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"ROUND_SAME_SIDE_CORNER_RECTANGLE\",\"x\":\"1in\","
            + "\"y\":\"1in\",\"width\":\"1in\",\"height\":\"2in\",\"cornerRadius\":\"0.5in\"}");
        NodeList gds = doc().getXmlPart("ppt/slides/slide1.xml").getElementsByTagNameNS("*", "gd");
        assertEquals(2, gds.getLength());
        assertEquals("adj1", ((Element) gds.item(0)).getAttribute("name"));
        assertEquals("val 50000", ((Element) gds.item(0)).getAttribute("fmla"));
        assertEquals("adj2", ((Element) gds.item(1)).getAttribute("name"));
        assertEquals("val 0", ((Element) gds.item(1)).getAttribute("fmla"));
    }

    /** "fixed" at 12 pt fits a 0.7in box but not what a pill leaves of it, and PowerPoint wraps it. */
    @Test
    public void aPillHasLessRoomForTextThanItsWidth() {
        int pill = spid(ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"roundRect\",\"x\":\"1in\",\"y\":\"1in\","
            + "\"width\":\"0.7in\",\"height\":\"0.32in\",\"cornerRadius\":\"0.16in\",\"text\":\"fixed\",\"fontSize\":12,"
            + "\"fontFamily\":\"Consolas\",\"fillColor\":\"1F6FEB\"}"));
        double[] in = TextArea.insets(orchestrator.getShapeRegistry(1).getData().get().getShape(pill).getGeometry());
        assertEquals("the corner's share of each side", 0.16 * 914400 * 0.29289, in[0], 60);
        assertEquals(in[0], in[2], 1);
        String layout = dispatcher.dispatch("validate_layout", "{\"slideNumber\":1}");
        assertTrue(layout, layout.contains("TEXT_OVERFLOW") && layout.contains("It wraps"));
    }

    @Test
    public void anArrowKeepsOffAnothersRun() {
        OrthogonalRouter.Box from = OrthogonalRouter.Box.of(0, 0, 100, 60), to = OrthogonalRouter.Box.of(600, 0, 100, 60);
        double[] run = {110, 30, 590, 30};
        List<double[]> route = OrthogonalRouter.route(from, to, List.of(), 10, 40, List.of(), List.of(run));
        for (int i = 0; i + 1 < route.size(); i++) {
            double[] a = route.get(i), b = route.get(i + 1);
            if (a[1] == b[1] && Math.abs(a[0] - b[0]) > 60) {
                assertTrue("a long run stays off the other's: y=" + a[1], Math.abs(a[1] - 30) >= 9);
            }
        }
    }

    @Test
    public void aCopiedGroupKeepsItsRotation() {
        int instance = instance();
        int a = box("1in", "4in"), b = box("3in", "4in");
        int group = spid(ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + a + "," + b + "\"}"));
        ok("{\"type\":\"rotate-shape\",\"slideNumber\":1,\"targetSpid\":" + group + ",\"degrees\":25}");
        ok("{\"type\":\"rotate-shape\",\"slideNumber\":1,\"targetSpid\":" + instance + ",\"degrees\":10}");
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("script", synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")), synth.lastIndexOf(']') + 1));
        orchestrator.createSlide(2, "Two", "slideLayout7");
        String ran = dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue(ran, ran.startsWith("Ran"));
        List<Double> turned = orchestrator.getShapeRegistry(2).getData().get().getAllShapes().stream()
            .filter(s -> s.getType() == com.excudo.core.model.SlideShape.ShapeType.GROUP)
            .map(s -> s.getGeometry().getRotationDegrees()).filter(d -> d != 0).sorted().toList();
        assertEquals("the component instance's and the group's", List.of(10.0, 25.0), turned);
    }

    @Test
    public void everyNameInACSharpListIsColoured() {
        List<String> names = com.excudo.core.llm.CompoundShapeTools.CodeTokenizer
            .tokenizeLine("    [Api] = [Application, Infrastructure, Contracts, Hosting],", "csharp").stream()
            .filter(t -> "class-name".equals(t.type())).map(t -> t.text()).toList();
        assertEquals(List.of("Api", "Application", "Infrastructure", "Contracts", "Hosting"), names);
    }

    /** Frames went behind the card: steps back were counted over what's inside groups too. */
    @Test
    public void countUpFramesSitRightUnderTheNumber() {
        for (int i = 0; i < 2; i++) ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + box("8in", "1in") + "," + box("8in", "2in") + "\"}");
        int card = box("1in", "1in"), number = number("1in", "1in");
        ok("{\"type\":\"count-up\",\"slideNumber\":1,\"targetSpid\":" + number + ",\"frames\":4}");
        List<String> order = siblings(number);
        int at = order.indexOf(Integer.toString(number));
        assertEquals("the four frames come between the card and its number", order.indexOf(Integer.toString(card)), at - 5);

        // In a group that has moved, so its members' coordinates aren't the slide's
        int card2 = box("1in", "4in"), number2 = number("1in", "4in");
        int group = spid(ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + card2 + "," + number2 + "\"}"));
        ok("{\"type\":\"move-shape\",\"slideNumber\":1,\"targetSpid\":" + group + ",\"x\":\"4in\",\"y\":\"5in\"}");
        int frame = spid(ok("{\"type\":\"count-up\",\"slideNumber\":1,\"targetSpid\":" + number2 + ",\"frames\":4}"));
        var shapes = orchestrator.getShapeRegistry(1).getData().get();
        assertEquals("a frame joins the number's group", group, shapes.getParentSpid(frame));
        assertEquals(shapes.getShape(number2).getGeometry().getX(), shapes.getShape(frame).getGeometry().getX());
        assertEquals(6, siblings(number2).size());
    }

    /**
     * Resizing a shape inside a group that had been moved threw the shape far outside it, and
     * PowerPoint showed the group stretched to hold it: its slide position was written into
     * the group's own coordinates.
     */
    @Test
    public void aShapeInAMovedGroupIsResizedAndMovedInPlace() {
        int a = box("1in", "1in"), b = box("5in", "1in");
        int group = spid(ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + a + "," + b + "\"}"));
        ok("{\"type\":\"move-shape\",\"slideNumber\":1,\"targetSpid\":" + group + ",\"x\":\"3in\",\"y\":\"4in\"}");
        var before = orchestrator.getShapeRegistry(1).getData().get();
        long bx = before.getShape(b).getGeometry().getX(), by = before.getShape(b).getGeometry().getY();
        var groupBox = before.getShape(group).getGeometry();
        assertEquals("b went with its group", 7 * 914400L, bx);

        ok("{\"type\":\"resize-shape\",\"slideNumber\":1,\"targetSpid\":" + b + ",\"width\":\"0.5in\",\"height\":\"0.5in\"}");
        var after = orchestrator.getShapeRegistry(1).getData().get();
        assertEquals("still where it was", bx, after.getShape(b).getGeometry().getX());
        assertEquals(by, after.getShape(b).getGeometry().getY());
        assertEquals(457200L, after.getShape(b).getGeometry().getWidth());
        assertEquals("the group is as it was", groupBox.getWidth(), after.getShape(group).getGeometry().getWidth());
        assertEquals(groupBox.getX(), after.getShape(group).getGeometry().getX());
        assertEquals("and so is the other shape in it", 3 * 914400L, after.getShape(a).getGeometry().getX());

        ok("{\"type\":\"move-shape\",\"slideNumber\":1,\"targetSpid\":" + b + ",\"x\":\"6in\",\"y\":\"4.5in\"}");
        var moved = orchestrator.getShapeRegistry(1).getData().get().getShape(b).getGeometry();
        assertEquals("a move lands where it was sent on the slide", 6 * 914400L, moved.getX());
        assertEquals(4114800L, moved.getY());
    }

    /** Disappear set its shape visible, so a count's numbers piled up. The harness checks every effect for it too. */
    @Test
    public void exitsHideTheirShape() {
        int a = box("1in", "1in");
        for (String type : List.of("appear", "fly", "zoom", "fade", "wipe")) {
            ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + a + ",\"animationType\":\"" + type + "\",\"direction\":\"out\"}");
            NodeList sets = doc().getSlideDocument(1).getElementsByTagNameNS("*", "set");
            Element last = (Element) sets.item(sets.getLength() - 1);
            assertEquals(type, "hidden", ((Element) last.getElementsByTagNameNS("*", "strVal").item(0)).getAttribute("val"));
        }
    }

    /** Given no direction, transparency was written as an entrance, which hides its shape until it plays. */
    @Test
    public void anEmphasisEffectIsNeverAnEntrance() {
        int a = box("1in", "1in");
        for (String type : List.of("transparency", "pulse", "spin")) {
            ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + a + ",\"animationType\":\"" + type + "\"}");
        }
        NodeList nodes = doc().getSlideDocument(1).getElementsByTagNameNS("*", "cTn");
        for (int i = 0; i < nodes.getLength(); i++) {
            String c = ((Element) nodes.item(i)).getAttribute("presetClass");
            assertTrue(c, c.isEmpty() || c.equals("emph"));
        }
    }

    @Test
    public void aRotatedShapeDoesntRotateItsGroup() {
        int a = box("1in", "1in"), b = box("3in", "1in");
        ok("{\"type\":\"rotate-shape\",\"slideNumber\":1,\"targetSpid\":" + b + ",\"degrees\":90}");
        int group = spid(ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + a + "," + b + "\"}"));
        ok("{\"type\":\"define-component\",\"slideNumber\":1,\"targetSpid\":" + group + ",\"name\":\"turned\"}");
        int placed = spid(ok("{\"type\":\"place-component\",\"slideNumber\":1,\"name\":\"turned\",\"x\":\"6in\",\"y\":\"1in\"}"));
        assertEquals(0, geometry(group).getRotationDegrees(), 0);
        assertEquals(0, geometry(placed).getRotationDegrees(), 0);
        Element xfrm = (Element) shape(placed).getXmlElement().getElementsByTagNameNS("*", "xfrm").item(0);
        assertEquals("", xfrm.getAttribute("rot"));
    }

    @Test
    public void codeLinesThatFitAreNeverBroken() {
        String code = "x".repeat(90);
        String made = codeBox(code, "");
        assertEquals("none", codeWrap(made));
        assertFalse(made, made.contains("WARNING"));
        String narrow = codeBox(code, ",\"width\":\"2in\"");
        assertEquals("one asked for narrower still wraps", "square", codeWrap(narrow));
        assertTrue(narrow, narrow.contains("The longest line needs"));
    }

    @Test
    public void textIsThereWhenItStartsWithSpaces() {
        int a = box("1in", "1in");
        ok("{\"type\":\"set-text\",\"slideNumber\":1,\"targetSpid\":" + a + ",\"paragraphs\":[{\"runs\":[{\"text\":\"    \"},{\"text\":\"indented\"}]}]}");
        assertTrue(shape(a).hasText());
        assertTrue(shape(a).getTextContent(), shape(a).getTextContent().contains("indented"));
    }

    @Test
    public void setTextKeepsWrapAndAlignment() {
        int a = box("1in", "1in");
        ok("{\"type\":\"set-body-props\",\"slideNumber\":1,\"targetSpid\":" + a + ",\"anchor\":\"b\",\"wrap\":\"none\"}");
        ok("{\"type\":\"set-text\",\"slideNumber\":1,\"targetSpid\":" + a + ",\"paragraphs\":[{\"runs\":[{\"text\":\"new\"}]}]}");
        Element body = (Element) shape(a).getXmlElement().getElementsByTagNameNS("*", "bodyPr").item(0);
        assertEquals("none", body.getAttribute("wrap"));
        assertEquals("b", body.getAttribute("anchor"));
    }

    /** The lines from the slides where a type or a newer keyword came out white. */
    @Test
    public void csharpTypesAndNewerKeywordsAreColoured() {
        String line = "public readonly record struct BillId(long Value) : IEntityId, IComparable<BillId>";
        assertEquals(List.of("BillId", "IEntityId", "IComparable", "BillId"), csharp(line, "class-name"));
        assertEquals(List.of("public", "readonly", "record", "struct", "long"), csharp(line, "keyword"));
        line = "public required Coded<ChamberCode>? Chamber { get; init; }";
        assertEquals(List.of("Coded", "ChamberCode"), csharp(line, "class-name"));
        assertEquals(List.of("public", "required", "get", "init"), csharp(line, "keyword"));
        assertEquals(List.of("IReadOnlyDictionary"),
            csharp("private static readonly IReadOnlyDictionary<string, string[]>", "class-name"));
        assertEquals(List.of("PagedResponse", "User"), csharp("_api.SendAsync<PagedResponse<User>>(x);", "class-name"));
        assertEquals("a property before 'is' isn't a type", List.of(), csharp("r.Referenced.DeclaringType is not null", "class-name"));
        assertEquals("nor are these names keywords there", List.of("var"), csharp("var record = init + file;", "keyword"));
    }

    /** A type a member is asked of stayed white: Math.Max, BillType.Recurring. */
    @Test
    public void csharpTypesBeforeAMemberAreColoured() {
        assertEquals(List.of("Math"), csharp("var top = Math.Max(a, b);", "class-name"));
        assertEquals(List.of("BillType"), csharp("if (bill.Type == BillType.Recurring) return;", "class-name"));
        assertEquals("only the type: Now is a member", List.of("DateTime"),
            csharp("var due = DateTime.Now.AddDays(30);", "class-name"));
        assertEquals("a variable isn't one", List.of(), csharp("var n = bill.Lines.Count;", "class-name"));
        assertEquals("nor a member of this", List.of(), csharp("return this.Total.Value;", "class-name"));
        assertEquals("the method keeps its own colour", List.of("Max"), csharp("Math.Max(a, b);", "function"));
    }

    private static List<String> csharp(String line, String type) {
        return com.excudo.core.llm.CompoundShapeTools.CodeTokenizer.tokenizeLine(line, "csharp").stream()
            .filter(t -> type.equals(t.type())).map(t -> t.text()).toList();
    }

    @Test
    public void visualBasicIsColoured() {
        List<String> tokens = com.excudo.core.llm.CompoundShapeTools.CodeTokenizer
            .tokenizeLine("Dim x As New Dictionary(Of String, Bill) ' it's \"new\"", "vb").stream()
            .filter(t -> t.type() != null && !t.type().equals("punctuation") && !t.type().equals("types"))
            .map(t -> t.type() + ":" + t.text()).toList();
        assertEquals(List.of("keyword:Dim", "keyword:As", "keyword:New", "class-name:Dictionary", "keyword:Of",
            "keyword:String", "class-name:Bill", "comment:' it's \"new\""), tokens);
        assertTrue(dispatcher.dispatch("create_code_box", "{\"slideNumber\":1,\"code\":\"a = 1\",\"language\":\"cobol\"}")
            .contains("no colouring for 'cobol'"));
        assertFalse(dispatcher.dispatch("create_code_box", "{\"slideNumber\":1,\"code\":\"a = 1\",\"language\":\"text\"}")
            .contains("WARNING"));
    }

    @Test
    public void aComponentParameterColoursAConnector() {
        int a = box("1in", "1in");
        int line = spid(ok("{\"type\":\"add-connector\",\"slideNumber\":1,\"connectorType\":\"line\",\"x1\":\"1in\",\"y1\":\"3in\",\"x2\":\"3in\",\"y2\":\"3in\",\"lineColor\":\"8B949E\"}"));
        int group = spid(ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + a + "," + line + "\"}"));
        ok("{\"type\":\"define-component\",\"slideNumber\":1,\"targetSpid\":" + group + ",\"name\":\"wire\",\"params\":\"{\\\"hue\\\":\\\"" + line + ".line\\\"}\"}");
        for (String hue : List.of("F0883E", "accent2")) {
            int placed = spid(ok("{\"type\":\"place-component\",\"slideNumber\":1,\"name\":\"wire\",\"values\":\"{\\\"hue\\\":\\\"" + hue + "\\\"}\"}"));
            Element cxn = (Element) shape(placed).getXmlElement().getElementsByTagNameNS("*", "cxnSp").item(0);
            Element ln = (Element) cxn.getElementsByTagNameNS("*", "ln").item(0);
            Element color = (Element) ((Element) ln.getElementsByTagNameNS("*", "solidFill").item(0)).getElementsByTagNameNS("*", "*").item(0);
            assertEquals(hue, color.getAttribute("val"));
        }
    }

    /** set-style rewrote the outline: a new colour took off the arrowhead, width and dash. */
    @Test
    public void setStyleChangesOnlyWhatItsGiven() {
        int line = spid(ok("{\"type\":\"add-connector\",\"slideNumber\":1,\"connectorType\":\"line\",\"x1\":\"1in\",\"y1\":\"3in\",\"x2\":\"3in\",\"y2\":\"3in\",\"lineColor\":\"8B949E\",\"lineWidth\":\"3pt\",\"lineDash\":\"dash\",\"headEnd\":\"oval\",\"tailEnd\":\"triangle\"}"));
        Element ln = part(line, "ln");
        ((Element) ln.getElementsByTagNameNS("*", "tailEnd").item(0)).setAttribute("w", "lg"); // as PowerPoint can, Excudo can't
        style(line, "\"lineColor\":\"58A6FF\"");
        ln = part(line, "ln");
        assertEquals("58A6FF", ((Element) ln.getElementsByTagNameNS("*", "srgbClr").item(0)).getAttribute("val"));
        assertEquals("38100", ln.getAttribute("w"));
        assertEquals("dash", ((Element) ln.getElementsByTagNameNS("*", "prstDash").item(0)).getAttribute("val"));
        assertEquals("oval", ((Element) ln.getElementsByTagNameNS("*", "headEnd").item(0)).getAttribute("type"));
        style(line, "\"lineColor\":\"3FB950\",\"lineWidth\":\"2pt\",\"headEnd\":\"none\"");
        ln = part(line, "ln");
        assertEquals("25400", ln.getAttribute("w"));
        assertEquals(0, ln.getElementsByTagNameNS("*", "headEnd").getLength());
        Element tail = (Element) ln.getElementsByTagNameNS("*", "tailEnd").item(0);
        assertEquals("triangle", tail.getAttribute("type"));
        assertEquals("lg", tail.getAttribute("w"));
    }

    @Test
    public void setStyleKeepsOpacityAndTheThemesStyle() {
        int a = spid(ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"rect\",\"x\":\"1in\",\"y\":\"1in\",\"width\":\"1in\",\"height\":\"1in\",\"text\":\"hi\"}"));
        assertNotNull("as PowerPoint makes them", part(a, "style"));
        style(a, "\"fillAlpha\":40");
        assertEquals("the theme's colour, see-through", ((Element) part(a, "fillRef").getFirstChild()).getAttribute("val"), ((Element) part(a, "solidFill").getFirstChild()).getAttribute("val"));
        style(a, "\"fillColor\":\"FF0000\"");
        Element color = (Element) part(a, "solidFill").getFirstChild();
        assertEquals("FF0000", color.getAttribute("val"));
        assertEquals("40000", ((Element) color.getFirstChild()).getAttribute("val"));
        assertNotNull("its outline and text colour come from there", part(a, "style"));
        assertNull("no outline of its own was asked for", part(a, "ln"));

        // and a script of the slide makes the same shape
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("script", synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")), synth.lastIndexOf(']') + 1));
        orchestrator.createSlide(2, "Two", "slideLayout7");
        dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue("the copy keeps its theme style", orchestrator.getShapeRegistry(2).getData().get().getAllShapes().stream()
            .anyMatch(s -> s.getXmlElement().getElementsByTagNameNS("*", "fontRef").getLength() == 1));

        JsonObject none = new JsonObject();
        none.addProperty("commands", "[{\"type\":\"set-style\",\"slideNumber\":1,\"targetSpid\":" + a + "}]");
        assertTrue(dispatcher.dispatch("execute_commands", none.toString()).contains("Nothing to set"));
    }

    private void style(int spid, String what) {
        ok("{\"type\":\"set-style\",\"slideNumber\":1,\"targetSpid\":" + spid + "," + what + "}");
    }

    /** The first element of that name in the shape, or null. */
    private Element part(int spid, String name) {
        return (Element) shape(spid).getXmlElement().getElementsByTagNameNS("*", name).item(0);
    }

    /**
     * After-previous effects all started on the click. Each chain here was made
     * in PowerPoint too, and the times are the ones it wrote.
     */
    @Test
    public void anAfterPreviousEffectStartsWhenTheOneBeforeEnds() {
        int[] s = new int[5];
        for (int i = 0; i < 5; i++) s[i] = spid(ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"rect\",\"x\":\"" + (1 + 2 * i)
            + "in\",\"y\":\"1in\",\"width\":\"1in\",\"height\":\"1in\",\"text\":\"one two three\"}"));
        fade(s[0], "on-click", 500, ",\"delayMs\":300"); fade(s[1], "after-previous", 500, ",\"delayMs\":250"); fade(s[2], "after-previous", 500, "");
        assertEquals("delays count", "0:c 800:a 1550:a", click(1));
        fade(s[0], "on-click", 500, ",\"repeat\":\"3\""); fade(s[1], "after-previous", 500, "");
        assertEquals("so do repeats", "0:c 1500:a", click(2));
        fade(s[0], "on-click", 2000, ""); fade(s[1], "with-previous", 400, ""); fade(s[2], "after-previous", 500, "");
        fade(s[3], "with-previous", 200, ",\"delayMs\":100"); fade(s[4], "after-previous", 500, "");
        assertEquals("with-previous shares the block it starts with; the longest counts", "0:cw 2000:aw 2500:a", click(3));
        fade(s[0], "on-click", 500, ",\"textBy\":\"letter\""); fade(s[1], "after-previous", 500, "");
        assertEquals("eleven letters, 50 ms apart", "0:c 1000:a", click(4));
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + s[0] + ",\"animationType\":\"appear\",\"direction\":\"out\",\"delayMs\":400}");
        fade(s[1], "after-previous", 500, "");
        assertEquals("an instant effect takes no time", "0:c 400:a", click(5));
    }

    @Test
    public void timesFollowWhenAnEffectChangesOrGoes() {
        int[] s = {box("1in", "1in"), box("3in", "1in"), box("5in", "1in"), box("7in", "1in")};
        fade(s[0], "on-click", 500, ""); fade(s[1], "after-previous", 700, ""); fade(s[2], "with-previous", 300, ""); fade(s[3], "after-previous", 500, "");
        assertEquals("0:c 500:aw 1200:a", click(1));
        List<Integer> ids = effects();
        ok("{\"type\":\"update-animation\",\"slideNumber\":1,\"timingNodeId\":" + ids.get(0) + ",\"property\":\"duration\",\"value\":\"900\"}");
        assertEquals("0:c 900:aw 1600:a", click(1));
        // The harness undoes this too, and wants the sequence back as it was
        ok("{\"type\":\"remove-animation\",\"slideNumber\":1,\"timingNodeId\":" + ids.get(1) + "}");
        assertEquals("what was with it is now with the one before", "0:cw 900:a", click(1));
    }

    /** withAnimationId made every effect with-previous, so one meant to follow had to be given a delay by hand. */
    @Test
    public void anEffectPlacedWithAnotherCanStartAfterIt() {
        int[] s = {box("1in", "1in"), box("3in", "1in"), box("5in", "1in")};
        fade(s[0], "on-click", 500, ""); fade(s[1], "after-previous", 700, "");
        int first = effects().get(0);
        fade(s[2], "after-previous", 300, ",\"withAnimationId\":" + first);
        assertEquals("after the first, before what followed it", "0:c 500:a 800:a", click(1));
        assertEquals("placed right after the one named", s[2], targets().get(1).intValue());
        fade(s[2], "on-click", 300, ",\"withAnimationId\":" + first);
        assertEquals("without after-previous it plays with it, as before", "0:cw 500:a 800:a", click(1));
    }

    /**
     * Several effects each placed after the same one go right after it, so the last sent comes
     * first; and add-animation gave no id for a new effect, so there was no way to say "after the
     * one I just added". Motions sent in order landed in the wrong groups.
     */
    @Test
    public void aChainOfEffectsGoesInOneBatchInTheOrderSent() {
        int[] s = {box("1in", "1in"), box("3in", "1in"), box("5in", "1in"), box("7in", "1in"), box("9in", "1in")};
        fade(s[0], "on-click", 500, ""); fade(s[1], "after-previous", 500, "");
        int first = effects().get(0);
        String add = "{\"type\":\"add-animation\",\"slideNumber\":1,\"animationType\":\"fade\",\"durationMs\":300,"
            + "\"animationGroup\":\"after-previous\",";
        com.google.gson.JsonObject input = new com.google.gson.JsonObject();
        input.addProperty("commands", "[" + add + "\"targetSpid\":" + s[2] + ",\"withAnimationId\":" + first + "},"
            + add + "\"targetSpid\":" + s[3] + ",\"withAnimationId\":-1},"
            + add + "\"targetSpid\":" + s[4] + ",\"withAnimationId\":-1}]");
        String out = dispatcher.dispatch("execute_commands", input.toString());
        assertTrue(out, out.startsWith("OK: 3"));
        assertEquals("in the order sent, between the first and what followed it",
            List.of(s[0], s[2], s[3], s[4], s[1]), targets());
        assertEquals("0:c 500:a 800:a 1100:a 1400:a", click(1));
        List<Integer> ids = effects();
        for (int i = 1; i <= 3; i++) {
            assertTrue("the result gives each new effect's id: " + out,
                out.contains("created #" + i + " add-animation: animation id " + ids.get(i)));
        }
        assertTrue(namingTheLastFailsWithNone("{\"type\":\"add-animation\",\"slideNumber\":2,\"targetSpid\":2,\"animationType\":\"fade\",\"withAnimationId\":-1}"));
    }

    private boolean namingTheLastFailsWithNone(String command) {
        orchestrator.createSlide(2, "Two", "slideLayout2");
        com.google.gson.JsonObject input = new com.google.gson.JsonObject();
        input.addProperty("commands", "[" + command + "]");
        String out = dispatcher.dispatch("execute_commands", input.toString());
        return !out.startsWith("OK") && out.contains("has none yet");
    }

    /**
     * A failed batch is undone newest first. Undoing a shape's removal swapped in a new timing
     * element, and undoing an effect's removal then put the old one back beside it: every effect
     * twice, ids repeated, removed effects back. Each command's own undo passed; only the two in
     * a row broke.
     */
    @Test
    public void aFailedBatchLeavesTheAnimationsAsTheyWere() {
        int[] s = {box("1in", "1in"), box("3in", "1in"), box("5in", "1in"), box("7in", "1in")};
        fade(s[0], "on-click", 500, ""); fade(s[1], "after-previous", 500, ""); fade(s[2], "on-click", 500, "");
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + s[3] + ",\"animationType\":\"travel\",\"toSpid\":" + s[0] + "}");
        List<Integer> ids = effects();
        String before = com.excudo.core.utils.Dom.toXml(doc().getXmlPart("ppt/slides/slide1.xml"));

        String[] batches = {
            // the one that broke: an effect removed, then a shape removed, then a failure
            "{\"type\":\"pulse-glow\",\"slideNumber\":1,\"targetSpid\":" + s[0] + ",\"color\":\"58A6FF\"},"
                + "{\"type\":\"remove-animation\",\"slideNumber\":1,\"timingNodeId\":" + ids.get(2) + "},"
                + "{\"type\":\"remove-shape\",\"slideNumber\":1,\"targetSpid\":" + s[1] + "},",
            // every kind of timing change in one go, with a move put in ahead of another
            "{\"type\":\"update-animation\",\"slideNumber\":1,\"timingNodeId\":" + ids.get(0) + ",\"property\":\"duration\",\"value\":\"900\"},"
                + "{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + s[3] + ",\"animationType\":\"travel\",\"toSpid\":" + s[2]
                + ",\"beforeAnimationId\":" + ids.get(3) + "},"
                + "{\"type\":\"remove-animation\",\"slideNumber\":1,\"timingNodeId\":" + ids.get(1) + "},"
                + "{\"type\":\"remove-shape\",\"slideNumber\":1,\"targetSpid\":" + s[2] + "},"
                + "{\"type\":\"remove-animation\",\"slideNumber\":1,\"timingNodeId\":" + ids.get(0) + "},",
        };
        for (String batch : batches) {
            com.google.gson.JsonObject input = new com.google.gson.JsonObject();
            input.addProperty("commands", "[" + batch
                + "{\"type\":\"move-shape\",\"slideNumber\":1,\"targetSpid\":999,\"x\":\"1in\",\"y\":\"1in\"}]");
            String out = dispatcher.dispatch("execute_commands", input.toString());
            assertTrue(out, out.startsWith("FAILED") && out.contains("Nothing was applied"));
            assertEquals("the slide is as it was", before, com.excudo.core.utils.Dom.toXml(doc().getXmlPart("ppt/slides/slide1.xml")));
            assertEquals(List.of(), com.excudo.core.model.PackageIntegrityValidator.validate(doc()));
        }
    }

    /** A save refused for what PowerPoint would repair said "Problems:" and then nothing: only the first line was kept. */
    @Test
    public void aRefusedSaveSaysWhatIsWrong() throws Exception {
        fade(box("1in", "1in"), "on-click", 500, "");
        org.w3c.dom.Document slide = doc().getXmlPart("ppt/slides/slide1.xml");
        Element timing = (Element) slide.getElementsByTagNameNS("*", "timing").item(0);
        // the damage the rollback did: a second copy of the timing
        timing.getParentNode().insertBefore(timing.cloneNode(true), timing);
        try {
            doc().save(new java.io.ByteArrayOutputStream());
            fail("a slide with two timings must not be saved");
        } catch (java.io.IOException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("Problems:\n  - "));
        }

        // and a failure that says more than one line reaches the agent whole
        com.excudo.core.commands.CommandClassRegistry.registerCommandClass(FailsInLinesCommand.class);
        com.google.gson.JsonObject input = new com.google.gson.JsonObject();
        input.addProperty("commands", "[{\"type\":\"fails-in-lines\"}]");
        String said = dispatcher.dispatch("execute_commands", input.toString());
        assertTrue(said, said.startsWith("FAILED") && said.contains("Problems:"));
        assertTrue("with the lines under it: " + said, said.contains("\n  - the first") && said.contains("\n  - the second"));
        assertTrue("and still what to do next: " + said, said.contains("Nothing was applied"));
    }

    /** Fails the way a refused save does: a heading, then a line for each reason. */
    public static final class FailsInLinesCommand extends com.excudo.core.commands.AbstractCommand {
        public static final com.excudo.core.parsing.CommandSchema SCHEMA = com.excudo.core.parsing.CommandSchema.builder()
            .description("test stub").llmEnabled(true).llmDescription("test stub").build();

        public static com.excudo.core.commands.Command fromParameters(com.excudo.core.parsing.CommandParameters p,
                                                                      com.excudo.core.commands.CommandContext ctx) {
            return new FailsInLinesCommand();
        }

        @Override protected Undo apply() { throw new IllegalStateException("Refused. Problems:\n  - the first\n  - the second"); }
        @Override public String getDescription() { return "fail in lines"; }
    }

    /**
     * PowerPoint's Transparency given a duration is see-through for that long and then solid
     * again: update-animation's duration on one made a dim that undid itself. A time on a
     * transparency is now how long it takes to dim, and it stays. (add-animation dropped
     * durationMs for it without a word.) Checked in PowerPoint by video: the ease plays and
     * holds, and with no start value it goes on from a dim the shape already has.
     */
    @Test
    public void aTransparencyGivenATimeEasesThereAndStays() {
        int[] s = {box("1in", "1in"), box("3in", "1in"), box("5in", "1in")};
        String dim = "{\"type\":\"add-animation\",\"slideNumber\":1,\"animationType\":\"transparency\",\"transparency\":75,\"targetSpid\":";
        ok(dim + s[0] + "}");
        ok(dim + s[1] + ",\"durationMs\":800,\"animationGroup\":\"with-previous\"}");
        ok(dim + s[2] + ",\"animationGroup\":\"with-previous\"}");
        List<Integer> ids = effects();

        Element atOnce = effect(ids.get(0)), eased = effect(ids.get(1));
        assertEquals("PowerPoint's own, when no time is asked for", 1, atOnce.getElementsByTagNameNS("*", "set").getLength());
        assertFalse(atOnce.hasAttribute("fill"));
        assertEquals(0, eased.getElementsByTagNameNS("*", "set").getLength());
        Element anim = (Element) eased.getElementsByTagNameNS("*", "anim").item(0);
        assertEquals("0.25", anim.getAttribute("to"));
        assertEquals("no start value: it goes on from where the shape is", 0, anim.getElementsByTagNameNS("*", "tav").getLength());
        Element inner = (Element) anim.getElementsByTagNameNS("*", "cTn").item(0);
        assertEquals("800", inner.getAttribute("dur"));
        assertEquals("hold", inner.getAttribute("fill"));
        assertEquals("held when its time is up, or the shape is solid again", "hold", eased.getAttribute("fill"));

        // A time given afterwards makes the same thing
        ok("{\"type\":\"update-animation\",\"slideNumber\":1,\"timingNodeId\":" + ids.get(2) + ",\"property\":\"duration\",\"value\":\"800\"}");
        assertEquals(shapeOf(eased), shapeOf(effect(ids.get(2))));
        ok("{\"type\":\"update-animation\",\"slideNumber\":1,\"timingNodeId\":" + ids.get(2) + ",\"property\":\"transparency\",\"value\":\"50\"}");
        assertEquals("0.50", ((Element) effect(ids.get(2)).getElementsByTagNameNS("*", "anim").item(0)).getAttribute("to"));

        JsonObject input = new JsonObject();
        input.addProperty("slideNumber", 1);
        String listed = dispatcher.dispatch("get_slide_animations", input.toString());
        assertTrue(listed, listed.contains("TRANSPARENCY | on-click | at once, and stays | transparency 75%"));
        assertTrue(listed, listed.contains("TRANSPARENCY | with-previous | 800ms | transparency 75%"));
        assertTrue(listed, listed.contains("TRANSPARENCY | with-previous | 800ms | transparency 50%"));

        // and a render after the click shows all three dimmed
        org.w3c.dom.Document slide = doc().getXmlPart("ppt/slides/slide1.xml");
        org.w3c.dom.Document then = doc().workingCopy(slide);
        com.excudo.core.introspection.SlideTimeline.of(slide).applyTo(then, 1, com.excudo.core.model.SlideSize.of(doc()));
        List<String> alphas = new java.util.ArrayList<>();
        NodeList found = then.getElementsByTagNameNS("*", "alpha");
        for (int i = 0; i < found.getLength(); i++) alphas.add(((Element) found.item(i)).getAttribute("val"));
        assertEquals(List.of("25000", "25000", "50000"), alphas);
    }

    private Element effect(int id) {
        NodeList nodes = mainSequence().getElementsByTagNameNS("*", "cTn");
        for (int i = 0; i < nodes.getLength(); i++) {
            if (((Element) nodes.item(i)).getAttribute("id").equals(String.valueOf(id))) return (Element) nodes.item(i);
        }
        throw new AssertionError("no effect " + id);
    }

    /** An effect's XML with the ids and the shape it's on taken out, to compare two. */
    private static String shapeOf(Element effect) {
        return com.excudo.core.utils.Dom.toXml(effect).replaceAll(" (id|spid|grpId)=\"\\d+\"", "");
    }

    private List<Integer> targets() {
        List<Integer> out = new java.util.ArrayList<>();
        NodeList cTns = doc().getXmlPart("ppt/slides/slide1.xml").getElementsByTagNameNS("*", "cTn");
        for (int i = 0; i < cTns.getLength(); i++) {
            Element c = (Element) cTns.item(i);
            if (!c.hasAttribute("presetClass")) continue;
            out.add(Integer.parseInt(((Element) c.getElementsByTagNameNS("*", "spTgt").item(0)).getAttribute("spid")));
        }
        return out;
    }

    /**
     * font-color-change was written as preset 19, which also sets the shape's fill to that colour
     * and turns it on: text brightened to near-white filled its whole text box near-white.
     * PowerPoint's Font Color is preset 3, one change of the text's colour.
     */
    @Test
    public void aFontColourChangeLeavesTheFillAlone() {
        int label = box("1in", "1in");
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + label
            + ",\"animationType\":\"font-color-change\",\"color\":\"E6EDF3\"}");
        Element timing = (Element) doc().getXmlPart("ppt/slides/slide1.xml").getElementsByTagNameNS("*", "timing").item(0);
        Element effect = null;
        NodeList cTns = timing.getElementsByTagNameNS("*", "cTn");
        for (int i = 0; i < cTns.getLength(); i++) {
            if (((Element) cTns.item(i)).hasAttribute("presetClass")) effect = (Element) cTns.item(i);
        }
        assertEquals("PowerPoint's Font Color", "3", effect.getAttribute("presetID"));
        assertEquals("2", effect.getAttribute("presetSubtype"));
        assertEquals("emph", effect.getAttribute("presetClass"));
        assertEquals("hold", effect.getAttribute("fill"));
        NodeList changes = effect.getElementsByTagNameNS("*", "animClr");
        assertEquals("one change", 1, changes.getLength());
        Element change = (Element) changes.item(0);
        assertEquals("style.color", change.getElementsByTagNameNS("*", "attrName").item(0).getTextContent());
        assertEquals("childStyle", ((Element) change.getElementsByTagNameNS("*", "cBhvr").item(0)).getAttribute("override"));
        assertEquals("E6EDF3", ((Element) change.getElementsByTagNameNS("*", "srgbClr").item(0)).getAttribute("val"));
        assertEquals("nothing is set on the fill", 0, effect.getElementsByTagNameNS("*", "set").getLength());

        String listed = dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":1}");
        assertTrue("and it reads back as what it is: " + listed, listed.contains("FONT_COLOR_CHANGE") && listed.contains("E6EDF3"));
    }

    private void fade(int spid, String trigger, int ms, String more) {
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + spid + ",\"animationType\":\"fade\",\"trigger\":\"" + trigger
            + "\",\"durationMs\":" + ms + more + "}");
    }

    private static List<Element> kids(Element parent, String name) {
        List<Element> out = new java.util.ArrayList<>();
        for (org.w3c.dom.Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && name.equals(e.getLocalName())) out.add(e);
        }
        return out;
    }

    /** The blocks inside a timing par. */
    private static List<Element> blocks(Element par) {
        return kids(kids(kids(par, "cTn").get(0), "childTnLst").get(0), "par");
    }

    private Element mainSequence() {
        return (Element) doc().getSlideDocument(1).getElementsByTagNameNS("*", "seq").item(0);
    }

    /** A click's blocks: when each starts, and its effects (click, with, after) by first letter. */
    private String click(int number) {
        StringBuilder out = new StringBuilder();
        for (Element block : blocks(blocks(mainSequence()).get(number - 1))) {
            Element cond = (Element) block.getElementsByTagNameNS("*", "cond").item(0);
            out.append(out.isEmpty() ? "" : " ").append(cond.getAttribute("delay")).append(':');
            for (Element effect : blocks(block)) out.append(kids(effect, "cTn").get(0).getAttribute("nodeType").charAt(0));
        }
        return out.toString();
    }

    private List<Integer> effects() {
        List<Integer> out = new java.util.ArrayList<>();
        NodeList nodes = mainSequence().getElementsByTagNameNS("*", "cTn");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element e = (Element) nodes.item(i);
            if (e.hasAttribute("presetClass")) out.add(Integer.parseInt(e.getAttribute("id")));
        }
        return out;
    }

    // ========== Helpers ==========

    private com.excudo.core.model.SlideShape shape(int spid) {
        return orchestrator.getShapeRegistry(1).getData().get().getShape(spid);
    }

    private com.excudo.core.model.ShapeGeometry geometry(int spid) {
        return shape(spid).getGeometry();
    }

    private int number(String x, String y) {
        return spid(ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"rect\",\"x\":\"" + x + "\",\"y\":\"" + y
            + "\",\"width\":\"1.5in\",\"height\":\"0.6in\",\"fillColor\":\"none\",\"text\":\"687\"}"));
    }

    /** Ids of the shapes beside this one, back to front, itself included. */
    private List<String> siblings(int spid) {
        List<String> out = new java.util.ArrayList<>();
        for (org.w3c.dom.Node n = shape(spid).getXmlElement().getParentNode().getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && List.of("sp", "grpSp", "cxnSp", "pic").contains(e.getLocalName())) {
                out.add(((Element) e.getElementsByTagNameNS("*", "cNvPr").item(0)).getAttribute("id"));
            }
        }
        return out;
    }

    private String codeBox(String code, String more) {
        String out = dispatcher.dispatch("create_code_box", "{\"slideNumber\":1,\"code\":\"" + code + "\"" + more + "}");
        assertTrue(out, out.startsWith("Created"));
        return out;
    }

    private String codeWrap(String made) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("group SPID (\\d+)").matcher(made);
        assertTrue(made, m.find());
        NodeList bodies = shape(Integer.parseInt(m.group(1))).getXmlElement().getElementsByTagNameNS("*", "bodyPr");
        return ((Element) bodies.item(bodies.getLength() - 1)).getAttribute("wrap");
    }


    private int instance() {
        int a = box("1in", "1in"), b = box("1.1in", "1.1in");
        int g = spid(ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + a + "," + b + "\"}"));
        ok("{\"type\":\"define-component\",\"slideNumber\":1,\"targetSpid\":" + g + ",\"name\":\"tile\"}");
        return spid(ok("{\"type\":\"place-component\",\"slideNumber\":1,\"name\":\"tile\",\"x\":\"5in\",\"y\":\"1in\"}"));
    }

    private String component(int slide, int spid) {
        return ShapeTags.read(doc(), slide, orchestrator.getShapeRegistry(slide).getData().get().getShape(spid).getXmlElement())
            .get("EXCUDO.COMPONENT");
    }

    /** The filter draw gives a routed arrow from one box to the other. */
    private String drawn(int from, int to) {
        int arrow = spid(ok("{\"type\":\"add-connector\",\"slideNumber\":1,\"connectorType\":\"routed\",\"fromSpid\":" + from
            + ",\"toSpid\":" + to + ",\"tailEnd\":\"triangle\"}"));
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + arrow + ",\"animationType\":\"draw\"}");
        NodeList effects = doc().getSlideDocument(1).getElementsByTagNameNS("*", "animEffect");
        return ((Element) effects.item(effects.getLength() - 1)).getAttribute("filter");
    }

    private int box(String x, String y) {
        return spid(ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"rect\",\"x\":\"" + x + "\",\"y\":\"" + y
            + "\",\"width\":\"1.5in\",\"height\":\"0.6in\",\"fillColor\":\"1F6FEB\"}"));
    }

    private PPTXDocument doc() {
        return orchestrator.getContext().get().getDocument();
    }

    private String ok(String command) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", "[" + command + "]");
        String out = dispatcher.dispatch("execute_commands", input.toString());
        assertTrue(out, out.startsWith("OK"));
        return out;
    }

    private static int spid(String result) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("spids? (\\d+)").matcher(result);
        if (!m.find()) throw new AssertionError("no spid in: " + result);
        return Integer.parseInt(m.group(1));
    }
}
