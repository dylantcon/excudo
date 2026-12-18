package com.excudo.core.model;

import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.core.utils.XMLConstants;
import org.junit.Test;

import static org.junit.Assert.*;

public class PartNamesTest {

    @Test
    public void aTargetIsReadFromItsPartsFolder() {
        assertEquals("ppt/slideLayouts/slideLayout1.xml",
            PartNames.resolve("ppt/slides/slide1.xml", "../slideLayouts/slideLayout1.xml"));
        assertEquals("ppt/media/image1.png", PartNames.resolve("ppt/slides/slide1.xml", "../media/./image1.png"));
        assertEquals("ppt/slides/slide2.xml", PartNames.resolve("ppt/presentation.xml", "slides/slide2.xml"));
        assertEquals("from the root", "ppt/theme/theme1.xml", PartNames.resolve("ppt/slides/slide1.xml", "/ppt/theme/theme1.xml"));
        assertEquals("the package's own rels", "ppt/presentation.xml", PartNames.resolve("", "ppt/presentation.xml"));
        assertNull(PartNames.resolve("ppt/slides/slide1.xml", ""));
    }

    @Test
    public void aRelsPartAndItsSourceNameEachOther() {
        assertEquals("ppt/slides/_rels/slide1.xml.rels", PartNames.relsOf("ppt/slides/slide1.xml"));
        assertEquals("ppt/slides/slide1.xml", PartNames.sourceOf("ppt/slides/_rels/slide1.xml.rels"));
        assertEquals("ppt/_rels/presentation.xml.rels", PartNames.relsOf("ppt/presentation.xml"));
        assertEquals("", PartNames.sourceOf("_rels/.rels"));
    }

    @Test
    public void relationshipsLeadFromSlideToLayoutToMasterToTheme() throws Exception {
        PPTXDocument doc = PresentationScaffolder.scaffoldDocument("excudo");
        String layout = PartNames.related(doc, "ppt/slideMasters/slideMaster1.xml", XMLConstants.RelTypes.SLIDE_LAYOUT);
        assertTrue(layout, doc.hasPart(layout));
        assertEquals("ppt/slideMasters/slideMaster1.xml", PartNames.related(doc, layout, XMLConstants.RelTypes.SLIDE_MASTER));
        String theme = PartNames.related(doc, "ppt/slideMasters/slideMaster1.xml", XMLConstants.RelTypes.THEME);
        assertTrue(theme, doc.hasPart(theme));
        assertTrue(PartNames.relatedAll(doc, "ppt/slideMasters/slideMaster1.xml", XMLConstants.RelTypes.SLIDE_LAYOUT).size() > 1);
        assertNull(PartNames.related(doc, "ppt/slideMasters/slideMaster1.xml", "no such type"));
        assertNull(PartNames.relatedById(doc, layout, "rId999"));
    }
}
