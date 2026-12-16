package com.excudo.core.metrics;

import com.excudo.core.model.*;
import com.excudo.core.utils.XMLConstants;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Extracts a TextBody model from a DOM p:txBody element.
 * Inverse of TextBodyXMLWriter: parse structure matches write structure.
 */
public final class TextBodyExtractor {

    private static final String NS_A = XMLConstants.DRAWING_NS;

    private TextBodyExtractor() {}

    /**
     * Extract a TextBody from a p:txBody DOM element.
     *
     * @param txBody the p:txBody element
     * @return the extracted TextBody model
     */
    public static TextBody extract(Element txBody) {
        if (txBody == null) return null;

        TextBody.Builder builder = TextBody.builder();

        // Parse a:bodyPr
        Element bodyPr = getFirstChild(txBody, "a:bodyPr");
        if (bodyPr != null) {
            builder.bodyProperties(extractBodyProperties(bodyPr));
        }

        // Parse a:p elements
        NodeList children = txBody.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element el && matchesName(el, "a:p")) {
                builder.addParagraph(extractParagraph(el));
            }
        }

        return builder.build();
    }

    /**
     * Extract a TextBody from a SlideShape's XML element.
     * Finds the p:txBody child within the shape element (p:sp, p:cxnSp, etc).
     */
    public static TextBody extractFromShape(Element shapeElement) {
        if (shapeElement == null) return null;
        // Try both prefixed and unprefixed name
        Element txBody = getFirstChild(shapeElement, "p:txBody");
        if (txBody == null) txBody = getFirstChild(shapeElement, "txBody");
        if (txBody == null) return null;
        return extract(txBody);
    }

    private static BodyProperties extractBodyProperties(Element bodyPr) {
        BodyProperties.Builder builder = BodyProperties.builder();

        String anchor = bodyPr.getAttribute("anchor");
        if (!anchor.isEmpty()) builder.verticalAlignment(anchor);

        String wrap = bodyPr.getAttribute("wrap");
        if (!wrap.isEmpty()) builder.wrap(wrap);

        String vert = bodyPr.getAttribute("vert");
        if (!vert.isEmpty()) builder.verticalText(vert);

        String lIns = bodyPr.getAttribute("lIns");
        if (!lIns.isEmpty()) builder.leftInset(Integer.parseInt(lIns));

        String tIns = bodyPr.getAttribute("tIns");
        if (!tIns.isEmpty()) builder.topInset(Integer.parseInt(tIns));

        String rIns = bodyPr.getAttribute("rIns");
        if (!rIns.isEmpty()) builder.rightInset(Integer.parseInt(rIns));

        String bIns = bodyPr.getAttribute("bIns");
        if (!bIns.isEmpty()) builder.bottomInset(Integer.parseInt(bIns));

        String numCol = bodyPr.getAttribute("numCol");
        if (!numCol.isEmpty()) builder.numColumns(Integer.parseInt(numCol));

        String rtlCol = bodyPr.getAttribute("rtlCol");
        if ("1".equals(rtlCol)) builder.rtlCol(true);

        // Autofit child elements
        if (getFirstChild(bodyPr, "a:normAutofit") != null) {
            builder.autofit(AutofitType.NORMAL);
            Element normAutofit = getFirstChild(bodyPr, "a:normAutofit");
            String fontScale = normAutofit.getAttribute("fontScale");
            if (!fontScale.isEmpty()) builder.fontScale(Integer.parseInt(fontScale));
            String lnSpcReduction = normAutofit.getAttribute("lnSpcReduction");
            if (!lnSpcReduction.isEmpty()) builder.lnSpcReduction(Integer.parseInt(lnSpcReduction));
        } else if (getFirstChild(bodyPr, "a:spAutoFit") != null) {
            builder.autofit(AutofitType.SHAPE);
        } else if (getFirstChild(bodyPr, "a:noAutofit") != null) {
            builder.autofit(AutofitType.NONE);
        }

        return builder.build();
    }

    private static TextParagraph extractParagraph(Element p) {
        TextParagraph.Builder builder = TextParagraph.builder();

        // Parse a:pPr
        Element pPr = getFirstChild(p, "a:pPr");
        if (pPr != null) {
            extractParagraphProperties(pPr, builder);
        } else {
            // No pPr at all = inherit everything, bullets included. The
            // INHERITED default used to be applied only when a pPr existed
            // without bullet elements, so completely bare paragraphs (the
            // most common form for level-0 body text) lost their
            // master-lstStyle bullets.
            builder.bulletType(BulletType.INHERITED);
        }

        // Walk run-level children. Two shapes show up here:
        //   - <a:r> ... </a:r>            (plain text run)
        //   - <a14:m> <m:oMath> ... </m:oMath> </a14:m>   (embedded OMML)
        // The OMML branch is a Tier-A flat-text fallback: concatenate every
        // <m:t> text node in document order into a single italic Cambria Math
        // run so the formula stops being invisible. Full math layout (stacked
        // fractions, sized delimiters, super/sub baselines) is Tier C work
        // and lives in a dedicated MathPainter.
        NodeList children = p.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (!(child instanceof Element el)) continue;
            if (matchesName(el, "a:r")) {
                TextRun run = extractRun(el);
                if (run != null) builder.addRun(run);
            } else if (matchesName(el, "a:br")) {
                // Forced line break within the paragraph. PowerPoint (and
                // python-pptx, for "\n" in run text) authors these as
                // <a:br/> siblings of <a:r>; dropping them merged
                // logically-separate lines into one.
                builder.addRun(TextRun.lineBreakRun());
            } else if (isMathContainer(el)) {
                TextRun mathRun = extractMathAsFlatRun(el);
                if (mathRun != null) builder.addRun(mathRun);
            }
        }

        return builder.build();
    }

    /** True iff this element is the OMML-in-DrawingML wrapper (a14:m) or a
     *  bare m:oMath / m:oMathPara that carries math content. */
    private static boolean isMathContainer(Element el) {
        String local = el.getLocalName();
        if (local == null) local = stripPrefix(el.getTagName());
        return "m".equals(local) || "oMath".equals(local) || "oMathPara".equals(local);
    }

    /**
     * Extract an OMML subtree as a {@link TextRun} carrying both the
     * flat-text Tier-A fallback (so the formula stays readable on
     * environments without the math layout pipeline) and the typed
     * {@link com.excudo.core.model.math.MathBody} AST (used by the
     * math pipeline for proper layout: stacked fractions, sized
     * delimiters, baseline-correct super/sub, etc).
     *
     * <p>The {@code mathEl} can be either {@code a14:m} (the
     * compatibility wrapper) or {@code m:oMath} / {@code m:oMathPara}
     * directly. {@code a14:m} is unwrapped to its child math root
     * before extraction.
     */
    private static TextRun extractMathAsFlatRun(Element mathEl) {
        // Unwrap a14:m -> m:oMath if present.
        Element mathRoot = mathEl;
        String local = mathEl.getLocalName();
        if (local == null) local = stripPrefix(mathEl.getTagName());
        if ("m".equals(local)) {
            // a14:m wrapper -- find the inner oMath / oMathPara.
            for (org.w3c.dom.Node n = mathEl.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element kid) {
                    String kl = kid.getLocalName();
                    if (kl == null) kl = stripPrefix(kid.getTagName());
                    if ("oMath".equals(kl) || "oMathPara".equals(kl)) {
                        mathRoot = kid;
                        break;
                    }
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        collectMathText(mathRoot, sb);
        if (sb.length() == 0) return null;

        com.excudo.core.model.math.MathBody body =
            com.excudo.core.metrics.math.OmmlExtractor.extract(mathRoot);

        TextRun.Builder b = TextRun.builder(sb.toString())
            .fontFamily("Cambria Math")
            .italic(true);
        if (body != null) b.mathBody(body);
        return b.build();
    }

    private static void collectMathText(Node node, StringBuilder sb) {
        NodeList kids = node.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            Node n = kids.item(i);
            if (n instanceof Element el) {
                String local = el.getLocalName();
                if (local == null) local = stripPrefix(el.getTagName());
                if ("t".equals(local)) {
                    String t = el.getTextContent();
                    if (t != null) sb.append(t);
                } else {
                    collectMathText(el, sb);
                }
            }
        }
    }

    private static String stripPrefix(String qname) {
        int i = qname.indexOf(':');
        return i < 0 ? qname : qname.substring(i + 1);
    }

    private static void extractParagraphProperties(Element pPr, TextParagraph.Builder builder) {
        String lvl = pPr.getAttribute("lvl");
        if (!lvl.isEmpty()) builder.level(Integer.parseInt(lvl));

        String marL = pPr.getAttribute("marL");
        if (!marL.isEmpty()) builder.marginLeft(Integer.parseInt(marL));

        String marR = pPr.getAttribute("marR");
        if (!marR.isEmpty()) builder.marginRight(Integer.parseInt(marR));

        String indent = pPr.getAttribute("indent");
        if (!indent.isEmpty()) builder.indent(Integer.parseInt(indent));

        String algn = pPr.getAttribute("algn");
        if (!algn.isEmpty()) builder.alignment(algn);

        String defTabSz = pPr.getAttribute("defTabSz");
        if (!defTabSz.isEmpty()) {
            try { builder.defaultTabSize(Integer.parseInt(defTabSz)); }
            catch (NumberFormatException ignored) { /* malformed, skip */ }
        }

        Boolean rtl = parseBoolAttr(pPr, "rtl");
        if (rtl != null) builder.rightToLeft(rtl);
        Boolean hangingPunct = parseBoolAttr(pPr, "hangingPunct");
        if (hangingPunct != null) builder.hangingPunctuation(hangingPunct);
        Boolean eaLnBrk = parseBoolAttr(pPr, "eaLnBrk");
        if (eaLnBrk != null) builder.eastAsianLineBreak(eaLnBrk);
        Boolean latinLnBrk = parseBoolAttr(pPr, "latinLnBrk");
        if (latinLnBrk != null) builder.latinLineBreak(latinLnBrk);

        // Line spacing
        Element lnSpc = getFirstChild(pPr, "a:lnSpc");
        if (lnSpc != null) {
            Element spcPct = getFirstChild(lnSpc, "a:spcPct");
            if (spcPct != null) {
                String val = spcPct.getAttribute("val");
                if (!val.isEmpty()) builder.lineSpacing(Integer.parseInt(val));
            }
        }

        // Space before
        Element spcBef = getFirstChild(pPr, "a:spcBef");
        if (spcBef != null) {
            Element spcPts = getFirstChild(spcBef, "a:spcPts");
            if (spcPts != null) {
                String val = spcPts.getAttribute("val");
                if (!val.isEmpty()) builder.spaceBefore(Integer.parseInt(val));
            }
        }

        // Space after
        Element spcAft = getFirstChild(pPr, "a:spcAft");
        if (spcAft != null) {
            Element spcPts = getFirstChild(spcAft, "a:spcPts");
            if (spcPts != null) {
                String val = spcPts.getAttribute("val");
                if (!val.isEmpty()) builder.spaceAfter(Integer.parseInt(val));
            }
        }

        // Bullet color (a:buClr) — applies to whichever bullet kind follows
        Element buClr = getFirstChild(pPr, "a:buClr");
        if (buClr != null) {
            Element schemeClr = getFirstChild(buClr, "a:schemeClr");
            if (schemeClr != null) {
                builder.bulletColor(TextColor.scheme(schemeClr.getAttribute("val")));
            } else {
                Element srgbClr = getFirstChild(buClr, "a:srgbClr");
                if (srgbClr != null) {
                    builder.bulletColor(TextColor.hex(srgbClr.getAttribute("val")));
                }
            }
        }

        // Bullet size (a:buSzPct, thousandths of a percent of the run size)
        Element buSzPct = getFirstChild(pPr, "a:buSzPct");
        if (buSzPct != null) {
            String val = buSzPct.getAttribute("val");
            if (!val.isEmpty()) {
                try { builder.bulletSizePercent(Integer.parseInt(val)); }
                catch (NumberFormatException ignored) { /* malformed, skip */ }
            }
        }

        // Bullet: character
        Element buChar = getFirstChild(pPr, "a:buChar");
        if (buChar != null) {
            String ch = buChar.getAttribute("char");
            Element buFont = getFirstChild(pPr, "a:buFont");
            if (buFont != null) {
                String typeface = buFont.getAttribute("typeface");
                String panose = buFont.getAttribute("panose");
                String pitchFamily = buFont.getAttribute("pitchFamily");
                String charset = buFont.getAttribute("charset");
                builder.characterBullet(ch,
                        typeface.isEmpty() ? null : typeface,
                        panose.isEmpty() ? null : panose,
                        pitchFamily.isEmpty() ? null : pitchFamily,
                        charset.isEmpty() ? null : charset);
            } else {
                builder.bulletType(BulletType.CHARACTER);
                builder.bulletChar(ch);
            }
        }

        // Bullet: autonumber
        Element buAutoNum = getFirstChild(pPr, "a:buAutoNum");
        if (buAutoNum != null) {
            builder.autonumber(buAutoNum.getAttribute("type"));
        }

        // Bullet: picture (a:buBlip > a:blip r:embed)
        Element buBlip = getFirstChild(pPr, "a:buBlip");
        if (buBlip != null) {
            Element blip = getFirstChild(buBlip, "a:blip");
            if (blip != null) {
                String embed = blip.getAttributeNS(XMLConstants.RELATIONSHIPS_NS, "embed");
                if (embed == null || embed.isEmpty()) embed = blip.getAttribute("r:embed");
                if (embed != null && !embed.isEmpty()) {
                    builder.pictureBullet(embed);
                }
            }
        }

        // Bullet: explicit none
        Element buNone = getFirstChild(pPr, "a:buNone");

        // If no bullet element at all (no buChar, no buAutoNum, no buBlip,
        // no buNone), default to INHERITED -- the paragraph inherits
        // bullets from master/layout lstStyle
        if (buChar == null && buAutoNum == null && buBlip == null && buNone == null) {
            builder.bulletType(com.excudo.core.model.BulletType.INHERITED);
        } else if (buNone != null) {
            builder.bulletType(com.excudo.core.model.BulletType.NONE);
        }

        // tabLst: read each a:tab child into the paragraph's TabStop list.
        Element tabLst = getFirstChild(pPr, "a:tabLst");
        if (tabLst != null) {
            NodeList tabs = tabLst.getChildNodes();
            for (int i = 0; i < tabs.getLength(); i++) {
                Node n = tabs.item(i);
                if (n instanceof Element tab && matchesName(tab, "a:tab")) {
                    String posStr = tab.getAttribute("pos");
                    if (posStr.isEmpty()) continue;
                    try {
                        int pos = Integer.parseInt(posStr);
                        String tabAlgn = tab.getAttribute("algn");
                        builder.addTabStop(pos, tabAlgn.isEmpty() ? null : tabAlgn);
                    } catch (NumberFormatException ignored) { /* skip */ }
                }
            }
        }
    }

    private static TextRun extractRun(Element r) {
        Element t = getFirstChild(r, "a:t");
        if (t == null) return null;
        String text = t.getTextContent();

        TextRun.Builder builder = TextRun.builder(text);

        Element rPr = getFirstChild(r, "a:rPr");
        if (rPr != null) {
            String lang = rPr.getAttribute("lang");
            if (!lang.isEmpty()) builder.language(lang);

            String sz = rPr.getAttribute("sz");
            if (!sz.isEmpty()) builder.fontSize(com.excudo.core.model.units.FontSize.ooxml(sz));

            String b = rPr.getAttribute("b");
            if ("1".equals(b)) builder.bold(true);

            String italic = rPr.getAttribute("i");
            if ("1".equals(italic)) builder.italic(true);

            String u = rPr.getAttribute("u");
            if (!u.isEmpty()) builder.underline(u);

            String strike = rPr.getAttribute("strike");
            if (!strike.isEmpty() && !"noStrike".equals(strike)) builder.strikethrough(strike);

            String cap = rPr.getAttribute("cap");
            if (!cap.isEmpty()) builder.capitalization(cap);

            String baseline = rPr.getAttribute("baseline");
            if (!baseline.isEmpty()) {
                try { builder.baseline(Integer.parseInt(baseline)); }
                catch (NumberFormatException ignored) { /* malformed, skip */ }
            }

            String spc = rPr.getAttribute("spc");
            if (!spc.isEmpty()) {
                try { builder.characterSpacing(Integer.parseInt(spc)); }
                catch (NumberFormatException ignored) { /* malformed, skip */ }
            }

            String kern = rPr.getAttribute("kern");
            if (!kern.isEmpty()) {
                try { builder.kerningThreshold(Integer.parseInt(kern)); }
                catch (NumberFormatException ignored) { /* malformed, skip */ }
            }

            // Color: solidFill
            Element solidFill = getFirstChild(rPr, "a:solidFill");
            if (solidFill != null) {
                Element schemeClr = getFirstChild(solidFill, "a:schemeClr");
                Element srgbClr = schemeClr == null ? getFirstChild(solidFill, "a:srgbClr") : null;
                Element clr = schemeClr != null ? schemeClr : srgbClr;
                if (clr != null) {
                    TextColor c = schemeClr != null ? TextColor.scheme(clr.getAttribute("val"))
                        : TextColor.hex(clr.getAttribute("val"));
                    // How opaque (dim writes it), so it survives a round trip and the renderer sees it
                    Element alpha = getFirstChild(clr, "a:alpha");
                    if (alpha != null) {
                        try { c = c.withAlpha(Integer.parseInt(alpha.getAttribute("val"))); }
                        catch (NumberFormatException ignored) { /* malformed, skip */ }
                    }
                    builder.color(c);
                }
            }

            // Font family: a:latin
            Element latin = getFirstChild(rPr, "a:latin");
            if (latin != null) {
                String typeface = latin.getAttribute("typeface");
                if (!typeface.isEmpty()) builder.fontFamily(typeface);
            }
        }

        return builder.build();
    }

    private static boolean matchesName(Element el, String qualifiedName) {
        String localPart = qualifiedName.contains(":")
            ? qualifiedName.substring(qualifiedName.indexOf(':') + 1)
            : qualifiedName;
        return localPart.equals(el.getLocalName()) || qualifiedName.equals(el.getNodeName());
    }

    /**
     * Parse an xsd:boolean attribute: accepts "1"/"true" as true,
     * "0"/"false" as false (case-insensitive). Returns null when the
     * attribute is absent or unrecognised so the caller can preserve
     * the "inherit" semantic rather than defaulting to false.
     */
    private static Boolean parseBoolAttr(Element el, String attrName) {
        String v = el.getAttribute(attrName);
        if (v.isEmpty()) return null;
        if ("1".equals(v) || "true".equalsIgnoreCase(v)) return Boolean.TRUE;
        if ("0".equals(v) || "false".equalsIgnoreCase(v)) return Boolean.FALSE;
        return null;
    }

    private static Element getFirstChild(Element parent, String qualifiedName) {
        // Strip prefix for localName comparison (e.g. "a:bodyPr" -> "bodyPr")
        String localPart = qualifiedName.contains(":")
            ? qualifiedName.substring(qualifiedName.indexOf(':') + 1)
            : qualifiedName;

        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child instanceof Element el) {
                String elLocal = el.getLocalName();
                String elName = el.getNodeName();
                if (localPart.equals(elLocal) || qualifiedName.equals(elName)
                        || qualifiedName.equals(elLocal)) {
                    return el;
                }
            }
        }
        return null;
    }
}
