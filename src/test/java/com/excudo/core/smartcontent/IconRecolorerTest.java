package com.excudo.core.smartcontent;

import com.excudo.core.commands.mutating.slide.RecolorIconCommand;
import com.excudo.core.model.MediaElement;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.PackageIntegrityValidator;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.orchestration.OrchestrationContext;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.core.utils.XMLConstants;
import com.excudo.xml.writers.SlideXMLWriter;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Icons on a slide can be recoloured: a placed icon keeps its SVG beside its
 * PNG, and recolor-icon redraws both. Built by hand here, as enhanced-content
 * would, so the test needs no icon download.
 */
public class IconRecolorerTest {

    private static final String SVG = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\">"
        + "<path fill=\"currentColor\" d=\"M4 4h16v16H4z\"/></svg>";
    private PPTXOrchestratorImpl orchestrator;
    private OrchestrationContext ctx;
    private PPTXDocument doc;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Icons", "slideLayout7");
        ctx = orchestrator.getContext().get();
        doc = ctx.getDocument();
    }

    @Test
    public void recolouringRedrawsTheIconAndDropsTheOldImages() throws Exception {
        placeIcon(10, IconColorizer.recolor(SVG, "E6EDF3"), "icon_a");

        RecolorIconCommand command = new RecolorIconCommand(1, 10, "accent2", orchestrator);
        command.execute();

        Element blip = SvgBlip.blip(SvgBlip.picture(doc.getSlideDocument(1), 10));
        String svg = svgOf(blip);
        assertEquals("#F0883E", IconColorizer.appliedColor(svg));
        assertTrue(svg, svg.contains("fill=\"#F0883E\""));
        assertFalse("the old images are gone", doc.hasPart("ppt/media/icon_a.png") || doc.hasPart("ppt/media/icon_a.svg"));
        assertEquals(List.of(), PackageIntegrityValidator.validate(doc));

        command.undo();
        svg = svgOf(SvgBlip.blip(SvgBlip.picture(doc.getSlideDocument(1), 10)));
        assertEquals("undo restores the colour", "#E6EDF3", IconColorizer.appliedColor(svg));
        assertEquals(List.of(), PackageIntegrityValidator.validate(doc));
    }

    @Test
    public void imagesSharedWithAnotherPictureStay() throws Exception {
        placeIcon(10, IconColorizer.recolor(SVG, "E6EDF3"), "shared");
        // A second picture on the same images, as a duplicated icon has
        Element first = SvgBlip.blip(SvgBlip.picture(doc.getSlideDocument(1), 10));
        placeIconUsing(11, SvgBlip.pngRelId(first), SvgBlip.svgRelId(first));

        IconRecolorer.recolor(doc, ctx.getRelationshipManager(), 1, 10, "58A6FF");
        assertTrue("the other picture still has its images", doc.hasPart("ppt/media/shared.png"));
        String other = svgOf(SvgBlip.blip(SvgBlip.picture(doc.getSlideDocument(1), 11)));
        assertEquals("#E6EDF3", IconColorizer.appliedColor(other));
        assertEquals(List.of(), PackageIntegrityValidator.validate(doc));
    }

    @Test
    public void aPictureWithoutAnSvgSaysSo() throws Exception {
        placeIcon(10, IconColorizer.recolor(SVG, "E6EDF3"), "icon_a");
        Element blip = SvgBlip.blip(SvgBlip.picture(doc.getSlideDocument(1), 10));
        blip.removeChild(blip.getFirstChild()); // drop the extension: a plain picture
        try {
            IconRecolorer.recolor(doc, ctx.getRelationshipManager(), 1, 10, "58A6FF");
            fail("expected a refusal");
        } catch (IllegalArgumentException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("has no SVG to recolour"));
        }
    }

    // ========== Helpers ==========

    private void placeIcon(int spid, String svg, String name) throws Exception {
        String pngRel = media(name + ".png", "image/png", IconColorizer.toPng(svg, 64, 64));
        String svgRel = media(name + ".svg", "image/svg+xml", svg.getBytes(StandardCharsets.UTF_8));
        placeIconUsing(spid, pngRel, svgRel);
    }

    private void placeIconUsing(int spid, String pngRel, String svgRel) throws Exception {
        Document slide = doc.getSlideDocument(1);
        new SlideXMLWriter(slide).addPictureShape(spid, "Icon " + spid, pngRel,
            new ShapeGeometry(spid * 100_000L, 0, 914_400, 914_400));
        SvgBlip.setSvgRelId(SvgBlip.blip(SvgBlip.picture(slide, spid)), svgRel);
        doc.putSlideDocument(1, slide);
    }

    private String media(String file, String mime, byte[] data) throws Exception {
        MediaElement m = new MediaElement("ppt/media/" + file, mime, data);
        doc.putMediaPart(m);
        doc.getContentTypes().ensureMediaType(m);
        doc.markContentTypesDirty();
        return ctx.getRelationshipManager().addMediaRelationship(1, XMLConstants.RELATIONSHIP_TYPE_IMAGE, "../media/" + file);
    }

    private String svgOf(Element blip) {
        Document rels = doc.getXmlPart("ppt/slides/_rels/slide1.xml.rels");
        org.w3c.dom.NodeList list = rels.getElementsByTagNameNS("*", "Relationship");
        String rId = SvgBlip.svgRelId(blip);
        for (int i = 0; i < list.getLength(); i++) {
            Element rel = (Element) list.item(i);
            if (rId.equals(rel.getAttribute("Id"))) {
                String part = "ppt/" + rel.getAttribute("Target").replace("../", "");
                return new String(doc.getMediaPart(part).getData(), StandardCharsets.UTF_8);
            }
        }
        fail("no svg relationship " + rId);
        return null;
    }

    @Test
    public void anotherPartsRelationshipWithTheSameIdIsNotMistakenForTheIcons() throws Exception {
        placeIcon(10, IconColorizer.recolor(SVG, "E6EDF3"), "icon_a");
        String png = SvgBlip.pngRelId(SvgBlip.blip(SvgBlip.picture(doc.getSlideDocument(1), 10)));
        // Each part numbers its own relationships: slide 2's link to slide 1 gets the
        // id slide 1's image has
        orchestrator.createSlide(2, "Two", "slideLayout7");
        String link = ctx.getRelationshipManager().addMediaRelationship(2,
            "http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide", "slide1.xml");
        assertEquals(png, link);

        new com.excudo.test.utils.CheckingInvoker(orchestrator)
            .executeCommand(new RecolorIconCommand(1, 10, "accent2", orchestrator));
        assertFalse(doc.hasPart("ppt/media/icon_a.png"));
        assertEquals(List.of(), PackageIntegrityValidator.validate(doc));
    }

    // ========== Removing and adding ==========

    private com.excudo.core.commands.CommandInvoker checking() {
        return new com.excudo.test.utils.CheckingInvoker(orchestrator);
    }

    @Test
    public void removingAnIconTakesBothItsImagesAndUndoBringsThemBack() throws Exception {
        placeIcon(10, IconColorizer.recolor(SVG, "E6EDF3"), "icon_a");
        int before = relationships(1).getLength();
        var invoker = checking();
        invoker.executeCommand(new com.excudo.core.commands.mutating.slide.RemoveShapeCommand(1, 10, orchestrator));
        assertEquals(before - 2, relationships(1).getLength());
        assertFalse(doc.hasPart("ppt/media/icon_a.png") || doc.hasPart("ppt/media/icon_a.svg"));

        invoker.undo();
        assertEquals("#E6EDF3", IconColorizer.appliedColor(svgOf(SvgBlip.blip(SvgBlip.picture(doc.getSlideDocument(1), 10)))));
        assertEquals(List.of(), PackageIntegrityValidator.validate(doc));
    }

    @Test
    public void removingOneOfTwoCopiesLeavesTheOtherItsImages() throws Exception {
        placeIcon(10, IconColorizer.recolor(SVG, "E6EDF3"), "shared");
        Element first = SvgBlip.blip(SvgBlip.picture(doc.getSlideDocument(1), 10));
        placeIconUsing(11, SvgBlip.pngRelId(first), SvgBlip.svgRelId(first));
        checking().executeCommand(new com.excudo.core.commands.mutating.slide.RemoveShapeCommand(1, 10, orchestrator));
        assertEquals("#E6EDF3", IconColorizer.appliedColor(svgOf(SvgBlip.blip(SvgBlip.picture(doc.getSlideDocument(1), 11)))));
    }

    /** Ids were counted by slide number, and the slide under a number changes: two images got one id. */
    @Test
    public void aNewImageNeverTakesAnIdItsSlideAlreadyUses() throws Exception {
        placeIcon(10, IconColorizer.recolor(SVG, "E6EDF3"), "icon_a");
        placeIcon(11, IconColorizer.recolor(SVG, "E6EDF3"), "icon_b");
        // Slide 2 has fewer; then a copy in front makes slide 2 the one with the icons
        orchestrator.createSlide(2, "Two", "slideLayout7");
        ctx.getRelationshipManager().addMediaRelationship(2, XMLConstants.RELATIONSHIP_TYPE_IMAGE, "../media/icon_a.png");
        assertTrue(orchestrator.copySlide(1, 1, "Copy in front").isSuccess());
        for (int slide = 1; slide <= 3; slide++) {
            for (int i = 0; i < 6; i++) {
                ctx.getRelationshipManager().addMediaRelationship(slide, XMLConstants.RELATIONSHIP_TYPE_IMAGE,
                    "../media/icon_a.png");
            }
            java.util.Set<String> ids = new java.util.HashSet<>();
            org.w3c.dom.NodeList all = relationships(slide);
            for (int i = 0; i < all.getLength(); i++) {
                assertTrue("slide " + slide + " has two of " + ((Element) all.item(i)).getAttribute("Id"),
                    ids.add(((Element) all.item(i)).getAttribute("Id")));
            }
        }
    }

    @Test
    public void aSaveIsRefusedWhenTwoRelationshipsHaveOneId() throws Exception {
        placeIcon(10, IconColorizer.recolor(SVG, "E6EDF3"), "icon_a");
        org.w3c.dom.NodeList all = relationships(1);
        ((Element) all.item(all.getLength() - 1)).setAttribute("Id", ((Element) all.item(0)).getAttribute("Id"));
        assertTrue(PackageIntegrityValidator.validate(doc).toString().contains("two relationships with id"));
    }

    private org.w3c.dom.NodeList relationships(int slide) {
        return doc.getXmlPart("ppt/slides/_rels/slide" + slide + ".xml.rels").getElementsByTagNameNS("*", "Relationship");
    }
}
