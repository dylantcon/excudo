package com.excudo.core.model;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.InputStream;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.Assert.*;

/**
 * The ShapeType enum is the one list of shapes add-shape can make (the shape
 * factory derives from it). This holds it to the renderer's own preset
 * definitions, so a preset Excudo can draw can't go missing from the enum,
 * and the enum can't name a preset nothing can draw.
 */
public class ShapePresetCoverageTest {

    @Test
    public void theEnumAndThePresetDefinitionsAgree() throws Exception {
        Set<String> defined = new TreeSet<>();
        try (InputStream in = getClass().getResourceAsStream("/geometry/presetShapeDefinitions.xml")) {
            assertNotNull("preset definitions on the classpath", in);
            javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
            Element root = f.newDocumentBuilder().parse(in).getDocumentElement();
            for (Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element e) defined.add(e.getTagName());
            }
        }
        Set<String> inEnum = new TreeSet<>();
        for (SlideShape.ShapeType t : SlideShape.ShapeType.values()) {
            if (t.hasOoxmlPreset()) inEnum.add(t.getOoxmlPreset());
        }

        Set<String> missing = new TreeSet<>(defined);
        missing.removeAll(inEnum);
        // Connector presets are add-connector's, not add-shape's
        missing.removeIf(p -> p.startsWith("bentConnector") || p.startsWith("curvedConnector"));
        assertTrue("presets the renderer draws but add-shape can't make: " + missing, missing.isEmpty());

        Set<String> unknown = new TreeSet<>(inEnum);
        unknown.removeAll(defined);
        assertTrue("shape types naming no preset: " + unknown, unknown.isEmpty());
    }
}
