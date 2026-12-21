package com.excudo.integration;

import com.excudo.core.commands.mutating.theme.ApplyThemeCommand;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.PartNames;
import com.excudo.core.model.SlideBackground;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.core.rendering.SlideBackgroundResolver;
import com.excudo.core.themes.ThemeManager;
import com.excudo.test.utils.PackageIntegrity;
import com.excudo.view.rendering.HeadlessSlideRenderer;
import org.junit.Before;
import org.junit.Test;

import java.awt.image.BufferedImage;
import java.io.File;

import static org.junit.Assert.*;

/**
 * A deck with two masters: the first dark (the excudo theme), the second
 * light (minimal). A slide takes its background, colours and theme from its
 * own master, not from the first.
 */
public class MultiMasterDeckTest {

    private PPTXOrchestratorImpl orchestrator;
    private PPTXDocument doc;

    @Before
    public void setUp() throws Exception {
        HeadlessSlideRenderer.clearRenderCache();
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        doc = orchestrator.getContext().get().getDocument();
        PackageIntegrity.addSecondMaster(doc, 9, 10);
        new ApplyThemeCommand("minimal", 2, orchestrator, null).execute();
        orchestrator.createSlide(1, "On the dark master", "slideLayout7");
        orchestrator.createSlide(2, "On the light master", layoutOfMaster2());
        doc = orchestrator.getContext().get().getDocument();
        PackageIntegrity.assertIntact(doc);
    }

    @Test
    public void aSlideLeadsToItsOwnMasterAndTheme() {
        assertEquals("ppt/slideMasters/slideMaster1.xml", PartNames.masterOfSlide(doc, 1));
        assertEquals("ppt/slideMasters/slideMaster2.xml", PartNames.masterOfSlide(doc, 2));
        assertEquals("ppt/theme/theme1.xml", ThemeManager.forSlide(doc, 1).getThemePart());
        assertEquals("ppt/theme/theme2.xml", ThemeManager.forSlide(doc, 2).getThemePart());
        assertNotEquals("the two themes' text colours differ",
            textColour(1), textColour(2));
    }

    @Test
    public void eachSlidesBackgroundIsItsOwnMasters() {
        String dark = SlideBackgroundResolver.solidHex(SlideBackgroundResolver.resolve(doc, 1, orchestrator.getClrMap()));
        String light = SlideBackgroundResolver.solidHex(SlideBackgroundResolver.resolve(doc, 2, orchestrator.getClrMap()));
        assertEquals("#0D1117", dark.toUpperCase());
        assertTrue("slide 2 is light: " + light, brightness(light) > 200);
        assertEquals("the orchestrator agrees", dark, orchestrator.getBackgroundColorHex(1));
        assertEquals(light, orchestrator.getBackgroundColorHex(2));
        assertTrue(orchestrator.getSlideBackground(2) instanceof SlideBackground.Solid);
    }

    @Test
    public void eachSlideRendersOnItsOwnBackground() throws Exception {
        assertTrue("dark", brightness(render(1).getRGB(5, 5)) < 60);
        assertTrue("light", brightness(render(2).getRGB(5, 5)) > 200);
    }

    // ========== Helpers ==========

    /** A layout the second master owns, by its id ("slideLayout9"). */
    private String layoutOfMaster2() {
        String part = PartNames.related(doc, "ppt/slideMasters/slideMaster2.xml",
            com.excudo.core.utils.XMLConstants.RelTypes.SLIDE_LAYOUT);
        assertNotNull("the second master owns a layout", part);
        return part.substring(part.lastIndexOf('/') + 1).replace(".xml", "");
    }

    private String textColour(int slide) {
        ThemeManager theme = ThemeManager.forSlide(doc, slide);
        return theme.getThemeColor(theme.getClrMap().getOrDefault("tx1", "dk1")).withHash();
    }

    private BufferedImage render(int slide) throws Exception {
        File out = File.createTempFile("multi-master-", ".png");
        out.deleteOnExit();
        new HeadlessSlideRenderer(320, 180).renderToFile(doc, slide, out, null, orchestrator.getClrMap(),
            orchestrator.getBackgroundColorHex(slide), orchestrator.getMasterStyles());
        return javax.imageio.ImageIO.read(out);
    }

    private static int brightness(String hex) {
        return brightness(Integer.parseInt(hex.replace("#", ""), 16));
    }

    private static int brightness(int rgb) {
        return (((rgb >> 16) & 0xFF) + ((rgb >> 8) & 0xFF) + (rgb & 0xFF)) / 3;
    }
}
