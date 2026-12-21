package com.excudo.core.utils;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.Assert.*;

public class DomTest {

    private static final String A = XMLConstants.DRAWING_NS;
    private static final String P = XMLConstants.PRESENTATION_NS;

    private static Element parse(String xml, boolean namespaces) throws Exception {
        var f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(namespaces);
        Document d = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        return d.getDocumentElement();
    }

    private static final String SP = "<p:sp xmlns:p=\"" + P + "\" xmlns:a=\"" + A + "\">"
        + "<p:spPr><a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></p:spPr>"
        + "<p:txBody><a:bodyPr/><a:p><a:r><a:t>one</a:t></a:r></a:p><a:p/></p:txBody></p:sp>";

    @Test
    public void namesMatchWithOrWithoutTheirPrefix() throws Exception {
        for (boolean namespaces : new boolean[] {true, false}) {
            Element sp = parse(SP, namespaces);
            Element txBody = Dom.child(sp, "txBody");
            assertNotNull(txBody);
            assertSame(txBody, Dom.child(sp, "p:txBody"));
            assertEquals(2, Dom.children(txBody, "a:p").size());
            assertEquals(3, Dom.children(txBody).size());
            assertEquals("t", Dom.localName(Dom.descendant(sp, "t")));
            assertNotNull("at any depth", Dom.descendant(sp, "avLst"));
            assertNull("only children", Dom.child(sp, "avLst"));
        }
    }

    @Test
    public void aNamespaceMustMatchToo() throws Exception {
        Element sp = parse(SP, true);
        assertNotNull(Dom.child(sp, P, "txBody"));
        assertNull(Dom.child(sp, A, "txBody"));
        assertEquals(List.of(), Dom.children(Dom.child(sp, "txBody"), P, "p"));
        assertNotNull(Dom.descendant(sp, A, "prstGeom"));
        assertNull(Dom.descendant(sp, P, "prstGeom"));
    }

    @Test
    public void anElementWritesAsXmlWithoutADeclaration() throws Exception {
        String xml = Dom.toXml(Dom.descendant(parse(SP, true), "prstGeom"));
        assertTrue(xml, xml.startsWith("<a:prstGeom"));
        assertTrue(xml, xml.contains("prst=\"rect\"") && xml.contains("avLst"));
    }

    @Test
    public void aTextBodysPlainTextJoinsRunsAndSeparatesParagraphs() {
        var body = com.excudo.core.model.TextBody.fromPlainText("one\ntwo", false);
        assertEquals("one\ntwo", body.plainText());
        assertEquals("", com.excudo.core.model.TextBody.fromPlainText("", false).plainText());
    }

    @Test
    public void nothingIsUnderNull() {
        assertNull(Dom.child(null, "a"));
        assertNull(Dom.child(null, A, "a"));
        assertNull(Dom.descendant(null, "a"));
        assertNull(Dom.descendant(null, A, "a"));
        assertTrue(Dom.children(null).isEmpty());
        assertNull(Dom.localName(null));
    }
}
