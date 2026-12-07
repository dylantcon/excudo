package com.excudo.core.smartcontent;

import com.excudo.core.introspection.TextRunInspector;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.Assert.*;

/**
 * Icons are recoloured before they're rasterised: black and currentColor
 * icons disappeared on a dark theme, and there was no way to colour them.
 */
public class IconColorizerTest {

    @Test
    public void currentColorAndBlackTakeTheColour() {
        String svg = "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\">"
            + "<path fill=\"currentColor\" d=\"M1 1\"/><path fill=\"#000\" d=\"M2 2\"/>"
            + "<path style=\"fill:black;opacity:1\" d=\"M3 3\"/><path stroke=\"#000000\" d=\"M4 4\"/></svg>";
        String out = IconColorizer.recolor(svg, "e6edf3");
        assertFalse(out, out.contains("currentColor"));
        assertFalse(out, out.contains("#000\""));
        assertTrue(out, out.contains("fill=\"#E6EDF3\" d=\"M1 1\""));
        assertTrue(out, out.contains("fill=\"#E6EDF3\" d=\"M2 2\""));
        assertTrue(out, out.contains("fill:#E6EDF3;opacity:1"));
        assertTrue(out, out.contains("stroke=\"#E6EDF3\""));
    }

    @Test
    public void unfilledShapesInheritTheColourFromTheRoot() {
        String out = IconColorizer.recolor("<svg viewBox=\"0 0 24 24\"><path d=\"M1 1\"/></svg>", "58A6FF");
        assertTrue(out, out.startsWith("<svg viewBox=\"0 0 24 24\" fill=\"#58A6FF\" data-excudo-color=\"#58A6FF\">"));
    }

    @Test
    public void aRecolouredIconCanBeRecolouredAgain() {
        String blue = IconColorizer.recolor("<svg><path fill=\"currentColor\" d=\"M1 1\"/></svg>", "58A6FF");
        assertEquals("#58A6FF", IconColorizer.appliedColor(blue));
        String green = IconColorizer.recolor(blue, "3FB950");
        assertEquals("#3FB950", IconColorizer.appliedColor(green));
        assertFalse(green, green.contains("58A6FF"));
        assertTrue(green, green.contains("<path fill=\"#3FB950\""));
    }

    @Test
    public void outlineIconsAndBrandColoursAreLeftAlone() {
        String outline = "<svg fill=\"none\" stroke=\"currentColor\"><path d=\"M1 1\"/></svg>";
        String out = IconColorizer.recolor(outline, "58A6FF");
        assertTrue("root fill=none kept: " + out, out.contains("fill=\"none\""));
        assertTrue(out, out.contains("stroke=\"#58A6FF\""));

        String logo = "<svg><path fill=\"#F05032\" d=\"M1 1\"/></svg>";
        assertTrue(IconColorizer.recolor(logo, "58A6FF").contains("fill=\"#F05032\""));
    }

    @Test
    public void eachColourGetsItsOwnCachedCopy() throws Exception {
        Path dir = Files.createTempDirectory("icons");
        Path svg = dir.resolve("lock.svg");
        Files.writeString(svg, "<svg><path fill=\"currentColor\" d=\"M1 1\"/></svg>");
        Path light = IconColorizer.recoloredCopy(svg, "E6EDF3");
        Path blue = IconColorizer.recoloredCopy(svg, "#58a6ff");
        assertEquals("lock.E6EDF3.svg", light.getFileName().toString());
        assertEquals("lock.58A6FF.svg", blue.getFileName().toString());
        assertTrue(Files.readString(blue).contains("#58A6FF"));
        assertTrue("the original is untouched", Files.readString(svg).contains("currentColor"));
    }

    @Test
    public void themeColourNamesResolveAgainstTheDeck() throws Exception {
        PPTXOrchestratorImpl o = new PPTXOrchestratorImpl();
        o.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        PPTXDocument doc = o.getContext().get().getDocument();
        assertEquals("Excudo's text colour is light", "#E6EDF3", TextRunInspector.resolveColor(doc, o.getClrMap(), "tx1"));
        assertEquals("#58A6FF", TextRunInspector.resolveColor(doc, o.getClrMap(), "accent1"));
        assertEquals("#F0883E", TextRunInspector.resolveColor(doc, o.getClrMap(), "#f0883e"));
        assertNull(TextRunInspector.resolveColor(doc, o.getClrMap(), "notacolour"));
    }
}
